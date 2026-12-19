package com.keltam.kore.speech.whisper

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNull

class WakeWordClipperTest {
    @Test
    fun givenSilence_whenAppendingBlocks_thenNeverEmitsAClip() {
        val clipper = WakeWordClipper()
        repeat(200) { assertNull(clipper.append(floatArrayOf(0f), false)) }
        assertNull(clipper.finish())
    }

    @Test
    fun givenShortUtterance_whenPausing_thenKeepsThePrerollAndResets() {
        val clipper = WakeWordClipper(
            preRollBlocks = 2,
            pauseBlocks = 2,
        )
        for (value in 1..3) assertNull(clipper.append(floatArrayOf(value.toFloat()), false))
        assertNull(clipper.append(floatArrayOf(4f), true))
        assertNull(clipper.append(floatArrayOf(5f), false))
        assertContentEquals(floatArrayOf(2f, 3f, 4f, 5f, 6f), clipper.append(floatArrayOf(6f), false))
        clipper.append(floatArrayOf(7f), true)
        assertContentEquals(floatArrayOf(7f), clipper.finish())
    }

    @Test
    fun givenDiscardAtDurationLimit_whenVoiceResumesBeforeFullPause_thenDropsTheSuffix() {
        val clipper = WakeWordClipper(maxBlocks = 6)
        repeat(6) { clipper.append(floatArrayOf(1f), true) }
        clipper.discard()

        repeat(4) { assertNull(clipper.append(floatArrayOf(0f), false)) }
        repeat(12) { assertNull(clipper.append(floatArrayOf(2f), true)) }
        repeat(5) { assertNull(clipper.append(floatArrayOf(0f), false)) }
        clipper.append(floatArrayOf(3f), true)

        assertContentEquals(floatArrayOf(3f), clipper.finish())
    }

    @Test
    fun givenContinuousVoice_whenReachingTheLimit_thenCutsAndStartsAgain() {
        val clipper = WakeWordClipper(
            preRollBlocks = 0,
            maxBlocks = 6,
        )
        val clips = (1..13).mapNotNull { clipper.append(floatArrayOf(it.toFloat()), true) }

        assertContentEquals(floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f), clips[0])
        assertContentEquals(floatArrayOf(7f, 8f, 9f, 10f, 11f, 12f), clips[1])
        assertContentEquals(floatArrayOf(13f), clipper.finish())
    }
}
