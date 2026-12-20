package com.keltam.kore

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.receiveAsFlow
import kotlin.concurrent.Volatile
import kotlin.reflect.KClass

/**
 * Receives uncaught errors from intents and work launched in a `KoreViewModel`'s `viewModelScope`. The runtime
 * catches them so the app and subsequent intents keep running.
 *
 * Each error is recorded once. By default `printStackTrace()` leaves a trace. Call [install] at startup to use a
 * logger or crash reporter and [uninstall] to restore the default. Consecutive reports of the same error count once.
 * For example, failed dispatch to `main` when `Dispatchers.Main` is missing can report the same error from the
 * intent coroutine and queue reader. Throwing the same cached instance twice also counts once unless another error
 * intervenes.
 *
 * Use [collect] to display errors. The conflated channel keeps only the latest pending error for late collectors,
 * useful when several screens fail together offline. Each error reaches one collector.
 *
 * This API is exempt from `KoreViewModel` thread confinement. Intents, `viewModelScope` and signals can report from
 * any thread. Distinct errors may invoke the recorder concurrently.
 */
public object UncaughtIntentErrors {
    private val errors = Channel<Throwable>(capacity = Channel.CONFLATED)

    /**
     * Default stack trace recorder. Internal and mutable so tests can verify delivery without printing stack traces.
     */
    @Volatile
    internal var defaultRecorder: (Throwable) -> Unit = { it.printStackTrace() }

    /** App-installed recorder, or `null` to use [defaultRecorder]. */
    @Volatile
    private var installedRecorder: ((Throwable) -> Unit)? = null

    /**
     * Last recorded fingerprint for suppressing duplicate coroutine reports. Storing only a fingerprint avoids
     * retaining the exception, stack trace and referenced objects until the next failure. Common code lacks
     * `WeakReference`. The [collect] channel retains the latest pending error until collection or [uninstall].
     * Atomic `getAndUpdate` on `MutableStateFlow` deduplicates simultaneous reports from two threads.
     */
    private val lastRecorded = MutableStateFlow<ErrorFingerprint?>(value = null)

    /** Routes future errors to [recorder] instead of printing stack traces. Call at app startup. */
    public fun install(recorder: (Throwable) -> Unit) {
        installedRecorder = recorder
    }

    /**
     * Restores the default stack trace recorder and clears the fingerprint and pending channel error. Tests reset
     * this singleton afterward to isolate subsequent tests.
     */
    public fun uninstall() {
        installedRecorder = null
        lastRecorded.value = null
        errors.tryReceive()
    }

    /** Reports a host error through the intent error channel. */
    @KoreInternalApi
    public fun reportNavigationError(error: Throwable): Unit = report(error = error)

    internal fun report(error: Throwable) {
        record(error = error)
        errors.trySend(element = error)
    }

    /**
     * Delivers pending errors to [onError] until caller cancellation. Apps can display them in the UI. Recording via
     * [install] works independently. Each error reaches only one active collector, so collect at the UI root and
     * distribute errors to other windows from there.
     */
    public suspend fun collect(onError: suspend (Throwable) -> Unit) {
        errors.receiveAsFlow().collect { onError(it) }
    }

    /** Swap fingerprints atomically so two threads cannot both see the same previous value. */
    private fun record(error: Throwable) {
        val recorder = installedRecorder ?: defaultRecorder
        val fingerprint = error.fingerprint()
        if (lastRecorded.getAndUpdate { fingerprint } == fingerprint) {
            return
        }
        recorder(error)
    }

    /**
     * Identifies an error without retaining it. Distinct errors collide only when consecutive and identical in type,
     * message and hash.
     */
    private data class ErrorFingerprint(
        val type: KClass<out Throwable>,
        val message: String?,
        val hash: Int,
    )

    private fun Throwable.fingerprint() = ErrorFingerprint(
        type = this::class,
        message = message,
        hash = hashCode(),
    )
}
