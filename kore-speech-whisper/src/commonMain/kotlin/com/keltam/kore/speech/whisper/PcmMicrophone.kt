package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.VoiceActivityDetector
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Device microphone supplying signed little-endian 16-bit mono PCM at 16 kHz in 100 ms blocks ([CHUNK_BYTES]).
 * [WhisperAudio] converts it for Whisper. Failures use the exceptions in `SpeechFailures.kt`.
 */
internal interface PcmMicrophone {
    /** Only one reader at a time. Each session waits for the previous one to release the microphone. */
    val lock: Mutex

    /** Checks for an audio input without opening the microphone. */
    fun isAvailable(): Boolean

    /** Opens the microphone and starts recording. */
    suspend fun open(): PcmAudioStream

    companion object {
        /** Bytes per read for 100 ms of audio (16,000 samples/s × 2 bytes × 0.1 s). */
        const val CHUNK_BYTES = 3_200

        /**
         * Initial digital silence allowed before reporting [MicrophoneSilentException]. The long timeout accommodates
         * zero samples while macOS displays the first permission prompt.
         */
        const val SILENCE_LIMIT_MS = 10_000L

        /** Duration of [bytes] bytes of audio in milliseconds. */
        fun durationMs(bytes: Long): Long = bytes * 1_000 / (WhisperAudio.SAMPLE_RATE * 2L)
    }
}

/** Open microphone from [PcmMicrophone.open]. */
internal interface PcmAudioStream {
    /** Suspends until the next block arrives in [buffer]. Returns the byte count or -1 at end of input. */
    suspend fun read(buffer: ByteArray): Int

    /** Stops recording and releases the microphone. Safe to repeat and may interrupt a pending [read]. */
    suspend fun close()
}

/** Bounds the wait for a block if the microphone stops supplying audio. */
internal suspend fun PcmAudioStream.readWithTimeout(buffer: ByteArray): Int =
    withTimeoutOrNull(timeMillis = PcmMicrophone.SILENCE_LIMIT_MS) { read(buffer = buffer) }
        ?: throw MicrophoneSilentException()

/** Applies the Whisper threshold and excludes digital silence from detection. */
internal class WhisperVoiceActivity {
    private val detector = VoiceActivityDetector(
        minLevel = WhisperAudio.VOICE_LEVEL,
        ratio = 2f,
    )

    fun isVoice(
        buffer: ByteArray,
        size: Int,
        level: Float,
    ): Boolean = !SilenceWatch.isDigitalSilence(
        buffer = buffer,
        length = size,
    ) && detector.isVoice(level = level)
}

/** Monitors initial digital silence up to [PcmMicrophone.SILENCE_LIMIT_MS] and stops at the first nonzero sample. */
internal class SilenceWatch(
    private val limitMs: Long = PcmMicrophone.SILENCE_LIMIT_MS,
) {
    private var silentBytes = 0L
    private var heardSignal = false

    /**
     * Counts [length] bytes from [buffer]. Returns true if silence exceeds the limit due to missing permission, mute
     * or zero volume.
     */
    fun isSilentTooLong(
        buffer: ByteArray,
        length: Int,
    ): Boolean {
        if (heardSignal) {
            return false
        }
        if (!isDigitalSilence(
                buffer = buffer,
                length = length,
            )
        ) {
            heardSignal = true
            return false
        }
        silentBytes += length
        return PcmMicrophone.durationMs(bytes = silentBytes) >= limitMs
    }

    companion object {
        /** Whether the first [length] bytes of [buffer] are all zero. */
        fun isDigitalSilence(
            buffer: ByteArray,
            length: Int,
        ): Boolean {
            for (i in 0 until minOf(
                a = length,
                b = buffer.size,
            )) {
                if (buffer[i] != 0.toByte()) {
                    return false
                }
            }
            return true
        }
    }
}
