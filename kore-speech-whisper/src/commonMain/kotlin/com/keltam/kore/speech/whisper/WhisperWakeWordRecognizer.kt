package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechAvailability
import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.SpeechEvent
import com.keltam.kore.speech.SpeechUnavailableReason
import com.keltam.kore.speech.WakeWord
import com.keltam.kore.speech.WakeWordMatcher
import com.keltam.kore.speech.WakeWordRecognizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Entrega de inmediato el tramo que contiene la frase de activación y una orden, y solo une tramos si la frase llega sola.
 * Para una orden larga, di la frase y la orden de corrido o di la frase sola y luego la orden.
 */
internal class WhisperWakeWordRecognizer(
    private val engine: WhisperEngine,
    private val microphone: PcmMicrophone,
    permissionGranted: suspend () -> Boolean,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) : WakeWordRecognizer {
    private val policy = WhisperRecognitionPolicy(engine, microphone, permissionGranted)

    override val availability: SpeechAvailability get() = policy.availability

    override suspend fun checkAvailability(): SpeechAvailability = withContext(dispatcher) {
        policy.checkAvailability()
    }

    override fun listen(wakeWord: WakeWord, languageTag: String): Flow<SpeechEvent> = channelFlow {
        val terminal = withContext(dispatcher) {
            recognize(
                wakeWord, languageTag,
                onPreparing = { trySend(SpeechEvent.Preparing(it)) },
                emit = { send(it) },
            )
        }
        send(terminal)
    }

    private suspend fun recognize(
        wakeWord: WakeWord,
        languageTag: String,
        onPreparing: (Float?) -> Unit,
        emit: suspend (SpeechEvent) -> Unit,
    ): SpeechEvent {
        val language = SpeechLocales.whisperLanguage(languageTag)
            ?: return SpeechEvent.Failure(SpeechError.Unavailable(SpeechUnavailableReason.LanguageNotSupported))
        return try {
            val available = policy.checkListeningAvailability()
            if (available is SpeechAvailability.Unavailable) {
                return SpeechEvent.Failure(SpeechError.Unavailable(available.reason))
            }
            microphone.lock.withLock {
                val stream = withContext(NonCancellable) { microphone.open() }
                try {
                    currentCoroutineContext().ensureActive()
                    emit(SpeechEvent.Listening)
                    listenForPhrase(stream, wakeWord, language, onPreparing, emit)
                } finally {
                    withContext(NonCancellable) { stream.close() }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            SpeechEvent.Failure(WhisperSpeechErrors.fromAudio(error))
        }
    }

    private suspend fun listenForPhrase(
        stream: PcmAudioStream,
        wakeWord: WakeWord,
        language: String,
        onPreparing: (Float?) -> Unit,
        emit: suspend (SpeechEvent) -> Unit,
    ): SpeechEvent = coroutineScope {
        val matcher = WakeWordMatcher(wakeWord)
        val clips = ClipQueue()
        val recording = launch {
            try {
                record(stream, clips)
            } catch (overflow: CommandAudioOverflowException) {
                // La llamada nativa puede tardar en atender la cancelación. El cierre es idempotente.
                withContext(NonCancellable) { stream.close() }
                throw overflow
            } finally {
                clips.close()
            }
        }
        try {
            var prepared = false
            val transcription = ClipTranscription(language)
            for (pending in clips.phrases) {
                val clip = pending.audio.await()
                if (!prepared) {
                    try {
                        engine.prepare(onPreparing)
                    } catch (error: Exception) {
                        return@coroutineScope WhisperSpeechErrors.recognitionFailure(error, preparing = true)
                    }
                    prepared = true
                    emit(SpeechEvent.Listening)
                }
                val text = transcription.transcribe(clip.samples) ?: continue
                val match = matcher.find(text) ?: continue
                val audio = WhisperAudio.toSpeechAudio(listOf(clip.samples))
                if (match.command != null) return@coroutineScope SpeechEvent.Final(text, audio)
                clips.beginCommand()
                emit(SpeechEvent.Partial(text, audio))
                val commandAudio = mutableListOf<FloatArray>()
                val command = awaitCommand(clips, matcher, transcription, commandAudio)
                    ?: return@coroutineScope SpeechEvent.Final(text, audio)

                val joined = "$text $command"
                // Las frases que solo valen por sí solas necesitan el saludo al añadir una orden.
                val final = if (matcher.find(joined)?.command == command) {
                    joined
                } else {
                    "${wakeWord.greeting} ${wakeWord.name} $command"
                }
                return@coroutineScope SpeechEvent.Final(final, WhisperAudio.toSpeechAudio(listOf(clip.samples) + commandAudio))
            }
            SpeechEvent.Failure(SpeechError.NoSpeech)
        } finally {
            recording.cancel()
        }
    }

    private suspend fun awaitCommand(
        clips: ClipQueue,
        matcher: WakeWordMatcher,
        transcription: ClipTranscription,
        commandAudio: MutableList<FloatArray>,
    ): String? {
        var command: String? = null
        var limit: ComparableTimeMark? = null
        var deadline = timeSource.markNow() + COMMAND_WINDOW
        var restarted = false
        while (true) {
            val pending = clips.receiveCommandBefore(deadline) ?: break
            val clip = clips.takeAudio(pending)
            val text = transcription.transcribe(clip.samples)?.trim { !it.isLetterOrDigit() }
            if (text.isNullOrEmpty()) continue

            val match = matcher.find(text)
            if (match != null && match.command == null) {
                if (command == null && !restarted) {
                    deadline = timeSource.markNow() + COMMAND_WINDOW
                    restarted = true
                }
                continue
            }

            if (match?.command != null) commandAudio.clear()
            commandAudio += clip.samples
            command = match?.command ?: command?.let { "$it $text" } ?: text
            val clipLimit = limit ?: (pending.startedAt + COMMAND_LIMIT).also {
                clips.limitCommand(it)
                limit = it
            }
            if (clip.lastVoiceAt >= clipLimit) break
            deadline = minOf(clipLimit, clip.lastVoiceAt + COMMAND_PAUSE)
        }
        return command
    }

    private inner class ClipTranscription(private val language: String) {
        private var consecutiveFailures = 0

        suspend fun transcribe(samples: FloatArray): String? = try {
            WhisperText.clean(engine.transcribeClip(samples, language)).also { consecutiveFailures = 0 }
        } catch (error: Exception) {
            val clipFailure = error is WhisperWavWriteException || error is WhisperClipInferenceException
            if (!clipFailure || ++consecutiveFailures >= MAX_CONSECUTIVE_CLIP_FAILURES) throw error
            null
        }
    }

    private class ClipQueue {
        val phrases = Channel<PendingClip>(capacity = 2, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        private val commands = Channel<PendingClip>(capacity = 32)
        private var pendingSamples = 0
        private val lock = Mutex()
        private var capturingCommand = false
        private var commandLimit: ComparableTimeMark? = null

        /** Transfiere en orden los tramos acumulados mientras Whisper reconoce la activación. */
        suspend fun beginCommand() = lock.withLock {
            capturingCommand = true
            while (true) {
                val next = phrases.tryReceive()
                val pending = next.getOrNull()
                if (pending == null) {
                    if (next.isClosed) commands.close()
                    break
                }
                enqueueCommand(pending)
            }
        }

        suspend fun limitCommand(limit: ComparableTimeMark) = lock.withLock { commandLimit = limit }

        suspend fun add(clip: PendingClip): Boolean = lock.withLock {
            val limit = commandLimit
            if (limit != null && clip.startedAt >= limit) return@withLock false
            if (!capturingCommand) return@withLock phrases.trySend(clip).isSuccess
            enqueueCommand(clip)
            true
        }

        /** Bajo el bloqueo, reserva un lugar y cuenta el PCM si el tramo ya está completo. */
        private fun enqueueCommand(pending: PendingClip) {
            pending.isCommand = true
            if (!commands.trySend(pending).isSuccess) throw CommandAudioOverflowException()
            countSamples(pending.sampleCount)
        }

        private fun countSamples(size: Int) {
            pendingSamples += size
            if (pendingSamples > MAX_PENDING_SAMPLES) throw CommandAudioOverflowException()
        }

        suspend fun complete(pending: PendingClip, clip: VoiceClip) {
            lock.withLock {
                pending.sampleCount = clip.samples.size
                if (pending.isCommand) countSamples(pending.sampleCount)
            }
            pending.audio.complete(clip)
        }

        suspend fun takeAudio(pending: PendingClip): VoiceClip {
            val clip = pending.audio.await()
            lock.withLock { pendingSamples -= clip.samples.size }
            return clip
        }

        suspend fun receiveCommandBefore(deadline: ComparableTimeMark): PendingClip? {
            val clip = commands.tryReceive().getOrNull()
                ?: withTimeoutOrNull(-deadline.elapsedNow()) { commands.receiveCatching().getOrNull() }
            return clip?.takeIf { it.startedAt < deadline }
        }

        suspend fun close() = lock.withLock {
            // Si la grabación termina antes de la activación, beginCommand aún transfiere la cola.
            phrases.close()
            if (capturingCommand) commands.close()
        }
    }

    private class PendingClip(val startedAt: ComparableTimeMark) {
        var sampleCount = 0
        var isCommand = false
        val audio = CompletableDeferred<VoiceClip>()
    }

    private class VoiceClip(val samples: FloatArray, val lastVoiceAt: ComparableTimeMark)

    private suspend fun record(stream: PcmAudioStream, clips: ClipQueue) {
        val voice = WhisperVoiceActivity()
        val silence = SilenceWatch()
        val clipper = WakeWordClipper()
        val buffer = ByteArray(PcmMicrophone.CHUNK_BYTES)
        var pending: PendingClip? = null
        var lastVoiceAt = timeSource.markNow()
        while (true) {
            currentCoroutineContext().ensureActive()
            val size = stream.readWithTimeout(buffer)
            if (size < 0) break
            if (size == 0) {
                delay(10)
                continue
            }
            if (silence.isSilentTooLong(buffer, size)) throw MicrophoneSilentException()
            val samples = WhisperAudio.toFloat(buffer, size)
            val hasVoice = voice.isVoice(buffer, size, WhisperAudio.level(samples))
            // Anuncia el inicio para aceptar órdenes que terminan después de la ventana.
            if (hasVoice) {
                lastVoiceAt = timeSource.markNow()
                if (pending == null) {
                    pending = PendingClip(lastVoiceAt)
                    if (!clips.add(pending)) break
                }
            }
            clipper.append(samples, hasVoice)?.let { samplesInClip ->
                clips.complete(checkNotNull(pending), VoiceClip(samplesInClip, lastVoiceAt))
                pending = null
            }
        }
        clipper.finish()?.let { clips.complete(checkNotNull(pending), VoiceClip(it, lastVoiceAt)) }
    }

    private companion object {
        /** Tiempo para que empiece la orden después de reconocer una activación sin orden. */
        val COMMAND_WINDOW = 3.seconds

        /** Pausa máxima desde la última voz para añadir otro tramo a la orden. */
        val COMMAND_PAUSE = 1.seconds

        /** Límite de captura desde el primer tramo que contiene la orden. */
        val COMMAND_LIMIT = 10.seconds

        /** Diez segundos de orden más margen para un tramo entero de hasta nueve segundos y el audio previo. */
        const val MAX_PENDING_SAMPLES = 20 * WhisperAudio.SAMPLE_RATE

        /** Una racha de fallos de tramo indica que la escucha no puede avanzar. */
        const val MAX_CONSECUTIVE_CLIP_FAILURES = 3
    }
}
