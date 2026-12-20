package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechAudio
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * Use a 10-sample [LiveTranscription] window with pause cuts from sample 8 (30 and 25 seconds in production). Fake
 * Whisper records input length and returns `a<sample count>`.
 */
class LiveTranscriptionTest {
    private val calls = mutableListOf<Int>()
    private val transcribe: suspend (FloatArray) -> String = { audio ->
        calls += audio.size
        "a${audio.size}"
    }
    private val live = LiveTranscription(
        windowSamples = 10,
        pauseCutSamples = 8,
    )

    @Test
    fun givenSilence_whenRunningPass_thenSkipsTranscription() = runTest {
        // Arrange
        live.append(
            samples = FloatArray(size = 4),
            hasVoice = false,
        )

        // Act
        val result = live.update(transcribe = transcribe)

        // Assert
        assertNull(actual = result)
        assertEquals(
            expected = emptyList<Int>(),
            actual = calls,
        )
    }

    @Test
    fun givenNewSpeech_whenRunningPass_thenTranscribesWindowAndReturnsFullText() = runTest {
        // Arrange
        live.append(
            samples = voice(size = 4),
            hasVoice = true,
        )

        // Act
        val result = live.update(transcribe = transcribe)

        // Assert
        assertEquals(
            expected = "a4",
            actual = result,
        )
        assertEquals(
            expected = listOf(element = 4),
            actual = calls,
        )
    }

    @Test
    fun givenNoNewSpeech_whenRunningAnotherPass_thenSkipsTranscription() = runTest {
        // Arrange
        live.append(
            samples = voice(size = 4),
            hasVoice = true,
        )
        live.update(transcribe = transcribe)
        live.append(
            samples = FloatArray(size = 2),
            hasVoice = false,
        )

        // Act
        val result = live.update(transcribe = transcribe)

        // Assert
        assertNull(actual = result)
        assertEquals(
            expected = listOf(element = 4),
            actual = calls,
        )
    }

    @Test
    fun givenMoreSpeech_whenRunningAnotherPass_thenTranscribesEntireWindow() = runTest {
        // Arrange
        live.append(
            samples = voice(size = 4),
            hasVoice = true,
        )
        live.update(transcribe = transcribe)
        live.append(
            samples = voice(size = 3),
            hasVoice = true,
        )

        // Act
        val result = live.update(transcribe = transcribe)

        // Assert
        assertEquals(
            expected = "a7",
            actual = result,
        )
        assertEquals(
            expected = listOf(4, 7),
            actual = calls,
        )
    }

    @Test
    fun givenSpeechAcrossWindows_whenRunningPass_thenFinalizesFullWindowAndContinues() = runTest {
        // Arrange
        live.append(
            samples = voice(size = 6),
            hasVoice = true,
        )
        live.update(transcribe = transcribe)
        live.append(
            samples = voice(size = 6),
            hasVoice = true,
        )

        // Act
        val result = live.update(transcribe = transcribe)

        // Assert the full window (10) stays fixed and the new one (2) follows.
        assertEquals(
            expected = "a10 a2",
            actual = result,
        )
        assertEquals(
            expected = listOf(6, 10, 2),
            actual = calls,
        )
    }

    @Test
    fun givenMultipleWindowsAndSilence_whenFinishing_thenReturnsOnlyTheLastTranscribedWindow() = runTest {
        live.append(
            samples = FloatArray(size = 6) { 0.25f },
            hasVoice = true,
        )
        live.update(transcribe = transcribe)
        live.append(
            samples = FloatArray(size = 4) { -0.5f },
            hasVoice = true,
        )
        live.append(
            samples = FloatArray(size = 10),
            hasVoice = false,
        )
        live.append(
            samples = FloatArray(size = 2) { 0.125f },
            hasVoice = true,
        )
        live.update(transcribe = transcribe)
        live.append(
            samples = FloatArray(size = 8) { 0.125f },
            hasVoice = true,
        )
        live.append(
            samples = FloatArray(size = 10),
            hasVoice = false,
        )

        val text = live.finish(transcribe = transcribe)

        val expected = ShortArray(size = 10) { 4_096 }
        assertEquals(
            expected = "a10 a10",
            actual = text,
        )
        assertEquals(
            expected = listOf(6, 10, 2, 10),
            actual = calls,
        )
        assertEquals(
            expected = SpeechAudio(
                samples = expected,
                sampleRate = 16_000,
            ),
            actual = live.finalEvent(text = text).audio,
        )
    }

