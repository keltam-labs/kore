package com.keltam.kore

import com.keltam.kore.navigation.NavCommand
import kotlin.time.Duration

/**
 * Awaited dispatch result with the state and emissions attributed to the action.
 *
 * @property state View model state at action completion, timeout or ViewModel cancellation, or null if reading failed.
 * @property stateError Failure reading the state, independent of the action and its deadline.
 * @property effects Effects captured on the action dispatcher in emission order. Effects sent after explicitly
 * switching dispatchers (for example with `withContext(Dispatchers.Main)`) reach their usual consumer but stay
 * outside this result. Capture resumes on returning to the action dispatcher.
 * @property navigationCommands Navigation commands queued by the action in emission order.
 * @property error Decoding, validation or execution failure, timeout or ViewModel cancellation.
 * @property mayHaveRun True if the queue started the turn, unless decoding or validation definitively failed.
 * @property timedOut Whether this dispatch reached its own deadline, independent of nested dispatches.
 * @property cancelled Whether the ViewModel was cancelled while waiting for the queue result.
 */
@KoreInternalApi
public data class KoreDispatchResult(
    public val state: UiState?,
    public val effects: List<UiEffect>,
    public val navigationCommands: List<NavCommand>,
    public val error: Throwable?,
    public val mayHaveRun: Boolean,
    public val cancelled: Boolean = false,
    public val stateError: Throwable? = null,
    public val timedOut: Boolean = false,
)

/** Timed out waiting for the dispatch result. */
@KoreInternalApi
public class KoreDispatchTimeoutException(
    public val timeout: Duration,
    /** Whether the queue had started processing the intent at timeout. */
    public val started: Boolean,
) : IllegalStateException(
    if (started) "Dispatch did not finish within $timeout" else "Dispatch did not start within $timeout",
)
