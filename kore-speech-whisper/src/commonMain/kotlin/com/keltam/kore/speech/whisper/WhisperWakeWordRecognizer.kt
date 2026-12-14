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
            val clip = pending.audio.await()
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
            val clipFailure = error is WhisperWavWriteException ||
                (error is WhisperException && error.message.orEmpty().startsWith("ERROR:"))
            if (!clipFailure || ++consecutiveFailures >= MAX_CONSECUTIVE_CLIP_FAILURES) throw error
            null
        }
    }

    private class ClipQueue {
        val phrases = Channel<PendingClip>(capacity = 2, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        private val commands = Channel<PendingClip>(Channel.UNLIMITED)
        private val lock = Mutex()
        private var capturingCommand = false
        private var commandLimit: ComparableTimeMark? = null

        suspend fun beginCommand() = lock.withLock { capturingCommand = true }

        suspend fun limitCommand(limit: ComparableTimeMark) = lock.withLock { commandLimit = limit }

        suspend fun add(clip: PendingClip): Boolean = lock.withLock {
            val limit = commandLimit
            if (limit != null && clip.startedAt >= limit) return@withLock false
            val channel = if (capturingCommand) commands else phrases
            channel.trySend(clip).isSuccess
        }

        suspend fun receiveCommandBefore(deadline: ComparableTimeMark): PendingClip? {
            // Consume primero los tramos que ya estaban en cola al detectar la frase.
            val clip = phrases.tryReceive().getOrNull()
                ?: commands.tryReceive().getOrNull()
                ?: withTimeoutOrNull(-deadline.elapsedNow()) { commands.receiveCatching().getOrNull() }
            return clip?.takeIf { it.startedAt < deadline }
        }

        fun close() {
            phrases.close()
            commands.close()
        }
    }

    private class PendingClip(val startedAt: ComparableTimeMark) {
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
            clipper.append(samples, hasVoice)?.let {
                pending?.audio?.complete(VoiceClip(it, lastVoiceAt))
                pending = null
            }
        }
        clipper.finish()?.let { pending?.audio?.complete(VoiceClip(it, lastVoiceAt)) }
    }

    private companion object {
        /** Tiempo para que empiece la orden después de reconocer una activación sin orden. */
        val COMMAND_WINDOW = 3.seconds

        /** Pausa máxima desde la última voz para añadir otro tramo a la orden. */
        val COMMAND_PAUSE = 1.seconds

        /** Límite de captura desde el primer tramo que contiene la orden. */
        val COMMAND_LIMIT = 10.seconds

        /** Una racha de fallos de tramo indica que la escucha no puede avanzar. */
        const val MAX_CONSECUTIVE_CLIP_FAILURES = 3
    }
}
