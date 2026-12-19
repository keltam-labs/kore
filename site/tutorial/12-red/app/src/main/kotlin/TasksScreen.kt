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

    OnInit { execUiIntent(TasksIntent.Init) }
    OnUiEffect { effect ->
        when (effect) {
            TasksEffect.FocusDraft -> draftFocus.requestFocus()
        }
    }

    Column(
        Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Button(onClick = { execUiIntent(TasksIntent.OpenRefresh) }) {
            Text("Abrir sincronización")
        }
        if (loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        UiSubstateIsEnabled<Failure> { failure ->
            Text(failure.message)
            Button(onClick = { execUiIntent(TasksIntent.Reload) }) {
                Text("Reintentar")
            }
            Button(onClick = { disableUiSubstate<Failure>() }) {
                Text("Cerrar")
            }
        }
        UiSubstateIsEnabled<Notice> { notice ->
            Snackbar {
                Text(notice.message)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.draft,
                onValueChange = { execUiIntent(TasksIntent.Draft(it)) },
                label = {
                    Text("Nueva tarea")
                },
                singleLine = true,
                modifier = Modifier.focusRequester(draftFocus),
            )
            Button(
                enabled = state.draft.isNotBlank(),
                onClick = { execUiIntent(TasksIntent.Add) },
            ) {
                Text("Agregar")
            }
        }
        LazyColumn {
            items(
                state.tasks,
                key = { it.id },
            ) { task ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(task.title, Modifier.weight(1f))
                    Button(onClick = { execUiIntent(TasksIntent.Edit(task)) }) {
                        Text("Editar")
                    }
                    Button(onClick = { execUiIntent(TasksIntent.AskDelete(task)) }) {
                        Text("Borrar")
                    }
                }
            }
        }
    }

    DialogUiSubstate<ConfirmDelete> { confirm ->
        Surface {
            Column(Modifier.padding(20.dp)) {
                Text("¿Borrar «${confirm.task.title}»?")
                UiSubstateIsEnabled<Failure> {
                    Text(it.message)
                }
                Button(onClick = ::dismiss) {
                    Text("Cancelar")
                }
                Button(onClick = { execUiIntent(TasksIntent.Delete(confirm.task.id)) }) {
                    Text("Borrar")
                }
            }
        }
    }
    BottomSheetUiSubstate<EditTask> { edit ->
        Surface(Modifier.fillMaxWidth()) {
            key(edit.task.id) {
                var title by remember { mutableStateOf(edit.task.title) }
                Column(Modifier.padding(20.dp)) {
                    OutlinedTextField(
                        title,
                        { title = it },
                        label = {
                            Text("Título")
                        },
                        singleLine = true,
                    )
                    UiSubstateIsEnabled<Failure> {
                        Text(it.message)
                    }
                    Button(onClick = ::dismiss) {
                        Text("Cancelar")
                    }
                    Button(
                        enabled = title.isNotBlank(),
                        onClick = { execUiIntent(TasksIntent.Save(edit.task.id, title)) },
                    ) {
                        Text("Guardar")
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
        Modifier.padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Button(onClick = { execUiIntent(RefreshIntent.Request) }) {
            Text("Recargar tareas")
        }
        Button(onClick = { execUiIntent(RefreshIntent.Back) }) {
            Text("Volver a tareas")
        }
    }
}
