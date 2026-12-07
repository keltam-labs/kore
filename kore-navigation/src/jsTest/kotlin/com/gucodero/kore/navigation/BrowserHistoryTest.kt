package com.gucodero.kore.navigation

import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.composable
import androidx.navigation.createGraph
import kotlinx.browser.window
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.w3c.dom.events.Event
import kotlin.coroutines.resume
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class BrowserHistoryTest {
    @Test
    fun navegaAtrasYAdelanteDespuesDeLimpiarLaPila() = runTest {
        val history = window.history
        val url = window.location.href
        val state = history.state
        val controller = NavHostController()
        controller.navigatorProvider.addNavigator(ComposeNavigator())
        controller.graph = controller.createGraph(startDestination = "inicio") {
            composable("inicio") {}
            composable("salida") {}
            composable("detalle") {}
        }
        val binding = backgroundScope.launch { bindKoreBrowserHistory(controller) }
        try {
            runCurrent()
            assertEquals("inicio", history.state.toString())
            controller.navigate("salida") {
                popUpTo(controller.graph.id) { inclusive = true }
            }
            runCurrent()
            assertNull(controller.previousBackStackEntry)
            assertEquals("salida", history.state.toString())
            controller.navigate("detalle")
            runCurrent()
            assertEquals("salida\ndetalle", history.state.toString())

            moveHistory(-1)
            runCurrent()
            assertEquals("salida", controller.currentDestination?.route)
            assertNull(controller.previousBackStackEntry)

            moveHistory(1)
            runCurrent()
            assertEquals("detalle", controller.currentDestination?.route)
            assertEquals("salida", controller.previousBackStackEntry?.destination?.route)
        } finally {
            binding.cancel()
            runCurrent()
            history.replaceState(state, "", url)
        }
    }

    private suspend fun moveHistory(delta: Int): Unit = suspendCancellableCoroutine { continuation ->
        lateinit var listener: (Event) -> Unit
        listener = {
            window.removeEventListener("popstate", listener)
            continuation.resume(Unit)
        }
        window.addEventListener("popstate", listener)
        continuation.invokeOnCancellation { window.removeEventListener("popstate", listener) }
        window.history.go(delta)
    }
}
