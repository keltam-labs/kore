package com.keltam.kore.speech

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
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

        val states = mutableListOf<WakeWordState>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            detector.state.collect { states += it }
        }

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
        assertEquals(
            listOf(WakeWordState.Off(), WakeWordState.Preparing(), WakeWordState.Listening, WakeWordState.Off()),
            states,
        )
    }

    @Test
    fun givenPhraseAlone_whenCommandArrives_thenDeliversItAfterStopping() = runTest {
        assertAwaitingCommand("Oye Luma, abre la lista", WakeWordMatch("abre la lista"))
    }

    @Test
    fun givenPhraseAlone_whenWindowExpires_thenDeliversWithoutCommandAfterStopping() = runTest {
        assertAwaitingCommand("Oye Luma", WakeWordMatch())
    }

    private fun TestScope.assertAwaitingCommand(
        finalText: String,
        expected: WakeWordMatch,
    ) {
        val recognizer = FakeWakeWordRecognizer()
        val deliveries = mutableListOf<Pair<WakeWordState, WakeWordMatch>>()
        lateinit var detector: WakeWordDetector
        detector = WakeWordDetector(recognizer, phrase, backgroundScope) {
            deliveries += detector.state.value to it
        }

        detector.start("es")
        runCurrent()
        recognizer.emit(SpeechEvent.Listening)
        runCurrent()
        assertEquals(WakeWordState.Listening, detector.state.value)

        val phraseAudio = SpeechAudio(shortArrayOf(1, -2), 16_000)
        val finalAudio = if (expected.command == null) phraseAudio else SpeechAudio(shortArrayOf(1, -2, 3), 16_000)
        recognizer.emit(SpeechEvent.Partial("Oye Luma", phraseAudio))
        runCurrent()
        assertEquals(WakeWordState.AwaitingCommand("Oye Luma", phraseAudio), detector.state.value)
        assertEquals(emptyList(), deliveries)

        recognizer.emit(SpeechEvent.Final(finalText, finalAudio))
        runCurrent()
        assertEquals(WakeWordState.Off(), detector.state.value)
        assertEquals(
            listOf<Pair<WakeWordState, WakeWordMatch>>(
                WakeWordState.Off() to expected.copy(
                    audio = finalAudio,
                ),
            ),
            deliveries,
        )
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
        recognizer.emit(SpeechEvent.Partial("Hablamos de Luma"))
        recognizer.emit(SpeechEvent.Partial("Oye Luma, abre la lista"))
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

    override fun listen(
        wakeWord: WakeWord,
        languageTag: String,
    ): Flow<SpeechEvent> = recognizer.listen(languageTag)

    fun emit(event: SpeechEvent) = recognizer.emit(event)
}
