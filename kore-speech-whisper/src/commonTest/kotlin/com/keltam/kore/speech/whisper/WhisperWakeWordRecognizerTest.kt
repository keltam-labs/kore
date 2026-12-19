package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechAudio
import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.SpeechEvent
import com.keltam.kore.speech.SpeechUnavailableReason
import com.keltam.kore.speech.WakeWord
import com.keltam.kore.speech.WakeWordMatch
import com.keltam.kore.speech.WakeWordMatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class WhisperWakeWordRecognizerTest {
    private val phrase = WakeWord("Oye", "Luma")

    @Test
    fun givenQuietInput_whenListening_thenDoesNotLoadTheModel() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { error("Inferencia inesperada") }
        val recognizer = recognizer(engine, microphone)
        val listening = async { recognizer.listen(phrase, "es-PE").toList() }
        repeat(80) { microphone.feed(1) }
        runCurrent()

        assertEquals(0, engine.preparations)
        assertFalse(listening.isCompleted)
        listening.cancelAndJoin()
        assertTrue(microphone.closed)
        assertFalse(microphone.lock.isLocked)
    }

    @Test
    fun givenSlowInference_whenClipsAccumulate_thenDropsTheOldestAndKeepsOnlyTheActivation() = runTest {
        val microphone = TestMicrophone()
        val release = CompletableDeferred<Unit>()
        val transcribed = mutableListOf<Int>()
        val engine = TestEngine { samples ->
            val peak = (samples.max() * 32_768).toInt()
            transcribed += peak
            if (peak == 8_000) release.await()
            if (peak == 11_000) "Oye Luma, abre la lista" else "Hablamos de Luma ayer"
        }
        val recognizer = recognizer(engine, microphone)
        val listening = async { recognizer.listen(phrase, "es-PE").toList() }
        microphone.feed(1)
        microphone.utterance(8_000)
        runCurrent()

        microphone.utterance(9_000)
        microphone.utterance(10_000)
        microphone.utterance(11_000)
        runCurrent()
        assertEquals(listOf(8_000), transcribed)
        release.complete(Unit)

        val events = listening.await()
        assertEquals(listOf(8_000, 10_000, 11_000), transcribed)
        assertEquals(1, engine.preparations)
        assertTrue(events.none { it is SpeechEvent.Partial || it is SpeechEvent.Failure })
        assertEquals("Oye Luma, abre la lista", (events.last() as SpeechEvent.Final).text)
        assertTrue(microphone.closed)
        assertFalse(microphone.lock.isLocked)
    }

    @Test
    fun givenMicrophoneInUse_whenStarting_thenWaitsForTheSharedLock() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { error("Inferencia inesperada") }
        val recognizer = recognizer(engine, microphone)
        microphone.lock.lock()
        val listening = async { recognizer.listen(phrase, "es").toList() }
        runCurrent()
        assertFalse(microphone.opened)
        microphone.lock.unlock()
        microphone.blocks.close()

        assertEquals(SpeechEvent.Failure(SpeechError.NoSpeech), listening.await().last())
        assertTrue(microphone.closed)
    }

    @Test
    fun givenEngineEchoingItsPrompt_whenNoiseReachesInference_thenDoesNotActivate() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { error("Debe devolver la pista") }.apply {
            echoPrompt = true
        }
        microphone.feed(1)
        microphone.utterance(8_000)
        microphone.blocks.close()

        val events = recognizer(engine, microphone).listen(phrase, "es").toList()
        assertEquals(1, engine.transcriptions)
        assertEquals(SpeechEvent.Failure(SpeechError.NoSpeech), events.last())
    }

    @Test
    fun givenActivationWithCommand_whenContinuationFollowsAfterPause_thenDeliversFirstClipImmediately() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { samples ->
            if (samples.max() < 0.3f) "Oye Luma, abre" else "la lista"
        }
        val listening = startListening(engine, microphone)
        microphone.utterance(8_000)
        runCurrent()

        assertTrue(listening.isCompleted)
        val expected = activationAudioWithPreRoll()
        assertEquals(SpeechEvent.Final("Oye Luma, abre", expected), listening.await().last())

        advanceTimeBy(500)
        microphone.utterance(12_000)
        runCurrent()

        assertEquals(1, engine.transcriptions)
    }

    @Test
    fun givenCommandStartingBeforeTheWindowEnds_whenItFinishesLater_thenDeliversIt() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { samples ->
            if (samples.max() < 0.3f) "Luma" else "Abre la lista"
        }
        val listening = async { recognizer(engine, microphone).listen(phrase, "es").toList() }
        microphone.feed(1)
        microphone.utterance(8_000)
        runCurrent()

        advanceTimeBy(2_800)
        repeat(4) { microphone.feed(12_000) }
        runCurrent()
        advanceTimeBy(500)
        assertFalse(listening.isCompleted)
        repeat(5) { microphone.feed(0) }

        val event = listening.await().last() as SpeechEvent.Final
        assertEquals("Oye Luma Abre la lista", event.text)
        assertEquals(WakeWordMatch("Abre la lista"), WakeWordMatcher(phrase).find(event.text))
        val commandPcm = commandPcm(12_000, silence = 0)
        assertEquals(SpeechAudio(activationAudioWithPreRoll().toShortArray() + commandPcm, 16_000), event.audio)
        assertEquals(2, engine.transcriptions)
        assertTrue(microphone.closed)
    }

    @Test
    fun givenNoiseAfterActivation_whenSpeechFollows_thenIgnoresTheNoise() = runTest {
        val microphone = TestMicrophone()
        val results = listOf("Oye Luma", "[Música]", "Subtítulos realizados por la comunidad de Amara.org", "abre la lista")
        var index = 0
        val engine = TestEngine { results[index++] }
        val listening = startListening(engine, microphone)

        repeat(results.size) {
            microphone.utterance(8_000)
            runCurrent()
            assertFalse(listening.isCompleted)
        }
        microphone.blocks.close()

        assertEquals("Oye Luma abre la lista", (listening.await().last() as SpeechEvent.Final).text)
        assertEquals(results.size, engine.transcriptions)
    }

    @Test
    fun givenRepeatedActivation_whenStillWithoutCommand_thenRestartsTheWindowOnlyOnce() = runTest {
        val microphone = TestMicrophone()
        val listening = startListening(TestEngine { "Oye Luma" }, microphone)
        microphone.utterance(8_000)
        runCurrent()

        advanceTimeBy(2_000)
        microphone.utterance(8_000)
        runCurrent()
        advanceTimeBy(2_000)
        assertFalse(listening.isCompleted)
        microphone.utterance(8_000)
        runCurrent()
        assertFalse(listening.isCompleted)

        advanceTimeBy(1_000)
        runCurrent()
        assertTrue(listening.isCompleted)
        assertEquals("Oye Luma", (listening.await().last() as SpeechEvent.Final).text)
    }

    @Test
    fun givenRepeatedActivationWithCommand_whenListening_thenKeepsOnlyTheCommand() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { if (it.max() < 0.3f) "Oye Luma" else "Oye Luma, abre la lista" }
        val listening = startListening(engine, microphone)
        microphone.utterance(8_000)
        runCurrent()
        microphone.utterance(12_000)
        microphone.blocks.close()

        assertEquals("Oye Luma abre la lista", (listening.await().last() as SpeechEvent.Final).text)
    }

    @Test
    fun givenCommandInTwoClips_whenSecondStartsWithinThePause_thenJoinsBoth() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine {
            when ((it.max() * 32_768).toInt()) {
                8_000 -> "Oye Luma"
                10_000 -> "abre la lista"
                else -> "de pendientes"
            }
        }
        val listening = startListening(engine, microphone)
        microphone.utterance(8_000)
        runCurrent()
        microphone.utterance(10_000)
        runCurrent()
        advanceTimeBy(800)
        assertFalse(listening.isCompleted)
        repeat(4) { microphone.feed(12_000) }
        runCurrent()
        advanceTimeBy(400)
        assertFalse(listening.isCompleted)
        repeat(5) { microphone.feed(1) }
        microphone.blocks.close()

        val event = listening.await().last() as SpeechEvent.Final
        assertEquals("Oye Luma abre la lista de pendientes", event.text)
        val expected = activationAudioWithPreRoll().toShortArray() + commandPcm(10_000) + commandPcm(12_000)
        assertEquals(SpeechAudio(expected, 16_000), event.audio)
    }

    @Test
    fun givenBufferedClipStartingAtThePauseLimit_whenInferenceFinishes_thenIgnoresIt() = runTest {
        val microphone = TestMicrophone()
        val release = CompletableDeferred<Unit>()
        val engine = TestEngine {
            when ((it.max() * 32_768).toInt()) {
                8_000 -> "Oye Luma"
                10_000 -> {
                    release.await()
                    "abre la lista"
                }
                else -> "de pendientes"
            }
        }
        val listening = startListening(engine, microphone)
        microphone.utterance(8_000)
        runCurrent()
        microphone.utterance(10_000)
        runCurrent()

        advanceTimeBy(1_000)
        microphone.utterance(12_000)
        runCurrent()
        release.complete(Unit)
        runCurrent()

        assertTrue(listening.isCompleted)
        assertEquals("Oye Luma abre la lista", (listening.await().last() as SpeechEvent.Final).text)
        assertEquals(2, engine.transcriptions)
    }

    @Test
    fun givenCompleteActivation_whenNoiseIsAlreadyQueued_thenDeliversImmediately() = runTest {
        val microphone = TestMicrophone()
        val release = CompletableDeferred<Unit>()
        val engine = TestEngine {
            if (it.max() < 0.3f) {
                release.await()
                "Oye Luma, abre la lista"
            } else {
                "ruido que parece voz"
            }
        }
        val listening = startListening(engine, microphone)
        microphone.utterance(8_000)
        runCurrent()

        advanceTimeBy(600)
        microphone.utterance(12_000)
        runCurrent()
        release.complete(Unit)
        runCurrent()

        assertTrue(listening.isCompleted)
        assertEquals("Oye Luma, abre la lista", (listening.await().last() as SpeechEvent.Final).text)
        assertEquals(1, engine.transcriptions)
        assertTrue(microphone.closed)
    }

    @Test
    fun givenBlockedFirstCommandInference_whenPendingAudioExceedsBudget_thenFailsAndReleasesMicrophone() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { samples ->
            if (samples.max() < 0.3f) "Oye Luma" else awaitCancellation()
        }
        val listening = startListening(engine, microphone)
        try {
            microphone.utterance(8_000)
            runCurrent()
            microphone.utterance(12_000)
            runCurrent()
            assertEquals(2, engine.transcriptions)

            // Cada tramo tiene nueve bloques de 100 ms. Con 22 hay 19,8 s en espera.
            repeat(22) { microphone.utterance(12_000) }
            runCurrent()
            assertFalse(listening.isCompleted)
            microphone.utterance(12_000)
            runCurrent()

            assertTrue(listening.isCompleted)
            val failure = assertIs<SpeechEvent.Failure>(listening.await().last())
            assertIs<CommandAudioOverflowException>(assertIs<SpeechError.Failed>(failure.error).cause)
            assertEquals(2, engine.transcriptions)
            assertTrue(microphone.closed)
            assertFalse(microphone.lock.isLocked)
        } finally {
            listening.cancelAndJoin()
        }
    }

    @Test
    fun givenBlockedActivation_whenBufferedCommandAudioExceedsBudget_thenFailsAndReleasesMicrophone() = runTest {
        // El segundo tramo ya está completo al reconocer la activación.
        checkBufferedOverflow(TestMicrophone(), pendingLimit = 22, stillRecording = false)
    }

    @Test
    fun givenBlockedActivation_whenClipInProgressExceedsBudgetAfterCompletion_thenFailsAndReleasesMicrophone() = runTest {
        checkBufferedOverflow(TestMicrophone(), pendingLimit = 22, stillRecording = true)
    }

    @Test
    fun givenShortPendingClips_whenQueueExceeds32Clips_thenFailsAndReleasesMicrophone() = runTest {
        // Incluso 33 tramos de nueve bloques de 50 ms suman solo 14,85 s de PCM.
        val microphone = TestMicrophone(blockBytes = PcmMicrophone.CHUNK_BYTES / 2)
        checkBufferedOverflow(microphone, pendingLimit = 32, stillRecording = false)
    }

    private suspend fun TestScope.checkBufferedOverflow(
        microphone: TestMicrophone,
        pendingLimit: Int,
        stillRecording: Boolean,
    ) {
        val releaseActivation = CompletableDeferred<Unit>()
        val engine = TestEngine { samples ->
            if (samples.max() >= 0.3f) awaitCancellation()
            releaseActivation.await()
            "Oye Luma"
        }
        val listening = startListening(engine, microphone)
        try {
            microphone.utterance(8_000)
            runCurrent()
            assertEquals(1, engine.transcriptions)

            // El primero pasa a inferencia y el segundo queda pendiente al cambiar de fase.
            microphone.utterance(12_000)
            repeat(4) { microphone.feed(12_000) }
            if (!stillRecording) repeat(5) { microphone.feed(1) }
            runCurrent()
            assertEquals(1, engine.transcriptions)
            releaseActivation.complete(Unit)
            runCurrent()
            assertEquals(2, engine.transcriptions)

            if (stillRecording) repeat(5) { microphone.feed(1) }
            repeat(pendingLimit - 1) { microphone.utterance(12_000) }
            runCurrent()
            assertFalse(listening.isCompleted)
            assertFalse(microphone.closed)

            microphone.utterance(12_000)
            runCurrent()
            assertTrue(listening.isCompleted)
            val failure = assertIs<SpeechEvent.Failure>(listening.await().last())
            assertIs<CommandAudioOverflowException>(assertIs<SpeechError.Failed>(failure.error).cause)
            assertEquals(2, engine.transcriptions)
            assertTrue(microphone.closed)
            assertFalse(microphone.lock.isLocked)
        } finally {
            listening.cancelAndJoin()
        }
    }

    @Test
    fun givenSlowCommandInference_whenThreeMoreClipsAccumulate_thenKeepsEveryPart() = runTest {
        val microphone = TestMicrophone()
        val release = CompletableDeferred<Unit>()
        val engine = TestEngine {
            when ((it.max() * 32_768).toInt()) {
                8_000 -> "Oye Luma"
                9_000 -> {
                    release.await()
                    "abre"
                }
                10_000 -> "la lista"
                11_000 -> "de tareas"
                else -> "pendientes"
            }
        }
        val listening = startListening(engine, microphone)
        microphone.utterance(8_000)
        runCurrent()
        microphone.utterance(9_000)
        runCurrent()

        for (amplitude in listOf(10_000, 11_000, 12_000)) {
            advanceTimeBy(600)
            microphone.utterance(amplitude)
            runCurrent()
        }
        advanceTimeBy(1_000)
        release.complete(Unit)
        runCurrent()

        assertTrue(listening.isCompleted)
        assertEquals("Oye Luma abre la lista de tareas pendientes", (listening.await().last() as SpeechEvent.Final).text)
        assertEquals(5, engine.transcriptions)
    }

    @Test
    fun givenRepeatedActivationDuringCommand_whenItIncludesAnotherCommand_thenReplacesThePreviousOne() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine {
            when ((it.max() * 32_768).toInt()) {
                8_000 -> "Oye Luma"
                10_000 -> "Oye Luma, abre la lista"
                else -> "Oye Luma, cierra la lista"
            }
        }
        val listening = startListening(engine, microphone)
        microphone.utterance(8_000)
        runCurrent()
        microphone.utterance(10_000)
        runCurrent()
        advanceTimeBy(800)
        microphone.utterance(12_000)
        microphone.blocks.close()

        val event = listening.await().last() as SpeechEvent.Final
        assertEquals("Oye Luma cierra la lista", event.text)
        assertEquals(SpeechAudio(activationAudioWithPreRoll().toShortArray() + commandPcm(12_000), 16_000), event.audio)
        assertEquals(3, engine.transcriptions)
    }

    @Test
    fun givenClipCrossingTheCommandLimit_whenItStartedInTime_thenKeepsTheWholeClip() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine {
            when ((it.max() * 32_768).toInt()) {
                8_000 -> "Oye Luma"
                12_000 -> "hasta el final"
                else -> "parte"
            }
        }
        val listening = startListening(engine, microphone)
        microphone.utterance(8_000)
        runCurrent()

        advanceTimeBy(2_800)
        microphone.utterance(10_000)
        runCurrent()
        repeat(10) {
            advanceTimeBy(900)
            microphone.utterance(10_000)
            runCurrent()
            assertFalse(listening.isCompleted)
        }
        advanceTimeBy(900)
        repeat(4) { microphone.feed(12_000) }
        runCurrent()
        advanceTimeBy(300)
        repeat(4) { microphone.feed(12_000) }
        runCurrent()
        assertFalse(listening.isCompleted)
        repeat(5) { microphone.feed(1) }
        runCurrent()

        assertTrue(listening.isCompleted)
        val event = listening.await().last() as SpeechEvent.Final
        assertEquals("parte ".repeat(11) + "hasta el final", WakeWordMatcher(phrase).find(event.text)?.command)
        assertEquals(13, engine.transcriptions)
    }

    @Test
    fun givenContinuousCommandClips_whenAnotherStartsAtTheLimit_thenDeliversWithoutIt() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { if (it.max() < 0.3f) "Oye Luma" else "parte" }
        val listening = startListening(engine, microphone)
        microphone.utterance(8_000)
        runCurrent()
        microphone.utterance(10_000)
        runCurrent()

        repeat(11) {
            advanceTimeBy(900)
            microphone.utterance(10_000)
            runCurrent()
            assertFalse(listening.isCompleted)
        }
        advanceTimeBy(100)
        repeat(4) { microphone.feed(12_000) }
        runCurrent()

        assertTrue(listening.isCompleted)
        val event = listening.await().last() as SpeechEvent.Final
        assertEquals(List(12) { "parte" }.joinToString(" "), WakeWordMatcher(phrase).find(event.text)?.command)
        assertEquals(13, engine.transcriptions)
    }

    @Test
    fun givenActivationWithoutFollowingVoice_whenWindowExpires_thenDeliversWithoutCommand() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { "Oye Luma" }
        val events = mutableListOf<SpeechEvent>()
        val listening = async { recognizer(engine, microphone).listen(phrase, "es").toList(events) }
        microphone.feed(1)
        microphone.utterance(8_000)
        runCurrent()

        val audio = activationAudioWithPreRoll()
        val notice = SpeechEvent.Partial("Oye Luma", audio)
        assertEquals(listOf(notice), events.filterIsInstance<SpeechEvent.Partial>())
        assertEquals(notice, events.last())
        assertFalse(microphone.closed)

        advanceTimeBy(2_999)
        assertFalse(listening.isCompleted)
        advanceTimeBy(1)
        runCurrent()

        assertTrue(listening.isCompleted)
        val completed = listening.await()
        assertEquals(listOf(notice, SpeechEvent.Final("Oye Luma", audio)), completed.takeLast(2))
        assertTrue(microphone.closed)
    }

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
            if (samples.max() < 0.3f) throw WhisperClipInferenceException("Falló la inferencia")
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
        assertEquals(failure.message, error.cause?.message)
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

    @Test
    fun givenQuietVoiceAfterDigitalSilence_whenListening_thenUsesWhisperThreshold() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { "Oye Luma, abre la lista" }
        repeat(5) { microphone.feed(0) }
        microphone.feed(1)
        microphone.utterance(500)
        microphone.blocks.close()

        val events = recognizer(engine, microphone).listen(phrase, "es").toList()
        assertEquals("Oye Luma, abre la lista", (events.last() as SpeechEvent.Final).text)
        assertEquals(1, engine.transcriptions)
    }

    @Test
    fun givenDigitalSilenceThenSteadyBackground_whenListening_thenCalibratesOnTheBackground() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { error("Inferencia inesperada") }
        repeat(5) { microphone.feed(0) }
        repeat(10) { microphone.feed(1_000) }
        microphone.blocks.close()

        val events = recognizer(engine, microphone).listen(phrase, "es").toList()
        assertEquals(SpeechEvent.Failure(SpeechError.NoSpeech), events.last())
        assertEquals(0, engine.preparations)
    }

    private fun commandPcm(amplitude: Short, silence: Short = 1): ShortArray =
        ShortArray(9 * 1_600) { if (it < 4 * 1_600) amplitude else silence }

    private fun activationAudioWithPreRoll(): SpeechAudio {
        val samples = ShortArray(10 * 1_600) { if (it in 1_600 until 5 * 1_600) 8_000 else 1 }
        return SpeechAudio(samples, 16_000)
    }

    private fun TestScope.startListening(engine: TestEngine, microphone: TestMicrophone) =
        async { recognizer(engine, microphone).listen(phrase, "es").toList() }.also { microphone.feed(1) }

    private fun TestScope.recognizer(engine: TestEngine, microphone: TestMicrophone): WhisperWakeWordRecognizer =
        WhisperWakeWordRecognizer(engine, microphone, { true }, StandardTestDispatcher(testScheduler), testScheduler.timeSource)

    private class TestEngine(private val result: suspend (FloatArray) -> String) : WhisperEngine {
        override val isSupported = true
        var preparations = 0
        var transcriptions = 0
        var echoPrompt = false
        var prepareModel: suspend () -> Unit = {}

        override suspend fun prepare(onPreparing: (Float?) -> Unit) {
            preparations++
            prepareModel()
        }

        override suspend fun cancelPreparation() = Unit

        override suspend fun transcribe(samples: FloatArray, language: String, prompt: String): String {
            assertEquals("es", language)
            transcriptions++
            return if (echoPrompt) prompt else result(samples)
        }
    }

    private class TestMicrophone(private val blockBytes: Int = PcmMicrophone.CHUNK_BYTES) : PcmMicrophone {
        override val lock = Mutex()
        val blocks = Channel<Int>(Channel.UNLIMITED)
        var opened = false
        var closed = false

        fun feed(amplitude: Int) {
            check(blocks.trySend(amplitude).isSuccess)
        }

        fun utterance(amplitude: Int) {
            repeat(4) { feed(amplitude) }
            repeat(5) { feed(1) }
        }

        override fun isAvailable() = true

        override suspend fun open(): PcmAudioStream {
            opened = true
            return object : PcmAudioStream {
                override suspend fun read(buffer: ByteArray): Int {
                    val block = blocks.receiveCatching()
                    block.exceptionOrNull()?.let { throw it }
                    val value = block.getOrNull() ?: return -1
                    for (index in 0 until blockBytes step 2) {
                        buffer[index] = value.toByte()
                        buffer[index + 1] = (value shr 8).toByte()
                    }
                    return blockBytes
                }

                override suspend fun close() {
                    closed = true
                }
            }
        }
    }
}
