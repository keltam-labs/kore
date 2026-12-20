package com.keltam.kore.speech.whisper

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.Line
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.TargetDataLine

/**
 * Captures signed little-endian 16-bit mono PCM at 16 kHz through `javax.sound.sampled`. Blocking open, read and
 * close operations run on `Dispatchers.IO`. macOS requests permission when the line opens.
 */
internal object DesktopMicrophone : PcmMicrophone {
    val format: AudioFormat = AudioFormat(WhisperAudio.SAMPLE_RATE.toFloat(), 16, 1, true, false)

    private val lineInfo = DataLine.Info(TargetDataLine::class.java, format)

    /** Sessions take turns using the microphone. */
    override val lock: Mutex = Mutex()

    /**
     * Requires both a compatible input format and a physical capture device. The default mixer
     * ([VIRTUAL_CAPTURE_MIXERS]) may report `isLineSupported` even with no microphone connected.
     */
    override fun isAvailable(): Boolean = checkCapture {
        AudioSystem.isLineSupported(lineInfo) && hasCaptureDevice(captureMixers = captureMixerNames())
    }

    internal fun checkCapture(probe: () -> Boolean): Boolean = try {
        probe()
    } catch (denied: SecurityException) {
        throw MicrophoneDeniedException(cause = denied)
    } catch (_: Exception) {
        false
    }

    /** Mixers providing a `TargetDataLine`. On macOS these include “Default Audio Device” and each microphone. */
    private fun captureMixerNames(): List<String> = AudioSystem.getMixerInfo().mapNotNull { info ->
        info.name.takeIf { AudioSystem.getMixer(info).isLineSupported(anyCaptureLine) }
    }

    private val anyCaptureLine = Line.Info(TargetDataLine::class.java)

    /**
     * Checks [captureMixers] for a device beyond the system default. Verified on macOS with “Default Audio Device”
     * and “Micrófono de MacBook Pro”.
     */
    internal fun hasCaptureDevice(captureMixers: List<String>): Boolean =
        captureMixers.any { name -> name !in VIRTUAL_CAPTURE_MIXERS }

    /**
     * Virtual default mixers on Windows (DirectSound in English and Spanish) and macOS. Other names, including other
     * Windows translations, count as devices.
     */
    private val VIRTUAL_CAPTURE_MIXERS = setOf(
        "Primary Sound Capture Driver",
        "Controlador primario de captura de sonido",
        "Default Audio Device",
    )

    override suspend fun open(): PcmAudioStream = withContext(context = Dispatchers.IO) {
        try {
            val line = AudioSystem.getLine(lineInfo) as TargetDataLine
            try {
                line.open(format, PcmMicrophone.CHUNK_BYTES * 4)
                line.start()
                Stream(line = line)
            } catch (error: Exception) {
                line.close()
                throw error
            }
        } catch (e: Exception) {
            throw failure(error = e)
        }
    }

    /** Interprets [error] when opening the input. */
    fun failure(error: Exception): Exception = when (error) {
        // The system denied microphone access.
        is SecurityException -> MicrophoneDeniedException(cause = error)
        // Another app temporarily holds the audio input.
        is LineUnavailableException -> MicrophoneBusyException(cause = error)
        // No audio input supports 16 kHz mono 16-bit recording.
        is IllegalArgumentException -> NoMicrophoneException(cause = error)
        else -> error
    }

    private class Stream(
        private val line: TargetDataLine,
    ) : PcmAudioStream {
        override suspend fun read(buffer: ByteArray): Int = withContext(context = Dispatchers.IO) {
            // Read only available data so cancellation works even if the device stops supplying audio.
            while (line.isOpen && line.available() < buffer.size) delay(timeMillis = 10)
            if (line.isOpen) line.read(buffer, 0, buffer.size) else -1
        }

        override suspend fun close() {
            withContext(context = Dispatchers.IO) {
                try {
                    line.stop()
                } finally {
                    line.close()
                }
            }
        }
    }
}
