package tutorial

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import org.koin.core.context.stopKoin
import org.koin.core.qualifier.named
import org.koin.dsl.module
import tutorial.network.withDevServer
import tutorial.tasks.TasksApp

fun main() = withDevServer { engine, url ->
    startKore {
        modules(
            modules = module {
                single { engine }
                single(qualifier = named(name = "tasks-base-url")) { url }
            },
        )
    }
    try {
        application {
            Window(
                onCloseRequest = ::exitApplication,
                title = "Tareas · Kore",
            ) {
                MaterialTheme { TasksApp() }
            }
        }
    } finally {
        stopKoin()
    }
}
