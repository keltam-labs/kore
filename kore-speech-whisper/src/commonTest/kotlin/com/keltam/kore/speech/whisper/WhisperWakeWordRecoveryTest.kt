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
        val engine = TestEngine { error("Inferencia inesperada") }.apply {
            prepareModel = { awaitCancellation() }
        }
        val listening = async { recognizer(engine, microphone).listen(phrase, "es").toList() }
        microphone.feed(1)
        microphone.utterance(8_000)
        runCurrent()
        assertEquals(1, engine.preparations)

        microphone.blocks.close(MicrophoneBusyException())

        assertEquals(SpeechEvent.Failure(SpeechError.Busy), listening.await().last())
        assertTrue(microphone.closed)
    }

    @Test
    fun givenModelPreparationFailure_whenListening_thenReportsTheModelError() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { error("Inferencia inesperada") }.apply {
            prepareModel = { throw ModelNetworkException() }
        }
        microphone.feed(1)
        microphone.utterance(8_000)

        val events = recognizer(engine, microphone).listen(phrase, "es").toList()
        assertEquals(SpeechEvent.Failure(SpeechError.NoNetwork), events.last())
        assertEquals(0, engine.transcriptions)
        assertTrue(microphone.closed)
    }

    @Test
    fun givenMicrophoneStopsSendingAudio_whenReading_thenReportsNoAudioAtTheSharedLimit() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { error("Inferencia inesperada") }
        val listening = async { recognizer(engine, microphone).listen(phrase, "es").toList() }
        microphone.feed(1)
        runCurrent()

        advanceTimeBy(PcmMicrophone.SILENCE_LIMIT_MS - 1)
        assertFalse(listening.isCompleted)
        advanceTimeBy(1)
        runCurrent()

        assertTrue(listening.isCompleted)
        assertEquals(SpeechEvent.Failure(SpeechError.NoAudio), listening.await().last())
        assertEquals(0, engine.preparations)
        assertTrue(microphone.closed)
    }

    @Test
    fun givenFailedClip_whenAnotherClipContainsActivation_thenKeepsListening() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { samples ->
            if (samples.max() < 0.3f) {
                throw WhisperClipInferenceException("Falló la inferencia")
            }
            "Oye Luma, abre la lista"
        }
        microphone.feed(1)
        microphone.utterance(8_000)
        microphone.utterance(12_000)
        microphone.blocks.close()

        val events = recognizer(engine, microphone).listen(phrase, "es").toList()
        assertTrue(events.none { it is SpeechEvent.Failure })
        assertEquals("Oye Luma, abre la lista", (events.last() as SpeechEvent.Final).text)
        assertEquals(2, engine.transcriptions)
        assertEquals(1, engine.preparations)
    }

    @Test
    fun givenFatalFailureWithNativePrefix_whenTranscribing_thenDoesNotRetry() = runTest {
        val microphone = TestMicrophone()
        val failure = WhisperException("ERROR: modelo no disponible")
        val engine = TestEngine { throw failure }
        microphone.feed(1)
        microphone.utterance(8_000)
        microphone.blocks.close()

        val events = recognizer(engine, microphone).listen(phrase, "es").toList()

        val error = assertIs<SpeechError.Failed>(assertIs<SpeechEvent.Failure>(events.last()).error)
        assertEquals(failure.message, assertIs<WhisperException>(error.cause).message)
        assertEquals(1, engine.transcriptions)
    }

    @Test
    fun givenUnsupportedInference_whenListening_thenFailsWithoutWaitingForAnotherClip() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { throw WhisperUnsupportedException() }
        val listening = startListening(engine, microphone)
        microphone.utterance(8_000)
        runCurrent()

        assertTrue(listening.isCompleted)
        assertEquals(
            SpeechEvent.Failure(SpeechError.Unavailable(SpeechUnavailableReason.PlatformNotSupported)),
            listening.await().last(),
        )
        assertTrue(microphone.closed)
        assertFalse(microphone.lock.isLocked)
    }

    @Test
    fun givenConsecutiveClipFailures_whenThirdClipFails_thenEndsEvenDuringTheCommandWindow() = runTest {
        val microphone = TestMicrophone()
        val failure = WhisperClipInferenceException("Falló la inferencia")
        val writeFailure = WhisperWavWriteException(okio.IOException("No se pudo escribir"))
        val results = listOf(
            Result.failure(writeFailure),
            Result.success("Oye Luma"),
            Result.failure(failure),
            Result.failure(writeFailure),
            Result.failure(failure),
        )
        var index = 0
        val engine = TestEngine { results[index++].getOrThrow() }
        val listening = startListening(engine, microphone)
        repeat(results.size - 1) {
            microphone.utterance(8_000)
            runCurrent()
            assertFalse(listening.isCompleted)
        }

        microphone.utterance(8_000)
        runCurrent()

        assertTrue(listening.isCompleted)
        val error = assertIs<SpeechError.Failed>(assertIs<SpeechEvent.Failure>(listening.await().last()).error)
        assertIs<WhisperClipInferenceException>(error.cause)
        assertEquals(failure.message, error.cause.message)
        assertEquals(results.size, engine.transcriptions)
        assertTrue(microphone.closed)
        assertFalse(microphone.lock.isLocked)
    }

    @Test
    fun givenCancelledInference_whenListening_thenPropagatesCancellation() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { throw CancellationException("Inferencia cancelada") }
        microphone.feed(1)
        microphone.utterance(8_000)

        assertFailsWith<CancellationException> { recognizer(engine, microphone).listen(phrase, "es").toList() }
        assertTrue(microphone.closed)
        assertFalse(microphone.lock.isLocked)
    }
}
