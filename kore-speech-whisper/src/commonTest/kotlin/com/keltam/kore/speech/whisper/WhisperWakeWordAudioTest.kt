package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechAudio
import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.SpeechEvent
import com.keltam.kore.speech.WakeWordMatch
import com.keltam.kore.speech.WakeWordMatcher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class WhisperWakeWordAudioTest {
    @Test
    fun givenWaitingConsumer_whenActivationAndBufferedClipsArriveTogether_thenKeepsActivation() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { samples ->
            if (samples.max() < 0.3f) "Oye Luma, abre la lista" else "ruido"
        }
        val listening = startListening(
            engine = engine,
            microphone = microphone,
        )
        runCurrent()

        // Los 19,8 s siguientes llegan antes de que el consumidor pueda reanudarse.
        microphone.utterance(amplitude = 8_000)
        repeat(times = 22) { microphone.utterance(amplitude = 12_000) }
        microphone.blocks.close()

        val event = assertIs<SpeechEvent.Final>(value = listening.await().last())
        assertEquals(
            expected = "Oye Luma, abre la lista",
            actual = event.text,
        )
        assertEquals(
            expected = activationAudioWithPreRoll(),
            actual = event.audio,
        )
        assertEquals(
            expected = 1,
            actual = engine.transcriptions,
        )
        assertTrue(actual = microphone.closed)
        assertFalse(actual = microphone.lock.isLocked)
    }

    @Test
    fun givenWaitingConsumer_whenPhraseAlonePrecedesPendingAudio_thenExcludesPhraseFromBudget() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { samples ->
            if (samples.max() < 0.3f) "Oye Luma" else "abre"
        }
        val listening = startListening(
            engine = engine,
            microphone = microphone,
        )
        runCurrent()

        microphone.utterance(amplitude = 8_000)
        repeat(times = 22) { microphone.utterance(amplitude = 12_000) }
        microphone.blocks.close()

        val event = assertIs<SpeechEvent.Final>(value = listening.await().last())
        assertEquals(
            expected = "Oye Luma" + " abre".repeat(n = 22),
            actual = event.text,
        )
        assertEquals(
            expected = 23,
            actual = engine.transcriptions,
        )
        assertTrue(actual = microphone.closed)
        assertFalse(actual = microphone.lock.isLocked)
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
                else -> error(message = "Tramo inesperado")
            }
        }
        val listening = startListening(
            engine = engine,
            microphone = microphone,
        )
        microphone.utterance(amplitude = 8_000)
        runCurrent()
        for (amplitude in listOf(9_000, 10_000, 11_000)) microphone.utterance(amplitude = amplitude)
        microphone.blocks.close()
        runCurrent()
        assertEquals(
            expected = 1,
            actual = engine.transcriptions,
        )
        release.complete(value = Unit)

        val event = assertIs<SpeechEvent.Final>(value = listening.await().last())
        assertEquals(
            expected = "Oye Luma abre la lista de tareas",
            actual = event.text,
        )
        val pcm =
            activationAudioWithPreRoll().toShortArray() + commandPcm(
                amplitude = 9_000,
            ) + commandPcm(amplitude = 10_000) +
                commandPcm(amplitude = 11_000)
        assertEquals(
            expected = SpeechAudio(
                samples = pcm,
                sampleRate = 16_000,
            ),
            actual = event.audio,
        )
    }

    @Test
    fun givenSlowPreparation_whenPhraseAloneOverflowsTheQueue_thenDeliversOnlyTheNewCommand() = runTest {
        val microphone = TestMicrophone()
        val ready = CompletableDeferred<Unit>()
        val engine = TestEngine { samples ->
            when ((samples.max() * 32_768).toInt()) {
                8_000 -> "Oye Luma"
                13_000 -> "cierra la lista"
                else -> error(message = "Se transcribió audio anterior al descarte")
            }
        }.apply { prepareModel = { ready.await() } }
        val listening = startListening(
            engine = engine,
            microphone = microphone,
        )
        microphone.utterance(amplitude = 8_000)
        runCurrent()
        assertEquals(
            expected = 1,
            actual = engine.preparations,
        )

        microphone.utterance(amplitude = 9_000)
        repeat(times = 21) { microphone.utterance(amplitude = 11_000) }
        microphone.utterance(amplitude = 12_000)
        runCurrent()
        assertEquals(
            expected = 0,
            actual = engine.transcriptions,
        )
        ready.complete(value = Unit)
        runCurrent()
        assertEquals(
            expected = 1,
            actual = engine.transcriptions,
        )
        assertFalse(actual = listening.isCompleted)

        microphone.utterance(amplitude = 13_000)
        microphone.blocks.close()

        val events = listening.await()
        assertEquals(
            expected = "Oye Luma",
            actual = events.filterIsInstance<SpeechEvent.Partial>().single().text,
        )
        val final = assertIs<SpeechEvent.Final>(value = events.last())
        assertEquals(
            expected = "Oye Luma cierra la lista",
            actual = final.text,
        )
        val pcm = activationAudioWithPreRoll().toShortArray() + commandPcm(amplitude = 13_000)
        assertEquals(
            expected = SpeechAudio(
                samples = pcm,
                sampleRate = 16_000,
            ),
            actual = final.audio,
        )
        assertEquals(
            expected = 2,
            actual = engine.transcriptions,
        )
        assertTrue(actual = microphone.closed)
        assertFalse(actual = microphone.lock.isLocked)
    }

    @Test
    fun givenActivationWithCommand_whenPendingAudioIsLost_thenDeliversTheOriginalCommand() = runTest {
        val microphone = TestMicrophone()
        val release = CompletableDeferred<Unit>()
        val engine = TestEngine {
            release.await()
            "Oye Luma, abre"
        }
        val listening = startListening(
            engine = engine,
            microphone = microphone,
        )
        microphone.utterance(amplitude = 8_000)
        runCurrent()
        repeat(times = 23) { microphone.utterance(amplitude = 12_000) }
        runCurrent()
        assertFalse(actual = listening.isCompleted)
        release.complete(value = Unit)

        val events = listening.await()
        val final = assertIs<SpeechEvent.Final>(value = events.last())
        assertEquals(
            expected = "Oye Luma, abre",
            actual = final.text,
        )
        assertEquals(
            expected = activationAudioWithPreRoll(),
            actual = final.audio,
        )
        assertEquals(
            expected = 1,
            actual = engine.transcriptions,
        )
        assertTrue(actual = events.none { it is SpeechEvent.Partial })
        assertFalse(actual = microphone.lock.isLocked)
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
        val listening = startListening(
            engine = engine,
            microphone = microphone,
        )
        microphone.utterance(amplitude = 8_000)
        repeat(times = 23) { microphone.utterance(amplitude = 11_000) }
        repeat(times = 89) { microphone.feed(amplitude = 12_000) }
        runCurrent()
        release.complete(value = Unit)
        runCurrent()

        repeat(times = 10) { microphone.feed(amplitude = 12_000) }
        // El detector también considera sin voz el primer bloque fuerte después de la pausa.
        repeat(times = 3) { microphone.feed(amplitude = 1) }
        microphone.utterance(amplitude = 12_000)
        runCurrent()
        assertEquals(
            expected = 1,
            actual = engine.transcriptions,
        )
        microphone.utterance(amplitude = 13_000)
        microphone.blocks.close()

        val final = assertIs<SpeechEvent.Final>(value = listening.await().last())
        assertEquals(
            expected = "Oye Luma cierra la lista",
            actual = final.text,
        )
        assertEquals(
            expected = SpeechAudio(
                samples =
                    activationAudioWithPreRoll().toShortArray() + commandPcm(amplitude = 13_000),
                sampleRate = 16_000,
            ),
            actual = final.audio,
        )
    }

    @Test
    fun givenBlockedRead_whenCommandConsumerOverflows_thenClosesBeforeWaitingForRecording() = runTest {
        val reading = CompletableDeferred<Unit>()
        val unblock = CompletableDeferred<Unit>()
        val microphone = TestMicrophone().apply {
            onEndOfInput = {
                reading.complete(value = Unit)
                withContext(context = NonCancellable) { unblock.await() }
            }
            onClose = { unblock.complete(value = Unit) }
        }
        val engine = TestEngine { samples ->
            if (samples.max() < 0.3f) {
                "Oye Luma"
            } else {
                reading.await()
                throw CommandAudioOverflowException()
            }
        }
        val listening = startListening(
            engine = engine,
            microphone = microphone,
        )
        try {
            microphone.utterance(amplitude = 8_000)
            runCurrent()
            microphone.utterance(amplitude = 12_000)
            microphone.blocks.close()
            runCurrent()

            assertTrue(actual = reading.isCompleted)
            assertTrue(actual = microphone.closed)
            assertFalse(actual = microphone.lock.isLocked)
            val failure = assertIs<SpeechEvent.Failure>(value = listening.await().last())
            assertIs<CommandAudioOverflowException>(value = assertIs<SpeechError.Failed>(value = failure.error).cause)
        } finally {
            unblock.complete(value = Unit)
            listening.cancelAndJoin()
        }
    }

    @Test
    fun givenBlockedModelLoad_whenActivationIsCancelled_thenReleasesMicrophoneBeforeLoadFinishes() = runTest {
        val microphone = TestMicrophone()
        val release = CompletableDeferred<Unit>()
        var loading = false
        val model = SharedModel(scope = backgroundScope) { report ->
            report(ModelPreparation.Loading(downloaded = true))
            // La llamada nativa no vuelve hasta que termina de cargar el modelo.
            withContext(context = NonCancellable) {
                loading = true
                release.await()
                loading = false
            }
        }
        val engine = TestEngine { error(message = "Inferencia inesperada") }.apply {
            prepareModel = { model.get {} }
        }
        val listening = startListening(
            engine = engine,
            microphone = microphone,
        )
        try {
            microphone.utterance(amplitude = 8_000)
            runCurrent()
            assertTrue(actual = loading)
            assertTrue(actual = microphone.lock.isLocked)

            listening.cancel()
            runCurrent()

            assertTrue(actual = listening.isCompleted)
            assertTrue(actual = microphone.closed)
            assertFalse(actual = microphone.lock.isLocked)
            assertTrue(actual = loading)
            assertEquals(
                expected = 0,
                actual = engine.transcriptions,
            )
        } finally {
            release.complete(value = Unit)
        }
        runCurrent()
        assertFalse(actual = loading)
        model.get { error(message = "El modelo ya debía estar listo") }
    }

    @Test
    fun givenNonCancellableInference_whenQueueOverflows_thenFailsAndReopensBeforeInferenceReturns() = runTest {
        val microphone = TestMicrophone()
        val release = CompletableDeferred<Unit>()
        var inferringCommand = false
        val engine = TestEngine { samples ->
            if (samples.max() < 0.3f) {
                "Oye Luma"
            } else {
                withContext(context = NonCancellable) {
                    inferringCommand = true
                    release.await()
                    inferringCommand = false
                    "resultado tardío"
                }
            }
        }
        val speech = WhisperSpeechRecognizer(
            engine = engine,
            microphone = microphone,
            prompt = "",
            dispatcher = StandardTestDispatcher(scheduler = testScheduler),
        )
        val listening = async {
            speech
                .wakeWordRecognizer()
                .listen(
                    wakeWord = phrase,
                    languageTag = "es",
                ).toList()
        }
        try {
            microphone.feed(amplitude = 1)
            microphone.utterance(amplitude = 8_000)
            runCurrent()
            microphone.utterance(amplitude = 12_000)
            runCurrent()
            assertEquals(
                expected = 2,
                actual = engine.transcriptions,
            )
            repeat(times = 23) { microphone.utterance(amplitude = 12_000) }
            runCurrent()

            assertTrue(actual = listening.isCompleted)
            val failure = assertIs<SpeechEvent.Failure>(value = listening.await().last())
            assertIs<CommandAudioOverflowException>(value = assertIs<SpeechError.Failed>(value = failure.error).cause)
            assertTrue(actual = microphone.closed)
            assertFalse(actual = microphone.lock.isLocked)

            microphone.opened = false
            microphone.closed = false
            val next = async {
                speech
                    .wakeWordRecognizer()
                    .listen(
                        wakeWord = phrase,
                        languageTag = "es",
                    ).toList()
            }
            try {
                microphone.feed(amplitude = 1)
                microphone.utterance(amplitude = 8_000)
                runCurrent()
                assertTrue(actual = microphone.opened)
                assertTrue(actual = microphone.lock.isLocked)
                assertTrue(actual = inferringCommand)

                microphone.blocks.close()
                release.complete(value = Unit)
                runCurrent()
                assertFalse(actual = inferringCommand)
                assertEquals(
                    expected = 3,
                    actual = engine.transcriptions,
                )
                assertEquals(
                    expected = "Oye Luma",
                    actual = assertIs<SpeechEvent.Final>(value = next.await().last()).text,
                )
            } finally {
                next.cancelAndJoin()
            }
        } finally {
            release.complete(value = Unit)
            listening.cancelAndJoin()
        }
    }

    @Test
    fun givenCommandStartingBeforeTheWindowEnds_whenItFinishesLater_thenDeliversIt() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { samples ->
            if (samples.max() < 0.3f) "Luma" else "Abre la lista"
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

        advanceTimeBy(delayTimeMillis = 2_800)
        repeat(times = 4) { microphone.feed(amplitude = 12_000) }
        runCurrent()
        advanceTimeBy(delayTimeMillis = 500)
        assertFalse(actual = listening.isCompleted)
        repeat(times = 5) { microphone.feed(amplitude = 0) }

        val event = listening.await().last() as SpeechEvent.Final
        assertEquals(
            expected = "Oye Luma Abre la lista",
            actual = event.text,
        )
        assertEquals(
            expected = WakeWordMatch(command = "Abre la lista"),
            actual = WakeWordMatcher(wakeWord = phrase).find(text = event.text),
        )
        val commandPcm = commandPcm(
            amplitude = 12_000,
            silence = 0,
        )
        assertEquals(
            expected = SpeechAudio(
                samples = activationAudioWithPreRoll().toShortArray() + commandPcm,
                sampleRate = 16_000,
            ),
            actual = event.audio,
        )
        assertEquals(
            expected = 2,
            actual = engine.transcriptions,
        )
        assertTrue(actual = microphone.closed)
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
        val listening = startListening(
            engine = engine,
            microphone = microphone,
        )
        microphone.utterance(amplitude = 8_000)
        runCurrent()
        microphone.utterance(amplitude = 10_000)
        runCurrent()
        advanceTimeBy(delayTimeMillis = 800)
        assertFalse(actual = listening.isCompleted)
        repeat(times = 4) { microphone.feed(amplitude = 12_000) }
        runCurrent()
        advanceTimeBy(delayTimeMillis = 400)
        assertFalse(actual = listening.isCompleted)
        repeat(times = 5) { microphone.feed(amplitude = 1) }
        microphone.blocks.close()

        val event = listening.await().last() as SpeechEvent.Final
        assertEquals(
            expected = "Oye Luma abre la lista de pendientes",
            actual = event.text,
        )
        val expected =
            activationAudioWithPreRoll().toShortArray() + commandPcm(amplitude = 10_000) +
                commandPcm(amplitude = 12_000)
        assertEquals(
            expected = SpeechAudio(
                samples = expected,
                sampleRate = 16_000,
            ),
            actual = event.audio,
        )
    }

    @Test
    fun givenBlockedFirstCommandInference_whenPendingAudioExceedsBudget_thenFailsAndReleasesMicrophone() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { samples ->
            if (samples.max() < 0.3f) "Oye Luma" else awaitCancellation()
        }
        val listening = startListening(
            engine = engine,
            microphone = microphone,
        )
        try {
            microphone.utterance(amplitude = 8_000)
            runCurrent()
            microphone.utterance(amplitude = 12_000)
            runCurrent()
            assertEquals(
                expected = 2,
                actual = engine.transcriptions,
            )

            // Cada tramo tiene nueve bloques de 100 ms. Con 22 hay 19,8 s en espera.
            repeat(times = 22) { microphone.utterance(amplitude = 12_000) }
            runCurrent()
            assertFalse(actual = listening.isCompleted)
            microphone.utterance(amplitude = 12_000)
            runCurrent()

            assertTrue(actual = listening.isCompleted)
            val failure = assertIs<SpeechEvent.Failure>(value = listening.await().last())
            assertIs<CommandAudioOverflowException>(value = assertIs<SpeechError.Failed>(value = failure.error).cause)
            assertEquals(
                expected = 2,
                actual = engine.transcriptions,
            )
            assertTrue(actual = microphone.closed)
            assertFalse(actual = microphone.lock.isLocked)
        } finally {
            listening.cancelAndJoin()
        }
    }

    @Test
    fun givenBlockedActivation_whenBufferedCommandAudioExceedsBudget_thenFailsAndReleasesMicrophone() = runTest {
        // El segundo tramo ya está completo al reconocer la activación.
        checkBufferedOverflow(
            microphone = TestMicrophone(),
            pendingLimit = 22,
            stillRecording = false,
        )
    }

    @Test
    fun givenBlockedActivation_whenClipInProgressExceedsBudgetAfterCompletion_thenFailsAndReleasesMicrophone() =
        runTest {
            checkBufferedOverflow(
                microphone = TestMicrophone(),
                pendingLimit = 22,
                stillRecording = true,
            )
        }

    @Test
    fun givenShortPendingClips_whenQueueExceeds32Clips_thenFailsAndReleasesMicrophone() = runTest {
        // Incluso 33 tramos de nueve bloques de 50 ms suman solo 14,85 s de PCM.
        val microphone = TestMicrophone(blockBytes = PcmMicrophone.CHUNK_BYTES / 2)
        checkBufferedOverflow(
            microphone = microphone,
            pendingLimit = 32,
            stillRecording = false,
        )
    }

    private suspend fun TestScope.checkBufferedOverflow(
        microphone: TestMicrophone,
        pendingLimit: Int,
        stillRecording: Boolean,
    ) {
        val releaseActivation = CompletableDeferred<Unit>()
        val engine = TestEngine { samples ->
            if (samples.max() >= 0.3f) {
                awaitCancellation()
            }
            releaseActivation.await()
            "Oye Luma"
        }
        val listening = startListening(
            engine = engine,
            microphone = microphone,
        )
        try {
            microphone.utterance(amplitude = 8_000)
            runCurrent()
            assertEquals(
                expected = 1,
                actual = engine.transcriptions,
            )

            // El primero pasa a inferencia y el segundo queda pendiente al cambiar de fase.
            microphone.utterance(amplitude = 12_000)
            repeat(times = 4) { microphone.feed(amplitude = 12_000) }
            if (!stillRecording) {
                repeat(times = 5) { microphone.feed(amplitude = 1) }
            }
            runCurrent()
            assertEquals(
                expected = 1,
                actual = engine.transcriptions,
            )
            releaseActivation.complete(value = Unit)
            runCurrent()
            assertEquals(
                expected = 2,
                actual = engine.transcriptions,
            )

            if (stillRecording) {
                repeat(times = 5) { microphone.feed(amplitude = 1) }
            }
            repeat(times = pendingLimit - 1) { microphone.utterance(amplitude = 12_000) }
            runCurrent()
            assertFalse(actual = listening.isCompleted)
            assertFalse(actual = microphone.closed)

            microphone.utterance(amplitude = 12_000)
            runCurrent()
            assertTrue(actual = listening.isCompleted)
            val failure = assertIs<SpeechEvent.Failure>(value = listening.await().last())
            assertIs<CommandAudioOverflowException>(value = assertIs<SpeechError.Failed>(value = failure.error).cause)
            assertEquals(
                expected = 2,
                actual = engine.transcriptions,
            )
            assertTrue(actual = microphone.closed)
            assertFalse(actual = microphone.lock.isLocked)
        } finally {
            listening.cancelAndJoin()
        }
    }

    @Test
    fun givenActivationWithoutFollowingVoice_whenWindowExpires_thenDeliversWithoutCommand() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { "Oye Luma" }
        val events = mutableListOf<SpeechEvent>()
        val listening =
            async {
                recognizer(
                    engine = engine,
                    microphone = microphone,
                ).listen(
                    wakeWord = phrase,
                    languageTag = "es",
                ).toList(destination = events)
            }
        microphone.feed(amplitude = 1)
        microphone.utterance(amplitude = 8_000)
        runCurrent()

        val audio = activationAudioWithPreRoll()
        val notice = SpeechEvent.Partial(
            text = "Oye Luma",
            audio = audio,
        )
        assertEquals(
            expected = listOf(element = notice),
            actual = events.filterIsInstance<SpeechEvent.Partial>(),
        )
        assertEquals(
            expected = notice,
            actual = events.last(),
        )
        assertFalse(actual = microphone.closed)

        advanceTimeBy(delayTimeMillis = 2_999)
        assertFalse(actual = listening.isCompleted)
        advanceTimeBy(delayTimeMillis = 1)
        runCurrent()

        assertTrue(actual = listening.isCompleted)
        val completed = listening.await()
        assertEquals(
            expected = listOf(
                notice,
                SpeechEvent.Final(
                    text = "Oye Luma",
                    audio = audio,
                ),
            ),
            actual = completed.takeLast(n = 2),
        )
        assertTrue(actual = microphone.closed)
    }
}
