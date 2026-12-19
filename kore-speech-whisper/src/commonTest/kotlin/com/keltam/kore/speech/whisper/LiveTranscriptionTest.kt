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
    fun givenVozNueva_whenTocaUnaPasada_thenTranscribeLaVentanaYDaElTextoCompleto() = runTest {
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
    fun givenQueNoLlegoVozDesdeLaPasadaAnterior_whenTocaOtra_thenNoVuelveATranscribir() = runTest {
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
    fun givenMasVoz_whenTocaOtraPasada_thenTranscribeTodoElAudioDeLaVentana() = runTest {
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
    fun givenQueLaVozPasaLaVentana_whenTocaUnaPasada_thenFijaElTextoDeLaVentanaLlenaYSigueConOtra() = runTest {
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

        // Assert: la ventana llena (10) queda fija y la nueva (2) va despues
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
    fun givenVentanasFijadas_whenLlegaMasVoz_thenElTextoFijoNoSeVuelveATranscribir() = runTest {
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
    fun givenUnaPausaDespuesDelCorteEnPausa_whenLlega_thenCierraLaVentanaAntesDeLos30S() = runTest {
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

        // Assert: la ventana se cerro en 8; la nueva solo tiene silencio y no se transcribe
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
    fun givenUnaPausaAntesDelCorteEnPausa_whenLlega_thenLaVentanaSigueAbierta() = runTest {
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
    fun givenUnaVentanaLlenaSinVoz_whenSeFija_thenNoSeTranscribe() = runTest {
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
    fun givenAudioNuevoSinVozDespuesDeLaUltimaPasada_whenSePara_thenTranscribeLaVentanaCompleta() = runTest {
        // Arrange: el final de una palabra puede quedar bajo el umbral de voz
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
    fun givenQueNoLlegoAudioDesdeLaUltimaPasada_whenSePara_thenDaElTextoSinTranscribirOtraVez() = runTest {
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
    fun givenQueNuncaHuboVoz_whenSePara_thenElTextoQuedaVacioSinTranscribir() = runTest {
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
    fun givenVentanasPendientes_whenSePara_thenFijaTodasYTranscribeLaUltima() = runTest {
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
    fun givenUnaVentanaCuyoTextoVieneVacio_whenSeArmaElTexto_thenNoDejaEspaciosDeMas() = runTest {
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
    fun givenUnaPasadaEnVivo_whenHayVentanasPorFijar_thenFijaLaCerradaYSigueConLaAbierta() = runTest {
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
            message = "sin audio nuevo no repite la pasada",
        )
    }

    @Test
    fun givenUnaPasadaEnVivoQueFalla_whenSePara_thenEseAudioSeTranscribe() = runTest {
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
    fun givenUnaPasadaQueFallaAMitadDeLasVentanasPorFijar_whenSePara_thenNingunaSePierdeNiSeRepite() = runTest {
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
    fun givenTresVentanasCerradasPendientes_whenSeLlenaOtra_thenFallaAlCerrar() = runTest {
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
    fun givenLoQueTardoLaPasada_whenSeCalculaLaEspera_thenEsIgualAEllaDentroDeSusLimites() {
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
