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
        val recognizer = WebSpeechRecognizer(bridge = bridge)
        val events = mutableListOf<SpeechEvent>()
        val job = launch { recognizer.listen(languageTag = "zh-Hant-TW-u-nu-hanidec").toList(destination = events) }
        runCurrent()
        val handle = bridge.handles.single()

        handle.events.started()
        handle.events.started()
        handle.events.result(
            parts = listOf(
                WebSpeechPart(
                    text = "Hola ",
                    isFinal = true,
                ),
                WebSpeechPart(
                    text = "mun",
                    isFinal = false,
                ),
            ),
        )
        handle.events.result(
            parts = listOf(
                WebSpeechPart(
                    text = "Hola ",
                    isFinal = true,
                ),
                WebSpeechPart(
                    text = "mundo",
                    isFinal = false,
                ),
            ),
        )
        handle.events.result(
            parts = listOf(
                WebSpeechPart(
                    text = "Hola ",
                    isFinal = true,
                ),
                WebSpeechPart(
                    text = "mundo.",
                    isFinal = true,
                ),
            ),
        )
        handle.events.ended()
        handle.events.error(code = "network")
        job.join()

        assertEquals(
            expected = "zh-Hant-TW-u-nu-hanidec",
            actual = handle.languageTag,
        )
        assertEquals(
            expected = SpeechPartialCadence.Live,
            actual = recognizer.partialCadence,
        )
        assertFalse(actual = recognizer.replaysOverlap)
        assertEquals(
            expected = listOf(
                SpeechEvent.Listening,
                SpeechEvent.Partial(text = "Hola mun"),
                SpeechEvent.Partial(text = "Hola mundo"),
                SpeechEvent.Final(text = "Hola mundo."),
            ),
            actual = events,
        )
        assertEquals(
            expected = 1,
            actual = handle.aborts,
        )
        assertFailsWith<IllegalArgumentException> { recognizer.listen(languageTag = "es_PE") }
    }

    @Test
    fun givenUnaSesionActiva_whenSePideElFinal_thenParaUnaVezYEsperaElResultado() = runTest {
        val bridge = FakeBridge()
        val recognizer = WebSpeechRecognizer(bridge = bridge)
        val events = mutableListOf<SpeechEvent>()
        val job = launch { recognizer.listen(languageTag = "es-PE").toList(destination = events) }
        runCurrent()
        val handle = bridge.handles.single()

        recognizer.stop()
        recognizer.stop()
        runCurrent()
        assertEquals(
            expected = 1,
            actual = handle.stops,
        )
        assertEquals(
            expected = 0,
            actual = handle.aborts,
        )
        assertEquals(
            expected = emptyList(),
            actual = events,
        )

        handle.events.result(
            parts = listOf(
                element = WebSpeechPart(
                    text = "Hola",
                    isFinal = true,
                ),
            ),
        )
        job.join()
        assertEquals(
            expected = listOf<SpeechEvent>(element = SpeechEvent.Final(text = "Hola")),
            actual = events,
        )
    }

    @Test
    fun givenDosColecciones_whenSeReemplazaYCancela_thenAbortaAmbasYSilenciaEventosTardios() = runTest {
        val bridge = FakeBridge()
        val recognizer = WebSpeechRecognizer(bridge = bridge)
        val events = mutableListOf<SpeechEvent>()
        val first = launch { recognizer.listen(languageTag = "es-PE").toList(destination = events) }
        runCurrent()
        val second = launch { recognizer.listen(languageTag = "en-GB").toList(destination = events) }
        runCurrent()
        first.join()
        val (initial, replacement) = bridge.handles

        initial.events.ended()
        second.cancelAndJoin()
        replacement.events.result(
            parts = listOf(
                element = WebSpeechPart(
                    text = "Late",
                    isFinal = true,
                ),
            ),
        )
        recognizer.stop()

        assertEquals(
            expected = 1,
            actual = initial.aborts,
        )
        assertEquals(
            expected = 1,
            actual = replacement.aborts,
        )
        assertEquals(
            expected = 0,
            actual = replacement.stops,
        )
        assertEquals(
            expected = listOf<SpeechEvent>(element = SpeechEvent.Failure(error = SpeechError.Replaced)),
            actual = events,
        )
    }

    @Test
    fun givenUnArranqueSinCallbacks_whenVenceElPlazo_thenFallaYAborta() = runTest {
        val bridge = FakeBridge()
        val recognizer = WebSpeechRecognizer(
            bridge = bridge,
            startupTimeout = 1.seconds,
        )
        val events = mutableListOf<SpeechEvent>()
        val job = launch { recognizer.listen(languageTag = "es-PE").toList(destination = events) }
        runCurrent()
        val handle = bridge.handles.single()

        advanceTimeBy(delayTimeMillis = 999)
        assertEquals(
            expected = emptyList(),
            actual = events,
        )
        assertEquals(
            expected = 0,
            actual = handle.aborts,
        )

        advanceTimeBy(delayTimeMillis = 1)
        runCurrent()
        assertTrue(actual = job.isCompleted)
        assertEquals(
            expected = listOf<SpeechEvent>(
                element = SpeechEvent.Failure(
                    error = SpeechError.Unavailable(reason = SpeechUnavailableReason.NoRecognizer),
                ),
            ),
            actual = events,
        )
        assertEquals(
            expected = 1,
            actual = handle.aborts,
        )

        handle.events.started()
        recognizer.stop()
        assertEquals(
            expected = 0,
            actual = handle.stops,
        )
    }

    @Test
    fun givenUnResultadoAntesDelInicio_whenPasaElPlazo_thenConservaLaSesion() = runTest {
        val bridge = FakeBridge()
        val recognizer = WebSpeechRecognizer(
            bridge = bridge,
            startupTimeout = 1.seconds,
        )
        val events = mutableListOf<SpeechEvent>()
        val job = launch { recognizer.listen(languageTag = "es-PE").toList(destination = events) }
        runCurrent()
        val handle = bridge.handles.single()

        handle.events.result(
            parts = listOf(
                element = WebSpeechPart(
                    text = "Hola",
                    isFinal = false,
                ),
            ),
        )
        advanceTimeBy(delayTimeMillis = 1_001)
        assertEquals(
            expected = 0,
            actual = handle.aborts,
        )

        handle.events.ended()
        job.join()
        assertEquals(
            expected = listOf(SpeechEvent.Partial(text = "Hola"), SpeechEvent.Failure(error = SpeechError.NoSpeech)),
            actual = events,
        )
    }

    @Test
    fun givenErroresDelNavegador_whenFalla_thenMapeaElMotivo() = runTest {
        val bridge = FakeBridge()
        val recognizer = WebSpeechRecognizer(bridge = bridge)
        val expected = mapOf(
            "not-allowed" to SpeechError.PermissionDenied,
            "service-not-allowed" to SpeechError.ServiceNotAllowed,
            "audio-capture" to SpeechError.Unavailable(reason = SpeechUnavailableReason.NoMicrophone),
            "no-speech" to SpeechError.NoSpeech,
            "language-not-supported" to SpeechError.Unavailable(reason = SpeechUnavailableReason.LanguageNotSupported),
        )
        for ((code, hasPartial) in (expected.keys + "network").flatMap { listOf(it to false, it to true) }) {
            val events = mutableListOf<SpeechEvent>()
            val job = launch { recognizer.listen(languageTag = "en-GB").toList(destination = events) }
            runCurrent()
            val handle = bridge.handles.last()
            if (hasPartial) {
                handle.events.result(
                    parts = listOf(
                        element = WebSpeechPart(
                            text = "Hello",
                            isFinal = false,
                        ),
                    ),
                )
            }
            handle.events.error(code = code)
            handle.events.ended()
            job.join()

            assertEquals(
                expected = if (hasPartial) listOf(element = SpeechEvent.Partial(text = "Hello")) else emptyList(),
                actual = events.dropLast(n = 1),
            )
            val failure = assertIs<SpeechEvent.Failure>(value = events.last())
            if (code == "network") {
                assertIs<SpeechError.Failed>(value = failure.error)
            } else {
                assertEquals(
                    expected = expected.getValue(key = code),
                    actual = failure.error,
                )
            }
            assertEquals(
                expected = 1,
                actual = handle.aborts,
            )
        }
    }

    @Test
    fun givenApiAusenteOContextoInseguro_whenSeIntentaEscuchar_thenInformaElMotivoSinAbrirMicrofono() = runTest {
        val bridge = FakeBridge(isSupported = false)
        val recognizer = WebSpeechRecognizer(bridge = bridge)
        for (reason in listOf(SpeechUnavailableReason.BrowserNotSupported, SpeechUnavailableReason.InsecureContext)) {
            assertEquals(
                expected = SpeechAvailability.Unavailable(reason = reason),
                actual = recognizer.checkAvailability(),
            )
            assertEquals(
                expected = SpeechEvent.Failure(error = SpeechError.Unavailable(reason = reason)),
                actual = recognizer.listen(languageTag = "es-PE").single(),
            )
            bridge.isSecureContext = false
        }
        assertEquals(
            expected = emptyList(),
            actual = bridge.handles,
        )
    }

    @Test
    fun givenCambiosDeMicrófono_whenElNavegadorAvisa_thenActualizaDisponibilidad() = runTest {
        val bridge = FakeBridge()
        val recognizer = WebSpeechRecognizer(bridge = bridge)
        val changes = mutableListOf<SpeechAvailability>()
        val job = launch { recognizer.availabilityChanges.toList(destination = changes) }
        runCurrent()
        bridge.microphone = false
        bridge.onDeviceChange?.invoke()
        runCurrent()
        val reason = SpeechUnavailableReason.NoMicrophone
        assertEquals(
            expected = SpeechEvent.Failure(error = SpeechError.Unavailable(reason = reason)),
            actual = recognizer.listen(languageTag = "es-PE").single(),
        )
        bridge.microphone = true
        bridge.onDeviceChange?.invoke()
        runCurrent()
        job.cancelAndJoin()

        assertEquals(
            expected = listOf(
                SpeechAvailability.Available,
                SpeechAvailability.Unavailable(
                    reason = reason,
                ),
                SpeechAvailability.Available,
            ),
            actual = changes,
        )
        assertNull(actual = bridge.onDeviceChange)
    }

    @Test
    fun givenAusenciaEnCache_whenSeConectaUnMicrofonoYSeEscucha_thenAbreLaSesion() = runTest {
        val bridge = FakeBridge().apply { microphone = false }
        val recognizer = WebSpeechRecognizer(bridge = bridge)
        assertEquals(
            expected = SpeechAvailability.Unavailable(reason = SpeechUnavailableReason.NoMicrophone),
            actual = recognizer.checkAvailability(),
        )
        bridge.microphone = true

        val events = mutableListOf<SpeechEvent>()
        val job = launch { recognizer.listen(languageTag = "es-PE").toList(destination = events) }
        runCurrent()
        bridge.handles
            .single()
            .events
            .result(
                parts = listOf(
                    element = WebSpeechPart(
                        text = "Hola",
                        isFinal = true,
                    ),
                ),
            )
        job.join()

        assertEquals(
            expected = SpeechAvailability.Available,
            actual = recognizer.availability,
        )
        assertEquals(
            expected = listOf<SpeechEvent>(element = SpeechEvent.Final(text = "Hola")),
            actual = events,
        )
    }

    @Test
    fun givenUnaSesionActiva_whenSeRechazaOtra_thenLaPrimeraPuedeTerminar() = runTest {
        val bridge = FakeBridge()
        val recognizer = WebSpeechRecognizer(bridge = bridge)
        val events = mutableListOf<SpeechEvent>()
        val job = launch { recognizer.listen(languageTag = "es-PE").toList(destination = events) }
        runCurrent()
        val handle = bridge.handles.single()
        handle.events.started()
        bridge.microphone = false
        val reason = SpeechUnavailableReason.NoMicrophone
        assertEquals(
            expected = SpeechAvailability.Unavailable(reason = reason),
            actual = recognizer.checkAvailability(),
        )

        assertEquals(
            expected = SpeechEvent.Failure(error = SpeechError.Unavailable(reason = reason)),
            actual = recognizer.listen(languageTag = "en-GB").single(),
        )
        assertEquals(
            expected = 0,
            actual = handle.aborts,
        )
        assertEquals(
            expected = 1,
            actual = bridge.handles.size,
        )
        recognizer.stop()
        assertEquals(
            expected = 1,
            actual = handle.stops,
        )
        handle.events.result(
            parts = listOf(
                element = WebSpeechPart(
                    text = "Hola",
                    isFinal = true,
                ),
            ),
        )
        job.join()

        assertEquals(
            expected = listOf(SpeechEvent.Listening, SpeechEvent.Final(text = "Hola")),
            actual = events,
        )
    }

    @Test
    fun givenAusenciaConfirmada_whenVenceElSondeo_thenConservaElValorSinEmitirUnCambio() = runTest {
        val bridge = FakeBridge().apply { microphone = false }
        val recognizer = WebSpeechRecognizer(bridge = bridge)
        val changes = mutableListOf<SpeechAvailability>()
        val job = launch { recognizer.availabilityChanges.toList(destination = changes) }
        runCurrent()
        val unavailable = SpeechAvailability.Unavailable(reason = SpeechUnavailableReason.NoMicrophone)
        assertEquals(
            expected = listOf<SpeechAvailability>(element = unavailable),
            actual = changes,
        )

        bridge.microphone = true
        bridge.probeDelayMillis = 2_000
        bridge.onDeviceChange?.invoke()
        advanceTimeBy(delayTimeMillis = 1_001)

        assertEquals(
            expected = unavailable,
            actual = recognizer.availability,
        )
        assertEquals(
            expected = listOf<SpeechAvailability>(element = unavailable),
            actual = changes,
        )
        job.cancelAndJoin()
    }

    @Test
    fun givenModoVozSinNiveles_whenTerminaElHablaOElParcialSeEstanca_thenCierraYPermiteReanudar() = runTest {
        val bridge = FakeBridge()
        val recognizer = WebSpeechRecognizer(bridge = bridge)
        val updates = mutableListOf<VoiceModeUpdate>()
        val voice = VoiceModeController(
            speechRecognizer = recognizer,
            scope = backgroundScope,
            onUpdate = {
                updates +=
                    it
            },
        )

        voice.start(languageTag = "es-PE")
        runCurrent()
        val first = bridge.handles.single()
        first.events.started()
        first.events.speechEnded()
        runCurrent()
        assertEquals(
            expected = 1,
            actual = first.stops,
        )
        first.events.result(
            parts = listOf(
                element = WebSpeechPart(
                    text = "Hola",
                    isFinal = true,
                ),
            ),
        )
        first.events.ended()
        runCurrent()
        assertEquals(
            expected = VoiceModePhase.Paused,
            actual = voice.state.phase,
        )

        voice.resume(languageTag = "en-GB")
        runCurrent()
        val second = bridge.handles.last()
        assertEquals(
            expected = "en-GB",
            actual = second.languageTag,
        )
        second.events.started()
        second.events.result(
            parts = listOf(
                element = WebSpeechPart(
                    text = "Hello",
                    isFinal = false,
                ),
            ),
        )
        runCurrent()
        advanceTimeBy(delayTimeMillis = 2_001)
        assertEquals(
            expected = 1,
            actual = second.stops,
        )
        second.events.result(
            parts = listOf(
                element = WebSpeechPart(
                    text = "Hello.",
                    isFinal = true,
                ),
            ),
        )
        runCurrent()

        assertEquals(
            expected = listOf("Hola", "Hello."),
            actual = updates.mapNotNull { it.utterance },
        )
        assertEquals(
            expected = VoiceModePhase.Paused,
            actual = voice.state.phase,
        )
    }

    @Test
    fun givenUnFinalWebSinFinDeHabla_whenLlegaElTexto_thenEntregaUnaFraseSinReabrir() = runTest {
        val bridge = FakeBridge()
        val recognizer = WebSpeechRecognizer(bridge = bridge)
        val updates = mutableListOf<VoiceModeUpdate>()
        val voice = VoiceModeController(
            speechRecognizer = recognizer,
            scope = backgroundScope,
            onUpdate = {
                updates +=
                    it
            },
        )

        voice.start(languageTag = "es-PE")
        runCurrent()
        val handle = bridge.handles.single()
        handle.events.started()
        handle.events.result(
            parts = listOf(
                element = WebSpeechPart(
                    text = "Hola.",
                    isFinal = true,
                ),
            ),
        )
        runCurrent()
        advanceTimeBy(delayTimeMillis = 3_000)
        runCurrent()

        assertEquals(
            expected = listOf(element = "Hola."),
            actual = updates.mapNotNull { it.utterance },
        )
        assertEquals(
            expected = VoiceModePhase.Paused,
            actual = voice.state.phase,
        )
        assertEquals(
            expected = 1,
            actual = bridge.handles.size,
        )
        assertEquals(
            expected = 0,
            actual = handle.stops,
        )
    }

    @Test
    fun givenUnParcialWebSinFinal_whenElNavegadorCierra_thenElModoVozDescartaLaFrase() = runTest {
        val bridge = FakeBridge()
        val recognizer = WebSpeechRecognizer(bridge = bridge)
        val updates = mutableListOf<VoiceModeUpdate>()
        val voice = VoiceModeController(
            speechRecognizer = recognizer,
            scope = backgroundScope,
            onUpdate = {
                updates +=
                    it
            },
        )
        voice.start(languageTag = "es")
        runCurrent()
        val handle = bridge.handles.single()
        handle.events.started()
        handle.events.result(
            parts = listOf(
                element = WebSpeechPart(
                    text = "Hola",
                    isFinal = false,
                ),
            ),
        )
        runCurrent()
        assertEquals(
            expected = "Hola",
            actual = voice.state.heard,
        )

        handle.events.ended()
        runCurrent()

        assertTrue(actual = updates.none { it.utterance != null })
        assertEquals(
            expected = "",
            actual = voice.state.heard,
        )
        assertEquals(
            expected = VoiceModePhase.Listening,
            actual = voice.state.phase,
        )
    }

    @Test
    fun givenUnParcialWebSinFinal_whenElNavegadorCierra_thenElDictadoLoConservaSinError() = runTest {
        val bridge = FakeBridge()
        val recognizer = WebSpeechRecognizer(bridge = bridge)
        val updates = mutableListOf<DictationUpdate>()
        var draft = "Borrador"
        val dictation = DictationController(
            speechRecognizer = recognizer,
            scope = backgroundScope,
            currentText = { draft },
            onUpdate = {
                updates += it
                it.text?.let { text -> draft = text }
            },
        )
        dictation.start(languageTag = "es")
        runCurrent()
        val handle = bridge.handles.single()
        handle.events.started()
        handle.events.result(
            parts = listOf(
                element = WebSpeechPart(
                    text = "Hola",
                    isFinal = false,
                ),
            ),
        )
        runCurrent()
        assertEquals(
            expected = "Borrador Hola",
            actual = draft,
        )

        handle.events.ended()
        runCurrent()

        assertEquals(
            expected = "Borrador Hola",
            actual = draft,
        )
        assertFalse(actual = dictation.state.isListening)
        assertTrue(actual = updates.none { it.error != null })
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
            delay(timeMillis = probeDelayMillis)
            return microphone
        }

        override fun observeDevices(onChange: () -> Unit): () -> Unit {
            onDeviceChange = onChange
            return { onDeviceChange = null }
        }

        override fun create(
            languageTag: String,
            events: WebSpeechEvents,
        ): WebSpeechHandle = FakeHandle(
            languageTag = languageTag,
            events = events,
        ).also { handles += it }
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
