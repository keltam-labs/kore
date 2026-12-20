package com.keltam.kore.handler

import com.keltam.kore.DispatcherProvider
import com.keltam.kore.KoreDispatchers
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.PendingWork
import com.keltam.kore.UiIntent
import com.keltam.kore.UncaughtIntentErrors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.Channel.Factory.UNLIMITED
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Handles intents.
 *
 * @param I Intent type.
 */
public interface UiIntentHandler<I : UiIntent> {
    /** Executes this intent. */
    public fun I.exec()

    /** Executes [intent]. */
    public fun execUiIntent(intent: I)

    /**
     * Starts processing intents in [scope], calling [handle] in a separate coroutine for each. `KoreViewModel` calls
     * this once at construction. A second call throws [IllegalStateException] to prevent competing readers.
     */
    @KoreInternalApi
    public fun initialize(
        scope: CoroutineScope,
        handle: suspend (intent: I) -> Unit,
    )
}

/**
 * Default [UiIntentHandler]. Launches one coroutine per intent in arrival order without canceling or waiting for
 * suspended predecessors. Uncaught action errors go to [UncaughtIntentErrors], including a `CancellationException`
 * from a timeout inside the action. Cancellation of the intent itself is expected.
 *
 * The unbounded queue accepts bursts even before reader startup. Scope cancellation cancels the queue, discarding
 * queued and subsequent intents while balancing [pendingWork].
 *
 * @param pendingWork Tracks each intent from submission through coroutine completion or discard.
 * @param dispatchers Uses `main` to read the queue and run each intent.
 */
internal class DefaultIntentHandler<I : UiIntent>(
    private val pendingWork: PendingWork?,
    private val dispatchers: DispatcherProvider,
) : UiIntentHandler<I> {
    /** Balance [execUiIntent]'s `begin` for an undelivered intent discarded on queue cancellation. */
    private val intentChannel = Channel<
        suspend (
            suspend (I) -> Unit,
        ) -> Unit,
    >(
        capacity = UNLIMITED,
        onUndeliveredElement = { pendingWork?.end() },
    )

    /** Whether [initialize] has run. A `MutableStateFlow` provides atomic `compareAndSet`. */
    private val started = MutableStateFlow(value = false)

    override fun execUiIntent(intent: I) = enqueue { intent }

    internal fun enqueue(intent: suspend () -> I) = enqueueWork { handle -> handle(intent()) }

    internal fun enqueueWork(work: suspend (suspend (I) -> Unit) -> Unit) {
        pendingWork?.begin()
        // With an unbounded queue, trySend fails only after cancellation and skips onUndeliveredElement,
        // so finish accounting here.
        if (intentChannel.trySend(element = work).isFailure) {
            pendingWork?.end()
        }
    }

    override fun I.exec() {
        execUiIntent(intent = this)
    }

    @KoreInternalApi
    override fun initialize(
        scope: CoroutineScope,
        handle: suspend (intent: I) -> Unit,
    ) {
        check(
            value = started.compareAndSet(
                expect = false,
                update = true,
            ),
        ) {
            "This UiIntentHandler is already processing intents. Call initialize only once"
        }
        scope
            .launch(context = dispatchers.main) {
                for (intent in intentChannel) {
                    scope
                        .launch(context = dispatchers.main) {
                            try {
                                intent(handle)
                            } catch (cancellation: CancellationException) {
                                // Rethrow only if this coroutine was canceled. Other causes include an expired
                                // withTimeout or awaiting a canceled Deferred. Report these as action errors
                                // because rethrowing would silently mark the intent as canceled.
                                if (!isActive) {
                                    throw cancellation
                                }
                                UncaughtIntentErrors.report(error = cancellation)
                            } catch (error: Throwable) {
                                UncaughtIntentErrors.report(error = error)
                            }
                        }.invokeOnCompletion { pendingWork?.end() }
                }
            }.invokeOnCompletion {
                // Discard remaining intents and balance their counts even if the reader is canceled
                // before it starts.
                intentChannel.cancel()
            }
    }
}

/**
 * Creates a [UiIntentHandler].
 *
 * @param pendingWork Optional counter from a [com.keltam.kore.PendingWorkOwner]. Tracks intents from submission
 * through completion including child work, or discard on scope cancellation.
 * @param dispatchers Uses `main` for queue reads and intent execution. Defaults to [KoreDispatchers.provider].
 */
public fun <I : UiIntent> uiIntentHandler(
    pendingWork: PendingWork? = null,
    dispatchers: DispatcherProvider = KoreDispatchers.provider,
): UiIntentHandler<I> = DefaultIntentHandler(
    pendingWork = pendingWork,
    dispatchers = dispatchers,
)
