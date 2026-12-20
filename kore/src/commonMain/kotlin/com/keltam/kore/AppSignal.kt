package com.keltam.kore

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Global, keyed app signal bus for unrelated screens, for example when a session expires or a record shown in
 * another list is saved. Prefer intents, effects and substates for ordinary UI and view model interactions.
 *
 * Each signal reaches all listeners subscribed to its key at send time. Signals without listeners are discarded so a
 * screen opened later never receives a stale notification.
 *
 * Each listener processes signals sequentially in order. The next signal waits without canceling the previous one.
 * Listener errors go to [UncaughtIntentErrors] and collection continues. Each listener has its own unbounded buffer
 * so slow listeners cannot block others.
 *
 * [send], [receive] and `onSignal` can run on any thread as exceptions to the `KoreViewModel` threading rule.
 * Listeners run in the collector's context, which for `onSignal` is `viewModelScope`.
 */
public interface AppSignal {
    /** Sends [data] to current listeners of [key]. Drops the signal if there are none. */
    public fun send(
        key: String,
        data: Any,
    )

    /** Sends a signal without data to current listeners of [key]. */
    public fun send(key: String)

    /**
     * Listens to [key] until the caller is canceled. Reports [listener] errors to [UncaughtIntentErrors] and
     * continues listening. These include a mismatched [T] and a `CancellationException` unrelated to caller
     * cancellation, such as an expired `withTimeout`.
     */
    public suspend fun <T> receive(
        key: String,
        listener: suspend (T) -> Unit,
    )

    /** App-wide bus used by the app and `onSignal`. Call as `AppSignal.send(...)`. */
    public companion object : AppSignal {
        /**
         * One flow per key. Atomic `updateAndGet` replaces the immutable map so any thread can send or listen.
         * Without `replay`, a flow with no listeners retains no signals.
         */
        private val flows = MutableStateFlow<Map<String, MutableSharedFlow<Any>>>(value = emptyMap())

        override fun send(
            key: String,
            data: Any,
        ) {
            // No flow means no listeners. Avoid creating a flow just to discard a signal.
            flows.value[key]?.tryEmit(value = data)
        }

        override fun send(key: String) {
            send(
                key = key,
                data = Unit,
            )
        }

        @Suppress("UNCHECKED_CAST")
        override suspend fun <T> receive(
            key: String,
            listener: suspend (T) -> Unit,
        ) {
            flow(key = key).collect { data ->
                try {
                    listener(data as T)
                } catch (cancellation: CancellationException) {
                    // Rethrow only cancellation of the collector. If still active, the exception came from elsewhere,
                    // such as a timeout inside the listener, and counts as a listener error.
                    if (!currentCoroutineContext().isActive) {
                        throw cancellation
                    }
                    UncaughtIntentErrors.report(error = cancellation)
                } catch (error: Throwable) {
                    UncaughtIntentErrors.report(error = error)
                }
            }
        }

        /**
         * Forgets all keys. Existing listeners stop receiving new signals. Module tests reset this singleton
         * afterward to isolate subsequent tests.
         */
        internal fun reset() {
            flows.value = emptyMap()
        }

        private fun flow(key: String): MutableSharedFlow<Any> {
            flows.value[key]?.let { return it }
            // An unbounded buffer keeps `send` non-suspending and prevents slow listeners from causing signal loss.
            val flow = MutableSharedFlow<Any>(extraBufferCapacity = Channel.UNLIMITED)
            val registered = flows.updateAndGet { current ->
                if (key in current) current else current + (key to flow)
            }
            return registered.getValue(key = key)
        }
    }
}

/**
 * Listens to [key] until the view model is cleared. Reports [listener] errors to [UncaughtIntentErrors] and
 * continues listening.
 *
 * Subscription starts when the coroutine starts in `viewModelScope`. With immediate platform dispatch from `main`,
 * the listener is active before `onSignal` returns. From another thread or without immediate dispatch, signals sent
 * before startup are missed.
 */
public fun <T> ViewModel.onSignal(
    key: String,
    listener: suspend (T) -> Unit,
) {
    viewModelScope.launch {
        AppSignal.receive(
            key = key,
            listener = listener,
        )
    }
}

/** Listens to [key] without data for the view model's lifetime. Starts like the other `onSignal` overload. */
public fun ViewModel.onSignal(
    key: String,
    listener: suspend () -> Unit,
) {
    onSignal<Unit>(key = key) { listener() }
}
