package com.keltam.kore.sample.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import com.keltam.kore.Action
import com.keltam.kore.KoreModel
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UiEffect
import com.keltam.kore.UiIntent
import com.keltam.kore.UiState
import com.keltam.kore.compose.DialogUiSubstate
import com.keltam.kore.compose.GlobalUiSubstate
import com.keltam.kore.navigation.KoreNavHost
import com.keltam.kore.navigation.KoreShell
import com.keltam.kore.navigation.NavigateWithKore
import com.keltam.kore.navigation.Navigator
import com.keltam.kore.sample.notes.AboutRoute
import com.keltam.kore.sample.notes.ErrorNotice
import com.keltam.kore.sample.notes.NotesRoute
import com.keltam.kore.sample.notes.NotesShell
import org.koin.compose.viewmodel.koinViewModel

internal object AppTags {
    const val HOME = "app.home"

    const val ABOUT = "app.about"

    const val DISMISS = "app.dismiss"
}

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
                Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    tonalElevation = 6.dp,
                ) {
                    Column(
                        modifier = Modifier.padding(all = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(space = 16.dp),
                    ) {
                        Text(
                            text = "No se pudo",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(text = notice.message)
                        TextButton(
                            onClick = ::dismiss,
                            modifier = Modifier
                                .align(alignment = Alignment.End)
                                .testTag(tag = AppTags.DISMISS),
                        ) {
                            Text(text = "Entendido")
                        }
                    }
                }
            }
        },
    ) {
        Surface {
            Box(modifier = Modifier.fillMaxSize()) {
                KoreNavHost(
                    start = NotesRoute,
                    navController = navController,
                )
                chat()
            }
        }
    }
}

@KoreShell(key = NotesShell::class)
@Composable
internal fun NotesSidebar(
    content: @Composable () -> Unit,
    viewModel: NotesMenuViewModel = koinViewModel(),
) {
    viewModel.NavigateWithKore()
    Row {
        Surface(
            modifier = Modifier
                .width(width = 128.dp)
                .fillMaxHeight(),
            tonalElevation = 3.dp,
        ) {
            Column(modifier = Modifier.padding(all = 12.dp)) {
                TextButton(
                    onClick = { viewModel.execUiIntent(intent = NotesMenuIntent.OpenNotes) },
                    modifier = Modifier.testTag(tag = AppTags.HOME),
                ) {
                    Text(text = "Inicio")
                }
                TextButton(
                    onClick = { viewModel.execUiIntent(intent = NotesMenuIntent.OpenAbout) },
                    modifier = Modifier.testTag(tag = AppTags.ABOUT),
                ) {
                    Text(text = "Acerca de")
                }
            }
        }
        Box(modifier = Modifier.weight(weight = 1f)) {
            content()
        }
    }
}

internal data object NotesMenuState : UiState

internal sealed interface NotesMenuIntent : UiIntent {
    data object OpenNotes : NotesMenuIntent

    data object OpenAbout : NotesMenuIntent
}

@KoreModel
internal class NotesMenuViewModel(
    handle: SavedStateHandle,
) : KoreViewModel<NotesMenuState, NotesMenuIntent, UiEffect>(
    savedStateHandle = handle,
    defaultUiState = { NotesMenuState },
) {
    @Action(
        NotesMenuIntent.OpenNotes::class,
        navigatesTo = [NotesRoute::class],
    )
    fun openNotes(nav: Navigator) {
        nav.navigate(route = NotesRoute) { restoreStack() }
    }

    @Action(
        NotesMenuIntent.OpenAbout::class,
        navigatesTo = [AboutRoute::class],
    )
    fun openAbout(nav: Navigator) {
        nav.navigate(route = AboutRoute) { restoreStack() }
    }
}
