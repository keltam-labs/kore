package com.keltam.kore.navigation

import com.keltam.kore.KoreInternalApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlin.reflect.KClass

/** Acceso al router de una ventana desde código que no participa en la composición. */
public class KoreNavigation {
    private val mountedRouters = mutableListOf<KoreHostRouter>()
    internal val router: KoreHostRouter? get() = mountedRouters.firstOrNull()
    private val historyBuffer = MutableStateFlow<List<KoreNavigationEvent>>(emptyList())

    /** Últimas 50 navegaciones efectivas del ámbito, con la más reciente al final. */
    public val history: StateFlow<List<KoreNavigationEvent>> = historyBuffer.asStateFlow()

    internal fun attach(router: KoreHostRouter): () -> Unit {
        mountedRouters.add(router)
        if (this.router === router) {
            router.history = historyBuffer
        }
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
        router
            ?.registry
            ?.destinations
            ?.associate { it.serialName to it.graph }
            .orEmpty()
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
    public suspend fun navigate(
        type: String,
        json: String,
    ): KoreNavigationResult = withRouter { navigate(type, json) }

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
