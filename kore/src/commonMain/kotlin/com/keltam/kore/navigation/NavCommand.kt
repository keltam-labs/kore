package com.keltam.kore.navigation

import com.keltam.kore.KoreInternalApi
import kotlinx.coroutines.CompletableDeferred
import kotlin.reflect.KClass

/** Una orden para el host, con el nombre calificado del ViewModel y el nombre de la acción que la envió. */
public sealed interface NavCommand {
    public val viewModel: String
    public val action: String

    /** Confirmación de esta emisión individual cuando procede de un despacho esperado. */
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

/** Opciones que el host aplica al abrir un destino. */
public data class NavOptions(
    public val singleTop: Boolean = false,
    public val restoreStack: Boolean = false,
    public val popUpTo: PopUpTo? = null,
) {
    /** El destino hasta el que se retira la pila. [inclusive] incluye ese destino. */
    public data class PopUpTo(
        public val route: KClass<*>,
        public val inclusive: Boolean,
    )
}

/** Configura una orden [NavCommand.Navigate]. */
public class NavOptionsBuilder internal constructor() {
    private var options: NavOptions = NavOptions()

    /** Evita duplicar el destino si ya está arriba de la pila. */
    public fun singleTop(): Unit {
        options = options.copy(singleTop = true)
    }

    /** Pide al host guardar la pila anterior y restaurar la del destino. */
    public fun restoreStack(): Unit {
        options = options.copy(restoreStack = true)
    }

    /** Retira la pila hasta [route], incluyéndola si [inclusive] es verdadero. */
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

    /** Retira la pila hasta [R], incluyéndola si [inclusive] es verdadero. */
    public inline fun <reified R : Any> popUpTo(inclusive: Boolean = false): Unit = popUpTo(
        route = R::class,
        inclusive = inclusive,
    )

    internal fun build(): NavOptions = options
}
