package com.gucodero.kore.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlin.reflect.KClass

internal const val KORE_ENTRY_WAS_AUTHORIZED = "com.gucodero.kore.navigation.authorized"

internal fun KoreGraph.hostFor(compact: Boolean): KoreHostKey = if (compact) compactHost ?: host else host

/** Acceso al router de una ventana desde código que no participa en la composición. */
public class KoreNavigation {
    internal var router: KoreHostRouter? = null

    /**
     * Resuelve y aplica una ruta por nombre serial. [KoreNavigationResult.Navigated] contiene la ruta
     * final, incluidos los redirects. Los fallos operativos devuelven [KoreNavigationResult.Failed].
     * Si otra navegación invalida la orden durante un check, devuelve [KoreNavigationResult.Cancelled].
     * La cancelación de la corrutina se propaga.
     */
    public suspend fun navigate(type: String, json: String): KoreNavigationResult =
        try {
            withContext(Dispatchers.Main.immediate) {
                checkNotNull(router) { "El ámbito de navegación no está montado" }.navigate(type, json)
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
    internal val isCompact: () -> Boolean,
) {
    private val hosts = mutableMapOf<KoreHostKey, MountedHost>()
    private val controllers = mutableStateOf<Map<NavController, ObservedController>>(emptyMap())
    private val orders = Mutex()
    private val uiContext = Dispatchers.Main.immediate

    internal enum class Approval { Pending, Allowed, Denied, Failed }

    internal class Activation(val entry: NavBackStackEntry, val initial: Boolean) {
        var approval by mutableStateOf(Approval.Pending)
        var checking = false

        fun allow() {
            entry.savedStateHandle[KORE_ENTRY_WAS_AUTHORIZED] = true
            approval = Approval.Allowed
        }

        fun deny() {
            entry.savedStateHandle[KORE_ENTRY_WAS_AUTHORIZED] = false
            approval = Approval.Denied
        }
    }

    private class MountedHost(val controller: NavController)

    private class ObservedController(controller: NavController) {
        var users = 0
        var active by mutableStateOf(controller.currentBackStackEntry?.let { Activation(it, initial = true) })
        private var sawEntry = active != null
        val listener = NavController.OnDestinationChangedListener { nav, _, _ ->
            val entry = nav.currentBackStackEntry
            if (active?.entry !== entry) {
                active = entry?.let { Activation(it, initial = !sawEntry) }
                if (entry != null) sawEntry = true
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

    fun mount(host: KoreHostKey, controller: NavController): () -> Unit {
        require(host !in hosts) { "Ya hay un controlador montado para $host en este ámbito" }
        hosts[host] = MountedHost(controller)
        val unobserve = observe(controller)
        return {
            hosts.remove(host)
            unobserve()
        }
    }

    internal suspend fun start(route: Any): Any = withContext(uiContext) {
        reportFailures { guarded(route) } ?: route
    }

    internal fun approveStart(controller: NavController, route: Any, allowed: Any) {
        val active = activation(controller) ?: return
        if (!controller.matches(active.entry, route)) return
        if (allowed === route) {
            if (registry.destination(active.entry.destination)?.guards?.isNotEmpty() == true) active.allow()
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
                        redirect(target, "KoreNavigation", "start", allowed)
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
    internal fun dispatch(source: NavController, command: NavCommand) {
        scope.launch(uiContext) { reportFailures { execute(source, command) } }
    }

    internal suspend fun navigate(type: String, json: String): KoreNavigationResult = withContext(uiContext) {
        val resolved = registry.resolveRoute(type, json)
        if (resolved !is KoreNavigationResult.Navigated) return@withContext resolved
        val actual = execute(null, NavCommand.Navigate("KoreNavigation", "navigate", resolved.route, NavOptions()))
        actual?.let { KoreNavigationResult.Navigated(it) } ?: KoreNavigationResult.Cancelled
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
                        redirect(target, "KoreNavigation", "revalidate", allowed)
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

    private suspend fun execute(source: NavController?, command: NavCommand): Any? {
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
        val allowed = try {
            route?.let { guarded(it) }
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
            if (allowed != null && allowed !== route) {
                val redirectSource = source ?: target
                if (!snapshot.hasSameTarget(redirectSource, allowed::class)) return@withLock null
                val redirected = snapshot.requireTarget(redirectSource, allowed::class, origin)
                if (!snapshot.isCurrent(redirected)) return@withLock null
                redirect(redirected, command.viewModel, command.action, allowed)
                val result = (command as? NavCommand.Back)?.result
                if (result != null) {
                    report(IllegalStateException("$origin: el redirect descartó el resultado ${result::class}"))
                }
            } else {
                target.apply(command, registry)
                val current = activation(target)
                if (current != null && allowed != null && registry.destination(allowed::class)?.guards?.isNotEmpty() == true &&
                    target.matches(current.entry, allowed)
                ) {
                    current.allow()
                }
            }
            allowed
        }
    }

    private fun NavController.matches(entry: NavBackStackEntry, route: Any): Boolean =
        try {
            getBackStackEntry(route) === entry
        } catch (_: IllegalArgumentException) {
            false
        }

    private fun redirect(target: NavController, viewModel: String, action: String, route: Any) {
        target.apply(NavCommand.ReplaceAll(viewModel, action, route))
        val current = activation(target)
        if (current != null && registry.destination(route::class)?.guards?.isNotEmpty() == true) current.allow()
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
