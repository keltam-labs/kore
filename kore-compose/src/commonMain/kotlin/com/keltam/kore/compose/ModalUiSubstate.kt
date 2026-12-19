package com.keltam.kore.compose

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.keltam.kore.UiSubstate
import kotlin.reflect.KClass

/**
 * La base de los substates que se abren y se cierran: dibuja [content] con el valor del substate [kClass] mientras
 * está habilitado, y llama a [onDismiss] cada vez que se cierra (lo cierre el ViewModel, la pantalla o el usuario).
 * Se dibuja donde se declara; para un diálogo o un bottom sheet, que van en una ventana aparte, están
 * [DialogUiSubstate] y [BottomSheetUiSubstate].
 */
@Composable
public fun <E : UiSubstate> StatefulScope<*>.ModalUiSubstate(
    kClass: KClass<E>,
    onDismiss: () -> Unit = {},
    content: @Composable (E) -> Unit,
) {
    // El cambio de handler o clase también cancela el cierre animado de la hoja anterior.
    key(substateHandler, kClass) {
        val value by uiSubstate(kClass = kClass)
        val latestOnDismiss by rememberUpdatedState(newValue = onDismiss)
        var wasEnabled by remember { mutableStateOf(value = false) }
        LaunchedEffect(key1 = value == null) {
            if (wasEnabled && value == null) {
                latestOnDismiss()
            }
            wasEnabled = value != null
        }
        value?.let {
            content(it)
        }
    }
}

/** La base de los substates que se abren y se cierran; ver [ModalUiSubstate]. */
@Composable
public inline fun <reified E : UiSubstate> StatefulScope<*>.ModalUiSubstate(
    noinline onDismiss: () -> Unit = {},
    noinline content: @Composable (E) -> Unit,
) {
    ModalUiSubstate(
        kClass = E::class,
        onDismiss = onDismiss,
        content = content,
    )
}

/** El receptor del contenido de un [DialogUiSubstate]. */
public interface UiSubstateDialogScope {
    /** Cierra el diálogo: deshabilita su substate. */
    public fun dismiss()
}

/**
 * Un diálogo abierto mientras el substate [kClass] está habilitado; su contenido recibe el valor del substate.
 * `dismiss()` lo cierra. Kore no le pone fondo ni forma: los dibuja el contenido.
 *
 * @param isCancelable si se cierra con atrás o tocando fuera; al hacerlo, llama a [onCancel].
 * @param isFullScreen si ocupa toda la ventana.
 * @param maxWidth el ancho máximo cuando el de la plataforma se queda corto (un formulario de dos columnas): el
 * contenido llena el ancho de la ventana menos un margen, hasta [maxWidth]. Sin valor, el ancho de la plataforma.
 * @param onDismiss se llama cada vez que el diálogo se cierra, por la razón que sea.
 */
@Composable
public fun <E : UiSubstate> StatefulScope<*>.DialogUiSubstate(
    kClass: KClass<E>,
    isCancelable: Boolean = true,
    isFullScreen: Boolean = false,
    maxWidth: Dp = Dp.Unspecified,
    onDismiss: () -> Unit = {},
    onCancel: () -> Unit = {},
    content: @Composable UiSubstateDialogScope.(E) -> Unit,
) {
    ModalUiSubstate(
        kClass = kClass,
        onDismiss = onDismiss,
    ) { value ->
        val dialogScope = remember(key1 = kClass) {
            object : UiSubstateDialogScope {
                override fun dismiss() = disableUiSubstate(kClass = kClass)
            }
        }
        Dialog(
            onDismissRequest = {
                dialogScope.dismiss()
                onCancel()
            },
            properties = DialogProperties(
                dismissOnBackPress = isCancelable,
                dismissOnClickOutside = isCancelable,
                usePlatformDefaultWidth = !isFullScreen && !maxWidth.isSpecified,
            ),
        ) {
            when {
                isFullScreen -> Box(modifier = Modifier.fillMaxSize()) {
                    dialogScope.content(value)
                }
                maxWidth.isSpecified -> WideDialogBox(maxWidth = maxWidth) {
                    dialogScope.content(value)
                }
                else -> dialogScope.content(value)
            }
        }
    }
}

/** Un diálogo abierto mientras el substate [E] está habilitado; ver [DialogUiSubstate]. */
@Composable
public inline fun <reified E : UiSubstate> StatefulScope<*>.DialogUiSubstate(
    isCancelable: Boolean = true,
    isFullScreen: Boolean = false,
    maxWidth: Dp = Dp.Unspecified,
    noinline onDismiss: () -> Unit = {},
    noinline onCancel: () -> Unit = {},
    noinline content: @Composable UiSubstateDialogScope.(E) -> Unit,
) {
    DialogUiSubstate(
        kClass = E::class,
        isCancelable = isCancelable,
        isFullScreen = isFullScreen,
        maxWidth = maxWidth,
        onDismiss = onDismiss,
        onCancel = onCancel,
        content = content,
    )
}

/** El contenido de un diálogo más ancho que el de la plataforma: el ancho de la ventana menos un margen, hasta [maxWidth]. */
@Composable
private fun WideDialogBox(
    maxWidth: Dp,
    content: @Composable () -> Unit,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = WIDE_DIALOG_MARGIN),
    ) {
        Box(modifier = Modifier.widthIn(max = maxWidth)) {
            content()
        }
    }
}

private val WIDE_DIALOG_MARGIN = 24.dp
