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
        fixture.engine.sharedModel = SharedModel<Unit>(scope = backgroundScope) { report ->
            report(ModelPreparation.Loading(downloaded = true))
            awaitCancellation()
        }
        val listening = async { fixture.recognizer.listen(languageTag = "es").toList() }
        val transcribing =
            async {
                fixture.recognizer.transcriber.transcribe(
                    samples = floatArrayOf(0.1f),
                    languageTag = "es",
                )
            }
        runCurrent()
        assertFalse(actual = listening.isCompleted)
        assertFalse(actual = transcribing.isCompleted)

        fixture.recognizer.cancelPreparation()

        val events = listening.await()
        assertEquals(
            expected = listOf(element = SpeechEvent.Failure(error = SpeechError.ModelDownloadFailed)),
            actual = events.filterIsInstance<SpeechEvent.Failure>(),
        )
        assertEquals(
            expected = SpeechEvent.Failure(error = SpeechError.ModelDownloadFailed),
            actual = events.last(),
        )
        assertIs<ModelDownloadException>(value = transcribing.await().exceptionOrNull())
        assertEquals(
            expected = 0,
            actual = fixture.microphone.opens,
        )
    }

    @Test
    fun givenCallerCancellation_whenPreparing_thenTranscriberPropagatesCancellation() = runTest {
        val fixture = fixture()
        val download = CompletableDeferred<Unit>()
        fixture.engine.sharedModel = SharedModel(scope = backgroundScope) { download.await() }
        var returned = false
        val caller = launch {
            fixture.recognizer.transcriber.transcribe(
                samples = floatArrayOf(0.1f),
                languageTag = "es",
            )
            returned = true
        }
        runCurrent()
        caller.cancelAndJoin()
        assertFalse(actual = returned)

        download.complete(value = Unit)
        assertEquals(
            expected = "texto",
            actual = fixture.recognizer.transcriber
                .transcribe(
                    samples = floatArrayOf(0.1f),
                    languageTag = "es",
                ).getOrThrow(),
        )
    }

    @Test
    fun givenBlockedMicrophone_whenCheckingThenListening_thenAvailableAndPermissionDenied() = runTest {
        val fixture = fixture()
        fixture.microphone.probeError = MicrophoneDeniedException()
        assertEquals(
            expected = SpeechAvailability.Available,
            actual = fixture.recognizer.checkAvailability(),
        )
        assertEquals(
            expected = SpeechAvailability.Available,
            actual = fixture.recognizer.availabilityChanges.first(),
        )
        assertEquals(
            expected = listOf(element = SpeechEvent.Failure(error = SpeechError.PermissionDenied)),
            actual = fixture.recognizer.listen(languageTag = "es").toList(),
        )
        assertEquals(
            expected = 0,
            actual = fixture.engine.preparations,
        )
        assertEquals(
            expected = 0,
            actual = fixture.microphone.opens,
        )
    }

    @Test
    fun givenFailingPresenceProbe_whenChecking_thenReportsUnknownDeviceAsUnavailable() = runTest {
        val fixture = fixture()
        fixture.microphone.probeError = IllegalStateException("No se pudo consultar el dispositivo")
        assertEquals(
            expected = SpeechAvailability.Unavailable(reason = SpeechUnavailableReason.NoMicrophone),
            actual = fixture.recognizer.checkAvailability(),
        )
    }

    @Test
    fun givenNorwegianLocales_whenMapping_thenUsesWhisperLanguageCodes() {
        assertEquals(
            expected = "no",
            actual = SpeechLocales.whisperLanguage(tag = "nb-NO"),
        )
        assertEquals(
            expected = "nn",
            actual = SpeechLocales.whisperLanguage(tag = "nn-NO"),
        )
    }

    @Test
    fun givenRecordedVoice_whenMicrophoneReachesEnd_thenEmitsFinalWithTranscribedPcm() = runTest {
        val fixture = fixture()
        fixture.microphone.endAfterVoice = true

        val events = fixture.recognizer.listen(languageTag = "es").toList()

        val blockSamples = PcmMicrophone.CHUNK_BYTES / 2
        val expected = ShortArray(size = 3 * blockSamples) { if (it >= blockSamples) 4_112 else 0 }
        expected[0] = 1
        assertEquals(
            expected = SpeechEvent.Final(
                text = "texto",
                audio = SpeechAudio(
                    samples = expected,
                    sampleRate = 16_000,
                ),
            ),
            actual = events.last(),
        )
        assertEquals(
            expected = 1,
            actual = fixture.microphone.closes,
        )
    }

    @Test
    fun givenLiveVoice_whenStoppingAfterPartial_thenOnlyFinalCarriesTranscribedPcm() = runTest {
        val fixture = fixture()
        val events = mutableListOf<SpeechEvent>()
        val collection = launch { fixture.recognizer.listen(languageTag = "es").toList(destination = events) }
        advanceTimeBy(delayTimeMillis = FIRST_LIVE_UPDATE_MS)
        runCurrent()

        assertEquals(
            expected = listOf(element = SpeechEvent.Partial(text = "texto")),
            actual = events.filterIsInstance<SpeechEvent.Partial>(),
        )

        fixture.recognizer.stop()
        collection.join()

        val blockSamples = PcmMicrophone.CHUNK_BYTES / 2
        val expected = ShortArray(size = 3 * blockSamples) { if (it >= blockSamples) 4_112 else 0 }
        expected[0] = 1
        assertEquals(
            expected = SpeechEvent.Final(
                text = "texto",
                audio = SpeechAudio(
                    samples = expected,
                    sampleRate = 16_000,
                ),
            ),
            actual = events.last(),
        )
        assertEquals(
            expected = listOf(element = "es"),
            actual = fixture.engine.languages,
        )
    }

    @Test
    fun givenDeniedPermission_whenListening_thenFailsBeforePreparingOrOpening() = runTest {
        val fixture = fixture(permissionGranted = false)
        assertEquals(
            expected = listOf(element = SpeechEvent.Failure(error = SpeechError.PermissionDenied)),
            actual = fixture.recognizer.listen(languageTag = "es-PE").toList(),
        )
        assertEquals(
            expected = 0,
            actual = fixture.engine.preparations,
        )
        assertEquals(
            expected = 0,
            actual = fixture.microphone.opens,
        )
    }

    @Test
    fun givenUnsupportedLanguage_whenListening_thenFailsBeforePreparing() = runTest {
        val fixture = fixture()
        val error = SpeechError.Unavailable(reason = SpeechUnavailableReason.LanguageNotSupported)
        assertEquals(
            expected = listOf(element = SpeechEvent.Failure(error = error)),
            actual = fixture.recognizer.listen(languageTag = "zz-ZZ").toList(),
        )
        assertEquals(
            expected = 0,
            actual = fixture.engine.preparations,
        )
    }

    @Test
    fun givenRegionalTag_whenStopping_thenClosesMicrophoneAndTranscribesBaseLanguage() = runTest {
        val fixture = fixture()
        val events = mutableListOf<SpeechEvent>()
        val collection = launch { fixture.recognizer.listen(languageTag = "pt-BR").toList(destination = events) }
        runCurrent()
        fixture.recognizer.stop()
        collection.join()

        assertEquals(
            expected = 1,
            actual = fixture.microphone.closes,
        )
        assertTrue(actual = SpeechEvent.Preparing(progress = 0.5f) in events)
        assertTrue(actual = SpeechEvent.Listening in events)
        assertTrue(actual = SpeechEvent.Transcribing in events)
        assertEquals(
            expected = "texto",
            actual = assertIs<SpeechEvent.Final>(value = events.last()).text,
        )
        assertEquals(
            expected = listOf(element = "pt"),
            actual = fixture.engine.languages,
        )
        assertEquals(
            expected = SpeechPartialCadence.Chunked,
            actual = fixture.recognizer.partialCadence,
        )
        assertFalse(actual = fixture.recognizer.replaysOverlap)
    }

    @Test
    fun givenActiveCapture_whenReplaced_thenEmitsFailureAndHandsOffTheMicrophone() = runTest {
        val fixture = fixture()
        val firstEvents = mutableListOf<SpeechEvent>()
        val secondEvents = mutableListOf<SpeechEvent>()
        val first = launch { fixture.recognizer.listen(languageTag = "es").toList(destination = firstEvents) }
        runCurrent()
        assertTrue(actual = SpeechEvent.Listening in firstEvents)

        val second = launch { fixture.recognizer.listen(languageTag = "en").toList(destination = secondEvents) }
        runCurrent()

        assertTrue(actual = first.isCompleted)
        assertEquals(
            expected = SpeechEvent.Failure(error = SpeechError.Replaced),
            actual = firstEvents.last(),
        )
        assertTrue(actual = SpeechEvent.Listening in secondEvents)
        assertFalse(actual = second.isCompleted)
        assertEquals(
            expected = 2,
            actual = fixture.microphone.opens,
        )
        assertEquals(
            expected = 1,
            actual = fixture.microphone.closes,
        )

        second.cancelAndJoin()
        assertEquals(
            expected = 2,
            actual = fixture.microphone.closes,
        )
    }

    @Test
    fun givenActiveCapture_whenCancelling_thenReleasesMicrophoneForAnotherSession() = runTest {
        val fixture = fixture()
        val first = launch { fixture.recognizer.listen(languageTag = "es").collect {} }
        runCurrent()
        first.cancelAndJoin()
        val second = launch { fixture.recognizer.listen(languageTag = "es").collect {} }
        runCurrent()
        second.cancelAndJoin()

        assertEquals(
            expected = 2,
            actual = fixture.microphone.opens,
        )
        assertEquals(
            expected = 2,
            actual = fixture.microphone.closes,
        )
    }

    @Test
    fun givenEngineThatAlwaysFails_whenListening_thenStopsAfterTwoRetriesAndReleasesMicrophone() = runTest {
        val fixture = fixture()
        val engineError = WhisperException(message = "Falló la inferencia")
        fixture.engine.inferenceError = engineError

        val events = fixture.recognizer.listen(languageTag = "es").toList()

        val failure = assertIs<SpeechEvent.Failure>(value = events.last())
        val error = assertIs<SpeechError.Failed>(value = failure.error)
        val exhausted = assertIs<LiveTranscriptionFailure>(value = error.cause)
        // Al recuperar la traza, las corrutinas pueden copiar la excepción y encadenar la original: se busca en la cadena.
        val cause = generateSequence(seed = exhausted.cause) { it.cause }.filterIsInstance<WhisperException>().first()
        assertEquals(
            expected = engineError.message,
            actual = cause.message,
        )
        assertEquals(
            expected = 1,
            actual = events.count { it is SpeechEvent.Failure },
        )
        assertEquals(
            expected = 1,
            actual = fixture.engine.preparations,
        )
        assertEquals(
            expected = listOf("es", "es", "es"),
            actual = fixture.engine.languages,
        )
        assertEquals(
            expected = 1,
            actual = fixture.microphone.closes,
        )
        assertFalse(actual = fixture.microphone.lock.isLocked)
    }

    @Test
    fun givenDigitalSilence_whenListening_thenReportsNoAudioAndReleasesMicrophone() = runTest {
        val fixture = fixture(silent = true)
        val events = fixture.recognizer.listen(languageTag = "es").toList()
        assertEquals(
            expected = SpeechEvent.Failure(error = SpeechError.NoAudio),
            actual = events.last(),
        )
        assertEquals(
            expected = 1,
            actual = fixture.microphone.closes,
        )
        assertTrue(actual = fixture.engine.languages.isEmpty())
    }

    @Test
    fun givenRecordedAudio_whenTranscribing_thenSplitsAtWhisperWindowAndUsesBaseLanguage() = runTest {
        val fixture = fixture()
        val samples = FloatArray(size = WhisperAudio.WINDOW_SAMPLES + 1) { 0.1f }
        val result = fixture.recognizer.transcriber.transcribe(
            samples = samples,
            languageTag = "zh-Hant-TW",
        )

        assertEquals(
            expected = "texto texto",
            actual = result.getOrThrow(),
        )
        assertEquals(
            expected = listOf("zh", "zh"),
            actual = fixture.engine.languages,
        )
        assertEquals(
            expected = 0,
            actual = fixture.microphone.opens,
        )
    }

    @Test
    fun givenUnsupportedLanguage_whenTranscribingRecordedAudio_thenReturnsClearError() = runTest {
        val fixture = fixture()
        val result = fixture.recognizer.transcriber.transcribe(
            samples = floatArrayOf(0.1f),
            languageTag = "zz-ZZ",
        )

        assertIs<IllegalArgumentException>(value = result.exceptionOrNull())
        assertTrue(
            actual = result
                .exceptionOrNull()
                ?.message
                .orEmpty()
                .contains(other = "zz-ZZ"),
        )
        assertEquals(
            expected = 0,
            actual = fixture.engine.preparations,
        )
    }

    @Test
    fun givenPreparationInProgress_whenStopping_thenEmitsNoSpeechWithoutOpeningMicrophone() = runTest {
        val fixture = fixture()
        val downloaded = CompletableDeferred<Unit>()
        var downloads = 0
        fixture.engine.sharedModel = SharedModel(scope = backgroundScope) { report ->
            downloads++
            report(ModelPreparation.Downloading(progress = 0.5f))
            downloaded.await()
        }
        val events = mutableListOf<SpeechEvent>()
        val collection = launch { fixture.recognizer.listen(languageTag = "es").toList(destination = events) }
        runCurrent()
        assertTrue(actual = SpeechEvent.Preparing(progress = 0.5f) in events)

        fixture.recognizer.stop()
        collection.join()

        assertEquals(
            expected = SpeechEvent.Failure(error = SpeechError.NoSpeech),
            actual = events.last(),
        )
        assertEquals(
            expected = 1,
            actual = events.count { it is SpeechEvent.Failure },
        )
        assertEquals(
            expected = 0,
            actual = fixture.microphone.opens,
        )
        downloaded.complete(value = Unit)
        runCurrent()
        fixture.recognizer.prepare { error(message = "El modelo ya debía estar listo") }
        assertEquals(
            expected = 1,
            actual = downloads,
        )
    }

    @Test
    fun givenMicrophoneInUse_whenStoppingBeforeOpening_thenEmitsNoSpeech() = runTest {
        val fixture = fixture()
        val events = mutableListOf<SpeechEvent>()
        fixture.microphone.lock.lock()
        val collection = launch { fixture.recognizer.listen(languageTag = "es").toList(destination = events) }
        runCurrent()
        fixture.recognizer.stop()
        runCurrent()
        assertTrue(actual = collection.isCompleted)
        fixture.microphone.lock.unlock()
        collection.join()

        assertEquals(
            expected = SpeechEvent.Failure(error = SpeechError.NoSpeech),
            actual = events.last(),
        )
        assertEquals(
            expected = 0,
            actual = fixture.microphone.opens,
        )
    }

    @Test
    fun givenUnsupportedEngine_whenObservingAvailability_thenReportsUnsupportedEvenWithMicrophone() = runTest {
        val recognizer = fixture(supported = false).recognizer
        val expected = SpeechAvailability.Unavailable(reason = SpeechUnavailableReason.PlatformNotSupported)
        assertEquals(
            expected = expected,
            actual = recognizer.checkAvailability(),
        )
        assertEquals(
            expected = expected,
            actual = recognizer.availabilityChanges.first(),
        )
    }

    @Test
    fun givenSupportedEngine_whenMicrophonePresenceChanges_thenBothAvailabilityViewsAgree() = runTest {
        val fixture = fixture()
        for (present in listOf(false, true)) {
            fixture.microphone.present = present
            val expected = if (present) {
                SpeechAvailability.Available
            } else {
                SpeechAvailability.Unavailable(reason = SpeechUnavailableReason.NoMicrophone)
            }
            assertEquals(
                expected = expected,
                actual = fixture.recognizer.checkAvailability(),
            )
            assertEquals(
                expected = expected,
                actual = fixture.recognizer.availabilityChanges.first(),
            )
        }
    }

    @Test
    fun givenInvalidBcp47TagWithSupportedBase_whenListening_thenRejectsIt() = runTest {
        val fixture = fixture()
        val error = SpeechError.Unavailable(reason = SpeechUnavailableReason.LanguageNotSupported)
        assertEquals(
            expected = listOf(element = SpeechEvent.Failure(error = error)),
            actual = fixture.recognizer.listen(languageTag = "es-u").toList(),
        )
        assertEquals(
            expected = 0,
            actual = fixture.engine.preparations,
        )
    }

    private fun TestScope.fixture(
        permissionGranted: Boolean = true,
        silent: Boolean = false,
        supported: Boolean = true,
    ): Fixture {
        val engine = RecordingEngine(isSupported = supported)
        val microphone = RecordingMicrophone(silent = silent)
        return Fixture(
            engine = engine,
            microphone = microphone,
            recognizer = WhisperSpeechRecognizer(
                engine = engine,
                microphone = microphone,
                prompt = "",
                permissionGranted = { permissionGranted },
                dispatcher = StandardTestDispatcher(scheduler = testScheduler),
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
                    buffer.fill(element = if (silent || blocks == 0) 0 else 16)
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
