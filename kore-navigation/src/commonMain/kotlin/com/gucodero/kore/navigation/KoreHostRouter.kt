package com.gucodero.kore.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.setValue
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavGraph
import androidx.navigation.NavGraph.Companion.findStartDestination
import com.gucodero.kore.KoreInternalApi
import com.gucodero.kore.UncaughtIntentErrors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
import kotlin.time.Clock

internal const val DEEP_LINK_HOST_TIMEOUT_MS = 5_000L

internal const val KORE_ENTRY_WAS_AUTHORIZED = "com.gucodero.kore.navigation.authorized"

internal fun KoreGraph.hostFor(compact: Boolean): KoreHostKey = if (compact) compactHost ?: host else host

/** Acceso al router de una ventana desde código que no participa en la composición. */
public class KoreNavigation {
    private val mountedRouters = mutableListOf<KoreHostRouter>()
    internal val router: KoreHostRouter? get() = mountedRouters.firstOrNull()
    private val historyBuffer = MutableStateFlow<List<KoreNavigationEvent>>(emptyList())

    /** Últimas 50 navegaciones efectivas del ámbito, con la más reciente al final. */
    public val history: StateFlow<List<KoreNavigationEvent>> = historyBuffer.asStateFlow()

    internal fun attach(router: KoreHostRouter): () -> Unit {
        mountedRouters.add(router)
        if (this.router === router) router.history = historyBuffer
        return {
            val wasOwner = this.router === router
            mountedRouters.remove(router)
            if (wasOwner) {
                router.history = null
                this.router?.history = historyBuffer
            }
        }
    }

    /** Lee en el hilo de UI la entrada activa del [host], o devuelve null si no está disponible. */
    @KoreInternalApi
    public suspend fun activeScreen(host: KoreHostKey): KoreActiveScreen? = withContext(Dispatchers.Main.immediate) {
        router?.activeScreen(host)
    }

    /** Identifica la entrada activa y autorizada sin decodificar sus argumentos. */
    @KoreInternalApi
    public suspend fun activeScreenId(host: KoreHostKey): String? = withContext(Dispatchers.Main.immediate) {
        router?.activeEntry(host)?.id
    }

    /** Devuelve las claves de los hosts montados en este ámbito. */
    @KoreInternalApi
    public suspend fun activeHosts(): List<KoreHostKey> = withContext(Dispatchers.Main.immediate) {
        router?.activeHosts().orEmpty()
    }

    /** Grafos registrados por nombre serial de ruta. */
    @KoreInternalApi
    public suspend fun routeGraphs(): Map<String, KoreGraph> = withContext(Dispatchers.Main.immediate) {
        router?.registry?.destinations?.associate { it.serialName to it.graph }.orEmpty()
    }

    /** Identifica una ruta registrada sin codificar sus argumentos. */
    @KoreInternalApi
    public suspend fun routeType(route: KClass<*>): String? = withContext(Dispatchers.Main.immediate) {
        router?.registry?.destination(route)?.serialName
    }

    /** Codifica una ruta resuelta con el registro del ámbito. */
    @KoreInternalApi
    public suspend fun describeRoute(route: Any): KoreObservedRoute? = withContext(Dispatchers.Main.immediate) {
        val registry = router?.registry ?: return@withContext null
        registry.destination(route::class)?.let { registry.observedRoute(it, route) }
    }

    /** Retrocede en el host indicado pasando por los guards. */
    public suspend fun back(host: KoreHostKey = MainHost): KoreNavigationResult = withRouter { back(host) }

    /**
     * Resuelve y aplica una ruta por nombre serial. [KoreNavigationResult.Navigated] contiene la ruta
     * final, incluidos los redirects. Los fallos operativos devuelven [KoreNavigationResult.Failed].
     * Si otra navegación invalida la orden durante un check, devuelve [KoreNavigationResult.Cancelled].
     * La cancelación de la corrutina se propaga.
     */
    public suspend fun navigate(type: String, json: String): KoreNavigationResult =
        withRouter { navigate(type, json) }

