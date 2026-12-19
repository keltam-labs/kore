package com.keltam.kore.navigation

import androidx.annotation.MainThread
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.window.DialogProperties
import androidx.navigation.FloatingWindow
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraph
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.dialog
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.keltam.kore.DestinationKind
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.KoreViewModel
import com.keltam.kore.compose.EntryViewModel
import com.keltam.kore.compose.LocalEntryViewModel
import com.keltam.kore.compose.OnNavigation
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.compose.viewmodel.koinViewModel
import org.koin.mp.KoinPlatform

/** Registra los destinos de [graph] y aplica sus guards en el host de la app. */
public fun NavGraphBuilder.koreDestinations(
    graph: KoreGraph,
    navController: NavController,
): Unit = koreDestinations(graph, navController, KoinPlatform.getKoin().get())

/** Registra los destinos de [graph] desde un registro explícito, con sus guards. */
public fun NavGraphBuilder.koreDestinations(
    graph: KoreGraph,
    navController: NavController,
    registry: KoreDestinationRegistry,
): Unit {
    registry.destinations.filter { it.graph == graph }.forEach { destination ->
        destination.install(this, navController, registry.transition(destination), registry)
    }
}

/** Permite que todos los hosts de una ventana compartan la configuración compacta. */
public val LocalKoreCompact: ProvidableCompositionLocal<Boolean> =
    staticCompositionLocalOf { false }

/** Aplica órdenes desde el host que contiene al composable, incluida su Shell. */
public val LocalKoreNavigation: ProvidableCompositionLocal<(NavCommand) -> Unit> =
    staticCompositionLocalOf { error("La navegación requiere KoreNavHost o KoreShellHost") }

/**
 * Conecta las órdenes de este ViewModel al router del host actual mientras el composable esté montado.
 * Las rutas eligen el host según su grafo y Atrás sin ruta actúa sobre el host actual.
 * Usa una sola conexión por ViewModel. Los destinos generados ya tienen su propio consumidor.
 */
@Composable
public fun KoreViewModel<*, *, *>.NavigateWithKore(): Unit = OnNavigation(LocalKoreNavigation.current)

@PublishedApi
internal val LocalKoreHostRouter: ProvidableCompositionLocal<KoreHostRouter?> =
    staticCompositionLocalOf { null }

internal val LocalKoreBrowserHistoryBinder = staticCompositionLocalOf<suspend (NavController, KoreHostRouter) -> Unit> {
    ::bindKoreBrowserHistory
}

internal val LocalKoreDeepLinkQueue = staticCompositionLocalOf { KoreDeepLinks.queue }

private val LocalKoreBrowserHistoryBound = staticCompositionLocalOf { false }

private val LocalMountedHostKeys = staticCompositionLocalOf<Set<KoreHostKey>> { emptySet() }

/**
 * Comparte un router entre hosts hermanos de una ventana. Lee [LocalKoreCompact] en esta raíz.
 * El ámbito exterior conecta el acceso de Koin si está libre. Cada ventana adicional conserva su propio router.
 */
@Composable
public fun KoreNavigationScope(
    registry: KoreDestinationRegistry = KoinPlatform.getKoin().get(),
    content: @Composable () -> Unit,
): Unit = KoreNavigationScope(
    registry,
    navigation = null,
    content = content,
)

/** Conecta un acceso al router que la app también puede usar fuera de la composición. */
@Composable
public fun KoreNavigationScope(
    registry: KoreDestinationRegistry = KoinPlatform.getKoin().get(),
    navigation: KoreNavigation?,
    content: @Composable () -> Unit,
): Unit {
    val compact = rememberUpdatedState(LocalKoreCompact.current)
    val scope = rememberCoroutineScope()
    val outer = LocalKoreHostRouter.current == null
    val shared = KoinPlatform.getKoinOrNull()?.getOrNull<KoreNavigation>()
    check(navigation == null || shared == null || navigation === shared) {
        "[Kore] Pasa koinInject<KoreNavigation>() o llama a KoreNavigationScope sin el parámetro navigation."
    }
    val access = navigation ?: shared.takeIf { outer }
    val router = remember(registry, scope) {
        KoreHostRouter(registry, scope) { compact.value }
    }
    DisposableEffect(router, access, outer) {
        if (!outer || access !== shared) {
            check(access?.router == null) { "[Kore] KoreNavigation ya está conectado a un ámbito" }
        }
        val detach = access?.attach(router)
        onDispose { detach?.invoke() }
    }
    ProvideKoreHostRouter(router, content)
}

