package com.keltam.kore.speech.whisper

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.ComparableTimeMark

/** Conserva los posibles tramos de la orden desde que Whisper empieza a evaluar la activación. */
internal class WakeWordClipQueue {
    private val clipper = WakeWordClipper()
    private var current: PendingClip? = null
    private val pending = ArrayDeque<PendingClip>()

    // La primera candidata queda reservada aunque el consumidor aún no se haya reanudado.
    private val candidate = Channel<PendingClip>(capacity = 1)
    private var waitingForCandidate = true
    private val commandAvailable = Channel<Unit>(capacity = Channel.CONFLATED)
    private val lock = Mutex()
    private var pendingSamples = 0
    private var overflow = false
    private var capturingCommand = false
    private var commandLimit: ComparableTimeMark? = null

    suspend fun receiveCandidate(): PendingClip? = candidate.receiveCatching().getOrNull()

    /** Si la candidata anterior no activa la escucha, solo interesan las dos frases más recientes. */
    suspend fun discardAndReceiveNextCandidate(): PendingClip? {
        lock.withLock {
            keepRecentPhrases()
            overflow = false
            if (pending.isNotEmpty()) {
                return removeFirst()
            }
            waitingForCandidate = true
        }
        return receiveCandidate()
    }

    /** Descarta el audio incompleto al confirmar la frase sin perder la orden que ya contiene. */
    suspend fun confirmActivation(hasCommand: Boolean) = lock.withLock {
        if (overflow) {
            clipper.discard()
            current = null
            pending.clear()
            pendingSamples = 0
            overflow = false
        }
        capturingCommand = !hasCommand
    }

    suspend fun limitCommand(limit: ComparableTimeMark) = lock.withLock { commandLimit = limit }

    /** El recorte y la confirmación comparten el bloqueo para que el descarte incluya el tramo en curso. */
    suspend fun append(
        samples: FloatArray,
        hasVoice: Boolean,
        now: ComparableTimeMark,
    ): Boolean = lock.withLock {
        if (hasVoice && !clipper.isDiscarding) {
            // Anuncia el inicio aunque el tramo termine después de la ventana.
            val clip = current ?: PendingClip(startedAt = now).also {
                if (!add(clip = it)) {
                    return@withLock false
                }
                current = it
            }
            clip.lastVoiceAt = now
        }
        clipper
            .append(
                samples = samples,
                hasVoice = hasVoice,
            )?.let { complete(samples = it) }
        true
    }

    suspend fun finish() = lock.withLock { clipper.finish()?.let { complete(samples = it) } }

    private fun add(clip: PendingClip): Boolean {
        val limit = commandLimit
        if (limit != null && clip.startedAt >= limit) {
            return false
        }
        if (waitingForCandidate) {
            waitingForCandidate = false
            return candidate.trySend(element = clip).isSuccess
        }
        pending.addLast(element = clip)
        checkBudget()
        if (capturingCommand) {
            commandAvailable.trySend(element = Unit)
        }
        return true
    }

    private fun complete(samples: FloatArray) {
        val clip = checkNotNull(value = current)
        current = null
        if (clip in pending) {
            clip.sampleCount = samples.size
            pendingSamples += clip.sampleCount
            checkBudget()
        }
        clip.audio.complete(
            value = VoiceClip(
                samples = samples,
                lastVoiceAt = clip.lastVoiceAt,
            ),
        )
    }

    private fun exceedsBudget() = pending.size > MAX_PENDING_CLIPS || pendingSamples > MAX_PENDING_SAMPLES

    private fun checkBudget() {
        if (!exceedsBudget()) {
            return
        }
        if (capturingCommand) {
            throw CommandAudioOverflowException()
        }
        // Hasta conocer la candidata, la pérdida solo invalida su posible orden.
        overflow = true
        while (exceedsBudget()) removeFirst()
    }

    private fun keepRecentPhrases() {
        while (pending.size > 2) removeFirst()
    }

    private fun removeFirst(): PendingClip = pending.removeFirst().also { pendingSamples -= it.sampleCount }

    private suspend fun receive(): PendingClip? {
        while (true) {
            lock.withLock {
                if (pending.isNotEmpty()) {
                    return removeFirst()
                }
            }
            if (commandAvailable.receiveCatching().isClosed) {
                return null
            }
        }
    }

    suspend fun receiveCommandBefore(deadline: ComparableTimeMark): PendingClip? {
        val clip = lock.withLock { if (pending.isNotEmpty()) removeFirst() else null }
            ?: withTimeoutOrNull(timeout = -deadline.elapsedNow()) { receive() }
        return clip?.takeIf { it.startedAt < deadline }
    }

    fun close() {
        candidate.close()
        commandAvailable.close()
    }

    private companion object {
        const val MAX_PENDING_CLIPS = 32

        /** Diez segundos de orden más margen para un tramo entero de hasta nueve segundos y el audio previo. */
        const val MAX_PENDING_SAMPLES = 20 * WhisperAudio.SAMPLE_RATE
    }
}

internal class PendingClip(
    val startedAt: ComparableTimeMark,
) {
    var lastVoiceAt = startedAt
    var sampleCount = 0
    val audio = CompletableDeferred<VoiceClip>()
}

internal class VoiceClip(
    val samples: FloatArray,
    val lastVoiceAt: ComparableTimeMark,
)
