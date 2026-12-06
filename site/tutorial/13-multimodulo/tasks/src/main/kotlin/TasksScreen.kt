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
import com.gucodero.kore.compose.BottomSheetUiSubstate
import com.gucodero.kore.compose.DialogUiSubstate
import com.gucodero.kore.compose.OnInit
import com.gucodero.kore.compose.OnUiEffect
import com.gucodero.kore.compose.Stateful
import com.gucodero.kore.compose.UiSubstateIsEnabled
import com.gucodero.kore.compose.disableUiSubstate
import com.gucodero.kore.compose.execUiIntent
import com.gucodero.kore.compose.isLoading
import com.gucodero.kore.compose.uiState

@Composable
fun TasksApp() = Stateful<TasksViewModel> {
    val state by uiState()
    val loading by isLoading()
    val draftFocus = remember { FocusRequester() }
    var showRefresh by remember { mutableStateOf(false) }

    OnInit { execUiIntent(TasksIntent.Init) }
    OnUiEffect { effect ->
        when (effect) {
            TasksEffect.FocusDraft -> if (!showRefresh) draftFocus.requestFocus()
        }
    }

    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(onClick = { showRefresh = !showRefresh }) {
            Text(if (showRefresh) "Volver a tareas" else "Abrir sincronización")
        }
        if (showRefresh) {
            RefreshScreen()
        } else {
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            UiSubstateIsEnabled<Failure> { failure ->
                Text(failure.message)
                Button(enabled = !loading, onClick = { execUiIntent(TasksIntent.Reload) }) { Text("Reintentar") }
                Button(onClick = { disableUiSubstate<Failure>() }) { Text("Cerrar") }
            }
            UiSubstateIsEnabled<Notice> { notice -> Snackbar { Text(notice.message) } }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = state.draft,
                    onValueChange = { execUiIntent(TasksIntent.Draft(it)) },
                    label = { Text("Nueva tarea") },
                    singleLine = true,
                    modifier = Modifier.focusRequester(draftFocus),
                )
                Button(
                    enabled = !loading && state.draft.isNotBlank(),
                    onClick = { execUiIntent(TasksIntent.Add) },
                ) { Text("Agregar") }
            }
            LazyColumn {
                items(state.tasks, key = { it.id }) { task ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(task.title, Modifier.weight(1f))
                        Button(enabled = !loading, onClick = { execUiIntent(TasksIntent.Edit(task)) }) { Text("Editar") }
                        Button(enabled = !loading, onClick = { execUiIntent(TasksIntent.AskDelete(task)) }) { Text("Borrar") }
                    }
                }
            }
        }
    }

    DialogUiSubstate<ConfirmDelete> { confirm ->
        Surface {
            Column(Modifier.padding(20.dp)) {
                Text("¿Borrar «${confirm.task.title}»?")
                Button(onClick = ::dismiss) { Text("Cancelar") }
                Button(enabled = !loading, onClick = { execUiIntent(TasksIntent.Delete(confirm.task.id)) }) {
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
                    OutlinedTextField(title, { title = it }, label = { Text("Título") }, singleLine = true)
                    Button(onClick = ::dismiss) { Text("Cancelar") }
                    Button(
                        enabled = !loading && title.isNotBlank(),
                        onClick = { execUiIntent(TasksIntent.Save(edit.task.id, title)) },
                    ) { Text("Guardar") }
                }
            }
        }
    }
}

@Composable
private fun RefreshScreen() = Stateful<RefreshViewModel> {
    val state by uiState()
    Text("Solicitudes de recarga: ${state.requests}")
    Button(onClick = { execUiIntent(RefreshIntent.Request) }) { Text("Recargar tareas") }
}
