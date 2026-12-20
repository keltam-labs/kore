package com.keltam.kore.navigation

import kotlin.reflect.KClass

/**
 * Checks whether a route can be entered or reactivated.
 *
 * [check] can suspend and call [KoreNavigation.navigate] or [KoreNavigation.revalidate].
 * If a nested command changes the host, the command waiting for this check is cancelled.
 * Revalidation skips the check already in progress. Avoid navigating recursively to the same
 * route. Return [GuardResult.Redirect] to change the destination and let Kore apply the command.
 *
 * If [check] throws during startup, Kore reports the error and mounts the original start destination
 * as with [GuardResult.Allow]. On later commands, the error cancels the command and keeps the current screen.
 * Coroutine cancellation propagates in both cases.
 */
public fun interface Guard {
    public suspend fun check(route: Any): GuardResult
}

public sealed interface GuardResult {
    public data object Allow : GuardResult

    public data class Redirect(
        public val route: Any,
    ) : GuardResult
}

/** Binds a key to the generated provider for its implementation. */
public class KoreGuardEntry(
    public val key: KClass<out KoreGuardKey>,
    internal val resolve: () -> Guard,
)
