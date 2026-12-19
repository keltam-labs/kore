package com.keltam.kore.speech

/**
 * Audio del tramo reconocido dentro de una sesión, en PCM mono de 16 bits con signo.
 * Las muestras están en orden de captura, a [sampleRate] Hz. Puede haber huecos:
 * se omiten las ventanas sin voz.
 * El constructor público copia las muestras que recibe.
 */
public class SpeechAudio internal constructor(
    samples: ShortArray,
    public val sampleRate: Int,
    takeOwnership: Boolean,
) {
    private val pcm = if (takeOwnership) samples else samples.copyOf()

    public constructor(samples: ShortArray, sampleRate: Int) : this(
        samples = samples,
        sampleRate = sampleRate,
        takeOwnership = false,
    )

    /** Número de muestras PCM. */
    public val size: Int get() = pcm.size

    /** Devuelve una copia de las muestras PCM. */
    public fun toShortArray(): ShortArray = pcm.copyOf()

    public companion object {
        /** Transfiere [samples] al resultado. El motor debe dejar de usar el arreglo. */
        @SpeechAudioOwnership
        public fun takeOwnership(
            samples: ShortArray,
            sampleRate: Int,
        ): SpeechAudio = SpeechAudio(
            samples = samples,
            sampleRate = sampleRate,
            takeOwnership = true,
        )
    }

    override fun equals(other: Any?): Boolean =
        other is SpeechAudio && sampleRate == other.sampleRate && pcm.contentEquals(other = other.pcm)

    override fun hashCode(): Int = 31 * sampleRate + pcm.contentHashCode()
}

/** API para motores que transfieren un arreglo PCM recién creado. */
@RequiresOptIn(message = "El motor debe ceder el arreglo PCM y dejar de usarlo.")
public annotation class SpeechAudioOwnership
