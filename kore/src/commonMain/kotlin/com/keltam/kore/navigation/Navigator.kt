package com.keltam.kore.navigation

import kotlin.reflect.KClass

/** Encola órdenes de una acción para que el host las aplique en el orden de emisión. */
public class Navigator internal constructor(
    private val viewModel: String,
    private val action: String,
    private val navigatesTo: Set<KClass<*>>,
    private val returnsResult: Set<KClass<*>>,
    private val send: (NavCommand) -> Unit,
) {
    /**
     * Abre [route] con las [options] indicadas. Las clases de [route] y del destino de `popUpTo`,
     * si se indica, deben estar en `navigatesTo`.
     */
    public fun navigate(
        route: Any,
        options: NavOptionsBuilder.() -> Unit = {},
    ): Unit {
        requireDeclared(
            type = route::class,
            declared = navigatesTo,
            kind = "ruta",
            argument = "navigatesTo",
        )
        val resolved = NavOptionsBuilder().apply(block = options).build()
        resolved.popUpTo?.let {
            requireDeclared(
                type = it.route,
                declared = navigatesTo,
                kind = "ruta",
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

    /** Vuelve una entrada si hay una anterior. Si lleva [result], su clase debe estar en `returnsResult`. */
    public fun back(result: Any? = null): Unit {
        if (result != null) {
            requireDeclared(
                type = result::class,
                declared = returnsResult,
                kind = "tipo de resultado",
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

    /** Vuelve a [route], declarada en `navigatesTo`, y la retira también si [inclusive] es verdadero. */
    public fun backTo(
        route: KClass<*>,
        inclusive: Boolean = false,
    ): Unit {
        requireDeclared(
            type = route,
            declared = navigatesTo,
            kind = "ruta",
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

    /** Sustituye la pila por [route]. Su clase debe estar en `navigatesTo`. */
    public fun replaceAll(route: Any): Unit {
        requireDeclared(
            type = route::class,
            declared = navigatesTo,
            kind = "ruta",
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
            throw UndeclaredNavigationException(message = "$viewModel.$action: $kind $name sin declarar en $argument")
        }
    }
}

/** Vuelve a [R], y la retira también si [inclusive] es verdadero. */
public inline fun <reified R : Any> Navigator.backTo(inclusive: Boolean = false): Unit = backTo(
    route = R::class,
    inclusive = inclusive,
)

/** Una acción intentó enviar una orden fuera de su contrato de navegación. */
public class UndeclaredNavigationException(
    message: String,
) : IllegalStateException(message)
