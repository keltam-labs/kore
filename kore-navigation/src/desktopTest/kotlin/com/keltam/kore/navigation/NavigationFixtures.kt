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
) = NavCommand.Navigate(
    viewModel = "Modelo",
    action = "abrir",
    route = route,
    options = options,
)

internal fun iniciarKoin(
    registry: KoreDestinationRegistry = registro(),
    bind: (Modelo) -> Unit = {},
) {
    startKoin {
        modules(
            modules = module {
                single { registry }
                viewModel { Modelo(handle = get()).also(block = bind) }
            },
        )
    }
}

internal fun registro(onFicha: @Composable (Modelo) -> Unit = {}) = KoreDestinationRegistry(
    destinations = listOf(
        destino<Inicio>(serialName = "inicio") { BasicText(text = "Inicio") },
        destino<Ficha>(
            serialName = "ficha",
            deepLink = "fichas/{id}",
        ) {
            val model = modeloDeEntrada()
            onFicha(model)
            val ficha = model.route<Ficha>()
            BasicText(text = "${ficha.id}: ${ficha.titulo}")
        },
        destino<Seccion>(serialName = "seccion") { BasicText(text = "Sección") },
        destino<Aviso>(
            serialName = "aviso",
            kind = DestinationKind.Dialog,
        ) { BasicText(text = "Aviso") },
        destino<Hoja>(
            serialName = "hoja",
            kind = DestinationKind.BottomSheet,
        ) { BasicText(text = "Hoja") },
    ),
)

@OptIn(KoreInternalApi::class)
@Composable
internal fun modeloDeEntrada(): Modelo = checkNotNull(value = LocalEntryViewModel.current).model as Modelo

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
    name = requireNotNull(value = R::class.qualifiedName),
    serialName = serialName,
    graph = graph,
    kind = kind,
    description = "",
    viewModel = Modelo::class,
    decode = { KoreNavigationResult.Navigated(route = Json.decodeFromString<R>(string = it)) },
    install = {
        nav,
        resolved,
        registry,
        ->
        koreDestination<R, Modelo>(
            kind = kind,
            navController = nav,
            transition = resolved,
            registry = registry,
            screen = screen,
        )
    },
    shell = shell,
    transition = transition,
    screenGuards = guards,
    deepLink = deepLink,
    routeDescriptor = kotlinx.serialization.serializer<R>().descriptor,
    readRoute = { it.toRoute<R>() },
    encodeRoute = {
        Json
            .encodeToJsonElement(
                serializer = kotlinx.serialization.serializer<R>(),
                value = it as R,
            ).jsonObject
    },
)

@Serializable internal data object Inicio

@Serializable internal data class Ficha(
    val id: Int,
    val titulo: String = "Nueva",
) {
    init {
        check(value = id >= 0) { "El id debe ser positivo o cero" }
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

internal object Protegido : KoreGraph(guards = listOf(element = Grafo))

internal sealed interface Intent : UiIntent {
    data object Recibido : Intent

    data object Posterior : Intent
}

internal class Modelo(
    handle: SavedStateHandle,
) : KoreViewModel<Estado, Intent, UiEffect>(
    savedStateHandle = handle,
    defaultUiState = { Estado },
) {
    @OptIn(KoreInternalApi::class)
    fun volver() {
        navigatorForAction(
            viewModel = "Modelo",
            action = "volver",
            navigatesTo = emptySet(),
            returnsResult = emptySet(),
        ).back()
    }

    @OptIn(KoreInternalApi::class)
    fun abrirAviso() {
        abrir(route = Aviso)
    }

    @OptIn(KoreInternalApi::class)
    fun abrir(
        route: Any,
        restaurarPila: Boolean = false,
    ) {
        navigatorForAction(
            viewModel = "Modelo",
            action = "abrir",
            navigatesTo = setOf(Aviso::class, DetallePanel::class, Seccion::class),
            returnsResult = emptySet(),
        ).navigate(route = route) {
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
