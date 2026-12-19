package com.keltam.kore.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.keltam.kore.KoreInternalApi
import org.koin.compose.viewmodel.koinViewModel

/**
 * Una pantalla con su ViewModel: usa el de la entrada o lo pide a Koin y le da a [content] un [StatefulScope] con los
 * interactores (`uiState()`, `execUiIntent`, `OnUiEffect { }`, los substates, `OnInit { }`, `isLoading()`).
 *
 * El primer [Stateful] con el mismo [ViewModelStoreOwner] que la entrada comprueba el tipo del ViewModel
 * y usa esa instancia. Los [Stateful] de su contenido y los de un NavHost con otro owner lo piden a Koin.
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
    val entry = LocalEntryViewModel.current
    if (entry == null || entry.owner !== LocalViewModelStoreOwner.current) {
        StatefulContent<VM>(content) { koinViewModel<VM>() }
        return
    }
    CompositionLocalProvider(LocalEntryViewModel provides null) {
        StatefulContent<VM>(content) {
            val model = entry.model
            check(model is VM) {
                "[Kore] ${entry.route} resuelve ${model::class.simpleName}, pero Stateful pide ${VM::class.simpleName}"
            }
            model
        }
    }
}

/** Instancia que el host reserva para la pantalla de una entrada concreta. */
@KoreInternalApi
public class EntryViewModel(
    public val route: String,
    public val model: ViewModel,
    public val owner: ViewModelStoreOwner,
)

@KoreInternalApi
public val LocalEntryViewModel: ProvidableCompositionLocal<EntryViewModel?> = staticCompositionLocalOf { null }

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
