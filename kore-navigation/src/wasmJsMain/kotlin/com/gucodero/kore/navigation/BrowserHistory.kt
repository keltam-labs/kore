package com.gucodero.kore.navigation

import androidx.navigation.NavController
import kotlinx.browser.window
import org.w3c.dom.events.Event
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsString
import kotlin.js.toJsString

internal actual val browserInitialUrl: (() -> String)? = { window.location.href }

@OptIn(ExperimentalWasmJsInterop::class)
internal actual suspend fun bindKoreBrowserHistory(controller: NavController, registry: KoreDestinationRegistry) {
    val history = window.history
    val binding = KoreBrowserHistory(controller, registry) { state, url, replace ->
        if (replace) history.replaceState(state.toJsString(), "", url)
        else history.pushState(state.toJsString(), "", url)
    }
    val onPop: (Event) -> Unit = { binding.restore((history.state as? JsString)?.toString()) }
    window.addEventListener("popstate", onPop)
    try {
        binding.collect()
    } finally {
        window.removeEventListener("popstate", onPop)
    }
}
