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
        val listening = startListening(engine, microphone)

        repeat(results.size) {
            microphone.utterance(8_000)
            runCurrent()
            assertFalse(listening.isCompleted)
        }
        microphone.blocks.close()

        assertEquals("Oye Luma abre la lista", (listening.await().last() as SpeechEvent.Final).text)
        assertEquals(results.size, engine.transcriptions)
    }

    @Test
    fun givenRepeatedActivation_whenStillWithoutCommand_thenRestartsTheWindowOnlyOnce() = runTest {
        val microphone = TestMicrophone()
        val listening = startListening(TestEngine { "Oye Luma" }, microphone)
        microphone.utterance(8_000)
        runCurrent()

        advanceTimeBy(2_000)
        microphone.utterance(8_000)
        runCurrent()
        advanceTimeBy(2_000)
        assertFalse(listening.isCompleted)
        microphone.utterance(8_000)
        runCurrent()
        assertFalse(listening.isCompleted)

        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(listening.isCompleted)
        assertEquals("Oye Luma", (listening.await().last() as SpeechEvent.Final).text)
    }

    @Test
    fun givenRepeatedActivationWithCommand_whenListening_thenKeepsOnlyTheCommand() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { if (it.max() < 0.3f) "Oye Luma" else "Oye Luma, abre la lista" }
        val listening = startListening(engine, microphone)
        microphone.utterance(8_000)
        runCurrent()
        microphone.utterance(12_000)
        microphone.blocks.close()

        assertEquals("Oye Luma abre la lista", (listening.await().last() as SpeechEvent.Final).text)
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
        val listening = startListening(engine, microphone)
        microphone.utterance(8_000)
        runCurrent()
        microphone.utterance(10_000)
        runCurrent()

        advanceTimeBy(1_000)
        microphone.utterance(12_000)
        runCurrent()
        release.complete(Unit)
        runCurrent()

        assertTrue(listening.isCompleted)
        assertEquals("Oye Luma abre la lista", (listening.await().last() as SpeechEvent.Final).text)
        assertEquals(2, engine.transcriptions)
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
        val listening = startListening(engine, microphone)
        microphone.utterance(8_000)
        runCurrent()
        microphone.utterance(9_000)
        runCurrent()

        for (amplitude in listOf(10_000, 11_000, 12_000)) {
            advanceTimeBy(600)
            microphone.utterance(amplitude)
            runCurrent()
        }
        advanceTimeBy(1_000)
        release.complete(Unit)
        runCurrent()

        assertTrue(listening.isCompleted)
        assertEquals(
            "Oye Luma abre la lista de tareas pendientes",
            (listening.await().last() as SpeechEvent.Final).text,
        )
        assertEquals(5, engine.transcriptions)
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
        val listening = startListening(engine, microphone)
        microphone.utterance(8_000)
        runCurrent()
        microphone.utterance(10_000)
        runCurrent()
        advanceTimeBy(800)
        microphone.utterance(12_000)
        microphone.blocks.close()

        val event = listening.await().last() as SpeechEvent.Final
        assertEquals("Oye Luma cierra la lista", event.text)
        assertEquals(SpeechAudio(activationAudioWithPreRoll().toShortArray() + commandPcm(12_000), 16_000), event.audio)
        assertEquals(3, engine.transcriptions)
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
        val listening = startListening(engine, microphone)
        microphone.utterance(8_000)
        runCurrent()

        advanceTimeBy(2_800)
        microphone.utterance(10_000)
        runCurrent()
        repeat(10) {
            advanceTimeBy(900)
            microphone.utterance(10_000)
            runCurrent()
            assertFalse(listening.isCompleted)
        }
        advanceTimeBy(900)
        repeat(4) { microphone.feed(12_000) }
        runCurrent()
        advanceTimeBy(300)
        repeat(4) { microphone.feed(12_000) }
        runCurrent()
        assertFalse(listening.isCompleted)
        repeat(5) { microphone.feed(1) }
        runCurrent()

        assertTrue(listening.isCompleted)
        val event = listening.await().last() as SpeechEvent.Final
        assertEquals("parte ".repeat(11) + "hasta el final", WakeWordMatcher(phrase).find(event.text)?.command)
        assertEquals(13, engine.transcriptions)
    }

    @Test
    fun givenContinuousCommandClips_whenAnotherStartsAtTheLimit_thenDeliversWithoutIt() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { if (it.max() < 0.3f) "Oye Luma" else "parte" }
        val listening = startListening(engine, microphone)
        microphone.utterance(8_000)
        runCurrent()
        microphone.utterance(10_000)
        runCurrent()

        repeat(11) {
            advanceTimeBy(900)
            microphone.utterance(10_000)
            runCurrent()
            assertFalse(listening.isCompleted)
        }
        advanceTimeBy(100)
        repeat(4) { microphone.feed(12_000) }
        runCurrent()

        assertTrue(listening.isCompleted)
        val event = listening.await().last() as SpeechEvent.Final
        assertEquals(List(12) { "parte" }.joinToString(" "), WakeWordMatcher(phrase).find(event.text)?.command)
        assertEquals(13, engine.transcriptions)
    }
}
