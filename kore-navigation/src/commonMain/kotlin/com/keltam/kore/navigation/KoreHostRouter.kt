package com.keltam.kore.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.UncaughtIntentErrors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlin.reflect.KClass

internal const val DEEP_LINK_HOST_TIMEOUT_MS = 5_000L

internal const val KORE_ENTRY_WAS_AUTHORIZED = "com.keltam.kore.navigation.authorized"

internal fun KoreGraph.hostFor(compact: Boolean): KoreHostKey = if (compact) compactHost ?: host else host

/** Las operaciones del controlador y los montajes se ejecutan en el hilo de Compose. */
@PublishedApi
internal class KoreHostRouter(
    internal val registry: KoreDestinationRegistry,
    private val scope: CoroutineScope,
    internal var history: MutableStateFlow<List<KoreNavigationEvent>>? = null,
    internal val isCompact: () -> Boolean,
) {
    private val hosts = mutableStateMapOf<KoreHostKey, MountedHost>()
    private val controllers = mutableStateOf<Map<NavController, ObservedController>>(value = emptyMap())
    private val orders = Mutex()
    private val uiContext = Dispatchers.Main.immediate

    internal enum class Approval { Pending, Allowed, Denied, Failed }

    internal class Activation(
        val entry: NavBackStackEntry,
        val initial: Boolean,
    ) {
        var approval by mutableStateOf(value = Approval.Pending)
        var checking = false
        var onBrowserRedirect: (() -> Unit)? = null

        fun allow() {
            entry.savedStateHandle[KORE_ENTRY_WAS_AUTHORIZED] = true
            approval = Approval.Allowed
            onBrowserRedirect = null
        }

        fun deny() {
            entry.savedStateHandle[KORE_ENTRY_WAS_AUTHORIZED] = false
            approval = Approval.Denied
        }
    }

    private class MountedHost(
        val controller: NavController,
        val start: Any?,
    )

    private inner class ObservedController(
        controller: NavController,
    ) {
        var applyingOrder = false
        var users = 0
        var active by mutableStateOf(
            value = controller.currentBackStackEntry?.let {
                Activation(
                    entry = it,
                    initial = true,
                )
            },
        )
        private var sawEntry = active != null
        val listener = NavController.OnDestinationChangedListener { nav, _, _ ->
            val entry = nav.currentBackStackEntry
            if (active?.entry !== entry) {
                val previous = active?.entry
                active = entry?.let {
                    Activation(
                        entry = it,
                        initial = !sawEntry,
                    )
                }
                if (entry != null) {
                    sawEntry = true
                }
                if (previous != null && previous.id != entry?.id && !applyingOrder) {
                    // NavController publica la nueva pila después de avisar a sus listeners.
                    val cause = if (nav.currentBackStack.value.any { it.id == entry?.id }) {
                        KoreNavigationCause.SystemBack
                    } else {
                        KoreNavigationCause.External
                    }
                    record(
                        controller = nav,
                        from = previous,
                        to = entry,
                        cause = cause,
                    )
                }
            }
        }
    }

    private class GuardChecks(
        val routes: Set<Any>,
    ) : AbstractCoroutineContextElement(key = Key) {
        companion object Key : CoroutineContext.Key<GuardChecks>
    }

    fun observe(controller: NavController): () -> Unit {
        val observed = controllers.value[controller] ?: ObservedController(controller = controller).also {
            controllers.value += controller to it
            controller.addOnDestinationChangedListener(listener = it.listener)
        }
        observed.users++
        return {
            observed.users--
            if (observed.users == 0) {
                controller.removeOnDestinationChangedListener(listener = observed.listener)
                controllers.value -= controller
            }
        }
    }

    fun activation(controller: NavController): Activation? = controllers.value[controller]?.active

    fun isAuthorized(
        controller: NavController,
        entry: NavBackStackEntry,
    ): Boolean {
        if (registry.destination(route = entry.destination)?.guards.isNullOrEmpty()) {
            return true
        }
        val active = activation(controller = controller)?.takeIf { it.entry === entry }
        if (active?.approval == Approval.Allowed) {
            return true
        }
        return (active == null || active.approval == Approval.Failed) &&
            entry.savedStateHandle.get<Boolean>(key = KORE_ENTRY_WAS_AUTHORIZED) == true
    }

    fun mount(
        host: KoreHostKey,
        controller: NavController,
        start: Any? = null,
    ): () -> Unit {
        require(value = host !in hosts) { "Ya hay un controlador montado para $host en este ámbito" }
        hosts[host] = MountedHost(
            controller = controller,
            start = start,
        )
        val unobserve = observe(controller = controller)
        return {
            hosts.remove(key = host)
            unobserve()
        }
    }

    internal suspend fun start(route: Any): Any = withContext(context = uiContext) {
        reportFailures { guarded(initial = route) } ?: route
    }

    internal fun approveStart(
        controller: NavController,
        start: Any,
        route: Any,
        allowed: Any,
    ) {
        val active = activation(controller = controller) ?: return
        if (!controller.matches(
                entry = active.entry,
                route = route,
            )
        ) {
            return
        }
        if (allowed === route) {
            if (registry.destination(route = active.entry.destination)?.guards?.isNotEmpty() == true) {
                active.allow()
            }
            if (start !== allowed) {
                record(
                    controller = controller,
                    from = null,
                    to = active.entry,
                    cause = KoreNavigationCause.GuardRedirect,
                    start = start,
                )
            }
            return
        }
        // Se da tiempo a los hosts hermanos para completar su montaje.
        active.checking = true
        scope.launch(context = uiContext) {
            try {
                yield()
                orders.withLock {
                    if (activation(controller = controller) !== active ||
                        controller.currentBackStackEntry !== active.entry
                    ) {
                        return@withLock
                    }
                    val redirected = reportFailures {
                        val target = snapshot().requireTarget(
                            source = controller,
                            type = allowed::class,
                            origin = "KoreNavigation.start",
                        )
                        redirect(
                            target = target,
                            source = controller,
                            route = allowed,
                        )
                        if (target !== controller) {
                            active.deny()
                        }
                    }
                    if (redirected == null) {
                        active.allow()
                    }
                }
            } finally {
                active.checking = false
            }
        }
    }

    internal suspend fun approve(
        controller: NavController,
        active: Activation,
    ) = withContext(context = uiContext) {
        checkActivation(
            controller = controller,
            active = active,
            force = false,
        )
    }

    internal fun requestRevalidation() {
        // Se conserva el contexto de un check síncrono mediante la marca de la activación.
        val activeChecks = controllers.value.values
            .mapNotNull { it.active?.takeIf(predicate = Activation::checking) }
            .toSet()
        scope.launch(context = uiContext) { revalidate(skip = activeChecks) }
    }

    @PublishedApi
    @OptIn(KoreInternalApi::class)
    internal fun dispatch(
        source: NavController,
        command: NavCommand,
    ) {
        val receipt = command.receipt
        scope
            .launch(context = uiContext) {
                try {
                    val execution = execute(
                        source = source,
                        command = command,
                    )
                    val status = when {
                        execution == null -> NavOutcome.Status.Cancelled
                        execution.redirected -> NavOutcome.Status.Redirected
                        !execution.applied -> NavOutcome.Status.Rejected
                        else -> NavOutcome.Status.Applied
                    }
                    receipt?.complete(
                        value = NavOutcome(
                            status = status,
                            routeType = execution?.routeType,
                        ),
                    )
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    receipt?.complete(
                        value = NavOutcome(
                            status = NavOutcome.Status.Rejected,
                            error = error,
                        ),
                    )
                    report(error = error)
                }
            }.invokeOnCompletion {
                receipt?.complete(value = NavOutcome(status = NavOutcome.Status.Cancelled))
            }
    }

    fun activeHosts(): List<KoreHostKey> = hosts.keys.toList()

    internal suspend fun back(host: KoreHostKey): KoreNavigationResult {
        val controller = checkNotNull(value = hosts[host]?.controller) { "El host no está montado" }
        val actual = execute(
            source = controller,
            command = NavCommand.Back(
                viewModel = "KoreNavigation",
                action = "back",
                result = null,
            ),
            describeBack = true,
        )
        if (actual == null) {
            return KoreNavigationResult.Cancelled
        }
        if (!actual.applied) {
            return KoreNavigationResult.Failed(
                error = IllegalStateException("No hay un destino al que volver"),
            )
        }
        return actual.route?.let { KoreNavigationResult.Navigated(route = it) } ?: KoreNavigationResult.Applied
    }

    internal suspend fun navigate(
        type: String,
        json: String,
    ): KoreNavigationResult = withContext(context = uiContext) {
        navigateResolved(
            resolved = registry.resolveRoute(
                type = type,
                json = json,
            ),
            cause = KoreNavigationCause.Text,
        )
    }

    internal suspend fun open(
        url: String,
        waitForHost: Boolean = false,
    ): KoreNavigationResult = withContext(context = uiContext) {
        val resolved = registry.resolveLink(url = url)
        if (waitForHost && resolved is KoreNavigationResult.Navigated) {
            val mounted = withTimeoutOrNull(timeMillis = DEEP_LINK_HOST_TIMEOUT_MS) {
                snapshotFlow {
                    hostForRoute(type = resolved.route::class)?.let(block = hosts::containsKey) == true
                }.first { it }
            }
            if (mounted == null) {
                return@withContext KoreNavigationResult.Failed(
                    error = IllegalStateException(
                        "El host de la ruta ${resolved.route::class} " +
                            "no se montó en ${DEEP_LINK_HOST_TIMEOUT_MS} ms",
                    ),
                )
            }
        }
        navigateResolved(
            resolved = resolved,
            cause = KoreNavigationCause.DeepLink,
        )
    }

    private suspend fun navigateResolved(
        resolved: KoreNavigationResult,
        cause: KoreNavigationCause,
    ): KoreNavigationResult {
        if (resolved !is KoreNavigationResult.Navigated) {
            return resolved
        }
        val actual = execute(
            source = null,
            command = NavCommand.Navigate(
                viewModel = "KoreNavigation",
                action = "navigate",
                route = resolved.route,
                options = NavOptions(),
            ),
            cause = cause,
        )
        return actual?.route?.let { KoreNavigationResult.Navigated(route = it) } ?: KoreNavigationResult.Cancelled
    }

    internal suspend fun revalidate(skip: Set<Activation> = emptySet()) = withContext(context = uiContext) {
        hosts.values.map { it.controller }.forEach { controller ->
            val active = activation(controller = controller)
            if (active != null && active !in skip) {
                checkActivation(
                    controller = controller,
                    active = active,
                    force = true,
                )
            }
        }
    }

    private suspend fun checkActivation(
        controller: NavController,
        active: Activation,
        force: Boolean,
    ) {
        if (activation(controller = controller) !== active || active.checking ||
            (!force && active.approval != Approval.Pending)
        ) {
            return
        }
        val snapshot = snapshot()
        active.checking = true
        try {
            val route = registry.guardedRoute(entry = active.entry) ?: return
            if (route in coroutineContext[GuardChecks]?.routes.orEmpty()) {
                return
            }
            val allowed = guarded(initial = route)
            orders.withLock {
                if (!snapshot.isCurrent(controller = controller)) {
                    return@withLock
                }
                if (allowed === route) {
                    active.allow()
                } else {
                    if (!snapshot.hasSameTarget(
                            source = controller,
                            type = allowed::class,
                        )
                    ) {
                        if (active.approval == Approval.Pending) {
                            active.approval = Approval.Failed
                        }
                        return@withLock
                    }
                    val target = snapshot.requireTarget(
                        source = controller,
                        type = allowed::class,
                        origin = "KoreNavigation.revalidate",
                    )
                    if (snapshot.isCurrent(controller = target)) {
                        if (target === controller) {
                            active.onBrowserRedirect?.invoke()
                        }
                        redirect(
                            target = target,
                            source = controller,
                            route = allowed,
                        )
                        if (target !== controller) {
                            active.deny()
                        }
                    } else {
                        // El host de destino cambió durante el check. Se conserva la autorización anterior.
                        if (active.approval == Approval.Pending) {
                            active.approval = Approval.Failed
                        }
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            if (snapshot.isCurrent(controller = controller)) {
                report(error = error)
                if (active.approval == Approval.Pending) {
                    // Un NavHost propio ya montó su inicio cuando se comprueba su primer destino.
                    if (active.initial && active.entry.destination === controller.graph.findStartDestination()) {
                        active.allow()
                    } else {
                        active.approval = Approval.Failed
                    }
                }
            }
        } finally {
            active.checking = false
            if (active.approval != Approval.Pending || activation(controller = controller) !== active) {
                active.onBrowserRedirect = null
            }
        }
    }

    private fun snapshot(): HostSnapshot = HostSnapshot(
        mounted = hosts.toMap(),
        activations = controllers.value.mapValues { it.value.active },
        compact = isCompact(),
    )

    private inner class HostSnapshot(
        private val mounted: Map<KoreHostKey, MountedHost>,
        private val activations: Map<NavController, Activation?>,
        private val compact: Boolean,
    ) {
        fun isCurrent(controller: NavController): Boolean =
            controller in activations && controller in controllers.value &&
                activations[controller] === activation(controller = controller) &&
                activations[controller]?.entry === controller.currentBackStackEntry &&
                mounted.values.singleOrNull { it.controller === controller } ===
                hosts.values.singleOrNull { it.controller === controller }

        fun hasSameTarget(
            source: NavController?,
            type: KClass<*>?,
        ): Boolean = target(
            source = source,
            type = type,
        ) === snapshot().target(
            source = source,
            type = type,
        )

        fun requireTarget(
            source: NavController?,
            type: KClass<*>?,
            origin: String,
        ): NavController = checkNotNull(
            value = target(
                source = source,
                type = type,
            ),
        ) {
            "$origin: el host ${type?.let(block = ::hostForRoute)} de la ruta $type no está montado"
        }

        private fun target(
            source: NavController?,
            type: KClass<*>?,
        ): NavController? {
            if (type == null) {
                return source
            }
            val host = registry.destination(route = type)?.graph?.hostFor(compact = compact) ?: return source
            val standalone = source?.takeIf { controller -> mounted.values.none { it.controller === controller } }
            if (standalone != null && standalone.graph.findNode(route = type) != null) {
                return standalone
            }
            return mounted[host]?.controller ?: standalone
        }
    }

    fun hostForRoute(type: KClass<*>): KoreHostKey? = registry
        .destination(
            route = type,
        )?.graph
        ?.hostFor(compact = isCompact())

    private data class Execution(
        val route: Any?,
        val redirected: Boolean,
        val applied: Boolean,
        val routeType: String?,
    )

    private suspend fun execute(
        source: NavController?,
        command: NavCommand,
        cause: KoreNavigationCause = when (command) {
            is NavCommand.Back, is NavCommand.BackTo -> KoreNavigationCause.Back
            else -> KoreNavigationCause.Action
        },
        describeBack: Boolean = false,
    ): Execution? {
        val type = command.targetType()
        val origin = "${command.viewModel}.${command.action}"
        val snapshot = snapshot()
        val target = snapshot.requireTarget(
            source = source,
            type = type,
            origin = origin,
        )
        val route = registry.routeToGuard(
            command = command,
            target = target,
        )
        var linkStart: Any? = null
        val allowed = try {
            val checked = route?.let { guarded(initial = it) }
            if (cause == KoreNavigationCause.DeepLink && checked != null && checked === route) {
                require(value = target.graph.findNode(route = checked::class) != null) {
                    "El destino ${checked::class} no está instalado en el host del enlace"
                }
                val start = hosts.values.firstOrNull { it.controller === target }?.start
                if (start != null && target.graph.findNode(route = start::class) != null &&
                    (start == checked || target.containsRoute(route = start) || guarded(initial = start) === start)
                ) {
                    linkStart = start
                }
            }
            checked
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            if (!snapshot.isCurrent(controller = target) || !snapshot.hasSameTarget(
                    source = source,
                    type = type,
                ) ||
                (source != null && !snapshot.isCurrent(controller = source))
            ) {
                return null
            }
            throw error
        }
        return orders.withLock {
            if (!snapshot.isCurrent(controller = target) ||
                (source != null && !snapshot.isCurrent(controller = source))
            ) {
                return@withLock null
            }
            if (!snapshot.hasSameTarget(
                    source = source,
                    type = type,
                )
            ) {
                return@withLock null
            }
            val redirectedByGuard = allowed != null && allowed !== route
            val before = target.currentBackStackEntry
            if (redirectedByGuard) {
                val redirectSource = source ?: target
                if (!snapshot.hasSameTarget(
                        source = redirectSource,
                        type = allowed::class,
                    )
                ) {
                    return@withLock null
                }
                val redirected = snapshot.requireTarget(
                    source = redirectSource,
                    type = allowed::class,
                    origin = origin,
                )
                if (!snapshot.isCurrent(controller = redirected)) {
                    return@withLock null
                }
                redirect(
                    target = redirected,
                    source = redirectSource,
                    route = allowed,
                    origin = command.takeUnless { source == null || describeBack },
                    cause = if (cause == KoreNavigationCause.DeepLink) cause else KoreNavigationCause.GuardRedirect,
                )
                val result = (command as? NavCommand.Back)?.result
                if (result != null) {
                    report(
                        error = IllegalStateException(
                            "$origin: el redirect descartó el resultado ${result::class}",
                        ),
                    )
                }
            } else {
                applyObserved(
                    target = target,
                    source = source ?: target,
                    cause = cause,
                    command = command.takeUnless {
                        source ==
                            null ||
                            describeBack
                    },
                ) {
                    linkStart?.let { start ->
                        val current = target.currentBackStackEntry
                        val alreadyOnLink =
                            current != null && allowed != null && target.matches(
                                entry = current,
                                route = allowed,
                            )
                        val directlyAboveStart =
                            target.previousBackStackEntry?.let {
                                target.matches(
                                    entry = it,
                                    route = start,
                                )
                            } == true
                        if (!alreadyOnLink || !directlyAboveStart) {
                            if (target.containsRoute(route = start)) {
                                target.popBackStack(
                                    route = start,
                                    inclusive = false,
                                )
                            } else if (start != allowed) {
                                target.navigate(route = start)
                                activation(controller = target)?.allow()
                            }
                        }
                    }
                    if (cause != KoreNavigationCause.DeepLink || allowed == null ||
                        target.currentBackStackEntry?.let {
                            target.matches(
                                entry = it,
                                route = allowed,
                            )
                        } != true
                    ) {
                        target.apply(
                            command = command,
                            registry = registry,
                        )
                    }
                }
                val current = activation(controller = target)
                if (current != null && allowed != null &&
                    registry.destination(route = allowed::class)?.guards?.isNotEmpty() == true &&
                    target.matches(
                        entry = current.entry,
                        route = allowed,
                    )
                ) {
                    current.allow()
                }
            }
            val current = target.currentBackStackEntry
            val isBack = command is NavCommand.Back || command is NavCommand.BackTo
            val applied = redirectedByGuard || !isBack || before !== current
            val finalDestination = if (redirectedByGuard) {
                registry.destination(route = allowed::class)
            } else {
                current?.destination?.let(block = registry::destination)
            }
            val finalRoute = allowed ?: if (describeBack && applied && current != null && finalDestination != null) {
                reportFailures {
                    registry.typedRoute(
                        destination = finalDestination,
                        entry = current,
                    )
                }
            } else {
                null
            }
            Execution(
                route = finalRoute,
                redirected = redirectedByGuard,
                applied = applied,
                routeType = finalDestination?.serialName,
            )
        }
    }

    private fun NavController.containsRoute(route: Any): Boolean = entryFor(route = route) != null

    private fun NavController.matches(
        entry: NavBackStackEntry,
        route: Any,
    ): Boolean = entryFor(route = route) === entry

    private fun NavController.entryFor(route: Any): NavBackStackEntry? = try {
        getBackStackEntry(route = route)
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun redirect(
        target: NavController,
        source: NavController,
        route: Any,
        origin: NavCommand? = null,
        cause: KoreNavigationCause = KoreNavigationCause.GuardRedirect,
    ) {
        applyObserved(
            target = target,
            source = source,
            cause = cause,
            command = origin,
        ) {
            target.apply(
                command = NavCommand.ReplaceAll(
                    viewModel = origin?.viewModel ?: "KoreNavigation",
                    action =
                        origin?.action ?: "redirect",
                    route = route,
                ),
            )
        }
        val current = activation(controller = target)
        if (current != null && registry.destination(route = route::class)?.guards?.isNotEmpty() == true) {
            current.allow()
        }
    }

    fun activeEntry(host: KoreHostKey): NavBackStackEntry? {
        val controller = hosts[host]?.controller ?: return null
        val entry = activation(controller = controller)?.entry ?: return null
        return entry.takeIf {
            isAuthorized(
                controller = controller,
                entry = it,
            )
        }
    }

    @OptIn(KoreInternalApi::class)
    fun activeScreen(host: KoreHostKey): KoreActiveScreen? {
        val entry = activeEntry(host = host) ?: return null
        val destination = registry.destination(route = entry.destination) ?: return null
        val route = registry.observedRoute(
            destination = destination,
            entry = entry,
        )
        return KoreActiveScreen(
            id = entry.id,
            route = route,
            viewModel = entry.liveKoreViewModel(model = destination.viewModel),
        )
    }

    private inline fun applyObserved(
        target: NavController,
        source: NavController,
        cause: KoreNavigationCause,
        command: NavCommand?,
        apply: () -> Unit,
    ) {
        val observed = checkNotNull(value = controllers.value[target])
        val before = observed.active?.entry
        val from = activation(controller = source)?.entry
        observed.applyingOrder = true
        try {
            apply()
        } finally {
            observed.applyingOrder = false
        }
        val after = observed.active?.entry
        if (before?.id != after?.id) {
            record(
                controller = target,
                from = from,
                to = after,
                cause = cause,
                command = command,
            )
        }
    }

    internal fun hostOf(controller: NavController): KoreHostKey? =
        hosts.entries.firstOrNull { it.value.controller === controller }?.key

    private suspend fun guarded(initial: Any): Any {
        var route = initial
        val nested = coroutineContext[GuardChecks]?.routes.orEmpty()
        val visited = mutableSetOf<Any>()
        while (true) {
            check(value = route !in nested && visited.add(element = route)) {
                "Ciclo de redirects de guards: ${(visited.toList() + route).joinToString(
                    separator = " → ",
                ) { it::class.toString() }}"
            }
            check(value = visited.size <= 32) { "Se superó el límite de redirects de guards para ${initial::class}" }
            val destination = registry.destination(route = route::class)
            check(
                value = destination != null || route === initial,
            ) { "El destino del redirect ${route::class} no está registrado" }
            val redirect = withContext(context = GuardChecks(routes = nested + visited)) {
                destination?.guards.orEmpty().firstNotNullOfOrNull { key ->
                    registry.guardsByKey
                        .getValue(key = key)
                        .resolve()
                        .check(route = route) as? GuardResult.Redirect
                }
            } ?: return route
            route = redirect.route
        }
    }

    internal inline fun <T> reportFailures(block: () -> T): T? = try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) {
        report(error = error)
        null
    }

    @OptIn(KoreInternalApi::class)
    private fun report(error: Throwable) = UncaughtIntentErrors.reportNavigationError(error = error)
}
