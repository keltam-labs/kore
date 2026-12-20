package com.keltam.kore

/**
 * Marker for one-off effects from the view model to the UI, such as navigation, returning a result or moving focus.
 * Persistent elements such as dialogs and snackbars use [UiSubstate].
 */
public interface UiEffect
