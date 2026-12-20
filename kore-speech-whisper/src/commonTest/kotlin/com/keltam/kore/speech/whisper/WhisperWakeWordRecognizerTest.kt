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
        val engine = TestEngine { error(message = "Unexpected inference") }
        val recognizer = recognizer(
            engine = engine,
            microphone = microphone,
        )
        val listening = async {
            recognizer
                .listen(
                    wakeWord = phrase,
                    languageTag = "en-US",
                ).toList()
        }
        repeat(times = 80) { microphone.feed(amplitude = 1) }
        runCurrent()

        assertEquals(
            expected = 0,
            actual = engine.preparations,
        )
        assertFalse(actual = listening.isCompleted)
        listening.cancelAndJoin()
        assertTrue(actual = microphone.closed)
        assertFalse(actual = microphone.lock.isLocked)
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
            if (peak == 11_000) "Hey Luma, open the list" else "We talked about Luma yesterday"
        }
        val recognizer = recognizer(
            engine = engine,
            microphone = microphone,
        )
        val listening = async {
            recognizer
                .listen(
                    wakeWord = phrase,
                    languageTag = "en-US",
                ).toList()
        }
        microphone.feed(amplitude = 1)
        microphone.utterance(amplitude = 8_000)
        runCurrent()

        microphone.utterance(amplitude = 9_000)
        microphone.utterance(amplitude = 10_000)
        microphone.utterance(amplitude = 11_000)
        runCurrent()
        assertEquals(
            expected = listOf(element = 8_000),
            actual = transcribed,
        )
        release.complete(value = Unit)

        val events = listening.await()
        assertEquals(
            expected = listOf(8_000, 10_000, 11_000),
            actual = transcribed,
        )
        assertEquals(
            expected = 1,
            actual = engine.preparations,
        )
        assertTrue(actual = events.none { it is SpeechEvent.Partial || it is SpeechEvent.Failure })
        assertEquals(
            expected = "Hey Luma, open the list",
            actual = (events.last() as SpeechEvent.Final).text,
        )
        assertTrue(actual = microphone.closed)
        assertFalse(actual = microphone.lock.isLocked)
    }

    @Test
    fun givenMicrophoneInUse_whenStarting_thenWaitsForTheSharedLock() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { error(message = "Unexpected inference") }
        val recognizer = recognizer(
            engine = engine,
            microphone = microphone,
        )
        microphone.lock.lock()
        val listening = async {
            recognizer
                .listen(
                    wakeWord = phrase,
                    languageTag = "en",
                ).toList()
        }
        runCurrent()
        assertFalse(actual = microphone.opened)
        microphone.lock.unlock()
        microphone.blocks.close()

        assertEquals(
            expected = SpeechEvent.Failure(error = SpeechError.NoSpeech),
            actual = listening.await().last(),
        )
        assertTrue(actual = microphone.closed)
    }

    @Test
    fun givenEngineEchoingItsPrompt_whenNoiseReachesInference_thenDoesNotActivate() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { error(message = "Expected the hint") }.apply {
            echoPrompt = true
        }
        microphone.feed(amplitude = 1)
        microphone.utterance(amplitude = 8_000)
        microphone.blocks.close()

        val events = recognizer(
            engine = engine,
            microphone = microphone,
        ).listen(
            wakeWord = phrase,
            languageTag = "en",
        ).toList()
        assertEquals(
            expected = 1,
            actual = engine.transcriptions,
        )
        assertEquals(
            expected = SpeechEvent.Failure(error = SpeechError.NoSpeech),
            actual = events.last(),
        )
    }

    @Test
    fun givenActivationWithCommand_whenContinuationFollowsAfterPause_thenDeliversFirstClipImmediately() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { samples ->
            if (samples.max() < 0.3f) "Hey Luma, open" else "the list"
        }
        val listening = startListening(
            engine = engine,
            microphone = microphone,
        )
        microphone.utterance(amplitude = 8_000)
        runCurrent()

        assertTrue(actual = listening.isCompleted)
        val expected = activationAudioWithPreRoll()
        assertEquals(
            expected = SpeechEvent.Final(
                text = "Hey Luma, open",
                audio = expected,
            ),
            actual = listening.await().last(),
        )

        advanceTimeBy(delayTimeMillis = 500)
        microphone.utterance(amplitude = 12_000)
        runCurrent()

        assertEquals(
            expected = 1,
            actual = engine.transcriptions,
        )
    }

    @Test
    fun givenCompleteActivation_whenNoiseIsAlreadyQueued_thenDeliversImmediately() = runTest {
        val microphone = TestMicrophone()
        val release = CompletableDeferred<Unit>()
        val engine = TestEngine {
            if (it.max() < 0.3f) {
                release.await()
                "Hey Luma, open the list"
            } else {
                "speech-like noise"
            }
        }
        val listening = startListening(
            engine = engine,
            microphone = microphone,
        )
        microphone.utterance(amplitude = 8_000)
        runCurrent()

        advanceTimeBy(delayTimeMillis = 600)
        microphone.utterance(amplitude = 12_000)
        runCurrent()
        release.complete(value = Unit)
        runCurrent()

        assertTrue(actual = listening.isCompleted)
        assertEquals(
            expected = "Hey Luma, open the list",
            actual = (listening.await().last() as SpeechEvent.Final).text,
        )
        assertEquals(
            expected = 1,
            actual = engine.transcriptions,
        )
        assertTrue(actual = microphone.closed)
    }

    @Test
    fun givenQuietVoiceAfterDigitalSilence_whenListening_thenUsesWhisperThreshold() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { "Hey Luma, open the list" }
        repeat(times = 5) { microphone.feed(amplitude = 0) }
        microphone.feed(amplitude = 1)
        microphone.utterance(amplitude = 500)
        microphone.blocks.close()

        val events = recognizer(
            engine = engine,
            microphone = microphone,
        ).listen(
            wakeWord = phrase,
            languageTag = "en",
        ).toList()
        assertEquals(
            expected = "Hey Luma, open the list",
            actual = (events.last() as SpeechEvent.Final).text,
        )
        assertEquals(
            expected = 1,
            actual = engine.transcriptions,
        )
    }

    @Test
    fun givenDigitalSilenceThenSteadyBackground_whenListening_thenCalibratesOnTheBackground() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { error(message = "Unexpected inference") }
        repeat(times = 5) { microphone.feed(amplitude = 0) }
        repeat(times = 10) { microphone.feed(amplitude = 1_000) }
        microphone.blocks.close()

        val events = recognizer(
            engine = engine,
            microphone = microphone,
        ).listen(
            wakeWord = phrase,
            languageTag = "en",
        ).toList()
        assertEquals(
            expected = SpeechEvent.Failure(error = SpeechError.NoSpeech),
            actual = events.last(),
        )
        assertEquals(
            expected = 0,
            actual = engine.preparations,
        )
    }
}
