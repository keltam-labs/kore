package com.keltam.kore.speech.whisper

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile

internal sealed interface ModelPreparation {
    data class Downloading(
        val progress: Float?,
    ) : ModelPreparation

    data class Loading(
        val downloaded: Boolean,
    ) : ModelPreparation
}

/**
 * Shares preparation and progress among callers. The task runs in [scope], which must supervise its children. Failed
 * or cancelled preparation can be retried.
 */
internal class SharedModel<T : Any>(
    private val scope: CoroutineScope,
    private val prepare: suspend (report: (ModelPreparation) -> Unit) -> T,
) {
    private class Attempt<T>(
        val progress: MutableStateFlow<ModelPreparation>,
        val result: Deferred<T>,
    )

    private val lock = Mutex()

    @Volatile
    private var ready: T? = null

    private var preparing: Attempt<T>? = null

    /** Reports progress in the observer's context. Cancelling the wait leaves preparation running. */
    suspend fun get(onPreparing: (ModelPreparation) -> Unit): T {
        ready?.let { return it }
        val attempt = lock.withLock {
            preparing?.takeUnless { it.result.isCancelled } ?: start()
        }
        return coroutineScope {
            var reported: ModelPreparation? = null

            fun report(stage: ModelPreparation) {
                if (stage == reported) {
                    return
                }
                // StateFlow may skip intermediate updates. The loading stage records whether a download occurred.
                if (stage is ModelPreparation.Loading && stage.downloaded &&
                    reported != ModelPreparation.Downloading(progress = 1f)
                ) {
                    onPreparing(ModelPreparation.Downloading(progress = 1f))
                }
                reported = stage
                onPreparing(stage)
            }

            val watch = launch(start = CoroutineStart.UNDISPATCHED) { attempt.progress.collect(collector = ::report) }
            try {
                attempt.result.await()
            } finally {
                watch.cancelAndJoin()
                // A fast load can finish before the observer runs again.
                ensureActive()
                report(stage = attempt.progress.value)
            }
        }
    }

    /** Cancels active preparation and waits for temporary file removal. */
    suspend fun cancel() {
        lock.withLock {
            preparing?.result?.takeUnless { it.isCompleted }?.cancelAndJoin()
        }
    }

    /** Starts preparation with fresh state while holding [lock]. */
    private fun start(): Attempt<T> {
        val progress = MutableStateFlow<ModelPreparation>(value = ModelPreparation.Downloading(progress = null))
        val result = scope.async {
            prepare { stage -> progress.value = stage }.also { ready = it }
        }
        return Attempt(
            progress = progress,
            result = result,
        ).also { preparing = it }
    }
}
