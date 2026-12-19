package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechEvent
import kotlinx.coroutines.CancellationException

/**
 * Acumula PCM en ventanas de hasta 30 segundos. Las ventanas completas se fijan y los
 * parciales incluyen todo el texto de la sesión. Solo se transcriben ventanas con voz.
 * [append], [update] y [finish] comparten el contexto serializado de la sesión.
 */
internal class LiveTranscription(
    private val windowSamples: Int = WhisperAudio.WINDOW_SAMPLES,
    private val pauseCutSamples: Int = WhisperAudio.PAUSE_CUT_SAMPLES,
) {
    /** Las ventanas llenas que falta transcribir para fijar su texto, en orden. */
    private val closed = ArrayDeque<Window>()

    /** La ventana en curso. */
    private var window = Window(capacity = windowSamples)

    /** El texto de las ventanas ya cerradas. */
    private val fixed = mutableListOf<String>()

    private var lastAudio: FloatArray? = null

    /** El texto de la ventana en curso, de la ultima pasada. */
    private var current = ""

    /** Todo lo transcrito hasta ahora. */
    val text: String
        get() = (fixed + current)
            .map(
                transform = String::trim,
            ).filter(predicate = String::isNotEmpty)
            .joinToString(separator = " ")

    /** Suma [samples] a la ventana en curso; [hasVoice] dice si el bloque trae voz, segun quien lee el microfono. */
    fun append(
        samples: FloatArray,
        hasVoice: Boolean,
    ) {
        if (!hasVoice && window.size >= pauseCutSamples) {
            close()
        }
        var offset = 0
        while (offset < samples.size) {
            offset += window.add(
                source = samples,
                offset = offset,
                voice = hasVoice,
            )
            if (window.isFull) {
                close()
            }
        }
    }

    /**
     * Fija el texto de las ventanas que se llenaron y, si llego voz desde la pasada anterior, vuelve a
     * transcribir la ventana en curso. Devuelve el texto completo, o null si no habia nada nuevo.
     */
    suspend fun update(transcribe: suspend (FloatArray) -> String): String? = transcribePending(
        transcribe = transcribe,
        isFinal = false,
    )

    /** Al parar: transcribe lo que falte (el audio nuevo, aunque no traiga voz) y devuelve el texto final. */
    suspend fun finish(transcribe: suspend (FloatArray) -> String): String = transcribePending(
        transcribe = transcribe,
        isFinal = true,
    ) ?: text

    /** Construye el resultado con el PCM de la última ventana transcrita. */
    fun finalEvent(text: String): SpeechEvent.Final = SpeechEvent.Final(
        text = text,
        audio = lastAudio?.let { WhisperAudio.toSpeechAudio(windows = listOf(element = it)) },
    )

    private suspend fun transcribePending(
        transcribe: suspend (FloatArray) -> String,
        isFinal: Boolean,
    ): String? {
        val toFix = closed.size
        val snapshotWindow = window
        val audio = snapshotWindow.takeSnapshot(isFinal = isFinal)
        if (toFix == 0 && audio == null) {
            return null
        }
        try {
            repeat(times = toFix) {
                // Cada ventana sale de la cola solo con su texto fijo: si la pasada falla, sigue pendiente.
                val closedWindow = closed.first()
                if (closedWindow.hasVoice) {
                    val samples = closedWindow.audio()
                    fixed += closedWindow.transcribe(
                        audio = samples,
                        infer = transcribe,
                    )
                    lastAudio = samples
                }
                closed.removeFirst()
                // El texto en curso era de la primera de estas ventanas: se reemplaza por su transcripcion completa.
                current = ""
            }
            if (audio != null) {
                current = snapshotWindow.transcribe(
                    audio = audio,
                    infer = transcribe,
                )
                lastAudio = audio
            }
        } catch (failed: Exception) {
            if (audio != null) {
                snapshotWindow.restoreSnapshot()
            }
            throw failed
        }
        return text
    }

    /** Cierra la ventana en curso (si tiene audio) y empieza otra. */
    private fun close() {
        if (window.size == 0) {
            return
        }
        if (closed.size == MAX_PENDING_WINDOWS) {
            throw LiveTranscriptionFailure(
                message = "Whisper no pudo procesar las $MAX_PENDING_WINDOWS ventanas de audio pendientes a tiempo",
            )
        }
        closed.addLast(element = window)
        window = Window(capacity = windowSamples)
    }

    /** Hasta [capacity] muestras de audio, con lo que se sabe de su voz. */
    private class Window(
        capacity: Int,
    ) {
        private val samples = FloatArray(size = capacity)
        private var consecutiveFailures = 0

        suspend fun transcribe(
            audio: FloatArray,
            infer: suspend (FloatArray) -> String,
        ): String {
            try {
                return infer(audio).also { consecutiveFailures = 0 }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (++consecutiveFailures > MAX_WINDOW_RETRIES) {
                    throw LiveTranscriptionFailure(
                        message = "Whisper no pudo transcribir la misma ventana de audio " +
                            "tras $MAX_WINDOW_RETRIES reintentos",
                        cause = error,
                    )
                }
                throw error
            }
        }

        var size = 0
            private set

        /** Si alguna vez llego voz a esta ventana. */
        var hasVoice = false
            private set

        /** Si llego voz desde la ultima pasada. */
        private var hasNewVoice = false

        /** Si llego audio (con voz o sin ella) desde la ultima pasada. */
        private var hasNewAudio = false

        val isFull: Boolean
            get() = size == samples.size

        /** Copia lo que quepa de [source] desde [offset]; devuelve cuantas muestras copio. */
        fun add(
            source: FloatArray,
            offset: Int,
            voice: Boolean,
        ): Int {
            val count = minOf(
                a = source.size - offset,
                b = samples.size - size,
            )
            if (count <= 0) {
                return 0
            }
            source.copyInto(
                destination = samples,
                destinationOffset = size,
                startIndex = offset,
                endIndex = offset + count,
            )
            size += count
            hasNewAudio = true
            if (voice) {
                hasVoice = true
                hasNewVoice = true
            }
            return count
        }

        fun audio(): FloatArray = samples.copyOf(newSize = size)

        /**
         * El audio para una pasada, o null si no hace falta: en una pasada en vivo, si no llego voz nueva;
         * al parar ([isFinal]), si no llego audio nuevo o nunca hubo voz.
         */
        fun takeSnapshot(isFinal: Boolean): FloatArray? {
            val needed = if (isFinal) hasNewAudio && hasVoice else hasNewVoice
            if (!needed) {
                return null
            }
            hasNewVoice = false
            hasNewAudio = false
            return audio()
        }

        /** La pasada de [takeSnapshot] no termino: su audio vuelve a quedar por transcribir. */
        fun restoreSnapshot() {
            hasNewVoice = true
            hasNewAudio = true
        }
    }
}