    @Test
    fun givenFinalizedWindows_whenMoreSpeechArrives_thenSkipsFinalizedText() = runTest {
        // Arrange
        live.append(
            samples = voice(size = 12),
            hasVoice = true,
        )
        live.update(transcribe = transcribe)
        live.append(
            samples = voice(size = 3),
            hasVoice = true,
        )

        // Act
        val result = live.update(transcribe = transcribe)

        // Assert
        assertEquals(
            expected = "a10 a5",
            actual = result,
        )
        assertEquals(
            expected = listOf(10, 2, 5),
            actual = calls,
        )
    }

    @Test
    fun givenLatePause_whenDetected_thenClosesWindowBeforeThirtySeconds() = runTest {
        // Arrange
        live.append(
            samples = voice(size = 8),
            hasVoice = true,
        )
        live.append(
            samples = FloatArray(size = 1),
            hasVoice = false,
        )

        // Act
        val result = live.update(transcribe = transcribe)

        // Assert the window closed at 8 and the new silent window skipped transcription.
        assertEquals(
            expected = "a8",
            actual = result,
        )
        assertEquals(
            expected = listOf(element = 8),
            actual = calls,
        )
    }

    @Test
    fun givenEarlyPause_whenDetected_thenKeepsWindowOpen() = runTest {
        // Arrange
        live.append(
            samples = voice(size = 5),
            hasVoice = true,
        )
        live.append(
            samples = FloatArray(size = 1),
            hasVoice = false,
        )
        live.append(
            samples = voice(size = 1),
            hasVoice = true,
        )

        // Act
        val result = live.update(transcribe = transcribe)

        // Assert
        assertEquals(
            expected = "a7",
            actual = result,
        )
    }

    @Test
    fun givenFullSilentWindow_whenFinalizing_thenSkipsTranscription() = runTest {
        // Arrange
        live.append(
            samples = FloatArray(size = 10),
            hasVoice = false,
        )
        live.append(
            samples = voice(size = 3),
            hasVoice = true,
        )

        // Act
        val result = live.update(transcribe = transcribe)

        // Assert
        assertEquals(
            expected = "a3",
            actual = result,
        )
        assertEquals(
            expected = listOf(element = 3),
            actual = calls,
        )
    }

    @Test
    fun givenNewTrailingSilence_whenStopping_thenTranscribesEntireWindow() = runTest {
        // Arrange for the end of a word to fall below the speech threshold.
        live.append(
            samples = voice(size = 4),
            hasVoice = true,
        )
        live.update(transcribe = transcribe)
        live.append(
            samples = FloatArray(size = 2),
            hasVoice = false,
        )

        // Act
        val result = live.finish(transcribe = transcribe)

        // Assert
        assertEquals(
            expected = "a6",
            actual = result,
        )
        assertEquals(
            expected = listOf(4, 6),
            actual = calls,
        )
    }

    @Test
    fun givenNoNewAudio_whenStopping_thenReusesText() = runTest {
        // Arrange
        live.append(
            samples = voice(size = 4),
            hasVoice = true,
        )
        live.update(transcribe = transcribe)

        // Act
        val result = live.finish(transcribe = transcribe)

        // Assert
        assertEquals(
            expected = "a4",
            actual = result,
        )
        assertEquals(
            expected = listOf(element = 4),
            actual = calls,
        )
    }

    @Test
    fun givenOnlySilence_whenStopping_thenReturnsEmptyTextWithoutTranscribing() = runTest {
        // Arrange
        live.append(
            samples = FloatArray(size = 4),
            hasVoice = false,
        )

        // Act
        val result = live.finish(transcribe = transcribe)

        // Assert
        assertEquals(
            expected = "",
            actual = result,
        )
        assertEquals(
            expected = emptyList<Int>(),
            actual = calls,
        )
    }

