package tutorial

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.keltam.kore.compose.OnInit
import com.keltam.kore.compose.OnUiEffect
import com.keltam.kore.compose.Stateful
import com.keltam.kore.compose.execUiIntent
import com.keltam.kore.compose.uiState
import org.koin.core.context.stopKoin

fun main() {
    startKore()
    try {
        application {
            Window(
                onCloseRequest = ::exitApplication,
                title = "Tareas · Kore",
            ) {
                MaterialTheme {
                    Stateful<TasksViewModel> {
                        val state by uiState()
                        OnInit { execUiIntent(TasksIntent.Init) }
                        // Consumimos FocusDraft. El siguiente paso lo conecta al campo de texto.
                        OnUiEffect { }
                        Column {
                            Text("Tareas")
                            OutlinedTextField(
                                value = state.draft,
                                onValueChange = { execUiIntent(TasksIntent.Draft(it)) },
                                label = { Text("Nueva tarea") },
                            )
                            Button(
                                enabled = state.draft.isNotBlank(),
                                onClick = { execUiIntent(TasksIntent.Add) },
                            ) { Text("Agregar") }
                            state.tasks.forEach { Text(it.title) }
                        }
                    }
                }
            }
        }
    } finally {
        stopKoin()
    }
}
