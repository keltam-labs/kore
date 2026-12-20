package com.keltam.kore.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UiEffect
import com.keltam.kore.UiIntent
import com.keltam.kore.UiState
import com.keltam.kore.UiSubstate
import com.keltam.kore.handler.LoaderHandler
import com.keltam.kore.handler.UiEffectHandler
import com.keltam.kore.handler.UiIntentHandler
import com.keltam.kore.handler.UiStateHandler
import com.keltam.kore.navigation.NavCommand
import kotlin.reflect.KClass
import kotlin.time.Duration

/** View model state that triggers recomposition when it changes. */
@Composable
public fun <S : UiState, H : UiStateHandler<S>> StatefulScope<H>.uiState(): State<S> {
    @Suppress("UNCHECKED_CAST")
    val stateHandler = handler as UiStateHandler<S>
    return stateHandler.uiStateFlow.collectAsState()
}

/** Sends [intent] to the view model for its `@Action` to handle, just as the screen does. */
public fun <I : UiIntent, H : UiIntentHandler<I>> StatefulScope<H>.execUiIntent(intent: I) {
    @Suppress("UNCHECKED_CAST")
    (handler as UiIntentHandler<I>).execUiIntent(intent = intent)
}

/**
 * Collects view model effects while the screen is in the composition. Handles them sequentially in send order. A
 * suspending [handle], such as navigation, delays the next effect without canceling it. Each effect is delivered
 * once, so use one `OnUiEffect` per screen.
 */
@Composable
public fun <E : UiEffect, H : UiEffectHandler<E>> StatefulScope<H>.OnUiEffect(handle: suspend (E) -> Unit) {
    @Suppress("UNCHECKED_CAST")
    val effectHandler = handler as UiEffectHandler<E>
    val latestHandle by rememberUpdatedState(newValue = handle)
    LaunchedEffect(key1 = effectHandler) {
        effectHandler.collectUiEffects { latestHandle(it) }
    }
}

/**
 * Collects view model navigation commands while the screen is in the composition. Use one [OnNavigation] per screen
 * to apply each command once in order. Canceling the wait preserves pending commands. After dequeueing, [handle]
 * runs without suspending. KoreNavHost installs its own consumer.
 */
@Composable
public fun <VM : KoreViewModel<*, *, *>> StatefulScope<VM>.OnNavigation(handle: (NavCommand) -> Unit): Unit {
    val viewModel = handler as? KoreViewModel<*, *, *> ?: return
    viewModel.OnNavigation(handle = handle)
}

/** Collects commands from a view model the destination already holds. */
@OptIn(KoreInternalApi::class)
@Composable
public fun KoreViewModel<*, *, *>.OnNavigation(handle: (NavCommand) -> Unit): Unit {
    check(value = !navigationHandledByHost) { "KoreNavHost already handles navigation for this view model" }
    val latestHandle by rememberUpdatedState(newValue = handle)
    LaunchedEffect(key1 = this) {
        navigationCommands.collect { latestHandle(it) }
    }
}

/** Indicates whether to show the loading indicator (`LoaderHandler.isLoading`). */
@Composable
public fun <H : LoaderHandler> StatefulScope<H>.isLoading(): State<Boolean> =
    (handler as LoaderHandler).isLoadingFlow.collectAsState()

/** Current value of view model substate [kClass], or `null` when disabled. */
@Composable
public fun <E : UiSubstate> StatefulScope<*>.uiSubstate(kClass: KClass<E>): State<E?> {
    val substates = substateHandler
    return remember(
        key1 = substates,
        key2 = kClass,
    ) { substates.observeUiSubstate(kClass = kClass) }.collectAsState()
}

/** Current value of view model substate [E], or `null` when disabled. */
@Composable
public inline fun <reified E : UiSubstate> StatefulScope<*>.uiSubstate(): State<E?> = uiSubstate(kClass = E::class)

/** Whether substate [kClass] is enabled. */
@Composable
public fun <E : UiSubstate> StatefulScope<*>.uiSubstateIsEnabled(kClass: KClass<E>): State<Boolean> {
    val substate = uiSubstate(kClass = kClass)
    return remember(key1 = substate) { derivedStateOf { substate.value != null } }
}

/** Whether substate [E] is enabled. */
@Composable
public inline fun <reified E : UiSubstate> StatefulScope<*>.uiSubstateIsEnabled(): State<Boolean> =
    uiSubstateIsEnabled(kClass = E::class)

/** Renders [content] in place with the value of substate [E] while enabled. */
@Composable
public inline fun <reified E : UiSubstate> StatefulScope<*>.UiSubstateIsEnabled(content: @Composable (E) -> Unit) {
    val substate by uiSubstate<E>()
    substate?.let {
        content(it)
    }
}

/**
 * Enables substate [kClass] with [value] from the screen, optionally closing it after [duration]. Typically the view
 * model calls `value.enable()`. Use this for screen-local interactions.
 */
public fun <E : UiSubstate> StatefulScope<*>.enableUiSubstate(
    kClass: KClass<E>,
    value: E,
    duration: Duration? = null,
) {
    if (duration == null) {
        substateHandler.enableUiSubstate(
            kClass = kClass,
            value = value,
        )
    } else {
        substateHandler.enableUiSubstate(
            kClass = kClass,
            value = value,
            duration = duration,
        )
    }
}

/** Enables substate [E] with [value] from the screen, optionally closing it after [duration]. */
public inline fun <reified E : UiSubstate> StatefulScope<*>.enableUiSubstate(
    value: E,
    duration: Duration? = null,
) {
    enableUiSubstate(
        kClass = E::class,
        value = value,
        duration = duration,
    )
}

/** Closes substate [kClass]. */
public fun <E : UiSubstate> StatefulScope<*>.disableUiSubstate(kClass: KClass<E>) {
    substateHandler.disableUiSubstate(kClass = kClass)
}

/** Closes substate [E]. */
public inline fun <reified E : UiSubstate> StatefulScope<*>.disableUiSubstate() {
    disableUiSubstate(kClass = E::class)
}

/** Closes manually enabled substates and recomputes derived ones. */
public fun StatefulScope<*>.disableAllUiSubstates() {
    substateHandler.disableAllUiSubstates()
}
