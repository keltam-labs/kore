package com.keltam.kore.compose

import androidx.compose.runtime.Stable
import com.keltam.kore.handler.UiSubstateHandler

/**
 * Content receiver for [Stateful] connecting the screen to its view model. Interactors use the view model type [H]
 * for type safety. With `Stateful<SessionViewModel>`, `uiState()` returns `State<SessionUiState>` and `execUiIntent`
 * accepts only `SessionUiIntent`.
 *
 * The underlying handler can be the view model or a preview substitute inside [ScreenPreview]. Each interactor casts
 * the stored `Any` to its required handler.
 */
@Stable
public class StatefulScope<H : Any> internal constructor(
    internal val handler: Any,
)

/** View model substates or an error if the view model lacks them. */
internal val StatefulScope<*>.substateHandler: UiSubstateHandler
    get() = handler as? UiSubstateHandler
        ?: error(
            message = "${handler::class.simpleName} does not implement UiSubstateHandler: " +
                "substates require a KoreViewModel",
        )
