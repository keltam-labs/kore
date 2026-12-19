package com.keltam.kore.navigation

import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraph
import kotlin.reflect.KClass

internal fun NavCommand.targetType(): KClass<*>? = when (this) {
    is NavCommand.Navigate -> route::class
    is NavCommand.ReplaceAll -> route::class
    is NavCommand.BackTo -> route
    is NavCommand.Back -> null
}

internal fun KoreDestinationRegistry.routeToGuard(
    command: NavCommand,
    target: NavController,
): Any? = when (command) {
    is NavCommand.Navigate -> command.route
    is NavCommand.ReplaceAll -> command.route
    is NavCommand.Back -> target.previousBackStackEntry?.let(block = this::guardedRoute)
    is NavCommand.BackTo -> {
        val stack = target.currentBackStack.value.filter { it.destination !is NavGraph }
        val index = stack.indexOfLast { destination(route = it.destination)?.route == command.route }
        stack.getOrNull(index = if (command.inclusive) index - 1 else index)?.let(block = this::guardedRoute)
    }
}

internal fun KoreDestinationRegistry.guardedRoute(entry: NavBackStackEntry): Any? {
    val destination = destination(route = entry.destination) ?: return null
    if (destination.guards.isEmpty()) {
        return null
    }
    return checkNotNull(value = destination.readRoute) { "Falta el lector de la ruta ${destination.name}" }(entry)
}
