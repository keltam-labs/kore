package com.gucodero.kore.sample.app

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import org.koin.core.context.startKoin

fun main() {
    startKoin { modules(AppKore().koinModules + serverModule(FakeServer())) }
    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = "Notas · Kore",
            state = rememberWindowState(width = 720.dp, height = 640.dp),
        ) {
            App()
        }
    }
}
