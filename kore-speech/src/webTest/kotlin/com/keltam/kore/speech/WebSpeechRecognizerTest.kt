package com.keltam.kore.speech

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.single
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class WebSpeechRecognizerTest {
    @Test
    fun givenUnaSesionWeb_whenLleganParcialesFinalYFin_thenEntregaTextoAcumuladoYUnTerminal() = runTest {
        val bridge = FakeBridge()
        val recognizer = WebSpeechRecognizer(bridge)
        val events = mutableListOf<SpeechEvent>()
        val job = launch { recognizer.listen("zh-Hant-TW-u-nu-hanidec").toList(events) }
        runCurrent()
        val handle = bridge.handles.single()

        handle.events.started()
        handle.events.started()
        handle.events.result(listOf(WebSpeechPart("Hola ", true), WebSpeechPart("mun", false)))
        handle.events.result(listOf(WebSpeechPart("Hola ", true), WebSpeechPart("mundo", false)))
        handle.events.result(listOf(WebSpeechPart("Hola ", true), WebSpeechPart("mundo.", true)))
        handle.events.ended()
        handle.events.error("network")
        job.join()

        assertEquals("zh-Hant-TW-u-nu-hanidec", handle.languageTag)
        assertEquals(SpeechPartialCadence.Live, recognizer.partialCadence)
        assertFalse(recognizer.replaysOverlap)
        assertEquals(
            listOf(
                SpeechEvent.Listening,
                SpeechEvent.Partial("Hola mun"),
                SpeechEvent.Partial("Hola mundo"),
                SpeechEvent.Final("Hola mundo."),
            ),
            events,
        )
        assertEquals(1, handle.aborts)
        assertFailsWith<IllegalArgumentException> { recognizer.listen("es_PE") }
    }

    @Test
    fun givenUnaSesionActiva_whenSePideElFinal_thenParaUnaVezYEsperaElResultado() = runTest {
        val bridge = FakeBridge()
        val recognizer = WebSpeechRecognizer(bridge)
        val events = mutableListOf<SpeechEvent>()
        val job = launch { recognizer.listen("es-PE").toList(events) }
        runCurrent()
        val handle = bridge.handles.single()

        recognizer.stop()
        recognizer.stop()
        runCurrent()
        assertEquals(1, handle.stops)
        assertEquals(0, handle.aborts)
        assertEquals(emptyList(), events)

        handle.events.result(listOf(WebSpeechPart("Hola", true)))
        job.join()
        assertEquals(listOf<SpeechEvent>(SpeechEvent.Final("Hola")), events)
    }

    @Test
    fun givenDosColecciones_whenSeReemplazaYCancela_thenAbortaAmbasYSilenciaEventosTardios() = runTest {
        val bridge = FakeBridge()
        val recognizer = WebSpeechRecognizer(bridge)
        val events = mutableListOf<SpeechEvent>()
        val first = launch { recognizer.listen("es-PE").toList(events) }
        runCurrent()
        val second = launch { recognizer.listen("en-GB").toList(events) }
        runCurrent()
        first.join()
        val (initial, replacement) = bridge.handles

        initial.events.ended()
        second.cancelAndJoin()
        replacement.events.result(listOf(WebSpeechPart("Late", true)))
        recognizer.stop()

        assertEquals(1, initial.aborts)
        assertEquals(1, replacement.aborts)
        assertEquals(0, replacement.stops)
        assertEquals(listOf<SpeechEvent>(SpeechEvent.Failure(SpeechError.Replaced)), events)
    }

    @Test
    fun givenUnArranqueSinCallbacks_whenVenceElPlazo_thenFallaYAborta() = runTest {
        val bridge = FakeBridge()
        val recognizer = WebSpeechRecognizer(
            bridge,
            startupTimeout = 1.seconds,
        )
        val events = mutableListOf<SpeechEvent>()
        val job = launch { recognizer.listen("es-PE").toList(events) }
        runCurrent()
        val handle = bridge.handles.single()

        advanceTimeBy(999)
        assertEquals(emptyList(), events)
        assertEquals(0, handle.aborts)

        advanceTimeBy(1)
        runCurrent()
        assertTrue(job.isCompleted)
        assertEquals(
            listOf<SpeechEvent>(SpeechEvent.Failure(SpeechError.Unavailable(SpeechUnavailableReason.NoRecognizer))),
            events,
        )
        assertEquals(1, handle.aborts)

        handle.events.started()
        recognizer.stop()
        assertEquals(0, handle.stops)
    }

    @Test
    fun givenUnResultadoAntesDelInicio_whenPasaElPlazo_thenConservaLaSesion() = runTest {
        val bridge = FakeBridge()
        val recognizer = WebSpeechRecognizer(
            bridge,
            startupTimeout = 1.seconds,
        )
        val events = mutableListOf<SpeechEvent>()
        val job = launch { recognizer.listen("es-PE").toList(events) }
        runCurrent()
        val handle = bridge.handles.single()

        handle.events.result(listOf(WebSpeechPart("Hola", false)))
        advanceTimeBy(1_001)
        assertEquals(0, handle.aborts)

        handle.events.ended()
        job.join()
        assertEquals(listOf(SpeechEvent.Partial("Hola"), SpeechEvent.Failure(SpeechError.NoSpeech)), events)
    }

    @Test
    fun givenErroresDelNavegador_whenFalla_thenMapeaElMotivo() = runTest {
        val bridge = FakeBridge()
        val recognizer = WebSpeechRecognizer(bridge)
        val expected = mapOf(
            "not-allowed" to SpeechError.PermissionDenied,
            "service-not-allowed" to SpeechError.ServiceNotAllowed,
            "audio-capture" to SpeechError.Unavailable(SpeechUnavailableReason.NoMicrophone),
            "no-speech" to SpeechError.NoSpeech,
            "language-not-supported" to SpeechError.Unavailable(SpeechUnavailableReason.LanguageNotSupported),
        )
        for ((code, hasPartial) in (expected.keys + "network").flatMap { listOf(it to false, it to true) }) {
            val events = mutableListOf<SpeechEvent>()
            val job = launch { recognizer.listen("en-GB").toList(events) }
            runCurrent()
            val handle = bridge.handles.last()
            if (hasPartial) {
                handle.events.result(listOf(WebSpeechPart("Hello", false)))
            }
            handle.events.error(code)
            handle.events.ended()
            job.join()

            assertEquals(if (hasPartial) listOf(SpeechEvent.Partial("Hello")) else emptyList(), events.dropLast(1))
            val failure = assertIs<SpeechEvent.Failure>(events.last())
            if (code == "network") {
                assertIs<SpeechError.Failed>(failure.error)
            } else {
                assertEquals(expected.getValue(code), failure.error)
            }
            assertEquals(1, handle.aborts)
        }
    }

    @Test
    fun givenApiAusenteOContextoInseguro_whenSeIntentaEscuchar_thenInformaElMotivoSinAbrirMicrofono() = runTest {
        val bridge = FakeBridge(isSupported = false)
        val recognizer = WebSpeechRecognizer(bridge)
        for (reason in listOf(SpeechUnavailableReason.BrowserNotSupported, SpeechUnavailableReason.InsecureContext)) {
            assertEquals(SpeechAvailability.Unavailable(reason), recognizer.checkAvailability())
            assertEquals(SpeechEvent.Failure(SpeechError.Unavailable(reason)), recognizer.listen("es-PE").single())
            bridge.isSecureContext = false
        }
        assertEquals(emptyList(), bridge.handles)
    }

    @Test
    fun givenCambiosDeMicrófono_whenElNavegadorAvisa_thenActualizaDisponibilidad() = runTest {
        val bridge = FakeBridge()
        val recognizer = WebSpeechRecognizer(bridge)
        val changes = mutableListOf<SpeechAvailability>()
        val job = launch { recognizer.availabilityChanges.toList(changes) }
        runCurrent()
        bridge.microphone = false
        bridge.onDeviceChange?.invoke()
        runCurrent()
        val reason = SpeechUnavailableReason.NoMicrophone
        assertEquals(SpeechEvent.Failure(SpeechError.Unavailable(reason)), recognizer.listen("es-PE").single())
        bridge.microphone = true
        bridge.onDeviceChange?.invoke()
        runCurrent()
        job.cancelAndJoin()

        assertEquals(
            listOf(SpeechAvailability.Available, SpeechAvailability.Unavailable(reason), SpeechAvailability.Available),
            changes,
        )
        assertNull(bridge.onDeviceChange)
    }

    @Test
    fun givenAusenciaEnCache_whenSeConectaUnMicrofonoYSeEscucha_thenAbreLaSesion() = runTest {
        val bridge = FakeBridge().apply { microphone = false }
        val recognizer = WebSpeechRecognizer(bridge)
        assertEquals(
            SpeechAvailability.Unavailable(SpeechUnavailableReason.NoMicrophone),
            recognizer.checkAvailability(),
        )
        bridge.microphone = true

        val events = mutableListOf<SpeechEvent>()
        val job = launch { recognizer.listen("es-PE").toList(events) }
        runCurrent()
        bridge.handles
            .single()
            .events
            .result(listOf(WebSpeechPart("Hola", true)))
        job.join()

        assertEquals(SpeechAvailability.Available, recognizer.availability)
        assertEquals(listOf<SpeechEvent>(SpeechEvent.Final("Hola")), events)
    }

    @Test
    fun givenUnaSesionActiva_whenSeRechazaOtra_thenLaPrimeraPuedeTerminar() = runTest {
        val bridge = FakeBridge()
        val recognizer = WebSpeechRecognizer(bridge)
        val events = mutableListOf<SpeechEvent>()
        val job = launch { recognizer.listen("es-PE").toList(events) }
        runCurrent()
        val handle = bridge.handles.single()
        handle.events.started()
        bridge.microphone = false
        val reason = SpeechUnavailableReason.NoMicrophone
        assertEquals(SpeechAvailability.Unavailable(reason), recognizer.checkAvailability())

        assertEquals(SpeechEvent.Failure(SpeechError.Unavailable(reason)), recognizer.listen("en-GB").single())
        assertEquals(0, handle.aborts)
        assertEquals(1, bridge.handles.size)
        recognizer.stop()
        assertEquals(1, handle.stops)
        handle.events.result(listOf(WebSpeechPart("Hola", true)))
        job.join()

        assertEquals(listOf(SpeechEvent.Listening, SpeechEvent.Final("Hola")), events)
    }

    @Test
    fun givenAusenciaConfirmada_whenVenceElSondeo_thenConservaElValorSinEmitirUnCambio() = runTest {
        val bridge = FakeBridge().apply { microphone = false }
        val recognizer = WebSpeechRecognizer(bridge)
        val changes = mutableListOf<SpeechAvailability>()
        val job = launch { recognizer.availabilityChanges.toList(changes) }
        runCurrent()
        val unavailable = SpeechAvailability.Unavailable(SpeechUnavailableReason.NoMicrophone)
        assertEquals(listOf<SpeechAvailability>(unavailable), changes)

        bridge.microphone = true
        bridge.probeDelayMillis = 2_000
        bridge.onDeviceChange?.invoke()
        advanceTimeBy(1_001)

        assertEquals(unavailable, recognizer.availability)
        assertEquals(listOf<SpeechAvailability>(unavailable), changes)
        job.cancelAndJoin()
    }

    @Test
    fun givenModoVozSinNiveles_whenTerminaElHablaOElParcialSeEstanca_thenCierraYPermiteReanudar() = runTest {
        val bridge = FakeBridge()
        val recognizer = WebSpeechRecognizer(bridge)
        val updates = mutableListOf<VoiceModeUpdate>()
        val voice = VoiceModeController(recognizer, backgroundScope, { updates += it })

        voice.start("es-PE")
        runCurrent()
        val first = bridge.handles.single()
        first.events.started()
        first.events.speechEnded()
        runCurrent()
        assertEquals(1, first.stops)
        first.events.result(listOf(WebSpeechPart("Hola", true)))
        first.events.ended()
        runCurrent()
        assertEquals(VoiceModePhase.Paused, voice.state.phase)

        voice.resume("en-GB")
        runCurrent()
        val second = bridge.handles.last()
        assertEquals("en-GB", second.languageTag)
        second.events.started()
        second.events.result(listOf(WebSpeechPart("Hello", false)))
        runCurrent()
        advanceTimeBy(2_001)
        assertEquals(1, second.stops)
        second.events.result(listOf(WebSpeechPart("Hello.", true)))
        runCurrent()

        assertEquals(listOf("Hola", "Hello."), updates.mapNotNull { it.utterance })
        assertEquals(VoiceModePhase.Paused, voice.state.phase)
    }

    @Test
    fun givenUnFinalWebSinFinDeHabla_whenLlegaElTexto_thenEntregaUnaFraseSinReabrir() = runTest {
        val bridge = FakeBridge()
        val recognizer = WebSpeechRecognizer(bridge)
        val updates = mutableListOf<VoiceModeUpdate>()
        val voice = VoiceModeController(recognizer, backgroundScope, { updates += it })

        voice.start("es-PE")
        runCurrent()
        val handle = bridge.handles.single()
        handle.events.started()
        handle.events.result(listOf(WebSpeechPart("Hola.", true)))
        runCurrent()
        advanceTimeBy(3_000)
        runCurrent()

        assertEquals(listOf("Hola."), updates.mapNotNull { it.utterance })
        assertEquals(VoiceModePhase.Paused, voice.state.phase)
        assertEquals(1, bridge.handles.size)
        assertEquals(0, handle.stops)
    }

    @Test
    fun givenUnParcialWebSinFinal_whenElNavegadorCierra_thenElModoVozDescartaLaFrase() = runTest {
        val bridge = FakeBridge()
        val recognizer = WebSpeechRecognizer(bridge)
        val updates = mutableListOf<VoiceModeUpdate>()
        val voice = VoiceModeController(recognizer, backgroundScope, { updates += it })
        voice.start("es")
        runCurrent()
        val handle = bridge.handles.single()
        handle.events.started()
        handle.events.result(listOf(WebSpeechPart("Hola", false)))
        runCurrent()
        assertEquals("Hola", voice.state.heard)

        handle.events.ended()
        runCurrent()

        assertTrue(updates.none { it.utterance != null })
        assertEquals("", voice.state.heard)
        assertEquals(VoiceModePhase.Listening, voice.state.phase)
    }

    @Test
    fun givenUnParcialWebSinFinal_whenElNavegadorCierra_thenElDictadoLoConservaSinError() = runTest {
        val bridge = FakeBridge()
        val recognizer = WebSpeechRecognizer(bridge)
        val updates = mutableListOf<DictationUpdate>()
        var draft = "Borrador"
        val dictation = DictationController(
            recognizer,
            backgroundScope,
            currentText = { draft },
            onUpdate = {
                updates += it
                it.text?.let { text -> draft = text }
            },
        )
        dictation.start("es")
        runCurrent()
        val handle = bridge.handles.single()
        handle.events.started()
        handle.events.result(listOf(WebSpeechPart("Hola", false)))
        runCurrent()
        assertEquals("Borrador Hola", draft)

        handle.events.ended()
        runCurrent()

        assertEquals("Borrador Hola", draft)
        assertFalse(dictation.state.isListening)
        assertTrue(updates.none { it.error != null })
    }

    private class FakeBridge(
        override var isSupported: Boolean = true,
        override var isSecureContext: Boolean = true,
    ) : WebSpeechBridge {
        val handles = mutableListOf<FakeHandle>()
        var microphone: Boolean? = true
        var probeDelayMillis: Long = 0
        var onDeviceChange: (() -> Unit)? = null

        override suspend fun hasMicrophone(): Boolean? {
            delay(probeDelayMillis)
            return microphone
        }

        override fun observeDevices(onChange: () -> Unit): () -> Unit {
            onDeviceChange = onChange
            return { onDeviceChange = null }
        }

        override fun create(
            languageTag: String,
            events: WebSpeechEvents,
        ): WebSpeechHandle = FakeHandle(languageTag, events).also { handles += it }
    }

    private class FakeHandle(
        val languageTag: String,
        val events: WebSpeechEvents,
    ) : WebSpeechHandle {
        var stops = 0
        var aborts = 0

        override fun start() = Unit

        override fun stop() {
            stops++
        }

        override fun dispose() {
            aborts++
        }
    }
}
