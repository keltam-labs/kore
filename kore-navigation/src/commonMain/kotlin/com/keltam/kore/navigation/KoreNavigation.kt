package com.keltam.kore.navigation

import com.keltam.kore.KoreInternalApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlin.reflect.KClass

/** Access to a window's router from code outside the composition. */
public class KoreNavigation {
    private val mountedRouters = mutableListOf<KoreHostRouter>()
    internal val router: KoreHostRouter? get() = mountedRouters.firstOrNull()
    private val historyBuffer = MutableStateFlow<List<KoreNavigationEvent>>(value = emptyList())

    /** Last 50 completed navigations in the scope, most recent last. */
    public val history: StateFlow<List<KoreNavigationEvent>> = historyBuffer.asStateFlow()

    internal fun attach(router: KoreHostRouter): () -> Unit {
        mountedRouters.add(element = router)
        if (this.router === router) {
            router.history = historyBuffer
        }
        return {
            val wasOwner = this.router === router
            mountedRouters.remove(element = router)
            if (wasOwner) {
                router.history = null
                this.router?.history = historyBuffer
            }
        }
    }

    /** Reads the active entry of [host] on the UI thread or returns null if unavailable. */
    @KoreInternalApi
    public suspend fun activeScreen(host: KoreHostKey): KoreActiveScreen? =
        withContext(context = Dispatchers.Main.immediate) {
            router?.activeScreen(host = host)
        }

    /** Identifica la ruta activa sin leer ni codificar sus argumentos. */
    @KoreInternalApi
    public suspend fun activeScreenType(host: KoreHostKey): String? = withContext(
        context = Dispatchers.Main.immediate,
    ) {
        val current = router ?: return@withContext null
        val entry = current.activeEntry(host = host) ?: return@withContext null
        current.registry.destination(route = entry.destination)?.serialName
    }

    /** Identifies the active, authorized entry without decoding its arguments. */
    @KoreInternalApi
    public suspend fun activeScreenId(host: KoreHostKey): String? = withContext(context = Dispatchers.Main.immediate) {
        router?.activeEntry(host = host)?.id
    }

    /** Returns the keys of hosts mounted in this scope. */
    @KoreInternalApi
    public suspend fun activeHosts(): List<KoreHostKey> = withContext(context = Dispatchers.Main.immediate) {
        router?.activeHosts().orEmpty()
    }

    /** Registered graphs by route serial name. */
    @KoreInternalApi
    public suspend fun routeGraphs(): Map<String, KoreGraph> = withContext(context = Dispatchers.Main.immediate) {
        router
            ?.registry
            ?.destinations
            ?.associate { it.serialName to it.graph }
            .orEmpty()
    }

    /** Identifies a registered route without encoding its arguments. */
    @KoreInternalApi
    public suspend fun routeType(route: KClass<*>): String? = withContext(context = Dispatchers.Main.immediate) {
        router?.registry?.destination(route = route)?.serialName
    }

    /** Encodes a resolved route using the scope's registry. */
    @KoreInternalApi
    public suspend fun describeRoute(route: Any): KoreObservedRoute? =
        withContext(context = Dispatchers.Main.immediate) {
            val registry = router?.registry ?: return@withContext null
            registry.destination(route = route::class)?.let {
                registry.observedRoute(
                    destination = it,
                    route = route,
                )
            }
        }

    /** Goes back on the specified host through its guards. */
    public suspend fun back(host: KoreHostKey = MainHost): KoreNavigationResult = withRouter { back(host = host) }

    /**
     * Resolves and applies a route by serial name. [KoreNavigationResult.Navigated] contains the final
     * route after any redirects. Operational failures return [KoreNavigationResult.Failed].
     * If another navigation invalidates the command during a check, returns [KoreNavigationResult.Cancelled].
     * Coroutine cancellation propagates.
     */
    public suspend fun navigate(
        type: String,
        json: String,
    ): KoreNavigationResult = withRouter {
        navigate(
            type = type,
            json = json,
        )
    }

    /**
     * Opens a registered URL, validates its arguments and runs the destination's guards.
     * With a custom scheme, `notesapp://notes/42` and `notesapp:///notes/42` open the same path.
     */
    public suspend fun open(url: String): KoreNavigationResult = withRouter { open(url = url) }

    private suspend fun withRouter(action: suspend KoreHostRouter.() -> KoreNavigationResult): KoreNavigationResult =
        try {
            withContext(context = Dispatchers.Main.immediate) {
                checkNotNull(value = router) { "The navigation scope is not mounted" }.action()
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            KoreNavigationResult.Failed(error = error)
        }

    /** Queues revalidation from the UI thread, even during a guard check. */
    public fun requestRevalidation() {
        router?.requestRevalidation()
    }

    /** Requests a check of the active entry of each host in this scope. */
    public suspend fun revalidate(): Unit = withContext(context = Dispatchers.Main.immediate) {
        router?.revalidate()
    }
}
