package tutorial.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.keltam.kore.KoreScreen
import com.keltam.kore.compose.BottomSheetUiSubstate
import com.keltam.kore.compose.DialogUiSubstate
import com.keltam.kore.compose.OnInit
import com.keltam.kore.compose.OnUiEffect
import com.keltam.kore.compose.Stateful
import com.keltam.kore.compose.UiSubstateIsEnabled
import com.keltam.kore.compose.disableUiSubstate
import com.keltam.kore.compose.execUiIntent
import com.keltam.kore.compose.isLoading
import com.keltam.kore.compose.uiState
import com.keltam.kore.navigation.KoreNavHost

@Composable
fun TasksApp() = KoreNavHost(start = TasksRoute)

@KoreScreen(
    route = TasksRoute::class,
    deepLink = "tasks",
)
@Composable
internal fun TasksScreen() = Stateful<TasksViewModel> {
    val state by uiState()
    val loading by isLoading()
    val draftFocus = remember {
        FocusRequester()
    }

    OnInit { execUiIntent(intent = TasksIntent.Init) }
    OnUiEffect { effect ->
        when (effect) {
            TasksEffect.FocusDraft -> draftFocus.requestFocus()
        }
    }

    Column(
        modifier = Modifier.padding(all = 16.dp),
        verticalArrangement = Arrangement.spacedBy(space = 12.dp),
    ) {
        Button(onClick = { execUiIntent(intent = TasksIntent.OpenRefresh) }) {
            Text(text = "Abrir sincronización")
        }
        if (loading) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        UiSubstateIsEnabled<Failure> { failure ->
            Text(text = failure.message)
            Button(onClick = { execUiIntent(intent = TasksIntent.Reload) }) {
                Text(text = "Reintentar")
            }
            Button(onClick = { disableUiSubstate<Failure>() }) {
                Text(text = "Cerrar")
            }
        }
        UiSubstateIsEnabled<Notice> { notice ->
            Snackbar {
                Text(text = notice.message)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(space = 8.dp)) {
            OutlinedTextField(
                value = state.draft,
                onValueChange = { execUiIntent(intent = TasksIntent.Draft(title = it)) },
                label = {
                    Text(text = "Nueva tarea")
                },
                singleLine = true,
                modifier = Modifier.focusRequester(focusRequester = draftFocus),
            )
            Button(
                enabled = state.draft.isNotBlank(),
                onClick = { execUiIntent(intent = TasksIntent.Add) },
            ) {
                Text(text = "Agregar")
            }
        }
        LazyColumn {
            items(
                items = state.tasks,
                key = { it.id },
            ) { task ->
                Row(horizontalArrangement = Arrangement.spacedBy(space = 8.dp)) {
                    Text(
                        text = task.title,
                        modifier = Modifier.weight(weight = 1f),
                    )
                    Button(onClick = { execUiIntent(intent = TasksIntent.Edit(task = task)) }) {
                        Text(text = "Editar")
                    }
                    Button(onClick = { execUiIntent(intent = TasksIntent.AskDelete(task = task)) }) {
                        Text(text = "Borrar")
                    }
                }
            }
        }
    }

    DialogUiSubstate<ConfirmDelete> { confirm ->
        Surface {
            Column(modifier = Modifier.padding(all = 20.dp)) {
                Text(text = "¿Borrar «${confirm.task.title}»?")
                UiSubstateIsEnabled<Failure> {
                    Text(text = it.message)
                }
                Button(onClick = ::dismiss) {
                    Text(text = "Cancelar")
                }
                Button(onClick = { execUiIntent(intent = TasksIntent.Delete(id = confirm.task.id)) }) {
                    Text(text = "Borrar")
                }
            }
        }
    }
    BottomSheetUiSubstate<EditTask> { edit ->
        Surface(modifier = Modifier.fillMaxWidth()) {
            key(edit.task.id) {
                var title by remember { mutableStateOf(value = edit.task.title) }
                Column(modifier = Modifier.padding(all = 20.dp)) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = {
                            Text(text = "Título")
                        },
                        singleLine = true,
                    )
                    UiSubstateIsEnabled<Failure> {
                        Text(text = it.message)
                    }
                    Button(onClick = ::dismiss) {
                        Text(text = "Cancelar")
                    }
                    Button(
                        enabled = title.isNotBlank(),
                        onClick = {
                            execUiIntent(
                                intent = TasksIntent.Save(
                                    id = edit.task.id,
                                    title = title,
                                ),
                            )
                        },
                    ) {
                        Text(text = "Guardar")
                    }
                }
            }
        }
    }
}

@KoreScreen(
    route = RefreshRoute::class,
    deepLink = KoreScreen.NO_LINK,
)
@Composable
internal fun RefreshScreen() = Stateful<RefreshViewModel> {
    Column(
        modifier = Modifier.padding(all = 16.dp),
        verticalArrangement = Arrangement.spacedBy(space = 12.dp),
    ) {
        Button(onClick = { execUiIntent(intent = RefreshIntent.Request) }) {
            Text(text = "Recargar tareas")
        }
        Button(onClick = { execUiIntent(intent = RefreshIntent.Back) }) {
            Text(text = "Volver a tareas")
        }
    }
}
