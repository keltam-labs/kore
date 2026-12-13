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
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Escucha tramos de voz con Whisper y solo entrega la transcripción que activa la escucha. */
internal class WhisperWakeWordRecognizer(
    private val engine: WhisperEngine,
    private val microphone: PcmMicrophone,
    permissionGranted: suspend () -> Boolean,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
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
        val clips = Channel<CompletableDeferred<FloatArray>>(capacity = 2, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        val recording = launch {
            try {
                record(stream, clips)
            } finally {
                clips.close()
            }
        }
        try {
            var prepared = false
            for (pending in clips) {
                val clip = pending.await()
                if (!prepared) {
                    try {
                        engine.prepare(onPreparing)
                    } catch (error: Exception) {
                        return@coroutineScope WhisperSpeechErrors.recognitionFailure(error, preparing = true)
                    }
                    prepared = true
                    emit(SpeechEvent.Listening)
                }
                val text = transcribe(clip, language) ?: continue
                val match = matcher.find(text) ?: continue
                val final = if (match.command == null) {
                    val command = awaitCommand(clips, language)
                    val joined = "$text $command"
                    when {
                        command == null -> text
                        matcher.find(joined)?.command == command -> joined
                        // Las frases que solo valen por sí solas necesitan el saludo al añadir una orden.
                        else -> "${wakeWord.greeting} ${wakeWord.name} $command"
                    }
                } else {
                    text
                }
                return@coroutineScope SpeechEvent.Final(final)
            }
            SpeechEvent.Failure(SpeechError.NoSpeech)
        } finally {
            recording.cancel()
            clips.cancel()
        }
    }

    private suspend fun awaitCommand(
        clips: Channel<CompletableDeferred<FloatArray>>,
        language: String,
    ): String? = coroutineScope {
        val deadline = async { delay(COMMAND_WINDOW_MS) }
        try {
            while (true) {
                val pending = select<CompletableDeferred<FloatArray>?> {
                    deadline.onAwait { null }
                    clips.onReceiveCatching { it.getOrNull() }
                } ?: break
                val command = transcribe(pending.await(), language)?.trim { !it.isLetterOrDigit() }
                if (!command.isNullOrEmpty()) return@coroutineScope command
            }
            null
        } finally {
            deadline.cancel()
        }
    }

    private suspend fun transcribe(clip: FloatArray, language: String): String? = try {
        engine.transcribe(clip, language, prompt = "")
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private suspend fun record(stream: PcmAudioStream, clips: Channel<CompletableDeferred<FloatArray>>) {
        val voice = WhisperVoiceActivity()
        val silence = SilenceWatch()
        val clipper = WakeWordClipper()
        val buffer = ByteArray(PcmMicrophone.CHUNK_BYTES)
        var pending: CompletableDeferred<FloatArray>? = null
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
            if (hasVoice && pending == null) {
                pending = CompletableDeferred<FloatArray>().also { clips.trySend(it) }
            }
            clipper.append(samples, hasVoice)?.let {
                pending?.complete(it)
                pending = null
            }
        }
        clipper.finish()?.let { pending?.complete(it) }
    }

    private companion object {
        /** Tiempo para que empiece la orden después de reconocer una activación sin orden. */
        const val COMMAND_WINDOW_MS = 3_000L
    }
}
