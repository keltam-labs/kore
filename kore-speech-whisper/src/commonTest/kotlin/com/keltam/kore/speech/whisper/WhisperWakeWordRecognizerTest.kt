package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.SpeechEvent
import com.keltam.kore.speech.WakeWord
import com.keltam.kore.speech.WakeWordMatch
import com.keltam.kore.speech.WakeWordMatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class WhisperWakeWordRecognizerTest {
    private val phrase = WakeWord("Oye", "Luma")

    @Test
    fun givenQuietInput_whenListening_thenDoesNotLoadTheModel() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { error("Inferencia inesperada") }
        val recognizer = WhisperWakeWordRecognizer(engine, microphone, { true }, StandardTestDispatcher(testScheduler))
        val listening = async { recognizer.listen(phrase, "es-PE").toList() }
        repeat(80) { microphone.feed(1) }
        runCurrent()

        assertEquals(0, engine.preparations)
        assertFalse(listening.isCompleted)
        listening.cancelAndJoin()
        assertTrue(microphone.closed)
        assertFalse(microphone.lock.isLocked)
    }

    @Test
    fun givenSlowInference_whenClipsAccumulate_thenDropsTheOldestAndKeepsOnlyTheActivation() = runTest {
        val microphone = TestMicrophone()
        val release = CompletableDeferred<Unit>()
        val transcribed = mutableListOf<Int>()
        val engine = TestEngine { samples ->
            val peak = (samples.max() * 32_768).toInt()
            transcribed += peak
            if (peak == 8_000) release.await()
            if (peak == 11_000) "Oye Luma, abre la lista" else "Hablamos de Luma ayer"
        }
        val recognizer = WhisperWakeWordRecognizer(engine, microphone, { true }, StandardTestDispatcher(testScheduler))
        val listening = async { recognizer.listen(phrase, "es-PE").toList() }
        microphone.feed(1)
        microphone.utterance(8_000)
        runCurrent()

        microphone.utterance(9_000)
        microphone.utterance(10_000)
        microphone.utterance(11_000)
        runCurrent()
        assertEquals(listOf(8_000), transcribed)
        release.complete(Unit)

        val events = listening.await()
        assertEquals(listOf(8_000, 10_000, 11_000), transcribed)
        assertEquals(1, engine.preparations)
        assertTrue(events.none { it is SpeechEvent.Partial || it is SpeechEvent.Failure })
        assertEquals(SpeechEvent.Final("Oye Luma, abre la lista"), events.last())
        assertTrue(microphone.closed)
        assertFalse(microphone.lock.isLocked)
    }

    @Test
    fun givenMicrophoneInUse_whenStarting_thenWaitsForTheSharedLock() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { error("Inferencia inesperada") }
        val recognizer = WhisperWakeWordRecognizer(engine, microphone, { true }, StandardTestDispatcher(testScheduler))
        microphone.lock.lock()
        val listening = async { recognizer.listen(phrase, "es").toList() }
        runCurrent()
        assertFalse(microphone.opened)
        microphone.lock.unlock()
        microphone.blocks.close()

        assertEquals(SpeechEvent.Failure(SpeechError.NoSpeech), listening.await().last())
        assertTrue(microphone.closed)
    }

    @Test
    fun givenEngineEchoingItsPrompt_whenNoiseReachesInference_thenDoesNotActivate() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { error("Debe devolver la pista") }.apply {
            echoPrompt = true
        }
        microphone.feed(1)
        microphone.utterance(8_000)
        microphone.blocks.close()

        val events = recognizer(engine, microphone).listen(phrase, "es").toList()
        assertEquals(1, engine.transcriptions)
        assertEquals(SpeechEvent.Failure(SpeechError.NoSpeech), events.last())
    }

    @Test
    fun givenActivationAndPausedCommand_whenListening_thenJoinsTwoClips() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { samples ->
            if (samples.max() < 0.3f) "Luma" else "Abre la lista"
        }
        val listening = async { recognizer(engine, microphone).listen(phrase, "es").toList() }
        microphone.feed(1)
        microphone.utterance(8_000)
        runCurrent()

        advanceTimeBy(2_800)
        repeat(4) { microphone.feed(12_000) }
        runCurrent()
        advanceTimeBy(500)
        assertFalse(listening.isCompleted)
        repeat(5) { microphone.feed(0) }

        val event = listening.await().last() as SpeechEvent.Final
        assertEquals(WakeWordMatch("Abre la lista"), WakeWordMatcher(phrase).find(event.text))
        assertEquals(2, engine.transcriptions)
        assertTrue(microphone.closed)
    }

    @Test
    fun givenActivationWithoutFollowingVoice_whenWindowExpires_thenDeliversWithoutCommand() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { "Oye Luma" }
        val listening = async { recognizer(engine, microphone).listen(phrase, "es").toList() }
        microphone.feed(1)
        microphone.utterance(8_000)
        runCurrent()

        advanceTimeBy(2_999)
        assertFalse(listening.isCompleted)
        advanceTimeBy(1)
        runCurrent()

        assertTrue(listening.isCompleted)
        assertEquals(SpeechEvent.Final("Oye Luma"), listening.await().last())
    }

    @Test
    fun givenMicrophoneFailureDuringPreparation_whenListening_thenReportsTheAudioError() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { error("Inferencia inesperada") }.apply {
            prepareModel = { awaitCancellation() }
        }
        val listening = async { recognizer(engine, microphone).listen(phrase, "es").toList() }
        microphone.feed(1)
        microphone.utterance(8_000)
        runCurrent()
        assertEquals(1, engine.preparations)

        microphone.blocks.close(MicrophoneBusyException())

        assertEquals(SpeechEvent.Failure(SpeechError.Busy), listening.await().last())
        assertTrue(microphone.closed)
    }

    @Test
    fun givenModelPreparationFailure_whenListening_thenReportsTheModelError() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { error("Inferencia inesperada") }.apply {
            prepareModel = { throw ModelNetworkException() }
        }
        microphone.feed(1)
        microphone.utterance(8_000)

        val events = recognizer(engine, microphone).listen(phrase, "es").toList()
        assertEquals(SpeechEvent.Failure(SpeechError.NoNetwork), events.last())
        assertEquals(0, engine.transcriptions)
        assertTrue(microphone.closed)
    }

    @Test
    fun givenMicrophoneStopsSendingAudio_whenReading_thenReportsNoAudioAtTheSharedLimit() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { error("Inferencia inesperada") }
        val listening = async { recognizer(engine, microphone).listen(phrase, "es").toList() }
        microphone.feed(1)
        runCurrent()

        advanceTimeBy(PcmMicrophone.SILENCE_LIMIT_MS - 1)
        assertFalse(listening.isCompleted)
        advanceTimeBy(1)
        runCurrent()

        assertTrue(listening.isCompleted)
        assertEquals(SpeechEvent.Failure(SpeechError.NoAudio), listening.await().last())
        assertEquals(0, engine.preparations)
        assertTrue(microphone.closed)
    }

    @Test
    fun givenFailedClip_whenAnotherClipContainsActivation_thenKeepsListening() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { samples ->
            if (samples.max() < 0.3f) throw WhisperException("ERROR: inferencia")
            "Oye Luma, abre la lista"
        }
        microphone.feed(1)
        microphone.utterance(8_000)
        microphone.utterance(12_000)
        microphone.blocks.close()

        val events = recognizer(engine, microphone).listen(phrase, "es").toList()
        assertTrue(events.none { it is SpeechEvent.Failure })
        assertEquals(SpeechEvent.Final("Oye Luma, abre la lista"), events.last())
        assertEquals(2, engine.transcriptions)
        assertEquals(1, engine.preparations)
    }

    @Test
    fun givenCancelledInference_whenListening_thenPropagatesCancellation() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { throw CancellationException("Inferencia cancelada") }
        microphone.feed(1)
        microphone.utterance(8_000)

        assertFailsWith<CancellationException> { recognizer(engine, microphone).listen(phrase, "es").toList() }
        assertTrue(microphone.closed)
        assertFalse(microphone.lock.isLocked)
    }

    @Test
    fun givenQuietVoiceAfterDigitalSilence_whenListening_thenUsesWhisperThreshold() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { "Oye Luma, abre la lista" }
        repeat(5) { microphone.feed(0) }
        microphone.feed(1)
        microphone.utterance(500)
        microphone.blocks.close()

        val events = recognizer(engine, microphone).listen(phrase, "es").toList()
        assertEquals(SpeechEvent.Final("Oye Luma, abre la lista"), events.last())
        assertEquals(1, engine.transcriptions)
    }

    @Test
    fun givenDigitalSilenceThenSteadyBackground_whenListening_thenCalibratesOnTheBackground() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { error("Inferencia inesperada") }
        repeat(5) { microphone.feed(0) }
        repeat(10) { microphone.feed(1_000) }
        microphone.blocks.close()

        val events = recognizer(engine, microphone).listen(phrase, "es").toList()
        assertEquals(SpeechEvent.Failure(SpeechError.NoSpeech), events.last())
        assertEquals(0, engine.preparations)
    }

    private fun TestScope.recognizer(engine: TestEngine, microphone: TestMicrophone): WhisperWakeWordRecognizer =
        WhisperWakeWordRecognizer(engine, microphone, { true }, StandardTestDispatcher(testScheduler))

    private class TestEngine(private val result: suspend (FloatArray) -> String) : WhisperEngine {
        override val isSupported = true
        var preparations = 0
        var transcriptions = 0
        var echoPrompt = false
        var prepareModel: suspend () -> Unit = {}

        override suspend fun prepare(onPreparing: (Float?) -> Unit) {
            preparations++
            prepareModel()
        }

        override suspend fun cancelPreparation() = Unit

        override suspend fun transcribe(samples: FloatArray, language: String, prompt: String): String {
            assertEquals("es", language)
            transcriptions++
            return if (echoPrompt) prompt else result(samples)
        }
    }

    private class TestMicrophone : PcmMicrophone {
        override val lock = Mutex()
        val blocks = Channel<Int>(Channel.UNLIMITED)
        var opened = false
        var closed = false

        fun feed(amplitude: Int) {
            check(blocks.trySend(amplitude).isSuccess)
        }

        fun utterance(amplitude: Int) {
            repeat(4) { feed(amplitude) }
            repeat(5) { feed(1) }
        }

        override fun isAvailable() = true

        override suspend fun open(): PcmAudioStream {
            opened = true
            return object : PcmAudioStream {
                override suspend fun read(buffer: ByteArray): Int {
                    val block = blocks.receiveCatching()
                    block.exceptionOrNull()?.let { throw it }
                    val value = block.getOrNull() ?: return -1
                    for (index in buffer.indices step 2) {
                        buffer[index] = value.toByte()
                        buffer[index + 1] = (value shr 8).toByte()
                    }
                    return buffer.size
                }

                override suspend fun close() {
                    closed = true
                }
            }
        }
    }
}
