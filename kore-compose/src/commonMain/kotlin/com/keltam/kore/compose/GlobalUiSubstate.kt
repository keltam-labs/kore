package com.keltam.kore.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * Los substates que puede mostrar cualquier pantalla: cómo se dibujan, declarado una sola vez para toda la app.
 * Cada [Stateful] de dentro de [GlobalUiSubstate] llama a [substates] con su propio [StatefulScope], así que cada
 * ViewModel los habilita sobre sí mismo, como cualquier substate (`ErrorDialog(message).enable()`).
 *
 * Es una clase y no un `object`: se crea donde la app quiera (con [GlobalUiSubstate], o como un `single` de Koin
 * que la raíz de la UI inyecta) y un test usa la suya.
 *
 * Lo que declara son diálogos y bottom sheets: se dibujan en una ventana aparte, así que no ocupan lugar en la
 * pantalla.
 */
public class GlobalUiSubstateStore(
    internal val substates: @Composable StatefulScope<*>.() -> Unit,
)

/** Hace que cada [Stateful] de [content] dibuje los substates de [store]. */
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
 * Hace que cada [Stateful] de [content] dibuje los substates de [substates], que se declaran aquí mismo:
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

/** Los substates globales que dibuja cada [Stateful], si la app declaró alguno. */
@Composable
internal fun globalUiSubstates(): (@Composable StatefulScope<*>.() -> Unit)? =
    LocalGlobalUiSubstateStore.current?.substates
