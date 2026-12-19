package com.keltam.kore.navigation

import androidx.navigation.NavController
import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.events.Event
import org.w3c.dom.url.URL
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsString
import kotlin.js.toJsString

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

@OptIn(ExperimentalWasmJsInterop::class)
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
                data = state.toJsString(),
                title = "",
                url = absolutePath,
            )
        } else {
            history.pushState(
                data = state.toJsString(),
                title = "",
                url = absolutePath,
            )
        }
    }
    val onPop: (Event) -> Unit = { binding.restore(state = (history.state as? JsString)?.toString()) }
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
