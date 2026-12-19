package com.keltam.kore.navigation

import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraphBuilder
import androidx.navigation.toRoute
import com.keltam.kore.DestinationKind
import com.keltam.kore.KoreIntentViolation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.serializer
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.cancellation.CancellationException
import kotlin.reflect.KClass

/** Un destino generado y los metadatos que identifican su ruta y su ViewModel. */
public class KoreDestination(
    public val route: KClass<*>,
    public val name: String,
    public val serialName: String,
    public val graph: KoreGraph,
    public val kind: DestinationKind,
    public val description: String,
    public val viewModel: KClass<*>,
    internal val decode: (String) -> KoreNavigationResult,
    internal val install: NavGraphBuilder.(NavController, NavTransition?, KoreDestinationRegistry) -> Unit,
    public val shell: KClass<out KoreShellKey>? = graph.shell?.let { it::class },
    public val transition: KClass<out KoreTransitionKey>? = null,
    screenGuards: List<KClass<out KoreGuardKey>> = emptyList(),
    internal val readRoute: ((NavBackStackEntry) -> Any)? = null,
    internal val encodeRoute: ((Any) -> JsonObject)? = null,
    public val deepLink: String? = null,
    internal val routeDescriptor: SerialDescriptor? = null,
    internal val encodeLinkArguments: ((Any) -> JsonObject)? = null,
) {
    public val guards: List<KClass<out KoreGuardKey>> = (graph.guards.map { it::class } + screenGuards).distinct()
}

/** Resultado de resolver o abrir una ruta mediante argumentos JSON o una URL. */
public sealed interface KoreNavigationResult {
    public data class Navigated(
        public val route: Any,
    ) : KoreNavigationResult

    /** La navegación se aplicó, pero la ruta final no pudo describirse. */
    public data object Applied : KoreNavigationResult

    public data object UnknownRoute : KoreNavigationResult

    /** La URL no coincide con un patrón registrado. */
    public data object UnknownLink : KoreNavigationResult

    /** Otra orden o el sistema cambiaron el host antes de que se pudiera aplicar esta orden. */
    public data object Cancelled : KoreNavigationResult

    public data class Failed(
        public val error: Throwable,
    ) : KoreNavigationResult

    public data class InvalidArguments(
        public val violations: List<KoreIntentViolation>,
    ) : KoreNavigationResult
}

