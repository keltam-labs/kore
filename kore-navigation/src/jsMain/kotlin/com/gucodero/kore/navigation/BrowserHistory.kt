package com.gucodero.kore.navigation

import androidx.navigation.NavController
import kotlinx.browser.window
import org.w3c.dom.events.Event

internal actual val browserInitialUrl: (() -> String)? = { window.location.href }

internal actual suspend fun bindKoreBrowserHistory(controller: NavController, registry: KoreDestinationRegistry) {
    val history = window.history
    val binding = KoreBrowserHistory(controller, registry) { state, url, replace ->
        if (replace) history.replaceState(state, "", url)
        else history.pushState(state, "", url)
    }
    val onPop: (Event) -> Unit = { binding.restore(history.state as? String) }
    window.addEventListener("popstate", onPop)
    try {
        binding.collect()
    } finally {
        window.removeEventListener("popstate", onPop)
    }
}
