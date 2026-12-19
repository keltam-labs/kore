package com.keltam.kore.speech.whisper

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.get
import kotlinx.cinterop.pointed
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import platform.AVFAudio.AVAudioConverter
import platform.AVFAudio.AVAudioConverterInputStatus_HaveData
import platform.AVFAudio.AVAudioConverterInputStatus_NoDataNow
import platform.AVFAudio.AVAudioFormat
import platform.AVFAudio.AVAudioPCMBuffer
import platform.AVFAudio.AVAudioPCMFormatInt16
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.inputAvailable

/**
 * El microfono con `AVAudioEngine`: el formato de entrada depende del dispositivo (normalmente 48 kHz en `float`),
 * asi que cada buffer se convierte a 16 kHz, mono y PCM de 16 bits con un `AVAudioConverter`. Los bloques llegan
 * en el hilo de audio; [PcmAudioStream.read] los junta en bloques de 100 ms. El permiso lo pide la pantalla antes; si
 * falta, [open] falla con [MicrophoneDeniedException].
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
internal class IosPcmMicrophone : PcmMicrophone {
    override val lock: Mutex = Mutex()

    override fun isAvailable(): Boolean = AVAudioSession.sharedInstance().inputAvailable

    override suspend fun open(): PcmAudioStream = withContext(context = Dispatchers.Main.immediate) {
        if (!IosMicrophonePermission.isGranted()) {
            throw MicrophoneDeniedException()
        }
        val stream = Stream(audio = MicrophoneAudio())
        try {
            stream.start()?.let { throw it }
            stream
        } catch (error: Exception) {
            stream.close()
            throw error
        }
    }

    private class Stream(
        private val audio: MicrophoneAudio,
    ) : PcmAudioStream {
        /** Audio convertido del hilo de captura, con un límite de espera en memoria. */
        private val chunks = Channel<ByteArray>(capacity = 64)

        /** Lo que quedo del ultimo trozo sin leer. Solo desde quien lee. */
        private var pending: ByteArray? = null
        private var pendingOffset = 0

        private var isClosed = false

        /** Solo desde el hilo de audio. */
        private var converter: Pcm16Converter? = null

        fun start(): Throwable? = audio.start { buffer ->
            val active = converter ?: Pcm16Converter(inputFormat = buffer.format).also { converter = it }
            active.convert(input = buffer)?.let { bytes -> chunks.trySend(element = bytes) }
        }

        override suspend fun read(buffer: ByteArray): Int {
            var filled = 0
            while (filled < buffer.size) {
                val chunk = pending ?: chunks.receiveCatching().getOrNull() ?: break
                val count = minOf(
                    a = buffer.size - filled,
                    b = chunk.size - pendingOffset,
                )
                chunk.copyInto(
                    destination = buffer,
                    destinationOffset = filled,
                    startIndex = pendingOffset,
                    endIndex = pendingOffset + count,
                )
                filled += count
                pendingOffset += count
                if (pendingOffset == chunk.size) {
                    pending = null
                    pendingOffset = 0
                } else {
                    pending = chunk
                }
            }
            return if (filled == 0) -1 else filled
        }

        override suspend fun close() {
            if (isClosed) {
                return
            }
            isClosed = true
            try {
                withContext(context = Dispatchers.Main.immediate) { audio.release() }
            } finally {
                chunks.cancel()
            }
        }
    }

    /** Convierte buffers de [inputFormat] a 16 kHz, mono y PCM de 16 bits. Es de un solo hilo: el de audio. */
    private class Pcm16Converter(
        inputFormat: AVAudioFormat,
    ) {
        private val outputFormat = AVAudioFormat(
            commonFormat = AVAudioPCMFormatInt16,
            sampleRate = WhisperAudio.SAMPLE_RATE.toDouble(),
            channels = 1u,
            interleaved = true,
        )
        private val converter = AVAudioConverter(
            fromFormat = inputFormat,
            toFormat = outputFormat,
        )
        private val sampleRatio = outputFormat.sampleRate / inputFormat.sampleRate

        /** [input] como PCM little endian, o null si no salio audio. */
        fun convert(input: AVAudioPCMBuffer): ByteArray? {
            val capacity = (input.frameLength.toDouble() * sampleRatio).toUInt() + EXTRA_FRAMES
            val output = AVAudioPCMBuffer(
                pCMFormat = outputFormat,
                frameCapacity = capacity,
            )
            var supplied = false
            converter.convertToBuffer(
                outputBuffer = output,
                error = null,
            ) { _, status ->
                if (supplied) {
                    status?.pointed?.value = AVAudioConverterInputStatus_NoDataNow
                    null
                } else {
                    supplied = true
                    status?.pointed?.value = AVAudioConverterInputStatus_HaveData
                    input
                }
            }
            val frames = output.frameLength.toInt()
            val samples = output.int16ChannelData?.get(index = 0) ?: return null
            if (frames == 0) {
                return null
            }
            val bytes = ByteArray(size = frames * 2)
            for (frame in 0 until frames) {
                val sample = samples[frame].toInt()
                bytes[2 * frame] = sample.toByte()
                bytes[2 * frame + 1] = (sample shr 8).toByte()
            }
            return bytes
        }

        private companion object {
            /** Margen del buffer de salida: el conversor puede soltar lo que guardo de la pasada anterior. */
            const val EXTRA_FRAMES: UInt = 64u
        }
    }
}
