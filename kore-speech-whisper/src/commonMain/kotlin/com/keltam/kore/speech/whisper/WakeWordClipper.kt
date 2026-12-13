package com.keltam.kore.speech.whisper

/** Recorta tramos de voz con margen previo, una pausa de cierre y un límite de duración. */
internal class WakeWordClipper(
    private val preRollBlocks: Int = 5,
    private val pauseBlocks: Int = 5,
    private val maxBlocks: Int = 90,
) {
    private val blocks = ArrayDeque<FloatArray>()
    private var recording = false
    private var silentBlocks = 0

    /** Añade un bloque de unos 100 ms y devuelve el tramo si se completa. */
    fun append(samples: FloatArray, hasVoice: Boolean): FloatArray? {
        blocks.addLast(samples)
        if (hasVoice) {
            recording = true
            silentBlocks = 0
        } else if (recording) {
            silentBlocks++
        } else {
            if (blocks.size > preRollBlocks) blocks.removeFirst()
            return null
        }
        return if (silentBlocks >= pauseBlocks || blocks.size >= maxBlocks) finish() else null
    }

    /** Cierra el último tramo cuando se agota el audio. */
    fun finish(): FloatArray? {
        if (!recording) return null
        val clip = FloatArray(blocks.sumOf { it.size })
        var offset = 0
        for (block in blocks) {
            block.copyInto(clip, destinationOffset = offset)
            offset += block.size
        }
        blocks.clear()
        recording = false
        silentBlocks = 0
        return clip
    }
}
