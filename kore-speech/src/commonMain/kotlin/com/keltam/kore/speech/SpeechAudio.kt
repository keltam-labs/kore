package com.keltam.kore.speech

/**
 * Audio del tramo reconocido dentro de una sesión, en PCM mono de 16 bits con signo.
 * [samples] contiene las muestras en orden de captura y [sampleRate] su frecuencia en Hz.
 */
public class SpeechAudio(samples: ShortArray, public val sampleRate: Int) {
    private val pcm = samples.copyOf()

    /** Copia de las muestras PCM del tramo reconocido. */
    public val samples: ShortArray get() = pcm.copyOf()

    override fun equals(other: Any?): Boolean =
        other is SpeechAudio && sampleRate == other.sampleRate && pcm.contentEquals(other.pcm)

    override fun hashCode(): Int = 31 * sampleRate + pcm.contentHashCode()
}
