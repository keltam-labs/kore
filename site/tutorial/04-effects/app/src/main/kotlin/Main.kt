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
                title = "Tasks · Kore",
            ) {
                MaterialTheme {
                    Stateful<TasksViewModel> {
                        val state by uiState()
                        OnInit { execUiIntent(intent = TasksIntent.Init) }
                        // Consume FocusDraft here. The next step connects it to the text field.
                        OnUiEffect { }
                        Column {
                            Text(text = "Tasks")
                            OutlinedTextField(
                                value = state.draft,
                                onValueChange = { execUiIntent(intent = TasksIntent.Draft(title = it)) },
                                label = { Text(text = "New task") },
                            )
                            Button(
                                enabled = state.draft.isNotBlank(),
                                onClick = { execUiIntent(intent = TasksIntent.Add) },
                            ) { Text(text = "Add") }
                            state.tasks.forEach { Text(text = it.title) }
                        }
                    }
                }
            }
        }
    } finally {
        stopKoin()
    }
}
