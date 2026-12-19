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

/** Coordina el turno de cola, el vencimiento y la entrega del resultado de un despacho. */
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
        val capture = MutableStateFlow(DispatchEmissions())

        fun snapshot(error: Throwable?): KoreDispatchResult {
            val emissions = capture.value
            return KoreDispatchResult(state(), emissions.effects, emissions.commands, error)
        }
        if (timeout <=
            Duration.ZERO
        ) {
            return@coroutineScope snapshot(
                KoreDispatchTimeoutException(
                    timeout,
                    started = false,
                ),
            )
        }
        val result = CompletableDeferred<KoreDispatchResult>(scope.coroutineContext[Job])
        // La cola y el temporizador compiten por el turno. Solo quien lo toma puede iniciar el intento.
        val claimed = MutableStateFlow(false)
        val deadline = if (timeout == Duration.INFINITE) {
            null
        } else {
            launch(start = CoroutineStart.UNDISPATCHED) {
                delay(timeout)
                val started = !claimed.compareAndSet(
                    expect = false,
                    update = true,
                )
                result.complete(snapshot(KoreDispatchTimeoutException(timeout, started)))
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
                val actionContext = dispatchCapture.actionContext(capture)
                coroutineScope {
                    val action = dispatchCapture.withDispatchCapture(capture) {
                        async(
                            actionContext,
                            start = CoroutineStart.UNDISPATCHED,
                        ) {
                            val error = try {
                                coroutineScope { handle(decode()) }
                                null
                            } catch (error: Throwable) {
                                currentCoroutineContext().ensureActive()
                                error
                            }
                            snapshot(error)
                        }
                    }
                    val completed = try {
                        action.await()
                    } catch (error: CancellationException) {
                        currentCoroutineContext().ensureActive()
                        snapshot(error)
                    }
                    dispatchCapture.withDispatchCapture(null) {
                        if (!result.complete(completed)) {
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
            // Si la acción completó el resultado justo antes de cancelar la espera, el llamador lo reporta.
            if (!received && result.isCompleted && !result.isCancelled) {
                result
                    .getCompleted()
                    .error
                    ?.takeUnless { it is KoreDispatchTimeoutException || it is BeforeActionFailure }
                    ?.let(UncaughtIntentErrors::report)
            }
        }
    }
}

internal class BeforeActionFailure(
    val failure: Throwable,
) : RuntimeException(failure)
