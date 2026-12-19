package com.keltam.kore.speech.whisper

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.ComparableTimeMark

/** Conserva los posibles tramos de la orden desde que Whisper empieza a evaluar la activación. */
internal class WakeWordClipQueue {
    private val pending = ArrayDeque<PendingClip>()
    // La primera candidata queda reservada aunque el consumidor aún no se haya reanudado.
    private val candidate = Channel<PendingClip>(capacity = 1)
    private var waitingForCandidate = true
    private val commandAvailable = Channel<Unit>(Channel.CONFLATED)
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
            if (pending.isNotEmpty()) return removeFirst()
            waitingForCandidate = true
        }
        return receiveCandidate()
    }

    /** Tras un desborde, solo la frase sin orden permite empezar de nuevo con la cola vacía. */
    suspend fun confirmActivation(hasCommand: Boolean) = lock.withLock {
        if (overflow) {
            if (hasCommand) throw CommandAudioOverflowException()
            pending.clear()
            pendingSamples = 0
            overflow = false
        }
        capturingCommand = !hasCommand
    }

    suspend fun limitCommand(limit: ComparableTimeMark) = lock.withLock { commandLimit = limit }

    suspend fun add(clip: PendingClip): Boolean = lock.withLock {
        val limit = commandLimit
        if (limit != null && clip.startedAt >= limit) return@withLock false
        if (waitingForCandidate) {
            waitingForCandidate = false
            return@withLock candidate.trySend(clip).isSuccess
        }
        pending.addLast(clip)
        checkBudget()
        if (capturingCommand) commandAvailable.trySend(Unit)
        true
    }

    suspend fun complete(clip: PendingClip, audio: VoiceClip) {
        lock.withLock {
            if (clip in pending) {
                clip.sampleCount = audio.samples.size
                pendingSamples += clip.sampleCount
                checkBudget()
            }
        }
        clip.audio.complete(audio)
    }

    private fun exceedsBudget() = pending.size > MAX_PENDING_CLIPS || pendingSamples > MAX_PENDING_SAMPLES

    private fun checkBudget() {
        if (!exceedsBudget()) return
        if (capturingCommand) throw CommandAudioOverflowException()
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
                if (pending.isNotEmpty()) return removeFirst()
            }
            if (commandAvailable.receiveCatching().isClosed) return null
        }
    }

    suspend fun receiveCommandBefore(deadline: ComparableTimeMark): PendingClip? {
        val clip = lock.withLock { if (pending.isNotEmpty()) removeFirst() else null }
            ?: withTimeoutOrNull(-deadline.elapsedNow()) { receive() }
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

internal class PendingClip(val startedAt: ComparableTimeMark) {
    var sampleCount = 0
    val audio = CompletableDeferred<VoiceClip>()
}

internal class VoiceClip(val samples: FloatArray, val lastVoiceAt: ComparableTimeMark)
