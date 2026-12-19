package com.keltam.kore.navigation

import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import kotlin.time.Clock

internal fun KoreHostRouter.record(
    controller: NavController,
    from: NavBackStackEntry?,
    to: NavBackStackEntry?,
    cause: KoreNavigationCause,
    command: NavCommand? = null,
    start: Any? = null,
) {
    val buffer = history ?: return
    val host = hostOf(controller = controller) ?: return
    val event = reportFailures {
        val finalRoute = to?.let(block = registry::observedRoute) ?: return
        val sourceRoute = if (start != null) {
            registry.destination(route = start::class)?.let {
                registry.observedRoute(
                    destination = it,
                    route = start,
                )
            }
        } else {
            from?.let(block = registry::observedRoute)
        }
        KoreNavigationEvent(
            host = host,
            from = sourceRoute,
            to = finalRoute,
            cause = cause,
            moment = Clock.System.now(),
            viewModel = command?.viewModel,
            action = command?.action,
        )
    } ?: return
    buffer.value = (buffer.value + event).takeLast(n = 50)
}
