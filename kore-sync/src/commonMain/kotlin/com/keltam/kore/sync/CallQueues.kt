package com.keltam.kore.sync

import com.keltam.kore.KoreInternalApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Each key has a fair [Mutex] that serves calls in request order. Different keys can proceed in parallel. Each call
 * runs its own block and receives its own result or exception.
 *
 * A second mutex protects the map and each entry's count of active and waiting calls. Waiting and execution happen
 * outside the map lock. The last call removes the entry in a non-cancellable section even on cancellation or
 * failure.
 */
@KoreInternalApi
public class CallQueues {
    private class Entry {
        val mutex = Mutex()
        var users = 0
    }

    private val entriesMutex = Mutex()
    private val entries = mutableMapOf<Any, Entry>()

    /**
     * Waits cancellably for a turn on [key] and runs [block] under the lock. Keys require structural equality and
     * stable equality and hash codes throughout waiting and execution. The queue is non-reentrant. Calling [run]
     * again with an equal key from the block and awaiting its result blocks indefinitely until cancellation.
     */
    public suspend fun <T> run(
        key: Any,
        block: suspend () -> T,
    ): T {
        val entry = entriesMutex.withLock {
            entries.getOrPut(key = key) { Entry() }.also { it.users++ }
        }
        try {
            return entry.mutex.withLock {
                currentCoroutineContext().ensureActive()
                block()
            }
        } finally {
            withContext(context = NonCancellable) {
                entriesMutex.withLock {
                    entry.users--
                    if (entry.users == 0) {
                        entries.remove(key = key)
                    }
                }
            }
        }
    }

    internal suspend fun entryCount(): Int = entriesMutex.withLock { entries.size }
}
