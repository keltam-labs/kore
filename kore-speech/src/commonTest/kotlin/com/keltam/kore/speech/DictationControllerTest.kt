package com.keltam.kore.speech

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class DictationControllerTest {

    private val recognizer = FakeSpeechRecognizer()

    /** El campo del ViewModel: lo que el controlador lee y lo que escribe con cada cambio. */
    private var field = ""
    private val updates = mutableListOf<DictationUpdate>()

    @Test
    fun givenUnDictadoQueEsperaElFinal_whenOtraSesionLoReemplaza_thenSeApagaConElMotivo() = runTest {
        val first = controller(maxDuration = 1.seconds)
        val second = DictationController(recognizer, backgroundScope, currentText = { "" }, onUpdate = {})
        first.start("es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial("Hola"))
        runCurrent()
        advanceTimeBy(1_001)
        assertEquals(1, recognizer.stopCount)

        second.start("en")
        runCurrent()

        assertEquals(DictationState(), first.state)
        assertEquals(SpeechError.Replaced, updates.last().error)
        assertFalse(updates.last().isFinal)
        assertEquals("Hola", field)
        assertTrue(second.state.isListening)
        assertEquals(listOf("es", "en"), recognizer.languageTags)
    }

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
        recognizer.emit(SpeechEvent.Partial(text = "amaso 20 minutos", audio = partialAudio))
        recognizer.emit(SpeechEvent.Final(text = "amaso 20 minutos y horneo", audio = finalAudio))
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
    fun givenElModeloDeVozPreparandose_whenLaSesionTerminaSinFinal_thenElMicrofonoSeApaga() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Preparing(progress = PROGRESS))
        runCurrent()
        assertEquals(DictationState(isListening = true, isPreparing = true, progress = PROGRESS), controller.state)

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
    fun givenUnReconocedorConNivel_whenSuenaElMicrofonoYLuegoTranscribe_thenDaElNivelYDespuesTranscribiendoSinNivel() = runTest {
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
        assertEquals(DictationState(isListening = true, level = LEVEL), listening)
        assertEquals(DictationState(isListening = true, isPreparing = true, isTranscribing = true), transcribing)
        assertEquals("Saco harina, amaso 20 minutos", field)
        assertTrue(updates.single { it.isFinal }.needsReview)
        assertEquals(DictationState(), controller.state)
    }

    @Test
    fun givenUnDictadoEnCurso_whenLleganParcialesYElNivel_thenLoOidoLlegaAlEstadoSinLoQueHabiaEnElCampoNiPerderElNivel() = runTest {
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
        assertEquals(DictationState(isListening = true, level = LEVEL, heard = "amaso 20 minutos"), afterPartials)
        assertEquals(DictationState(isListening = true, level = LEVEL / 2, heard = "amaso 20 minutos"), controller.state)
        assertEquals("Saco harina, amaso 20 minutos", field)
    }

    @Test
    fun givenLoOido_whenSeTranscribeLoQueFalta_thenSigueALaVistaYSeLimpiaConElFinal() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial(text = "amaso"))
        runCurrent()

        // Act
        controller.stop()
        recognizer.emit(SpeechEvent.Transcribing)
        runCurrent()
        val transcribing = controller.state
        recognizer.emit(SpeechEvent.Final(text = "amaso y horneo"))
        runCurrent()

        // Assert
        assertEquals("amaso", transcribing.heard)
        assertTrue(transcribing.isTranscribing)
        assertEquals(DictationState(), controller.state)
        assertEquals("amaso y horneo", field)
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
    fun givenLoOido_whenLaSesionCierraSinFinal_thenSeLimpia() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial(text = "amaso"))
        runCurrent()

        // Act
        recognizer.end()
        runCurrent()

        // Assert
        assertEquals(DictationState(), controller.state)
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
    fun givenCapturaActiva_whenElMotorTranscribeSinPedirParar_thenIniciaLaEsperaDelFinal() = runTest {
        val controller = controller(finalTimeout = 2.seconds)
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Transcribing)
        runCurrent()

        advanceTimeBy(1_999)
        runCurrent()
        assertTrue(controller.state.isTranscribing)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(DictationState(), controller.state)
        assertEquals(SpeechError.FinalTimeout, updates.last().error)
        assertEquals(0, recognizer.stopCount)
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
                        emit(SpeechEvent.Transcribing)
                        delay(1999)
                        emit(SpeechEvent.Final("Hola"))
                    } finally {
                        withContext(NonCancellable) { finishCleanup.await() }
                    }
                }
                awaitCancellation()
            }
        }
        val controller = controller(finalTimeout = 2.seconds, engine = engine)
        controller.start(languageTag = "es")

        try {
            runCurrent()
            advanceTimeBy(2000)
            runCurrent()
            assertEquals("Hola", field)
            assertEquals("Hola", updates.single { it.isFinal }.text)
            assertEquals(DictationState(), controller.state)

            controller.start(languageTag = "es")
            runCurrent()
            advanceTimeBy(2001)
            runCurrent()
            assertEquals(1, listenCount)
            assertTrue(updates.none { it.error == SpeechError.FinalTimeout })
        } finally {
            finishCleanup.complete(Unit)
        }

        runCurrent()
        assertEquals(2, listenCount)
    }

    @Test
    fun givenUnMotorTranscribiendo_whenVenceYLaLimpiezaTarda_thenAvisaYEsperaParaReabrir() = runTest {
        val cleaningUp = CompletableDeferred<Unit>()
        val finishCleanup = CompletableDeferred<Unit>()
        var listenCount = 0
        val engine = object : SpeechRecognizer by recognizer {
            override fun listen(languageTag: String) = flow {
                listenCount++
                if (listenCount == 1) {
                    try {
                        emit(SpeechEvent.Partial("Hola"))
                        emit(SpeechEvent.Transcribing)
                        awaitCancellation()
                    } finally {
                        withContext(NonCancellable) {
                            cleaningUp.complete(Unit)
                            finishCleanup.await()
                        }
                    }
                }
                emit(SpeechEvent.Listening)
                awaitCancellation()
            }
        }
        val controller = controller(finalTimeout = 2.seconds, engine = engine)
        controller.start(languageTag = "es")
        runCurrent()

        try {
            advanceTimeBy(1_999)
            runCurrent()
            assertTrue(controller.state.isTranscribing)

            advanceTimeBy(1)
            runCurrent()
            assertTrue(cleaningUp.isCompleted)
            assertEquals(SpeechError.FinalTimeout, updates.last().error)
            assertEquals(DictationState(), controller.state)
            assertEquals("Hola", field)

            controller.start(languageTag = "es")
            runCurrent()
            advanceTimeBy(3_000)
            runCurrent()
            assertEquals(1, listenCount)
        } finally {
            finishCleanup.complete(Unit)
        }

        runCurrent()
        assertEquals(2, listenCount)
        assertTrue(controller.state.isListening)
        assertEquals("Hola", field)
        assertEquals(1, updates.count { it.error == SpeechError.FinalTimeout })
    }

    @Test
    fun givenUnDictadoEnElTope_whenElFinalLlegaDuranteLaEspera_thenPublicaEseFinalUnaSolaVez() = runTest {
        val controller = controller(maxDuration = 1.seconds, finalTimeout = 1.seconds)
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial(text = "Hola"))
        runCurrent()

        advanceTimeBy(1_001)
        assertEquals(1, recognizer.stopCount)
        assertTrue(controller.state.isListening)
        recognizer.emit(SpeechEvent.Final(text = "Hola Mundo"))
        runCurrent()
        advanceTimeBy(1_000)

        assertEquals("Hola mundo", updates.filter { it.isFinal }.single().text)
        assertEquals(DictationState(), controller.state)
    }

    @Test
    fun givenUnDictadoConUnParcial_whenElMotorNoEnviaElFinalAlVencerElTope_thenFinalizaConElUltimoParcial() = runTest {
        val controller = controller(maxDuration = 1.seconds, finalTimeout = 1.seconds)
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial(text = "Hola Mundo"))
        runCurrent()

        advanceTimeBy(1_001)
        assertEquals(1, recognizer.stopCount)
        assertTrue(updates.none { it.isFinal })
        advanceTimeBy(1_000)
        recognizer.emit(SpeechEvent.Final(text = "Resultado tardío"))
        runCurrent()

        val final = updates.filter { it.isFinal }.single()
        assertEquals("Hola mundo", final.text)
        assertEquals(SpeechError.FinalTimeout, final.error)
        assertTrue(final.needsReview)
        assertEquals(DictationState(), controller.state)
    }

    @Test
    fun givenUnDictadoEnElTope_whenElMotorCierraSinTerminal_thenConsolidaElParcial() = runTest {
        val controller = controller(maxDuration = 1.seconds)
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(SpeechEvent.Partial("Hola Mundo"))
        runCurrent()

        advanceTimeBy(1_001)
        assertEquals(1, recognizer.stopCount)
        recognizer.end()
        runCurrent()

        val final = updates.filter { it.isFinal }.single()
        assertEquals("Hola mundo", final.text)
        assertEquals(null, final.error)
        assertTrue(final.needsReview)
        assertEquals(DictationState(), controller.state)
    }

    @Test
    fun givenUnDictadoSinParciales_whenVenceElTopeYNoLlegaElFinal_thenPublicaUnFinalSinRevision() = runTest {
        field = "Texto existente"
        val controller = controller(maxDuration = 1.seconds, finalTimeout = 1.seconds)
        controller.start(languageTag = "es")
        runCurrent()

        advanceTimeBy(2_001)

        assertEquals(1, recognizer.stopCount)
        val final = updates.filter { it.isFinal }.single()
        assertEquals("Texto existente", final.text)
        assertEquals(SpeechError.FinalTimeout, final.error)
        assertFalse(final.needsReview)
        assertEquals(DictationState(), controller.state)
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

    private fun TestScope.controller(
        maxLength: Int = Int.MAX_VALUE,
        maxDuration: Duration = 300.seconds,
        finalTimeout: Duration = 5.seconds,
        engine: SpeechRecognizer = recognizer,
    ) = DictationController(
        speechRecognizer = engine,
        scope = backgroundScope,
        currentText = { field },
        corrections = SpeechCorrections { it.replace("Mundo", "mundo") },
        onUpdate = { update ->
            updates += update
            update.text?.let { field = it }
        },
        maxLength = maxLength,
        maxDuration = maxDuration,
        finalTimeout = finalTimeout,
    )

    private companion object {
        const val PROGRESS = 0.45f
        const val MAX_LENGTH = 10
        const val LEVEL = 0.6f
    }
}
