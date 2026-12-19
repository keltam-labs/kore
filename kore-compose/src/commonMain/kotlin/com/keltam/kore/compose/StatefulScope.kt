package com.keltam.kore.compose

import androidx.compose.runtime.Stable
import com.keltam.kore.handler.UiSubstateHandler

/**
 * El receptor del contenido de [Stateful]: une la pantalla con su ViewModel. [H] es el tipo del ViewModel, y los
 * interactores lo usan para tipar lo que devuelven: con `Stateful<SessionViewModel>`, `uiState()` es un
 * `State<SessionUiState>` y `execUiIntent` solo acepta un `SessionUiIntent`.
 *
 * El handler real es el ViewModel o, dentro de un [ScreenPreview], uno de preview con los mismos handlers: por eso se
 * guarda como `Any` y cada interactor lo trata como el handler que necesita.
 */
@Stable
public class StatefulScope<H : Any> internal constructor(
    internal val handler: Any,
)

/** Los substates del ViewModel, o un error que dice que no los tiene. */
internal val StatefulScope<*>.substateHandler: UiSubstateHandler
    get() = handler as? UiSubstateHandler
        ?: error(
            message = "${handler::class.simpleName} no implementa UiSubstateHandler: " +
                "los substates necesitan un KoreViewModel",
        )
