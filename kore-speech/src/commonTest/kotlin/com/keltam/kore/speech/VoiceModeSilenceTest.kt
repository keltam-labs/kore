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
        recognizer.emit(event = SpeechEvent.Listening)
        runCurrent()

        // Act: 5 s de ruido de fondo, en bloques de 100 ms
        repeat(times = 50) {
            recognizer.emit(event = SpeechEvent.Level(value = 0.03f))
            runCurrent()
            advanceTimeBy(delayTimeMillis = 100)
        }
        val afterNoise = recognizer.stopCount
        // medio segundo de voz y luego silencio
        repeat(times = 5) {
            recognizer.emit(event = SpeechEvent.Level(value = 0.5f))
            runCurrent()
            advanceTimeBy(delayTimeMillis = 100)
        }
        repeat(times = 21) {
            recognizer.emit(event = SpeechEvent.Level(value = 0.03f))
            runCurrent()
            advanceTimeBy(delayTimeMillis = 100)
        }

        // Assert
        assertEquals(
            expected = 0,
            actual = afterNoise,
            message = "el ruido de fondo no es voz: no hay frase que cerrar",
        )
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
        assertEquals(
            expected = VoiceModePhase.Transcribing,
            actual = controller.state.phase,
        )
    }

    @Test
    fun givenUnMotorChunkedConNivelBajo_whenLlegaUnParcialYLuegoSilencio_thenPideElFinal() = runTest {
        val engine = FakeSpeechRecognizer(partialCadence = SpeechPartialCadence.Chunked)
        controller(recognizer = engine).start(languageTag = "es")
        runCurrent()
        engine.emit(event = SpeechEvent.Listening)
        engine.emit(event = SpeechEvent.Level(value = 0.001f))
        repeat(times = 3) { engine.emit(event = SpeechEvent.Level(value = 0.045f)) }
        engine.emit(event = SpeechEvent.Partial(text = "una receta"))
        advanceTimeBy(delayTimeMillis = 1_500)
        assertEquals(
            expected = 0,
            actual = engine.stopCount,
        )
        engine.emit(event = SpeechEvent.Partial(text = "una receta fácil"))
        advanceTimeBy(delayTimeMillis = 501)
        assertEquals(
            expected = 1,
            actual = engine.stopCount,
        )
    }

    @Test
    fun givenUnMotorChunkedConVozBaja_whenVenceLaDuracionMaxima_thenPideElFinalSinEsperarLaPausa() = runTest {
        val engine = FakeSpeechRecognizer(partialCadence = SpeechPartialCadence.Chunked)
        controller(recognizer = engine).apply { maxUtterance = 1.seconds }.start(languageTag = "es")
        runCurrent()
        engine.emit(event = SpeechEvent.Listening)
        engine.emit(event = SpeechEvent.Level(value = 0.045f))
        engine.emit(event = SpeechEvent.Partial(text = "una receta"))
        advanceTimeBy(delayTimeMillis = 1_001)
        assertEquals(
            expected = 1,
            actual = engine.stopCount,
        )
    }

    @Test
    fun givenElMismoTexto_whenCambiaElAudio_thenPublicaElPcmSinReiniciarLaPausa() = runTest {
        val first = SpeechAudio(
            samples = shortArrayOf(1),
            sampleRate = 16_000,
        )
        val second = SpeechAudio(
            samples = shortArrayOf(2),
            sampleRate = 16_000,
        )
        controller().start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(
            event = SpeechEvent.Partial(
                text = "hola",
                audio = first,
            ),
        )
        advanceTimeBy(delayTimeMillis = 1_500)
        recognizer.emit(
            event = SpeechEvent.Partial(
                text = "hola",
                audio = second,
            ),
        )
        recognizer.emit(
            event = SpeechEvent.Partial(
                text = "hola",
                audio = SpeechAudio(
                    samples = shortArrayOf(2),
                    sampleRate = 16_000,
                ),
            ),
        )
        advanceTimeBy(delayTimeMillis = 501)

        assertEquals(
            expected = listOf(first, second),
            actual = updates.mapNotNull { it.audio },
        )
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
    }

    @Test
    fun givenElReconocedorConNivel_whenLlegaUnParcialConVozBaja_thenLaPausaIgualCierraLaFrase() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Level(value = 0.03f))
        runCurrent()

        // Act
        recognizer.emit(event = SpeechEvent.Partial(text = "una receta"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 2_001)

        // Assert
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
    }

    @Test
    fun givenVozBajoElUmbralDelDetector_whenElReconocedorSigueEmitiendoPalabras_thenNoCortaLaFrase() = runTest {
        // Arrange: la voz baja que causaba el corte, con parciales cada 1,5 s y el nivel por debajo de lo que el detector da por voz
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        runCurrent()

        // Act
        val words =
            listOf("Crea", "Crea un", "Crea un contacto", "Crea un contacto nuevo", "Crea un contacto nuevo hoy")
        words.forEach { partial ->
            repeat(times = 15) {
                recognizer.emit(event = SpeechEvent.Level(value = 0.03f))
                runCurrent()
                advanceTimeBy(delayTimeMillis = 100)
            }
            recognizer.emit(event = SpeechEvent.Partial(text = partial))
            runCurrent()
        }
        val whileSpeaking = recognizer.stopCount
        advanceTimeBy(delayTimeMillis = 2_001)

        // Assert
        assertEquals(
            expected = 0,
            actual = whileSpeaking,
            message = "cada parcial con palabras nuevas prueba que sigue hablando",
        )
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
            message = "al callar, la pausa sí cierra la frase",
        )
    }

    @Test
    fun givenUnaFraseQueAcabaEnUnConector_whenHaceUnaPausaDePensar_thenEsperaMasQueLoNormal() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Crea un proceso para"))
        runCurrent()

        // Act
        advanceTimeBy(delayTimeMillis = 3_400)
        val thinking = recognizer.stopCount
        recognizer.emit(event = SpeechEvent.Partial(text = "Crea un proceso para hacer pan"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 2_001)

        // Assert
        assertEquals(
            expected = 0,
            actual = thinking,
            message = "3,4 s tras «para»: la frase sigue abierta",
        )
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
    }

    @Test
    fun givenUnaFraseClaramenteCerrada_whenCalla_thenCierraAntesQueLoNormal() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Crea un contacto, gracias"))
        runCurrent()

        // Act
        advanceTimeBy(delayTimeMillis = 1_401)

        // Assert
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
    }

    @Test
    fun givenElUsuarioEligioUnaEsperaLarga_whenCalla_thenLaFraseCierraALos3S() = runTest {
        // Arrange
        val controller = controller()
        controller.silence = VoiceSilence(base = VoiceSilenceLength.Long.base)
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Crea un contacto"))
        runCurrent()

        // Act
        advanceTimeBy(delayTimeMillis = 2_900)
        val beforeWait = recognizer.stopCount
        advanceTimeBy(delayTimeMillis = 200)

        // Assert
        assertEquals(
            expected = 0,
            actual = beforeWait,
        )
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
    }

    @Test
    fun givenRuidoQueNuncaPara_whenLlegaAlTopeDeLaFrase_thenLaCierraIgual() = runTest {
        // Arrange
        val controller = controller()
        controller.maxUtterance = 10.seconds
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        runCurrent()
        recognizer.emit(event = SpeechEvent.Level(value = 0.01f))
        runCurrent()

        // Act
        repeat(times = 105) {
            recognizer.emit(event = SpeechEvent.Level(value = 0.5f))
            runCurrent()
            advanceTimeBy(delayTimeMillis = 100)
        }

        // Assert
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
    }

    @Test
    fun givenPreparandoSinEventoListening_whenLlegaUnParcialYHaySilencio_thenCierraLaFrase() = runTest {
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Preparing(progress = 0.5f))
        recognizer.emit(event = SpeechEvent.Partial(text = "Hola mundo"))
        runCurrent()

        assertEquals(
            expected = VoiceModePhase.Listening,
            actual = controller.state.phase,
        )
        assertNull(actual = controller.state.progress)
        advanceTimeBy(delayTimeMillis = 2_001)
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
        recognizer.emit(event = SpeechEvent.Final(text = "Hola mundo"))
        runCurrent()
        assertEquals(
            expected = "Hola mundo",
            actual = updates.mapNotNull { it.utterance }.single(),
        )
    }

    @Test
    fun givenUnPicoDeNivel_whenHayUnCeroEntreDosPicos_thenLaRachaDeVozEmpiezaDeNuevo() = runTest {
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        for (level in listOf(0.03f, 0.5f, 0f, 0.5f)) {
            recognizer.emit(event = SpeechEvent.Level(value = level))
        }
        runCurrent()
        assertEquals(
            expected = VoiceModePhase.Preparing,
            actual = controller.state.phase,
        )

        recognizer.emit(event = SpeechEvent.Level(value = 0.5f))
        runCurrent()
        assertEquals(
            expected = VoiceModePhase.Listening,
            actual = controller.state.phase,
        )
    }

    @Test
    fun givenParcialesConNivelBajo_whenLleganPalabrasSeparadasPorTabuladorYSalto_thenReiniciaLaPausa() = runTest {
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Level(value = 0.03f))
        recognizer.emit(event = SpeechEvent.Partial(text = "Crea  tareas"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 1_500)

        recognizer.emit(event = SpeechEvent.Partial(text = "Crea\ttareas\nurgentes"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 501)
        assertEquals(
            expected = 0,
            actual = recognizer.stopCount,
        )
        advanceTimeBy(delayTimeMillis = 1_500)
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
    }

    @Test
    fun givenUnMotorPorTramosSinNiveles_whenTardaEnEmitirOtroParcial_thenEsperaLaHolguraConfigurada() = runTest {
        val chunked = FakeSpeechRecognizer(partialCadence = SpeechPartialCadence.Chunked)
        val controller = controller(recognizer = chunked).apply { chunkedSilenceAllowance = 1.seconds }
        controller.start(languageTag = "es")
        runCurrent()
        chunked.emit(event = SpeechEvent.Partial(text = "Crea tareas"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 2_500)
        assertEquals(
            expected = 0,
            actual = chunked.stopCount,
        )

        chunked.emit(event = SpeechEvent.Partial(text = "Crea tareas urgentes"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 2_999)
        assertEquals(
            expected = 0,
            actual = chunked.stopCount,
        )
        advanceTimeBy(delayTimeMillis = 2)
        assertEquals(
            expected = 1,
            actual = chunked.stopCount,
        )
    }

    @Test
    fun givenUnMotorPorTramosEnLaHolgura_whenLlegaUnNivelSinVoz_thenCierraSinEsperarMas() = runTest {
        val chunked = FakeSpeechRecognizer(partialCadence = SpeechPartialCadence.Chunked)
        val controller = controller(recognizer = chunked)
        controller.start(languageTag = "es")
        runCurrent()
        chunked.emit(event = SpeechEvent.Partial(text = "Crea tareas"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 2_001)
        assertEquals(
            expected = 0,
            actual = chunked.stopCount,
        )

        chunked.emit(event = SpeechEvent.Level(value = 0.03f))
        runCurrent()
        assertEquals(
            expected = 1,
            actual = chunked.stopCount,
        )
    }
}
