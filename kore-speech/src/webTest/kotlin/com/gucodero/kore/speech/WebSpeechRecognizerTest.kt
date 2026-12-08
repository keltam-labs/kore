package com.gucodero.kore.speech

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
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
            listOf(SpeechEvent.Listening, SpeechEvent.Partial("Hola mun"), SpeechEvent.Partial("Hola mundo"), SpeechEvent.Final("Hola mundo.")),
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
        assertEquals(emptyList(), events)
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
        for (code in expected.keys + "network") {
            val events = mutableListOf<SpeechEvent>()
            val job = launch { recognizer.listen("en-GB").toList(events) }
            runCurrent()
            bridge.handles.last().events.error(code)
            bridge.handles.last().events.ended()
            job.join()

            val failure = assertIs<SpeechEvent.Failure>(events.single())
            if (code == "network") assertIs<SpeechError.Failed>(failure.error)
            else assertEquals(expected.getValue(code), failure.error)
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
        bridge.microphone = null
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

    private class FakeBridge(
        override var isSupported: Boolean = true,
        override var isSecureContext: Boolean = true,
    ) : WebSpeechBridge {
        val handles = mutableListOf<FakeHandle>()
        var microphone: Boolean? = true
        var onDeviceChange: (() -> Unit)? = null

        override suspend fun hasMicrophone(): Boolean? = microphone

        override fun observeDevices(onChange: () -> Unit): () -> Unit {
            onDeviceChange = onChange
            return { onDeviceChange = null }
        }

        override fun create(languageTag: String, events: WebSpeechEvents): WebSpeechHandle =
            FakeHandle(languageTag, events).also { handles += it }
    }

    private class FakeHandle(val languageTag: String, val events: WebSpeechEvents) : WebSpeechHandle {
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