@Composable
private fun ProvideKoreHostRouter(
    router: KoreHostRouter,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalKoreHostRouter provides router,
        LocalMountedHostKeys provides emptySet(),
        content = content,
    )
}

/**
 * Instala los destinos que pueden llegar a [host] en cualquier tamaño, incluido su [start].
 * La app suele ocultar el panel en compacto. Puede mantenerlo montado con su inicio y su pila.
 *
 * El host exterior crea un ámbito de navegación. Usa [KoreNavigationScope] para compartirlo
 * entre hermanos. Un host anidado que repite una clave abre su propio ámbito.
 *
 * Las órdenes del router que fallan se reportan a [com.keltam.kore.UncaughtIntentErrors].
 */
@Composable
public fun KoreNavHost(
    start: Any,
    navController: NavHostController = rememberNavController(),
    graphs: List<KoreGraph>? = null,
    host: KoreHostKey = MainHost,
    transition: NavTransition = NavigationDefaultTransition,
    registry: KoreDestinationRegistry = LocalKoreHostRouter.current?.registry ?: KoinPlatform.getKoin().get(),
): Unit {
    val router = LocalKoreHostRouter.current
    val mountedKeys = LocalMountedHostKeys.current
    when {
        router == null -> KoreNavigationScope(registry) {
            MountedKoreNavHost(start, navController, graphs, host, transition, registry)
        }
        router.registry !== registry || host in mountedKeys -> {
            val scope = rememberCoroutineScope()
            val nestedRouter =
                remember(registry, router, scope) {
                    KoreHostRouter(
                        registry,
                        scope,
                        isCompact = router.isCompact,
                    )
                }
            ProvideKoreHostRouter(nestedRouter) {
                MountedKoreNavHost(start, navController, graphs, host, transition, registry)
            }
        }
        else -> MountedKoreNavHost(start, navController, graphs, host, transition, registry)
    }
}

@Composable
private fun MountedKoreNavHost(
    start: Any,
    navController: NavHostController,
    graphs: List<KoreGraph>?,
    host: KoreHostKey,
    transition: NavTransition,
    registry: KoreDestinationRegistry,
) {
    val destinations = remember(registry, host, graphs) {
        registry.destinations.filter {
            (it.graph.host == host || it.graph.compactHost == host) && (graphs == null || it.graph in graphs)
        }
    }
    require(destinations.any { it.route == start::class }) {
        "El destino inicial ${start::class} no pertenece al host $host"
    }

    val router = checkNotNull(LocalKoreHostRouter.current)
    val startDestination = destinations.first { it.route == start::class }
    var allowedStart by remember(router, navController, start) {
        mutableStateOf<Any?>(start.takeIf { startDestination.guards.isEmpty() })
    }
    if (allowedStart == null) {
        LaunchedEffect(router, navController, start) {
            allowedStart = router.start(start)
        }
        return
    }
    val allowed = checkNotNull(allowedStart)
    val initial = allowed.takeIf { route ->
        router.hostForRoute(route::class) == host && destinations.any { it.route == route::class }
    } ?: start
    DisposableEffect(router, host, navController, start, initial, allowed) {
        val unmount = router.mount(host, navController, start)
        router.approveStart(navController, start, initial, allowed)
        onDispose { unmount() }
    }
    val historyBound = LocalKoreBrowserHistoryBound.current
    if (host == MainHost && !historyBound) {
        val bindHistory = LocalKoreBrowserHistoryBinder.current
        val deepLinks = LocalKoreDeepLinkQueue.current
        LaunchedEffect(navController, router, bindHistory, deepLinks) {
            // Lee la URL de arranque antes de que el historial escriba en la barra.
            launch(start = CoroutineStart.UNDISPATCHED) { deepLinks.deliverInitialTo(router) }
            launch(start = CoroutineStart.UNDISPATCHED) { bindHistory(navController, router) }
            deepLinks.deliverTo(router)
        }
    }
    CompositionLocalProvider(
        LocalMountedHostKeys provides (LocalMountedHostKeys.current + host),
        LocalKoreBrowserHistoryBound provides (historyBound || host == MainHost),
    ) {
        KoreShellHost(navController, registry) {
            val defaultTransition by rememberUpdatedState(transition)
            val install = remember(destinations, navController, registry) {
                val builder: NavGraphBuilder.() -> Unit = {
                    destinations.forEach { destination ->
                        destination.install(this, navController, registry.transition(destination), registry)
                    }
                }
                builder
            }
            NavHost(
                navController = navController,
                startDestination = initial,
                enterTransition = {
                    with(
                        defaultTransition,
                    ) { enter() } ?: with(NavigationDefaultTransition) { enter() }
                },
                exitTransition = { with(defaultTransition) { exit() } ?: with(NavigationDefaultTransition) { exit() } },
                popEnterTransition = {
                    with(defaultTransition) { popEnter() }
                        ?: with(NavigationDefaultTransition) { enter() }
                },
                popExitTransition = {
                    with(defaultTransition) { popExit() }
                        ?: with(NavigationDefaultTransition) { exit() }
                },
                builder = install,
            )
        }
    }
}

