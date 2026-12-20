package com.keltam.kore.sample.notes

import com.keltam.kore.UiSubstate

/**
 * Any screen can show this error. The app renders the global substate with `GlobalUiSubstate`, and each
 * ViewModel enables it on itself. Apps with multiple features can put it in a shared module.
 */
data class ErrorNotice(
    val message: String,
) : UiSubstate
