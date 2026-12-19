package com.keltam.kore.navigation

import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraph
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal expect suspend fun bindKoreBrowserHistory(
    controller: NavController,
    router: KoreHostRouter,
)

internal expect val browserInitialUrl: (() -> String)?

internal class KoreBrowserHistory(
    private val controller: NavController,
    private val router: KoreHostRouter,
    private val write: (state: String, url: String, replace: Boolean) -> Unit,
) {
    private var previousState: String? = null
    private val registry = router.registry
    private var restoring = false
    private var replaceAfterRedirect = false

    suspend fun collect() {
        controller.currentBackStack.collect { entries ->
            if (restoring) {
                return@collect
            }
            val stack = routes(entries = entries) ?: return@collect
            if (stack.isEmpty()) {
                return@collect
            }
            val state = encode(stack = stack)
            if (state != previousState) {
                writeStack(
                    stack = stack,
                    state = state,
                    replace = previousState == null || replaceAfterRedirect,
                )
            }
        }
    }

    private fun writeStack(
        stack: List<KoreObservedRoute>,
        state: String = encode(stack = stack),
        replace: Boolean,
    ) {
        val url = stack.asReversed().firstNotNullOfOrNull(transform = registry::browserUrl) ?: "/"
        replaceAfterRedirect = false
        write(state, url, replace)
        previousState = state
    }

    fun restore(state: String?) {
        if (state == null || !state.startsWith(prefix = STATE_PREFIX)) {
            return
        }
        val current = routes(entries = controller.currentBackStack.value) ?: return
        val desired = try {
            Json.parseToJsonElement(string = state.removePrefix(prefix = STATE_PREFIX)).jsonArray.map {
                val entry = it.jsonArray
                KoreObservedRoute(
                    type = entry[0].jsonPrimitive.content,
                    arguments = entry[1].jsonObject,
                )
            }
        } catch (_: IllegalArgumentException) {
            return writeStack(
                stack = current,
                replace = true,
            )
        } catch (_: IndexOutOfBoundsException) {
            return writeStack(
                stack = current,
                replace = true,
            )
        }
        if (desired.isEmpty()) {
            return writeStack(
                stack = current,
                replace = true,
            )
        }
        val common = current.zip(other = desired).takeWhile { (a, b) -> a == b }.size
        val routes = desired.drop(n = common).map { route ->
            val resolved = registry.resolveRoute(
                type = route.type,
                json = route.arguments.toString(),
            )
            val target = (resolved as? KoreNavigationResult.Navigated)?.route
            if (target == null || controller.graph.findNode(route = target::class) == null) {
                return writeStack(
                    stack = current,
                    replace = true,
                )
            }
            target
        }

        val previousActivation = router.activation(controller = controller)
        previousState = state
        replaceAfterRedirect = false
        restoring = true
        try {
            if (common == 0) {
                // Navigation llama al parámetro destinationId en Android y route en los demás targets.
                @Suppress("KORE_POSITIONAL_ARGUMENT")
                controller.popBackStack(
                    controller.graph.id,
                    inclusive = true,
                )
            } else {
                repeat(times = current.size - common) { controller.popBackStack() }
            }
            routes.forEach { controller.navigate(route = it) }
            // El guard puede suspender. La marca pertenece solo a la activación restaurada.
            router.activation(controller = controller)?.takeIf { it !== previousActivation }?.let { restored ->
                restored.onBrowserRedirect = { replaceAfterRedirect = true }
            }
        } finally {
            restoring = false
        }
    }

    private fun routes(entries: List<NavBackStackEntry>): List<KoreObservedRoute>? =
        entries.filterNot { it.destination is NavGraph }.map { registry.observedRoute(entry = it) ?: return null }

    private fun encode(stack: List<KoreObservedRoute>): String = STATE_PREFIX + JsonArray(
        content = stack.map { JsonArray(content = listOf(JsonPrimitive(value = it.type), it.arguments)) },
    )

    private companion object {
        const val STATE_PREFIX = "kore:"
    }
}
