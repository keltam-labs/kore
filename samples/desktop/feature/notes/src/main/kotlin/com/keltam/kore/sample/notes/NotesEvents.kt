package com.keltam.kore.sample.notes

import com.keltam.kore.UiSubstate

/**
 * Un error que cualquier pantalla puede mostrar: un substate global. La app declara cómo se dibuja
 * (`GlobalUiSubstate`), y cada ViewModel lo habilita sobre sí mismo. En una app con varias features iría en un módulo
 * que todas comparten.
 */
data class ErrorNotice(
    val message: String,
) : UiSubstate
