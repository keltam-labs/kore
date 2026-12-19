package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechAvailability
import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.SpeechEvent
import com.keltam.kore.speech.SpeechPartialCadence
import com.keltam.kore.speech.SpeechRecognizer
import com.keltam.kore.speech.SpeechUnavailableReason
import com.keltam.kore.speech.WakeWordRecognizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlin.time.TimeSource

/** Dictado local por tramos y preparación del modelo reutilizable entre sesiones. */
public class WhisperSpeechRecognizer internal constructor(
    private val engine: WhisperEngine,
    private val microphone: PcmMicrophone,
    private val prompt: String,
    private val permissionGranted: suspend () -> Boolean = { true },
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(parallelism = 1),
) : SpeechRecognizer {
    private class Session {
        val stop = CompletableDeferred<Unit>()
        val replaced = CompletableDeferred<Unit>()
    }

    private val active = MutableStateFlow<Session?>(value = null)
    private val policy =
        WhisperRecognitionPolicy(
            engine = engine,
            microphone = microphone,
            permissionGranted = permissionGranted,
        )

    /** Transcriptor de audio grabado que comparte la preparación de este reconocedor. */
    public val transcriber: WhisperSpeechTranscriber = WhisperSpeechTranscriber(
        engine = engine,
        prompt = prompt,
    )

    /** Crea una escucha de activación que comparte el motor, el modelo y el micrófono de este reconocedor. */
    public fun wakeWordRecognizer(): WakeWordRecognizer = WhisperWakeWordRecognizer(
        engine = engine,
        microphone = microphone,
        permissionGranted = permissionGranted,
        dispatcher = dispatcher,
    )

    override val partialCadence: SpeechPartialCadence get() = SpeechPartialCadence.Chunked
    override val replaysOverlap: Boolean get() = false

    override val availability: SpeechAvailability get() = policy.availability

    override val availabilityChanges: Flow<SpeechAvailability> = policy.availabilityChanges

    override suspend fun checkAvailability(): SpeechAvailability = withContext(context = dispatcher) {
        policy.checkAvailability()
    }

    /**
     * Descarga y carga el modelo al activar la voz. Las sesiones también pueden iniciar la preparación.
     * El avance es nulo durante la carga nativa o cuando la preparación aún no tiene una estimación.
     */
    public suspend fun prepare(onPreparing: (Float?) -> Unit = {}): Unit = engine.prepare(onPreparing = onPreparing)

    /** Cancela la preparación de este backend. La siguiente solicitud puede reintentar. */
    public suspend fun cancelPreparation(): Unit = engine.cancelPreparation()

    override fun listen(languageTag: String): Flow<SpeechEvent> = channelFlow<SpeechEvent> {
        val session = Session()
        active.getAndUpdate { session }?.replaced?.complete(value = Unit)
        try {
            val recognition = async(
                context = dispatcher,
                start = CoroutineStart.LAZY,
            ) {
                recognize(
                    session = session,
                    languageTag = languageTag,
                    onPreparing = { trySend(element = SpeechEvent.Preparing(progress = it)) },
                    emit = { send(element = it) },
                )
            }
            // La primera cláusula evita arrancar una sesión que ya fue desplazada.
            val result = select {
                session.replaced.onAwait { null }
                recognition.onAwait { it }
            }
            recognition.cancel()
            val terminal = if (result != null && active.compareAndSet(
                    expect = session,
                    update = null,
                )
            ) {
                result
            } else {
                SpeechEvent.Failure(error = SpeechError.Replaced)
            }
            send(element = terminal)
        } finally {
            active.compareAndSet(
                expect = session,
                update = null,
            )
        }
    }.transformWhile { event ->
        emit(value = event)
        event !is SpeechEvent.Final && event !is SpeechEvent.Failure
    }

    private suspend fun recognize(
        session: Session,
        languageTag: String,
        onPreparing: (Float?) -> Unit,
        emit: suspend (SpeechEvent) -> Unit,
    ): SpeechEvent {
        val language = SpeechLocales.whisperLanguage(tag = languageTag)
            ?: return SpeechEvent.Failure(
                error = SpeechError.Unavailable(reason = SpeechUnavailableReason.LanguageNotSupported),
            )
        var preparing = false
        return try {
            val available = awaitBeforeStop(
                session = session,
                block = policy::checkListeningAvailability,
            )
                ?: return SpeechEvent.Failure(error = SpeechError.NoSpeech)
            if (available is SpeechAvailability.Unavailable) {
                return SpeechEvent.Failure(error = SpeechError.Unavailable(reason = available.reason))
            }
            preparing = true
            val prepared = awaitBeforeStop(session = session) {
                prepare(onPreparing = onPreparing)
            }
            val result = if (prepared != null) {
                preparing = false
                dictate(
                    session = session,
                    language = language,
                    emit = emit,
                )
            } else {
                null
            }
            result ?: SpeechEvent.Failure(error = SpeechError.NoSpeech)
        } catch (error: Exception) {
            WhisperSpeechErrors.recognitionFailure(
                error = error,
                preparing = preparing,
            )
        }
    }

    override fun stop(): Unit {
        active.value?.stop?.complete(value = Unit)
    }

    private suspend fun <T : Any> awaitBeforeStop(
        session: Session,
        block: suspend () -> T,
    ): T? = supervisorScope {
        if (session.stop.isCompleted) {
            return@supervisorScope null
        }
        val waiting = async { block() }
        try {
            select {
                session.stop.onAwait { null }
                waiting.onAwait { it }
            }
        } finally {
            waiting.cancelAndJoin()
        }
    }

    private suspend fun dictate(
        session: Session,
        language: String,
        emit: suspend (SpeechEvent) -> Unit,
    ): SpeechEvent.Final? = coroutineScope {
        val live = LiveTranscription()
        val transcribe: suspend (
            FloatArray,
        ) -> String = {
            engine.transcribe(
                samples = it,
                language = language,
                prompt = prompt,
            )
        }
        val lock = microphone.lock
        val acquired = select {
            session.stop.onAwait { false }
            @Suppress("DEPRECATION") // Permite cancelar la espera sin abrir el micrófono.
            lock.onLock(param = null) { true }
        }
        if (!acquired) {
            return@coroutineScope null
        }
        val updating = try {
            if (session.stop.isCompleted) {
                return@coroutineScope null
            }
            val stream = withContext(context = NonCancellable) { microphone.open() }
            try {
                currentCoroutineContext().ensureActive()
                if (session.stop.isCompleted) {
                    return@coroutineScope null
                }
                emit(SpeechEvent.Listening)
                val recording = launch {
                    record(
                        audio = stream,
                        live = live,
                        emit = emit,
                    )
                }
                val updating = launch {
                    var wait = FIRST_LIVE_UPDATE_MS
                    while (isActive) {
                        delay(timeMillis = wait)
                        val start = TimeSource.Monotonic.markNow()
                        val text = try {
                            withContext(context = NonCancellable) { live.update(transcribe = transcribe) }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failed: LiveTranscriptionFailure) {
                            throw failed
                        } catch (_: Exception) {
                            // La ventana queda pendiente para la siguiente pasada o para el final.
                            null
                        }
                        if (isActive && !session.stop.isCompleted &&
                            !text.isNullOrBlank()
                        ) {
                            emit(SpeechEvent.Partial(text = text))
                        }
                        wait = liveUpdateDelayMs(lastPassMs = start.elapsedNow().inWholeMilliseconds)
                    }
                }
                try {
                    select {
                        session.stop.onAwait { }
                        recording.onJoin { }
                    }
                } finally {
                    withContext(context = NonCancellable) { recording.cancelAndJoin() }
                }
                updating
            } finally {
                withContext(context = NonCancellable) { stream.close() }
            }
        } finally {
            lock.unlock()
        }
        updating.cancel()
        emit(SpeechEvent.Transcribing)
        updating.join()
        val text = live.finish(transcribe = transcribe)
        if (text.isBlank()) null else live.finalEvent(text = text)
    }

    private suspend fun record(
        audio: PcmAudioStream,
        live: LiveTranscription,
        emit: suspend (SpeechEvent) -> Unit,
    ) {
        audio.readBlocks { samples, level, hasVoice ->
            live.append(
                samples = samples,
                hasVoice = hasVoice,
            )
            emit(SpeechEvent.Level(value = level))
            true
        }
    }
}
