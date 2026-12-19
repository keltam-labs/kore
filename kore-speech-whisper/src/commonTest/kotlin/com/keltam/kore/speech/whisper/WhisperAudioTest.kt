package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.VoiceActivityDetector
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WhisperAudioTest {
    @Test
    fun givenPCMDe16BitsLittleEndian_whenSeConvierte_thenDaMuestrasNormalizadasEntre1Y1() {
        // Arrange: 0, 16384, -16384, 32767, -32768
        val pcm = byteArrayOf(0x00, 0x00, 0x00, 0x40, 0x00, 0xC0.toByte(), 0xFF.toByte(), 0x7F, 0x00, 0x80.toByte())

        // Act
        val result = WhisperAudio.toFloat(pcm)

        // Assert
        assertContentEquals(floatArrayOf(0f, 0.5f, -0.5f, 32_767f / 32_768f, -1f), result)
    }

    @Test
    fun givenUnBufferMasGrandeQueLoLeido_whenSeConvierte_thenSoloUsaLosBytesLeidos() {
        // Arrange
        val pcm = byteArrayOf(0x00, 0x40, 0x00, 0x40, 0x00, 0x40)

        // Act
        val result = WhisperAudio.toFloat(
            pcm,
            length = 4,
        )

        // Assert
        assertContentEquals(floatArrayOf(0.5f, 0.5f), result)
    }

    @Test
    fun givenUnByteSueltoAlFinal_whenSeConvierte_thenLoIgnora() {
        // Act
        val result = WhisperAudio.toFloat(
            byteArrayOf(0x00, 0x40, 0x12),
            length = 3,
        )

        // Assert
        assertContentEquals(floatArrayOf(0.5f), result)
    }

    @Test
    fun givenAudioDeMenosDeUnSegundo_whenSePreparaParaWhisper_thenSeCompletaConSilencio() {
        // Arrange
        val short = FloatArray(800) { 0.25f }

        // Act
        val result = WhisperAudio.padToMinimum(short)

        // Assert
        assertEquals(WhisperAudio.MIN_SAMPLES, result.size)
        assertEquals(0.25f, result[799])
        assertEquals(0f, result[800])
    }

    @Test
    fun givenUnasMuestras_whenSeArmaElWAV_thenEsPCMDe16BitsMonoA16KHzYVuelveADarLoMismo() {
        // Arrange
        val samples = floatArrayOf(0f, 0.5f, -0.5f, -1f)

        // Act
        val wav = WhisperAudio.toWav(samples)

        // Assert
        val fileSize = 44 + samples.size * 2
        assertEquals(fileSize, wav.size)
        assertEquals("RIFF", wav.decodeToString(0, 4))
        assertEquals("WAVEfmt ", wav.decodeToString(8, 16))
        assertEquals("data", wav.decodeToString(36, 40))
        assertEquals(fileSize - 8, wav.intAt(4))
        assertEquals(1, wav.shortAt(20), "PCM")
        assertEquals(1, wav.shortAt(22), "mono")
        assertEquals(16_000, wav.intAt(24))
        assertEquals(32_000, wav.intAt(28))
        assertEquals(2, wav.shortAt(32))
        assertEquals(16, wav.shortAt(34))
        assertEquals(samples.size * 2, wav.intAt(40))
        assertContentEquals(samples, WhisperAudio.toFloat(wav.copyOfRange(44, wav.size)))
    }

    @Test
    fun givenUnaMuestraQueSatura_whenSeArmaElWAV_thenQuedaEnElMaximoSinDarLaVuelta() {
        // Act
        val wav = WhisperAudio.toWav(floatArrayOf(1f))

        // Assert
        assertContentEquals(floatArrayOf(32_767f / 32_768f), WhisperAudio.toFloat(wav.copyOfRange(44, wav.size)))
    }

    private fun ByteArray.shortAt(index: Int): Int =
        (this[index].toInt() and 0xFF) or ((this[index + 1].toInt() and 0xFF) shl 8)

    private fun ByteArray.intAt(index: Int): Int = shortAt(index) or (shortAt(index + 2) shl 16)

    @Test
    fun givenVozNormalYRuidoDePortatil_whenSeMideElNivel_thenEsElRMSPor4Entre0Y1() {
        // Arrange: el ruido de fondo del microfono de un MacBook en una sala tranquila (~0,005 de RMS) y una voz
        val noise = FloatArray(1_600) { if (it % 2 == 0) 0.005f else -0.005f }
        val voice = FloatArray(1_600) { if (it % 2 == 0) 0.05f else -0.05f }
        val clipped = FloatArray(1_600) { if (it % 2 == 0) 0.9f else -0.9f }

        // Act / Assert
        assertEquals(
            0.02f,
            WhisperAudio.level(noise),
            absoluteTolerance = 0.0001f,
        )
        assertEquals(
            0.2f,
            WhisperAudio.level(voice),
            absoluteTolerance = 0.0001f,
        )
        assertEquals(1f, WhisperAudio.level(clipped))
        assertEquals(0f, WhisperAudio.level(FloatArray(0)))
    }

    @Test
    fun givenElRuidoDeUnPortatilYLuegoUnaFrase_whenElDictadoDecideQueBloquesTraenVoz_thenSoloCuentaLaFrase() {
        // Arrange: el detector con que lee el microfono el dictado
        val detector = VoiceActivityDetector(
            minLevel = WhisperAudio.VOICE_LEVEL,
            ratio = 2f,
        )
        val noise = FloatArray(1_600) { if (it % 2 == 0) 0.005f else -0.005f }
        val louderNoise = FloatArray(1_600) { if (it % 2 == 0) 0.012f else -0.012f }
        val voice = FloatArray(1_600) { if (it % 2 == 0) 0.05f else -0.05f }

        // Act: ruido con un pico suelto de 100 ms, y medio segundo de voz
        val duringNoise = (1..30).map { block ->
            detector.isVoice(
                WhisperAudio.level(
                    if (block ==
                        15
                    ) {
                        louderNoise
                    } else {
                        noise
                    },
                ),
            )
        }
        val duringVoice = (1..5).map { detector.isVoice(WhisperAudio.level(voice)) }

        // Assert
        assertTrue(duringNoise.none { it }, "3 s de ruido de fondo no son voz: Whisper no tiene nada que inventar")
        assertTrue(duringVoice.drop(1).all { it })
    }

    @Test
    fun givenAudioSuficiente_whenSePreparaParaWhisper_thenQuedaIgual() {
        // Arrange
        val audio = FloatArray(WhisperAudio.MIN_SAMPLES + 1)

        // Act / Assert
        assertSame(audio, WhisperAudio.padToMinimum(audio))
    }
}
