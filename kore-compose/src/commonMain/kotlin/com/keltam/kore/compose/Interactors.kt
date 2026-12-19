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

/** El estado del ViewModel, que se recompone cuando cambia. */
@Composable
public fun <S : UiState, H : UiStateHandler<S>> StatefulScope<H>.uiState(): State<S> {
    @Suppress("UNCHECKED_CAST")
    val stateHandler = handler as UiStateHandler<S>
    return stateHandler.uiStateFlow.collectAsState()
}

/** Envía [intent] al ViewModel, como la pantalla: se atiende en su `@Action`. */
public fun <I : UiIntent, H : UiIntentHandler<I>> StatefulScope<H>.execUiIntent(intent: I) {
    @Suppress("UNCHECKED_CAST")
    (handler as UiIntentHandler<I>).execUiIntent(intent = intent)
}

/**
 * Recibe los efectos del ViewModel mientras la pantalla está en la composición. Los atiende de a uno y en el orden en
 * que se enviaron: un [handle] que suspende (una navegación) demora al siguiente, pero no lo cancela. Cada efecto se
 * entrega una sola vez, así que la pantalla tiene un solo `OnUiEffect`.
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
 * Recibe las órdenes del ViewModel mientras la pantalla está en la composición. Usa un solo [OnNavigation]
 * por pantalla: cada orden se aplica una vez y en orden. La espera es cancelable y conserva las órdenes pendientes.
 * Una vez retirada de la cola, la orden se aplica con [handle] sin suspender. KoreNavHost instala su propio consumidor.
 */
@Composable
public fun <VM : KoreViewModel<*, *, *>> StatefulScope<VM>.OnNavigation(handle: (NavCommand) -> Unit): Unit {
    val viewModel = handler as? KoreViewModel<*, *, *> ?: return
    viewModel.OnNavigation(handle = handle)
}

/** Recibe las órdenes de este ViewModel en un destino que ya lo obtuvo. */
@OptIn(KoreInternalApi::class)
@Composable
public fun KoreViewModel<*, *, *>.OnNavigation(handle: (NavCommand) -> Unit): Unit {
    check(value = !navigationHandledByHost) { "KoreNavHost ya aplica la navegación de este ViewModel" }
    val latestHandle by rememberUpdatedState(newValue = handle)
    LaunchedEffect(key1 = this) {
        navigationCommands.collect { latestHandle(it) }
    }
}

/** Si el ViewModel está cargando (`LoaderHandler.isLoading`), para dibujar el indicador. */
@Composable
public fun <H : LoaderHandler> StatefulScope<H>.isLoading(): State<Boolean> =
    (handler as LoaderHandler).isLoadingFlow.collectAsState()

/** El substate [kClass] del ViewModel: su valor si está habilitado, o `null`. */
@Composable
public fun <E : UiSubstate> StatefulScope<*>.uiSubstate(kClass: KClass<E>): State<E?> {
    val substates = substateHandler
    return remember(
        key1 = substates,
        key2 = kClass,
    ) { substates.observeUiSubstate(kClass = kClass) }.collectAsState()
}

/** El substate [E] del ViewModel: su valor si está habilitado, o `null`. */
@Composable
public inline fun <reified E : UiSubstate> StatefulScope<*>.uiSubstate(): State<E?> = uiSubstate(kClass = E::class)

/** Si el substate [kClass] está habilitado. */
@Composable
public fun <E : UiSubstate> StatefulScope<*>.uiSubstateIsEnabled(kClass: KClass<E>): State<Boolean> {
    val substate = uiSubstate(kClass = kClass)
    return remember(key1 = substate) { derivedStateOf { substate.value != null } }
}

/** Si el substate [E] está habilitado. */
@Composable
public inline fun <reified E : UiSubstate> StatefulScope<*>.uiSubstateIsEnabled(): State<Boolean> =
    uiSubstateIsEnabled(kClass = E::class)

/** Dibuja [content] con el valor del substate [E] mientras está habilitado, en el lugar donde se declara. */
@Composable
public inline fun <reified E : UiSubstate> StatefulScope<*>.UiSubstateIsEnabled(content: @Composable (E) -> Unit) {
    val substate by uiSubstate<E>()
    substate?.let {
        content(it)
    }
}

/**
 * Habilita el substate [kClass] con [value], desde la pantalla. Con [duration], se cierra solo al pasar ese tiempo.
 * Lo habitual es que lo habilite el ViewModel (`value.enable()`); desde la pantalla sirve para lo que no pasa por él.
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

/** Habilita el substate [E] con [value], desde la pantalla; con [duration], se cierra solo al pasar ese tiempo. */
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

/** Cierra el substate [kClass]. */
public fun <E : UiSubstate> StatefulScope<*>.disableUiSubstate(kClass: KClass<E>) {
    substateHandler.disableUiSubstate(kClass = kClass)
}

/** Cierra el substate [E]. */
public inline fun <reified E : UiSubstate> StatefulScope<*>.disableUiSubstate() {
    disableUiSubstate(kClass = E::class)
}

/** Cierra los substates habilitados a mano; los derivados del estado se vuelven a derivar. */
public fun StatefulScope<*>.disableAllUiSubstates() {
    substateHandler.disableAllUiSubstates()
}
