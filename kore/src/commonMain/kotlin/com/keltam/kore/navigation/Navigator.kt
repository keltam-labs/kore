package com.keltam.kore.navigation

import kotlin.reflect.KClass

/** Queues an action's navigation commands for the host to apply in emission order. */
public class Navigator internal constructor(
    private val viewModel: String,
    private val action: String,
    private val navigatesTo: Set<KClass<*>>,
    private val returnsResult: Set<KClass<*>>,
    private val send: (NavCommand) -> Unit,
) {
    /**
     * Opens [route] with [options]. Declare the classes of [route] and any `popUpTo` destination in `navigatesTo`.
     */
    public fun navigate(
        route: Any,
        options: NavOptionsBuilder.() -> Unit = {},
    ): Unit {
        requireDeclared(
            type = route::class,
            declared = navigatesTo,
            kind = "route",
            argument = "navigatesTo",
        )
        val resolved = NavOptionsBuilder().apply(block = options).build()
        resolved.popUpTo?.let {
            requireDeclared(
                type = it.route,
                declared = navigatesTo,
                kind = "route",
                argument = "navigatesTo",
            )
        }
        send(
            NavCommand.Navigate(
                viewModel = viewModel,
                action = action,
                route = route,
                options = resolved,
            ),
        )
    }

    /** Goes back one entry if possible. Declare the class of any [result] in `returnsResult`. */
    public fun back(result: Any? = null): Unit {
        if (result != null) {
            requireDeclared(
                type = result::class,
                declared = returnsResult,
                kind = "result type",
                argument = "returnsResult",
            )
        }
        send(
            NavCommand.Back(
                viewModel = viewModel,
                action = action,
                result = result,
            ),
        )
    }

    /** Goes back to [route], declared in `navigatesTo`, removing it too when [inclusive] is true. */
    public fun backTo(
        route: KClass<*>,
        inclusive: Boolean = false,
    ): Unit {
        requireDeclared(
            type = route,
            declared = navigatesTo,
            kind = "route",
            argument = "navigatesTo",
        )
        send(
            NavCommand.BackTo(
                viewModel = viewModel,
                action = action,
                route = route,
                inclusive = inclusive,
            ),
        )
    }

    /** Replaces the back stack with [route]. Declare its class in `navigatesTo`. */
    public fun replaceAll(route: Any): Unit {
        requireDeclared(
            type = route::class,
            declared = navigatesTo,
            kind = "route",
            argument = "navigatesTo",
        )
        send(
            NavCommand.ReplaceAll(
                viewModel = viewModel,
                action = action,
                route = route,
            ),
        )
    }

    private fun requireDeclared(
        type: KClass<*>,
        declared: Set<KClass<*>>,
        kind: String,
        argument: String,
    ) {
        if (type !in declared) {
            val name = type.simpleName ?: type.toString()
            throw UndeclaredNavigationException(message = "$viewModel.$action: $kind $name missing from $argument")
        }
    }
}

/** Goes back to [R], removing it too when [inclusive] is true. */
public inline fun <reified R : Any> Navigator.backTo(inclusive: Boolean = false): Unit = backTo(
    route = R::class,
    inclusive = inclusive,
)

/** An action attempted a command outside its navigation contract. */
public class UndeclaredNavigationException(
    message: String,
) : IllegalStateException(message)
