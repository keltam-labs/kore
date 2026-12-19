package com.keltam.kore.speech.whisper

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNull

class WakeWordClipperTest {
    @Test
    fun givenSilence_whenAppendingBlocks_thenNeverEmitsAClip() {
        val clipper = WakeWordClipper()
        repeat(times = 200) {
            assertNull(
                actual = clipper.append(
                    samples = floatArrayOf(0f),
                    hasVoice = false,
                ),
            )
        }
        assertNull(actual = clipper.finish())
    }

    @Test
    fun givenShortUtterance_whenPausing_thenKeepsThePrerollAndResets() {
        val clipper = WakeWordClipper(
            preRollBlocks = 2,
            pauseBlocks = 2,
        )
        for (value in 1..3) {
            assertNull(
                actual = clipper.append(
                    samples = floatArrayOf(value.toFloat()),
                    hasVoice = false,
                ),
            )
        }
        assertNull(
            actual = clipper.append(
                samples = floatArrayOf(4f),
                hasVoice = true,
            ),
        )
        assertNull(
            actual = clipper.append(
                samples = floatArrayOf(5f),
                hasVoice = false,
            ),
        )
        assertContentEquals(
            expected = floatArrayOf(2f, 3f, 4f, 5f, 6f),
            actual = clipper.append(
                samples = floatArrayOf(6f),
                hasVoice = false,
            ),
        )
        clipper.append(
            samples = floatArrayOf(7f),
            hasVoice = true,
        )
        assertContentEquals(
            expected = floatArrayOf(7f),
            actual = clipper.finish(),
        )
    }

    @Test
    fun givenDiscardAtDurationLimit_whenVoiceResumesBeforeFullPause_thenDropsTheSuffix() {
        val clipper = WakeWordClipper(maxBlocks = 6)
        repeat(times = 6) {
            clipper.append(
                samples = floatArrayOf(1f),
                hasVoice = true,
            )
        }
        clipper.discard()

        repeat(times = 4) {
            assertNull(
                actual = clipper.append(
                    samples = floatArrayOf(0f),
                    hasVoice = false,
                ),
            )
        }
        repeat(times = 12) {
            assertNull(
                actual = clipper.append(
                    samples = floatArrayOf(2f),
                    hasVoice = true,
                ),
            )
        }
        repeat(times = 5) {
            assertNull(
                actual = clipper.append(
                    samples = floatArrayOf(0f),
                    hasVoice = false,
                ),
            )
        }
        clipper.append(
            samples = floatArrayOf(3f),
            hasVoice = true,
        )

        assertContentEquals(
            expected = floatArrayOf(3f),
            actual = clipper.finish(),
        )
    }

    @Test
    fun givenContinuousVoice_whenReachingTheLimit_thenCutsAndStartsAgain() {
        val clipper = WakeWordClipper(
            preRollBlocks = 0,
            maxBlocks = 6,
        )
        val clips = (1..13).mapNotNull {
            clipper.append(
                samples = floatArrayOf(it.toFloat()),
                hasVoice = true,
            )
        }

        assertContentEquals(
            expected = floatArrayOf(1f, 2f, 3f, 4f, 5f, 6f),
            actual = clips[0],
        )
        assertContentEquals(
            expected = floatArrayOf(7f, 8f, 9f, 10f, 11f, 12f),
            actual = clips[1],
        )
        assertContentEquals(
            expected = floatArrayOf(13f),
            actual = clipper.finish(),
        )
    }
}
