package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechAudio
import com.keltam.kore.speech.SpeechAvailability
import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.SpeechEvent
import com.keltam.kore.speech.SpeechPartialCadence
import com.keltam.kore.speech.SpeechUnavailableReason
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class WhisperSpeechRecognizerTest {
    @Test
    fun givenTwoCallersWaitingForModelLoad_whenPreparationIsCancelled_thenBothReceiveFailures() = runTest {
        val fixture = fixture()
        fixture.engine.sharedModel = SharedModel<Unit>(backgroundScope) { report ->
            report(ModelPreparation.Loading(downloaded = true))
            awaitCancellation()
        }
        val listening = async { fixture.recognizer.listen("es").toList() }
        val transcribing = async { fixture.recognizer.transcriber.transcribe(floatArrayOf(0.1f), "es") }
        runCurrent()
        assertFalse(listening.isCompleted)
        assertFalse(transcribing.isCompleted)

        fixture.recognizer.cancelPreparation()

        val events = listening.await()
        assertEquals(
            listOf(SpeechEvent.Failure(SpeechError.ModelDownloadFailed)),
            events.filterIsInstance<SpeechEvent.Failure>(),
        )
        assertEquals(SpeechEvent.Failure(SpeechError.ModelDownloadFailed), events.last())
        assertIs<ModelDownloadException>(transcribing.await().exceptionOrNull())
        assertEquals(0, fixture.microphone.opens)
    }

    @Test
    fun givenCallerCancellation_whenPreparing_thenTranscriberPropagatesCancellation() = runTest {
        val fixture = fixture()
        val download = CompletableDeferred<Unit>()
        fixture.engine.sharedModel = SharedModel(backgroundScope) { download.await() }
        var returned = false
        val caller = launch {
            fixture.recognizer.transcriber.transcribe(floatArrayOf(0.1f), "es")
            returned = true
        }
        runCurrent()
        caller.cancelAndJoin()
        assertFalse(returned)

        download.complete(Unit)
        assertEquals(
            "texto",
            fixture.recognizer.transcriber
                .transcribe(floatArrayOf(0.1f), "es")
                .getOrThrow(),
        )
    }

    @Test
    fun givenBlockedMicrophone_whenCheckingThenListening_thenAvailableAndPermissionDenied() = runTest {
        val fixture = fixture()
        fixture.microphone.probeError = MicrophoneDeniedException()
        assertEquals(SpeechAvailability.Available, fixture.recognizer.checkAvailability())
        assertEquals(SpeechAvailability.Available, fixture.recognizer.availabilityChanges.first())
        assertEquals(
            listOf(SpeechEvent.Failure(SpeechError.PermissionDenied)),
            fixture.recognizer.listen("es").toList(),
        )
        assertEquals(0, fixture.engine.preparations)
        assertEquals(0, fixture.microphone.opens)
    }

    @Test
    fun givenFailingPresenceProbe_whenChecking_thenReportsUnknownDeviceAsUnavailable() = runTest {
        val fixture = fixture()
        fixture.microphone.probeError = IllegalStateException("No se pudo consultar el dispositivo")
        assertEquals(
            SpeechAvailability.Unavailable(SpeechUnavailableReason.NoMicrophone),
            fixture.recognizer.checkAvailability(),
        )
    }

    @Test
    fun givenNorwegianLocales_whenMapping_thenUsesWhisperLanguageCodes() {
        assertEquals("no", SpeechLocales.whisperLanguage("nb-NO"))
        assertEquals("nn", SpeechLocales.whisperLanguage("nn-NO"))
    }

    @Test
    fun givenRecordedVoice_whenMicrophoneReachesEnd_thenEmitsFinalWithTranscribedPcm() = runTest {
        val fixture = fixture()
        fixture.microphone.endAfterVoice = true

        val events = fixture.recognizer.listen("es").toList()

        val blockSamples = PcmMicrophone.CHUNK_BYTES / 2
        val expected = ShortArray(3 * blockSamples) { if (it >= blockSamples) 4_112 else 0 }
        expected[0] = 1
        assertEquals(SpeechEvent.Final("texto", SpeechAudio(expected, 16_000)), events.last())
        assertEquals(1, fixture.microphone.closes)
    }

    @Test
    fun givenLiveVoice_whenStoppingAfterPartial_thenOnlyFinalCarriesTranscribedPcm() = runTest {
        val fixture = fixture()
        val events = mutableListOf<SpeechEvent>()
        val collection = launch { fixture.recognizer.listen("es").toList(events) }
        advanceTimeBy(FIRST_LIVE_UPDATE_MS)
        runCurrent()

        assertEquals(listOf(SpeechEvent.Partial("texto")), events.filterIsInstance<SpeechEvent.Partial>())

        fixture.recognizer.stop()
        collection.join()

        val blockSamples = PcmMicrophone.CHUNK_BYTES / 2
        val expected = ShortArray(3 * blockSamples) { if (it >= blockSamples) 4_112 else 0 }
        expected[0] = 1
        assertEquals(SpeechEvent.Final("texto", SpeechAudio(expected, 16_000)), events.last())
        assertEquals(listOf("es"), fixture.engine.languages)
    }

    @Test
    fun givenDeniedPermission_whenListening_thenFailsBeforePreparingOrOpening() = runTest {
        val fixture = fixture(permissionGranted = false)
        assertEquals(
            listOf(SpeechEvent.Failure(SpeechError.PermissionDenied)),
            fixture.recognizer.listen("es-PE").toList(),
        )
        assertEquals(0, fixture.engine.preparations)
        assertEquals(0, fixture.microphone.opens)
    }

    @Test
    fun givenUnsupportedLanguage_whenListening_thenFailsBeforePreparing() = runTest {
        val fixture = fixture()
        val error = SpeechError.Unavailable(SpeechUnavailableReason.LanguageNotSupported)
        assertEquals(listOf(SpeechEvent.Failure(error)), fixture.recognizer.listen("zz-ZZ").toList())
        assertEquals(0, fixture.engine.preparations)
    }

    @Test
    fun givenRegionalTag_whenStopping_thenClosesMicrophoneAndTranscribesBaseLanguage() = runTest {
        val fixture = fixture()
        val events = mutableListOf<SpeechEvent>()
        val collection = launch { fixture.recognizer.listen("pt-BR").toList(events) }
        runCurrent()
        fixture.recognizer.stop()
        collection.join()

        assertEquals(1, fixture.microphone.closes)
        assertTrue(SpeechEvent.Preparing(0.5f) in events)
        assertTrue(SpeechEvent.Listening in events)
        assertTrue(SpeechEvent.Transcribing in events)
        assertEquals("texto", assertIs<SpeechEvent.Final>(events.last()).text)
        assertEquals(listOf("pt"), fixture.engine.languages)
        assertEquals(SpeechPartialCadence.Chunked, fixture.recognizer.partialCadence)
        assertFalse(fixture.recognizer.replaysOverlap)
    }

    @Test
    fun givenActiveCapture_whenReplaced_thenEmitsFailureAndHandsOffTheMicrophone() = runTest {
        val fixture = fixture()
        val firstEvents = mutableListOf<SpeechEvent>()
        val secondEvents = mutableListOf<SpeechEvent>()
        val first = launch { fixture.recognizer.listen("es").toList(firstEvents) }
        runCurrent()
        assertTrue(SpeechEvent.Listening in firstEvents)

        val second = launch { fixture.recognizer.listen("en").toList(secondEvents) }
        runCurrent()

        assertTrue(first.isCompleted)
        assertEquals(SpeechEvent.Failure(SpeechError.Replaced), firstEvents.last())
        assertTrue(SpeechEvent.Listening in secondEvents)
        assertFalse(second.isCompleted)
        assertEquals(2, fixture.microphone.opens)
        assertEquals(1, fixture.microphone.closes)

        second.cancelAndJoin()
        assertEquals(2, fixture.microphone.closes)
    }

    @Test
    fun givenActiveCapture_whenCancelling_thenReleasesMicrophoneForAnotherSession() = runTest {
        val fixture = fixture()
        val first = launch { fixture.recognizer.listen("es").collect {} }
        runCurrent()
        first.cancelAndJoin()
        val second = launch { fixture.recognizer.listen("es").collect {} }
        runCurrent()
        second.cancelAndJoin()

        assertEquals(2, fixture.microphone.opens)
        assertEquals(2, fixture.microphone.closes)
    }

    @Test
    fun givenEngineThatAlwaysFails_whenListening_thenStopsAfterTwoRetriesAndReleasesMicrophone() = runTest {
        val fixture = fixture()
        val engineError = WhisperException("Falló la inferencia")
        fixture.engine.inferenceError = engineError

        val events = fixture.recognizer.listen("es").toList()

        val failure = assertIs<SpeechEvent.Failure>(events.last())
        val error = assertIs<SpeechError.Failed>(failure.error)
        val exhausted = assertIs<LiveTranscriptionFailure>(error.cause)
        // Al recuperar la traza, las corrutinas pueden copiar la excepción y encadenar la original: se busca en la cadena.
        val cause = generateSequence(exhausted.cause) { it.cause }.filterIsInstance<WhisperException>().first()
        assertEquals(engineError.message, cause.message)
        assertEquals(1, events.count { it is SpeechEvent.Failure })
        assertEquals(1, fixture.engine.preparations)
        assertEquals(listOf("es", "es", "es"), fixture.engine.languages)
        assertEquals(1, fixture.microphone.closes)
        assertFalse(fixture.microphone.lock.isLocked)
    }

    @Test
    fun givenDigitalSilence_whenListening_thenReportsNoAudioAndReleasesMicrophone() = runTest {
        val fixture = fixture(silent = true)
        val events = fixture.recognizer.listen("es").toList()
        assertEquals(SpeechEvent.Failure(SpeechError.NoAudio), events.last())
        assertEquals(1, fixture.microphone.closes)
        assertTrue(fixture.engine.languages.isEmpty())
    }

    @Test
    fun givenRecordedAudio_whenTranscribing_thenSplitsAtWhisperWindowAndUsesBaseLanguage() = runTest {
        val fixture = fixture()
        val samples = FloatArray(WhisperAudio.WINDOW_SAMPLES + 1) { 0.1f }
        val result = fixture.recognizer.transcriber.transcribe(samples, "zh-Hant-TW")

        assertEquals("texto texto", result.getOrThrow())
        assertEquals(listOf("zh", "zh"), fixture.engine.languages)
        assertEquals(0, fixture.microphone.opens)
    }

    @Test
    fun givenUnsupportedLanguage_whenTranscribingRecordedAudio_thenReturnsClearError() = runTest {
        val fixture = fixture()
        val result = fixture.recognizer.transcriber.transcribe(floatArrayOf(0.1f), "zz-ZZ")

        assertIs<IllegalArgumentException>(result.exceptionOrNull())
        assertTrue(
            result
                .exceptionOrNull()
                ?.message
                .orEmpty()
                .contains("zz-ZZ"),
        )
        assertEquals(0, fixture.engine.preparations)
    }

    @Test
    fun givenPreparationInProgress_whenStopping_thenEmitsNoSpeechWithoutOpeningMicrophone() = runTest {
        val fixture = fixture()
        val downloaded = CompletableDeferred<Unit>()
        var downloads = 0
        fixture.engine.sharedModel = SharedModel(backgroundScope) { report ->
            downloads++
            report(ModelPreparation.Downloading(0.5f))
            downloaded.await()
        }
        val events = mutableListOf<SpeechEvent>()
        val collection = launch { fixture.recognizer.listen("es").toList(events) }
        runCurrent()
        assertTrue(SpeechEvent.Preparing(0.5f) in events)

        fixture.recognizer.stop()
        collection.join()

        assertEquals(SpeechEvent.Failure(SpeechError.NoSpeech), events.last())
        assertEquals(1, events.count { it is SpeechEvent.Failure })
        assertEquals(0, fixture.microphone.opens)
        downloaded.complete(Unit)
        runCurrent()
        fixture.recognizer.prepare { error("El modelo ya debía estar listo") }
        assertEquals(1, downloads)
    }

    @Test
    fun givenMicrophoneInUse_whenStoppingBeforeOpening_thenEmitsNoSpeech() = runTest {
        val fixture = fixture()
        val events = mutableListOf<SpeechEvent>()
        fixture.microphone.lock.lock()
        val collection = launch { fixture.recognizer.listen("es").toList(events) }
        runCurrent()
        fixture.recognizer.stop()
        runCurrent()
        assertTrue(collection.isCompleted)
        fixture.microphone.lock.unlock()
        collection.join()

        assertEquals(SpeechEvent.Failure(SpeechError.NoSpeech), events.last())
        assertEquals(0, fixture.microphone.opens)
    }

    @Test
    fun givenUnsupportedEngine_whenObservingAvailability_thenReportsUnsupportedEvenWithMicrophone() = runTest {
        val recognizer = fixture(supported = false).recognizer
        val expected = SpeechAvailability.Unavailable(SpeechUnavailableReason.PlatformNotSupported)
        assertEquals(expected, recognizer.checkAvailability())
        assertEquals(expected, recognizer.availabilityChanges.first())
    }

    @Test
    fun givenSupportedEngine_whenMicrophonePresenceChanges_thenBothAvailabilityViewsAgree() = runTest {
        val fixture = fixture()
        for (present in listOf(false, true)) {
            fixture.microphone.present = present
            val expected = if (present) {
                SpeechAvailability.Available
            } else {
                SpeechAvailability.Unavailable(SpeechUnavailableReason.NoMicrophone)
            }
            assertEquals(expected, fixture.recognizer.checkAvailability())
            assertEquals(expected, fixture.recognizer.availabilityChanges.first())
        }
    }

    @Test
    fun givenInvalidBcp47TagWithSupportedBase_whenListening_thenRejectsIt() = runTest {
        val fixture = fixture()
        val error = SpeechError.Unavailable(SpeechUnavailableReason.LanguageNotSupported)
        assertEquals(listOf(SpeechEvent.Failure(error)), fixture.recognizer.listen("es-u").toList())
        assertEquals(0, fixture.engine.preparations)
    }

    private fun TestScope.fixture(
        permissionGranted: Boolean = true,
        silent: Boolean = false,
        supported: Boolean = true,
    ): Fixture {
        val engine = RecordingEngine(supported)
        val microphone = RecordingMicrophone(silent)
        return Fixture(
            engine,
            microphone,
            WhisperSpeechRecognizer(
                engine,
                microphone,
                "",
                { permissionGranted },
                StandardTestDispatcher(testScheduler),
            ),
        )
    }

    private class Fixture(
        val engine: RecordingEngine,
        val microphone: RecordingMicrophone,
        val recognizer: WhisperSpeechRecognizer,
    )

    private class RecordingEngine(
        override val isSupported: Boolean,
    ) : WhisperEngine {
        var sharedModel: SharedModel<Unit>? = null
        var inferenceError: WhisperException? = null
        var preparations = 0
        val languages = mutableListOf<String>()

        override suspend fun prepare(onPreparing: (Float?) -> Unit) {
            preparations++
            val model = sharedModel
            if (model == null) {
                onPreparing(0.5f)
            } else {
                model.get { stage -> onPreparing((stage as? ModelPreparation.Downloading)?.progress) }
            }
        }

        override suspend fun cancelPreparation() {
            sharedModel?.cancel()
        }

        override suspend fun transcribe(
            samples: FloatArray,
            language: String,
            prompt: String,
        ): String {
            languages += language
            inferenceError?.let { throw it }
            return "texto"
        }
    }

    private class RecordingMicrophone(
        private val silent: Boolean,
    ) : PcmMicrophone {
        override val lock = Mutex()
        var opens = 0
        var closes = 0

        var present = true

        var probeError: Exception? = null
        var endAfterVoice = false

        override fun isAvailable(): Boolean {
            probeError?.let { throw it }
            return present
        }

        override suspend fun open(): PcmAudioStream {
            opens++
            return object : PcmAudioStream {
                var blocks = 0

                override suspend fun read(buffer: ByteArray): Int {
                    if (!silent && blocks >= 3) {
                        if (endAfterVoice) {
                            return -1
                        }
                        awaitCancellation()
                    }
                    buffer.fill(if (silent || blocks == 0) 0 else 16)
                    if (!silent && blocks == 0) {
                        buffer[0] = 1
                    }
                    blocks++
                    return buffer.size
                }

                override suspend fun close() {
                    closes++
                }
            }
        }
    }
}
