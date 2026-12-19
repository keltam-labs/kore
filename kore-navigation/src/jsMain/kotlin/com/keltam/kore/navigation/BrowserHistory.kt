package com.keltam.kore.navigation

import androidx.navigation.NavController
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.events.Event
import org.w3c.dom.url.URL

private val initialBasePath by lazy { browserInitialBasePath(pathname = window.location.pathname) }

private fun basePath(): String = if (document.querySelector(selectors = "base[href]") == null) {
    initialBasePath
} else {
    browserBasePath(
        pathname = URL(
            url = document.baseURI.orEmpty(),
            base = window.location.href,
        ).pathname,
    )
}

internal actual val browserInitialUrl: (() -> String)? = {
    browserAppUrl(
        base = basePath(),
        pathname = window.location.pathname,
        search = window.location.search,
    )
}

internal actual suspend fun bindKoreBrowserHistory(
    controller: NavController,
    router: KoreHostRouter,
) {
    val history = window.history
    val base = basePath()
    val binding = KoreBrowserHistory(
        controller = controller,
        router = router,
    ) { state, url, replace ->
        val absolutePath = base + url.removePrefix(prefix = "/")
        if (replace) {
            history.replaceState(
                data = state,
                title = "",
                url = absolutePath,
            )
        } else {
            history.pushState(
                data = state,
                title = "",
                url = absolutePath,
            )
        }
    }
    val onPop: (Event) -> Unit = { binding.restore(state = history.state as? String) }
    window.addEventListener(
        type = "popstate",
        callback = onPop,
    )
    try {
        binding.collect()
    } finally {
        window.removeEventListener(
            type = "popstate",
            callback = onPop,
        )
    }
}
