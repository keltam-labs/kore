package com.keltam.kore.compose

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.keltam.kore.UiSubstate
import kotlinx.coroutines.launch
import kotlin.reflect.KClass

/** El receptor del contenido de un [BottomSheetUiSubstate]. */
public interface UiSubstateBottomSheetScope {
    /** Cierra la hoja: la oculta con su animación y después deshabilita su substate. */
    public fun dismiss()
}

/**
 * Un bottom sheet abierto mientras el substate [kClass] está habilitado; su contenido recibe el valor del substate.
 * `dismiss()` lo oculta con su animación y lo cierra. La hoja no pinta fondo, forma ni asa: los dibuja el contenido.
 *
 * @param isCancelable si se cierra con atrás, tocando fuera o arrastrándola hacia abajo; al hacerlo, llama a
 * [onCancel]. Sin cancelar, abrirla y expandirla sigue siendo posible.
 * @param skipPartiallyExpanded si se abre expandida del todo, sin el estado intermedio.
 * @param onDismiss se llama cada vez que la hoja se cierra, por la razón que sea.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
public fun <E : UiSubstate> StatefulScope<*>.BottomSheetUiSubstate(
    kClass: KClass<E>,
    isCancelable: Boolean = true,
    skipPartiallyExpanded: Boolean = true,
    onDismiss: () -> Unit = {},
    onCancel: () -> Unit = {},
    content: @Composable UiSubstateBottomSheetScope.(E) -> Unit,
) {
    ModalUiSubstate(
        kClass = kClass,
        onDismiss = onDismiss,
    ) { value ->
        val focusManager = LocalFocusManager.current
        val cancelable by rememberUpdatedState(newValue = isCancelable)
        // La función es la misma en cada recomposición: si cambiara, el estado de la hoja se rehace oculto y la hoja
        // queda invisible. Al ocultarla el usuario, quita el foco para que se cierre el teclado.
        val confirmValueChange = remember {
            { target: SheetValue ->
                if (target == SheetValue.Hidden) {
                    if (cancelable) {
                        focusManager.clearFocus()
                    }
                    cancelable
                } else {
                    true
                }
            }
        }
        val sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = skipPartiallyExpanded,
            confirmValueChange = confirmValueChange,
        )
        val coroutineScope = rememberCoroutineScope()
        val sheetScope = remember(
            key1 = kClass,
            key2 = sheetState,
        ) {
            object : UiSubstateBottomSheetScope {
                override fun dismiss() {
                    coroutineScope.launch {
                        sheetState.hide()
                        disableUiSubstate(kClass = kClass)
                    }
                }
            }
        }
        ModalBottomSheet(
            onDismissRequest = {
                disableUiSubstate(kClass = kClass)
                onCancel()
            },
            sheetState = sheetState,
            shape = RectangleShape,
            containerColor = Color.Transparent,
            dragHandle = null,
            properties = ModalBottomSheetProperties(shouldDismissOnBackPress = isCancelable),
        ) {
            sheetScope.content(value)
        }
    }
}

/** Un bottom sheet abierto mientras el substate [E] está habilitado; ver [BottomSheetUiSubstate]. */
@Composable
public inline fun <reified E : UiSubstate> StatefulScope<*>.BottomSheetUiSubstate(
    isCancelable: Boolean = true,
    skipPartiallyExpanded: Boolean = true,
    noinline onDismiss: () -> Unit = {},
    noinline onCancel: () -> Unit = {},
    noinline content: @Composable UiSubstateBottomSheetScope.(E) -> Unit,
) {
    BottomSheetUiSubstate(
        kClass = E::class,
        isCancelable = isCancelable,
        skipPartiallyExpanded = skipPartiallyExpanded,
        onDismiss = onDismiss,
        onCancel = onCancel,
        content = content,
    )
}

/** El receptor del contenido de un [FlexModalUiSubstate]: lo común al diálogo y al bottom sheet. */
public interface UiSubstateFlexModalScope {
    /** Cierra el modal: en el bottom sheet, con su animación. */
    public fun dismiss()
}

/**
 * Un modal que se adapta al ancho de la ventana mientras el substate [kClass] está habilitado: un diálogo
 * ([DialogUiSubstate]) si la ventana mide al menos [dialogMinWidth], y un bottom sheet ([BottomSheetUiSubstate]) si
 * no. El contenido no sabe cuál lo aloja: recibe un [UiSubstateFlexModalScope].
 *
 * Mide la ventana y no el lugar donde se declara, porque el modal se dibuja en una ventana aparte. Si la ventana
 * cruza [dialogMinWidth] con el modal abierto, el substate sigue habilitado y el modal reaparece en la otra forma; el
 * estado que el contenido guarda con `remember` se pierde, porque es otra composición.
 *
 * @param maxWidth solo en la forma de diálogo; ver [DialogUiSubstate].
 */
@Composable
public fun <E : UiSubstate> StatefulScope<*>.FlexModalUiSubstate(
    kClass: KClass<E>,
    isCancelable: Boolean = true,
    dialogMinWidth: Dp = DEFAULT_DIALOG_MIN_WIDTH,
    maxWidth: Dp = Dp.Unspecified,
    onDismiss: () -> Unit = {},
    onCancel: () -> Unit = {},
    content: @Composable UiSubstateFlexModalScope.(E) -> Unit,
) {
    val windowWidth = with(receiver = LocalDensity.current) {
        LocalWindowInfo.current.containerSize.width
            .toDp()
    }
    if (windowWidth >= dialogMinWidth) {
        DialogUiSubstate(
            kClass = kClass,
            isCancelable = isCancelable,
            maxWidth = maxWidth,
            onDismiss = onDismiss,
            onCancel = onCancel,
        ) { value ->
            remember(key1 = this) { flexModalScope(dismiss = ::dismiss) }.content(value)
        }
    } else {
        BottomSheetUiSubstate(
            kClass = kClass,
            isCancelable = isCancelable,
            onDismiss = onDismiss,
            onCancel = onCancel,
        ) { value ->
            remember(key1 = this) { flexModalScope(dismiss = ::dismiss) }.content(value)
        }
    }
}

/** Un modal que se adapta al ancho de la ventana mientras el substate [E] está habilitado; ver [FlexModalUiSubstate]. */
@Composable
public inline fun <reified E : UiSubstate> StatefulScope<*>.FlexModalUiSubstate(
    isCancelable: Boolean = true,
    dialogMinWidth: Dp = DEFAULT_DIALOG_MIN_WIDTH,
    maxWidth: Dp = Dp.Unspecified,
    noinline onDismiss: () -> Unit = {},
    noinline onCancel: () -> Unit = {},
    noinline content: @Composable UiSubstateFlexModalScope.(E) -> Unit,
) {
    FlexModalUiSubstate(
        kClass = E::class,
        isCancelable = isCancelable,
        dialogMinWidth = dialogMinWidth,
        maxWidth = maxWidth,
        onDismiss = onDismiss,
        onCancel = onCancel,
        content = content,
    )
}

/** El ancho de ventana desde el que [FlexModalUiSubstate] es un diálogo: el de una tableta en vertical. */
public val DEFAULT_DIALOG_MIN_WIDTH: Dp = 600.dp

private fun flexModalScope(dismiss: () -> Unit): UiSubstateFlexModalScope = object : UiSubstateFlexModalScope {
    override fun dismiss() = dismiss()
}
