package com.gucodero.kore.sample.notes

import com.gucodero.kore.KoreModule
import com.gucodero.kore.UiSubstate

/** El punto de entrada de la feature: Kore genera `NotesKore.koinModule`, con las dependencias de la feature. */
@KoreModule
class NotesKore

/** La señal que avisa que las notas cambiaron fuera de esta feature (`AppSignal`): la pantalla las vuelve a cargar. */
const val NOTES_CHANGED = "notes.changed"

/**
 * Un error que cualquier pantalla puede mostrar: un substate global. La app declara cómo se dibuja
 * (`GlobalUiSubstate`), y cada ViewModel lo habilita sobre sí mismo. En una app con varias features iría en un módulo
 * que todas comparten.
 */
data class ErrorNotice(val message: String) : UiSubstate
