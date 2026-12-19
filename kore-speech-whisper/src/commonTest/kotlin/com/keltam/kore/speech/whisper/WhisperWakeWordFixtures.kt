package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechAudio
import com.keltam.kore.speech.WakeWord
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlin.test.assertEquals

internal val phrase = WakeWord("Oye", "Luma")

internal fun commandPcm(amplitude: Short, silence: Short = 1): ShortArray =
    ShortArray(9 * 1_600) { if (it < 4 * 1_600) amplitude else silence }

internal fun activationAudioWithPreRoll(): SpeechAudio {
    val samples = ShortArray(10 * 1_600) { if (it in 1_600 until 5 * 1_600) 8_000 else 1 }
    return SpeechAudio(samples, 16_000)
}

internal fun TestScope.startListening(engine: TestEngine, microphone: TestMicrophone) =
    async { recognizer(engine, microphone).listen(phrase, "es").toList() }.also { microphone.feed(1) }

internal fun TestScope.recognizer(engine: TestEngine, microphone: TestMicrophone): WhisperWakeWordRecognizer =
    WhisperWakeWordRecognizer(engine, microphone, { true }, StandardTestDispatcher(testScheduler), testScheduler.timeSource)

internal class TestEngine(
    nativeLock: Mutex = Mutex(),
    private val result: suspend (FloatArray) -> String,
) : WhisperEngine(nativeLock) {
    override val isSupported = true
    private var ready = false
    var preparations = 0
    var transcriptions = 0
    var echoPrompt = false
    var prepareModel: suspend () -> Unit = {}

    override suspend fun prepare(onPreparing: (Float?) -> Unit) {
        if (ready) return
        preparations++
        prepareModel()
        ready = true
    }

    override suspend fun cancelPreparation() = Unit

    override suspend fun runInference(samples: FloatArray, language: String, prompt: String): String {
        assertEquals("es", language)
        transcriptions++
        return if (echoPrompt) prompt else result(samples)
    }
}

internal class TestMicrophone(private val blockBytes: Int = PcmMicrophone.CHUNK_BYTES) : PcmMicrophone {
    override val lock = Mutex()
    val blocks = Channel<Int>(Channel.UNLIMITED)
    var opened = false
    var closed = false
    var onEndOfInput: suspend () -> Unit = {}
    var onClose: () -> Unit = {}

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
                val value = block.getOrNull() ?: run {
                    onEndOfInput()
                    return -1
                }
                for (index in 0 until blockBytes step 2) {
                    buffer[index] = value.toByte()
                    buffer[index + 1] = (value shr 8).toByte()
                }
                return blockBytes
            }

            override suspend fun close() {
                closed = true
                onClose()
            }
        }
    }
}
