package com.keltam.kore

import com.keltam.kore.navigation.KoreGraph
import com.keltam.kore.navigation.Main
import kotlin.reflect.KClass

/**
 * Registers a composable as a destination. The `<X>Screen` function uses `Stateful<XViewModel>`. All parameters
 * require defaults. Annotate `<X>ViewModel` in the same package with `@KoreModel`. Use [Description] on the [route]
 * class to describe the screen. The composable cannot take context parameters.
 *
 * @property deepLink Relative pattern with literal segments and `{field}` placeholders. Required for
 * [DestinationKind.Screen], which can also opt out with [NO_LINK]. Fields without defaults must appear as path
 * placeholders. Query parameters may supply fields with defaults omitted from the path. When matching patterns first
 * differ at a literal versus a placeholder, the literal wins.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class KoreScreen(
    val route: KClass<*>,
    val graph: KClass<out KoreGraph> = Main::class,
    val kind: DestinationKind = DestinationKind.Screen,
    val deepLink: String = "",
    /**
     * Allows the driver to inspect and open this destination directly and dispatch its intents. An allowed action, a
     * redirect or Back can still activate an excluded destination. The driver then only reports the host as
     * excluded.
     */
    val driver: Boolean = true,
) {
    public companion object {
        /** Excludes the destination from URL resolution. */
        public const val NO_LINK: String = "!no-link"
    }
}

/** Controls how Navigation Compose presents the destination. */
public enum class DestinationKind { Screen, Dialog, BottomSheet }
