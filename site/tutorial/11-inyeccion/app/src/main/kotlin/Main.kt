package tutorial

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import tutorial.tasks.TasksApp

fun main() {
    startKoin { modules(koreModules) }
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