    /**
     * Abre una URL registrada, valida sus argumentos y ejecuta los guards del destino.
     * Con un esquema propio, `notasapp://notes/42` y `notasapp:///notes/42` abren el mismo camino.
     */
    public suspend fun open(url: String): KoreNavigationResult = withRouter { open(url) }

    private suspend fun withRouter(action: suspend KoreHostRouter.() -> KoreNavigationResult): KoreNavigationResult =
        try {
            withContext(Dispatchers.Main.immediate) {
                checkNotNull(router) { "El ámbito de navegación no está montado" }.action()
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            KoreNavigationResult.Failed(error)
        }

    /** Encola una revalidación desde el hilo de UI, incluso durante el check de un guard. */
    public fun requestRevalidation() {
        router?.requestRevalidation()
    }

    /** Solicita una comprobación de la entrada activa de cada host de este ámbito. */
    public suspend fun revalidate(): Unit = withContext(Dispatchers.Main.immediate) {
        router?.revalidate()
    }
}

/** Las operaciones del controlador y los montajes se ejecutan en el hilo de Compose. */
@PublishedApi
internal class KoreHostRouter(
    internal val registry: KoreDestinationRegistry,
    private val scope: CoroutineScope,
    internal var history: MutableStateFlow<List<KoreNavigationEvent>>? = null,
    internal val isCompact: () -> Boolean,
) {
    private val hosts = mutableStateMapOf<KoreHostKey, MountedHost>()
    private val controllers = mutableStateOf<Map<NavController, ObservedController>>(emptyMap())
    private val orders = Mutex()
    private val uiContext = Dispatchers.Main.immediate

    internal enum class Approval { Pending, Allowed, Denied, Failed }

    internal class Activation(val entry: NavBackStackEntry, val initial: Boolean) {
        var approval by mutableStateOf(Approval.Pending)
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

    private class MountedHost(val controller: NavController, val start: Any?)

    private inner class ObservedController(controller: NavController) {
        var applyingOrder = false
        var users = 0
        var active by mutableStateOf(controller.currentBackStackEntry?.let { Activation(it, initial = true) })
        private var sawEntry = active != null
        val listener = NavController.OnDestinationChangedListener { nav, _, _ ->
            val entry = nav.currentBackStackEntry
            if (active?.entry !== entry) {
                val previous = active?.entry
                active = entry?.let { Activation(it, initial = !sawEntry) }
                if (entry != null) sawEntry = true
                if (previous != null && previous.id != entry?.id && !applyingOrder) {
                    // NavController publica la nueva pila después de avisar a sus listeners.
                    val cause = if (nav.currentBackStack.value.any { it.id == entry?.id }) {
                        KoreNavigationCause.SystemBack
                    } else {
                        KoreNavigationCause.External
                    }
                    record(nav, previous, entry, cause)
                }
            }
        }
    }

    private class GuardChecks(val routes: Set<Any>) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<GuardChecks>
    }

    fun observe(controller: NavController): () -> Unit {
        val observed = controllers.value[controller] ?: ObservedController(controller).also {
            controllers.value += controller to it
            controller.addOnDestinationChangedListener(it.listener)
        }
        observed.users++
        return {
            observed.users--
            if (observed.users == 0) {
                controller.removeOnDestinationChangedListener(observed.listener)
                controllers.value -= controller
            }
        }
    }

    fun activation(controller: NavController): Activation? = controllers.value[controller]?.active

    fun isAuthorized(controller: NavController, entry: NavBackStackEntry): Boolean {
        if (registry.destination(entry.destination)?.guards.isNullOrEmpty()) return true
        val active = activation(controller)?.takeIf { it.entry === entry }
        if (active?.approval == Approval.Allowed) return true
        return (active == null || active.approval == Approval.Failed) &&
            entry.savedStateHandle.get<Boolean>(KORE_ENTRY_WAS_AUTHORIZED) == true
    }

    fun mount(host: KoreHostKey, controller: NavController, start: Any? = null): () -> Unit {
        require(host !in hosts) { "Ya hay un controlador montado para $host en este ámbito" }
        hosts[host] = MountedHost(controller, start)
        val unobserve = observe(controller)
        return {
            hosts.remove(host)
            unobserve()
        }
    }

    internal suspend fun start(route: Any): Any = withContext(uiContext) {
        reportFailures { guarded(route) } ?: route
    }

    internal fun approveStart(controller: NavController, start: Any, route: Any, allowed: Any) {
        val active = activation(controller) ?: return
        if (!controller.matches(active.entry, route)) return
        if (allowed === route) {
            if (registry.destination(active.entry.destination)?.guards?.isNotEmpty() == true) active.allow()
            if (start !== allowed) {
                record(controller, null, active.entry, KoreNavigationCause.GuardRedirect, start = start)
            }
            return
        }
        // Se da tiempo a los hosts hermanos para completar su montaje.
        active.checking = true
        scope.launch(uiContext) {
            try {
                yield()
                orders.withLock {
                    if (activation(controller) !== active || controller.currentBackStackEntry !== active.entry) return@withLock
                    val redirected = reportFailures {
                        val target = snapshot().requireTarget(controller, allowed::class, "KoreNavigation.start")
                        redirect(target, controller, allowed)
                        if (target !== controller) active.deny()
                    }
                    if (redirected == null) active.allow()
                }
            } finally {
                active.checking = false
            }
        }
    }

    internal suspend fun approve(controller: NavController, active: Activation) = withContext(uiContext) {
        checkActivation(controller, active, force = false)
    }

    internal fun requestRevalidation() {
        // Se conserva el contexto de un check síncrono mediante la marca de la activación.
        val activeChecks = controllers.value.values.mapNotNull { it.active?.takeIf(Activation::checking) }.toSet()
        scope.launch(uiContext) { revalidate(activeChecks) }
    }

    @PublishedApi
    @OptIn(KoreInternalApi::class)
    internal fun dispatch(source: NavController, command: NavCommand) {
        val receipt = command.receipt
        scope.launch(uiContext) {
            try {
                val execution = execute(source, command)
                val status = when {
                    execution == null -> NavOutcome.Status.Cancelled
                    execution.redirected -> NavOutcome.Status.Redirected
                    !execution.applied -> NavOutcome.Status.Rejected
                    else -> NavOutcome.Status.Applied
                }
                receipt?.complete(NavOutcome(status, routeType = execution?.routeType))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                receipt?.complete(NavOutcome(NavOutcome.Status.Rejected, error))
                report(error)
            }
        }.invokeOnCompletion {
            receipt?.complete(NavOutcome(NavOutcome.Status.Cancelled))
        }
    }

    fun activeHosts(): List<KoreHostKey> = hosts.keys.toList()

    internal suspend fun back(host: KoreHostKey): KoreNavigationResult {
        val controller = checkNotNull(hosts[host]?.controller) { "El host no está montado" }
        val actual = execute(controller, NavCommand.Back("KoreNavigation", "back", null), describeBack = true)
        if (actual == null) return KoreNavigationResult.Cancelled
        if (!actual.applied) return KoreNavigationResult.Failed(IllegalStateException("No hay un destino al que volver"))
        return actual.route?.let { KoreNavigationResult.Navigated(it) } ?: KoreNavigationResult.Applied
    }

    internal suspend fun navigate(type: String, json: String): KoreNavigationResult = withContext(uiContext) {
        navigateResolved(registry.resolveRoute(type, json), KoreNavigationCause.Text)
    }

    internal suspend fun open(url: String, waitForHost: Boolean = false): KoreNavigationResult = withContext(uiContext) {
        val resolved = registry.resolveLink(url)
        if (waitForHost && resolved is KoreNavigationResult.Navigated) {
            val mounted = withTimeoutOrNull(DEEP_LINK_HOST_TIMEOUT_MS) {
                snapshotFlow {
                    hostForRoute(resolved.route::class)?.let(hosts::containsKey) == true
                }.first { it }
            }
            if (mounted == null) return@withContext KoreNavigationResult.Failed(
                IllegalStateException("El host de la ruta ${resolved.route::class} no se montó en ${DEEP_LINK_HOST_TIMEOUT_MS} ms"),
            )
        }
        navigateResolved(resolved, KoreNavigationCause.DeepLink)
    }

    private suspend fun navigateResolved(resolved: KoreNavigationResult, cause: KoreNavigationCause): KoreNavigationResult {
        if (resolved !is KoreNavigationResult.Navigated) return resolved
        val actual = execute(
            null, NavCommand.Navigate("KoreNavigation", "navigate", resolved.route, NavOptions()), cause,
        )
        return actual?.route?.let { KoreNavigationResult.Navigated(it) } ?: KoreNavigationResult.Cancelled
    }

    internal suspend fun revalidate(skip: Set<Activation> = emptySet()) = withContext(uiContext) {
        hosts.values.map { it.controller }.forEach { controller ->
            val active = activation(controller)
            if (active != null && active !in skip) checkActivation(controller, active, force = true)
        }
    }

    private suspend fun checkActivation(controller: NavController, active: Activation, force: Boolean) {
        if (activation(controller) !== active || active.checking || (!force && active.approval != Approval.Pending)) return
        val snapshot = snapshot()
        active.checking = true
        try {
            val route = guardedRoute(active.entry) ?: return
            if (route in coroutineContext[GuardChecks]?.routes.orEmpty()) return
            val allowed = guarded(route)
            orders.withLock {
                if (!snapshot.isCurrent(controller)) return@withLock
                if (allowed === route) {
                    active.allow()
                } else {
                    if (!snapshot.hasSameTarget(controller, allowed::class)) {
                        if (active.approval == Approval.Pending) active.approval = Approval.Failed
                        return@withLock
                    }
                    val target = snapshot.requireTarget(controller, allowed::class, "KoreNavigation.revalidate")
                    if (snapshot.isCurrent(target)) {
                        if (target === controller) active.onBrowserRedirect?.invoke()
                        redirect(target, controller, allowed)
                        if (target !== controller) active.deny()
                    } else {
                        // El host de destino cambió durante el check. Se conserva la autorización anterior.
                        if (active.approval == Approval.Pending) active.approval = Approval.Failed
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            if (snapshot.isCurrent(controller)) {
                report(error)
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
            if (active.approval != Approval.Pending || activation(controller) !== active) {
                active.onBrowserRedirect = null
            }
        }
    }

    private fun snapshot(): HostSnapshot =
        HostSnapshot(hosts.toMap(), controllers.value.mapValues { it.value.active }, isCompact())

    private inner class HostSnapshot(
        private val mounted: Map<KoreHostKey, MountedHost>,
        private val activations: Map<NavController, Activation?>,
        private val compact: Boolean,
    ) {
        fun isCurrent(controller: NavController): Boolean =
            controller in activations && controller in controllers.value &&
                activations[controller] === activation(controller) &&
                activations[controller]?.entry === controller.currentBackStackEntry &&
                mounted.values.singleOrNull { it.controller === controller } ===
                    hosts.values.singleOrNull { it.controller === controller }

        fun hasSameTarget(source: NavController?, type: KClass<*>?): Boolean =
            target(source, type) === snapshot().target(source, type)

        fun requireTarget(source: NavController?, type: KClass<*>?, origin: String): NavController =
            checkNotNull(target(source, type)) {
                "$origin: el host ${type?.let(::hostForRoute)} de la ruta $type no está montado"
            }

        private fun target(source: NavController?, type: KClass<*>?): NavController? {
            if (type == null) return source
            val host = registry.destination(type)?.graph?.hostFor(compact) ?: return source
            val standalone = source?.takeIf { controller -> mounted.values.none { it.controller === controller } }
            if (standalone != null && standalone.graph.findNode(type) != null) return standalone
            return mounted[host]?.controller ?: standalone
        }
    }

    fun hostForRoute(type: KClass<*>): KoreHostKey? = registry.destination(type)?.graph?.hostFor(isCompact())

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
        val type = when (command) {
            is NavCommand.Navigate -> command.route::class
            is NavCommand.ReplaceAll -> command.route::class
            is NavCommand.BackTo -> command.route
            is NavCommand.Back -> null
        }
        val origin = "${command.viewModel}.${command.action}"
        val snapshot = snapshot()
        val target = snapshot.requireTarget(source, type, origin)
        val route = when (command) {
            is NavCommand.Navigate -> command.route
            is NavCommand.ReplaceAll -> command.route
            is NavCommand.Back -> target.previousBackStackEntry?.let(::guardedRoute)
            is NavCommand.BackTo -> {
                val stack = target.currentBackStack.value.filter { it.destination !is NavGraph }
                val index = stack.indexOfLast { registry.destination(it.destination)?.route == command.route }
                stack.getOrNull(if (command.inclusive) index - 1 else index)?.let(::guardedRoute)
            }
        }
        var linkStart: Any? = null
        val allowed = try {
            val checked = route?.let { guarded(it) }
            if (cause == KoreNavigationCause.DeepLink && checked != null && checked === route) {
                require(target.graph.findNode(checked::class) != null) {
                    "El destino ${checked::class} no está instalado en el host del enlace"
                }
                val start = hosts.values.firstOrNull { it.controller === target }?.start
                if (start != null && target.graph.findNode(start::class) != null &&
                    (start == checked || target.containsRoute(start) || guarded(start) === start)
                ) {
                    linkStart = start
                }
            }
            checked
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            if (!snapshot.isCurrent(target) || !snapshot.hasSameTarget(source, type) ||
                (source != null && !snapshot.isCurrent(source))
            ) return null
            throw error
        }
        return orders.withLock {
            if (!snapshot.isCurrent(target) || (source != null && !snapshot.isCurrent(source))) return@withLock null
            if (!snapshot.hasSameTarget(source, type)) return@withLock null
            val redirectedByGuard = allowed != null && allowed !== route
            val before = target.currentBackStackEntry
            if (redirectedByGuard) {
                val redirectSource = source ?: target
                if (!snapshot.hasSameTarget(redirectSource, allowed::class)) return@withLock null
                val redirected = snapshot.requireTarget(redirectSource, allowed::class, origin)
                if (!snapshot.isCurrent(redirected)) return@withLock null
                redirect(
                    redirected, redirectSource, allowed, command.takeUnless { source == null || describeBack },
                    if (cause == KoreNavigationCause.DeepLink) cause else KoreNavigationCause.GuardRedirect,
                )
                val result = (command as? NavCommand.Back)?.result
                if (result != null) {
                    report(IllegalStateException("$origin: el redirect descartó el resultado ${result::class}"))
                }
            } else {
                applyObserved(target, source ?: target, cause, command.takeUnless { source == null || describeBack }) {
                    linkStart?.let { start ->
                        val current = target.currentBackStackEntry
                        val alreadyOnLink = current != null && allowed != null && target.matches(current, allowed)
                        val directlyAboveStart = target.previousBackStackEntry?.let { target.matches(it, start) } == true
                        if (!alreadyOnLink || !directlyAboveStart) {
                            if (target.containsRoute(start)) {
                                target.popBackStack(start, inclusive = false)
                            } else if (start != allowed) {
                                target.navigate(start)
                                activation(target)?.allow()
                            }
                        }
                    }
                    if (cause != KoreNavigationCause.DeepLink || allowed == null ||
                        target.currentBackStackEntry?.let { target.matches(it, allowed) } != true
                    ) target.apply(command, registry)
                }
                val current = activation(target)
                if (current != null && allowed != null && registry.destination(allowed::class)?.guards?.isNotEmpty() == true &&
                    target.matches(current.entry, allowed)
                ) {
                    current.allow()
                }
            }
            val current = target.currentBackStackEntry
            val isBack = command is NavCommand.Back || command is NavCommand.BackTo
            val applied = redirectedByGuard || !isBack || before !== current
            val finalDestination = if (redirectedByGuard) registry.destination(allowed::class)
                else current?.destination?.let(registry::destination)
            val finalRoute = allowed ?: if (describeBack && applied && current != null && finalDestination != null) {
                reportFailures { registry.typedRoute(finalDestination, current) }
            } else null
            Execution(finalRoute, redirectedByGuard, applied, finalDestination?.serialName)
        }
    }

    private fun NavController.containsRoute(route: Any): Boolean = entryFor(route) != null

    private fun NavController.matches(entry: NavBackStackEntry, route: Any): Boolean = entryFor(route) === entry

    private fun NavController.entryFor(route: Any): NavBackStackEntry? =
        try {
            getBackStackEntry(route)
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
        applyObserved(target, source, cause, origin) {
            target.apply(NavCommand.ReplaceAll(origin?.viewModel ?: "KoreNavigation", origin?.action ?: "redirect", route))
        }
        val current = activation(target)
        if (current != null && registry.destination(route::class)?.guards?.isNotEmpty() == true) current.allow()
    }

    fun activeEntry(host: KoreHostKey): NavBackStackEntry? {
        val controller = hosts[host]?.controller ?: return null
        val entry = activation(controller)?.entry ?: return null
        return entry.takeIf { isAuthorized(controller, it) }
    }

    @OptIn(KoreInternalApi::class)
    fun activeScreen(host: KoreHostKey): KoreActiveScreen? {
        val entry = activeEntry(host) ?: return null
        val destination = registry.destination(entry.destination) ?: return null
        val route = registry.observedRoute(destination, entry)
        return KoreActiveScreen(entry.id, route, entry.liveKoreViewModel(destination.viewModel))
    }

    private inline fun applyObserved(
        target: NavController,
        source: NavController,
        cause: KoreNavigationCause,
        command: NavCommand?,
        apply: () -> Unit,
    ) {
        val observed = checkNotNull(controllers.value[target])
        val before = observed.active?.entry
        val from = activation(source)?.entry
        observed.applyingOrder = true
        try {
            apply()
        } finally {
            observed.applyingOrder = false
        }
        val after = observed.active?.entry
        if (before?.id != after?.id) record(target, from, after, cause, command)
    }

    private fun record(
        controller: NavController,
        from: NavBackStackEntry?,
        to: NavBackStackEntry?,
        cause: KoreNavigationCause,
        command: NavCommand? = null,
        start: Any? = null,
    ) {
        val buffer = history ?: return
        val host = hosts.entries.firstOrNull { it.value.controller === controller }?.key ?: return
        val event = reportFailures {
            val finalRoute = to?.let(registry::observedRoute) ?: return
            val sourceRoute = if (start != null) {
                registry.destination(start::class)?.let { registry.observedRoute(it, start) }
            } else from?.let(registry::observedRoute)
            KoreNavigationEvent(host, sourceRoute, finalRoute, cause, Clock.System.now(), command?.viewModel, command?.action)
        } ?: return
        buffer.value = (buffer.value + event).takeLast(50)
    }

    private fun guardedRoute(entry: NavBackStackEntry): Any? {
        val destination = registry.destination(entry.destination) ?: return null
        if (destination.guards.isEmpty()) return null
        return checkNotNull(destination.readRoute) { "Falta el lector de la ruta ${destination.name}" }(entry)
    }

    private suspend fun guarded(initial: Any): Any {
        var route = initial
        val nested = coroutineContext[GuardChecks]?.routes.orEmpty()
        val visited = mutableSetOf<Any>()
        while (true) {
            check(route !in nested && visited.add(route)) {
                "Ciclo de redirects de guards: ${(visited.toList() + route).joinToString(" → ") { it::class.toString() }}"
            }
            check(visited.size <= 32) { "Se superó el límite de redirects de guards para ${initial::class}" }
            val destination = registry.destination(route::class)
            check(destination != null || route === initial) { "El destino del redirect ${route::class} no está registrado" }
            val redirect = withContext(GuardChecks(nested + visited)) {
                destination?.guards.orEmpty().firstNotNullOfOrNull { key ->
                    registry.guardsByKey.getValue(key).resolve().check(route) as? GuardResult.Redirect
                }
            } ?: return route
            route = redirect.route
        }
    }

    private inline fun <T> reportFailures(block: () -> T): T? = try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (error: Throwable) {
        report(error)
        null
    }

    @OptIn(KoreInternalApi::class)
    private fun report(error: Throwable) = UncaughtIntentErrors.reportNavigationError(error)
}
