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
        greeting = "Hey",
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
                matches += it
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

        recognizer.emit(event = SpeechEvent.Final(text = "Hey Luma, make a list"))
        runCurrent()
        assertEquals(
            expected = listOf(element = WakeWordMatch(command = "make a list")),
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
            finalText = "Hey Luma, open the list",
            expected = WakeWordMatch(command = "open the list"),
        )
    }

    @Test
    fun givenPhraseAlone_whenWindowExpires_thenDeliversWithoutCommandAfterStopping() = runTest {
        assertAwaitingCommand(
            finalText = "Hey Luma",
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

        detector.start(languageTag = "en")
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
        val finalAudio = if (expected.command == null) {
            phraseAudio
        } else {
            SpeechAudio(
                samples = shortArrayOf(1, -2, 3),
                sampleRate = 16_000,
            )
        }
        recognizer.emit(
            event = SpeechEvent.Partial(
                text = "Hey Luma",
                audio = phraseAudio,
            ),
        )
        runCurrent()
        assertEquals(
            expected = WakeWordState.AwaitingCommand(
                text = "Hey Luma",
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
                element = WakeWordState.Off() to expected.copy(audio = finalAudio),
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
            ) { error(message = "Unexpected activation") }

        assertEquals(
            expected = unavailable,
            actual = recognizer.checkAvailability(),
        )
        detector.start(languageTag = "en")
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
                matches += it
            }

        detector.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "We talked about Luma"))
        recognizer.emit(event = SpeechEvent.Partial(text = "Hey Luma, open the list"))
        runCurrent()
        assertEquals(
            expected = WakeWordState.Listening,
            actual = detector.state.value,
        )
        assertEquals(
            expected = emptyList(),
            actual = matches,
        )

        recognizer.emit(event = SpeechEvent.Final(text = "We talked about Luma"))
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
                matches += it
            }
        detector.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Final(text = "Hey Luma, cancel"))

        detector.stop()
        detector.start(languageTag = "en")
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
