package com.keltam.kore.speech.whisper

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** Lee y analiza bloques hasta el fin del audio o hasta que el consumidor deja de necesitarlos. */
internal suspend fun PcmAudioStream.readBlocks(
    consume: suspend (samples: FloatArray, level: Float, hasVoice: Boolean) -> Boolean,
) {
    val silence = SilenceWatch()
    val voice = WhisperVoiceActivity()
    val buffer = ByteArray(PcmMicrophone.CHUNK_BYTES)
    while (true) {
        currentCoroutineContext().ensureActive()
        val read = readWithTimeout(buffer)
        if (read < 0) {
            return
        }
        if (read == 0) {
            delay(10)
            continue
        }
        if (silence.isSilentTooLong(buffer, read)) {
            throw MicrophoneSilentException()
        }
        val samples = WhisperAudio.toFloat(buffer, read)
        val level = WhisperAudio.level(samples)
        val hasVoice = voice.isVoice(buffer, read, level)
        if (!consume(samples, level, hasVoice)) {
            return
        }
    }
}
