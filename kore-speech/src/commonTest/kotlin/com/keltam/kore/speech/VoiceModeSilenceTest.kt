package com.keltam.kore.speech

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
internal class VoiceModeSilenceTest : VoiceModeFixture() {
    // --- silencio real: no cortar a quien sigue hablando ---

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
    fun givenVozBajoElUmbralDelDetector_whenElReconocedorSigueEmitiendoPalabras_thenNoCortaLaFrase() = runTest {
        // Arrange: la voz baja que causaba el corte, con parciales cada 1,5 s y el nivel por debajo de lo que el detector da por voz
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        runCurrent()

        // Act
        val words =
            listOf("Crea", "Crea un", "Crea un contacto", "Crea un contacto nuevo", "Crea un contacto nuevo hoy")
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
}