/** Envuelve un host propio según la Shell del destino activo, conservando la composición del host. */
@Composable
public fun KoreShellHost(
    navController: NavController,
    registry: KoreDestinationRegistry = KoinPlatform.getKoin().get(),
    content: @Composable () -> Unit,
): Unit {
    val stack by navController.currentBackStack.collectAsState()
    val screen = stack.lastOrNull { it.destination !is NavGraph && it.destination !is FloatingWindow }
    val shell = screen
        ?.destination
        ?.let(registry::destination)
        ?.takeIf { it.kind == DestinationKind.Screen }
        ?.shell
    val currentContent by rememberUpdatedState(content)
    val movableHost = remember(navController) { movableContentOf { currentContent() } }
    val router = rememberDestinationRouter(navController, registry)
    val navigate: (NavCommand) -> Unit = remember(router, navController) {
        { command -> router?.dispatch(navController, command) }
    }
    CompositionLocalProvider(LocalKoreNavigation provides navigate) {
        key(shell) {
            if (shell == null) movableHost() else registry.shellsByKey.getValue(shell).content(movableHost)
        }
    }
}

@PublishedApi
@Composable
internal fun rememberDestinationRouter(
    controller: NavController,
    registry: KoreDestinationRegistry?,
): KoreHostRouter? {
    val parent = LocalKoreHostRouter.current?.takeIf { registry == null || registry === it.registry }
    val compact = rememberUpdatedState(LocalKoreCompact.current)
    val scope = rememberCoroutineScope()
    var router by remember(controller, registry, parent) { mutableStateOf(parent) }
    DisposableEffect(controller, registry, parent) {
        val detach = when {
            parent != null -> parent.observe(controller)
            registry != null -> {
                val (standalone, release) = registry.attachStandalone(
                    controller,
                    scope.coroutineContext,
                ) { compact.value }
                router = standalone
                release
            }
            else -> ({})
        }
        onDispose { detach() }
    }
    return router
}

@PublishedApi
@Composable
internal fun KoreHostRouter.authorizes(
    controller: NavController,
    entry: NavBackStackEntry,
): Boolean {
    if (registry.destination(entry.destination)?.guards.isNullOrEmpty()) {
        return true
    }
    val active = activation(controller)?.takeIf { it.entry === entry }
    if (active != null) {
        LaunchedEffect(this, controller, active) { approve(controller, active) }
    }
    return isAuthorized(controller, entry)
}

/** Lee la ruta tipada para los guards de una entrada generada. */
public inline fun <reified R : Any> koreEntryRoute(entry: NavBackStackEntry): R = entry.toRoute()

/** Lee los argumentos tipados de la entrada que creó este ViewModel. */
@OptIn(KoreInternalApi::class)
public inline fun <reified R : Any> KoreViewModel<*, *, *>.route(): R = koreSavedStateHandle.toRoute()

/** Aplica directamente una orden al controlador. Llama a esta función en el hilo de UI. */
@MainThread
public fun NavController.apply(command: NavCommand): Unit = apply(command, null)

