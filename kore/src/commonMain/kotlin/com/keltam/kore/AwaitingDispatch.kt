package com.keltam.kore

import com.keltam.kore.handler.DefaultIntentHandler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlin.time.Duration

/** Coordinates queue access, timeout and result delivery for a dispatch. */
@OptIn(KoreInternalApi::class)
internal class AwaitingDispatch<I : UiIntent>(
    private val scope: CoroutineScope,
    private val intentHandler: DefaultIntentHandler<I>,
    private val dispatchCapture: DispatchCapture,
    private val state: () -> UiState,
) {
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    suspend fun await(
        timeout: Duration,
        decode: suspend () -> I,
    ): KoreDispatchResult = coroutineScope {
        val capture = MutableStateFlow(value = DispatchEmissions())

        fun snapshot(error: Throwable?): KoreDispatchResult {
            val emissions = capture.value
            return KoreDispatchResult(
                state = state(),
                effects = emissions.effects,
                navigationCommands = emissions.commands,
                error = error,
            )
        }
        if (timeout <= Duration.ZERO) {
            return@coroutineScope snapshot(
                error = KoreDispatchTimeoutException(
                    timeout = timeout,
                    started = false,
                ),
            )
        }
        val result = CompletableDeferred<KoreDispatchResult>(parent = scope.coroutineContext[Job])
        // The queue and timer race for the turn. Only the winner can start the attempt.
        val claimed = MutableStateFlow(value = false)
        val deadline = if (timeout == Duration.INFINITE) {
            null
        } else {
            launch(start = CoroutineStart.UNDISPATCHED) {
                delay(duration = timeout)
                val started = !claimed.compareAndSet(
                    expect = false,
                    update = true,
                )
                result.complete(
                    value = snapshot(
                        error = KoreDispatchTimeoutException(
                            timeout = timeout,
                            started = started,
                        ),
                    ),
                )
            }
        }
        var received = false
        try {
            intentHandler.enqueueWork { handle ->
                if (!claimed.compareAndSet(
                        expect = false,
                        update = true,
                    )
                ) {
                    return@enqueueWork
                }
                val actionContext = dispatchCapture.actionContext(capture = capture)
                coroutineScope {
                    val action = dispatchCapture.withDispatchCapture(capture = capture) {
                        async(
                            context = actionContext,
                            start = CoroutineStart.UNDISPATCHED,
                        ) {
                            val error = try {
                                coroutineScope { handle(decode()) }
                                null
                            } catch (error: Throwable) {
                                currentCoroutineContext().ensureActive()
                                error
                            }
                            snapshot(error = error)
                        }
                    }
                    val completed = try {
                        action.await()
                    } catch (error: CancellationException) {
                        currentCoroutineContext().ensureActive()
                        snapshot(error = error)
                    }
                    dispatchCapture.withDispatchCapture(capture = null) {
                        if (!result.complete(value = completed)) {
                            completed.error?.takeUnless { it is BeforeActionFailure }?.let { throw it }
                        }
                    }
                }
            }
            val completed = result.await()
            received = true
            val validation = completed.error as? BeforeActionFailure
            if (validation == null) completed else completed.copy(error = validation.failure)
        } finally {
            deadline?.cancel()
            claimed.compareAndSet(
                expect = false,
                update = true,
            )
            result.cancel()
            // Report the result if the action completed it just before the wait was canceled.
            if (!received && result.isCompleted && !result.isCancelled) {
                result
                    .getCompleted()
                    .error
                    ?.takeUnless { it is KoreDispatchTimeoutException || it is BeforeActionFailure }
                    ?.let(block = UncaughtIntentErrors::report)
            }
        }
    }
}

internal class BeforeActionFailure(
    val failure: Throwable,
) : RuntimeException(failure)
