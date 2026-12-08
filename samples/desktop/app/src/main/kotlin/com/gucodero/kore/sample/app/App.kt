package com.gucodero.kore.sample.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.NavHostController
import com.gucodero.kore.Action
import com.gucodero.kore.KoreModel
import com.gucodero.kore.KoreViewModel
import com.gucodero.kore.UiEffect
import com.gucodero.kore.UiIntent
import com.gucodero.kore.UiState
import com.gucodero.kore.navigation.NavigateWithKore
import com.gucodero.kore.navigation.Navigator
import com.gucodero.kore.sample.notes.AboutRoute
import org.koin.compose.viewmodel.koinViewModel
import androidx.navigation.compose.rememberNavController
import com.gucodero.kore.compose.DialogUiSubstate
import com.gucodero.kore.compose.GlobalUiSubstate
import com.gucodero.kore.navigation.KoreNavHost
import com.gucodero.kore.navigation.KoreShell
import com.gucodero.kore.sample.notes.NotesShell
import com.gucodero.kore.sample.notes.ErrorNotice
import com.gucodero.kore.sample.notes.NotesRoute

/**
 * La raíz de la UI: el tema, los substates globales (el diálogo de [ErrorNotice], que cualquier pantalla puede
 * mostrar) y la navegación entre las pantallas.
 */
@Composable
internal fun App(
    navController: NavHostController = rememberNavController(),
    chat: @Composable BoxScope.() -> Unit = {},
) = MaterialTheme {
    GlobalUiSubstate(
        substates = {
            DialogUiSubstate<ErrorNotice> { notice ->
                Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 6.dp) {
                    Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text("No se pudo", style = MaterialTheme.typography.headlineSmall)
                        Text(notice.message)
                        TextButton(onClick = ::dismiss, modifier = Modifier.align(Alignment.End)) { Text("Entendido") }
                    }
                }
            }
        },
    ) {
        Surface {
            Box(Modifier.fillMaxSize()) {
                KoreNavHost(start = NotesRoute, navController = navController)
                chat()
            }
        }
    }
}

@KoreShell(NotesShell::class)
@Composable
internal fun NotesSidebar(
    content: @Composable () -> Unit,
    viewModel: NotesMenuViewModel = koinViewModel(),
) {
    viewModel.NavigateWithKore()
    Row {
        Surface(Modifier.width(128.dp).fillMaxHeight(), tonalElevation = 3.dp) {
            Column(Modifier.padding(12.dp)) {
                TextButton(onClick = { viewModel.execUiIntent(NotesMenuIntent.OpenNotes) }) { Text("Inicio") }
                TextButton(onClick = { viewModel.execUiIntent(NotesMenuIntent.OpenAbout) }) { Text("Acerca de") }
            }
        }
        Box(Modifier.weight(1f)) { content() }
    }
}

internal data object NotesMenuState : UiState

internal sealed interface NotesMenuIntent : UiIntent {
    data object OpenNotes : NotesMenuIntent
    data object OpenAbout : NotesMenuIntent
}

@KoreModel
internal class NotesMenuViewModel(handle: SavedStateHandle) : KoreViewModel<NotesMenuState, NotesMenuIntent, UiEffect>(
    savedStateHandle = handle,
    defaultUiState = { NotesMenuState },
) {
    @Action(NotesMenuIntent.OpenNotes::class, navigatesTo = [NotesRoute::class])
    fun openNotes(nav: Navigator) {
        nav.navigate(NotesRoute) { restoreStack() }
    }

    @Action(NotesMenuIntent.OpenAbout::class, navigatesTo = [AboutRoute::class])
    fun openAbout(nav: Navigator) {
        nav.navigate(AboutRoute) { restoreStack() }
    }
}
