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
 * Supplies [content] with a [StatefulScope] and its interactors (`uiState()`, `execUiIntent`, `OnUiEffect { }`,
 * substates, `OnInit { }`, `isLoading()`). The screen's [Stateful] reuses the back stack entry's view model when
 * both the [ViewModelStoreOwner] and the exact requested class match. Other calls resolve their view models through
 * Koin.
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
 * Inside a [ScreenPreview], uses preview state, substates and intents without requesting anything from Koin.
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

/** Instance reserved by the host for a specific back stack entry's screen. */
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
