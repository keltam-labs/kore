package tutorial

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import io.ktor.client.HttpClient
import org.koin.core.context.stopKoin
import org.koin.core.qualifier.named
import org.koin.dsl.module
import tutorial.network.withDevServer
import tutorial.tasks.TasksApp

fun main() = withDevServer { engine, url ->
    val app = startKore {
        modules(module {
            single { engine }
            single(named("tasks-base-url")) { url }
        })
    }
    try {
        app.koin.get<HttpClient>().use {
            application {
                Window(onCloseRequest = ::exitApplication, title = "Tareas · Kore") {
                    MaterialTheme { TasksApp() }
                }
            }
        }
    } finally {
        stopKoin()
    }
}
