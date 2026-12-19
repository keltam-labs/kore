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
    private val phrase = WakeWord(
        greeting = "Oye",
        name = "Luma",
    )

    @Test
    fun givenActiveDetector_whenReceivingFinal_thenDeliversCommandAndStops() = runTest {
        val recognizer = FakeWakeWordRecognizer()
        val matches = mutableListOf<WakeWordMatch>()
        val detector =
            WakeWordDetector(
                recognizer = recognizer,
                wakeWord = phrase,
                scope = backgroundScope,
            ) {
                matches +=
                    it
            }

        val states = mutableListOf<WakeWordState>()
        backgroundScope.launch(context = UnconfinedTestDispatcher(scheduler = testScheduler)) {
            detector.state.collect { states += it }
        }

        detector.start(languageTag = "es-PE")
        detector.start(languageTag = "es-PE")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        runCurrent()
        assertEquals(
            expected = WakeWordState.Listening,
            actual = detector.state.value,
        )
        assertEquals(
            expected = emptyList(),
            actual = matches,
        )

        recognizer.emit(event = SpeechEvent.Final(text = "Oye Luma, arma una lista"))
        runCurrent()
        assertEquals(
            expected = listOf(element = WakeWordMatch(command = "arma una lista")),
            actual = matches,
        )
        assertEquals(
            expected = WakeWordState.Off(),
            actual = detector.state.value,
        )
        assertEquals(
            expected = 1,
            actual = recognizer.listenCount,
        )
        assertEquals(
            expected = listOf(
                WakeWordState.Off(),
                WakeWordState.Preparing(),
                WakeWordState.Listening,
                WakeWordState.Off(),
            ),
            actual = states,
        )
    }

    @Test
    fun givenPhraseAlone_whenCommandArrives_thenDeliversItAfterStopping() = runTest {
        assertAwaitingCommand(
            finalText = "Oye Luma, abre la lista",
            expected = WakeWordMatch(command = "abre la lista"),
        )
    }

    @Test
    fun givenPhraseAlone_whenWindowExpires_thenDeliversWithoutCommandAfterStopping() = runTest {
        assertAwaitingCommand(
            finalText = "Oye Luma",
            expected = WakeWordMatch(),
        )
    }

    private fun TestScope.assertAwaitingCommand(
        finalText: String,
        expected: WakeWordMatch,
    ) {
        val recognizer = FakeWakeWordRecognizer()
        val deliveries = mutableListOf<Pair<WakeWordState, WakeWordMatch>>()
        lateinit var detector: WakeWordDetector
        detector = WakeWordDetector(
            recognizer = recognizer,
            wakeWord = phrase,
            scope = backgroundScope,
        ) {
            deliveries += detector.state.value to it
        }

        detector.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        runCurrent()
        assertEquals(
            expected = WakeWordState.Listening,
            actual = detector.state.value,
        )

        val phraseAudio = SpeechAudio(
            samples = shortArrayOf(1, -2),
            sampleRate = 16_000,
        )
        val finalAudio = if (expected.command ==
            null
        ) {
            phraseAudio
        } else {
            SpeechAudio(
                samples = shortArrayOf(1, -2, 3),
                sampleRate = 16_000,
            )
        }
        recognizer.emit(
            event = SpeechEvent.Partial(
                text = "Oye Luma",
                audio = phraseAudio,
            ),
        )
        runCurrent()
        assertEquals(
            expected = WakeWordState.AwaitingCommand(
                text = "Oye Luma",
                audio = phraseAudio,
            ),
            actual = detector.state.value,
        )
        assertEquals(
            expected = emptyList(),
            actual = deliveries,
        )

        recognizer.emit(
            event = SpeechEvent.Final(
                text = finalText,
                audio = finalAudio,
            ),
        )
        runCurrent()
        assertEquals(
            expected = WakeWordState.Off(),
            actual = detector.state.value,
        )
        assertEquals(
            expected = listOf<Pair<WakeWordState, WakeWordMatch>>(
                element = WakeWordState.Off() to expected.copy(
                    audio = finalAudio,
                ),
            ),
            actual = deliveries,
        )
    }

    @Test
    fun givenUnavailableBackend_whenStarting_thenReportsReason() = runTest {
        val unavailable = SpeechAvailability.Unavailable(reason = SpeechUnavailableReason.BackendNotConfigured)
        val recognizer = FakeWakeWordRecognizer(availability = unavailable)
        val detector =
            WakeWordDetector(
                recognizer = recognizer,
                wakeWord = phrase,
                scope = backgroundScope,
            ) { error(message = "Activación inesperada") }

        assertEquals(
            expected = unavailable,
            actual = recognizer.checkAvailability(),
        )
        detector.start(languageTag = "es")
        runCurrent()
        assertEquals(
            expected = WakeWordState.Off(error = SpeechError.Unavailable(reason = unavailable.reason)),
            actual = detector.state.value,
        )
    }

    @Test
    fun givenBackendEmittingUnfilteredText_whenListening_thenDoesNotActivate() = runTest {
        val recognizer = UnfilteredWakeWordRecognizer()
        val matches = mutableListOf<WakeWordMatch>()
        val detector =
            WakeWordDetector(
                recognizer = recognizer,
                wakeWord = phrase,
                scope = backgroundScope,
            ) {
                matches +=
                    it
            }

        detector.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Hablamos de Luma"))
        recognizer.emit(event = SpeechEvent.Partial(text = "Oye Luma, abre la lista"))
        runCurrent()
        assertEquals(
            expected = WakeWordState.Listening,
            actual = detector.state.value,
        )
        assertEquals(
            expected = emptyList(),
            actual = matches,
        )

        recognizer.emit(event = SpeechEvent.Final(text = "Hablamos de Luma"))
        runCurrent()
        assertEquals(
            expected = WakeWordState.Off(),
            actual = detector.state.value,
        )
        assertEquals(
            expected = emptyList(),
            actual = matches,
        )
    }

    @Test
    fun givenRestartedDetector_whenOldSessionWasCancelled_thenOnlyNewSessionDelivers() = runTest {
        val recognizer = FakeWakeWordRecognizer()
        val matches = mutableListOf<WakeWordMatch>()
        val detector =
            WakeWordDetector(
                recognizer = recognizer,
                wakeWord = phrase,
                scope = backgroundScope,
            ) {
                matches +=
                    it
            }
        detector.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Final(text = "Oye Luma, cancela"))

        detector.stop()
        detector.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Final(text = "Luma"))
        runCurrent()

        assertEquals(
            expected = listOf(element = WakeWordMatch()),
            actual = matches,
        )
        assertEquals(
            expected = WakeWordState.Off(),
            actual = detector.state.value,
        )
    }
}

private class UnfilteredWakeWordRecognizer : WakeWordRecognizer {
    private val recognizer = FakeSpeechRecognizer()
    override val availability: SpeechAvailability get() = recognizer.availability

    override fun listen(
        wakeWord: WakeWord,
        languageTag: String,
    ): Flow<SpeechEvent> = recognizer.listen(languageTag = languageTag)

    fun emit(event: SpeechEvent) = recognizer.emit(event = event)
}
