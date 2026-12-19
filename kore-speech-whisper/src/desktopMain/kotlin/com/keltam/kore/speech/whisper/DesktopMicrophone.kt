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
 * El microfono del equipo con `javax.sound.sampled`: PCM de 16 kHz, mono, 16 bits con signo, little endian. La linea
 * bloquea: se abre, se lee y se cierra en `Dispatchers.IO`. En macOS el permiso lo pide el sistema al abrirla.
 */
internal object DesktopMicrophone : PcmMicrophone {
    val format: AudioFormat = AudioFormat(WhisperAudio.SAMPLE_RATE.toFloat(), 16, 1, true, false)

    private val lineInfo = DataLine.Info(TargetDataLine::class.java, format)

    /** Las sesiones se turnan para usar el micrófono. */
    override val lock: Mutex = Mutex()

    /**
     * Si hay un microfono conectado: la entrada con el formato que se graba y, ademas, un dispositivo de
     * captura de verdad. `isLineSupported` solo no alcanza: lo responde el mezclador por defecto del sistema
     * ([VIRTUAL_CAPTURE_MIXERS]), que puede quedar aunque no haya ningun microfono.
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

    /** Los mezcladores que graban (dan una `TargetDataLine`): en macOS, «Default Audio Device» y cada microfono. */
    private fun captureMixerNames(): List<String> = AudioSystem.getMixerInfo().mapNotNull { info ->
        info.name.takeIf { AudioSystem.getMixer(info).isLineSupported(anyCaptureLine) }
    }

    private val anyCaptureLine = Line.Info(TargetDataLine::class.java)

    /**
     * Si entre [captureMixers] hay un dispositivo que no es solo el de por defecto del sistema. Comprobado en macOS: con
     * el microfono del equipo, «Default Audio Device» y «Micrófono de MacBook Pro».
     */
    internal fun hasCaptureDevice(captureMixers: List<String>): Boolean =
        captureMixers.any { name -> name !in VIRTUAL_CAPTURE_MIXERS }

    /**
     * Los mezcladores que el sistema arma sobre el dispositivo por defecto: Windows (DirectSound, en ingles y en espanol)
     * y macOS. Con otro nombre (otro idioma de Windows) cuenta como dispositivo.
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

    /** Lo que significa [error] al abrir la entrada. */
    fun failure(error: Exception): Exception = when (error) {
        // El sistema le nego el microfono a la app.
        is SecurityException -> MicrophoneDeniedException(cause = error)
        // Otra app tiene la entrada de audio: es pasajero.
        is LineUnavailableException -> MicrophoneBusyException(cause = error)
        // No hay una entrada de audio con el formato que se graba (16 kHz, mono, 16 bits).
        is IllegalArgumentException -> NoMicrophoneException(cause = error)
        else -> error
    }

    private class Stream(
        private val line: TargetDataLine,
    ) : PcmAudioStream {
        override suspend fun read(buffer: ByteArray): Int = withContext(context = Dispatchers.IO) {
            // Leer solo el bloque disponible permite cancelar aunque el dispositivo deje de entregar audio.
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
