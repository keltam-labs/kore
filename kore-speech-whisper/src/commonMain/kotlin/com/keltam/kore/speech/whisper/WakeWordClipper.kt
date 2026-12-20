package com.keltam.kore.speech.whisper

/** Cuts speech clips with pre-roll, a closing pause and a duration limit. */
internal class WakeWordClipper(
    private val preRollBlocks: Int = 5,
    private val pauseBlocks: Int = 5,
    private val maxBlocks: Int = 90,
) {
    private val blocks = ArrayDeque<FloatArray>()
    private var recording = false
    private var silentBlocks = pauseBlocks
    var isDiscarding = false
        private set

    /** Drops pending audio and requires a real pause even at the duration limit. */
    fun discard() {
        blocks.clear()
        recording = false
        isDiscarding = silentBlocks < pauseBlocks
    }

    /** Adds a roughly 100 ms block and returns the clip if complete. */
    fun append(
        samples: FloatArray,
        hasVoice: Boolean,
    ): FloatArray? {
        silentBlocks = if (hasVoice) {
            0
        } else {
            minOf(
                a = silentBlocks + 1,
                b = pauseBlocks,
            )
        }
        if (isDiscarding) {
            if (silentBlocks == pauseBlocks) {
                isDiscarding = false
            }
            return null
        }
        blocks.addLast(element = samples)
        if (hasVoice) {
            recording = true
        } else if (!recording) {
            if (blocks.size > preRollBlocks) {
                blocks.removeFirst()
            }
            return null
        }
        return if (silentBlocks >= pauseBlocks || blocks.size >= maxBlocks) finish() else null
    }

    /** Closes the last clip at end of input. */
    fun finish(): FloatArray? {
        if (!recording) {
            return null
        }
        val clip = FloatArray(size = blocks.sumOf { it.size })
        var offset = 0
        for (block in blocks) {
            block.copyInto(
                destination = clip,
                destinationOffset = offset,
            )
            offset += block.size
        }
        blocks.clear()
        recording = false
        return clip
    }
}
