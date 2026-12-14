package com.keltam.kore.speech

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Incorpora parciales y finales a un campo editable. Conserva las ediciones del usuario
 * y pide el final una sola vez cuando este vuelve a escribir.
 * Llama a sus métodos desde el mismo contexto serializado que usa [scope] para entregar [onUpdate].
 *
 * @param currentText devuelve el contenido actual del campo.
 * @param maxLength límite de caracteres del campo al añadir dictado. Lo tecleado se conserva aunque exceda el límite.
 * @param maxDuration tiempo máximo de una sesión, incluida la preparación.
 * @param finalTimeout plazo para confirmar la parada o entregar el resultado. Por defecto depende de la cadencia.
 * La primera señal [SpeechEvent.Transcribing] inicia un plazo completo para recibir el resultado.
 */
public class DictationController(
    private val speechRecognizer: SpeechRecognizer,
    private val scope: CoroutineScope,
    private val currentText: () -> String,
    private val onUpdate: (DictationUpdate) -> Unit,
    private val maxLength: Int = Int.MAX_VALUE,
    private val corrections: SpeechCorrections = SpeechCorrections.Identity,
    private val maxDuration: Duration = 5.minutes,
    private val finalTimeout: Duration = speechRecognizer.partialCadence.defaultFinalTimeout,
) {

    /** Cómo está el micrófono: el último estado que se avisó por [onUpdate]. */
    public var state: DictationState = DictationState()
        private set

    /** La sesión en curso: cancelarla descarta lo que falte y libera el micrófono. */
    private var job: Job? = null

    /** La colección anterior puede seguir liberando el micrófono tras publicar el resultado. */
    private var collectionCleanup: Job? = null

    /** Lo que había en el campo al empezar a dictar: cada parcial trae todo lo reconocido y se suma a esto. */
    private var textBefore: String = ""

    /**
     * El prefijo que dejó el último parcial, sin el sufijo tecleado que se conserva para la siguiente actualización.
     */
    private var lastDictated: String = ""

    /** El usuario escribió mientras se dictaba: ya se pidió terminar y lo que llega no se marca para revisar. */
    private var typedDuringDictation: Boolean = false

    /** El número de la última sesión: solo el fin de esa apaga el micrófono. */
    private var session: Int = 0
    private var collecting: Boolean = false
    private var finalRequested = CompletableDeferred<Unit>()

    /** Empieza a dictar en [languageTag] sobre el texto del campo y reemplaza cualquier sesión anterior. */
    public fun start(languageTag: String): Unit {
        requireLanguageTag(languageTag)
        if (!scope.isActive) return
        val current = ++session
        job?.cancel()
        textBefore = currentText()
        lastDictated = textBefore
        typedDuringDictation = false
        collecting = false
        val finalRequest = CompletableDeferred<Unit>()
        val captureEnded = CompletableDeferred<Unit>()
        finalRequested = finalRequest
        val listening = scope.launch(start = CoroutineStart.LAZY) {
            try {
                collectionCleanup?.join()
                if (current != session) return@launch
                collectionCleanup = null
                var expired = false
                coroutineScope {
                    var timer: Job? = null
                    val collection = launch(start = CoroutineStart.UNDISPATCHED) {
                        collecting = true
                        speechRecognizer.listen(languageTag)
                            .catch { emit(SpeechEvent.Failure(SpeechError.Failed(it))) }
                            .takeWhile { event ->
                                if (current != session || !collecting) return@takeWhile false
                                if (event == SpeechEvent.Transcribing) captureEnded.complete(Unit)
                                val terminal = event is SpeechEvent.Final || event is SpeechEvent.Failure
                                if (terminal) {
                                    timer?.cancel()
                                    collectionCleanup = coroutineContext.job
                                    job = null
                                    collecting = false
                                }
                                if (event is SpeechEvent.Failure && event.error == SpeechError.NoSpeech &&
                                    lastDictated.removePrefix(textBefore).isNotBlank() && currentText().startsWith(lastDictated)
                                ) {
                                    if (expired) {
                                        finish(spoken = state.heard)
                                    } else {
                                        update(DictationUpdate(state = DictationState()))
                                    }
                                } else if (expired && event is SpeechEvent.Failure && event.error != SpeechError.Replaced) {
                                    finish(spoken = state.heard, error = event.error)
                                } else {
                                    onEvent(event)
                                }
                                !terminal
                            }
                            .collect {}
                        if (expired && current == session && collecting) {
                            timer?.cancel()
                            job = null
                            collecting = false
                            finish(spoken = state.heard)
                        }
                    }
                    if (collection.isActive && current == session && collecting) {
                        val deadline = launch(start = CoroutineStart.LAZY) {
                            val closing = withTimeoutOrNull(maxDuration) {
                                select<Unit> {
                                    finalRequest.onAwait { }
                                    captureEnded.onAwait { }
                                }
                            }
                            if (closing == null) {
                                expired = true
                                requestFinal()
                            }
                            // La primera confirmación de captura inicia un plazo completo para el final.
                            if (withTimeoutOrNull(finalTimeout) { captureEnded.await() } != null) {
                                delay(finalTimeout)
                            }
                            if (current == session && state.isListening) {
                                session++
                                job = null
                                collecting = false
                                collectionCleanup = collection
                                collection.cancel()
                                if (expired) {
                                    finish(spoken = state.heard, error = SpeechError.FinalTimeout)
                                } else {
                                    update(DictationUpdate(state = DictationState(), error = SpeechError.FinalTimeout))
                                }
                            }
                        }
                        timer = deadline
                        deadline.start()
                        collection.join()
                        deadline.cancel()
                    }
                }
            } finally {
                if (current == session) {
                    job = null
                    collecting = false
                    if (state.isListening) update(DictationUpdate(state = DictationState()))
                }
            }
        }
        job = listening
        update(DictationUpdate(state = DictationState(isListening = true)))
        listening.start()
    }

    /** Pide el final del dictado activo o cancela la sesión si aún se está preparando. */
    public fun stop(): Unit {
        if (!state.isListening) return
        if (!collecting || (state.isPreparing && !state.isTranscribing)) {
            cancel()
        } else {
            requestFinal()
        }
    }

    private fun requestFinal() {
        if (finalRequested.complete(Unit)) speechRecognizer.stop()
    }

    /** Corta el dictado sin esperar el final (al enviar, salir o perder el permiso): el campo queda como está. */
    public fun cancel(): Unit {
        session++
        job?.cancel()
        job = null
        update(DictationUpdate(state = DictationState()))
    }

    /** «Cancelar» en la barra de voz: corta el dictado y el campo vuelve a como estaba al empezar. */
    public fun discard(): Unit {
        if (!state.isListening) return
        session++
        job?.cancel()
        job = null
        update(DictationUpdate(state = DictationState(), text = textBefore))
    }

    /** El usuario escribió en el campo: detiene el dictado según [stop] una sola vez por sesión. */
    public fun onUserTyped(): Unit {
        if (!state.isListening || typedDuringDictation) return
        typedDuringDictation = true
        stop()
    }

    private fun onEvent(event: SpeechEvent) {
        when (event) {
            is SpeechEvent.Preparing -> {
                update(DictationUpdate(state = DictationState(isListening = true, isPreparing = true, progress = event.progress)))
            }
            SpeechEvent.Listening -> {
                update(DictationUpdate(state = DictationState(isListening = true)))
            }
            // el nivel solo mientras se escucha (no al preparar ni al transcribir)
            is SpeechEvent.Level ->
                if (state.isListening && !state.isPreparing) update(DictationUpdate(state = state.copy(level = event.value)))
            SpeechEvent.Transcribing ->
                update(
                    DictationUpdate(
                        state = DictationState(isListening = true, isPreparing = true, isTranscribing = true, heard = state.heard),
                    ),
                )
            SpeechEvent.SpeechEnded -> Unit
            is SpeechEvent.Partial -> {
                val spoken = corrections.correct(event.text)
                update(
                    DictationUpdate(
                        state = DictationState(isListening = true, level = state.level, heard = spoken),
                        text = dictated(spoken = spoken),
                        audio = event.audio,
                    ),
                )
            }
            is SpeechEvent.Final -> finish(spoken = corrections.correct(event.text), audio = event.audio)
            is SpeechEvent.Failure -> {
                update(DictationUpdate(state = DictationState(), error = event.error))
            }
        }
    }

    private fun finish(spoken: String, error: SpeechError? = null, audio: SpeechAudio? = null) {
        val current = currentText()
        val canAppend = current.startsWith(lastDictated)
        val text = dictated(spoken = spoken, current = current)
        update(
            DictationUpdate(
                state = DictationState(),
                text = text,
                isFinal = true,
                needsReview = !typedDuringDictation && canAppend && lastDictated.removePrefix(textBefore).isNotBlank(),
                error = error,
                audio = audio,
            ),
        )
    }

    /**
     * El campo con lo reconocido hasta ahora ([spoken]) en lugar del parcial anterior. Si el usuario escribió después del
     * último parcial, lo suyo queda a continuación; si editó lo dictado, su texto queda tal cual.
     */
    private fun dictated(spoken: String, current: String = currentText()): String {
        if (!current.startsWith(lastDictated)) return current
        val typed = current.removePrefix(lastDictated)
        val available = maxLength.coerceAtLeast(0) - typed.length
        val next = if (available > textBefore.length) {
            textBefore.withDictation(spoken = spoken).take(available)
        } else {
            textBefore
        }
        lastDictated = next
        return next + typed
    }

    private fun update(update: DictationUpdate) {
        state = update.state
        onUpdate(update)
    }
}
