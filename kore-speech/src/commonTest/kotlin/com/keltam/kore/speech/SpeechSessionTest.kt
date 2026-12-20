package com.keltam.kore.speech

import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SpeechSessionTest {
    @Test
    fun givenFakeRecognizer_whenConfiguringCapabilities_thenExposesRequestedValues() {
        val defaults = FakeSpeechRecognizer()
        assertFalse(actual = defaults.endsWithUtterance)
        assertFalse(actual = defaults.replaysOverlap)
        assertEquals(
            expected = SpeechPartialCadence.Live,
            actual = defaults.partialCadence,
        )

        val configured = FakeSpeechRecognizer(
            endsWithUtterance = true,
            replaysOverlap = true,
            partialCadence = SpeechPartialCadence.Chunked,
        )
        assertTrue(actual = configured.endsWithUtterance)
        assertTrue(actual = configured.replaysOverlap)
        assertEquals(
            expected = SpeechPartialCadence.Chunked,
            actual = configured.partialCadence,
        )
    }

    @Test
    fun givenRepeatedPartial_whenEndingWithoutText_thenEmitsNoSpeechOnce() {
        val events = mutableListOf<SpeechEvent>()
        var finished = 0
        val session = SpeechSession(
            emit = { events += it },
            onFinished = { finished++ },
        )

        session.partial(text = " Hello ")
        session.partial(text = "Hello")
        session.fail(error = SpeechError.NoSpeech)
        session.final(text = "late")
        session.cancel()

        assertEquals(
            expected = listOf(SpeechEvent.Partial(text = "Hello"), SpeechEvent.Failure(error = SpeechError.NoSpeech)),
            actual = events,
        )
        assertEquals(
            expected = 1,
            actual = finished,
        )
    }

    @Test
    fun givenCancelledSession_whenLateEventsArrive_thenDiscardsEvents() {
        val events = mutableListOf<SpeechEvent>()
        var finished = 0
        val session = SpeechSession(
            emit = { events += it },
            onFinished = { finished++ },
        )

        session.cancel()
        session.partial(text = "late")
        session.end()

        assertEquals(
            expected = emptyList(),
            actual = events,
        )
        assertEquals(
            expected = 1,
            actual = finished,
        )
    }

    @Test
    fun givenValidBcp47Tags_whenValidating_thenAcceptsSyntax() {
        val tags = listOf(
            "es-PE",
            "zh-Hant-TW",
            "en-US-u-ca-gregory",
            "sr-Latn",
            "es-419",
            "de-1901",
            "sl-rozaj-biske",
            "zh-cmn-Hans-CN",
            "en-a-foo-b-bar-x-a",
            "x-kore-1",
            "I-KLINGON",
        )

        tags.forEach(action = ::requireLanguageTag)
    }

    @Test
    fun givenInvalidBcp47Tags_whenListening_thenRejectsTags() {
        val tags =
            listOf("", "en-u", "x", "en-x", "en-u-x-foo", "e-US", "en_US", "en--US", "en-US-Latn", "en-abcd12345")

        for (tag in tags) {
            assertFailsWith<IllegalArgumentException>(message = "Tag '$tag'") { requireLanguageTag(languageTag = tag) }
        }
    }

    @Test
    fun givenPausedTurn_whenResumingInAnotherLanguage_thenReceivesFullTag() = runTest {
        val fake = FakeSpeechRecognizer()
        val voice = VoiceModeController(
            speechRecognizer = fake,
            scope = backgroundScope,
            onUpdate = {},
        )

        voice.start(languageTag = "es")
        runCurrent()
        voice.pause()
        voice.resume(languageTag = "zh-Hant-TW")
        runCurrent()

        assertEquals(
            expected = listOf("es", "zh-Hant-TW"),
            actual = fake.languageTags,
        )
    }

    @Test
    fun givenOtherLanguage_whenEndingWithSpanishConnector_thenUsesBaseTimeout() {
        val silence = VoiceSilence()
        assertEquals(
            expected = 2.seconds,
            actual = silence.after(
                text = "via",
                languageTag = "en-GB",
            ),
        )
        assertEquals(
            expected = 3.5.seconds,
            actual = silence.after(
                text = "y",
                languageTag = "ES-MX",
            ),
        )
        assertEquals(
            expected = 2.seconds,
            actual = silence.after(
                text = "y",
                languageTag = "en-GB",
            ),
        )
    }

    @Test
    fun givenUnresponsiveEngine_whenFinalTimesOut_thenDiscardsPartialAndReportsRetry() = runTest {
        val fake = FakeSpeechRecognizer()
        val updates = mutableListOf<VoiceModeUpdate>()
        val voice = VoiceModeController(
            speechRecognizer = fake,
            scope = backgroundScope,
            onUpdate = { updates += it },
            finalTimeout = 1.seconds,
        )
        voice.start(languageTag = "en")
        runCurrent()
        fake.emit(event = SpeechEvent.Listening)
        fake.emit(event = SpeechEvent.Partial(text = "Hello"))
        runCurrent()

        val oldCallback = fake.captureCallback()
        advanceTimeBy(delayTimeMillis = 3_000)
        runCurrent()

        assertEquals(
            expected = SpeechError.FinalTimeout,
            actual = updates.last().retryError,
        )
        assertEquals(
            expected = "",
            actual = voice.state.heard,
        )
        assertEquals(
            expected = VoiceModePhase.Listening,
            actual = voice.state.phase,
        )

        advanceTimeBy(delayTimeMillis = VoiceModeController.RelistenDelay.inWholeMilliseconds)
        runCurrent()
        assertEquals(
            expected = 2,
            actual = fake.listenCount,
        )

        val updateCount = updates.size
        oldCallback(SpeechEvent.Final(text = "Late"))
        runCurrent()

        assertEquals(
            expected = updateCount,
            actual = updates.size,
        )
        assertEquals(
            expected = emptyList(),
            actual = updates.mapNotNull { it.utterance },
        )
        assertEquals(
            expected = 1,
            actual = fake.stopCount,
        )
    }
}
