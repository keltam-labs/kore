package com.gucodero.kore.speech.whisper

import com.gucodero.kore.speech.SpeechAvailability
import com.gucodero.kore.speech.SpeechError
import com.gucodero.kore.speech.SpeechEvent
import com.gucodero.kore.speech.SpeechPartialCadence
import com.gucodero.kore.speech.SpeechRecognizer
import com.gucodero.kore.speech.SpeechUnavailableReason
import com.gucodero.kore.speech.VoiceActivityDetector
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
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource

/** Dictado local por tramos y preparación del modelo reutilizable entre sesiones. */
public class WhisperSpeechRecognizer internal constructor(
    private val engine: WhisperEngine,
    private val microphone: PcmMicrophone,
    private val prompt: String,
    private val permissionGranted: suspend () -> Boolean = { true },
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
) : SpeechRecognizer {
    private class Session {
        val stop = CompletableDeferred<Unit>()
        val replaced = CompletableDeferred<Unit>()
    }

    private val active = MutableStateFlow<Session?>(null)
    private val presence = MicrophonePresence(microphone::isAvailable)

    /** Transcriptor de audio grabado que comparte la preparación de este reconocedor. */
    public val transcriber: WhisperSpeechTranscriber = WhisperSpeechTranscriber(engine, prompt)

    override val partialCadence: SpeechPartialCadence get() = SpeechPartialCadence.Chunked
    override val replaysOverlap: Boolean get() = false

    override val availability: SpeechAvailability get() = availabilityFor(presence.lastKnown)

    override val availabilityChanges: Flow<SpeechAvailability> =
        if (engine.isSupported) presence.changes.map(::availabilityFor) else flowOf(availability)

    private fun availabilityFor(present: Boolean?): SpeechAvailability = when {
        !engine.isSupported -> SpeechAvailability.Unavailable(SpeechUnavailableReason.PlatformNotSupported)
        present == false -> SpeechAvailability.Unavailable(SpeechUnavailableReason.NoMicrophone)
        else -> SpeechAvailability.Available
    }

    override suspend fun checkAvailability(): SpeechAvailability = withContext(dispatcher) {
        if (engine.isSupported) presence.check()
        availability
    }

    /**
     * Descarga y carga el modelo al activar la voz. Las sesiones también pueden iniciar la preparación.
     * El avance es nulo durante la carga nativa o cuando la preparación aún no tiene una estimación.
     */
    public suspend fun prepare(onPreparing: (Float?) -> Unit = {}): Unit = engine.prepare(onPreparing)

    /** Cancela la preparación de este backend. La siguiente solicitud puede reintentar. */
    public suspend fun cancelPreparation(): Unit = engine.cancelPreparation()

    override fun listen(languageTag: String): Flow<SpeechEvent> = channelFlow<SpeechEvent> {
        val session = Session()
        active.getAndUpdate { session }?.replaced?.complete(Unit)
        try {
            val recognition = async(dispatcher, start = CoroutineStart.LAZY) {
                recognize(
                    session = session,
                    languageTag = languageTag,
                    onPreparing = { trySend(SpeechEvent.Preparing(it)) },
                    emit = { send(it) },
                )
            }
            // La primera cláusula evita arrancar una sesión que ya fue desplazada.
            val result = select {
                session.replaced.onAwait { null }
                recognition.onAwait { it }
            }
            recognition.cancel()
            val terminal = if (result != null && active.compareAndSet(session, null)) {
                result
            } else {
                SpeechEvent.Failure(SpeechError.Replaced)
            }
            send(terminal)
        } finally {
            active.compareAndSet(session, null)
        }
    }.transformWhile { event ->
        emit(event)
        event !is SpeechEvent.Final && event !is SpeechEvent.Failure
    }

    private suspend fun recognize(
        session: Session,
        languageTag: String,
        onPreparing: (Float?) -> Unit,
        emit: suspend (SpeechEvent) -> Unit,
    ): SpeechEvent {
        val language = SpeechLocales.whisperLanguage(languageTag)
            ?: return SpeechEvent.Failure(SpeechError.Unavailable(SpeechUnavailableReason.LanguageNotSupported))
        var preparing = false
        return try {
            val available = awaitBeforeStop(session) {
                if (engine.isSupported) {
                    if (!permissionGranted()) throw MicrophoneDeniedException()
                    presence.check()?.let { throw it }
                }
                availability
            } ?: return SpeechEvent.Failure(SpeechError.NoSpeech)
            if (available is SpeechAvailability.Unavailable) {
                return SpeechEvent.Failure(SpeechError.Unavailable(available.reason))
            }
            preparing = true
            val prepared = awaitBeforeStop(session) {
                prepare(onPreparing)
            }
            val text = if (prepared != null) {
                preparing = false
                dictate(session, language, emit)
            } else {
                null
            }
            if (text.isNullOrBlank()) SpeechEvent.Failure(SpeechError.NoSpeech) else SpeechEvent.Final(text)
        } catch (cancelled: CancellationException) {
            currentCoroutineContext().ensureActive()
            val failure = if (preparing) {
                WhisperSpeechErrors.fromModel(cancelledModelPreparation(cancelled))
            } else {
                WhisperSpeechErrors.fromAudio(cancelled)
            }
            SpeechEvent.Failure(failure)
        } catch (error: Exception) {
            val failure = if (preparing) WhisperSpeechErrors.fromModel(error) else WhisperSpeechErrors.fromAudio(error)
            SpeechEvent.Failure(failure)
        }
    }

    override fun stop(): Unit {
        active.value?.stop?.complete(Unit)
    }

    private suspend fun <T : Any> awaitBeforeStop(session: Session, block: suspend () -> T): T? = supervisorScope {
        if (session.stop.isCompleted) return@supervisorScope null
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
    ): String? = coroutineScope {
        val live = LiveTranscription()
        val transcribe: suspend (FloatArray) -> String = { engine.transcribe(it, language, prompt) }
        val lock = microphone.lock
        val acquired = select {
            session.stop.onAwait { false }
            @Suppress("DEPRECATION") // Permite cancelar la espera sin abrir el micrófono.
            lock.onLock(null) { true }
        }
        if (!acquired) return@coroutineScope null
        val updating = try {
            if (session.stop.isCompleted) return@coroutineScope null
            val stream = withContext(NonCancellable) { microphone.open() }
            try {
                currentCoroutineContext().ensureActive()
                if (session.stop.isCompleted) return@coroutineScope null
                emit(SpeechEvent.Listening)
                val recording = launch { record(stream, live, emit) }
                val updating = launch {
                    var wait = FIRST_LIVE_UPDATE_MS
                    while (isActive) {
                        delay(wait)
                        val start = TimeSource.Monotonic.markNow()
                        val text = try {
                            withContext(NonCancellable) { live.update(transcribe) }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failed: LiveTranscriptionFailure) {
                            throw failed
                        } catch (_: Exception) {
                            // La ventana queda pendiente para la siguiente pasada o para el final.
                            null
                        }
                        if (isActive && !session.stop.isCompleted && !text.isNullOrBlank()) emit(SpeechEvent.Partial(text))
                        wait = liveUpdateDelayMs(start.elapsedNow().inWholeMilliseconds)
                    }
                }
                try {
                    select {
                        session.stop.onAwait { }
                        recording.onJoin { }
                    }
                } finally {
                    withContext(NonCancellable) { recording.cancelAndJoin() }
                }
                updating
            } finally {
                withContext(NonCancellable) { stream.close() }
            }
        } finally {
            lock.unlock()
        }
        updating.cancel()
        emit(SpeechEvent.Transcribing)
        updating.join()
        live.finish(transcribe)
    }

    private suspend fun record(
        audio: PcmAudioStream,
        live: LiveTranscription,
        emit: suspend (SpeechEvent) -> Unit,
    ) {
        val silence = SilenceWatch()
        val voice = VoiceActivityDetector(minLevel = WhisperAudio.VOICE_LEVEL, ratio = 2f)
        val buffer = ByteArray(PcmMicrophone.CHUNK_BYTES)
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = withTimeoutOrNull(PcmMicrophone.SILENCE_LIMIT_MS) { audio.read(buffer) }
                ?: throw MicrophoneSilentException()
            if (read < 0) return
            if (read == 0) {
                delay(10)
                continue
            }
            if (silence.isSilentTooLong(buffer, read)) throw MicrophoneSilentException()
            val samples = WhisperAudio.toFloat(buffer, read)
            val level = WhisperAudio.level(samples)
            val hasVoice = !SilenceWatch.isDigitalSilence(buffer, read) && voice.isVoice(level)
            live.append(samples, hasVoice)
            emit(SpeechEvent.Level(level))
        }
    }
}
