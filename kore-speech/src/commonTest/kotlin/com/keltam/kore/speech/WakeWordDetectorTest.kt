package com.keltam.kore.speech

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class WakeWordDetectorTest {
    private val phrase = WakeWord("Oye", "Luma")

    @Test
    fun givenActiveDetector_whenReceivingFinal_thenDeliversCommandAndStops() = runTest {
        val recognizer = FakeWakeWordRecognizer()
        val matches = mutableListOf<WakeWordMatch>()
        val detector = WakeWordDetector(recognizer, phrase, backgroundScope) { matches += it }

        detector.start("es-PE")
        detector.start("es-PE")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        runCurrent()
        assertEquals(WakeWordState.Listening, detector.state.value)
        assertEquals(emptyList(), matches)

        recognizer.emit(SpeechEvent.Final("Oye Luma, arma una lista"))
        runCurrent()
        assertEquals(listOf(WakeWordMatch("arma una lista")), matches)
        assertEquals(WakeWordState.Off(), detector.state.value)
        assertEquals(1, recognizer.listenCount)
    }

    @Test
    fun givenUnavailableBackend_whenStarting_thenReportsReason() = runTest {
        val unavailable = SpeechAvailability.Unavailable(SpeechUnavailableReason.BackendNotConfigured)
        val recognizer = FakeWakeWordRecognizer(unavailable)
        val detector = WakeWordDetector(recognizer, phrase, backgroundScope) { error("Activación inesperada") }

        assertEquals(unavailable, recognizer.checkAvailability())
        detector.start("es")
        runCurrent()
        assertEquals(WakeWordState.Off(SpeechError.Unavailable(unavailable.reason)), detector.state.value)
    }

    @Test
    fun givenBackendEmittingUnfilteredText_whenListening_thenDoesNotActivate() = runTest {
        val recognizer = UnfilteredWakeWordRecognizer()
        val matches = mutableListOf<WakeWordMatch>()
        val detector = WakeWordDetector(recognizer, phrase, backgroundScope) { matches += it }

        detector.start("es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        recognizer.emit(SpeechEvent.Partial("Oye Luma"))
        runCurrent()
        assertEquals(WakeWordState.Listening, detector.state.value)
        assertEquals(emptyList(), matches)

        recognizer.emit(SpeechEvent.Final("Hablamos de Luma"))
        runCurrent()
        assertEquals(WakeWordState.Off(), detector.state.value)
        assertEquals(emptyList(), matches)
    }

    @Test
    fun givenRestartedDetector_whenOldSessionWasCancelled_thenOnlyNewSessionDelivers() = runTest {
        val recognizer = FakeWakeWordRecognizer()
        val matches = mutableListOf<WakeWordMatch>()
        val detector = WakeWordDetector(recognizer, phrase, backgroundScope) { matches += it }
        detector.start("es")
        runCurrent()
        recognizer.emit(SpeechEvent.Final("Oye Luma, cancela"))

        detector.stop()
        detector.start("es")
        runCurrent()
        recognizer.emit(SpeechEvent.Final("Luma"))
        runCurrent()

        assertEquals(listOf(WakeWordMatch()), matches)
        assertEquals(WakeWordState.Off(), detector.state.value)
    }
}

private class UnfilteredWakeWordRecognizer : WakeWordRecognizer {
    private val recognizer = FakeSpeechRecognizer()
    override val availability: SpeechAvailability get() = recognizer.availability

    override fun listen(wakeWord: WakeWord, languageTag: String): Flow<SpeechEvent> =
        recognizer.listen(languageTag)

    fun emit(event: SpeechEvent) = recognizer.emit(event)
}
