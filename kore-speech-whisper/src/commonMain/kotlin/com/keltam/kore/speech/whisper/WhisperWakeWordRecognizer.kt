package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechAvailability
import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.SpeechEvent
import com.keltam.kore.speech.SpeechUnavailableReason
import com.keltam.kore.speech.WakeWord
import com.keltam.kore.speech.WakeWordMatcher
import com.keltam.kore.speech.WakeWordRecognizer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
    private val policy =
        WhisperRecognitionPolicy(
            engine = engine,
            microphone = microphone,
            permissionGranted = permissionGranted,
        )

    override val availability: SpeechAvailability get() = policy.availability

    override suspend fun checkAvailability(): SpeechAvailability = withContext(context = dispatcher) {
        policy.checkAvailability()
    }

    override fun listen(
        wakeWord: WakeWord,
        languageTag: String,
    ): Flow<SpeechEvent> = channelFlow {
        val terminal = withContext(context = dispatcher) {
            recognize(
                wakeWord = wakeWord,
                languageTag = languageTag,
                onPreparing = { trySend(element = SpeechEvent.Preparing(progress = it)) },
                emit = { send(element = it) },
            )
        }
        send(element = terminal)
    }

    private suspend fun recognize(
        wakeWord: WakeWord,
        languageTag: String,
        onPreparing: (Float?) -> Unit,
        emit: suspend (SpeechEvent) -> Unit,
    ): SpeechEvent {
        val language = SpeechLocales.whisperLanguage(tag = languageTag)
            ?: return SpeechEvent.Failure(
                error = SpeechError.Unavailable(reason = SpeechUnavailableReason.LanguageNotSupported),
            )
        return try {
            val available = policy.checkListeningAvailability()
            if (available is SpeechAvailability.Unavailable) {
                return SpeechEvent.Failure(error = SpeechError.Unavailable(reason = available.reason))
            }
            microphone.lock.withLock {
                val stream = withContext(context = NonCancellable) { microphone.open() }
                try {
                    currentCoroutineContext().ensureActive()
                    emit(SpeechEvent.Listening)
                    listenForPhrase(
                        stream = stream,
                        wakeWord = wakeWord,
                        language = language,
                        onPreparing = onPreparing,
                        emit = emit,
                    )
                } finally {
                    withContext(context = NonCancellable) { stream.close() }
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            SpeechEvent.Failure(error = WhisperSpeechErrors.fromAudio(error = error))
        }
    }

    private suspend fun listenForPhrase(
        stream: PcmAudioStream,
        wakeWord: WakeWord,
        language: String,
        onPreparing: (Float?) -> Unit,
        emit: suspend (SpeechEvent) -> Unit,
    ): SpeechEvent = coroutineScope {
        val matcher = WakeWordMatcher(wakeWord = wakeWord)
        val clips = WakeWordClipQueue()
        val recording = launch {
            try {
                stream.readBlocks { samples, _, hasVoice ->
                    clips.append(
                        samples = samples,
                        hasVoice = hasVoice,
                        now = timeSource.markNow(),
                    )
                }
                clips.finish()
            } catch (error: CommandAudioOverflowException) {
                withContext(context = NonCancellable) { stream.close() }
                throw error
            } finally {
                clips.close()
            }
        }
        try {
            var prepared = false
            val transcription = ClipTranscription(language = language)
            var pending = clips.receiveCandidate()
            while (pending != null) {
                val clip = pending.audio.await()
                if (!prepared) {
                    try {
                        engine.prepare(onPreparing = onPreparing)
                    } catch (error: Exception) {
                        return@coroutineScope WhisperSpeechErrors.recognitionFailure(
                            error = error,
                            preparing = true,
                        )
                    }
                    prepared = true
                    emit(SpeechEvent.Listening)
                }
                val text = transcription.transcribe(samples = clip.samples)
                val match = text?.let { matcher.find(text = it) }
                if (match == null) {
                    pending = clips.discardAndReceiveNextCandidate()
                    continue
                }
                val audio = WhisperAudio.toSpeechAudio(windows = listOf(element = clip.samples))
                clips.confirmActivation(hasCommand = match.command != null)
                if (match.command != null) {
                    return@coroutineScope SpeechEvent.Final(
                        text = text,
                        audio = audio,
                    )
                }
                emit(
                    SpeechEvent.Partial(
                        text = text,
                        audio = audio,
                    ),
                )
                val commandAudio = mutableListOf<FloatArray>()
                val command =
                    awaitCommand(
                        clips = clips,
                        matcher = matcher,
                        transcription = transcription,
                        commandAudio = commandAudio,
                    )
                        ?: return@coroutineScope SpeechEvent.Final(
                            text = text,
                            audio = audio,
                        )

                val joined = "$text $command"
                // Las frases que solo valen por sí solas necesitan el saludo al añadir una orden.
                val final = if (matcher.find(text = joined)?.command == command) {
                    joined
                } else {
                    "${wakeWord.greeting} ${wakeWord.name} $command"
                }
                return@coroutineScope SpeechEvent.Final(
                    text = final,
                    audio = WhisperAudio.toSpeechAudio(windows = listOf(element = clip.samples) + commandAudio),
                )
            }
            SpeechEvent.Failure(error = SpeechError.NoSpeech)
        } catch (error: CommandAudioOverflowException) {
            withContext(context = NonCancellable) { stream.close() }
            throw error
        } finally {
            recording.cancel()
        }
    }

    private suspend fun awaitCommand(
        clips: WakeWordClipQueue,
        matcher: WakeWordMatcher,
        transcription: ClipTranscription,
        commandAudio: MutableList<FloatArray>,
    ): String? {
        var command: String? = null
        var limit: ComparableTimeMark? = null
        var deadline = timeSource.markNow() + COMMAND_WINDOW
        var restarted = false
        while (true) {
            val pending = clips.receiveCommandBefore(deadline = deadline) ?: break
            val clip = pending.audio.await()
            val text = transcription.transcribe(samples = clip.samples)?.trim { !it.isLetterOrDigit() }
            if (text.isNullOrEmpty()) {
                continue
            }

            val match = matcher.find(text = text)
            if (match != null && match.command == null) {
                if (command == null && !restarted) {
                    deadline = timeSource.markNow() + COMMAND_WINDOW
                    restarted = true
                }
                continue
            }

            if (match?.command != null) {
                commandAudio.clear()
            }
            commandAudio += clip.samples
            command = match?.command ?: command?.let { "$it $text" } ?: text
            val clipLimit = limit ?: (pending.startedAt + COMMAND_LIMIT).also {
                clips.limitCommand(limit = it)
                limit = it
            }
            if (clip.lastVoiceAt >= clipLimit) {
                break
            }
            deadline = minOf(
                a = clipLimit,
                b = clip.lastVoiceAt + COMMAND_PAUSE,
            )
        }
        return command
    }

    private inner class ClipTranscription(
        private val language: String,
    ) {
        private var consecutiveFailures = 0

        suspend fun transcribe(samples: FloatArray): String? = try {
            WhisperText
                .clean(
                    raw = infer(
                        samples = samples,
                        language = language,
                    ),
                ).also { consecutiveFailures = 0 }
        } catch (error: Exception) {
            val clipFailure = error is WhisperWavWriteException || error is WhisperClipInferenceException
            if (!clipFailure || ++consecutiveFailures >= MAX_CONSECUTIVE_CLIP_FAILURES) {
                throw error
            }
            null
        }
    }

    /** La llamada nativa puede seguir en curso al cancelar la espera. */
    private suspend fun infer(
        samples: FloatArray,
        language: String,
    ): String {
        val inference = CoroutineScope(context = dispatcher).async {
            engine.transcribeClip(
                samples = samples,
                language = language,
            )
        }
        return try {
            inference.await()
        } finally {
            inference.cancel()
        }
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
