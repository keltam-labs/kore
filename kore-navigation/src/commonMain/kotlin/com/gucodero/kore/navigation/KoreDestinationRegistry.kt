package com.gucodero.kore.navigation

import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import com.gucodero.kore.DestinationKind
import com.gucodero.kore.KoreIntentViolation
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
    internal val install: NavGraphBuilder.(NavController, NavTransition?) -> Unit,
    public val shell: KClass<out KoreShellKey>? = graph.shell?.let { it::class },
    public val transition: KClass<out KoreTransitionKey>? = null,
)

/** Resultado de resolver una ruta por su nombre serial y sus argumentos JSON. */
public sealed interface KoreNavigationResult {
    public data class Navigated(public val route: Any) : KoreNavigationResult
    public data object UnknownRoute : KoreNavigationResult
    public data class InvalidArguments(public val violations: List<KoreIntentViolation>) : KoreNavigationResult
}

/** Reúne los destinos que la app descubrió al compilar. */
public class KoreDestinationRegistry(
    destinations: List<KoreDestination>,
    shells: List<KoreShellEntry> = emptyList(),
    transitions: List<KoreTransitionEntry> = emptyList(),
) {
    internal val shellsByKey = shells.associateBy { it.key }
    private val transitionsByKey = builtinTransitions + transitions.associate { it.key to it.transition }
    /** Inventario de destinos, en el orden en que los reúne la app. */
    public val destinations: List<KoreDestination> = destinations.toList()

    /** Grafos con al menos un destino registrado. */
    public val graphs: List<KoreGraph> = this.destinations.map { it.graph }.distinct()
    private val bySerialName = this.destinations.associateBy { it.serialName }

    private val byRoute = this.destinations.associateBy { it.route }

    internal fun destination(route: KClass<*>): KoreDestination? = byRoute[route]

    internal fun destination(route: NavDestination): KoreDestination? =
        destinations.firstOrNull { route.hasRoute(it.route) }

    internal fun transition(destination: KoreDestination): NavTransition? =
        if (destination.kind == DestinationKind.Screen) {
            (destination.transition ?: destination.graph.transition?.let { it::class })?.let(transitionsByKey::getValue)
        } else null

    init {
        require(shellsByKey.size == shells.size) { "Hay implementaciones de Shell duplicadas" }
        require(transitionsByKey.size == transitions.size + builtinTransitions.size) {
            "Hay implementaciones de transición duplicadas"
        }
        val shellKeys = graphs.mapNotNull { it.shell?.let { key -> key::class } } + this.destinations.mapNotNull { it.shell }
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

    /** Decodifica los argumentos de [type]. La orden de navegación se aplica por separado. */
    public fun resolveRoute(type: String, json: String): KoreNavigationResult {
        val destination = bySerialName[type] ?: return KoreNavigationResult.UnknownRoute
        return try {
            destination.decode(json)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            KoreNavigationResult.InvalidArguments(
                listOf(KoreIntentViolation("", "json", error.message ?: "Argumentos inválidos")),
            )
        }
    }
}
