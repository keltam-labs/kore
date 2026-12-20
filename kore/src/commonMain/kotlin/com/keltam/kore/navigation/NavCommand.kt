package com.keltam.kore.navigation

import com.keltam.kore.KoreInternalApi
import kotlinx.coroutines.CompletableDeferred
import kotlin.reflect.KClass

/** Host command with the sending view model's fully qualified name and action name. */
public sealed interface NavCommand {
    public val viewModel: String
    public val action: String

    /** Acknowledgment for this individual emission from an awaited dispatch. */
    @KoreInternalApi
    public var receipt: CompletableDeferred<NavOutcome>?

    public data class Navigate(
        public override val viewModel: String,
        public override val action: String,
        public val route: Any,
        public val options: NavOptions,
    ) : NavCommand {
        @KoreInternalApi
        override var receipt: CompletableDeferred<NavOutcome>? = null
    }

    public data class Back(
        public override val viewModel: String,
        public override val action: String,
        public val result: Any?,
    ) : NavCommand {
        @KoreInternalApi
        override var receipt: CompletableDeferred<NavOutcome>? = null
    }

    public data class BackTo(
        public override val viewModel: String,
        public override val action: String,
        public val route: KClass<*>,
        public val inclusive: Boolean,
    ) : NavCommand {
        @KoreInternalApi
        override var receipt: CompletableDeferred<NavOutcome>? = null
    }

    public data class ReplaceAll(
        public override val viewModel: String,
        public override val action: String,
        public val route: Any,
    ) : NavCommand {
        @KoreInternalApi
        override var receipt: CompletableDeferred<NavOutcome>? = null
    }
}

/** Options applied by the host when opening a destination. */
public data class NavOptions(
    public val singleTop: Boolean = false,
    public val restoreStack: Boolean = false,
    public val popUpTo: PopUpTo? = null,
) {
    /** Pop the back stack up to this destination. [inclusive] removes the destination too. */
    public data class PopUpTo(
        public val route: KClass<*>,
        public val inclusive: Boolean,
    )
}

/** Configures a [NavCommand.Navigate] command. */
public class NavOptionsBuilder internal constructor() {
    private var options: NavOptions = NavOptions()

    /** Avoids duplicating a destination already on top of the back stack. */
    public fun singleTop(): Unit {
        options = options.copy(singleTop = true)
    }

    /** Asks the host to save the previous back stack and restore the destination's stack. */
    public fun restoreStack(): Unit {
        options = options.copy(restoreStack = true)
    }

    /** Pops up to [route], removing it too when [inclusive] is true. */
    public fun popUpTo(
        route: KClass<*>,
        inclusive: Boolean = false,
    ): Unit {
        options = options.copy(
            popUpTo = NavOptions.PopUpTo(
                route = route,
                inclusive = inclusive,
            ),
        )
    }

    /** Pops up to [R], removing it too when [inclusive] is true. */
    public inline fun <reified R : Any> popUpTo(inclusive: Boolean = false): Unit = popUpTo(
        route = R::class,
        inclusive = inclusive,
    )

    internal fun build(): NavOptions = options
}
