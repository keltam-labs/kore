package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechAudio
import com.keltam.kore.speech.SpeechEvent
import com.keltam.kore.speech.WakeWord
import com.keltam.kore.speech.WakeWordMatcher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class WhisperWakeWordCommandTest {
    @Test
    fun givenSpanishNoiseAfterActivation_whenSpeechFollows_thenIgnoresTheNoise() = assertNoiseFiltered(
        languageTag = "es",
        wakeWord = WakeWord(
            greeting = "Oye",
            name = "Luma",
        ),
        results = listOf(
            "Oye Luma",
            "[Música]",
            "Subtítulos realizados por la comunidad de Amara.org",
            "abre la lista",
        ),
        expected = "Oye Luma abre la lista",
    )

    @Test
    fun givenEnglishNoiseAfterActivation_whenSpeechFollows_thenIgnoresTheNoise() = assertNoiseFiltered(
        languageTag = "en",
        wakeWord = phrase,
        results = listOf("Hey Luma", "[Music]", "Subtitles by the Amara.org community", "open the list"),
        expected = "Hey Luma open the list",
    )

    private fun assertNoiseFiltered(
        languageTag: String,
        wakeWord: WakeWord,
        results: List<String>,
        expected: String,
    ) = runTest {
        val microphone = TestMicrophone()
        var index = 0
        val engine = TestEngine(languageTag = languageTag) { results[index++] }
        val listening = startListening(
            engine = engine,
            microphone = microphone,
            wakeWord = wakeWord,
        )

        repeat(times = results.size) {
            microphone.utterance(amplitude = 8_000)
            runCurrent()
            assertFalse(actual = listening.isCompleted)
        }
        microphone.blocks.close()

        assertEquals(
            expected = expected,
            actual = (listening.await().last() as SpeechEvent.Final).text,
        )
        assertEquals(
            expected = results.size,
            actual = engine.transcriptions,
        )
    }

    @Test
    fun givenRepeatedActivation_whenStillWithoutCommand_thenRestartsTheWindowOnlyOnce() = runTest {
        val microphone = TestMicrophone()
        val listening = startListening(
            engine = TestEngine { "Hey Luma" },
            microphone = microphone,
        )
        microphone.utterance(amplitude = 8_000)
        runCurrent()

        advanceTimeBy(delayTimeMillis = 2_000)
        microphone.utterance(amplitude = 8_000)
        runCurrent()
        advanceTimeBy(delayTimeMillis = 2_000)
        assertFalse(actual = listening.isCompleted)
        microphone.utterance(amplitude = 8_000)
        runCurrent()
        assertFalse(actual = listening.isCompleted)

        advanceTimeBy(delayTimeMillis = 1_000)
        runCurrent()
        assertTrue(actual = listening.isCompleted)
        assertEquals(
            expected = "Hey Luma",
            actual = (listening.await().last() as SpeechEvent.Final).text,
        )
    }

    @Test
    fun givenRepeatedActivationWithCommand_whenListening_thenKeepsOnlyTheCommand() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { if (it.max() < 0.3f) "Hey Luma" else "Hey Luma, open the list" }
        val listening = startListening(
            engine = engine,
            microphone = microphone,
        )
        microphone.utterance(amplitude = 8_000)
        runCurrent()
        microphone.utterance(amplitude = 12_000)
        microphone.blocks.close()

        assertEquals(
            expected = "Hey Luma open the list",
            actual = (listening.await().last() as SpeechEvent.Final).text,
        )
    }

    @Test
    fun givenBufferedClipStartingAtThePauseLimit_whenInferenceFinishes_thenIgnoresIt() = runTest {
        val microphone = TestMicrophone()
        val release = CompletableDeferred<Unit>()
        val engine = TestEngine {
            when ((it.max() * 32_768).toInt()) {
                8_000 -> "Hey Luma"
                10_000 -> {
                    release.await()
                    "open the list"
                }
                else -> "of reminders"
            }
        }
        val listening = startListening(
            engine = engine,
            microphone = microphone,
        )
        microphone.utterance(amplitude = 8_000)
        runCurrent()
        microphone.utterance(amplitude = 10_000)
        runCurrent()

        advanceTimeBy(delayTimeMillis = 1_000)
        microphone.utterance(amplitude = 12_000)
        runCurrent()
        release.complete(value = Unit)
        runCurrent()

        assertTrue(actual = listening.isCompleted)
        assertEquals(
            expected = "Hey Luma open the list",
            actual = (listening.await().last() as SpeechEvent.Final).text,
        )
        assertEquals(
            expected = 2,
            actual = engine.transcriptions,
        )
    }

    @Test
    fun givenSlowCommandInference_whenThreeMoreClipsAccumulate_thenKeepsEveryPart() = runTest {
        val microphone = TestMicrophone()
        val release = CompletableDeferred<Unit>()
        val engine = TestEngine {
            when ((it.max() * 32_768).toInt()) {
                8_000 -> "Hey Luma"
                9_000 -> {
                    release.await()
                    "open"
                }
                10_000 -> "the list"
                11_000 -> "of tasks"
                else -> "for today"
            }
        }
        val listening = startListening(
            engine = engine,
            microphone = microphone,
        )
        microphone.utterance(amplitude = 8_000)
        runCurrent()
        microphone.utterance(amplitude = 9_000)
        runCurrent()

        for (amplitude in listOf(10_000, 11_000, 12_000)) {
            advanceTimeBy(delayTimeMillis = 600)
            microphone.utterance(amplitude = amplitude)
            runCurrent()
        }
        advanceTimeBy(delayTimeMillis = 1_000)
        release.complete(value = Unit)
        runCurrent()

        assertTrue(actual = listening.isCompleted)
        assertEquals(
            expected = "Hey Luma open the list of tasks for today",
            actual = (listening.await().last() as SpeechEvent.Final).text,
        )
        assertEquals(
            expected = 5,
            actual = engine.transcriptions,
        )
    }

    @Test
    fun givenRepeatedActivationDuringCommand_whenItIncludesAnotherCommand_thenReplacesThePreviousOne() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine {
            when ((it.max() * 32_768).toInt()) {
                8_000 -> "Hey Luma"
                10_000 -> "Hey Luma, open the list"
                else -> "Hey Luma, close the list"
            }
        }
        val listening = startListening(
            engine = engine,
            microphone = microphone,
        )
        microphone.utterance(amplitude = 8_000)
        runCurrent()
        microphone.utterance(amplitude = 10_000)
        runCurrent()
        advanceTimeBy(delayTimeMillis = 800)
        microphone.utterance(amplitude = 12_000)
        microphone.blocks.close()

        val event = listening.await().last() as SpeechEvent.Final
        assertEquals(
            expected = "Hey Luma close the list",
            actual = event.text,
        )
        assertEquals(
            expected = SpeechAudio(
                samples =
                    activationAudioWithPreRoll().toShortArray() + commandPcm(amplitude = 12_000),
                sampleRate = 16_000,
            ),
            actual = event.audio,
        )
        assertEquals(
            expected = 3,
            actual = engine.transcriptions,
        )
    }

    @Test
    fun givenClipCrossingTheCommandLimit_whenItStartedInTime_thenKeepsTheWholeClip() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine {
            when ((it.max() * 32_768).toInt()) {
                8_000 -> "Hey Luma"
                12_000 -> "until the end"
                else -> "part"
            }
        }
        val listening = startListening(
            engine = engine,
            microphone = microphone,
        )
        microphone.utterance(amplitude = 8_000)
        runCurrent()

        advanceTimeBy(delayTimeMillis = 2_800)
        microphone.utterance(amplitude = 10_000)
        runCurrent()
        repeat(times = 10) {
            advanceTimeBy(delayTimeMillis = 900)
            microphone.utterance(amplitude = 10_000)
            runCurrent()
            assertFalse(actual = listening.isCompleted)
        }
        advanceTimeBy(delayTimeMillis = 900)
        repeat(times = 4) { microphone.feed(amplitude = 12_000) }
        runCurrent()
        advanceTimeBy(delayTimeMillis = 300)
        repeat(times = 4) { microphone.feed(amplitude = 12_000) }
        runCurrent()
        assertFalse(actual = listening.isCompleted)
        repeat(times = 5) { microphone.feed(amplitude = 1) }
        runCurrent()

        assertTrue(actual = listening.isCompleted)
        val event = listening.await().last() as SpeechEvent.Final
        assertEquals(
            expected = "part ".repeat(n = 11) + "until the end",
            actual = WakeWordMatcher(wakeWord = phrase).find(text = event.text)?.command,
        )
        assertEquals(
            expected = 13,
            actual = engine.transcriptions,
        )
    }

    @Test
    fun givenContinuousCommandClips_whenAnotherStartsAtTheLimit_thenDeliversWithoutIt() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { if (it.max() < 0.3f) "Hey Luma" else "part" }
        val listening = startListening(
            engine = engine,
            microphone = microphone,
        )
        microphone.utterance(amplitude = 8_000)
        runCurrent()
        microphone.utterance(amplitude = 10_000)
        runCurrent()

        repeat(times = 11) {
            advanceTimeBy(delayTimeMillis = 900)
            microphone.utterance(amplitude = 10_000)
            runCurrent()
            assertFalse(actual = listening.isCompleted)
        }
        advanceTimeBy(delayTimeMillis = 100)
        repeat(times = 4) { microphone.feed(amplitude = 12_000) }
        runCurrent()

        assertTrue(actual = listening.isCompleted)
        val event = listening.await().last() as SpeechEvent.Final
        assertEquals(
            expected = List(size = 12) { "part" }.joinToString(separator = " "),
            actual = WakeWordMatcher(wakeWord = phrase).find(text = event.text)?.command,
        )
        assertEquals(
            expected = 13,
            actual = engine.transcriptions,
        )
    }
}
