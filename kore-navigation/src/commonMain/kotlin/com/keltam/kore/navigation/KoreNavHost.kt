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
): Unit = koreDestinations(
    graph = graph,
    navController = navController,
    registry = KoinPlatform.getKoin().get(),
)

/** Registra los destinos de [graph] desde un registro explícito, con sus guards. */
public fun NavGraphBuilder.koreDestinations(
    graph: KoreGraph,
    navController: NavController,
    registry: KoreDestinationRegistry,
): Unit {
    registry.destinations.filter { it.graph == graph }.forEach { destination ->
        destination.install(this, navController, registry.transition(destination = destination), registry)
    }
}

/** Permite que todos los hosts de una ventana compartan la configuración compacta. */
public val LocalKoreCompact: ProvidableCompositionLocal<Boolean> =
    staticCompositionLocalOf { false }

/** Aplica órdenes desde el host que contiene al composable, incluida su Shell. */
public val LocalKoreNavigation: ProvidableCompositionLocal<(NavCommand) -> Unit> =
    staticCompositionLocalOf { error(message = "La navegación requiere KoreNavHost o KoreShellHost") }

/**
 * Conecta las órdenes de este ViewModel al router del host actual mientras el composable esté montado.
 * Las rutas eligen el host según su grafo y Atrás sin ruta actúa sobre el host actual.
 * Usa una sola conexión por ViewModel. Los destinos generados ya tienen su propio consumidor.
 */
