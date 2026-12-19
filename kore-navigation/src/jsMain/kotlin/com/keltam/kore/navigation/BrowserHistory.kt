package com.keltam.kore.navigation

import androidx.navigation.NavController
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.events.Event
import org.w3c.dom.url.URL

private val initialBasePath by lazy { browserInitialBasePath(window.location.pathname) }

private fun basePath(): String = if (document.querySelector("base[href]") == null) {
    initialBasePath
} else {
    browserBasePath(URL(document.baseURI.orEmpty(), window.location.href).pathname)
}

internal actual val browserInitialUrl: (() -> String)? = {
    browserAppUrl(basePath(), window.location.pathname, window.location.search)
}

internal actual suspend fun bindKoreBrowserHistory(
    controller: NavController,
    router: KoreHostRouter,
) {
    val history = window.history
    val base = basePath()
    val binding = KoreBrowserHistory(controller, router) { state, url, replace ->
        val absolutePath = base + url.removePrefix("/")
        if (replace) {
            history.replaceState(state, "", absolutePath)
        } else {
            history.pushState(state, "", absolutePath)
        }
    }
    val onPop: (Event) -> Unit = { binding.restore(history.state as? String) }
    window.addEventListener("popstate", onPop)
    try {
        binding.collect()
    } finally {
        window.removeEventListener("popstate", onPop)
    }
}
