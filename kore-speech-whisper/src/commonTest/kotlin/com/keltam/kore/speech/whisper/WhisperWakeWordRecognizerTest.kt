package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.SpeechEvent
import com.keltam.kore.speech.WakeWord
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class WhisperWakeWordRecognizerTest {
    private val phrase = WakeWord("Oye", "Luma")

    @Test
    fun givenQuietInput_whenListening_thenDoesNotLoadTheModel() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { error("Inferencia inesperada") }
        val recognizer = WhisperWakeWordRecognizer(engine, microphone, { true }, StandardTestDispatcher(testScheduler))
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
        val recognizer = WhisperWakeWordRecognizer(engine, microphone, { true }, StandardTestDispatcher(testScheduler))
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
        assertEquals(SpeechEvent.Final("Oye Luma, abre la lista"), events.last())
        assertTrue(microphone.closed)
        assertFalse(microphone.lock.isLocked)
    }

    @Test
    fun givenMicrophoneInUse_whenStarting_thenWaitsForTheSharedLock() = runTest {
        val microphone = TestMicrophone()
        val engine = TestEngine { error("Inferencia inesperada") }
        val recognizer = WhisperWakeWordRecognizer(engine, microphone, { true }, StandardTestDispatcher(testScheduler))
        microphone.lock.lock()
        val listening = async { recognizer.listen(phrase, "es").toList() }
        runCurrent()
        assertFalse(microphone.opened)
        microphone.lock.unlock()
        microphone.blocks.close()

        assertEquals(SpeechEvent.Failure(SpeechError.NoSpeech), listening.await().last())
        assertTrue(microphone.closed)
    }

    private class TestEngine(private val result: suspend (FloatArray) -> String) : WhisperEngine {
        override val isSupported = true
        var preparations = 0

        override suspend fun prepare(onPreparing: (Float?) -> Unit) {
            preparations++
        }

        override suspend fun cancelPreparation() = Unit

        override suspend fun transcribe(samples: FloatArray, language: String, prompt: String): String {
            assertEquals("es", language)
            assertEquals("Oye Luma", prompt)
            return result(samples)
        }
    }

    private class TestMicrophone : PcmMicrophone {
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
                    val value = blocks.receiveCatching().getOrNull() ?: return -1
                    for (index in buffer.indices step 2) {
                        buffer[index] = value.toByte()
                        buffer[index + 1] = (value shr 8).toByte()
                    }
                    return buffer.size
                }

                override suspend fun close() {
                    closed = true
                }
            }
        }
    }
}
