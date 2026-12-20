package com.keltam.kore.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import com.keltam.kore.handler.UiStateHandler
import kotlinx.coroutines.CoroutineScope

/**
 * Runs [block] once per view model when the screen first enters the composition. Returning with the same view model
 * skips initialization. Typically sends the initial load intent with `OnInit {
 * execUiIntent(SessionUiIntent.Initialization) }`.
 *
 * Initialization completes when [block] returns. Leaving the composition earlier retries on the next visit. Like
 * state, the flag lives in memory, so process recreation initializes a new view model. Skipped inside
 * [ScreenPreview].
 */
@Composable
public fun <H : UiStateHandler<*>> StatefulScope<H>.OnInit(block: suspend CoroutineScope.() -> Unit) {
    if (isPreview()) {
        return
    }
    val stateHandler = handler as UiStateHandler<*>
    val latestBlock by rememberUpdatedState(newValue = block)
    LaunchedEffect(key1 = stateHandler) {
        if (!stateHandler.isInitialized) {
            latestBlock()
            stateHandler.markInitialized()
        }
    }
}
