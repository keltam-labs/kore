package com.keltam.kore

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/**
 * Tracks an owner's work until idle. [KoreViewModel] counts each intent from submission through completion of its
 * coroutine and children (`coroutineScope { launch { } }`, `awaitAll`). Independent `viewModelScope` work such as
 * long-lived subscriptions is excluded.
 *
 * Production only tracks the count. Tests use kore-test's `awaitIdle` before assertions. Only Kore creates
 * instances. Obtain one from a [PendingWorkOwner] such as a `KoreViewModel`.
 */
public class PendingWork internal constructor() {
    private val count = MutableStateFlow(value = 0)

    /** Whether all work has finished. Used by kore-test's `awaitIdle`. */
    public val isIdle: Boolean get() = count.value == 0

    /** Starts a unit of work. Pair each [begin] with an [end]. */
    internal fun begin(): Unit = count.update { it + 1 }

    /** Finishes work started with [begin]. */
    internal fun end(): Unit = count.update { it - 1 }

    /** Suspends until idle. Called by kore-test's `awaitIdle`. */
    public suspend fun awaitIdle() {
        count.first { it == 0 }
    }
}

/** Owner with pending work that callers can await, such as [KoreViewModel]. */
public interface PendingWorkOwner {
    /** Pending work counter for kore-test's `awaitIdle`. Apps need no direct access. */
    public val pendingWork: PendingWork
}
