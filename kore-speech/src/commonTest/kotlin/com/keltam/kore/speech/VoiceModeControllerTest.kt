package com.keltam.kore.speech

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceModeControllerTest {

    private val recognizer = FakeSpeechRecognizer()
    private val updates = mutableListOf<VoiceModeUpdate>()

    @Test
    fun givenDosControladoresConElMismoReconocedor_whenElSegundoEmpieza_thenElPrimeroSeApaga() = runTest {
        val first = controller()
        val second = VoiceModeController(recognizer, backgroundScope, onUpdate = {})
        first.start("es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial("Texto desplazado"))
        runCurrent()

        val oldCallback = recognizer.captureCallback()
        second.start("en")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        advanceTimeBy(VoiceModeController.RelistenDelay.inWholeMilliseconds + 1)
        oldCallback(SpeechEvent.Final("Final desplazado"))
        recognizer.emit(SpeechEvent.Partial("Still listening"))
        runCurrent()

        assertEquals(VoiceModeState(), first.state)
        assertEquals(VoiceModeEnd.Failed(SpeechError.Replaced), updates.last().ended)
        assertTrue(updates.none { it.utterance != null })
        assertTrue(second.state.isOn)
        assertEquals(VoiceModePhase.Listening, second.state.phase)
        assertEquals("Still listening", second.state.heard)
        assertEquals(listOf("es", "en"), recognizer.languageTags)
        assertEquals(0, recognizer.stopCount)
    }

    @Test
    fun givenElModoVoz_whenElUsuarioHablaYHaceUnaPausaDe2S_thenPideElFinalEntregaLaFraseYQuedaEnPausa() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "Crea"))
        runCurrent()
        advanceTimeBy(1_000)
        recognizer.emit(SpeechEvent.Partial(text = "Crea un proceso"))
        runCurrent()

        // Act
        advanceTimeBy(1_900)
        val beforePause = recognizer.stopCount
        advanceTimeBy(200)
        val afterPause = recognizer.stopCount
        val audio = SpeechAudio(shortArrayOf(1, -2), 16_000)
        recognizer.emit(SpeechEvent.Final(text = "Crea un proceso para hacer pan", audio = audio))
        runCurrent()

        // Assert
        assertEquals(0, beforePause, "1,9 s desde el último parcial: todavía no es una pausa")
        assertEquals(1, afterPause)
        val delivered = updates.single { it.utterance != null }
        assertEquals("Crea un proceso para hacer pan", delivered.utterance)
        assertEquals(audio, delivered.audio)
        assertEquals(VoiceModePhase.Paused, controller.state.phase)
        assertTrue(controller.state.isOn)
        assertEquals(1, recognizer.listenCount, "en pausa no vuelve a escuchar hasta que termine la respuesta")
    }

    @Test
    fun givenUnaFraseEnviada_whenTerminaLaRespuestaYSeReanuda_thenVuelveAEscuchar() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "Hola"))
        runCurrent()
        advanceTimeBy(2_001)
        recognizer.emit(SpeechEvent.Final(text = "Hola"))
        runCurrent()

        // Act
        controller.resume()
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        runCurrent()

        // Assert
        assertEquals(2, recognizer.listenCount)
        assertEquals(VoiceModePhase.Listening, controller.state.phase)
        assertEquals("", controller.state.heard)
    }

    @Test
    fun givenElReconocedorConNivel_whenSoloHayRuidoYLuegoVozConUnaPausa_thenCierraLaFrasePorElAudio() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        runCurrent()

        // Act: 5 s de ruido de fondo, en bloques de 100 ms
        repeat(50) {
            recognizer.emit(SpeechEvent.Level(value = 0.03f))
            runCurrent()
            advanceTimeBy(100)
        }
        val afterNoise = recognizer.stopCount
        // medio segundo de voz y luego silencio
        repeat(5) {
            recognizer.emit(SpeechEvent.Level(value = 0.5f))
            runCurrent()
            advanceTimeBy(100)
        }
        repeat(21) {
            recognizer.emit(SpeechEvent.Level(value = 0.03f))
            runCurrent()
            advanceTimeBy(100)
        }

        // Assert
        assertEquals(0, afterNoise, "el ruido de fondo no es voz: no hay frase que cerrar")
        assertEquals(1, recognizer.stopCount)
        assertEquals(VoiceModePhase.Transcribing, controller.state.phase)
    }

    @Test
    fun givenUnMotorChunkedConNivelBajo_whenLlegaUnParcialYLuegoSilencio_thenPideElFinal() = runTest {
        val engine = FakeSpeechRecognizer(partialCadence = SpeechPartialCadence.Chunked)
        controller(engine).start("es")
        runCurrent()
        engine.emit(SpeechEvent.Listening)
        engine.emit(SpeechEvent.Level(0.001f))
        repeat(3) { engine.emit(SpeechEvent.Level(0.045f)) }
        engine.emit(SpeechEvent.Partial("una receta"))
        advanceTimeBy(1_500)
        assertEquals(0, engine.stopCount)
        engine.emit(SpeechEvent.Partial("una receta fácil"))
        advanceTimeBy(501)
        assertEquals(1, engine.stopCount)
    }

    @Test
    fun givenUnMotorChunkedConVozBaja_whenVenceLaDuracionMaxima_thenPideElFinalSinEsperarLaPausa() = runTest {
        val engine = FakeSpeechRecognizer(partialCadence = SpeechPartialCadence.Chunked)
        controller(engine).apply { maxUtterance = 1.seconds }.start("es")
        runCurrent()
        engine.emit(SpeechEvent.Listening)
        engine.emit(SpeechEvent.Level(0.045f))
        engine.emit(SpeechEvent.Partial("una receta"))
        advanceTimeBy(1_001)
        assertEquals(1, engine.stopCount)
    }

    @Test
    fun givenElMismoTexto_whenCambiaElAudio_thenPublicaElPcmSinReiniciarLaPausa() = runTest {
        val first = SpeechAudio(shortArrayOf(1), 16_000)
        val second = SpeechAudio(shortArrayOf(2), 16_000)
        controller().start("es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial("hola", first))
        advanceTimeBy(1_500)
        recognizer.emit(SpeechEvent.Partial("hola", second))
        recognizer.emit(SpeechEvent.Partial("hola", SpeechAudio(shortArrayOf(2), 16_000)))
        advanceTimeBy(501)

        assertEquals(listOf(first, second), updates.mapNotNull { it.audio })
        assertEquals(1, recognizer.stopCount)
    }

    @Test
    fun givenElReconocedorConNivel_whenLlegaUnParcialConVozBaja_thenLaPausaIgualCierraLaFrase() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Level(value = 0.03f))
        runCurrent()

        // Act
        recognizer.emit(SpeechEvent.Partial(text = "una receta"))
        runCurrent()
        advanceTimeBy(2_001)

        // Assert
        assertEquals(1, recognizer.stopCount)
    }

    @Test
    fun givenEscuchando_whenPasan2MinutosSinVoz_thenSeApagaSoloPorInactividad() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        runCurrent()

        // Act
        advanceTimeBy(VoiceModeController.DefaultIdleTimeout.inWholeMilliseconds + 1)

        // Assert
        assertEquals(VoiceModeEnd.Idle, updates.last().ended)
        assertFalse(controller.state.isOn)
        assertEquals(VoiceModePhase.Off, controller.state.phase)
    }

    @Test
    fun givenEnPausaEsperandoLaRespuesta_whenPasan2Minutos_thenNoSeApaga() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Final(text = "Hola"))
        runCurrent()

        // Act
        advanceTimeBy(VoiceModeController.DefaultIdleTimeout.inWholeMilliseconds * 2)

        // Assert
        assertTrue(controller.state.isOn)
        assertEquals(VoiceModePhase.Paused, controller.state.phase)
        assertNull(updates.last().ended)
    }

    @Test
    fun givenUnaSesionQueTerminaSinOirNada_whenElReconocedorCorta_thenVuelveAEscucharSola() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()

        // Act
        recognizer.emit(SpeechEvent.Failure(error = SpeechError.NoSpeech))
        runCurrent()
        advanceTimeBy(VoiceModeController.RelistenDelay.inWholeMilliseconds + 1)

        // Assert
        assertEquals(2, recognizer.listenCount)
        assertTrue(controller.state.isOn)
        assertTrue(updates.none { it.utterance != null || it.ended != null })
        assertTrue(updates.any { it.retryError == SpeechError.NoSpeech })
    }

    @Test
    fun givenElModoVoz_whenElReconocedorFallaSinPermiso_thenSeApagaConElMotivo() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()

        // Act
        recognizer.emit(SpeechEvent.Failure(error = SpeechError.PermissionDenied))
        runCurrent()
        advanceTimeBy(1_000)

        // Assert
        assertEquals(VoiceModeEnd.Failed(error = SpeechError.PermissionDenied), updates.last().ended)
        assertFalse(controller.state.isOn)
        assertEquals(1, recognizer.listenCount)
    }

    @Test
    fun givenEscuchando_whenElUsuarioSaleDelModoVoz_thenSeApagaSinMotivoYLoQueLlegueNoCuenta() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial(text = "Hola"))
        runCurrent()

        // Act
        controller.stop()
        advanceTimeBy(5_000)

        // Assert
        assertFalse(controller.state.isOn)
        assertNull(updates.last().ended)
        assertEquals(0, recognizer.stopCount, "salir corta sin pedir el final")
        assertTrue(updates.none { it.utterance != null })
    }

    @Test
    fun givenEscuchando_whenSePausaAlEnviarLoEscrito_thenDejaDeEscucharSinApagarse() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial(text = "Hola"))
        runCurrent()

        // Act
        controller.pause()
        advanceTimeBy(5_000)

        // Assert
        assertEquals(VoiceModePhase.Paused, controller.state.phase)
        assertTrue(controller.state.isOn)
        assertEquals(0, recognizer.stopCount)
        assertTrue(updates.none { it.utterance != null })
    }

    @Test
    fun givenEscuchando_whenLleganParcialesYElNivel_thenLoOidoLlegaAlEstadoYElNivelNoLoBorra() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)

        // Act
        recognizer.emit(SpeechEvent.Partial(text = "Crea"))
        recognizer.emit(SpeechEvent.Partial(text = "  Crea un proceso "))
        recognizer.emit(SpeechEvent.Level(value = 0.5f))
        runCurrent()

        // Assert
        assertEquals("Crea un proceso", controller.state.heard)
        assertEquals(0.5f, controller.state.level)
        assertEquals(VoiceModePhase.Listening, controller.state.phase)
    }

    @Test
    fun givenLoOido_whenLaPausaCierraLaFrase_thenSigueALaVistaHastaQueLlegaElFinalYAhiSeLimpia() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "Crea un proceso"))
        runCurrent()

        // Act
        advanceTimeBy(2_100)
        val closing = controller.state
        recognizer.emit(SpeechEvent.Final(text = "Crea un proceso para hacer pan"))
        runCurrent()

        // Assert
        assertEquals(VoiceModePhase.Transcribing, closing.phase)
        assertEquals("Crea un proceso", closing.heard)
        assertEquals(VoiceModePhase.Paused, controller.state.phase)
        assertEquals("", controller.state.heard, "la frase ya salió por utterance: no se repite")
        assertEquals("Crea un proceso para hacer pan", updates.mapNotNull { it.utterance }.single())
    }

    @Test
    fun givenLoOido_whenSePausaOSeApaga_thenSeLimpia() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial(text = "Otra"))
        runCurrent()

        // Act
        controller.pause()
        val afterPause = controller.state.heard
        controller.resume()
        runCurrent()
        recognizer.emit(SpeechEvent.Partial(text = "Y otra"))
        runCurrent()
        controller.stop()

        // Assert
        assertEquals("", afterPause)
        assertEquals(VoiceModeState(), controller.state)
    }

    // --- silencio real: no cortar a quien sigue hablando ---

    @Test
    fun givenVozBajoElUmbralDelDetector_whenElReconocedorSigueEmitiendoPalabras_thenNoCortaLaFrase() = runTest {
        // Arrange: la voz baja que causaba el corte, con parciales cada 1,5 s y el nivel por debajo de lo que el detector da por voz
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        runCurrent()

        // Act
        val words = listOf("Crea", "Crea un", "Crea un contacto", "Crea un contacto nuevo", "Crea un contacto nuevo hoy")
        words.forEach { partial ->
            repeat(15) {
                recognizer.emit(SpeechEvent.Level(value = 0.03f))
                runCurrent()
                advanceTimeBy(100)
            }
            recognizer.emit(SpeechEvent.Partial(text = partial))
            runCurrent()
        }
        val whileSpeaking = recognizer.stopCount
        advanceTimeBy(2_001)

        // Assert
        assertEquals(0, whileSpeaking, "cada parcial con palabras nuevas prueba que sigue hablando")
        assertEquals(1, recognizer.stopCount, "al callar, la pausa sí cierra la frase")
    }

    @Test
    fun givenUnaFraseQueAcabaEnUnConector_whenHaceUnaPausaDePensar_thenEsperaMasQueLoNormal() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "Crea un proceso para"))
        runCurrent()

        // Act
        advanceTimeBy(3_400)
        val thinking = recognizer.stopCount
        recognizer.emit(SpeechEvent.Partial(text = "Crea un proceso para hacer pan"))
        runCurrent()
        advanceTimeBy(2_001)

        // Assert
        assertEquals(0, thinking, "3,4 s tras «para»: la frase sigue abierta")
        assertEquals(1, recognizer.stopCount)
    }

    @Test
    fun givenUnaFraseClaramenteCerrada_whenCalla_thenCierraAntesQueLoNormal() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "Crea un contacto, gracias"))
        runCurrent()

        // Act
        advanceTimeBy(1_401)

        // Assert
        assertEquals(1, recognizer.stopCount)
    }

    @Test
    fun givenElUsuarioEligioUnaEsperaLarga_whenCalla_thenLaFraseCierraALos3S() = runTest {
        // Arrange
        val controller = controller()
        controller.silence = VoiceSilence(base = VoiceSilenceLength.Long.base)
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "Crea un contacto"))
        runCurrent()

        // Act
        advanceTimeBy(2_900)
        val beforeWait = recognizer.stopCount
        advanceTimeBy(200)

        // Assert
        assertEquals(0, beforeWait)
        assertEquals(1, recognizer.stopCount)
    }

    @Test
    fun givenRuidoQueNuncaPara_whenLlegaAlTopeDeLaFrase_thenLaCierraIgual() = runTest {
        // Arrange
        val controller = controller()
        controller.maxUtterance = 10.seconds
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        runCurrent()
        recognizer.emit(SpeechEvent.Level(value = 0.01f))
        runCurrent()

        // Act
        repeat(105) {
            recognizer.emit(SpeechEvent.Level(value = 0.5f))
            runCurrent()
            advanceTimeBy(100)
        }

        // Assert
        assertEquals(1, recognizer.stopCount)
    }

    // --- una sesión que termina sola no termina la frase ---

    @Test
    fun givenUnReconocedorQueRepiteAudioAlReabrir_whenSigueHablando_thenReabreYConcatenaSinPerderNiRepetir() = runTest {
        // Arrange
        val recognizer = FakeSpeechRecognizer(replaysOverlap = true)
        val controller = controller(recognizer)
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "Crea un contacto"))
        runCurrent()

        // Act: el reconocedor cierra tras una pausa corta, sin que nadie se lo pida
        recognizer.emit(SpeechEvent.Final(text = "Crea un contacto"))
        runCurrent()
        val afterCut = controller.state
        advanceTimeBy(VoiceModeController.ReopenDelay.inWholeMilliseconds + 1)
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "un contacto para mi empresa"))
        runCurrent()
        val heard = controller.state.heard
        advanceTimeBy(2_001)
        recognizer.emit(SpeechEvent.Final(text = "un contacto para mi empresa"))
        runCurrent()

        // Assert
        assertEquals(VoiceModePhase.Listening, afterCut.phase)
        assertEquals("Crea un contacto", afterCut.heard, "lo oído sigue a la vista")
        assertEquals(2, recognizer.listenCount)
        assertEquals("Crea un contacto para mi empresa", heard)
        assertEquals("Crea un contacto para mi empresa", updates.mapNotNull { it.utterance }.single())
        assertEquals(VoiceModePhase.Paused, controller.state.phase)
    }

    @Test
    fun givenUnaSesionQueCerroSola_whenLaReabiertaNoOyeNada_thenEntregaLoOidoUnaVezSinPedirElFinal() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "Crea un contacto"))
        recognizer.emit(SpeechEvent.Final(text = "Crea un contacto"))
        runCurrent()
        advanceTimeBy(VoiceModeController.ReopenDelay.inWholeMilliseconds + 1)
        recognizer.emit(SpeechEvent.Listening)
        runCurrent()

        // Act
        advanceTimeBy(5_000)

        // Assert
        assertEquals("Crea un contacto", updates.mapNotNull { it.utterance }.single())
        assertEquals(0, recognizer.stopCount, "no hay nada que transcribir en la sesión reabierta")
        assertEquals(2, recognizer.listenCount)
    }

    @Test
    fun givenUnaSesionQueCerroSolaSinFinal_whenSigueElSilencio_thenDescartaElParcial() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "Hola"))
        runCurrent()

        // Act
        recognizer.end()
        runCurrent()
        advanceTimeBy(2_500)

        // Assert
        assertTrue(updates.none { it.utterance != null })
        assertEquals("", controller.state.heard)
        assertEquals(2, recognizer.listenCount)
    }

    @Test
    fun givenLaSesionReabierta_whenDaVozPorNivelSinTexto_thenPideSuFinalYSumaLoQueLlegue() = runTest {
        // Arrange: Desktop solo avisa el nivel hasta tener texto
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        repeat(10) { recognizer.emit(SpeechEvent.Level(value = 0.02f)) }
        recognizer.emit(SpeechEvent.Partial(text = "Crea un contacto"))
        recognizer.emit(SpeechEvent.Final(text = "Crea un contacto"))
        runCurrent()
        advanceTimeBy(VoiceModeController.ReopenDelay.inWholeMilliseconds + 1)
        recognizer.emit(SpeechEvent.Listening)

        // Act: quien ya hablaba al reabrir no se toma como el ruido de la sala
        repeat(3) {
            recognizer.emit(SpeechEvent.Level(value = 0.4f))
            runCurrent()
            advanceTimeBy(100)
        }
        advanceTimeBy(2_100)
        recognizer.emit(SpeechEvent.Final(text = "para mi empresa"))
        runCurrent()

        // Assert
        assertEquals(1, recognizer.stopCount)
        assertEquals("Crea un contacto para mi empresa", updates.mapNotNull { it.utterance }.single())
    }

    @Test
    fun givenLoOido_whenElReconocedorFalla_thenDescartaElParcialYMuestraElMotivo() = runTest {
        val controller = controller()
        for (failure in listOf(
            SpeechError.PermissionDenied,
            SpeechError.ServiceNotAllowed,
            SpeechError.Unavailable(SpeechUnavailableReason.NoMicrophone),
            SpeechError.NoNetwork,
        )) {
            controller.start(languageTag = "es")
            runCurrent()
            recognizer.emit(SpeechEvent.Partial("Crea un contacto"))
            recognizer.emit(SpeechEvent.SpeechEnded)
            runCurrent()
            recognizer.emit(SpeechEvent.Failure(failure))
            runCurrent()

            assertEquals(VoiceModeEnd.Failed(failure), updates.last().ended)
            assertEquals(VoiceModeState(), controller.state)
            assertTrue(updates.none { it.utterance != null })
        }
    }

    @Test
    fun givenLoOido_whenLlegaNoSpeech_thenDescartaElParcialYVuelveAEscuchar() = runTest {
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial("Crea un contacto"))
        recognizer.emit(SpeechEvent.Failure(SpeechError.NoSpeech))
        runCurrent()

        assertTrue(updates.none { it.utterance != null })
        assertEquals("", controller.state.heard)
        assertEquals(SpeechError.NoSpeech, updates.last().retryError)
        assertEquals(VoiceModePhase.Listening, controller.state.phase)
        advanceTimeBy(VoiceModeController.RelistenDelay.inWholeMilliseconds)
        assertEquals(1, recognizer.listenCount)
        runCurrent()
        assertEquals(2, recognizer.listenCount)
    }

    @Test
    fun givenPrefijoConfirmado_whenLaContinuacionSoloTranscribeYVence_thenDescartaTodaLaFrase() = runTest {
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Final("Crea un contacto"))
        runCurrent()
        advanceTimeBy(VoiceModeController.ReopenDelay.inWholeMilliseconds)
        runCurrent()

        assertEquals(2, recognizer.listenCount)
        assertEquals("Crea un contacto", controller.state.heard)
        recognizer.emit(SpeechEvent.Transcribing)
        runCurrent()
        assertEquals(VoiceModePhase.Transcribing, controller.state.phase)

        advanceTimeBy(5_000)
        runCurrent()

        assertTrue(updates.none { it.utterance != null })
        assertEquals("", controller.state.heard)
        assertEquals(SpeechError.FinalTimeout, updates.last().retryError)
        advanceTimeBy(VoiceModeController.RelistenDelay.inWholeMilliseconds)
        runCurrent()
        assertEquals(3, recognizer.listenCount)
    }

    @Test
    fun givenUnMotorChunked_whenElFinalLlegaTrasVeinteSegundosDeTranscripcion_thenEntregaUnSoloTurno() = runTest {
        val chunked = FakeSpeechRecognizer(partialCadence = SpeechPartialCadence.Chunked)
        val controller = controller(chunked)
        controller.start(languageTag = "es")
        runCurrent()
        chunked.emit(SpeechEvent.Listening)
        chunked.emit(SpeechEvent.SpeechEnded)
        runCurrent()

        assertEquals(1, chunked.stopCount)
        chunked.emit(SpeechEvent.Transcribing)
        runCurrent()
        advanceTimeBy(20_000)
        chunked.emit(SpeechEvent.Final("Crea un contacto"))
        runCurrent()

        assertEquals(listOf("Crea un contacto"), updates.mapNotNull { it.utterance })
        assertEquals(VoiceModePhase.Paused, controller.state.phase)
        assertEquals(1, chunked.listenCount)
    }

    @Test
    fun givenUnFinalDentroDelPlazo_whenLaLimpiezaTarda_thenAceptaElTextoYEsperaParaReabrir() = runTest {
        val finishCleanup = CompletableDeferred<Unit>()
        var listenCount = 0
        val engine = object : SpeechRecognizer by recognizer {
            override fun listen(languageTag: String) = flow {
                listenCount++
                emit(SpeechEvent.Listening)
                if (listenCount == 1) {
                    try {
                        emit(SpeechEvent.SpeechEnded)
                        emit(SpeechEvent.Transcribing)
                        delay(4999)
                        emit(SpeechEvent.Final("Hola"))
                    } finally {
                        withContext(NonCancellable) { finishCleanup.await() }
                    }
                }
                awaitCancellation()
            }
        }
        val controller = controller(engine)
        controller.start(languageTag = "es")

        try {
            runCurrent()
            advanceTimeBy(5000)
            runCurrent()
            assertEquals(listOf("Hola"), updates.mapNotNull { it.utterance })
            assertEquals(VoiceModePhase.Paused, controller.state.phase)

            controller.resume()
            runCurrent()
            advanceTimeBy(5001)
            runCurrent()
            assertEquals(1, listenCount)
            assertTrue(updates.none { it.retryError == SpeechError.FinalTimeout })
        } finally {
            finishCleanup.complete(Unit)
        }

        runCurrent()
        assertEquals(2, listenCount)
    }

    @Test
    fun givenUnaSesionVencida_whenLaCancelacionTarda_thenReabreAlTerminarLaCancelacion() = runTest {
        val cleaningUp = CompletableDeferred<Unit>()
        val finishCleanup = CompletableDeferred<Unit>()
        var listenCount = 0
        val engine = object : SpeechRecognizer by recognizer {
            override fun listen(languageTag: String) = flow {
                listenCount++
                try {
                    emit(SpeechEvent.Listening)
                    emit(SpeechEvent.Transcribing)
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) {
                        cleaningUp.complete(Unit)
                        finishCleanup.await()
                    }
                }
            }
        }
        val controller = controller(engine)
        controller.start(languageTag = "es")
        runCurrent()

        try {
            advanceTimeBy(4_999)
            runCurrent()
            assertEquals(VoiceModePhase.Transcribing, controller.state.phase)
            assertFalse(cleaningUp.isCompleted)

            advanceTimeBy(1)
            runCurrent()
            assertTrue(cleaningUp.isCompleted)
            assertEquals(SpeechError.FinalTimeout, updates.last().retryError)
            assertEquals(VoiceModePhase.Listening, controller.state.phase)
            advanceTimeBy(VoiceModeController.RelistenDelay.inWholeMilliseconds)
            runCurrent()
            assertEquals(1, listenCount)
        } finally {
            finishCleanup.complete(Unit)
        }

        runCurrent()
        assertEquals(2, listenCount)
        assertTrue(updates.none { it.utterance != null })
    }

    @Test
    fun givenUnMotorLive_whenRepiteTranscribing_thenVenceALosCincoSegundosDeLaPrimeraConfirmacion() = runTest {
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial("Crea un contacto"))
        recognizer.emit(SpeechEvent.SpeechEnded)
        runCurrent()
        advanceTimeBy(4_000)
        recognizer.emit(SpeechEvent.Transcribing)
        runCurrent()

        advanceTimeBy(4_999)
        recognizer.emit(SpeechEvent.Transcribing)
        runCurrent()
        assertEquals(VoiceModePhase.Transcribing, controller.state.phase)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(SpeechError.FinalTimeout, updates.last().retryError)
        advanceTimeBy(VoiceModeController.RelistenDelay.inWholeMilliseconds)
        runCurrent()

        assertTrue(updates.none { it.utterance != null })
        assertEquals("", controller.state.heard)
        assertEquals(VoiceModePhase.Listening, controller.state.phase)
        assertEquals(2, recognizer.listenCount)
    }

    @Test
    fun givenLaFraseEntregada_whenPasaElTiempo_thenNoSaleDeNuevo() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "Hola"))
        runCurrent()
        advanceTimeBy(2_001)
        recognizer.emit(SpeechEvent.Final(text = "Hola"))
        runCurrent()

        // Act
        advanceTimeBy(30_000)

        // Assert
        assertEquals(1, updates.count { it.utterance != null })
        assertEquals(1, recognizer.stopCount)
    }

    @Test
    fun givenUnComandoMalOido_whenSeOyeYSeEntrega_thenVaCorregido() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "Hola Mundo"))
        runCurrent()
        val heard = controller.state.heard

        // Act
        advanceTimeBy(2_001)
        recognizer.emit(SpeechEvent.Final(text = "Hola Mundo"))
        runCurrent()

        // Assert
        assertEquals("Hola mundo", heard)
        assertEquals("Hola mundo", updates.mapNotNull { it.utterance }.single())
    }

    @Test
    fun givenPreparandoSinEventoListening_whenLlegaUnParcialYHaySilencio_thenCierraLaFrase() = runTest {
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Preparing(progress = 0.5f))
        recognizer.emit(SpeechEvent.Partial(text = "Hola mundo"))
        runCurrent()

        assertEquals(VoiceModePhase.Listening, controller.state.phase)
        assertNull(controller.state.progress)
        advanceTimeBy(2_001)
        assertEquals(1, recognizer.stopCount)
        recognizer.emit(SpeechEvent.Final(text = "Hola mundo"))
        runCurrent()
        assertEquals("Hola mundo", updates.mapNotNull { it.utterance }.single())
    }

    @Test
    fun givenUnIdleCorto_whenLaPreparacionTardaMas_thenLaEsperaEmpiezaAlEscuchar() = runTest {
        val controller = controller().apply { idleTimeout = 500.milliseconds }
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Preparing(progress = 0.2f))
        runCurrent()

        advanceTimeBy(600)
        recognizer.emit(SpeechEvent.Preparing(progress = 0.8f))
        runCurrent()
        assertEquals(VoiceModePhase.Preparing, controller.state.phase)
        assertEquals(0.8f, controller.state.progress)
        assertTrue(updates.none { it.ended != null })
        recognizer.emit(SpeechEvent.Listening)
        runCurrent()
        advanceTimeBy(499)
        assertEquals(VoiceModePhase.Listening, controller.state.phase)
        advanceTimeBy(2)
        assertEquals(VoiceModeEnd.Idle, updates.last().ended)
    }

    @Test
    fun givenUnIdleVencidoAlPedirElFinal_whenSeRepiteNoSpeech_thenTerminaPorInactividad() = runTest {
        val controller = controller().apply {
            idleTimeout = 500.milliseconds
            silence = VoiceSilence(base = 100.milliseconds)
        }
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Level(value = 0.03f))
        recognizer.emit(SpeechEvent.Level(value = 0.5f))
        recognizer.emit(SpeechEvent.Level(value = 0.5f))
        runCurrent()
        assertEquals(VoiceModePhase.Listening, controller.state.phase)
        advanceTimeBy(550)
        assertEquals(1, recognizer.stopCount)
        assertEquals(VoiceModePhase.Transcribing, controller.state.phase)

        recognizer.emit(SpeechEvent.Failure(error = SpeechError.NoSpeech))
        runCurrent()
        advanceTimeBy(VoiceModeController.RelistenDelay.inWholeMilliseconds + 1)
        assertEquals(2, recognizer.listenCount)
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Failure(error = SpeechError.NoSpeech))
        runCurrent()
        advanceTimeBy(150)
        assertEquals(VoiceModeEnd.Idle, updates.last().ended)
    }

    @Test
    fun givenUnMotorQueOmiteListening_whenRepiteNoSpeech_thenLosReintentosNoPosponenElIdle() = runTest {
        val controller = controller().apply { idleTimeout = 500.milliseconds }
        controller.start(languageTag = "es")
        runCurrent()

        recognizer.emit(SpeechEvent.Failure(error = SpeechError.NoSpeech))
        runCurrent()
        advanceTimeBy(301)
        assertEquals(2, recognizer.listenCount)
        recognizer.emit(SpeechEvent.Failure(error = SpeechError.NoSpeech))
        runCurrent()
        advanceTimeBy(200)

        assertEquals(VoiceModeEnd.Idle, updates.last().ended)
        assertFalse(controller.state.isOn)
    }

    @Test
    fun givenUnPicoDeNivel_whenHayUnCeroEntreDosPicos_thenLaRachaDeVozEmpiezaDeNuevo() = runTest {
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        for (level in listOf(0.03f, 0.5f, 0f, 0.5f)) {
            recognizer.emit(SpeechEvent.Level(value = level))
        }
        runCurrent()
        assertEquals(VoiceModePhase.Preparing, controller.state.phase)

        recognizer.emit(SpeechEvent.Level(value = 0.5f))
        runCurrent()
        assertEquals(VoiceModePhase.Listening, controller.state.phase)
    }

    @Test
    fun givenParcialesConNivelBajo_whenLleganPalabrasSeparadasPorTabuladorYSalto_thenReiniciaLaPausa() = runTest {
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Level(value = 0.03f))
        recognizer.emit(SpeechEvent.Partial(text = "Crea  tareas"))
        runCurrent()
        advanceTimeBy(1_500)

        recognizer.emit(SpeechEvent.Partial(text = "Crea\ttareas\nurgentes"))
        runCurrent()
        advanceTimeBy(501)
        assertEquals(0, recognizer.stopCount)
        advanceTimeBy(1_500)
        assertEquals(1, recognizer.stopCount)
    }

    @Test
    fun givenUnMotorPorTramosSinNiveles_whenTardaEnEmitirOtroParcial_thenEsperaLaHolguraConfigurada() = runTest {
        val chunked = FakeSpeechRecognizer(partialCadence = SpeechPartialCadence.Chunked)
        val controller = controller(recognizer = chunked).apply { chunkedSilenceAllowance = 1.seconds }
        controller.start(languageTag = "es")
        runCurrent()
        chunked.emit(SpeechEvent.Partial(text = "Crea tareas"))
        runCurrent()
        advanceTimeBy(2_500)
        assertEquals(0, chunked.stopCount)

        chunked.emit(SpeechEvent.Partial(text = "Crea tareas urgentes"))
        runCurrent()
        advanceTimeBy(2_999)
        assertEquals(0, chunked.stopCount)
        advanceTimeBy(2)
        assertEquals(1, chunked.stopCount)
    }

    @Test
    fun givenUnMotorPorTramosEnLaHolgura_whenLlegaUnNivelSinVoz_thenCierraSinEsperarMas() = runTest {
        val chunked = FakeSpeechRecognizer(partialCadence = SpeechPartialCadence.Chunked)
        val controller = controller(recognizer = chunked)
        controller.start(languageTag = "es")
        runCurrent()
        chunked.emit(SpeechEvent.Partial(text = "Crea tareas"))
        runCurrent()
        advanceTimeBy(2_001)
        assertEquals(0, chunked.stopCount)

        chunked.emit(SpeechEvent.Level(value = 0.03f))
        runCurrent()
        assertEquals(1, chunked.stopCount)
    }

    @Test
    fun givenPrefijoConfirmado_whenLaContinuacionFallaSinVoz_thenEntregaAntesDeApagarse() =
        assertFatalContinuation(deliversPrefix = true)

    @Test
    fun givenPrefijoConfirmado_whenLaContinuacionTranscribeYFalla_thenDescartaLaFrase() =
        assertFatalContinuation(deliversPrefix = false)

    private fun assertFatalContinuation(deliversPrefix: Boolean) = runTest {
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Final("Hola Mundo"))
        advanceTimeBy(101)
        assertEquals(2, recognizer.listenCount)

        if (!deliversPrefix) {
            recognizer.emit(SpeechEvent.Listening)
            recognizer.emit(SpeechEvent.SpeechEnded)
            recognizer.emit(SpeechEvent.Transcribing)
        }
        recognizer.emit(SpeechEvent.Failure(SpeechError.PermissionDenied))
        runCurrent()

        assertEquals(if (deliversPrefix) listOf("Hola mundo") else emptyList(), updates.mapNotNull { it.utterance })
        if (deliversPrefix) assertEquals("Hola mundo", updates[updates.lastIndex - 1].utterance)
        assertEquals(VoiceModeEnd.Failed(SpeechError.PermissionDenied), updates.last().ended)
        assertEquals(VoiceModePhase.Off, controller.state.phase)
    }

    @Test
    fun givenPrefijoConfirmado_whenSoloLleganSpeechEndedYNoSpeech_thenEntregaElPrefijo() = runTest {
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Final("Hola Mundo"))
        advanceTimeBy(101)
        assertEquals(2, recognizer.listenCount)

        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.SpeechEnded)
        recognizer.emit(SpeechEvent.Failure(SpeechError.NoSpeech))
        runCurrent()

        assertEquals(listOf("Hola mundo"), updates.mapNotNull { it.utterance })
        assertEquals(VoiceModePhase.Paused, controller.state.phase)
    }

    @Test
    fun givenUnFalloDentroDelPlazo_whenLaLimpiezaTarda_thenSeApagaConElFalloOriginal() = runTest {
        val finishCleanup = CompletableDeferred<Unit>()
        val engine = object : SpeechRecognizer by recognizer {
            override fun listen(languageTag: String) = flow {
                try {
                    emit(SpeechEvent.Listening)
                    emit(SpeechEvent.Transcribing)
                    delay(4999)
                    emit(SpeechEvent.Failure(SpeechError.PermissionDenied))
                } finally {
                    withContext(NonCancellable) { finishCleanup.await() }
                }
            }
        }
        val controller = controller(engine)
        controller.start(languageTag = "es")

        try {
            runCurrent()
            advanceTimeBy(10_001)
            assertEquals(listOf(VoiceModeEnd.Failed(SpeechError.PermissionDenied)), updates.mapNotNull { it.ended })
            assertEquals(VoiceModePhase.Off, controller.state.phase)
            assertTrue(updates.none { it.retryError == SpeechError.FinalTimeout })
        } finally {
            finishCleanup.complete(Unit)
        }
        runCurrent()
    }

    private fun TestScope.controller(recognizer: SpeechRecognizer = this@VoiceModeControllerTest.recognizer) = VoiceModeController(
        speechRecognizer = recognizer,
        scope = backgroundScope,
        corrections = SpeechCorrections { it.replace("Mundo", "mundo") },
        onUpdate = { updates += it },
    )
}
