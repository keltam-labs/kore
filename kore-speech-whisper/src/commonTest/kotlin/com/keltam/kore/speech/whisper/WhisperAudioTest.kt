package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.VoiceActivityDetector
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WhisperAudioTest {
    @Test
    fun givenLittleEndianPcm16_whenConverting_thenNormalizesSamples() {
        // Arrange samples 0, 16384, -16384, 32767, -32768.
        val pcm = byteArrayOf(0x00, 0x00, 0x00, 0x40, 0x00, 0xC0.toByte(), 0xFF.toByte(), 0x7F, 0x00, 0x80.toByte())

        // Act
        val result = WhisperAudio.toFloat(pcm = pcm)

        // Assert
        assertContentEquals(
            expected = floatArrayOf(0f, 0.5f, -0.5f, 32_767f / 32_768f, -1f),
            actual = result,
        )
    }

    @Test
    fun givenOversizedBuffer_whenConverting_thenUsesOnlyBytesRead() {
        // Arrange
        val pcm = byteArrayOf(0x00, 0x40, 0x00, 0x40, 0x00, 0x40)

        // Act
        val result = WhisperAudio.toFloat(
            pcm = pcm,
            length = 4,
        )

        // Assert
        assertContentEquals(
            expected = floatArrayOf(0.5f, 0.5f),
            actual = result,
        )
    }

    @Test
    fun givenOddTrailingByte_whenConverting_thenIgnoresIt() {
        // Act
        val result = WhisperAudio.toFloat(
            pcm = byteArrayOf(0x00, 0x40, 0x12),
            length = 3,
        )

        // Assert
        assertContentEquals(
            expected = floatArrayOf(0.5f),
            actual = result,
        )
    }

    @Test
    fun givenShortAudio_whenPreparingForWhisper_thenPadsWithSilence() {
        // Arrange
        val short = FloatArray(size = 800) { 0.25f }

        // Act
        val result = WhisperAudio.padToMinimum(samples = short)

        // Assert
        assertEquals(
            expected = WhisperAudio.MIN_SAMPLES,
            actual = result.size,
        )
        assertEquals(
            expected = 0.25f,
            actual = result[799],
        )
        assertEquals(
            expected = 0f,
            actual = result[800],
        )
    }

    @Test
    fun givenSamples_whenEncodingWav_thenRoundTripsAsMono16BitPcmAt16Khz() {
        // Arrange
        val samples = floatArrayOf(0f, 0.5f, -0.5f, -1f)

        // Act
        val wav = WhisperAudio.toWav(samples = samples)

        // Assert
        val fileSize = 44 + samples.size * 2
        assertEquals(
            expected = fileSize,
            actual = wav.size,
        )
        assertEquals(
            expected = "RIFF",
            actual = wav.decodeToString(
                startIndex = 0,
                endIndex = 4,
            ),
        )
        assertEquals(
            expected = "WAVEfmt ",
            actual = wav.decodeToString(
                startIndex = 8,
                endIndex = 16,
            ),
        )
        assertEquals(
            expected = "data",
            actual = wav.decodeToString(
                startIndex = 36,
                endIndex = 40,
            ),
        )
        assertEquals(
            expected = fileSize - 8,
            actual = wav.intAt(index = 4),
        )
        assertEquals(
            expected = 1,
            actual = wav.shortAt(index = 20),
            message = "PCM",
        )
        assertEquals(
            expected = 1,
            actual = wav.shortAt(index = 22),
            message = "mono",
        )
        assertEquals(
            expected = 16_000,
            actual = wav.intAt(index = 24),
        )
        assertEquals(
            expected = 32_000,
            actual = wav.intAt(index = 28),
        )
        assertEquals(
            expected = 2,
            actual = wav.shortAt(index = 32),
        )
        assertEquals(
            expected = 16,
            actual = wav.shortAt(index = 34),
        )
        assertEquals(
            expected = samples.size * 2,
            actual = wav.intAt(index = 40),
        )
        assertContentEquals(
            expected = samples,
            actual = WhisperAudio.toFloat(
                pcm = wav.copyOfRange(
                    fromIndex = 44,
                    toIndex = wav.size,
                ),
            ),
        )
    }

    @Test
    fun givenClippingSample_whenEncodingWav_thenClampsWithoutWrapping() {
        // Act
        val wav = WhisperAudio.toWav(samples = floatArrayOf(1f))

        // Assert
        assertContentEquals(
            expected = floatArrayOf(32_767f / 32_768f),
            actual = WhisperAudio.toFloat(
                pcm = wav.copyOfRange(
                    fromIndex = 44,
                    toIndex = wav.size,
                ),
            ),
        )
    }

    private fun ByteArray.shortAt(index: Int): Int =
        (this[index].toInt() and 0xFF) or ((this[index + 1].toInt() and 0xFF) shl 8)

    private fun ByteArray.intAt(index: Int): Int = shortAt(index = index) or (shortAt(index = index + 2) shl 16)

    @Test
    fun givenSpeechAndLaptopNoise_whenMeasuringLevel_thenClampsFourTimesRms() {
        // Arrange quiet room noise from a MacBook microphone (about 0.005 RMS) and speech.
        val noise = FloatArray(size = 1_600) { if (it % 2 == 0) 0.005f else -0.005f }
        val voice = FloatArray(size = 1_600) { if (it % 2 == 0) 0.05f else -0.05f }
        val clipped = FloatArray(size = 1_600) { if (it % 2 == 0) 0.9f else -0.9f }

        // Act / Assert
        assertEquals(
            expected = 0.02f,
            actual = WhisperAudio.level(samples = noise),
            absoluteTolerance = 0.0001f,
        )
        assertEquals(
            expected = 0.2f,
            actual = WhisperAudio.level(samples = voice),
            absoluteTolerance = 0.0001f,
        )
        assertEquals(
            expected = 1f,
            actual = WhisperAudio.level(samples = clipped),
        )
        assertEquals(
            expected = 0f,
            actual = WhisperAudio.level(samples = FloatArray(size = 0)),
        )
    }

    @Test
    fun givenLaptopNoiseThenSpeech_whenDetectingVoice_thenCountsOnlySpeech() {
        // Arrange the speech detector used for dictation capture.
        val detector = VoiceActivityDetector(
            minLevel = WhisperAudio.VOICE_LEVEL,
            ratio = 2f,
        )
        val noise = FloatArray(size = 1_600) { if (it % 2 == 0) 0.005f else -0.005f }
        val louderNoise = FloatArray(size = 1_600) { if (it % 2 == 0) 0.012f else -0.012f }
        val voice = FloatArray(size = 1_600) { if (it % 2 == 0) 0.05f else -0.05f }

        // Act with one 100 ms noise spike and half a second of speech.
        val duringNoise = (1..30).map { block ->
            detector.isVoice(
                level = WhisperAudio.level(
                    samples = if (block == 15) {
                        louderNoise
                    } else {
                        noise
                    },
                ),
            )
        }
        val duringVoice = (1..5).map { detector.isVoice(level = WhisperAudio.level(samples = voice)) }

        // Assert
        assertTrue(
            actual = duringNoise.none { it },
            message = "Three seconds of background noise should never trigger transcription",
        )
        assertTrue(actual = duringVoice.drop(n = 1).all { it })
    }

    @Test
    fun givenEnoughAudio_whenPreparingForWhisper_thenKeepsSamples() {
        // Arrange
        val audio = FloatArray(size = WhisperAudio.MIN_SAMPLES + 1)

        // Act / Assert
        assertSame(
            expected = audio,
            actual = WhisperAudio.padToMinimum(samples = audio),
        )
    }
}
