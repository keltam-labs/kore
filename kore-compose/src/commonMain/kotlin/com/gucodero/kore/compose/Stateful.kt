package com.gucodero.kore.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.ViewModel
import org.koin.compose.viewmodel.koinViewModel

/**
 * Una pantalla con su ViewModel: lo pide a Koin con `koinViewModel()` y le da a [content] un [StatefulScope] con los
 * interactores (`uiState()`, `execUiIntent`, `OnUiEffect { }`, los substates, `OnInit { }`, `isLoading()`).
 *
 * ```kotlin
 * @Composable
 * fun SessionScreen() = Stateful<SessionViewModel> {
 *     val state by uiState()
 *     OnInit { execUiIntent(SessionUiIntent.Initialization) }
 *     OnUiEffect { effect -> … }
 *     DialogUiSubstate<SessionUiSubstate.ConfirmClose> { … }
 * }
 * ```
 *
 * Dentro de un [ScreenPreview] no pide nada a Koin: usa el estado, los substates y los intents de la preview.
 */
@Composable
public inline fun <reified VM : ViewModel> Stateful(noinline content: @Composable StatefulScope<VM>.() -> Unit) {
    Stateful(handlerFactory = { koinViewModel<VM>() }, content = content)
}

/**
 * Como `Stateful<VM> { }`, con el ViewModel (o cualquier objeto con los handlers de Kore) que da [handlerFactory]: un
 * test, o un ViewModel que no viene de Koin. Dentro de un [ScreenPreview], [handlerFactory] no se llama.
 *
 * También dibuja los substates globales de la app ([GlobalUiSubstate]) con este ViewModel.
 */
@Composable
public fun <H : Any> Stateful(
    handlerFactory: @Composable () -> H,
    content: @Composable StatefulScope<H>.() -> Unit,
) {
    val scope = rememberStatefulScope(handlerFactory)
    globalUiSubstates()?.invoke(scope)
    scope.content()
}

@Composable
private fun <H : Any> rememberStatefulScope(handlerFactory: @Composable () -> H): StatefulScope<H> {
    val preview = screenPreviewData()
    return if (preview != null) {
        val coroutineScope = rememberCoroutineScope()
        remember(preview) { StatefulScope(PreviewHandler(preview, coroutineScope)) }
    } else {
        val handler = handlerFactory()
        remember(handler) { StatefulScope(handler) }
    }
}
