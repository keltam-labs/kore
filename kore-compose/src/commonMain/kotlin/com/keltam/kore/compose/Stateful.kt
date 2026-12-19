package com.keltam.kore.compose

import androidx.compose.runtime.Composable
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
 * El [Stateful] de la pantalla usa el ViewModel de su entrada si coinciden el [ViewModelStoreOwner] y la clase exacta
 * solicitada, y cualquier otro [Stateful] pide el suyo a Koin.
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
    StatefulContent<VM>(content = content) {
        val entry = LocalEntryViewModel.current
        if (entry != null && entry.owner === LocalViewModelStoreOwner.current && entry.model::class == VM::class) {
            entry.model as VM
        } else {
            koinViewModel<VM>()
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
        remember(key1 = preview) {
            StatefulScope<VM>(
                handler = PreviewHandler(
                    data = preview,
                    coroutineScope = coroutineScope,
                ),
            )
        }
    } else {
        val model = resolve()
        remember(key1 = model) {
            StatefulScope<VM>(handler = model)
        }
    }
    globalUiSubstates()?.invoke(scope)
    scope.content()
}
