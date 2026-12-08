package com.gucodero.kore.sample.app

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import org.koin.core.Koin

fun main() = runNotesApp()

internal fun runNotesApp(
    title: String = "Notas · Kore",
    onAppMounted: @Composable (Koin) -> Unit = {},
) {
    val koin = startKore { modules(serverModule(FakeServer())) }.koin
    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = title,
            state = rememberWindowState(width = 720.dp, height = 640.dp),
        ) {
            App()
            onAppMounted(koin)
        }
    }
}
