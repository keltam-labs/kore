package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechAudio
import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.SpeechEvent
import com.keltam.kore.speech.WakeWordMatch
import com.keltam.kore.speech.WakeWordMatcher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class WhisperWakeWordAudioTest {
    @Test
    fun givenWaitingConsumer_whenActivationAndBufferedClipsArriveTogether_thenKeepsActivation() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { samples ->
            if (samples.max() < 0.3f) "Oye Luma, abre la lista" else "ruido"
        }
        val listening = startListening(engine, microphone)
        runCurrent()

        // Los 19,8 s siguientes llegan antes de que el consumidor pueda reanudarse.
        microphone.utterance(8_000)
        repeat(22) { microphone.utterance(12_000) }
        microphone.blocks.close()

        val event = assertIs<SpeechEvent.Final>(listening.await().last())
        assertEquals("Oye Luma, abre la lista", event.text)
        assertEquals(activationAudioWithPreRoll(), event.audio)
        assertEquals(1, engine.transcriptions)
        assertTrue(microphone.closed)
        assertFalse(microphone.lock.isLocked)
    }

    @Test
    fun givenWaitingConsumer_whenPhraseAlonePrecedesPendingAudio_thenExcludesPhraseFromBudget() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { samples ->
            if (samples.max() < 0.3f) "Oye Luma" else "abre"
        }
        val listening = startListening(engine, microphone)
        runCurrent()

        microphone.utterance(8_000)
        repeat(22) { microphone.utterance(12_000) }
        microphone.blocks.close()

        val event = assertIs<SpeechEvent.Final>(listening.await().last())
        assertEquals("Oye Luma" + " abre".repeat(22), event.text)
        assertEquals(23, engine.transcriptions)
        assertTrue(microphone.closed)
        assertFalse(microphone.lock.isLocked)
    }

    @Test
    fun givenBlockedActivation_whenThreeCommandClipsArrive_thenKeepsTheirTextAndAudioInOrder() = runTest {
        val microphone = TestMicrophone()
        val release = CompletableDeferred<Unit>()
        val engine = TestEngine {
            when ((it.max() * 32_768).toInt()) {
                8_000 -> {
                    release.await()
                    "Oye Luma"
                }
                9_000 -> "abre"
                10_000 -> "la lista"
                11_000 -> "de tareas"
                else -> error("Tramo inesperado")
            }
        }
        val listening = startListening(engine, microphone)
        microphone.utterance(8_000)
        runCurrent()
        for (amplitude in listOf(9_000, 10_000, 11_000)) microphone.utterance(amplitude)
        microphone.blocks.close()
        runCurrent()
        assertEquals(1, engine.transcriptions)
        release.complete(Unit)

        val event = assertIs<SpeechEvent.Final>(listening.await().last())
        assertEquals("Oye Luma abre la lista de tareas", event.text)
        val pcm = activationAudioWithPreRoll().toShortArray() + commandPcm(9_000) + commandPcm(10_000) + commandPcm(11_000)
        assertEquals(SpeechAudio(pcm, 16_000), event.audio)
    }

    @Test
    fun givenSlowPreparation_whenPhraseAloneOverflowsTheQueue_thenDeliversOnlyTheNewCommand() = runTest {
        val microphone = TestMicrophone()
        val ready = CompletableDeferred<Unit>()
        val engine = TestEngine { samples ->
            when ((samples.max() * 32_768).toInt()) {
                8_000 -> "Oye Luma"
                13_000 -> "cierra la lista"
                else -> error("Se transcribió audio anterior al descarte")
            }
        }.apply { prepareModel = { ready.await() } }
        val listening = startListening(engine, microphone)
        microphone.utterance(8_000)
        runCurrent()
        assertEquals(1, engine.preparations)

        microphone.utterance(9_000)
        repeat(21) { microphone.utterance(11_000) }
        microphone.utterance(12_000)
        runCurrent()
        assertEquals(0, engine.transcriptions)
        ready.complete(Unit)
        runCurrent()
        assertEquals(1, engine.transcriptions)
        assertFalse(listening.isCompleted)

        microphone.utterance(13_000)
        microphone.blocks.close()

        val events = listening.await()
        assertEquals("Oye Luma", events.filterIsInstance<SpeechEvent.Partial>().single().text)
        val final = assertIs<SpeechEvent.Final>(events.last())
        assertEquals("Oye Luma cierra la lista", final.text)
        val pcm = activationAudioWithPreRoll().toShortArray() + commandPcm(13_000)
        assertEquals(SpeechAudio(pcm, 16_000), final.audio)
        assertEquals(2, engine.transcriptions)
        assertTrue(microphone.closed)
        assertFalse(microphone.lock.isLocked)
    }

    @Test
    fun givenActivationWithCommand_whenPendingAudioIsLost_thenDeliversTheOriginalCommand() = runTest {
        val microphone = TestMicrophone()
        val release = CompletableDeferred<Unit>()
        val engine = TestEngine {
            release.await()
            "Oye Luma, abre"
        }
        val listening = startListening(engine, microphone)
        microphone.utterance(8_000)
        runCurrent()
        repeat(23) { microphone.utterance(12_000) }
        runCurrent()
        assertFalse(listening.isCompleted)
        release.complete(Unit)

        val events = listening.await()
        val final = assertIs<SpeechEvent.Final>(events.last())
        assertEquals("Oye Luma, abre", final.text)
        assertEquals(activationAudioWithPreRoll(), final.audio)
        assertEquals(1, engine.transcriptions)
        assertTrue(events.none { it is SpeechEvent.Partial })
        assertFalse(microphone.lock.isLocked)
    }

    @Test
    fun givenOverflowDuringVoice_whenVoiceCrossesTheClipLimit_thenIgnoresTheSuffixUntilSilence() = runTest {
        val microphone = TestMicrophone()
        val release = CompletableDeferred<Unit>()
        val engine = TestEngine { samples ->
            release.await()
            when ((samples.max() * 32_768).toInt()) {
                8_000 -> "Oye Luma"
                13_000 -> "cierra la lista"
                else -> "sufijo"
            }
        }
        val listening = startListening(engine, microphone)
        microphone.utterance(8_000)
        repeat(23) { microphone.utterance(11_000) }
        repeat(89) { microphone.feed(12_000) }
        runCurrent()
        release.complete(Unit)
        runCurrent()

        repeat(10) { microphone.feed(12_000) }
        // El detector también considera sin voz el primer bloque fuerte después de la pausa.
        repeat(3) { microphone.feed(1) }
        microphone.utterance(12_000)
        runCurrent()
        assertEquals(1, engine.transcriptions)
        microphone.utterance(13_000)
        microphone.blocks.close()

        val final = assertIs<SpeechEvent.Final>(listening.await().last())
        assertEquals("Oye Luma cierra la lista", final.text)
        assertEquals(SpeechAudio(activationAudioWithPreRoll().toShortArray() + commandPcm(13_000), 16_000), final.audio)
    }

    @Test
    fun givenBlockedRead_whenCommandConsumerOverflows_thenClosesBeforeWaitingForRecording() = runTest {
        val reading = CompletableDeferred<Unit>()
        val unblock = CompletableDeferred<Unit>()
        val microphone = TestMicrophone().apply {
            onEndOfInput = {
                reading.complete(Unit)
                withContext(NonCancellable) { unblock.await() }
            }
            onClose = { unblock.complete(Unit) }
        }
        val engine = TestEngine { samples ->
            if (samples.max() < 0.3f) "Oye Luma" else {
                reading.await()
                throw CommandAudioOverflowException()
            }
        }
        val listening = startListening(engine, microphone)
        try {
            microphone.utterance(8_000)
            runCurrent()
            microphone.utterance(12_000)
            microphone.blocks.close()
            runCurrent()

            assertTrue(reading.isCompleted)
            assertTrue(microphone.closed)
            assertFalse(microphone.lock.isLocked)
            val failure = assertIs<SpeechEvent.Failure>(listening.await().last())
            assertIs<CommandAudioOverflowException>(assertIs<SpeechError.Failed>(failure.error).cause)
        } finally {
            unblock.complete(Unit)
            listening.cancelAndJoin()
        }
    }

    @Test
    fun givenBlockedPreparation_whenAnotherEngineTranscribesAClip_thenItGetsTheTurnImmediately() = runTest {
        val nativeLock = Mutex()
        val ready = CompletableDeferred<Unit>()
        val first = TestEngine(nativeLock) { "primero" }.apply { prepareModel = { ready.await() } }
        val second = TestEngine(nativeLock) { "segundo" }
        val recording = async { first.transcribe(floatArrayOf(1f), "es", prompt = "") }
        try {
            runCurrent()
            assertEquals(1, first.preparations)
            val clip = async { second.transcribeClip(floatArrayOf(1f), "es") }
            runCurrent()
            assertTrue(clip.isCompleted)
            assertEquals("segundo", clip.await())
            advanceTimeBy(11_000)
            assertFalse(recording.isCompleted)
        } finally {
            ready.complete(Unit)
        }
        assertEquals("primero", recording.await())
    }

    @Test
    fun givenNonCancellableInference_whenQueueOverflows_thenFailsAndReopensBeforeInferenceReturns() = runTest {
        withBlockedPreviousInference { microphone, engine, release, next ->
            microphone.blocks.close()
            release.complete(Unit)
            runCurrent()
            assertEquals(3, engine.transcriptions)
            assertEquals("Oye Luma", assertIs<SpeechEvent.Final>(next.await().last()).text)
        }
    }

    @Test
    fun givenActiveDictationInference_whenActivationWaitsTenSeconds_thenOnlyActivationTimesOut() = runTest {
        val release = CompletableDeferred<Unit>()
        val engine = TestEngine {
            release.await()
            "texto"
        }
        val dictation = async { engine.transcribe(floatArrayOf(1f), "es", prompt = "") }
        runCurrent()
        try {
            assertFailsWith<WhisperException> { engine.transcribeClip(floatArrayOf(1f), "es") }
            assertEquals(10_000L, testScheduler.currentTime)
            assertEquals(1, engine.transcriptions)
            assertFalse(dictation.isCompleted)
        } finally {
            release.complete(Unit)
        }
        assertEquals("texto", dictation.await())
    }

    @Test
    fun givenBlockedModelLoad_whenActivationIsCancelled_thenReleasesMicrophoneBeforeLoadFinishes() = runTest {
        val microphone = TestMicrophone()
        val release = CompletableDeferred<Unit>()
        var loading = false
        val model = SharedModel(backgroundScope) { report ->
            report(ModelPreparation.Loading(downloaded = true))
            // La llamada nativa no vuelve hasta que termina de cargar el modelo.
            withContext(NonCancellable) {
                loading = true
                release.await()
                loading = false
            }
        }
        val engine = TestEngine { error("Inferencia inesperada") }.apply {
            prepareModel = { model.get {} }
        }
        val listening = startListening(engine, microphone)
        try {
            microphone.utterance(8_000)
            runCurrent()
            assertTrue(loading)
            assertTrue(microphone.lock.isLocked)

            listening.cancel()
            runCurrent()

            assertTrue(listening.isCompleted)
            assertTrue(microphone.closed)
            assertFalse(microphone.lock.isLocked)
            assertTrue(loading)
            assertEquals(0, engine.transcriptions)
        } finally {
            release.complete(Unit)
        }
        runCurrent()
        assertFalse(loading)
        model.get { error("El modelo ya debía estar listo") }
    }

    @Test
    fun givenBusyInferenceQueue_whenPreparingAndTranscribing_thenOnlyRecordingWaitsBeyondTenSeconds() = runTest {
        val nativeLock = Mutex(locked = true)
        val engine = TestEngine(nativeLock) { "texto" }
        val preparing = async { engine.prepare {} }
        val recording = async { engine.transcribe(floatArrayOf(1f), "es", prompt = "") }

        advanceTimeBy(11_000)
        assertTrue(preparing.isCompleted)
        preparing.await()
        assertFalse(recording.isCompleted)
        assertEquals(0, engine.transcriptions)

        nativeLock.unlock()
        assertEquals("texto", recording.await())
    }

    @Test
    fun givenBlockedInference_whenAnotherEngineWaitsToInfer_thenReleasesMicrophoneAtTenSeconds() = runTest {
        val nativeLock = Mutex()
        val release = CompletableDeferred<Unit>()
        val first = TestEngine(nativeLock) {
            release.await()
            "texto"
        }
        val second = TestEngine(nativeLock) { error("Inferencia inesperada") }
        val microphone = TestMicrophone()
        val dictation = async { first.transcribe(floatArrayOf(1f), "es", prompt = "") }
        runCurrent()
        try {
            assertEquals(1, first.transcriptions)
            val listening = startListening(second, microphone)
            microphone.utterance(8_000)
            runCurrent()
            assertEquals(1, second.preparations)
            repeat(100) {
                microphone.feed(1)
                advanceTimeBy(100)
            }
            assertFalse(listening.isCompleted)
            assertTrue(microphone.lock.isLocked)
            runCurrent()

            assertTrue(listening.isCompleted)
            val failure = assertIs<SpeechEvent.Failure>(listening.await().last())
            assertIs<WhisperException>(assertIs<SpeechError.Failed>(failure.error).cause)
            assertTrue(microphone.closed)
            assertFalse(microphone.lock.isLocked)
            assertEquals(0, second.transcriptions)
            assertFalse(dictation.isCompleted)
            assertTrue(nativeLock.isLocked)
        } finally {
            release.complete(Unit)
        }
        assertEquals("texto", dictation.await())
    }

    @Test
    fun givenBlockedPreviousInference_whenRecreatingWrapper_thenFailsAndReleasesMicrophoneAtTenSeconds() = runTest {
        withBlockedPreviousInference { microphone, engine, release, next ->
            // Desborda también la cola de la candidata y mantiene activas las lecturas hasta el plazo.
            repeat(23) { microphone.utterance(12_000) }
            repeat(100) {
                microphone.feed(12_000)
                advanceTimeBy(100)
            }
            assertFalse(next.isCompleted)
            assertFalse(microphone.closed)
            runCurrent()

            assertTrue(next.isCompleted)
            val failure = assertIs<SpeechEvent.Failure>(next.await().last())
            assertIs<WhisperException>(assertIs<SpeechError.Failed>(failure.error).cause)
            assertTrue(microphone.closed)
            assertFalse(microphone.lock.isLocked)
            assertEquals(2, engine.transcriptions)

            release.complete(Unit)
            runCurrent()
            assertEquals(2, engine.transcriptions)
        }
    }

    /** Abre una segunda escucha mientras la inferencia de la orden sigue bloqueada tras el desborde. */
    private suspend fun TestScope.withBlockedPreviousInference(
        checkSession: suspend (TestMicrophone, TestEngine, CompletableDeferred<Unit>, Deferred<List<SpeechEvent>>) -> Unit,
    ) {
        val microphone = TestMicrophone()
        val release = CompletableDeferred<Unit>()
        val engine = TestEngine { samples ->
            if (samples.max() < 0.3f) "Oye Luma"
            else withContext(NonCancellable) {
                release.await()
                "resultado tardío"
            }
        }
        val speech = WhisperSpeechRecognizer(
            engine, microphone, prompt = "", dispatcher = StandardTestDispatcher(testScheduler),
        )
        val listening = async { speech.wakeWordRecognizer().listen(phrase, "es").toList() }
        try {
            microphone.feed(1)
            microphone.utterance(8_000)
            runCurrent()
            microphone.utterance(12_000)
            runCurrent()
            assertEquals(2, engine.transcriptions)
            repeat(23) { microphone.utterance(12_000) }
            runCurrent()

            assertTrue(listening.isCompleted)
            val failure = assertIs<SpeechEvent.Failure>(listening.await().last())
            assertIs<CommandAudioOverflowException>(assertIs<SpeechError.Failed>(failure.error).cause)
            assertTrue(microphone.closed)
            assertFalse(microphone.lock.isLocked)

            microphone.opened = false
            microphone.closed = false
            val next = async { speech.wakeWordRecognizer().listen(phrase, "es").toList() }
            try {
                microphone.feed(1)
                microphone.utterance(8_000)
                runCurrent()
                assertTrue(microphone.opened)
                assertTrue(microphone.lock.isLocked)
                assertEquals(2, engine.transcriptions)

                checkSession(microphone, engine, release, next)
            } finally {
                next.cancelAndJoin()
            }
        } finally {
            release.complete(Unit)
            listening.cancelAndJoin()
        }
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
}
