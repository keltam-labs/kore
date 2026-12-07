package com.gucodero.kore.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.DialogProperties
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.dialog
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.gucodero.kore.DestinationKind
import com.gucodero.kore.KoreViewModel
import com.gucodero.kore.compose.OnNavigation
import org.koin.compose.viewmodel.koinViewModel
import org.koin.mp.KoinPlatform

/** Registra los destinos de [graph] en el host de la app. */
public fun NavGraphBuilder.koreDestinations(graph: KoreGraph, navController: NavController): Unit =
    koreDestinations(graph, navController, KoinPlatform.getKoin().get())

/** Registra los destinos de [graph] desde un registro explícito. */
public fun NavGraphBuilder.koreDestinations(
    graph: KoreGraph,
    navController: NavController,
    registry: KoreDestinationRegistry,
): Unit {
    registry.destinations.filter { it.graph == graph }.forEach { destination ->
        destination.install(this, navController)
    }
}

/** Host con una sola pila. Por defecto instala todos los grafos reunidos en el registro de la app. */
@Composable
public fun KoreNavHost(
    startDestination: Any,
    navController: NavHostController = rememberNavController(),
    graphs: List<KoreGraph> = KoinPlatform.getKoin().get<KoreDestinationRegistry>().graphs,
): Unit {
    val registry = KoinPlatform.getKoin().get<KoreDestinationRegistry>()
    NavHost(navController, startDestination) {
        graphs.distinct().forEach { koreDestinations(it, navController, registry) }
    }
}

/** Lee los argumentos tipados de la entrada que creó este ViewModel. */
public inline fun <reified R : Any> KoreViewModel<*, *, *>.route(): R = savedStateHandle.toRoute()

/** Aplica una orden del ViewModel al controlador del host. */
public fun NavController.apply(command: NavCommand): Unit {
    when (command) {
        is NavCommand.Navigate -> navigate(command.route) {
            val options = command.options
            launchSingleTop = options.singleTop
            val pop = options.popUpTo
            restoreState = options.restoreStack
            if (pop != null) {
                popUpTo(pop.route) {
                    inclusive = pop.inclusive
                    saveState = options.restoreStack
                }
            } else if (options.restoreStack) {
                val start = graph.findStartDestination()
                popUpTo(start.id) { saveState = true }
                // Navigation también indexa la pila retirada con el id inicial. Volver al inicio no la consume.
                restoreState = !start.hasRoute(command.route::class)
            }
        }
        is NavCommand.Back -> {
            // TODO(fase 3): entregar command.result al ViewModel de la entrada anterior.
            popBackStack()
        }
        is NavCommand.BackTo -> popBackStack(command.route, command.inclusive)
        is NavCommand.ReplaceAll -> navigate(command.route) {
            popUpTo(graph.id) { inclusive = true }
        }
    }
}

/** Instala el composable generado y resuelve su ViewModel con los argumentos de la entrada. */
public inline fun <reified R : Any, reified VM : KoreViewModel<*, *, *>> NavGraphBuilder.koreDestination(
    kind: DestinationKind,
    navController: NavController,
    noinline screen: @Composable (VM) -> Unit,
): Unit {
    val content: @Composable (NavBackStackEntry) -> Unit = { entry ->
        val viewModel = koinViewModel<VM>(
            viewModelStoreOwner = entry,
            extras = entry.defaultViewModelCreationExtras,
        )
        viewModel.OnNavigation(navController::apply)
        screen(viewModel)
    }
    when (kind) {
        DestinationKind.Screen -> composable<R> { content(it) }
        DestinationKind.Dialog -> dialog<R> { content(it) }
        DestinationKind.BottomSheet -> dialog<R>(
            dialogProperties = DialogProperties(usePlatformDefaultWidth = false),
        ) { entry ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { content(entry) }
        }
    }
}
