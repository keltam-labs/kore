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
        recognizer.emit(SpeechEvent.Preparing(progress = PROGRESS))
        runCurrent()
        assertEquals(
            DictationState(
                isListening = true,
                isPreparing = true,
                progress = PROGRESS,
            ),
            controller.state,
        )

        // Act
        recognizer.end()
        runCurrent()

        // Assert
        assertEquals(DictationState(), controller.state)
        assertEquals(DictationState(), updates.last().state)
    }

    @Test
    fun givenUnDictadoEnCurso_whenElReconocedorFalla_thenAvisaElMotivoSinTocarElCampo() = runTest {
        // Arrange
        field = "Saco harina"
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()

        // Act
        recognizer.emit(SpeechEvent.Failure(error = SpeechError.NoSpeech))
        runCurrent()

        // Assert
        assertEquals("Saco harina", field)
        assertEquals(SpeechError.NoSpeech, updates.single { it.error != null }.error)
        assertFalse(controller.state.isListening)
    }

    @Test
    fun givenUnDictadoEnCurso_whenSeCancela_thenElMicrofonoSeApagaYLoQueLlegaDespuesNoCambiaElCampo() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial(text = "amaso"))
        runCurrent()

        // Act
        controller.cancel()
        recognizer.emit(SpeechEvent.Partial(text = "amaso y horneo"))
        runCurrent()

        // Assert
        assertEquals("amaso", field)
        assertEquals(DictationState(), controller.state)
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
        assertEquals(2, recognizer.listenCount)
        assertTrue(controller.state.isListening)
    }

    @Test
    fun givenSinDictadoEnCurso_whenSePideTerminar_thenNoSeLlamaAlReconocedor() = runTest {
        // Arrange
        val controller = controller()

        // Act
        controller.stop()
        controller.onUserTyped()

        // Assert
        assertEquals(0, recognizer.stopCount)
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
        assertEquals("Texto tecleado", field)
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
                    assertTrue(update.state.isListening)
                    stop(controller)
                }
            },
        )

        controller.start(languageTag = "es")
        runCurrent()

        assertEquals(2, updates.size)
        assertEquals(DictationState(), updates.last().state)
        assertEquals(DictationState(), controller.state)
        assertEquals(0, recognizer.listenCount)
        assertEquals(0, recognizer.stopCount)
    }

    @Test
    fun givenUnReconocedorConNivel_whenSuenaElMicrofonoYLuegoTranscribe_thenDaElNivelYDespuesTranscribiendoSinNivel() =
        runTest {
            // Arrange
            field = "Saco harina,"
            val controller = controller()
            controller.start(languageTag = "es")
            runCurrent()
            recognizer.emit(SpeechEvent.Listening)
            recognizer.emit(SpeechEvent.Level(value = LEVEL))
            runCurrent()
            val listening = controller.state

            // Act
            recognizer.emit(SpeechEvent.Transcribing)
            recognizer.emit(SpeechEvent.Level(value = LEVEL))
            runCurrent()
            val transcribing = controller.state
            recognizer.emit(SpeechEvent.Final(text = "amaso 20 minutos"))
            runCurrent()

            // Assert
            assertEquals(
                DictationState(
                    isListening = true,
                    level = LEVEL,
                ),
                listening,
            )
            assertEquals(
                DictationState(
                    isListening = true,
                    isPreparing = true,
                    isTranscribing = true,
                ),
                transcribing,
            )
            assertEquals("Saco harina, amaso 20 minutos", field)
            assertTrue(updates.single { it.isFinal }.needsReview)
            assertEquals(DictationState(), controller.state)
        }

    @Test
    fun givenLoOido_whenSeCancela_thenSeLimpia() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial(text = "amaso"))
        runCurrent()

        // Act
        controller.cancel()

        // Assert
        assertEquals(DictationState(), controller.state)
        assertEquals(DictationState(), updates.last().state)
    }

    @Test
    fun givenUnModeloPreparandose_whenSePideParar_thenCancelaLaColeccionYQuedaInactivo() = runTest {
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Preparing(progress = 0.5f))
        runCurrent()

        controller.stop()
        assertEquals(DictationState(), controller.state)
        runCurrent()
        recognizer.emit(SpeechEvent.Final(text = "Resultado tardío"))
        runCurrent()

        assertEquals(0, recognizer.stopCount)
        assertEquals("", field)
        assertTrue(updates.none { it.isFinal })
    }
}
