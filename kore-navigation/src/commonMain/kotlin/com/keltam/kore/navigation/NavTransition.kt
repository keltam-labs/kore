package com.keltam.kore.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.Composable
import androidx.navigation.NavBackStackEntry
import kotlin.reflect.KClass

/** Una transición de Navigation Compose. Un resultado nulo conserva el valor por defecto del host. */
public interface NavTransition {
    public fun AnimatedContentTransitionScope<NavBackStackEntry>.enter(): EnterTransition? = null

    public fun AnimatedContentTransitionScope<NavBackStackEntry>.exit(): ExitTransition? = null

    public fun AnimatedContentTransitionScope<NavBackStackEntry>.popEnter(): EnterTransition? = enter()

    public fun AnimatedContentTransitionScope<NavBackStackEntry>.popExit(): ExitTransition? = exit()
}

/** Registro generado de una transición. */
public class KoreTransitionEntry(
    public val key: KClass<out KoreTransitionKey>,
    public val transition: NavTransition,
)

/** Registro generado de una Shell. */
public class KoreShellEntry(
    public val key: KClass<out KoreShellKey>,
    public val content: @Composable (@Composable () -> Unit) -> Unit,
)

internal val builtinTransitions = mapOf(
    Fade::class to object : NavTransition {
        override fun AnimatedContentTransitionScope<NavBackStackEntry>.enter() = fadeIn()

        override fun AnimatedContentTransitionScope<NavBackStackEntry>.exit() = fadeOut()
    },
    None::class to object : NavTransition {
        override fun AnimatedContentTransitionScope<NavBackStackEntry>.enter() = EnterTransition.None

        override fun AnimatedContentTransitionScope<NavBackStackEntry>.exit() = ExitTransition.None
    },
    SlideHorizontal::class to object : NavTransition {
        override fun AnimatedContentTransitionScope<NavBackStackEntry>.enter() = slideInHorizontally { it }

        override fun AnimatedContentTransitionScope<NavBackStackEntry>.exit() = slideOutHorizontally { -it }

        override fun AnimatedContentTransitionScope<NavBackStackEntry>.popEnter() = slideInHorizontally { -it }

        override fun AnimatedContentTransitionScope<NavBackStackEntry>.popExit() = slideOutHorizontally { it }
    },
    SlideVertical::class to object : NavTransition {
        override fun AnimatedContentTransitionScope<NavBackStackEntry>.enter() = slideInVertically { it }

        override fun AnimatedContentTransitionScope<NavBackStackEntry>.exit() = slideOutVertically { -it }

        override fun AnimatedContentTransitionScope<NavBackStackEntry>.popEnter() = slideInVertically { -it }

        override fun AnimatedContentTransitionScope<NavBackStackEntry>.popExit() = slideOutVertically { it }
    },
)

internal object NavigationDefaultTransition : NavTransition {
    override fun AnimatedContentTransitionScope<NavBackStackEntry>.enter() = fadeIn(
        animationSpec = tween(durationMillis = 700),
    )

    override fun AnimatedContentTransitionScope<NavBackStackEntry>.exit() = fadeOut(
        animationSpec = tween(durationMillis = 700),
    )
}
