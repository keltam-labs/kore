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
            recognizer.listen(WakeWord("Oye", "Luma"), "es").collect { events += it }
        }
        runCurrent()

        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial("Hablamos de Luma"))
        recognizer.emit(SpeechEvent.Partial("Oye Luma, abre la lista"))
        recognizer.emit(SpeechEvent.Final("Hablamos de Luma"))
        runCurrent()
        assertEquals(listOf<SpeechEvent>(SpeechEvent.Listening), events)

        val audio = SpeechAudio(shortArrayOf(1, -2), 16_000)
        val notice = SpeechEvent.Partial("Oye Luma", audio)
        recognizer.emit(notice)
        recognizer.emit(notice)
        runCurrent()
        assertEquals(listOf(SpeechEvent.Listening, notice), events)

        val activation = SpeechEvent.Final("Oye Luma, abre la lista", audio)
        recognizer.emit(activation)
        runCurrent()
        assertTrue(listening.isCompleted)
        assertEquals(listOf(SpeechEvent.Listening, notice, activation), events)
        assertEquals(1, recognizer.listenCount)
    }
}
