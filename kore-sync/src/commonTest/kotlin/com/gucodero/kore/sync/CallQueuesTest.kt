package com.gucodero.kore.sync

import com.gucodero.kore.KoreInternalApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.koin.dsl.koinApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame

@OptIn(KoreInternalApi::class)
class CallQueuesTest {
    @Test
    fun givenSameKey_whenCallsWait_thenTheyRunInArrivalOrder() = runTest {
        val queues = CallQueues()
        val release = CompletableDeferred<Unit>()
        val order = mutableListOf<Int>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            queues.run("notas") {
                order.add(1)
                release.await()
            }
        }
        val second = launch(start = CoroutineStart.UNDISPATCHED) {
            queues.run("notas") { order.add(2) }
        }
        val third = launch(start = CoroutineStart.UNDISPATCHED) {
            queues.run("notas") { order.add(3) }
        }

        assertEquals(listOf(1), order)
        release.complete(Unit)
        first.join()
        second.join()
        third.join()
        assertEquals(listOf(1, 2, 3), order)
    }

    @Test
    fun givenDifferentKeys_whenFirstCallSuspends_thenSecondCompletes() = runTest {
        val queues = CallQueues()
        val release = CompletableDeferred<Unit>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            queues.run("notas") { release.await() }
        }
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            queues.run("tareas") { 2 }
        }

        assertEquals(2, second.await())
        assertFalse(first.isCompleted)
        release.complete(Unit)
        first.join()
    }

    @Test
    fun givenWaitingCall_whenCancelled_thenItSkipsItsBlockAndTheNextRuns() = runTest {
        val queues = CallQueues()
        val release = CompletableDeferred<Unit>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            queues.run("notas") { release.await() }
        }
        var cancelledBlockRuns = false
        val cancelled = launch(start = CoroutineStart.UNDISPATCHED) {
            queues.run("notas") { cancelledBlockRuns = true }
        }
        val next = async(start = CoroutineStart.UNDISPATCHED) {
            queues.run("notas") { 3 }
        }

        cancelled.cancelAndJoin()
        assertFalse(next.isCompleted)
        release.complete(Unit)
        first.join()
        assertEquals(3, next.await())
        assertFalse(cancelledBlockRuns)
        assertEquals(0, queues.entryCount())
    }

    @Test
    fun givenFailingBlock_whenItThrows_thenFailurePropagatesAndNextCallRuns() = runTest {
        val queues = CallQueues()
        val failure = IllegalStateException("Falla la llamada")
        val release = CompletableDeferred<Unit>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            val caught = assertFailsWith<IllegalStateException> {
                queues.run("notas") {
                    release.await()
                    throw failure
                }
            }
            assertSame(failure, caught)
        }
        val next = async(start = CoroutineStart.UNDISPATCHED) {
            queues.run("notas") { 2 }
        }

        assertFalse(next.isCompleted)
        release.complete(Unit)
        first.join()
        assertEquals(2, next.await())
        assertEquals(0, queues.entryCount())
    }

    @Test
    fun givenEqualCompositeKeys_whenCallsOverlap_thenTheyShareTheQueue() = runTest {
        val queues = CallQueues()
        val release = CompletableDeferred<Unit>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            queues.run(listOf("a", 1)) { release.await() }
        }
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            queues.run(listOf("a", 1)) { 2 }
        }

        assertFalse(second.isCompleted)
        assertEquals(1, queues.entryCount())
        release.complete(Unit)
        first.join()
        assertEquals(2, second.await())
    }

    @Test
    fun givenActiveAndWaitingCalls_whenLastCallFinishes_thenEntryIsRemoved() = runTest {
        val queues = CallQueues()
        val releaseFirst = CompletableDeferred<Unit>()
        val releaseLast = CompletableDeferred<Unit>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            queues.run(1) { releaseFirst.await() }
        }
        val last = launch(start = CoroutineStart.UNDISPATCHED) {
            queues.run(1) { releaseLast.await() }
        }

        assertEquals(1, queues.entryCount())
        releaseFirst.complete(Unit)
        first.join()
        assertEquals(1, queues.entryCount())
        queues.run(2) { assertEquals(2, queues.entryCount()) }
        assertEquals(1, queues.entryCount())
        releaseLast.complete(Unit)
        last.join()
        assertEquals(0, queues.entryCount())
    }

    @Test
    fun givenKoreSyncModule_whenLoadedTwice_thenKoinReturnsTheSameInstance() {
        val application = koinApplication { modules(koreSyncModule) }
        try {
            val first = application.koin.get<CallQueues>()
            application.modules(koreSyncModule)
            assertSame(first, application.koin.get<CallQueues>())
        } finally {
            application.close()
        }
    }
}
