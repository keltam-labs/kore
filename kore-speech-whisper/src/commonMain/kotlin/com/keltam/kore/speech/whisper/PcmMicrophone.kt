package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.VoiceActivityDetector
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

/**
 * El microfono del dispositivo: PCM de 16 bits con signo, little endian, a 16 kHz y mono, leido en bloques de
 * 100 ms ([CHUNK_BYTES]). [WhisperAudio] lo convierte a lo que pide Whisper. Sus fallos son las excepciones de
 * `SpeechFailures.kt`.
 */
internal interface PcmMicrophone {
    /** Quien lee el microfono, de a uno: una sesion nueva espera a que la anterior lo suelte. */
    val lock: Mutex

    /** Si el dispositivo tiene una entrada de audio. No abre el microfono. */
    fun isAvailable(): Boolean

    /** Abre el microfono y empieza a grabar. */
    suspend fun open(): PcmAudioStream

    companion object {
        /** Cuanto audio se lee de una vez: 100 ms (16 000 muestras/s x 2 bytes x 0,1 s). */
        const val CHUNK_BYTES = 3_200

        /**
         * Cuanto silencio digital (solo ceros) se tolera al empezar antes de decir que el microfono no entrega
         * sonido ([MicrophoneSilentException]). Es largo a proposito: la primera vez, mientras macOS muestra su
         * dialogo de permiso, la linea tambien entrega ceros.
         */
        const val SILENCE_LIMIT_MS = 10_000L

        /** Los ms de audio que hay en [bytes] bytes. */
        fun durationMs(bytes: Long): Long = bytes * 1_000 / (WhisperAudio.SAMPLE_RATE * 2L)
    }
}

/** El microfono abierto ([PcmMicrophone.open]). */
internal interface PcmAudioStream {
    /**
     * Espera el siguiente bloque y lo deja en [buffer]. Devuelve cuantos bytes dejo, o -1 si el microfono ya no
     * entrega nada. Suspende: no bloquea a quien llama.
     */
    suspend fun read(buffer: ByteArray): Int

    /** Deja de grabar y suelta el microfono. Admite cierres repetidos y puede interrumpir un [read] pendiente. */
    suspend fun close()
}

/** Limita la espera de un bloque si el micrófono deja de entregar audio. */
internal suspend fun PcmAudioStream.readWithTimeout(buffer: ByteArray): Int =
    withTimeoutOrNull(timeMillis = PcmMicrophone.SILENCE_LIMIT_MS) { read(buffer = buffer) }
        ?: throw MicrophoneSilentException()

/** Aplica el umbral de Whisper y evita que el silencio digital alimente el detector. */
internal class WhisperVoiceActivity {
    private val detector = VoiceActivityDetector(
        minLevel = WhisperAudio.VOICE_LEVEL,
        ratio = 2f,
    )

    fun isVoice(
        buffer: ByteArray,
        size: Int,
        level: Float,
    ): Boolean = !SilenceWatch.isDigitalSilence(
        buffer = buffer,
        length = size,
    ) && detector.isVoice(level = level)
}

/**
 * Vigila si el microfono entrega solo silencio digital al empezar ([PcmMicrophone.SILENCE_LIMIT_MS]): en cuanto
 * llega una muestra distinta de cero deja de vigilar.
 */
internal class SilenceWatch(
    private val limitMs: Long = PcmMicrophone.SILENCE_LIMIT_MS,
) {
    private var silentBytes = 0L
    private var heardSignal = false

    /**
     * Cuenta [length] bytes de [buffer]. Devuelve true si ya se paso el limite sin oir nada (sin
     * permiso del sistema, o el microfono silenciado o sin volumen).
     */
    fun isSilentTooLong(
        buffer: ByteArray,
        length: Int,
    ): Boolean {
        if (heardSignal) {
            return false
        }
        if (!isDigitalSilence(
                buffer = buffer,
                length = length,
            )
        ) {
            heardSignal = true
            return false
        }
        silentBytes += length
        return PcmMicrophone.durationMs(bytes = silentBytes) >= limitMs
    }

    companion object {
        /** Si los primeros [length] bytes de [buffer] son todos cero. */
        fun isDigitalSilence(
            buffer: ByteArray,
            length: Int,
        ): Boolean {
            for (i in 0 until minOf(
                a = length,
                b = buffer.size,
            )) {
                if (buffer[i] != 0.toByte()) {
                    return false
                }
            }
            return true
        }
    }
}
