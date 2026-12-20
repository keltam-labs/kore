package com.keltam.kore.handler

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Runs one active job at a time in a [CoroutineScope]. Each call cancels the previous job including any pending
 * debounce and schedules only the latest job. For view model searches, `onStart` can update loading immediately and
 * `block` runs after the debounce.
 *
 * Call from `main` under the `KoreViewModel` threading rule. Concurrent callers could leave two jobs active because
 * access is unsynchronized. `condition` and `onStart` begin on the calling thread without dispatch. `block` uses the
 * [coroutineScope] dispatcher.
 */
public class SingleJobHandler(
    private val coroutineScope: CoroutineScope,
) {
    private var job: Job? = null

    /**
     * Cancels the previous job and schedules [block]. Call from the view model on `main`.
     *
     * @param condition Evaluated after cancellation. Returning `false` skips [onStart] and [block], leaving no
     * active job or pending search.
     * @param onStart Runs immediately before the debounce, for example to start loading.
     * @param debounce Delay between [onStart] and [block].
     * @param block Work canceled by a later invocation if still active.
     */
    public operator fun invoke(
        condition: suspend () -> Boolean = { true },
        onStart: suspend () -> Unit = {},
        debounce: Duration = 350.milliseconds,
        block: suspend () -> Unit,
    ) {
        job?.cancel()
        job = coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (!condition()) {
                return@launch
            }
            onStart()
            delay(duration = debounce)
            block()
        }
    }
}

/** Creates a [SingleJobHandler] bound to the view model lifecycle. */
public fun ViewModel.singleJobHandler(): SingleJobHandler = SingleJobHandler(coroutineScope = viewModelScope)
