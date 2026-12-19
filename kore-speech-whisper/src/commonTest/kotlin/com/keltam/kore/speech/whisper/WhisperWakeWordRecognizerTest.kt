package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.SpeechEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class WhisperWakeWordRecognizerTest {
    @Test
    fun givenQuietInput_whenListening_thenDoesNotLoadTheModel() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { error("Inferencia inesperada") }
        val recognizer = recognizer(engine, microphone)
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
            if (peak == 8_000) {
                release.await()
            }
            if (peak == 11_000) "Oye Luma, abre la lista" else "Hablamos de Luma ayer"
        }
        val recognizer = recognizer(engine, microphone)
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
        assertEquals("Oye Luma, abre la lista", (events.last() as SpeechEvent.Final).text)
        assertTrue(microphone.closed)
        assertFalse(microphone.lock.isLocked)
    }

    @Test
    fun givenMicrophoneInUse_whenStarting_thenWaitsForTheSharedLock() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { error("Inferencia inesperada") }
        val recognizer = recognizer(engine, microphone)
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
    fun givenActivationWithCommand_whenContinuationFollowsAfterPause_thenDeliversFirstClipImmediately() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { samples ->
            if (samples.max() < 0.3f) "Oye Luma, abre" else "la lista"
        }
        val listening = startListening(engine, microphone)
        microphone.utterance(8_000)
        runCurrent()

        assertTrue(listening.isCompleted)
        val expected = activationAudioWithPreRoll()
        assertEquals(SpeechEvent.Final("Oye Luma, abre", expected), listening.await().last())

        advanceTimeBy(500)
        microphone.utterance(12_000)
        runCurrent()

        assertEquals(1, engine.transcriptions)
    }

    @Test
    fun givenCompleteActivation_whenNoiseIsAlreadyQueued_thenDeliversImmediately() = runTest {
        val microphone = TestMicrophone()
        val release = CompletableDeferred<Unit>()
        val engine = TestEngine {
            if (it.max() < 0.3f) {
                release.await()
                "Oye Luma, abre la lista"
            } else {
                "ruido que parece voz"
            }
        }
        val listening = startListening(engine, microphone)
        microphone.utterance(8_000)
        runCurrent()

        advanceTimeBy(600)
        microphone.utterance(12_000)
        runCurrent()
        release.complete(Unit)
        runCurrent()

        assertTrue(listening.isCompleted)
        assertEquals("Oye Luma, abre la lista", (listening.await().last() as SpeechEvent.Final).text)
        assertEquals(1, engine.transcriptions)
        assertTrue(microphone.closed)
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
        assertEquals("Oye Luma, abre la lista", (events.last() as SpeechEvent.Final).text)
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
}
