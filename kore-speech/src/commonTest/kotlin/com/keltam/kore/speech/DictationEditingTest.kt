package com.keltam.kore.speech

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
internal class DictationEditingTest : DictationFixture() {
    @Test
    fun givenUnDictadoEnCurso_whenSeCancelaConLaBarra_thenElCampoVuelveAComoEstaba() = runTest {
        // Arrange
        var text = "Hola"
        val updates = mutableListOf<DictationUpdate>()
        val recognizer = FakeSpeechRecognizer()
        val controller = DictationController(
            speechRecognizer = recognizer,
            scope = backgroundScope,
            currentText = { text },
            corrections = SpeechCorrections { it.replace("Mundo", "mundo") },
            onUpdate = { update ->
                updates += update
                update.text?.let { text = it }
            },
        )
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial(text = "mundo"))
        runCurrent()

        // Act
        controller.discard()
        runCurrent()

        // Assert
        assertEquals("Hola", text)
        assertFalse(controller.state.isListening)
    }

    @Test
    fun givenTextoEnElCampo_whenLleganParcialesYElFinal_thenLoDictadoSeSumaYQuedaParaRevisar() = runTest {
        // Arrange
        field = "Saco harina,"
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()

        // Act
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "amaso"))
        val partialAudio = SpeechAudio(shortArrayOf(10), 16_000)
        val finalAudio = SpeechAudio(shortArrayOf(10, -20), 16_000)
        recognizer.emit(
            SpeechEvent.Partial(
                text = "amaso 20 minutos",
                audio = partialAudio,
            ),
        )
        recognizer.emit(
            SpeechEvent.Final(
                text = "amaso 20 minutos y horneo",
                audio = finalAudio,
            ),
        )
        runCurrent()

        // Assert
        assertEquals("Saco harina, amaso 20 minutos y horneo", field)
        assertEquals(partialAudio, updates.single { it.state.heard == "amaso 20 minutos" }.audio)
        val final = updates.single { it.isFinal }
        assertTrue(final.needsReview)
        assertEquals(finalAudio, final.audio)
        assertEquals(DictationState(), controller.state)
    }

    @Test
    fun givenUnDictadoEnCurso_whenElUsuarioEscribe_thenPideElFinalUnaVezYLoEscritoQuedaDespuesDeLoDictado() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "Saco harina"))
        runCurrent()

        // Act
        field = "Saco harina, amaso"
        controller.onUserTyped()
        controller.onUserTyped()
        recognizer.emit(SpeechEvent.Final(text = "Saco harina y levadura"))
        runCurrent()

        // Assert
        assertEquals(1, recognizer.stopCount)
        assertEquals("Saco harina y levadura, amaso", field)
        assertFalse(updates.single { it.isFinal }.needsReview, "ya estaba escribiendo: no se le pide revisar")
    }

    @Test
    fun givenLoDictadoEditadoPorElUsuario_whenLlegaElFinal_thenSuTextoQuedaTalCual() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial(text = "Saco harina"))
        runCurrent()

        // Act
        field = "Saco arina"
        recognizer.emit(SpeechEvent.Final(text = "Saco harina y levadura"))
        runCurrent()

        // Assert
        assertEquals("Saco arina", field)
    }

    @Test
    fun givenUnMaximoDeCaracteres_whenSeDictaDeMas_thenElCampoSeCortaEnElMaximo() = runTest {
        // Arrange
        val controller = controller(maxLength = MAX_LENGTH)
        controller.start(languageTag = "es")
        runCurrent()

        // Act
        recognizer.emit(SpeechEvent.Partial(text = "amaso veinte minutos"))
        runCurrent()

        // Assert
        assertEquals("amaso vein", field)
    }

    @Test
    fun givenUnLimiteYUnSufijoTecleado_whenLlegaElFinal_thenSoloSeRecortaElDictado() = runTest {
        field = "hola"
        val controller = controller(maxLength = MAX_LENGTH)
        controller.start(languageTag = "es")
        runCurrent()

        field += " tú"
        controller.onUserTyped()
        recognizer.emit(SpeechEvent.Partial(text = "h"))
        runCurrent()
        assertEquals("hola h tú", field)

        recognizer.emit(SpeechEvent.Final(text = "hola mundo"))
        runCurrent()

        assertEquals("hola ho tú", field)
    }

    @Test
    fun givenTextoTecleadoSobreElLimite_whenLlegaElFinal_thenConservaTodoLoTecleado() = runTest {
        field = "hola"
        val controller = controller(maxLength = MAX_LENGTH)
        controller.start(languageTag = "es")
        runCurrent()

        field += " tú y todos"
        controller.onUserTyped()
        recognizer.emit(SpeechEvent.Final(text = "hola mundo"))
        runCurrent()

        assertEquals("hola tú y todos", field)
    }

    @Test
    fun givenDictadoEnCurso_whenLleganParcialesYNivel_thenReemplazaElTextoYConservaElNivel() = runTest {
        // Arrange
        field = "Saco harina,"
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()

        // Act
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Level(value = LEVEL))
        recognizer.emit(SpeechEvent.Partial(text = "amaso"))
        recognizer.emit(SpeechEvent.Partial(text = "amaso 20 minutos"))
        runCurrent()
        val afterPartials = controller.state
        recognizer.emit(SpeechEvent.Level(value = LEVEL / 2))
        runCurrent()

        // Assert
        assertEquals(
            DictationState(
                isListening = true,
                level = LEVEL,
                heard = "amaso 20 minutos",
            ),
            afterPartials,
        )
        assertEquals(
            DictationState(
                isListening = true,
                level = LEVEL / 2,
                heard = "amaso 20 minutos",
            ),
            controller.state,
        )
        assertEquals("Saco harina, amaso 20 minutos", field)
    }

    @Test
    fun givenLoOido_whenLlegaNoSpeech_thenLimpiaLaVistaYConservaElBorrador() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial(text = "amaso"))
        runCurrent()

        // Act
        recognizer.emit(SpeechEvent.Failure(SpeechError.NoSpeech))
        runCurrent()

        // Assert
        assertEquals("", controller.state.heard)
        assertEquals("amaso", field)
        assertEquals(null, updates.last().error)
    }

    @Test
    fun givenLoOido_whenSeDescartaConLaBarra_thenSeLimpiaYElCampoVuelveAComoEstaba() = runTest {
        // Arrange
        field = "Saco harina"
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial(text = "amaso"))
        runCurrent()

        // Act
        controller.discard()

        // Assert
        assertEquals(DictationState(), controller.state)
        assertEquals("Saco harina", field)
    }

    @Test
    fun givenUnComandoMalOido_whenSeDicta_thenElCampoLoMuestraCorregidoYLoDemasQuedaIgual() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()

        // Act
        recognizer.emit(SpeechEvent.Partial(text = "Hola Mundo para María"))
        runCurrent()
        val partial = field
        val heard = controller.state.heard
        recognizer.emit(SpeechEvent.Final(text = "Hola Mundo para María."))
        runCurrent()

        // Assert
        assertEquals("Hola mundo para María", partial)
        assertEquals("Hola mundo para María", heard)
        assertEquals("Hola mundo para María.", field)
    }

    @Test
    fun givenTextoEnElCampo_whenLlegaUnFinalVacio_thenConservaLoEscritoSinMarcarRevision() = runTest {
        field = "Texto existente"
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Final(text = "  "))
        runCurrent()

        val final = updates.filter { it.isFinal }.single()
        assertEquals("Texto existente", final.text)
        assertFalse(final.needsReview)
    }

    @Test
    fun givenEspacioSoloParaElSeparador_whenLlegaUnFinalConTexto_thenNoMarcaRevision() = runTest {
        field = "Hola"
        val controller = controller(maxLength = 5)
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Final(text = "mundo"))
        runCurrent()

        assertFalse(updates.filter { it.isFinal }.single().needsReview)
    }
}
