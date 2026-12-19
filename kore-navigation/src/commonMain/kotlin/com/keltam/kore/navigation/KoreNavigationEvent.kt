package com.keltam.kore.navigation

import com.keltam.kore.KoreInternalApi
import com.keltam.kore.KoreViewModel
import kotlinx.serialization.json.JsonObject
import kotlin.time.Instant

/**
 * Una ruta observada en la pila de un host.
 *
 * @property type nombre serial de la ruta.
 * @property arguments argumentos de la entrada como objeto JSON.
 */
public data class KoreObservedRoute(
    public val type: String,
    public val arguments: JsonObject,
)

/** Qué originó un cambio efectivo de entrada. */
public enum class KoreNavigationCause {
    /** Orden de navegación emitida por una acción de ViewModel. */
    Action,

    /** Un guard desvió la navegación a otra ruta. */
    GuardRedirect,

    /** Orden de retroceso emitida por una acción de ViewModel. */
    Back,

    /** Retroceso sin una orden del router a una entrada de la pila previa, como Atrás del sistema o del navegador. */
    SystemBack,

    /** Cambio externo hacia una entrada ausente de la pila previa, como Adelante o una llamada directa al controlador. */
    External,

    /** Navegación solicitada mediante [KoreNavigation.navigate]. */
    Text,

    /** Navegación solicitada mediante un enlace. */
    DeepLink,
}

/**
 * Cambio efectivo de entrada, con la ruta de origen y la ruta final.
 *
 * @property host host en el que quedó activa la ruta final.
 * @property from ruta de la entrada que originó el cambio, incluso si estaba en otro host.
 * @property to ruta final.
 * @property cause origen del cambio.
 * @property moment instante del cambio.
 * @property viewModel ViewModel que emitió la orden, si corresponde.
 * @property action acción que emitió la orden, si corresponde.
 */
public data class KoreNavigationEvent(
    public val host: KoreHostKey,
    public val from: KoreObservedRoute?,
    public val to: KoreObservedRoute,
    public val cause: KoreNavigationCause,
    public val moment: Instant,
    public val viewModel: String? = null,
    public val action: String? = null,
)

/** Entrada activa y su ViewModel si ya existe en el almacén de la entrada. */
@KoreInternalApi
public data class KoreActiveScreen(
    public val id: String,
    public val route: KoreObservedRoute,
    public val viewModel: KoreViewModel<*, *, *>?,
)
