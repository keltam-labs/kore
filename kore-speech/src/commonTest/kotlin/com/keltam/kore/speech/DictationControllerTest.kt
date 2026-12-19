package com.keltam.kore.speech

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
internal class DictationControllerTest : DictationFixture() {
    @Test
    fun givenElModeloDeVozPreparandose_whenLaSesionTerminaSinFinal_thenElMicrofonoSeApaga() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Preparing(progress = PROGRESS))
        runCurrent()
        assertEquals(
            expected = DictationState(
                isListening = true,
                isPreparing = true,
                progress = PROGRESS,
            ),
            actual = controller.state,
        )

        // Act
        recognizer.end()
        runCurrent()

        // Assert
        assertEquals(
            expected = DictationState(),
            actual = controller.state,
        )
        assertEquals(
            expected = DictationState(),
            actual = updates.last().state,
        )
    }

    @Test
    fun givenUnDictadoEnCurso_whenElReconocedorFalla_thenAvisaElMotivoSinTocarElCampo() = runTest {
        // Arrange
        field = "Saco harina"
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()

        // Act
        recognizer.emit(event = SpeechEvent.Failure(error = SpeechError.NoSpeech))
        runCurrent()

        // Assert
        assertEquals(
            expected = "Saco harina",
            actual = field,
        )
        assertEquals(
            expected = SpeechError.NoSpeech,
            actual = updates.single { it.error != null }.error,
        )
        assertFalse(actual = controller.state.isListening)
    }

    @Test
    fun givenUnDictadoEnCurso_whenSeCancela_thenElMicrofonoSeApagaYLoQueLlegaDespuesNoCambiaElCampo() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "amaso"))
        runCurrent()

        // Act
        controller.cancel()
        recognizer.emit(event = SpeechEvent.Partial(text = "amaso y horneo"))
        runCurrent()

        // Assert
        assertEquals(
            expected = "amaso",
            actual = field,
        )
        assertEquals(
            expected = DictationState(),
            actual = controller.state,
        )
    }

    @Test
    fun givenUnDictadoEnCurso_whenSeEmpiezaOtro_thenElFinDelAnteriorNoApagaElMicrofono() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()

        // Act
        controller.start(languageTag = "es")
        runCurrent()

        // Assert
        assertEquals(
            expected = 2,
            actual = recognizer.listenCount,
        )
        assertTrue(actual = controller.state.isListening)
    }

    @Test
    fun givenSinDictadoEnCurso_whenSePideTerminar_thenNoSeLlamaAlReconocedor() = runTest {
        // Arrange
        val controller = controller()

        // Act
        controller.stop()
        controller.onUserTyped()

        // Assert
        assertEquals(
            expected = 0,
            actual = recognizer.stopCount,
        )
    }

    @Test
    fun givenElPrimerAvisoDeDictado_whenSePideTerminar_thenNoSeAbreLaSesion() = runTest {
        assertStartupStop { it.stop() }
    }

    @Test
    fun givenElPrimerAvisoDeDictado_whenElUsuarioEscribe_thenNoSeAbreLaSesionYSeConservaElTexto() = runTest {
        assertStartupStop {
            field = "Texto tecleado"
            it.onUserTyped()
        }
        assertEquals(
            expected = "Texto tecleado",
            actual = field,
        )
    }

    private fun TestScope.assertStartupStop(stop: (DictationController) -> Unit) {
        lateinit var controller: DictationController
        controller = DictationController(
            speechRecognizer = recognizer,
            scope = backgroundScope,
            currentText = { field },
            onUpdate = { update ->
                updates += update
                update.text?.let { field = it }
                if (updates.size == 1) {
                    assertTrue(actual = update.state.isListening)
                    stop(controller)
                }
            },
        )

        controller.start(languageTag = "es")
        runCurrent()

        assertEquals(
            expected = 2,
            actual = updates.size,
        )
        assertEquals(
            expected = DictationState(),
            actual = updates.last().state,
        )
        assertEquals(
            expected = DictationState(),
            actual = controller.state,
        )
        assertEquals(
            expected = 0,
            actual = recognizer.listenCount,
        )
        assertEquals(
            expected = 0,
            actual = recognizer.stopCount,
        )
    }

    @Test
    fun givenUnReconocedorConNivel_whenSuenaElMicrofonoYLuegoTranscribe_thenDaElNivelYDespuesTranscribiendoSinNivel() =
        runTest {
            // Arrange
            field = "Saco harina,"
            val controller = controller()
            controller.start(languageTag = "es")
            runCurrent()
            recognizer.emit(event = SpeechEvent.Listening)
            recognizer.emit(event = SpeechEvent.Level(value = LEVEL))
            runCurrent()
            val listening = controller.state

            // Act
            recognizer.emit(event = SpeechEvent.Transcribing)
            recognizer.emit(event = SpeechEvent.Level(value = LEVEL))
            runCurrent()
            val transcribing = controller.state
            recognizer.emit(event = SpeechEvent.Final(text = "amaso 20 minutos"))
            runCurrent()

            // Assert
            assertEquals(
                expected = DictationState(
                    isListening = true,
                    level = LEVEL,
                ),
                actual = listening,
            )
            assertEquals(
                expected = DictationState(
                    isListening = true,
                    isPreparing = true,
                    isTranscribing = true,
                ),
                actual = transcribing,
            )
            assertEquals(
                expected = "Saco harina, amaso 20 minutos",
                actual = field,
            )
            assertTrue(actual = updates.single { it.isFinal }.needsReview)
            assertEquals(
                expected = DictationState(),
                actual = controller.state,
            )
        }

    @Test
    fun givenLoOido_whenSeCancela_thenSeLimpia() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "amaso"))
        runCurrent()

        // Act
        controller.cancel()

        // Assert
        assertEquals(
            expected = DictationState(),
            actual = controller.state,
        )
        assertEquals(
            expected = DictationState(),
            actual = updates.last().state,
        )
    }

    @Test
    fun givenUnModeloPreparandose_whenSePideParar_thenCancelaLaColeccionYQuedaInactivo() = runTest {
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Preparing(progress = 0.5f))
        runCurrent()

        controller.stop()
        assertEquals(
            expected = DictationState(),
            actual = controller.state,
        )
        runCurrent()
        recognizer.emit(event = SpeechEvent.Final(text = "Resultado tardío"))
        runCurrent()

        assertEquals(
            expected = 0,
            actual = recognizer.stopCount,
        )
        assertEquals(
            expected = "",
            actual = field,
        )
        assertTrue(actual = updates.none { it.isFinal })
    }
}
