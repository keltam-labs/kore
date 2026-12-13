package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechAvailability
import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.SpeechEvent
import com.keltam.kore.speech.SpeechUnavailableReason
import com.keltam.kore.speech.VoiceActivityDetector
import com.keltam.kore.speech.WakeWord
import com.keltam.kore.speech.WakeWordMatcher
import com.keltam.kore.speech.WakeWordRecognizer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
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
        val matcher = WakeWordMatcher(wakeWord)
        val terminal = withContext(dispatcher) {
            recognize(
                wakeWord, languageTag, matcher,
                onPreparing = { trySend(SpeechEvent.Preparing(it)) },
                emit = { send(it) },
            )
        }
        send(terminal)
    }

    private suspend fun recognize(
        wakeWord: WakeWord,
        languageTag: String,
        matcher: WakeWordMatcher,
        onPreparing: (Float?) -> Unit,
        emit: suspend (SpeechEvent) -> Unit,
    ): SpeechEvent {
        val language = SpeechLocales.whisperLanguage(languageTag)
            ?: return SpeechEvent.Failure(SpeechError.Unavailable(SpeechUnavailableReason.LanguageNotSupported))
        var preparing = false
        return try {
            val available = policy.checkListeningAvailability()
            if (available is SpeechAvailability.Unavailable) {
                return SpeechEvent.Failure(SpeechError.Unavailable(available.reason))
            }
            val text = microphone.lock.withLock {
                val stream = withContext(NonCancellable) { microphone.open() }
                try {
                    currentCoroutineContext().ensureActive()
                    emit(SpeechEvent.Listening)
                    var prepared = false
                    listenForPhrase(stream) { clip ->
                        if (!prepared) {
                            preparing = true
                            engine.prepare(onPreparing)
                            prepared = true
                            preparing = false
                            emit(SpeechEvent.Listening)
                        }
                        engine.transcribe(clip, language, wakeWord.phraseHint).takeIf { matcher.find(it) != null }
                    }
                } finally {
                    withContext(NonCancellable) { stream.close() }
                }
            }
            if (text == null) SpeechEvent.Failure(SpeechError.NoSpeech) else SpeechEvent.Final(text)
        } catch (error: Exception) {
            WhisperSpeechErrors.recognitionFailure(error, preparing)
        }
    }

    private suspend fun listenForPhrase(
        stream: PcmAudioStream,
        transcribe: suspend (FloatArray) -> String?,
    ): String? = coroutineScope {
        val clips = Channel<FloatArray>(capacity = 2, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        val recording = launch {
            try {
                record(stream, clips)
            } finally {
                clips.close()
            }
        }
        try {
            for (clip in clips) {
                transcribe(clip)?.let { return@coroutineScope it }
            }
            null
        } finally {
            recording.cancel()
            clips.cancel()
        }
    }

    private suspend fun record(stream: PcmAudioStream, clips: Channel<FloatArray>) {
        val voice = VoiceActivityDetector()
        val silence = SilenceWatch()
        val clipper = WakeWordClipper()
        val buffer = ByteArray(PcmMicrophone.CHUNK_BYTES)
        while (true) {
            currentCoroutineContext().ensureActive()
            val size = stream.read(buffer)
            if (size < 0) break
            if (size == 0) continue
            if (silence.isSilentTooLong(buffer, size)) throw MicrophoneSilentException()
            val samples = WhisperAudio.toFloat(buffer, size)
            clipper.append(samples, voice.isVoice(WhisperAudio.level(samples)))?.let { clips.trySend(it) }
        }
        clipper.finish()?.let { clips.trySend(it) }
    }
}
