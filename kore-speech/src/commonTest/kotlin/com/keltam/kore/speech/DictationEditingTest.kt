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
            corrections = SpeechCorrections {
                it.replace(
                    oldValue = "Mundo",
                    newValue = "mundo",
                )
            },
            onUpdate = { update ->
                updates += update
                update.text?.let { text = it }
            },
        )
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "mundo"))
        runCurrent()

        // Act
        controller.discard()
        runCurrent()

        // Assert
        assertEquals(
            expected = "Hola",
            actual = text,
        )
        assertFalse(actual = controller.state.isListening)
    }

    @Test
    fun givenTextoEnElCampo_whenLleganParcialesYElFinal_thenLoDictadoSeSumaYQuedaParaRevisar() = runTest {
        // Arrange
        field = "Saco harina,"
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()

        // Act
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "amaso"))
        val partialAudio = SpeechAudio(
            samples = shortArrayOf(10),
            sampleRate = 16_000,
        )
        val finalAudio = SpeechAudio(
            samples = shortArrayOf(10, -20),
            sampleRate = 16_000,
        )
        recognizer.emit(
            event = SpeechEvent.Partial(
                text = "amaso 20 minutos",
                audio = partialAudio,
            ),
        )
        recognizer.emit(
            event = SpeechEvent.Final(
                text = "amaso 20 minutos y horneo",
                audio = finalAudio,
            ),
        )
        runCurrent()

        // Assert
        assertEquals(
            expected = "Saco harina, amaso 20 minutos y horneo",
            actual = field,
        )
        assertEquals(
            expected = partialAudio,
            actual = updates.single { it.state.heard == "amaso 20 minutos" }.audio,
        )
        val final = updates.single { it.isFinal }
        assertTrue(actual = final.needsReview)
        assertEquals(
            expected = finalAudio,
            actual = final.audio,
        )
        assertEquals(
            expected = DictationState(),
            actual = controller.state,
        )
    }

    @Test
    fun givenUnDictadoEnCurso_whenElUsuarioEscribe_thenPideElFinalUnaVezYLoEscritoQuedaDespuesDeLoDictado() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Saco harina"))
        runCurrent()

        // Act
        field = "Saco harina, amaso"
        controller.onUserTyped()
        controller.onUserTyped()
        recognizer.emit(event = SpeechEvent.Final(text = "Saco harina y levadura"))
        runCurrent()

        // Assert
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
        assertEquals(
            expected = "Saco harina y levadura, amaso",
            actual = field,
        )
        assertFalse(
            actual = updates.single { it.isFinal }.needsReview,
            message = "ya estaba escribiendo: no se le pide revisar",
        )
    }

    @Test
    fun givenLoDictadoEditadoPorElUsuario_whenLlegaElFinal_thenSuTextoQuedaTalCual() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "Saco harina"))
        runCurrent()

        // Act
        field = "Saco arina"
        recognizer.emit(event = SpeechEvent.Final(text = "Saco harina y levadura"))
        runCurrent()

        // Assert
        assertEquals(
            expected = "Saco arina",
            actual = field,
        )
    }

    @Test
    fun givenUnMaximoDeCaracteres_whenSeDictaDeMas_thenElCampoSeCortaEnElMaximo() = runTest {
        // Arrange
        val controller = controller(maxLength = MAX_LENGTH)
        controller.start(languageTag = "es")
        runCurrent()

        // Act
        recognizer.emit(event = SpeechEvent.Partial(text = "amaso veinte minutos"))
        runCurrent()

        // Assert
        assertEquals(
            expected = "amaso vein",
            actual = field,
        )
    }

    @Test
    fun givenUnLimiteYUnSufijoTecleado_whenLlegaElFinal_thenSoloSeRecortaElDictado() = runTest {
        field = "hola"
        val controller = controller(maxLength = MAX_LENGTH)
        controller.start(languageTag = "es")
        runCurrent()

        field += " tú"
        controller.onUserTyped()
        recognizer.emit(event = SpeechEvent.Partial(text = "h"))
        runCurrent()
        assertEquals(
            expected = "hola h tú",
            actual = field,
        )

        recognizer.emit(event = SpeechEvent.Final(text = "hola mundo"))
        runCurrent()

        assertEquals(
            expected = "hola ho tú",
            actual = field,
        )
    }

    @Test
    fun givenTextoTecleadoSobreElLimite_whenLlegaElFinal_thenConservaTodoLoTecleado() = runTest {
        field = "hola"
        val controller = controller(maxLength = MAX_LENGTH)
        controller.start(languageTag = "es")
        runCurrent()

        field += " tú y todos"
        controller.onUserTyped()
        recognizer.emit(event = SpeechEvent.Final(text = "hola mundo"))
        runCurrent()

        assertEquals(
            expected = "hola tú y todos",
            actual = field,
        )
    }

    @Test
    fun givenDictadoEnCurso_whenLleganParcialesYNivel_thenReemplazaElTextoYConservaElNivel() = runTest {
        // Arrange
        field = "Saco harina,"
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()

        // Act
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Level(value = LEVEL))
        recognizer.emit(event = SpeechEvent.Partial(text = "amaso"))
        recognizer.emit(event = SpeechEvent.Partial(text = "amaso 20 minutos"))
        runCurrent()
        val afterPartials = controller.state
        recognizer.emit(event = SpeechEvent.Level(value = LEVEL / 2))
        runCurrent()

        // Assert
        assertEquals(
            expected = DictationState(
                isListening = true,
                level = LEVEL,
                heard = "amaso 20 minutos",
            ),
            actual = afterPartials,
        )
        assertEquals(
            expected = DictationState(
                isListening = true,
                level = LEVEL / 2,
                heard = "amaso 20 minutos",
            ),
            actual = controller.state,
        )
        assertEquals(
            expected = "Saco harina, amaso 20 minutos",
            actual = field,
        )
    }

    @Test
    fun givenLoOido_whenLlegaNoSpeech_thenLimpiaLaVistaYConservaElBorrador() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "amaso"))
        runCurrent()

        // Act
        recognizer.emit(event = SpeechEvent.Failure(error = SpeechError.NoSpeech))
        runCurrent()

        // Assert
        assertEquals(
            expected = "",
            actual = controller.state.heard,
        )
        assertEquals(
            expected = "amaso",
            actual = field,
        )
        assertEquals(
            expected = null,
            actual = updates.last().error,
        )
    }

    @Test
    fun givenLoOido_whenSeDescartaConLaBarra_thenSeLimpiaYElCampoVuelveAComoEstaba() = runTest {
        // Arrange
        field = "Saco harina"
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Partial(text = "amaso"))
        runCurrent()

        // Act
        controller.discard()

        // Assert
        assertEquals(
            expected = DictationState(),
            actual = controller.state,
        )
        assertEquals(
            expected = "Saco harina",
            actual = field,
        )
    }

    @Test
    fun givenUnComandoMalOido_whenSeDicta_thenElCampoLoMuestraCorregidoYLoDemasQuedaIgual() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()

        // Act
        recognizer.emit(event = SpeechEvent.Partial(text = "Hola Mundo para María"))
        runCurrent()
        val partial = field
        val heard = controller.state.heard
        recognizer.emit(event = SpeechEvent.Final(text = "Hola Mundo para María."))
        runCurrent()

        // Assert
        assertEquals(
            expected = "Hola mundo para María",
            actual = partial,
        )
        assertEquals(
            expected = "Hola mundo para María",
            actual = heard,
        )
        assertEquals(
            expected = "Hola mundo para María.",
            actual = field,
        )
    }

    @Test
    fun givenTextoEnElCampo_whenLlegaUnFinalVacio_thenConservaLoEscritoSinMarcarRevision() = runTest {
        field = "Texto existente"
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Final(text = "  "))
        runCurrent()

        val final = updates.filter { it.isFinal }.single()
        assertEquals(
            expected = "Texto existente",
            actual = final.text,
        )
        assertFalse(actual = final.needsReview)
    }

    @Test
    fun givenEspacioSoloParaElSeparador_whenLlegaUnFinalConTexto_thenNoMarcaRevision() = runTest {
        field = "Hola"
        val controller = controller(maxLength = 5)
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Final(text = "mundo"))
        runCurrent()

        assertFalse(actual = updates.filter { it.isFinal }.single().needsReview)
    }
}
