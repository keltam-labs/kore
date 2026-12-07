package com.gucodero.kore.navigation

import androidx.navigation.ExperimentalBrowserHistoryApi
import androidx.navigation.NavController
import androidx.navigation.bindToNavigation
import kotlinx.browser.window

@OptIn(ExperimentalBrowserHistoryApi::class)
@Suppress("DEPRECATION")
internal actual suspend fun bindKoreBrowserHistory(controller: NavController) {
    // El historial conserva sus propias rutas. Un fragmento externo no abre destinos.
    window.bindToNavigation(controller) { "" }
}
