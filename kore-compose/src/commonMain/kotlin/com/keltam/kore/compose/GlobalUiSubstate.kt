package com.keltam.kore.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Defines once how any screen in the app renders shared substates. Each [Stateful] inside [GlobalUiSubstate] invokes
 * [substates] with its own [StatefulScope]. Each view model enables them locally like any other substate
 * (`ErrorDialog(message).enable()`).
 *
 * The app can create an instance with [GlobalUiSubstate] or inject a Koin `single` at the UI root. Tests can create
 * their own instances. Dialogs and bottom sheets use separate windows and take up no space in the screen layout.
 */
public class GlobalUiSubstateStore(
    internal val substates: @Composable StatefulScope<*>.() -> Unit,
)

/** Makes each [Stateful] in [content] render substates from [store]. */
@Composable
public fun GlobalUiSubstate(
    store: GlobalUiSubstateStore,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        value = LocalGlobalUiSubstateStore provides store,
        content = content,
    )
}

/**
 * Makes each [Stateful] in [content] render the locally declared [substates].
 *
 * ```kotlin
 * GlobalUiSubstate(
 *     substates = { DialogUiSubstate<ErrorDialog> { error -> ErrorDialogContent(error.message, onClose = ::dismiss) } },
 * ) {
 *     AppNavigation()
 * }
 * ```
 */
@Composable
public fun GlobalUiSubstate(
    substates: @Composable StatefulScope<*>.() -> Unit,
    content: @Composable () -> Unit,
) {
    val latestSubstates by rememberUpdatedState(newValue = substates)
    val store = remember {
        GlobalUiSubstateStore { latestSubstates(this) }
    }
    GlobalUiSubstate(
        store = store,
        content = content,
    )
}

private val LocalGlobalUiSubstateStore = staticCompositionLocalOf<GlobalUiSubstateStore?> { null }

/** Global substates rendered by each [Stateful], if declared by the app. */
@Composable
internal fun globalUiSubstates(): (@Composable StatefulScope<*>.() -> Unit)? =
    LocalGlobalUiSubstateStore.current?.substates
