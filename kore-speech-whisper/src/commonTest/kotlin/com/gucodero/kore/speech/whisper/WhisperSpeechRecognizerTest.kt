package com.gucodero.kore.speech.whisper

import com.gucodero.kore.speech.SpeechAvailability
import com.gucodero.kore.speech.SpeechError
import com.gucodero.kore.speech.SpeechEvent
import com.gucodero.kore.speech.SpeechPartialCadence
import com.gucodero.kore.speech.SpeechUnavailableReason
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertIs

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class WhisperSpeechRecognizerTest {
    @Test
    fun givenDeniedPermission_whenListening_thenFailsBeforePreparingOrOpening() = runTest {
        val fixture = fixture(permissionGranted = false)
        assertEquals(listOf(SpeechEvent.Failure(SpeechError.PermissionDenied)), fixture.recognizer.listen("es-PE").toList())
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
        assertEquals(SpeechEvent.Final("texto"), events.last())
        assertEquals(listOf("pt"), fixture.engine.languages)
        assertEquals(SpeechPartialCadence.Chunked, fixture.recognizer.partialCadence)
        assertFalse(fixture.recognizer.replaysOverlap)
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
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("zz-ZZ"))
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
            val expected = if (present) SpeechAvailability.Available
                else SpeechAvailability.Unavailable(SpeechUnavailableReason.NoMicrophone)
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
            WhisperSpeechRecognizer(engine, microphone, "", { permissionGranted }, StandardTestDispatcher(testScheduler)),
        )
    }

    private class Fixture(
        val engine: RecordingEngine,
        val microphone: RecordingMicrophone,
        val recognizer: WhisperSpeechRecognizer,
    )

    private class RecordingEngine(override val isSupported: Boolean) : WhisperEngine {
        var sharedModel: SharedModel<Unit>? = null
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

        override suspend fun cancelPreparation() = Unit

        override suspend fun transcribe(samples: FloatArray, language: String, prompt: String): String {
            languages += language
            return "texto"
        }
    }

    private class RecordingMicrophone(private val silent: Boolean) : PcmMicrophone {
        override val lock = Mutex()
        var opens = 0
        var closes = 0

        var present = true

        override fun isAvailable(): Boolean = present

        override suspend fun open(): PcmAudioStream {
            opens++
            return object : PcmAudioStream {
                var blocks = 0

                override suspend fun read(buffer: ByteArray): Int {
                    if (!silent && blocks >= 3) awaitCancellation()
                    buffer.fill(if (silent || blocks == 0) 0 else 16)
                    if (!silent && blocks == 0) buffer[0] = 1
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
