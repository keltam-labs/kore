package com.keltam.kore.speech.whisper

/** Recorta tramos de voz con margen previo, una pausa de cierre y un límite de duración. */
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

    /** Abandona el audio pendiente y exige una pausa real aunque se alcance el límite de duración. */
    fun discard() {
        blocks.clear()
        recording = false
        isDiscarding = silentBlocks < pauseBlocks
    }

    /** Añade un bloque de unos 100 ms y devuelve el tramo si se completa. */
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

    /** Cierra el último tramo cuando se agota el audio. */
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
