package com.keltam.kore.sync

import com.keltam.kore.KoreInternalApi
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
            queues.run(key = "notas") {
                order.add(element = 1)
                release.await()
            }
        }
        val second = launch(start = CoroutineStart.UNDISPATCHED) {
            queues.run(key = "notas") { order.add(element = 2) }
        }
        val third = launch(start = CoroutineStart.UNDISPATCHED) {
            queues.run(key = "notas") { order.add(element = 3) }
        }

        assertEquals(
            expected = listOf(element = 1),
            actual = order,
        )
        release.complete(value = Unit)
        first.join()
        second.join()
        third.join()
        assertEquals(
            expected = listOf(1, 2, 3),
            actual = order,
        )
    }

    @Test
    fun givenDifferentKeys_whenFirstCallSuspends_thenSecondCompletes() = runTest {
        val queues = CallQueues()
        val release = CompletableDeferred<Unit>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            queues.run(key = "notas") { release.await() }
        }
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            queues.run(key = "tareas") { 2 }
        }

        assertEquals(
            expected = 2,
            actual = second.await(),
        )
        assertFalse(actual = first.isCompleted)
        release.complete(value = Unit)
        first.join()
    }

    @Test
    fun givenWaitingCall_whenCancelled_thenItSkipsItsBlockAndTheNextRuns() = runTest {
        val queues = CallQueues()
        val release = CompletableDeferred<Unit>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            queues.run(key = "notas") { release.await() }
        }
        var cancelledBlockRuns = false
        val cancelled = launch(start = CoroutineStart.UNDISPATCHED) {
            queues.run(key = "notas") { cancelledBlockRuns = true }
        }
        val next = async(start = CoroutineStart.UNDISPATCHED) {
            queues.run(key = "notas") { 3 }
        }

        cancelled.cancelAndJoin()
        assertFalse(actual = next.isCompleted)
        release.complete(value = Unit)
        first.join()
        assertEquals(
            expected = 3,
            actual = next.await(),
        )
        assertFalse(actual = cancelledBlockRuns)
        assertEquals(
            expected = 0,
            actual = queues.entryCount(),
        )
    }

    @Test
    fun givenFailingBlock_whenItThrows_thenFailurePropagatesAndNextCallRuns() = runTest {
        val queues = CallQueues()
        val failure = IllegalStateException("Falla la llamada")
        val release = CompletableDeferred<Unit>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            val caught = assertFailsWith<IllegalStateException> {
                queues.run(key = "notas") {
                    release.await()
                    throw failure
                }
            }
            assertSame(
                expected = failure,
                actual = caught,
            )
        }
        val next = async(start = CoroutineStart.UNDISPATCHED) {
            queues.run(key = "notas") { 2 }
        }

        assertFalse(actual = next.isCompleted)
        release.complete(value = Unit)
        first.join()
        assertEquals(
            expected = 2,
            actual = next.await(),
        )
        assertEquals(
            expected = 0,
            actual = queues.entryCount(),
        )
    }

    @Test
    fun givenEqualCompositeKeys_whenCallsOverlap_thenTheyShareTheQueue() = runTest {
        val queues = CallQueues()
        val release = CompletableDeferred<Unit>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            queues.run(key = listOf("a", 1)) { release.await() }
        }
        val second = async(start = CoroutineStart.UNDISPATCHED) {
            queues.run(key = listOf("a", 1)) { 2 }
        }

        assertFalse(actual = second.isCompleted)
        assertEquals(
            expected = 1,
            actual = queues.entryCount(),
        )
        release.complete(value = Unit)
        first.join()
        assertEquals(
            expected = 2,
            actual = second.await(),
        )
    }

    @Test
    fun givenActiveAndWaitingCalls_whenLastCallFinishes_thenEntryIsRemoved() = runTest {
        val queues = CallQueues()
        val releaseFirst = CompletableDeferred<Unit>()
        val releaseLast = CompletableDeferred<Unit>()
        val first = launch(start = CoroutineStart.UNDISPATCHED) {
            queues.run(key = 1) { releaseFirst.await() }
        }
        val last = launch(start = CoroutineStart.UNDISPATCHED) {
            queues.run(key = 1) { releaseLast.await() }
        }

        assertEquals(
            expected = 1,
            actual = queues.entryCount(),
        )
        releaseFirst.complete(value = Unit)
        first.join()
        assertEquals(
            expected = 1,
            actual = queues.entryCount(),
        )
        queues.run(key = 2) {
            assertEquals(
                expected = 2,
                actual = queues.entryCount(),
            )
        }
        assertEquals(
            expected = 1,
            actual = queues.entryCount(),
        )
        releaseLast.complete(value = Unit)
        last.join()
        assertEquals(
            expected = 0,
            actual = queues.entryCount(),
        )
    }

    @Test
    fun givenKoreSyncModule_whenLoadedTwice_thenKoinReturnsTheSameInstance() {
        val application = koinApplication { modules(modules = koreSyncModule) }
        try {
            val first = application.koin.get<CallQueues>()
            application.modules(modules = koreSyncModule)
            assertSame(
                expected = first,
                actual = application.koin.get<CallQueues>(),
            )
        } finally {
            application.close()
        }
    }
}