internal fun NavController.apply(
    command: NavCommand,
    registry: KoreDestinationRegistry?,
) {
    when (command) {
        is NavCommand.Navigate -> navigateKore(command.route, command.options)
        is NavCommand.Back -> {
            val previous = previousBackStackEntry
            if (previous != null && popBackStack() && command.result != null) {
                previous.deliverKoreResult(command, registry?.destination(previous.destination)?.viewModel)
            }
        }
        is NavCommand.BackTo -> popBackStack(command.route, command.inclusive)
        is NavCommand.ReplaceAll -> navigate(command.route) {
            popUpTo(graph.id) { inclusive = true }
        }
    }
}

private fun NavController.navigateKore(
    route: Any,
    options: NavOptions,
) {
    val pop = options.popUpTo
    if (pop == null && options.restoreStack) {
        navigate(route) {
            popUpTo(graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
        return
    }

    val singleTop = options.singleTop
    if (singleTop && pop != null) {
        popBackStack(pop.route, pop.inclusive, options.restoreStack)
    }

    val top = currentBackStackEntry
    val replaceTop = singleTop && top != null && top.destination.hasRoute(route::class) && try {
        getBackStackEntry(route) != top
    } catch (_: IllegalArgumentException) {
        true
    }

    navigate(route) {
        // La entrada anterior puede tener el mismo tipo de ruta. Al reemplazar, siempre se crea una nueva.
        launchSingleTop = singleTop && !replaceTop
        restoreState = options.restoreStack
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
    noinline screen: @Composable () -> Unit,
): Unit = koreDestination<R, VM>(kind, navController, null, screen)

/** Instala el destino con la transición resuelta por el registro. */
@OptIn(KoreInternalApi::class)
public inline fun <reified R : Any, reified VM : KoreViewModel<*, *, *>> NavGraphBuilder.koreDestination(
    kind: DestinationKind,
    navController: NavController,
    transition: NavTransition?,
    noinline screen: @Composable () -> Unit,
): Unit = koreDestination<R, VM>(kind, navController, transition, null, screen)

/** Instala el destino con el registro que proporciona el código generado. */
@KoreInternalApi
public inline fun <reified R : Any, reified VM : KoreViewModel<*, *, *>> NavGraphBuilder.koreDestination(
    kind: DestinationKind,
    navController: NavController,
    transition: NavTransition?,
    registry: KoreDestinationRegistry?,
    noinline screen: @Composable () -> Unit,
): Unit {
    val content: @Composable (NavBackStackEntry) -> Unit = letContent@{ entry ->
        val router = rememberDestinationRouter(navController, registry)
        if (router == null && registry != null) {
            return@letContent
        }
        if (router != null && !router.authorizes(navController, entry)) {
            return@letContent
        }
        val viewModel = koinViewModel<VM>(
            viewModelStoreOwner = entry,
            extras = entry.defaultViewModelCreationExtras,
        )
        SideEffect { entry.bindKoreResultTarget(VM::class) }
        viewModel.navigationHandledByHost = true
        LaunchedEffect(viewModel, navController, router) {
            viewModel.navigationCommands.collect {
                if (router == null) {
                    withContext(Dispatchers.Main.immediate) { navController.apply(it) }
                } else {
                    router.dispatch(navController, it)
                }
            }
        }
        val route = R::class.simpleName ?: entry.destination.route ?: "Destino"
        val shared = remember(route, viewModel, entry) { EntryViewModel(route, viewModel, entry) }
        CompositionLocalProvider(LocalEntryViewModel provides shared) {
            screen()
        }
    }
    when (kind) {
        DestinationKind.Screen -> composable<R>(
            enterTransition = transition?.let { animation -> { with(animation) { enter() } } },
            exitTransition = transition?.let { animation -> { with(animation) { exit() } } },
            popEnterTransition = transition?.let { animation -> { with(animation) { popEnter() } } },
            popExitTransition = transition?.let { animation -> { with(animation) { popExit() } } },
        ) { content(it) }
        DestinationKind.Dialog -> dialog<R> { content(it) }
        DestinationKind.BottomSheet -> dialog<R>(
            dialogProperties = DialogProperties(usePlatformDefaultWidth = false),
        ) { entry ->
            Box(
                Modifier.fillMaxSize(),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .clickable {
                            if (navController.currentBackStackEntry == entry) {
                                navController.popBackStack()
                            }
                        },
                )
                Box(Modifier.pointerInput(Unit) { detectTapGestures(onTap = {}) }) { content(entry) }
            }
        }
    }
}
