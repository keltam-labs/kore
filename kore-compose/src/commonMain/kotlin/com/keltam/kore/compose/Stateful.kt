package com.keltam.kore.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import com.keltam.kore.KoreInternalApi
import org.koin.compose.viewmodel.koinViewModel

/**
 * Una pantalla con su ViewModel: usa el de la entrada o lo pide a Koin y le da a [content] un [StatefulScope] con los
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
@OptIn(KoreInternalApi::class)
@Composable
public inline fun <reified VM : ViewModel> Stateful(noinline content: @Composable StatefulScope<VM>.() -> Unit) {
    StatefulContent<VM>(content) {
        val entry = LocalEntryViewModel.current
        if (entry == null) {
            koinViewModel<VM>()
        } else {
            val (route, model) = entry
            check(model is VM) {
                "[Kore] $route resuelve ${model::class.simpleName}, pero Stateful pide ${VM::class.simpleName}"
            }
            model
        }
    }
}

/** Ruta e instancia que comparte el host con el contenido de la entrada. */
@KoreInternalApi
public val LocalEntryViewModel: ProvidableCompositionLocal<Pair<String, ViewModel>?> =
    staticCompositionLocalOf { null }

@PublishedApi
@Composable
internal fun <VM : ViewModel> StatefulContent(
    content: @Composable StatefulScope<VM>.() -> Unit,
    resolve: @Composable () -> VM,
) {
    val preview = screenPreviewData()
    val scope = if (preview != null) {
        val coroutineScope = rememberCoroutineScope()
        remember(preview) { StatefulScope<VM>(PreviewHandler(preview, coroutineScope)) }
    } else {
        val model = resolve()
        remember(model) { StatefulScope<VM>(model) }
    }
    globalUiSubstates()?.invoke(scope)
    scope.content()
}
