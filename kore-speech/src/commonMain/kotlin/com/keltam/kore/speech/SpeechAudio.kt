package com.keltam.kore.speech

/**
 * Signed 16-bit mono PCM for the recognized portion of a session. Samples follow capture order at [sampleRate] Hz.
 * Skipping windows without speech can leave gaps. The public constructor copies the input samples.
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

    /** Number of PCM samples. */
    public val size: Int get() = pcm.size

    /** Returns a copy of the PCM samples. */
    public fun toShortArray(): ShortArray = pcm.copyOf()

    public companion object {
        /** Transfers [samples] to the result. The engine must stop using the array. */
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

/** API for engines that transfer ownership of a new PCM array. */
@RequiresOptIn(message = "The engine must transfer the PCM array and stop using it.")
public annotation class SpeechAudioOwnership
