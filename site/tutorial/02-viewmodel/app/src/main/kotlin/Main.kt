package tutorial

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.gucodero.kore.compose.OnInit
import com.gucodero.kore.compose.Stateful
import com.gucodero.kore.compose.execUiIntent
import com.gucodero.kore.compose.uiState
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin

fun main() {
    startKoin { modules(koreModules) }
    try {
        application {
            Window(onCloseRequest = ::exitApplication, title = "Tareas · Kore") {
                MaterialTheme {
                    Stateful<TasksViewModel> {
                        val state by uiState()
                        OnInit { execUiIntent(TasksIntent.Init) }
                        Column {
                            Text("Tareas")
                            state.tasks.forEach { Text(it.label) }
                        }
                    }
                }
            }
        }
    } finally {
        stopKoin()
    }
}
