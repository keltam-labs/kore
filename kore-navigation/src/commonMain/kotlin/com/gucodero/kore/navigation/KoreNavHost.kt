package com.gucodero.kore.navigation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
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
import com.gucodero.kore.KoreInternalApi
import com.gucodero.kore.KoreViewModel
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
@OptIn(KoreInternalApi::class)
public inline fun <reified R : Any> KoreViewModel<*, *, *>.route(): R = koreSavedStateHandle.toRoute()

/** Aplica una orden del ViewModel al controlador del host. */
public fun NavController.apply(command: NavCommand): Unit {
    when (command) {
        is NavCommand.Navigate -> navigateKore(command.route, command.options)
        is NavCommand.Back -> {
            // TODO(fase 3): entregar command.result al ViewModel de la entrada anterior.
            if (previousBackStackEntry != null) popBackStack()
        }
        is NavCommand.BackTo -> popBackStack(command.route, command.inclusive)
        is NavCommand.ReplaceAll -> navigate(command.route) {
            popUpTo(graph.id) { inclusive = true }
        }
    }
}

private fun NavController.navigateKore(route: Any, options: NavOptions) {
    val pop = options.popUpTo
    val start = if (pop == null && options.restoreStack) graph.findStartDestination() else null
    val opensStart = start?.hasRoute(route::class) == true
    val singleTop = options.singleTop || start != null

    if (singleTop && pop != null) popBackStack(pop.route, pop.inclusive, options.restoreStack)
    if (start != null) popBackStack(start.id, inclusive = false, saveState = true)

    val top = currentBackStackEntry
    val replaceTop = singleTop && top != null && top.destination.hasRoute(route::class) && try {
        getBackStackEntry(route) != top
    } catch (_: IllegalArgumentException) {
        true
    }

    navigate(route) {
        // La entrada anterior puede tener el mismo tipo de ruta. Al reemplazar, siempre se crea una nueva.
        launchSingleTop = singleTop && !replaceTop
        // Navigation también indexa la pila retirada con el id inicial. Volver al inicio no la consume.
        restoreState = options.restoreStack && !opensStart
        if (replaceTop) {
            popUpTo(checkNotNull(top).destination.id) { inclusive = true }
        } else if (pop != null && !singleTop) {
            popUpTo(pop.route) {
                inclusive = pop.inclusive
                saveState = options.restoreStack
            }
        }
    }
}

/** Instala el composable generado y resuelve su ViewModel con los argumentos de la entrada. */
@OptIn(KoreInternalApi::class)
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
        viewModel.navigationHandledByHost = true
        LaunchedEffect(viewModel, navController) {
            viewModel.navigationCommands.collect { navController.apply(it) }
        }
        screen(viewModel)
    }
    when (kind) {
        DestinationKind.Screen -> composable<R> { content(it) }
        DestinationKind.Dialog -> dialog<R> { content(it) }
        DestinationKind.BottomSheet -> dialog<R>(
            dialogProperties = DialogProperties(usePlatformDefaultWidth = false),
        ) { entry ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                Box(Modifier.fillMaxSize().clickable {
                    if (navController.currentBackStackEntry == entry) navController.popBackStack()
                })
                Box(Modifier.pointerInput(Unit) { detectTapGestures(onTap = {}) }) { content(entry) }
            }
        }
    }
}
