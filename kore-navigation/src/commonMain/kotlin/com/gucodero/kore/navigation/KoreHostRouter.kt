package com.gucodero.kore.navigation

import androidx.navigation.NavController
import com.gucodero.kore.KoreInternalApi
import com.gucodero.kore.UncaughtIntentErrors

internal fun KoreGraph.hostFor(compact: Boolean): KoreHostKey = if (compact) compactHost ?: host else host

/** Las operaciones del controlador y los montajes se ejecutan en el hilo de Compose. */
@PublishedApi
internal class KoreHostRouter(
    internal val registry: KoreDestinationRegistry,
    internal val isCompact: () -> Boolean,
) {
    private val hosts = mutableMapOf<KoreHostKey, NavController>()

    fun mount(host: KoreHostKey, controller: NavController): () -> Unit {
        require(host !in hosts) { "Ya hay un controlador montado para $host en este ámbito" }
        hosts[host] = controller
        return { hosts.remove(host) }
    }

    @PublishedApi
    @OptIn(KoreInternalApi::class)
    internal fun dispatch(source: NavController, command: NavCommand): Unit {
        val route = when (command) {
            is NavCommand.Navigate -> command.route::class
            is NavCommand.ReplaceAll -> command.route::class
            is NavCommand.BackTo -> command.route
            is NavCommand.Back -> null
        }
        val graph = route?.let(registry::destination)?.graph
        if (graph == null || hosts.values.none { it === source }) {
            source.apply(command)
            return
        }
        val host = graph.hostFor(isCompact())
        val target = hosts[host]
        if (target == null) {
            UncaughtIntentErrors.reportNavigationError(IllegalStateException(
                "${command.viewModel}.${command.action}: el host $host de la ruta $route no está montado",
            ))
            return
        }
        target.apply(command)
    }
}
