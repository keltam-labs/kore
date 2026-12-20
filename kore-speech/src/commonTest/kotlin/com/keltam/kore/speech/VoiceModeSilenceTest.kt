package com.keltam.kore.speech

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
internal class VoiceModeSilenceTest : VoiceModeFixture() {
    // Keep listening until speech actually stops.

    @Test
    fun givenLevels_whenNoiseThenSpeechThenPause_thenEndsUtteranceBasedOnAudio() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        runCurrent()

        // Act with 5 seconds of background noise in 100 ms blocks.
        repeat(times = 50) {
            recognizer.emit(event = SpeechEvent.Level(value = 0.03f))
            runCurrent()
            advanceTimeBy(delayTimeMillis = 100)
        }
        val afterNoise = recognizer.stopCount
        // Half a second of speech followed by silence.
        repeat(times = 5) {
            recognizer.emit(event = SpeechEvent.Level(value = 0.5f))
            runCurrent()
            advanceTimeBy(delayTimeMillis = 100)
        }
        repeat(times = 21) {
            recognizer.emit(event = SpeechEvent.Level(value = 0.03f))
            runCurrent()
            advanceTimeBy(delayTimeMillis = 100)
        }

        // Assert
        assertEquals(
            expected = 0,
            actual = afterNoise,
            message = "Background noise alone produces no utterance",
        )
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
        assertEquals(
            expected = VoiceModePhase.Transcribing,
            actual = controller.state.phase,
        )
    }

    @Test
    fun givenQuietChunkedEngine_whenSilenceFollowsPartial_thenRequestsFinal() = runTest {
        val engine = FakeSpeechRecognizer(partialCadence = SpeechPartialCadence.Chunked)
        controller(recognizer = engine).start(languageTag = "en")
        runCurrent()
        engine.emit(event = SpeechEvent.Listening)
        engine.emit(event = SpeechEvent.Level(value = 0.001f))
        repeat(times = 3) { engine.emit(event = SpeechEvent.Level(value = 0.045f)) }
        engine.emit(event = SpeechEvent.Partial(text = "a recipe"))
        advanceTimeBy(delayTimeMillis = 1_500)
        assertEquals(
            expected = 0,
            actual = engine.stopCount,
        )
        engine.emit(event = SpeechEvent.Partial(text = "an easy recipe"))
        advanceTimeBy(delayTimeMillis = 501)
        assertEquals(
            expected = 1,
            actual = engine.stopCount,
        )
    }

    @Test
    fun givenQuietChunkedSpeech_whenDurationLimitReached_thenRequestsFinalWithoutPause() = runTest {
        val engine = FakeSpeechRecognizer(partialCadence = SpeechPartialCadence.Chunked)
        controller(recognizer = engine).apply { maxUtterance = 1.seconds }.start(languageTag = "en")
        runCurrent()
        engine.emit(event = SpeechEvent.Listening)
        engine.emit(event = SpeechEvent.Level(value = 0.045f))
        engine.emit(event = SpeechEvent.Partial(text = "a recipe"))
        advanceTimeBy(delayTimeMillis = 1_001)
        assertEquals(
            expected = 1,
            actual = engine.stopCount,
        )
    }

    @Test
    fun givenSameText_whenAudioChanges_thenPublishesPcmWithoutRestartingTimer() = runTest {
        val first = SpeechAudio(
            samples = shortArrayOf(1),
            sampleRate = 16_000,
        )
        val second = SpeechAudio(
            samples = shortArrayOf(2),
            sampleRate = 16_000,
        )
        controller().start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(
            event = SpeechEvent.Partial(
                text = "hello",
                audio = first,
            ),
        )
        advanceTimeBy(delayTimeMillis = 1_500)
        recognizer.emit(
            event = SpeechEvent.Partial(
                text = "hello",
                audio = second,
            ),
        )
        recognizer.emit(
            event = SpeechEvent.Partial(
                text = "hello",
                audio = SpeechAudio(
                    samples = shortArrayOf(2),
                    sampleRate = 16_000,
                ),
            ),
        )
        advanceTimeBy(delayTimeMillis = 501)

        assertEquals(
            expected = listOf(first, second),
            actual = updates.mapNotNull { it.audio },
        )
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
    }

    @Test
    fun givenLevels_whenPartialArrivesDuringQuietSpeech_thenPauseStillEndsUtterance() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Level(value = 0.03f))
        runCurrent()

        // Act
        recognizer.emit(event = SpeechEvent.Partial(text = "a recipe"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 2_001)

        // Assert
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
    }

    @Test
    fun givenSubthresholdSpeech_whenRecognizerKeepsEmittingWords_thenKeepsUtteranceOpen() = runTest {
        // Arrange with quiet speech below the detector threshold and partial results every 1.5 seconds to reproduce
        // early cutoff.
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        runCurrent()

        // Act
        val words =
            listOf("Add", "Add a", "Add a contact", "Add a new contact", "Add a new contact today")
        words.forEach { partial ->
            repeat(times = 15) {
                recognizer.emit(event = SpeechEvent.Level(value = 0.03f))
                runCurrent()
                advanceTimeBy(delayTimeMillis = 100)
            }
            recognizer.emit(event = SpeechEvent.Partial(text = partial))
            runCurrent()
        }
        val whileSpeaking = recognizer.stopCount
        advanceTimeBy(delayTimeMillis = 2_001)

        // Assert
        assertEquals(
            expected = 0,
            actual = whileSpeaking,
            message = "New words in each partial indicate ongoing speech",
        )
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
            message = "Silence ends the utterance after speech stops",
        )
    }

    @Test
    fun givenPoliteRequest_whenSpeakerPausesAfterPlease_thenKeepsListening() = runTest {
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Could you please"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 1_500)

        val request = "Could you please add bread"
        recognizer.emit(event = SpeechEvent.Partial(text = request))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 501)
        assertEquals(
            expected = 0,
            actual = recognizer.stopCount,
        )
        assertEquals(
            expected = VoiceModePhase.Listening,
            actual = controller.state.phase,
        )
        assertEquals(
            expected = request,
            actual = controller.state.heard,
        )
    }

    @Test
    fun givenEnglishVoiceTurn_whenClosingPhraseFollowsConnector_thenUpdatesTimeout() = runTest {
        controller().start(languageTag = "en-GB")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Add bread and"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 3_400)
        assertEquals(
            expected = 0,
            actual = recognizer.stopCount,
        )

        recognizer.emit(event = SpeechEvent.Partial(text = "Add bread and milk, that's all."))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 1_399)
        assertEquals(
            expected = 0,
            actual = recognizer.stopCount,
        )
        advanceTimeBy(delayTimeMillis = 2)
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
    }

    @Test
    fun givenTrailingConnector_whenSpeakerPauses_thenWaitsLonger() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Crea un proceso para"))
        runCurrent()

        // Act
        advanceTimeBy(delayTimeMillis = 3_400)
        val thinking = recognizer.stopCount
        recognizer.emit(event = SpeechEvent.Partial(text = "Crea un proceso para hacer pan"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 2_001)

        // Assert
        assertEquals(
            expected = 0,
            actual = thinking,
            message = "The utterance remains open 3.4 seconds after 'para'",
        )
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
    }

    @Test
    fun givenClearEnding_whenSilenceFollows_thenClosesEarly() = runTest {
        // Arrange
        val controller = controller()
        controller.start(languageTag = "es")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Crea un contacto, gracias"))
        runCurrent()

        // Act
        advanceTimeBy(delayTimeMillis = 1_401)

        // Assert
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
    }

    @Test
    fun givenLongTimeout_whenSilenceFollows_thenClosesAfterThreeSeconds() = runTest {
        // Arrange
        val controller = controller()
        controller.silence = VoiceSilence(base = VoiceSilenceLength.Long.base)
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Partial(text = "Add a contact"))
        runCurrent()

        // Act
        advanceTimeBy(delayTimeMillis = 2_900)
        val beforeWait = recognizer.stopCount
        advanceTimeBy(delayTimeMillis = 200)

        // Assert
        assertEquals(
            expected = 0,
            actual = beforeWait,
        )
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
    }

    @Test
    fun givenContinuousNoise_whenUtteranceLimitReached_thenClosesUtterance() = runTest {
        // Arrange
        val controller = controller()
        controller.maxUtterance = 10.seconds
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        runCurrent()
        recognizer.emit(event = SpeechEvent.Level(value = 0.01f))
        runCurrent()

        // Act
        repeat(times = 105) {
            recognizer.emit(event = SpeechEvent.Level(value = 0.5f))
            runCurrent()
            advanceTimeBy(delayTimeMillis = 100)
        }

        // Assert
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
    }

    @Test
    fun givenMissingListeningEvent_whenSilenceFollowsPartial_thenClosesUtterance() = runTest {
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Preparing(progress = 0.5f))
        recognizer.emit(event = SpeechEvent.Partial(text = "Hello world"))
        runCurrent()

        assertEquals(
            expected = VoiceModePhase.Listening,
            actual = controller.state.phase,
        )
        assertNull(actual = controller.state.progress)
        advanceTimeBy(delayTimeMillis = 2_001)
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
        recognizer.emit(event = SpeechEvent.Final(text = "Hello world"))
        runCurrent()
        assertEquals(
            expected = "Hello world",
            actual = updates.mapNotNull { it.utterance }.single(),
        )
    }

    @Test
    fun givenLevelSpike_whenZeroSeparatesSpikes_thenRestartsSpeechStreak() = runTest {
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        for (level in listOf(0.03f, 0.5f, 0f, 0.5f)) {
            recognizer.emit(event = SpeechEvent.Level(value = level))
        }
        runCurrent()
        assertEquals(
            expected = VoiceModePhase.Preparing,
            actual = controller.state.phase,
        )

        recognizer.emit(event = SpeechEvent.Level(value = 0.5f))
        runCurrent()
        assertEquals(
            expected = VoiceModePhase.Listening,
            actual = controller.state.phase,
        )
    }

    @Test
    fun givenQuietPartials_whenReceivingTabsAndNewlines_thenRestartsSilenceTimer() = runTest {
        val controller = controller()
        controller.start(languageTag = "en")
        runCurrent()
        recognizer.emit(event = SpeechEvent.Listening)
        recognizer.emit(event = SpeechEvent.Level(value = 0.03f))
        recognizer.emit(event = SpeechEvent.Partial(text = "Add  tasks"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 1_500)

        recognizer.emit(event = SpeechEvent.Partial(text = "Add\ttasks\ntoday"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 501)
        assertEquals(
            expected = 0,
            actual = recognizer.stopCount,
        )
        advanceTimeBy(delayTimeMillis = 1_500)
        assertEquals(
            expected = 1,
            actual = recognizer.stopCount,
        )
    }

    @Test
    fun givenChunkedEngineWithoutLevels_whenNextPartialIsLate_thenWaitsConfiguredAllowance() = runTest {
        val chunked = FakeSpeechRecognizer(partialCadence = SpeechPartialCadence.Chunked)
        val controller = controller(recognizer = chunked).apply { chunkedSilenceAllowance = 1.seconds }
        controller.start(languageTag = "en")
        runCurrent()
        chunked.emit(event = SpeechEvent.Partial(text = "Add tasks"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 2_500)
        assertEquals(
            expected = 0,
            actual = chunked.stopCount,
        )

        chunked.emit(event = SpeechEvent.Partial(text = "Add tasks today"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 2_999)
        assertEquals(
            expected = 0,
            actual = chunked.stopCount,
        )
        advanceTimeBy(delayTimeMillis = 2)
        assertEquals(
            expected = 1,
            actual = chunked.stopCount,
        )
    }

    @Test
    fun givenChunkedAllowance_whenSilentLevelArrives_thenClosesImmediately() = runTest {
        val chunked = FakeSpeechRecognizer(partialCadence = SpeechPartialCadence.Chunked)
        val controller = controller(recognizer = chunked)
        controller.start(languageTag = "en")
        runCurrent()
        chunked.emit(event = SpeechEvent.Partial(text = "Add tasks"))
        runCurrent()
        advanceTimeBy(delayTimeMillis = 2_001)
        assertEquals(
            expected = 0,
            actual = chunked.stopCount,
        )

        chunked.emit(event = SpeechEvent.Level(value = 0.03f))
        runCurrent()
        assertEquals(
            expected = 1,
            actual = chunked.stopCount,
        )
    }
}
