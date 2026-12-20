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

/** Content receiver for [BottomSheetUiSubstate]. */
public interface UiSubstateBottomSheetScope {
    /** Hides the sheet with an animation, then disables its substate. */
    public fun dismiss()
}

/**
 * Shows a bottom sheet while substate [kClass] is enabled. Content receives the substate value and draws the
 * background, shape and drag handle. `dismiss()` animates the sheet out and closes it.
 *
 * @param isCancelable Allows Back, tapping outside or swiping down to close the sheet and call [onCancel]. Opening
 * and expanding remain available when disabled.
 * @param skipPartiallyExpanded Opens fully expanded, skipping the intermediate state.
 * @param onDismiss Called whenever the sheet closes for any reason.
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
        // Keep the function stable across recompositions or the sheet state resets to hidden.
        // Clear focus when the user hides the sheet so the keyboard closes.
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

/** Shows a bottom sheet while substate [E] is enabled. See [BottomSheetUiSubstate]. */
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

/** Content receiver shared by the dialog and bottom sheet in [FlexModalUiSubstate]. */
public interface UiSubstateFlexModalScope {
    /** Closes the modal, animating the bottom sheet out if applicable. */
    public fun dismiss()
}

/**
 * While substate [kClass] is enabled, shows a [DialogUiSubstate] for windows at least [dialogMinWidth] wide and a
 * [BottomSheetUiSubstate] otherwise. Content receives a [UiSubstateFlexModalScope] in either case. The modal has its
 * own window, so sizing uses the window width instead of the space at the call site.
 *
 * Crossing [dialogMinWidth] keeps the substate enabled and reopens the modal in the other form. The new composition
 * loses values stored with `remember`.
 *
 * @param maxWidth Applies only to dialogs. See [DialogUiSubstate].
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

/** Shows an adaptive modal while substate [E] is enabled. See [FlexModalUiSubstate]. */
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

/** Minimum window width for [FlexModalUiSubstate] to use a dialog, roughly a tablet in portrait orientation. */
public val DEFAULT_DIALOG_MIN_WIDTH: Dp = 600.dp

private fun flexModalScope(dismiss: () -> Unit): UiSubstateFlexModalScope = object : UiSubstateFlexModalScope {
    override fun dismiss() = dismiss()
}
