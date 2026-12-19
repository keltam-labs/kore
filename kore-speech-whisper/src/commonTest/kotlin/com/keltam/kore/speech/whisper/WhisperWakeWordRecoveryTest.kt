package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.SpeechEvent
import com.keltam.kore.speech.SpeechUnavailableReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class WhisperWakeWordRecoveryTest {
    @Test
    fun givenMicrophoneFailureDuringPreparation_whenListening_thenReportsTheAudioError() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { error(message = "Inferencia inesperada") }.apply {
            prepareModel = { awaitCancellation() }
        }
        val listening =
            async {
                recognizer(
                    engine = engine,
                    microphone = microphone,
                ).listen(
                    wakeWord = phrase,
                    languageTag = "es",
                ).toList()
            }
        microphone.feed(amplitude = 1)
        microphone.utterance(amplitude = 8_000)
        runCurrent()
        assertEquals(
            expected = 1,
            actual = engine.preparations,
        )

        microphone.blocks.close(cause = MicrophoneBusyException())

        assertEquals(
            expected = SpeechEvent.Failure(error = SpeechError.Busy),
            actual = listening.await().last(),
        )
        assertTrue(actual = microphone.closed)
    }

    @Test
    fun givenModelPreparationFailure_whenListening_thenReportsTheModelError() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { error(message = "Inferencia inesperada") }.apply {
            prepareModel = { throw ModelNetworkException() }
        }
        microphone.feed(amplitude = 1)
        microphone.utterance(amplitude = 8_000)

        val events = recognizer(
            engine = engine,
            microphone = microphone,
        ).listen(
            wakeWord = phrase,
            languageTag = "es",
        ).toList()
        assertEquals(
            expected = SpeechEvent.Failure(error = SpeechError.NoNetwork),
            actual = events.last(),
        )
        assertEquals(
            expected = 0,
            actual = engine.transcriptions,
        )
        assertTrue(actual = microphone.closed)
    }

    @Test
    fun givenMicrophoneStopsSendingAudio_whenReading_thenReportsNoAudioAtTheSharedLimit() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { error(message = "Inferencia inesperada") }
        val listening =
            async {
                recognizer(
                    engine = engine,
                    microphone = microphone,
                ).listen(
                    wakeWord = phrase,
                    languageTag = "es",
                ).toList()
            }
        microphone.feed(amplitude = 1)
        runCurrent()

        advanceTimeBy(delayTimeMillis = PcmMicrophone.SILENCE_LIMIT_MS - 1)
        assertFalse(actual = listening.isCompleted)
        advanceTimeBy(delayTimeMillis = 1)
        runCurrent()

        assertTrue(actual = listening.isCompleted)
        assertEquals(
            expected = SpeechEvent.Failure(error = SpeechError.NoAudio),
            actual = listening.await().last(),
        )
        assertEquals(
            expected = 0,
            actual = engine.preparations,
        )
        assertTrue(actual = microphone.closed)
    }

    @Test
    fun givenFailedClip_whenAnotherClipContainsActivation_thenKeepsListening() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { samples ->
            if (samples.max() < 0.3f) {
                throw WhisperClipInferenceException(message = "Falló la inferencia")
            }
            "Oye Luma, abre la lista"
        }
        microphone.feed(amplitude = 1)
        microphone.utterance(amplitude = 8_000)
        microphone.utterance(amplitude = 12_000)
        microphone.blocks.close()

        val events = recognizer(
            engine = engine,
            microphone = microphone,
        ).listen(
            wakeWord = phrase,
            languageTag = "es",
        ).toList()
        assertTrue(actual = events.none { it is SpeechEvent.Failure })
        assertEquals(
            expected = "Oye Luma, abre la lista",
            actual = (events.last() as SpeechEvent.Final).text,
        )
        assertEquals(
            expected = 2,
            actual = engine.transcriptions,
        )
        assertEquals(
            expected = 1,
            actual = engine.preparations,
        )
    }

    @Test
    fun givenFatalFailureWithNativePrefix_whenTranscribing_thenDoesNotRetry() = runTest {
        val microphone = TestMicrophone()
        val failure = WhisperException(message = "ERROR: modelo no disponible")
        val engine = TestEngine { throw failure }
        microphone.feed(amplitude = 1)
        microphone.utterance(amplitude = 8_000)
        microphone.blocks.close()

        val events = recognizer(
            engine = engine,
            microphone = microphone,
        ).listen(
            wakeWord = phrase,
            languageTag = "es",
        ).toList()

        val error = assertIs<SpeechError.Failed>(value = assertIs<SpeechEvent.Failure>(value = events.last()).error)
        assertEquals(
            expected = failure.message,
            actual = assertIs<WhisperException>(value = error.cause).message,
        )
        assertEquals(
            expected = 1,
            actual = engine.transcriptions,
        )
    }

    @Test
    fun givenUnsupportedInference_whenListening_thenFailsWithoutWaitingForAnotherClip() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { throw WhisperUnsupportedException() }
        val listening = startListening(
            engine = engine,
            microphone = microphone,
        )
        microphone.utterance(amplitude = 8_000)
        runCurrent()

        assertTrue(actual = listening.isCompleted)
        assertEquals(
            expected = SpeechEvent.Failure(
                error = SpeechError.Unavailable(reason = SpeechUnavailableReason.PlatformNotSupported),
            ),
            actual = listening.await().last(),
        )
        assertTrue(actual = microphone.closed)
        assertFalse(actual = microphone.lock.isLocked)
    }

    @Test
    fun givenConsecutiveClipFailures_whenThirdClipFails_thenEndsEvenDuringTheCommandWindow() = runTest {
        val microphone = TestMicrophone()
        val failure = WhisperClipInferenceException(message = "Falló la inferencia")
        val writeFailure = WhisperWavWriteException(ioError = okio.IOException("No se pudo escribir"))
        val results = listOf(
            Result.failure(exception = writeFailure),
            Result.success(value = "Oye Luma"),
            Result.failure(exception = failure),
            Result.failure(exception = writeFailure),
            Result.failure(exception = failure),
        )
        var index = 0
        val engine = TestEngine { results[index++].getOrThrow() }
        val listening = startListening(
            engine = engine,
            microphone = microphone,
        )
        repeat(times = results.size - 1) {
            microphone.utterance(amplitude = 8_000)
            runCurrent()
            assertFalse(actual = listening.isCompleted)
        }

        microphone.utterance(amplitude = 8_000)
        runCurrent()

        assertTrue(actual = listening.isCompleted)
        val error =
            assertIs<SpeechError.Failed>(value = assertIs<SpeechEvent.Failure>(value = listening.await().last()).error)
        assertIs<WhisperClipInferenceException>(value = error.cause)
        assertEquals(
            expected = failure.message,
            actual = error.cause.message,
        )
        assertEquals(
            expected = results.size,
            actual = engine.transcriptions,
        )
        assertTrue(actual = microphone.closed)
        assertFalse(actual = microphone.lock.isLocked)
    }

    @Test
    fun givenCancelledInference_whenListening_thenPropagatesCancellation() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { throw CancellationException("Inferencia cancelada") }
        microphone.feed(amplitude = 1)
        microphone.utterance(amplitude = 8_000)

        assertFailsWith<CancellationException> {
            recognizer(
                engine = engine,
                microphone = microphone,
            ).listen(
                wakeWord = phrase,
                languageTag = "es",
            ).toList()
        }
        assertTrue(actual = microphone.closed)
        assertFalse(actual = microphone.lock.isLocked)
    }
}
