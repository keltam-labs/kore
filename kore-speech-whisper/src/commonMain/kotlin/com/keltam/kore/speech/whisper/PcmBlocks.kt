package com.keltam.kore.speech.whisper

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** Reads and analyzes blocks until audio ends or the consumer stops requesting them. */
internal suspend fun PcmAudioStream.readBlocks(
    consume: suspend (samples: FloatArray, level: Float, hasVoice: Boolean) -> Boolean,
) {
    val silence = SilenceWatch()
    val voice = WhisperVoiceActivity()
    val buffer = ByteArray(size = PcmMicrophone.CHUNK_BYTES)
    while (true) {
        currentCoroutineContext().ensureActive()
        val read = readWithTimeout(buffer = buffer)
        if (read < 0) {
            return
        }
        if (read == 0) {
            delay(timeMillis = 10)
            continue
        }
        if (silence.isSilentTooLong(
                buffer = buffer,
                length = read,
            )
        ) {
            throw MicrophoneSilentException()
        }
        val samples = WhisperAudio.toFloat(
            pcm = buffer,
            length = read,
        )
        val level = WhisperAudio.level(samples = samples)
        val hasVoice = voice.isVoice(
            buffer = buffer,
            size = read,
            level = level,
        )
        if (!consume(samples, level, hasVoice)) {
            return
        }
    }
}
