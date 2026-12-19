package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechAudio
import com.keltam.kore.speech.SpeechEvent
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
    fun givenNoiseAfterActivation_whenSpeechFollows_thenIgnoresTheNoise() = runTest {
        val microphone = TestMicrophone()
        val results =
            listOf("Oye Luma", "[Música]", "Subtítulos realizados por la comunidad de Amara.org", "abre la lista")
        var index = 0
        val engine = TestEngine { results[index++] }
        val listening = startListening(
            engine = engine,
            microphone = microphone,
        )

        repeat(times = results.size) {
            microphone.utterance(amplitude = 8_000)
            runCurrent()
            assertFalse(actual = listening.isCompleted)
        }
        microphone.blocks.close()

        assertEquals(
            expected = "Oye Luma abre la lista",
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
            engine = TestEngine { "Oye Luma" },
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
            expected = "Oye Luma",
            actual = (listening.await().last() as SpeechEvent.Final).text,
        )
    }

    @Test
    fun givenRepeatedActivationWithCommand_whenListening_thenKeepsOnlyTheCommand() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { if (it.max() < 0.3f) "Oye Luma" else "Oye Luma, abre la lista" }
        val listening = startListening(
            engine = engine,
            microphone = microphone,
        )
        microphone.utterance(amplitude = 8_000)
        runCurrent()
        microphone.utterance(amplitude = 12_000)
        microphone.blocks.close()

        assertEquals(
            expected = "Oye Luma abre la lista",
            actual = (listening.await().last() as SpeechEvent.Final).text,
        )
    }

    @Test
    fun givenBufferedClipStartingAtThePauseLimit_whenInferenceFinishes_thenIgnoresIt() = runTest {
        val microphone = TestMicrophone()
        val release = CompletableDeferred<Unit>()
        val engine = TestEngine {
            when ((it.max() * 32_768).toInt()) {
                8_000 -> "Oye Luma"
                10_000 -> {
                    release.await()
                    "abre la lista"
                }
                else -> "de pendientes"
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
            expected = "Oye Luma abre la lista",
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
                8_000 -> "Oye Luma"
                9_000 -> {
                    release.await()
                    "abre"
                }
                10_000 -> "la lista"
                11_000 -> "de tareas"
                else -> "pendientes"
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
            expected = "Oye Luma abre la lista de tareas pendientes",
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
                8_000 -> "Oye Luma"
                10_000 -> "Oye Luma, abre la lista"
                else -> "Oye Luma, cierra la lista"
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
            expected = "Oye Luma cierra la lista",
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
                8_000 -> "Oye Luma"
                12_000 -> "hasta el final"
                else -> "parte"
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
            expected = "parte ".repeat(n = 11) + "hasta el final",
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
        val engine = TestEngine { if (it.max() < 0.3f) "Oye Luma" else "parte" }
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
            expected = List(size = 12) { "parte" }.joinToString(separator = " "),
            actual = WakeWordMatcher(wakeWord = phrase).find(text = event.text)?.command,
        )
        assertEquals(
            expected = 13,
            actual = engine.transcriptions,
        )
    }
}
