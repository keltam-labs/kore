package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechAudio
import com.keltam.kore.speech.SpeechAudioOwnership
import com.keltam.kore.speech.SpeechEvent
import com.keltam.kore.speech.VoiceActivityDetector
import kotlin.math.sqrt

/**
 * Whisper takes 16 kHz mono `float` samples normalized to [-1, 1]. Converts signed little-endian 16-bit PCM from
 * [PcmMicrophone]. [toWav] builds the WAV file that Llamatik reads.
 */
internal object WhisperAudio {
    const val SAMPLE_RATE = 16_000

    /** Whisper processes at most 30 seconds per pass. Longer sessions use multiple windows. */
    const val WINDOW_SAMPLES = 30 * SAMPLE_RATE

    /** After this point the first silent block closes the window early to avoid splitting words. */
    const val PAUSE_CUT_SAMPLES = 25 * SAMPLE_RATE

    /** Pad short audio with silence because whisper.cpp requires at least one second ("input is too short"). */
    const val MIN_SAMPLES = SAMPLE_RATE + SAMPLE_RATE / 10

    /** Converts the first [length] bytes of little-endian 16-bit PCM to samples in [-1, 1]. */
    fun toFloat(
        pcm: ByteArray,
        length: Int = pcm.size,
    ): FloatArray {
        val count = minOf(
            a = length,
            b = pcm.size,
        ) / 2
        return FloatArray(size = count) { i ->
            val low = pcm[2 * i].toInt() and 0xFF
            val high = pcm[2 * i + 1].toInt()
            ((high shl 8) or low).toShort().toFloat() / 32_768f
        }
    }

    /** Recovers PCM from transcribed clips in order without engine padding. */
    @OptIn(SpeechAudioOwnership::class)
    fun toSpeechAudio(windows: List<FloatArray>): SpeechAudio {
        val pcm = ShortArray(size = windows.sumOf { it.size })
        var offset = 0
        for (window in windows) {
            for (sample in window) pcm[offset++] = toPcmSample(sample = sample).toShort()
        }
        return SpeechAudio.takeOwnership(
            samples = pcm,
            sampleRate = SAMPLE_RATE,
        )
    }

    private fun toPcmSample(sample: Float): Int = (sample * 32_768f).toInt().coerceIn(
        minimumValue = -32_768,
        maximumValue = 32_767,
    )

    /** RMS multiplier for microphone [level]. Normal speech at 0.05 to 0.3 RMS fills the animation. */
    const val LEVEL_GAIN = 4f

    /**
     * Minimum [level] for dictation in addition to the noise threshold from [VoiceActivityDetector]. This corresponds
     * to 0.01 RMS (-40 dBFS). Office noise on a MacBook can reach 0.05 in isolated blocks. Nearby speech starts
     * around 0.1.
     */
    const val VOICE_LEVEL = 0.04f

    /** RMS volume of [samples] from 0 to 1, or 0 for empty input. */
    fun rms(samples: FloatArray): Float {
        if (samples.isEmpty()) {
            return 0f
        }
        var sum = 0.0
        for (sample in samples) sum += sample * sample
        return sqrt(x = sum / samples.size).toFloat()
    }

    /**
     * Level of [samples] for [SpeechEvent.Level] and speech detection. Scales RMS by [LEVEL_GAIN] and clamps it to 0
     * through 1.
     */
    fun level(samples: FloatArray): Float = (rms(samples = samples) * LEVEL_GAIN).coerceIn(
        minimumValue = 0f,
        maximumValue = 1f,
    )

    /** Pads [samples] with silence to at least [MIN_SAMPLES]. */
    fun padToMinimum(samples: FloatArray): FloatArray =
        if (samples.size >= MIN_SAMPLES) samples else samples.copyOf(newSize = MIN_SAMPLES)

    /** Encodes [samples] in the WAV format Llamatik reads (little-endian 16-bit mono PCM at 16 kHz). */
    fun toWav(samples: FloatArray): ByteArray {
        val dataBytes = samples.size * BYTES_PER_SAMPLE
        val wav = ByteArray(size = WAV_HEADER_BYTES + dataBytes)
        var offset = 0

        fun text(value: String) = value.forEach { char -> wav[offset++] = char.code.toByte() }

        fun int(value: Int) = repeat(times = 4) { byte -> wav[offset++] = (value shr (8 * byte)).toByte() }

        fun short(value: Int) = repeat(times = 2) { byte -> wav[offset++] = (value shr (8 * byte)).toByte() }
        text(value = "RIFF")
        int(value = WAV_HEADER_BYTES - 8 + dataBytes)
        text(value = "WAVE")
        text(value = "fmt ")
        int(value = 16) // Size of the remaining block.
        short(value = 1) // PCM
        short(value = 1) // mono
        int(value = SAMPLE_RATE)
        int(value = SAMPLE_RATE * BYTES_PER_SAMPLE)
        short(value = BYTES_PER_SAMPLE)
        short(value = BYTES_PER_SAMPLE * 8)
        text(value = "data")
        int(value = dataBytes)
        samples.forEach { sample -> short(value = toPcmSample(sample = sample)) }
        return wav
    }

    private const val BYTES_PER_SAMPLE = 2

    private const val WAV_HEADER_BYTES = 44
}
