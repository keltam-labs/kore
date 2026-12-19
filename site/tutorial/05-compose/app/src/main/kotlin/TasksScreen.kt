package tutorial.tasks

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.keltam.kore.compose.OnInit
import com.keltam.kore.compose.OnUiEffect
import com.keltam.kore.compose.Stateful
import com.keltam.kore.compose.execUiIntent
import com.keltam.kore.compose.uiState

@Composable
fun TasksApp() = Stateful<TasksViewModel> {
    val state by uiState()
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
                Text(text = task.title)
            }
        }
    }
}
