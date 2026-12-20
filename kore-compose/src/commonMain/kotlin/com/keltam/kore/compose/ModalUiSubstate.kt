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
 * Renders [content] in place with the value of substate [kClass] while enabled. Calls [onDismiss] whenever the view
 * model, screen or user closes it. For separate windows use [DialogUiSubstate] or [BottomSheetUiSubstate].
 */
@Composable
public fun <E : UiSubstate> StatefulScope<*>.ModalUiSubstate(
    kClass: KClass<E>,
    onDismiss: () -> Unit = {},
    content: @Composable (E) -> Unit,
) {
    // Changing the handler or class also cancels the previous sheet's closing animation.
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

/** Base for substates that open and close. See [ModalUiSubstate]. */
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

/** Content receiver for [DialogUiSubstate]. */
public interface UiSubstateDialogScope {
    /** Closes the dialog by disabling its substate. */
    public fun dismiss()
}

/**
 * Shows a dialog while substate [kClass] is enabled. Content receives the substate value and draws the background
 * and shape. `dismiss()` closes the dialog.
 *
 * @param isCancelable Allows Back or tapping outside to close the dialog and call [onCancel].
 * @param isFullScreen Whether to fill the window.
 * @param maxWidth For wider layouts such as two-column forms, fills the window width minus a margin up to
 * [maxWidth]. Defaults to the platform width.
 * @param onDismiss Called whenever the dialog closes for any reason.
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

/** Shows a dialog while substate [E] is enabled. See [DialogUiSubstate]. */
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

/** Wider dialog content fills the window minus a margin up to [maxWidth]. */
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
