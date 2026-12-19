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
    val host = hostOf(controller) ?: return
    val event = reportFailures {
        val finalRoute = to?.let(registry::observedRoute) ?: return
        val sourceRoute = if (start != null) {
            registry.destination(start::class)?.let { registry.observedRoute(it, start) }
        } else {
            from?.let(registry::observedRoute)
        }
        KoreNavigationEvent(
            host,
            sourceRoute,
            finalRoute,
            cause,
            Clock.System.now(),
            command?.viewModel,
            command?.action,
        )
    } ?: return
    buffer.value = (buffer.value + event).takeLast(50)
}
