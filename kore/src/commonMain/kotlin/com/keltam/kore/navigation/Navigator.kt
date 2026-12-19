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
        requireDeclared(route::class, navigatesTo, "ruta", "navigatesTo")
        val resolved = NavOptionsBuilder().apply(options).build()
        resolved.popUpTo?.let { requireDeclared(it.route, navigatesTo, "ruta", "navigatesTo") }
        send(NavCommand.Navigate(viewModel, action, route, resolved))
    }

    /** Vuelve una entrada si hay una anterior. Si lleva [result], su clase debe estar en `returnsResult`. */
    public fun back(result: Any? = null): Unit {
        if (result != null) {
            requireDeclared(result::class, returnsResult, "tipo de resultado", "returnsResult")
        }
        send(NavCommand.Back(viewModel, action, result))
    }

    /** Vuelve a [route], declarada en `navigatesTo`, y la retira también si [inclusive] es verdadero. */
    public fun backTo(
        route: KClass<*>,
        inclusive: Boolean = false,
    ): Unit {
        requireDeclared(route, navigatesTo, "ruta", "navigatesTo")
        send(NavCommand.BackTo(viewModel, action, route, inclusive))
    }

    /** Sustituye la pila por [route]. Su clase debe estar en `navigatesTo`. */
    public fun replaceAll(route: Any): Unit {
        requireDeclared(route::class, navigatesTo, "ruta", "navigatesTo")
        send(NavCommand.ReplaceAll(viewModel, action, route))
    }

    private fun requireDeclared(
        type: KClass<*>,
        declared: Set<KClass<*>>,
        kind: String,
        argument: String,
    ) {
        if (type !in declared) {
            val name = type.simpleName ?: type.toString()
            throw UndeclaredNavigationException("$viewModel.$action: $kind $name sin declarar en $argument")
        }
    }
}

/** Vuelve a [R], y la retira también si [inclusive] es verdadero. */
public inline fun <reified R : Any> Navigator.backTo(inclusive: Boolean = false): Unit = backTo(R::class, inclusive)

/** Una acción intentó enviar una orden fuera de su contrato de navegación. */
public class UndeclaredNavigationException(
    message: String,
) : IllegalStateException(message)
