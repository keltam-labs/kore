package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechAudio
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * La ventana de [LiveTranscription] con 10 muestras (en la app, 30 s) y el corte en pausa desde 8 (en
 * la app, 25 s). El Whisper de mentira responde `a<muestras>` y anota cuanto audio recibio.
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
    fun givenSoloSilencio_whenTocaUnaPasada_thenNoTranscribe() = runTest {
        // Arrange
        live.append(
            FloatArray(4),
            hasVoice = false,
        )

        // Act
        val result = live.update(transcribe)

        // Assert
        assertNull(result)
        assertEquals(emptyList<Int>(), calls)
    }

    @Test
    fun givenVozNueva_whenTocaUnaPasada_thenTranscribeLaVentanaYDaElTextoCompleto() = runTest {
        // Arrange
        live.append(
            voice(4),
            hasVoice = true,
        )

        // Act
        val result = live.update(transcribe)

        // Assert
        assertEquals("a4", result)
        assertEquals(listOf(4), calls)
    }

    @Test
    fun givenQueNoLlegoVozDesdeLaPasadaAnterior_whenTocaOtra_thenNoVuelveATranscribir() = runTest {
        // Arrange
        live.append(
            voice(4),
            hasVoice = true,
        )
        live.update(transcribe)
        live.append(
            FloatArray(2),
            hasVoice = false,
        )

        // Act
        val result = live.update(transcribe)

        // Assert
        assertNull(result)
        assertEquals(listOf(4), calls)
    }

    @Test
    fun givenMasVoz_whenTocaOtraPasada_thenTranscribeTodoElAudioDeLaVentana() = runTest {
        // Arrange
        live.append(
            voice(4),
            hasVoice = true,
        )
        live.update(transcribe)
        live.append(
            voice(3),
            hasVoice = true,
        )

        // Act
        val result = live.update(transcribe)

        // Assert
        assertEquals("a7", result)
        assertEquals(listOf(4, 7), calls)
    }

    @Test
    fun givenQueLaVozPasaLaVentana_whenTocaUnaPasada_thenFijaElTextoDeLaVentanaLlenaYSigueConOtra() = runTest {
        // Arrange
        live.append(
            voice(6),
            hasVoice = true,
        )
        live.update(transcribe)
        live.append(
            voice(6),
            hasVoice = true,
        )

        // Act
        val result = live.update(transcribe)

        // Assert: la ventana llena (10) queda fija y la nueva (2) va despues
        assertEquals("a10 a2", result)
        assertEquals(listOf(6, 10, 2), calls)
    }

    @Test
    fun givenMultipleWindowsAndSilence_whenFinishing_thenReturnsOnlyTheLastTranscribedWindow() = runTest {
        live.append(
            FloatArray(6) { 0.25f },
            hasVoice = true,
        )
        live.update(transcribe)
        live.append(
            FloatArray(4) { -0.5f },
            hasVoice = true,
        )
        live.append(
            FloatArray(10),
            hasVoice = false,
        )
        live.append(
            FloatArray(2) { 0.125f },
            hasVoice = true,
        )
        live.update(transcribe)
        live.append(
            FloatArray(8) { 0.125f },
            hasVoice = true,
        )
        live.append(
            FloatArray(10),
            hasVoice = false,
        )

        val text = live.finish(transcribe)

        val expected = ShortArray(10) { 4_096 }
        assertEquals("a10 a10", text)
        assertEquals(listOf(6, 10, 2, 10), calls)
        assertEquals(SpeechAudio(expected, 16_000), live.finalEvent(text).audio)
    }

    @Test
    fun givenVentanasFijadas_whenLlegaMasVoz_thenElTextoFijoNoSeVuelveATranscribir() = runTest {
        // Arrange
        live.append(
            voice(12),
            hasVoice = true,
        )
        live.update(transcribe)
        live.append(
            voice(3),
            hasVoice = true,
        )

        // Act
        val result = live.update(transcribe)

        // Assert
        assertEquals("a10 a5", result)
        assertEquals(listOf(10, 2, 5), calls)
    }

    @Test
    fun givenUnaPausaDespuesDelCorteEnPausa_whenLlega_thenCierraLaVentanaAntesDeLos30S() = runTest {
        // Arrange
        live.append(
            voice(8),
            hasVoice = true,
        )
        live.append(
            FloatArray(1),
            hasVoice = false,
        )

        // Act
        val result = live.update(transcribe)

        // Assert: la ventana se cerro en 8; la nueva solo tiene silencio y no se transcribe
        assertEquals("a8", result)
        assertEquals(listOf(8), calls)
    }

    @Test
    fun givenUnaPausaAntesDelCorteEnPausa_whenLlega_thenLaVentanaSigueAbierta() = runTest {
        // Arrange
        live.append(
            voice(5),
            hasVoice = true,
        )
        live.append(
            FloatArray(1),
            hasVoice = false,
        )
        live.append(
            voice(1),
            hasVoice = true,
        )

        // Act
        val result = live.update(transcribe)

        // Assert
        assertEquals("a7", result)
    }

    @Test
    fun givenUnaVentanaLlenaSinVoz_whenSeFija_thenNoSeTranscribe() = runTest {
        // Arrange
        live.append(
            FloatArray(10),
            hasVoice = false,
        )
        live.append(
            voice(3),
            hasVoice = true,
        )

        // Act
        val result = live.update(transcribe)

        // Assert
        assertEquals("a3", result)
        assertEquals(listOf(3), calls)
    }

    @Test
    fun givenAudioNuevoSinVozDespuesDeLaUltimaPasada_whenSePara_thenTranscribeLaVentanaCompleta() = runTest {
        // Arrange: el final de una palabra puede quedar bajo el umbral de voz
        live.append(
            voice(4),
            hasVoice = true,
        )
        live.update(transcribe)
        live.append(
            FloatArray(2),
            hasVoice = false,
        )

        // Act
        val result = live.finish(transcribe)

        // Assert
        assertEquals("a6", result)
        assertEquals(listOf(4, 6), calls)
    }

    @Test
    fun givenQueNoLlegoAudioDesdeLaUltimaPasada_whenSePara_thenDaElTextoSinTranscribirOtraVez() = runTest {
        // Arrange
        live.append(
            voice(4),
            hasVoice = true,
        )
        live.update(transcribe)

        // Act
        val result = live.finish(transcribe)

        // Assert
        assertEquals("a4", result)
        assertEquals(listOf(4), calls)
    }

    @Test
    fun givenQueNuncaHuboVoz_whenSePara_thenElTextoQuedaVacioSinTranscribir() = runTest {
        // Arrange
        live.append(
            FloatArray(4),
            hasVoice = false,
        )

        // Act
        val result = live.finish(transcribe)

        // Assert
        assertEquals("", result)
        assertEquals(emptyList<Int>(), calls)
    }

    @Test
    fun givenVentanasPendientes_whenSePara_thenFijaTodasYTranscribeLaUltima() = runTest {
        // Arrange
        live.append(
            voice(23),
            hasVoice = true,
        )

        // Act
        val result = live.finish(transcribe)

        // Assert
        assertEquals("a10 a10 a3", result)
        assertEquals(listOf(10, 10, 3), calls)
    }

    @Test
    fun givenUnaVentanaCuyoTextoVieneVacio_whenSeArmaElTexto_thenNoDejaEspaciosDeMas() = runTest {
        // Arrange
        val silentWhisper: (FloatArray) -> String = { audio -> if (audio.size == 10) "" else "a${audio.size}" }
        live.append(
            voice(13),
            hasVoice = true,
        )

        // Act
        val result = live.finish(silentWhisper)

        // Assert
        assertEquals("a3", result)
    }

    @Test
    fun givenUnaPasadaEnVivo_whenHayVentanasPorFijar_thenFijaLaCerradaYSigueConLaAbierta() = runTest {
        // Arrange
        live.append(
            voice(13),
            hasVoice = true,
        )

        // Act
        val result = live.update(transcribe)
        val final = live.finish(transcribe)

        // Assert
        assertEquals("a10 a3", result)
        assertEquals(listOf(10, 3), calls)
        assertEquals("a10 a3", final, "sin audio nuevo no repite la pasada")
    }

    @Test
    fun givenUnaPasadaEnVivoQueFalla_whenSePara_thenEseAudioSeTranscribe() = runTest {
        // Arrange
        live.append(
            voice(4),
            hasVoice = true,
        )
        assertFailsWith<IllegalStateException> { live.update { error("whisper") } }

        // Act
        val result = live.finish(transcribe)

        // Assert
        assertEquals("a4", result)
        assertEquals(listOf(4), calls)
    }

    @Test
    fun givenUnaPasadaQueFallaAMitadDeLasVentanasPorFijar_whenSePara_thenNingunaSePierdeNiSeRepite() = runTest {
        // Arrange
        var passes = 0
        live.append(
            voice(23),
            hasVoice = true,
        )
        assertFailsWith<IllegalStateException> {
            live.update { audio -> if (++passes == 2) error("whisper") else transcribe(audio) }
        }

        // Act
        val result = live.finish(transcribe)

        // Assert
        assertEquals("a10 a10 a3", result)
        assertEquals(listOf(10, 10, 3), calls)
    }

    @Test
    fun givenTresVentanasCerradasPendientes_whenSeLlenaOtra_thenFallaAlCerrar() = runTest {
        live.append(
            voice(30),
            hasVoice = true,
        )

        assertFailsWith<LiveTranscriptionFailure> {
            live.append(
                voice(10),
                hasVoice = true,
            )
        }
        assertEquals(emptyList<Int>(), calls)
    }

    @Test
    fun givenLoQueTardoLaPasada_whenSeCalculaLaEspera_thenEsIgualAEllaDentroDeSusLimites() {
        // Assert
        assertEquals(MIN_LIVE_UPDATE_MS, liveUpdateDelayMs(lastPassMs = 0))
        assertEquals(1_200, liveUpdateDelayMs(lastPassMs = 1_200))
        assertEquals(MAX_LIVE_UPDATE_MS, liveUpdateDelayMs(lastPassMs = 9_000))
    }

    private fun voice(size: Int) = FloatArray(size) { 0.1f }
}
