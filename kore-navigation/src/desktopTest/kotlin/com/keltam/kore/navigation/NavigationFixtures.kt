package com.keltam.kore.navigation

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.toRoute
import com.keltam.kore.DestinationKind
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UiEffect
import com.keltam.kore.UiIntent
import com.keltam.kore.UiState
import com.keltam.kore.UncaughtIntentErrors
import com.keltam.kore.compose.LocalEntryViewModel
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import kotlin.reflect.KClass

internal fun abrir(
    route: Any,
    options: NavOptions = NavOptions(),
) = NavCommand.Navigate("Modelo", "abrir", route, options)

internal fun iniciarKoin(
    registry: KoreDestinationRegistry = registro(),
    bind: (Modelo) -> Unit = {},
) {
    startKoin {
        modules(
            module {
                single { registry }
                viewModel { Modelo(get()).also(bind) }
            },
        )
    }
}

internal fun registro(onFicha: @Composable (Modelo) -> Unit = {}) = KoreDestinationRegistry(
    listOf(
        destino<Inicio>("inicio") { BasicText("Inicio") },
        destino<Ficha>(
            "ficha",
            deepLink = "fichas/{id}",
        ) {
            val model = modeloDeEntrada()
            onFicha(model)
            val ficha = model.route<Ficha>()
            BasicText("${ficha.id}: ${ficha.titulo}")
        },
        destino<Seccion>("seccion") { BasicText("Sección") },
        destino<Aviso>("aviso", DestinationKind.Dialog) { BasicText("Aviso") },
        destino<Hoja>("hoja", DestinationKind.BottomSheet) { BasicText("Hoja") },
    ),
)

@OptIn(KoreInternalApi::class)
@Composable
internal fun modeloDeEntrada(): Modelo = checkNotNull(LocalEntryViewModel.current).model as Modelo

@OptIn(KoreInternalApi::class)
internal inline fun <reified R : Any> destino(
    serialName: String,
    kind: DestinationKind = DestinationKind.Screen,
    graph: KoreGraph = Main,
    shell: KClass<out KoreShellKey>? = graph.shell?.let { it::class },
    transition: KClass<out KoreTransitionKey>? = null,
    guards: List<KClass<out KoreGuardKey>> = emptyList(),
    deepLink: String? = null,
    noinline screen: @Composable () -> Unit,
): KoreDestination = KoreDestination(
    route = R::class,
    name = requireNotNull(R::class.qualifiedName),
    serialName = serialName,
    graph = graph,
    kind = kind,
    description = "",
    viewModel = Modelo::class,
    decode = { KoreNavigationResult.Navigated(Json.decodeFromString<R>(it)) },
    install = { nav, resolved, registry -> koreDestination<R, Modelo>(kind, nav, resolved, registry, screen) },
    shell = shell,
    transition = transition,
    screenGuards = guards,
    deepLink = deepLink,
    routeDescriptor = kotlinx.serialization.serializer<R>().descriptor,
    readRoute = { it.toRoute<R>() },
    encodeRoute = { Json.encodeToJsonElement(kotlinx.serialization.serializer<R>(), it as R).jsonObject },
)

@Serializable internal data object Inicio

@Serializable internal data class Ficha(
    val id: Int,
    val titulo: String = "Nueva",
) {
    init {
        check(id >= 0) { "El id debe ser positivo o cero" }
    }
}

@Serializable internal data object Seccion

@Serializable internal data object Aviso

@Serializable internal data object Hoja

@Serializable internal data object PanelInicio

@Serializable internal data object DetallePanel

internal object Panel : KoreHostKey

internal object GrafoPanel : KoreGraph(
    host = Panel,
    compactHost = MainHost,
)

internal object Marco : KoreShellKey

internal object ConMarco : KoreGraph(shell = Marco)

internal data object Estado : UiState

@Serializable internal data object Salida

internal object Grafo : KoreGuardKey

internal object Pantalla : KoreGuardKey

internal object Protegido : KoreGraph(guards = listOf(Grafo))

internal sealed interface Intent : UiIntent {
    data object Recibido : Intent

    data object Posterior : Intent
}

internal class Modelo(
    handle: SavedStateHandle,
) : KoreViewModel<Estado, Intent, UiEffect>(handle, { Estado }) {
    @OptIn(KoreInternalApi::class)
    fun volver() {
        navigatorForAction("Modelo", "volver", emptySet(), emptySet()).back()
    }

    @OptIn(KoreInternalApi::class)
    fun abrirAviso() {
        abrir(Aviso)
    }

    @OptIn(KoreInternalApi::class)
    fun abrir(
        route: Any,
        restaurarPila: Boolean = false,
    ) {
        navigatorForAction(
            "Modelo",
            "abrir",
            setOf(Aviso::class, DetallePanel::class, Seccion::class),
            emptySet(),
        ).navigate(route) {
            if (restaurarPila) {
                restoreStack()
            }
        }
    }
}

internal fun cerrarNavegacion() {
    UncaughtIntentErrors.uninstall()
    stopKoin()
}
