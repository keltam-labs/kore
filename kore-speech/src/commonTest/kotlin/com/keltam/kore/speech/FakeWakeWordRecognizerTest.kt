package com.keltam.kore.speech

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FakeWakeWordRecognizerTest {
    @Test
    fun givenUnfilteredEvents_whenListening_thenOnlyEmitsPhraseNoticeAndMatchingFinal() = runTest {
        val recognizer = FakeWakeWordRecognizer()
        val events = mutableListOf<SpeechEvent>()
        val listening = backgroundScope.launch {
            recognizer
                .listen(
                    wakeWord = WakeWord(
                        greeting = "Oye",
                        name = "Luma",
                    ),
                    languageTag = "es",
                ).collect {
                    events +=
                        it
                }
        }
        runCurrent()

        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Hablamos de Luma"))
        recognizer.emit(event = SpeechEvent.Partial(text = "Oye Luma, abre la lista"))
        recognizer.emit(event = SpeechEvent.Final(text = "Hablamos de Luma"))
        runCurrent()
        assertEquals(
            expected = listOf<SpeechEvent>(element = SpeechEvent.Listening),
            actual = events,
        )

        val audio = SpeechAudio(
            samples = shortArrayOf(1, -2),
            sampleRate = 16_000,
        )
        val notice = SpeechEvent.Partial(
            text = "Oye Luma",
            audio = audio,
        )
        recognizer.emit(event = notice)
        recognizer.emit(event = notice)
        runCurrent()
        assertEquals(
            expected = listOf(SpeechEvent.Listening, notice),
            actual = events,
        )

        val activation = SpeechEvent.Final(
            text = "Oye Luma, abre la lista",
            audio = audio,
        )
        recognizer.emit(event = activation)
        runCurrent()
        assertTrue(actual = listening.isCompleted)
        assertEquals(
            expected = listOf(SpeechEvent.Listening, notice, activation),
            actual = events,
        )
        assertEquals(
            expected = 1,
            actual = recognizer.listenCount,
        )
    }
}
