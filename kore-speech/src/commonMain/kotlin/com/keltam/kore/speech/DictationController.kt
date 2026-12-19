package com.keltam.kore.speech

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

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

    private val recognition =
        RecognitionSession(
            recognizer = speechRecognizer,
            scope = scope,
            finalTimeout = finalTimeout,
        )

    /** Lo que había en el campo al empezar a dictar: cada parcial trae todo lo reconocido y se suma a esto. */
    private var textBefore: String = ""

    /**
     * El prefijo que dejó el último parcial, sin el sufijo tecleado que se conserva para la siguiente actualización.
     */
    private var lastDictated: String = ""

    /** El usuario escribió mientras se dictaba: ya se pidió terminar y lo que llega no se marca para revisar. */
    private var typedDuringDictation: Boolean = false

    /** Empieza a dictar en [languageTag] sobre el texto del campo y reemplaza cualquier sesión anterior. */
    public fun start(languageTag: String): Unit {
        requireLanguageTag(languageTag = languageTag)
        if (!scope.isActive) {
            return
        }
        recognition.cancel()
        textBefore = currentText()
        lastDictated = textBefore
        typedDuringDictation = false
        Session().start(languageTag = languageTag)
    }

    private inner class Session {
        private var expired = false

        fun start(languageTag: String) {
            recognition.start(
                languageTag = languageTag,
                onStart = { update(update = DictationUpdate(state = DictationState(isListening = true))) },
                maxDuration = maxDuration,
                onMaxDuration = { expired = true },
                onCancelled = { update(update = DictationUpdate(state = DictationState())) },
                onEvent = ::onEvent,
                onTerminal = ::handleTerminal,
            )
        }

        private fun handleTerminal(event: SpeechEvent?) {
            val hasDraft = event is SpeechEvent.Failure && event.error == SpeechError.NoSpeech &&
                lastDictated.removePrefix(prefix = textBefore).isNotBlank() &&
                currentText().startsWith(prefix = lastDictated)
            if (event == null || hasDraft) {
                if (expired) {
                    finish(spoken = state.heard)
                } else {
                    update(update = DictationUpdate(state = DictationState()))
                }
            } else if (expired && event is SpeechEvent.Failure && event.error != SpeechError.Replaced) {
                finish(
                    spoken = state.heard,
                    error = event.error,
                )
            } else {
                onEvent(event = event)
            }
        }
    }

    /** Pide el final del dictado activo o cancela la sesión si aún se está preparando. */
    public fun stop(): Unit {
        if (!state.isListening) {
            return
        }
        if (!recognition.collecting || (state.isPreparing && !state.isTranscribing)) {
            cancel()
        } else {
            recognition.requestFinal()
        }
    }

    /** Corta el dictado sin esperar el final (al enviar, salir o perder el permiso): el campo queda como está. */
    public fun cancel(): Unit {
        recognition.cancel()
        update(update = DictationUpdate(state = DictationState()))
    }

    /** «Cancelar» en la barra de voz: corta el dictado y el campo vuelve a como estaba al empezar. */
    public fun discard(): Unit {
        if (!state.isListening) {
            return
        }
        recognition.cancel()
        update(
            update = DictationUpdate(
                state = DictationState(),
                text = textBefore,
            ),
        )
    }

    /** El usuario escribió en el campo: detiene el dictado según [stop] una sola vez por sesión. */
    public fun onUserTyped(): Unit {
        if (!state.isListening || typedDuringDictation) {
            return
        }
        typedDuringDictation = true
        stop()
    }

    private fun onEvent(event: SpeechEvent) {
        when (event) {
            is SpeechEvent.Preparing -> {
                update(
                    update = DictationUpdate(
                        state = DictationState(
                            isListening = true,
                            isPreparing = true,
                            progress = event.progress,
                        ),
                    ),
                )
            }
            SpeechEvent.Listening -> {
                update(update = DictationUpdate(state = DictationState(isListening = true)))
            }
            // el nivel solo mientras se escucha (no al preparar ni al transcribir)
            is SpeechEvent.Level ->
                if (state.isListening &&
                    !state.isPreparing
                ) {
                    update(update = DictationUpdate(state = state.copy(level = event.value)))
                }
            SpeechEvent.Transcribing ->
                update(
                    update = DictationUpdate(
                        state = DictationState(
                            isListening = true,
                            isPreparing = true,
                            isTranscribing = true,
                            heard = state.heard,
                        ),
                    ),
                )
            SpeechEvent.SpeechEnded -> Unit
            is SpeechEvent.Partial -> {
                val spoken = corrections.correct(text = event.text)
                update(
                    update = DictationUpdate(
                        state = DictationState(
                            isListening = true,
                            level = state.level,
                            heard = spoken,
                        ),
                        text = dictated(spoken = spoken),
                        audio = event.audio,
                    ),
                )
            }
            is SpeechEvent.Final -> finish(
                spoken = corrections.correct(text = event.text),
                audio = event.audio,
            )
            is SpeechEvent.Failure -> {
                update(
                    update = DictationUpdate(
                        state = DictationState(),
                        error = event.error,
                    ),
                )
            }
        }
    }

    private fun finish(
        spoken: String,
        error: SpeechError? = null,
        audio: SpeechAudio? = null,
    ) {
        val current = currentText()
        val canAppend = current.startsWith(prefix = lastDictated)
        val text = dictated(
            spoken = spoken,
            current = current,
        )
        update(
            update = DictationUpdate(
                state = DictationState(),
                text = text,
                isFinal = true,
                needsReview =
                    !typedDuringDictation && canAppend && lastDictated.removePrefix(prefix = textBefore).isNotBlank(),
                error = error,
                audio = audio,
            ),
        )
    }

    /**
     * El campo con lo reconocido hasta ahora ([spoken]) en lugar del parcial anterior. Si el usuario escribió después del
     * último parcial, lo suyo queda a continuación; si editó lo dictado, su texto queda tal cual.
     */
    private fun dictated(
        spoken: String,
        current: String = currentText(),
    ): String {
        if (!current.startsWith(prefix = lastDictated)) {
            return current
        }
        val typed = current.removePrefix(prefix = lastDictated)
        val available = maxLength.coerceAtLeast(minimumValue = 0) - typed.length
        val next = if (available > textBefore.length) {
            textBefore.withDictation(spoken = spoken).take(n = available)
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
