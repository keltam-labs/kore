package com.keltam.kore.navigation

import kotlin.reflect.KClass

/**
 * Comprueba si se puede entrar a una ruta o volver a activarla.
 *
 * [check] puede suspender y llamar a [KoreNavigation.navigate] o [KoreNavigation.revalidate].
 * Si una orden anidada cambia el host, la orden que espera este check queda cancelada. Una
 * revalidación omite el check que ya está en curso. Evita navegar recursivamente a la misma
 * ruta. Devuelve [GuardResult.Redirect] para cambiar el destino y deja que Kore aplique la orden.
 *
 * Si [check] lanza durante el arranque, Kore reporta el error y monta el inicio original como
 * con [GuardResult.Allow]. En una orden posterior, el error cancela la orden y conserva la pantalla.
 * La cancelación de la corrutina se propaga en ambos casos.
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

/** Enlaza una clave con el proveedor generado para su implementación. */
public class KoreGuardEntry(
    public val key: KClass<out KoreGuardKey>,
    internal val resolve: () -> Guard,
)