    @Test
    fun givenPendingWindows_whenStopping_thenFinalizesAllAndTranscribesLast() = runTest {
        // Arrange
        live.append(
            samples = voice(size = 23),
            hasVoice = true,
        )

        // Act
        val result = live.finish(transcribe = transcribe)

        // Assert
        assertEquals(
            expected = "a10 a10 a3",
            actual = result,
        )
        assertEquals(
            expected = listOf(10, 10, 3),
            actual = calls,
        )
    }

    @Test
    fun givenEmptyWindowText_whenJoining_thenAvoidsExtraSpaces() = runTest {
        // Arrange
        val silentWhisper: (FloatArray) -> String = { audio -> if (audio.size == 10) "" else "a${audio.size}" }
        live.append(
            samples = voice(size = 13),
            hasVoice = true,
        )

        // Act
        val result = live.finish(transcribe = silentWhisper)

        // Assert
        assertEquals(
            expected = "a3",
            actual = result,
        )
    }

    @Test
    fun givenLivePass_whenWindowsArePending_thenFinalizesClosedWindowAndContinues() = runTest {
        // Arrange
        live.append(
            samples = voice(size = 13),
            hasVoice = true,
        )

        // Act
        val result = live.update(transcribe = transcribe)
        val final = live.finish(transcribe = transcribe)

        // Assert
        assertEquals(
            expected = "a10 a3",
            actual = result,
        )
        assertEquals(
            expected = listOf(10, 3),
            actual = calls,
        )
        assertEquals(
            expected = "a10 a3",
            actual = final,
            message = "Skip another pass without new audio",
        )
    }

    @Test
    fun givenFailedLivePass_whenStopping_thenTranscribesPendingAudio() = runTest {
        // Arrange
        live.append(
            samples = voice(size = 4),
            hasVoice = true,
        )
        assertFailsWith<IllegalStateException> { live.update { error(message = "whisper") } }

        // Act
        val result = live.finish(transcribe = transcribe)

        // Assert
        assertEquals(
            expected = "a4",
            actual = result,
        )
        assertEquals(
            expected = listOf(element = 4),
            actual = calls,
        )
    }

    @Test
    fun givenMidQueueFailure_whenStopping_thenPreservesEveryWindowOnce() = runTest {
        // Arrange
        var passes = 0
        live.append(
            samples = voice(size = 23),
            hasVoice = true,
        )
        assertFailsWith<IllegalStateException> {
            live.update { audio -> if (++passes == 2) error(message = "whisper") else transcribe(audio) }
        }

        // Act
        val result = live.finish(transcribe = transcribe)

        // Assert
        assertEquals(
            expected = "a10 a10 a3",
            actual = result,
        )
        assertEquals(
            expected = listOf(10, 10, 3),
            actual = calls,
        )
    }

    @Test
    fun givenThreePendingWindows_whenFillingAnother_thenFailsOnClose() = runTest {
        live.append(
            samples = voice(size = 30),
            hasVoice = true,
        )

        assertFailsWith<LiveTranscriptionFailure> {
            live.append(
                samples = voice(size = 10),
                hasVoice = true,
            )
        }
        assertEquals(
            expected = emptyList<Int>(),
            actual = calls,
        )
    }

    @Test
    fun givenPassDuration_whenComputingDelay_thenMatchesDurationWithinLimits() {
        // Assert
        assertEquals(
            expected = MIN_LIVE_UPDATE_MS,
            actual = liveUpdateDelayMs(lastPassMs = 0),
        )
        assertEquals(
            expected = 1_200,
            actual = liveUpdateDelayMs(lastPassMs = 1_200),
        )
        assertEquals(
            expected = MAX_LIVE_UPDATE_MS,
            actual = liveUpdateDelayMs(lastPassMs = 9_000),
        )
    }

    private fun voice(size: Int) = FloatArray(size = size) { 0.1f }
}
