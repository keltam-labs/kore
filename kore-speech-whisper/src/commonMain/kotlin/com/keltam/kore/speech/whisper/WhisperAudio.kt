package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechAudio
import com.keltam.kore.speech.SpeechAudioOwnership
import com.keltam.kore.speech.SpeechEvent
import com.keltam.kore.speech.VoiceActivityDetector
import kotlin.math.sqrt

/**
 * El audio como lo pide Whisper: muestras `float` de 16 kHz, mono, normalizadas a [-1, 1]. El
 * microfono ([PcmMicrophone]) entrega PCM de 16 bits con signo, little endian, y aqui se convierte.
 * Llamatik, en cambio, lee un archivo WAV: [toWav] lo arma.
 */
internal object WhisperAudio {
    const val SAMPLE_RATE = 16_000

    /** Lo mas que Whisper transcribe de una vez: 30 s. Una sesion mas larga se parte en ventanas. */
    const val WINDOW_SAMPLES = 30 * SAMPLE_RATE

    /**
     * Desde cuando una ventana se cierra en la primera pausa (un bloque sin voz) en lugar de esperar a
     * los 30 s: asi el corte cae entre palabras y no a mitad de una.
     */
    const val PAUSE_CUT_SAMPLES = 25 * SAMPLE_RATE

    /**
     * Lo minimo que se le pasa a Whisper: con menos de 1 s, whisper.cpp no transcribe ("input is too
     * short"). El audio mas corto se completa con silencio.
     */
    const val MIN_SAMPLES = SAMPLE_RATE + SAMPLE_RATE / 10

    /** Convierte los primeros [length] bytes de PCM de 16 bits (little endian) a muestras en [-1, 1]. */
    fun toFloat(
        pcm: ByteArray,
        length: Int = pcm.size,
    ): FloatArray {
        val count = minOf(length, pcm.size) / 2
        return FloatArray(count) { i ->
            val low = pcm[2 * i].toInt() and 0xFF
            val high = pcm[2 * i + 1].toInt()
            ((high shl 8) or low).toShort().toFloat() / 32_768f
        }
    }

    /** Recupera el PCM de los tramos transcritos, en orden y sin el relleno del motor. */
    @OptIn(SpeechAudioOwnership::class)
    fun toSpeechAudio(windows: List<FloatArray>): SpeechAudio {
        val pcm = ShortArray(windows.sumOf { it.size })
        var offset = 0
        for (window in windows) {
            for (sample in window) pcm[offset++] = toPcmSample(sample).toShort()
        }
        return SpeechAudio.takeOwnership(pcm, SAMPLE_RATE)
    }

    private fun toPcmSample(sample: Float): Int = (sample * 32_768f).toInt().coerceIn(-32_768, 32_767)

    /**
     * Cuanto se multiplica el RMS para el nivel del microfono ([level]): la voz normal da un RMS
     * de 0,05 a 0,3 y asi llena la animacion.
     */
    const val LEVEL_GAIN = 4f

    /**
     * Desde que nivel ([level]) un bloque puede ser voz en el dictado, ademas de sobresalir del ruido de fondo
     * ([VoiceActivityDetector]): un RMS de 0,01 (-40 dBFS). El ruido de un MacBook en una oficina da hasta ~0,05 en algun
     * bloque suelto; una voz frente al microfono, de 0,1 en adelante.
     */
    const val VOICE_LEVEL = 0.04f

    /** El volumen RMS de [samples], de 0 a 1; 0 sin muestras. */
    fun rms(samples: FloatArray): Float {
        if (samples.isEmpty()) {
            return 0f
        }
        var sum = 0.0
        for (sample in samples) sum += sample * sample
        return sqrt(sum / samples.size).toFloat()
    }

    /** El nivel de [samples] para [SpeechEvent.Level] y el detector de voz: el RMS por [LEVEL_GAIN], de 0 a 1. */
    fun level(samples: FloatArray): Float = (rms(samples) * LEVEL_GAIN).coerceIn(0f, 1f)

    /** [samples], completado con silencio hasta [MIN_SAMPLES] si es mas corto. */
    fun padToMinimum(samples: FloatArray): FloatArray =
        if (samples.size >= MIN_SAMPLES) samples else samples.copyOf(MIN_SAMPLES)

    /** [samples] como archivo WAV: PCM de 16 bits, little endian, mono a 16 kHz, lo unico que lee Llamatik. */
    fun toWav(samples: FloatArray): ByteArray {
        val dataBytes = samples.size * BYTES_PER_SAMPLE
        val wav = ByteArray(WAV_HEADER_BYTES + dataBytes)
        var offset = 0

        fun text(value: String) = value.forEach { char -> wav[offset++] = char.code.toByte() }

        fun int(value: Int) = repeat(4) { byte -> wav[offset++] = (value shr (8 * byte)).toByte() }

        fun short(value: Int) = repeat(2) { byte -> wav[offset++] = (value shr (8 * byte)).toByte() }
        text("RIFF")
        int(WAV_HEADER_BYTES - 8 + dataBytes)
        text("WAVE")
        text("fmt ")
        int(16) // lo que ocupa el resto de este bloque
        short(1) // PCM
        short(1) // mono
        int(SAMPLE_RATE)
        int(SAMPLE_RATE * BYTES_PER_SAMPLE)
        short(BYTES_PER_SAMPLE)
        short(BYTES_PER_SAMPLE * 8)
        text("data")
        int(dataBytes)
        samples.forEach { sample -> short(toPcmSample(sample)) }
        return wav
    }

    private const val BYTES_PER_SAMPLE = 2

    private const val WAV_HEADER_BYTES = 44
}