@Composable
public fun KoreViewModel<*, *, *>.NavigateWithKore(): Unit = OnNavigation(handle = LocalKoreNavigation.current)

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
    registry = registry,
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
    val compact = rememberUpdatedState(newValue = LocalKoreCompact.current)
    val scope = rememberCoroutineScope()
    val outer = LocalKoreHostRouter.current == null
    val shared = KoinPlatform.getKoinOrNull()?.getOrNull<KoreNavigation>()
    check(value = navigation == null || shared == null || navigation === shared) {
        "[Kore] Pasa koinInject<KoreNavigation>() o llama a KoreNavigationScope sin el parámetro navigation."
    }
    val access = navigation ?: shared.takeIf { outer }
    val router = remember(
        key1 = registry,
        key2 = scope,
    ) {
        KoreHostRouter(
            registry = registry,
            scope = scope,
        ) { compact.value }
    }
    DisposableEffect(
        key1 = router,
        key2 = access,
        key3 = outer,
    ) {
        if (!outer || access !== shared) {
            check(value = access?.router == null) { "[Kore] KoreNavigation ya está conectado a un ámbito" }
        }
        val detach = access?.attach(router = router)
        onDispose { detach?.invoke() }
    }
    ProvideKoreHostRouter(
        router = router,
        content = content,
    )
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
        router == null -> KoreNavigationScope(registry = registry) {
            MountedKoreNavHost(
                start = start,
                navController = navController,
                graphs = graphs,
                host = host,
                transition = transition,
                registry = registry,
            )
        }
        router.registry !== registry || host in mountedKeys -> {
            val scope = rememberCoroutineScope()
            val nestedRouter =
                remember(
                    key1 = registry,
                    key2 = router,
                    key3 = scope,
                ) {
                    KoreHostRouter(
                        registry = registry,
                        scope = scope,
                        isCompact = router.isCompact,
                    )
                }
            ProvideKoreHostRouter(router = nestedRouter) {
                MountedKoreNavHost(
                    start = start,
                    navController = navController,
                    graphs = graphs,
                    host = host,
                    transition = transition,
                    registry = registry,
                )
            }
        }
        else -> MountedKoreNavHost(
            start = start,
            navController = navController,
            graphs = graphs,
            host = host,
            transition = transition,
            registry = registry,
        )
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
    val destinations = remember(
        key1 = registry,
        key2 = host,
        key3 = graphs,
    ) {
        registry.destinations.filter {
            (it.graph.host == host || it.graph.compactHost == host) && (graphs == null || it.graph in graphs)
        }
    }
    require(value = destinations.any { it.route == start::class }) {
        "El destino inicial ${start::class} no pertenece al host $host"
    }

    val router = checkNotNull(value = LocalKoreHostRouter.current)
    val startDestination = destinations.first { it.route == start::class }
    var allowedStart by remember(
        key1 = router,
        key2 = navController,
        key3 = start,
    ) {
        mutableStateOf<Any?>(value = start.takeIf { startDestination.guards.isEmpty() })
    }
    if (allowedStart == null) {
        LaunchedEffect(
            key1 = router,
            key2 = navController,
            key3 = start,
        ) {
            allowedStart = router.start(route = start)
        }
        return
    }
    val allowed = checkNotNull(value = allowedStart)
    val initial = allowed.takeIf { route ->
        router.hostForRoute(type = route::class) == host && destinations.any { it.route == route::class }
    } ?: start
    DisposableEffect(router, host, navController, start, initial, allowed) {
        val unmount = router.mount(
            host = host,
            controller = navController,
            start = start,
        )
        router.approveStart(
            controller = navController,
            start = start,
            route = initial,
            allowed = allowed,
        )
        onDispose { unmount() }
    }
    val historyBound = LocalKoreBrowserHistoryBound.current
    if (host == MainHost && !historyBound) {
        val bindHistory = LocalKoreBrowserHistoryBinder.current
        val deepLinks = LocalKoreDeepLinkQueue.current
        LaunchedEffect(
            key1 = navController,
            key2 = router,
            key3 = bindHistory,
            key4 = deepLinks,
        ) {
            // Lee la URL de arranque antes de que el historial escriba en la barra.
            launch(start = CoroutineStart.UNDISPATCHED) { deepLinks.deliverInitialTo(router = router) }
            launch(start = CoroutineStart.UNDISPATCHED) { bindHistory(navController, router) }
            deepLinks.deliverTo(router = router)
        }
    }
    CompositionLocalProvider(
        LocalMountedHostKeys provides (LocalMountedHostKeys.current + host),
        LocalKoreBrowserHistoryBound provides (historyBound || host == MainHost),
    ) {
        KoreShellHost(
            navController = navController,
            registry = registry,
        ) {
            val defaultTransition by rememberUpdatedState(newValue = transition)
            val install = remember(
                key1 = destinations,
                key2 = navController,
                key3 = registry,
            ) {
                val builder: NavGraphBuilder.() -> Unit = {
                    destinations.forEach { destination ->
                        destination.install(
                            this,
                            navController,
                            registry.transition(
                                destination = destination,
                            ),
                            registry,
                        )
                    }
                }
                builder
            }
            NavHost(
                navController = navController,
                startDestination = initial,
                enterTransition = {
                    with(
                        receiver = defaultTransition,
                    ) { enter() } ?: with(receiver = NavigationDefaultTransition) { enter() }
                },
                exitTransition = {
                    with(receiver = defaultTransition) { exit() }
                        ?: with(receiver = NavigationDefaultTransition) { exit() }
                },
                popEnterTransition = {
                    with(receiver = defaultTransition) { popEnter() }
                        ?: with(receiver = NavigationDefaultTransition) { enter() }
                },
                popExitTransition = {
                    with(receiver = defaultTransition) { popExit() }
                        ?: with(receiver = NavigationDefaultTransition) { exit() }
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
        ?.let(block = registry::destination)
        ?.takeIf { it.kind == DestinationKind.Screen }
        ?.shell
    val currentContent by rememberUpdatedState(newValue = content)
    val movableHost = remember(key1 = navController) { movableContentOf { currentContent() } }
    val router = rememberDestinationRouter(
        controller = navController,
        registry = registry,
    )
    val navigate: (NavCommand) -> Unit = remember(
        key1 = router,
        key2 = navController,
    ) {
        { command ->
            router?.dispatch(
                source = navController,
                command = command,
            )
        }
    }
    CompositionLocalProvider(value = LocalKoreNavigation provides navigate) {
        key(shell) {
            if (shell == null) movableHost() else registry.shellsByKey.getValue(key = shell).content(movableHost)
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
    val compact = rememberUpdatedState(newValue = LocalKoreCompact.current)
    val scope = rememberCoroutineScope()
    var router by remember(
        key1 = controller,
        key2 = registry,
        key3 = parent,
    ) { mutableStateOf(value = parent) }
    DisposableEffect(
        key1 = controller,
        key2 = registry,
        key3 = parent,
    ) {
        val detach = when {
            parent != null -> parent.observe(controller = controller)
            registry != null -> {
                val (standalone, release) = registry.attachStandalone(
                    controller = controller,
                    context = scope.coroutineContext,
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
    if (registry.destination(route = entry.destination)?.guards.isNullOrEmpty()) {
        return true
    }
    val active = activation(controller = controller)?.takeIf { it.entry === entry }
    if (active != null) {
        LaunchedEffect(
            key1 = this,
            key2 = controller,
            key3 = active,
        ) {
            approve(
                controller = controller,
                active = active,
            )
        }
    }
    return isAuthorized(
        controller = controller,
        entry = entry,
    )
}

/** Lee la ruta tipada para los guards de una entrada generada. */
public inline fun <reified R : Any> koreEntryRoute(entry: NavBackStackEntry): R = entry.toRoute()

/** Lee los argumentos tipados de la entrada que creó este ViewModel. */
@OptIn(KoreInternalApi::class)
public inline fun <reified R : Any> KoreViewModel<*, *, *>.route(): R = koreSavedStateHandle.toRoute()

/** Aplica directamente una orden al controlador. Llama a esta función en el hilo de UI. */
@MainThread
public fun NavController.apply(command: NavCommand): Unit = apply(
    command = command,
    registry = null,
)

internal fun NavController.apply(
    command: NavCommand,
    registry: KoreDestinationRegistry?,
) {
    when (command) {
        is NavCommand.Navigate -> navigateKore(
            route = command.route,
            options = command.options,
        )
        is NavCommand.Back -> {
            val previous = previousBackStackEntry
            if (previous != null && popBackStack() && command.result != null) {
                previous.deliverKoreResult(
                    command = command,
                    model = registry?.destination(route = previous.destination)?.viewModel,
                )
            }
        }
        is NavCommand.BackTo -> popBackStack(
            route = command.route,
            inclusive = command.inclusive,
        )
        is NavCommand.ReplaceAll -> navigate(route = command.route) {
            // Navigation llama al parámetro id en Android y route en los demás targets.
            @Suppress("KORE_POSITIONAL_ARGUMENT")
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
        navigate(route = route) {
            // Navigation llama al parámetro id en Android y route en los demás targets.
            @Suppress("KORE_POSITIONAL_ARGUMENT")
            popUpTo(graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
        return
    }

    val singleTop = options.singleTop
    if (singleTop && pop != null) {
        popBackStack(
            route = pop.route,
            inclusive = pop.inclusive,
            saveState = options.restoreStack,
        )
    }

    val top = currentBackStackEntry
    val replaceTop = singleTop && top != null && top.destination.hasRoute(route = route::class) && try {
        getBackStackEntry(route = route) != top
    } catch (_: IllegalArgumentException) {
        true
    }

    navigate(route = route) {
        // La entrada anterior puede tener el mismo tipo de ruta. Al reemplazar, siempre se crea una nueva.
        launchSingleTop = singleTop && !replaceTop
        restoreState = options.restoreStack
        if (replaceTop) {
            // Navigation llama al parámetro id en Android y route en los demás targets.
            @Suppress("KORE_POSITIONAL_ARGUMENT")
            popUpTo(checkNotNull(value = top).destination.id) { inclusive = true }
        } else if (pop != null && !singleTop) {
            popUpTo(route = pop.route) {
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
): Unit = koreDestination<R, VM>(
    kind = kind,
    navController = navController,
    transition = null,
    screen = screen,
)

/** Instala el destino con la transición resuelta por el registro. */
@OptIn(KoreInternalApi::class)
public inline fun <reified R : Any, reified VM : KoreViewModel<*, *, *>> NavGraphBuilder.koreDestination(
    kind: DestinationKind,
    navController: NavController,
    transition: NavTransition?,
    noinline screen: @Composable () -> Unit,
): Unit = koreDestination<R, VM>(
    kind = kind,
    navController = navController,
    transition = transition,
    registry = null,
    screen = screen,
)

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
        val router = rememberDestinationRouter(
            controller = navController,
            registry = registry,
        )
        if (router == null && registry != null) {
            return@letContent
        }
        if (router != null && !router.authorizes(
                controller = navController,
                entry = entry,
            )
        ) {
            return@letContent
        }
        val viewModel = koinViewModel<VM>(
            viewModelStoreOwner = entry,
            extras = entry.defaultViewModelCreationExtras,
        )
        SideEffect { entry.bindKoreResultTarget(type = VM::class) }
        viewModel.navigationHandledByHost = true
        LaunchedEffect(
            key1 = viewModel,
            key2 = navController,
            key3 = router,
        ) {
            viewModel.navigationCommands.collect {
                if (router == null) {
                    withContext(context = Dispatchers.Main.immediate) { navController.apply(command = it) }
                } else {
                    router.dispatch(
                        source = navController,
                        command = it,
                    )
                }
            }
        }
        val route = R::class.simpleName ?: entry.destination.route ?: "Destino"
        val shared =
            remember(
                key1 = route,
                key2 = viewModel,
                key3 = entry,
            ) {
                EntryViewModel(
                    route = route,
                    model = viewModel,
                    owner = entry,
                )
            }
        CompositionLocalProvider(value = LocalEntryViewModel provides shared) {
            screen()
        }
    }
    when (kind) {
        DestinationKind.Screen -> composable<R>(
            enterTransition = transition?.let { animation -> { with(receiver = animation) { enter() } } },
            exitTransition = transition?.let { animation -> { with(receiver = animation) { exit() } } },
            popEnterTransition = transition?.let { animation -> { with(receiver = animation) { popEnter() } } },
            popExitTransition = transition?.let { animation -> { with(receiver = animation) { popExit() } } },
        ) { content(it) }
        DestinationKind.Dialog -> dialog<R> { content(it) }
        DestinationKind.BottomSheet -> dialog<R>(
            dialogProperties = DialogProperties(usePlatformDefaultWidth = false),
        ) { entry ->
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable {
                            if (navController.currentBackStackEntry == entry) {
                                navController.popBackStack()
                            }
                        },
                )
                Box(modifier = Modifier.pointerInput(key1 = Unit) { detectTapGestures(onTap = {}) }) { content(entry) }
            }
        }
    }
}
