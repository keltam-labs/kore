package tutorial

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import org.koin.core.context.stopKoin
import tutorial.tasks.TasksApp
import tutorial.tasks.withTasksDevServer

fun main() = withTasksDevServer {
    startKore()
    try {
        application {
            Window(onCloseRequest = ::exitApplication, title = "Tareas · Kore") {
                MaterialTheme { TasksApp() }
            }
        }
    } finally {
        stopKoin()
    }
}
