package com.keltam.kore.speech

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VoiceActivityDetectorTest {
    @Test
    fun givenSteadyBackgroundNoise_whenProcessingBlocks_thenDetectsNoSpeech() {
        // Arrange
        val detector = VoiceActivityDetector()

        // Act
        val results = List(size = 50) { detector.isVoice(level = 0.03f) }

        // Assert
        assertTrue(actual = results.none { it })
        assertEquals(
            expected = 0.03f,
            actual = detector.noiseFloor,
        )
    }

    @Test
    fun givenBackgroundNoise_whenSpeaking_thenDetectsFromSecondBlockUntilSilence() {
        // Arrange
        val detector = VoiceActivityDetector()
        repeat(times = 10) { detector.isVoice(level = 0.03f) }

        // Act
        val speaking = List(size = 10) { detector.isVoice(level = 0.4f) }
        val floorWhileSpeaking = checkNotNull(value = detector.noiseFloor)
        val quiet = detector.isVoice(level = 0.03f)

        // Assert
        assertFalse(
            actual = speaking.first(),
            message = "One isolated block does not indicate speech",
        )
        assertTrue(actual = speaking.drop(n = 1).all { it })
        assertFalse(actual = quiet)
        // The pause quickly lowers the noise floor.
        assertTrue(actual = checkNotNull(value = detector.noiseFloor) < floorWhileSpeaking)
    }

    @Test
    fun givenOfficeNoise_whenProcessingIsolatedSpikes_thenDetectsNoSpeech() {
        // Arrange with measured MacBook office noise (level = RMS x 4) and single-block spikes.
        val detector = VoiceActivityDetector(
            minLevel = 0.04f,
            ratio = 2f,
        )
        val office =
            listOf(0.016f, 0.005f, 0.031f, 0.027f, 0.028f, 0.051f, 0.039f, 0.020f, 0.018f, 0.034f, 0.043f, 0.029f)

        // Act
        val results = (office + office + office).map { detector.isVoice(level = it) }

        // Assert
        assertTrue(actual = results.none { it })
    }

    @Test
    fun givenQuietDevice_whenLevelBelowMinimum_thenDetectsNoSpeech() {
        // Arrange
        val detector = VoiceActivityDetector()
        repeat(times = 5) { detector.isVoice(level = 0.001f) }

        // Act
        val belowMinimum = List(size = 3) { detector.isVoice(level = 0.05f) }
        detector.isVoice(level = VoiceActivityDetector.MIN_VOICE_LEVEL)
        val atMinimum = detector.isVoice(level = VoiceActivityDetector.MIN_VOICE_LEVEL)

        // Assert
        assertTrue(
            actual = belowMinimum.none { it },
            message = "50 times the noise floor but below the speech threshold",
        )
        assertTrue(actual = atMinimum)
    }

    @Test
    fun givenLongUtterance_whenSpeakingContinuously_thenRaisesFloorSlowlyAndKeepsDetectingSpeech() {
        // Arrange
        val detector = VoiceActivityDetector()
        detector.isVoice(level = 0.02f)

        // Act with 3 seconds of steady speech in 100 ms blocks.
        val results = List(size = 30) { detector.isVoice(level = 0.3f) }

        // Assert
        assertTrue(actual = results.drop(n = 1).all { it })
        assertTrue(actual = checkNotNull(value = detector.noiseFloor) < 0.3f / VoiceActivityDetector.VOICE_RATIO)
    }

    @Test
    fun givenQuietUtterance_whenSpeakingContinuously_thenKeepsThresholdBelowSpeech() {
        // Arrange
        val detector = VoiceActivityDetector(
            minLevel = 0.05f,
            ratio = 2f,
        )
        repeat(times = 10) { detector.isVoice(level = 0.03f) }

        // Act with 10 seconds of continuous speech just above the threshold.
        val results = List(size = 100) { detector.isVoice(level = 0.09f) }

        // Assert
        assertTrue(
            actual = results.drop(n = 1).all { it },
            message = "The previous 1% rise per block lost speech after about 3 seconds",
        )
    }

    @Test
    fun givenQuietFirstBlock_whenActualNoiseArrives_thenCalibratesWithinHalfASecond() {
        // Arrange
        val detector = VoiceActivityDetector()
        detector.isVoice(level = 0.002f)

        // Act
        repeat(times = VoiceActivityDetector.CALIBRATION_BLOCKS - 1) { detector.isVoice(level = 0.03f) }

        // Assert
        assertTrue(actual = checkNotNull(value = detector.noiseFloor) > 0.015f)
    }

    @Test
    fun givenMeasuredNoise_whenReopeningDuringSpeech_thenStillDetectsSpeech() {
        // Arrange
        val detector = VoiceActivityDetector()
        repeat(times = 10) { detector.isVoice(level = 0.03f) }

        // Act
        detector.recalibrate()
        val results = List(size = 3) { detector.isVoice(level = 0.4f) }

        // Assert
        assertTrue(actual = results.drop(n = 1).all { it })
        assertTrue(actual = checkNotNull(value = detector.noiseFloor) < 0.05f)
    }

    @Test
    fun givenFirstBlock_whenProcessing_thenOnlyMeasuresNoise() {
        // Arrange
        val detector = VoiceActivityDetector()

        // Act / Assert
        assertFalse(actual = detector.isVoice(level = 0.5f))
        assertEquals(
            expected = 0.5f,
            actual = detector.noiseFloor,
        )
    }
}
