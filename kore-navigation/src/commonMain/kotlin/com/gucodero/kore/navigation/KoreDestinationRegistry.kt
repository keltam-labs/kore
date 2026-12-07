package com.gucodero.kore.navigation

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
    internal val install: NavGraphBuilder.(NavController) -> Unit,
)

/** Resultado de resolver una ruta por su nombre serial y sus argumentos JSON. */
public sealed interface KoreNavigationResult {
    public data class Navigated(public val route: Any) : KoreNavigationResult
    public data object UnknownRoute : KoreNavigationResult
    public data class InvalidArguments(public val violations: List<KoreIntentViolation>) : KoreNavigationResult
}

/** Reúne los destinos que la app descubrió al compilar. */
public class KoreDestinationRegistry(destinations: List<KoreDestination>) {
    /** Inventario de destinos, en el orden en que los reúne la app. */
    public val destinations: List<KoreDestination> = destinations.toList()

    /** Grafos con al menos un destino registrado. */
    public val graphs: List<KoreGraph> = this.destinations.map { it.graph }.distinct()
    private val bySerialName = this.destinations.associateBy { it.serialName }

    init {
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