private const val MAX_PENDING_WINDOWS = 3
private const val MAX_WINDOW_RETRIES = 2

/** El dictado no puede continuar sin perder audio o repetir indefinidamente la inferencia. */
internal class LiveTranscriptionFailure(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Cuanto se escucha antes de la primera pasada: con menos de un segundo, Whisper no entrega nada. */
internal const val FIRST_LIVE_UPDATE_MS = 1_000L

/** Lo minimo entre dos pasadas: el texto se siente en vivo sin transcribir en vano. */
internal const val MIN_LIVE_UPDATE_MS = 800L

/** Lo maximo entre dos pasadas, por lenta que sea la anterior. */
internal const val MAX_LIVE_UPDATE_MS = 2_500L

/**
 * Cuanto esperar a la siguiente pasada: tanto como tardo la anterior ([lastPassMs]), asi Whisper nunca ocupa
 * el equipo mas de la mitad del tiempo por mostrar un borrador. Un equipo rapido ve el texto casi al hablar;
 * uno lento, por tramos, sin quedarse atras.
 */
internal fun liveUpdateDelayMs(lastPassMs: Long): Long = lastPassMs.coerceIn(
    minimumValue = MIN_LIVE_UPDATE_MS,
    maximumValue = MAX_LIVE_UPDATE_MS,
)