/** Reúne los destinos que la app descubrió al compilar. */
public class KoreDestinationRegistry(
    destinations: List<KoreDestination>,
    shells: List<KoreShellEntry> = emptyList(),
    transitions: List<KoreTransitionEntry> = emptyList(),
    guards: List<KoreGuardEntry> = emptyList(),
) {
    private val standaloneRouters = mutableMapOf<NavController, StandaloneRouter>()

    private class StandaloneRouter(
        val scope: CoroutineScope,
        val router: KoreHostRouter,
    ) {
        var users = 0
    }

    internal fun attachStandalone(
        controller: NavController,
        context: CoroutineContext,
        isCompact: () -> Boolean,
    ): Pair<KoreHostRouter, () -> Unit> {
        val standalone = standaloneRouters.getOrPut(controller) {
            val scope = CoroutineScope(context.minusKey(Job))
            StandaloneRouter(
                scope,
                KoreHostRouter(
                    this,
                    scope,
                    isCompact = isCompact,
                ),
            )
        }
        standalone.users++
        val unobserve = standalone.router.observe(controller)
        return standalone.router to {
            unobserve()
            standalone.users--
            if (standalone.users == 0) {
                standaloneRouters.remove(controller)
                standalone.scope.cancel()
            }
        }
    }

    internal val guardsByKey = guards.associateBy { it.key }
    internal val shellsByKey = shells.associateBy { it.key }
    private val transitionsByKey = builtinTransitions + transitions.associate { it.key to it.transition }

    /** Inventario de destinos, en el orden en que los reúne la app. */
    public val destinations: List<KoreDestination> = destinations.toList()

    /** Grafos con al menos un destino registrado. */
    public val graphs: List<KoreGraph> = this.destinations.map { it.graph }.distinct()
    private val bySerialName = this.destinations.associateBy { it.serialName }

    private val links = this.destinations
        .mapNotNull { destination ->
            destination.deepLink?.let { DeepLinkPattern(destination, it) }
        }.sortedByDescending { it.specificity }
    private val linksByType = links.associateBy { it.destination.serialName }

    private val byRoute = this.destinations.associateBy { it.route }

    internal fun destination(route: KClass<*>): KoreDestination? = byRoute[route]

    internal fun destination(route: NavDestination): KoreDestination? =
        destinations.firstOrNull { route.hasRoute(it.route) }

    internal fun transition(destination: KoreDestination): NavTransition? =
        if (destination.kind == DestinationKind.Screen) {
            (destination.transition ?: destination.graph.transition?.let { it::class })?.let(transitionsByKey::getValue)
        } else {
            null
        }

    init {
        links.groupBy { it.shape }.values.firstOrNull { it.size > 1 }?.let { duplicates ->
            val names = duplicates.joinToString { "'${it.pattern}' (${it.destination.name})" }
            throw IllegalArgumentException("Patrones deepLink duplicados: $names")
        }
        require(guardsByKey.size == guards.size) { "Hay implementaciones de guard duplicadas" }
        graphs.forEach { graph ->
            graph.guards.forEach { key ->
                require(key::class in guardsByKey) {
                    "El grafo ${graph::class} requiere el guard ${key::class}, que no tiene implementación"
                }
            }
        }
        this.destinations.forEach { destination ->
            destination.guards.forEach { key ->
                require(
                    key in guardsByKey,
                ) { "La ruta ${destination.name} requiere el guard $key, que no tiene implementación" }
            }
        }
        require(shellsByKey.size == shells.size) { "Hay implementaciones de Shell duplicadas" }
        require(transitionsByKey.size == transitions.size + builtinTransitions.size) {
            "Hay implementaciones de transición duplicadas"
        }
        val shellKeys =
            graphs.mapNotNull { it.shell?.let { key -> key::class } } + this.destinations.mapNotNull { it.shell }
        val screens = this.destinations.filter { it.kind == DestinationKind.Screen }
        val transitionKeys = screens.mapNotNull { it.graph.transition?.let { key -> key::class } } +
            screens.mapNotNull { it.transition }
        shellKeys.forEach { require(it in shellsByKey) { "Falta la implementación de Shell para $it" } }
        transitionKeys.forEach { require(it in transitionsByKey) { "Falta la implementación de transición para $it" } }
        require(bySerialName.size == this.destinations.size) { "Hay nombres seriales de ruta duplicados" }
        require(this.destinations.distinctBy { it.route }.size == this.destinations.size) {
            "Hay rutas registradas más de una vez"
        }
    }

    /**
     * Construye una URL si al resolverla se recuperan el mismo destino y argumentos.
     * Ante varios patrones compatibles, gana el que tiene un literal en el primer
     * segmento en que difieren un literal y un marcador.
     */
    public fun urlFor(route: KoreObservedRoute): String? {
        val link = linksByType[route.type] ?: return null
        val query = link.destination.encodeLinkArguments?.let { encode ->
            val decoded = resolveRoute(route.type, route.arguments.toString()) as? KoreNavigationResult.Navigated
                ?: return null
            encode(decoded.route)
        } ?: route.arguments
        val url = link.url(route.arguments, query) ?: return null
        val resolved = resolveLink(url) as? KoreNavigationResult.Navigated ?: return null
        val destination = destination(resolved.route::class) ?: return null
        if (destination !== link.destination) {
            return null
        }
        val observed = try {
            observedRoute(destination, resolved.route)
        } catch (error: Exception) {
            if (error is CancellationException) {
                throw error
            }
            return null
        }
        return url.takeIf { observed == route }
    }

    internal fun resolveLink(url: String): KoreNavigationResult {
        val address = DeepLinkUrl(url)
        val link = links.firstOrNull { it.matches(address.path) } ?: return KoreNavigationResult.UnknownLink
        return decodeArguments {
            resolveRoute(link.destination.serialName, link.arguments(address).toString())
        }
    }

    internal fun browserUrl(route: KoreObservedRoute): String? =
        if (bySerialName[route.type]?.kind == DestinationKind.Screen) urlFor(route) else null

    internal fun observedRoute(entry: NavBackStackEntry): KoreObservedRoute? {
        val destination = destination(entry.destination) ?: return null
        return observedRoute(destination, entry)
    }

    internal fun observedRoute(
        destination: KoreDestination,
        entry: NavBackStackEntry,
    ): KoreObservedRoute = observedRoute(destination, typedRoute(destination, entry))

    internal fun typedRoute(
        destination: KoreDestination,
        entry: NavBackStackEntry,
    ): Any = destination.readRoute?.invoke(entry) ?: entry.toRoute<Any>(destination.route)

    @OptIn(ExperimentalSerializationApi::class)
    internal fun observedRoute(
        destination: KoreDestination,
        route: Any,
    ): KoreObservedRoute {
        val arguments = destination.encodeRoute?.invoke(route)
            ?: Json.encodeToJsonElement(serializer(destination.route, emptyList(), false), route) as JsonObject
        return KoreObservedRoute(destination.serialName, arguments)
    }

    /** Decodifica los argumentos de [type]. La orden de navegación se aplica por separado. */
    public fun resolveRoute(
        type: String,
        json: String,
    ): KoreNavigationResult {
        val destination = bySerialName[type] ?: return KoreNavigationResult.UnknownRoute
        return decodeArguments { destination.decode(json) }
    }

    private inline fun decodeArguments(decode: () -> KoreNavigationResult): KoreNavigationResult = try {
        decode()
    } catch (error: Exception) {
        if (error is CancellationException) {
            throw error
        }
        KoreNavigationResult.InvalidArguments(
            listOf(KoreIntentViolation("", "json", error.message ?: "Argumentos inválidos")),
        )
    }
}
