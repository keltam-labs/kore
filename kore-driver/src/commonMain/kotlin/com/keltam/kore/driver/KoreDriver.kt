package com.keltam.kore.driver

import com.keltam.kore.KoreDispatchTimeoutException
import com.keltam.kore.KoreIntentDecodingException
import com.keltam.kore.KoreIntentValidationException
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UiEffect
import com.keltam.kore.UiState
import com.keltam.kore.navigation.KoreHostKey
import com.keltam.kore.navigation.KoreNavigation
import com.keltam.kore.navigation.KoreNavigationEvent
import com.keltam.kore.navigation.KoreNavigationResult
import com.keltam.kore.navigation.MainHost
import com.keltam.kore.navigation.NavCommand
import com.keltam.kore.navigation.NavOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ExperimentalForInheritanceCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** Filtro opcional de Koin, evaluado en cada consulta u operación del driver. */
public fun interface KoreDriverPolicy {
    public fun allow(operation: KoreOperation): Boolean
}

/** Operaciones que la app puede permitir o denegar en cada llamada. */
public sealed interface KoreOperation {
    /** Consulta de una pantalla concreta por su ruta serial. */
    public data class Screen(
        public val type: String,
    ) : KoreOperation

    /** Despacho de un intent de la ruta indicada. */
    public data class Dispatch(
        public val route: String,
        public val type: String,
    ) : KoreOperation

    /** Apertura de un destino por su ruta serial. */
    public data class Navigate(
        public val type: String,
    ) : KoreOperation

    /** Retroceso por el router. */
    public data object Back : KoreOperation

    /** Consulta del historial de navegación. */
    public data object History : KoreOperation

    /** Consulta del spec de la app. */
    public data object Spec : KoreOperation
}

/** Fallo del driver con un código apto para consumidores de las herramientas. */
public class KoreDriverException(
    public val code: String,
    message: String,
) : IllegalStateException(message)

/** Resultado de navegar o retroceder. [outcome] se omite si el destino final está excluido. */
public class KoreDriverNavigationResult internal constructor(
    public val outcome: KoreNavigationResult?,
) {
    public val excluded: Boolean get() = outcome == null
}

/** Desenlace de una orden de navegación encolada por el intent. */
public enum class KoreOrderStatus {
    Applied,
    Redirected,
    Cancelled,
    Rejected,
    TimedOut,
}

/** Confirmación individual del router. Una orden excluida conserva solo su desenlace. */
public data class KoreDriverOrder(
    public val command: NavCommand?,
    public val status: KoreOrderStatus,
    public val error: Throwable? = null,
)

/** Estado posterior, efectos y órdenes emitidos por el despacho. */
public data class KoreDriverDispatchResult(
    public val state: JsonElement? = null,
    public val stateShape: JsonObject? = null,
    public val effects: List<UiEffect> = emptyList(),
    public val navigation: List<KoreDriverOrder> = emptyList(),
    public val error: Throwable? = null,
) {
    /** Indica que el estado pudo codificarse. */
    public val stateAvailable: Boolean get() = state != null
}

/**
 * Consulta y opera el ámbito de navegación de una app en proceso.
 *
 * Las exclusiones limitan la consulta de pantallas y las solicitudes directas del driver.
 * Una acción permitida, un redirect o Atrás pueden activar un destino excluido. En ese caso
 * el host aparece marcado como excluido y los resultados omiten la ruta y el estado.
 *
 * @param navigation acceso al mismo ámbito que usa la UI.
 * @param specJson JSON que produce `koreSpecToJson()` en la app.
 * @param policy filtro evaluado al consultar y ejecutar operaciones. Puede cambiar durante la sesión.
 */
@OptIn(KoreInternalApi::class)
public class KoreDriver(
    private val navigation: KoreNavigation,
    specJson: String,
    private val policy: KoreDriverPolicy? = null,
) {
    private val appSpec = Json.parseToJsonElement(specJson).jsonObject
    private val modules = appSpec.objects("modules")
    private val destinations = modules.flatMap { it.objects("screens") }.associateBy { it.obj("route")?.string("type") }
    private val graphs = modules.flatMap { it.objects("graphs") }.associateBy { it.string("name") }
    private val models = modules.flatMap { it.objects("viewModels") }.associateBy { it.string("name") }

    /** Devuelve los hosts activos. Si la pantalla está excluida, expone solo el host y la marca de exclusión. */
    public suspend fun screens(): JsonObject = withContext(Dispatchers.Main.immediate) {
        val screens = navigation.activeHosts().mapNotNull { host ->
            val name = driverName(host) ?: return@mapNotNull null
            val active = navigation.activeScreen(host) ?: return@mapNotNull null
            val type = active.route.type
            if (!visible(type)) {
                return@mapNotNull buildJsonObject {
                    put("host", name)
                    put("excluded", true)
                }
            }
            val state = active.viewModel?.let { encodeState(it, it.uiState) }
            buildJsonObject {
                put("host", name)
                put("screen", active.id)
                put("route", active.route.toDriverJson())
                screenDescription(type)?.let { put("description", it) }
                put("stateAvailable", state != null)
                put("state", state ?: JsonNull)
                model(type)?.obj("uiState")?.let { put("stateShape", it) }
                put(
                    "intents",
                    JsonArray(
                        if (active.viewModel == null) {
                            emptyList()
                        } else {
                            intents(type).map { intent ->
                                buildJsonObject {
                                    put("type", checkNotNull(intent.string("type")))
                                    intentDescription(intent)?.let { put("description", it) }
                                    intent.obj("inputSchema")?.let { put("inputSchema", it) }
                                    put(
                                        "navigatesTo",
                                        JsonArray(
                                            intent
                                                .obj("action")
                                                ?.objects("navigatesTo")
                                                .orEmpty()
                                                .mapNotNull(::navigationTarget),
                                        ),
                                    )
                                }
                            }
                        },
                    ),
                )
            }
        }
        buildJsonObject { put("screens", JsonArray(screens)) }
    }

    /**
     * Espera la acción y las confirmaciones del router dentro de un plazo compartido.
     * Si se indica [screen], usa el identificador devuelto por [screens]. Si la entrada cambió
     * antes de empezar a atender el intent, devuelve `stale`.
     * Con `timeout_not_started` se puede reintentar. Con `timeout_running`, evita reintentar:
     * el intent sigue en curso y sus fallos posteriores llegan a `UncaughtIntentErrors`.
     * Las órdenes de navegación ya encoladas conservan su turno.
     */
    public suspend fun dispatch(
        type: String,
        json: String,
        host: KoreHostKey = MainHost,
        screen: String? = null,
        timeout: Duration = 5.seconds,
    ): KoreDriverDispatchResult {
        if (timeout <=
            Duration.ZERO
        ) {
            return KoreDriverDispatchResult(
                error = KoreDispatchTimeoutException(
                    timeout,
                    started = false,
                ),
            )
        }
        val started = TimeSource.Monotonic.markNow()
        return withContext(Dispatchers.Main.immediate) {
            dispatchActive(type, json, host, screen, timeout, started)
        }
    }

    /** Despacha en el host identificado por el nombre que devuelve [screens]. */
    public suspend fun dispatch(
        type: String,
        json: String,
        host: String,
        screen: String? = null,
        timeout: Duration = 5.seconds,
    ): KoreDriverDispatchResult = dispatch(type, json, host(host), screen, timeout)

    /** Despacha con un plazo explícito en el host dado. */
    public suspend fun dispatch(
        type: String,
        json: String,
        host: KoreHostKey,
        timeout: Duration,
    ): KoreDriverDispatchResult = dispatch(
        type,
        json,
        host,
        screen = null,
        timeout = timeout,
    )

    /** Despacha con un plazo explícito en el host identificado por nombre. */
    public suspend fun dispatch(
        type: String,
        json: String,
        host: String,
        timeout: Duration,
    ): KoreDriverDispatchResult = dispatch(
        type,
        json,
        host,
        screen = null,
        timeout = timeout,
    )

    private suspend fun requireScreen(
        host: KoreHostKey,
        screen: String?,
    ) {
        if (screen != null && screen != navigation.activeScreenId(host)) {
            throw KoreDriverException("stale", "La instancia de pantalla ya no está activa en el host")
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun dispatchActive(
        type: String,
        json: String,
        host: KoreHostKey,
        screen: String?,
        timeout: Duration,
        started: TimeSource.Monotonic.ValueTimeMark,
    ): KoreDriverDispatchResult = try {
        requireScreen(host, screen)
        val active = navigation.activeScreen(host) ?: throw unavailable()
        val route = active.route.type
        if (!visible(route)) {
            throw denied()
        }
        val intent = declaredIntents(route).firstOrNull { it.string("type") == type }
            ?: throw KoreDriverException("unknown_intent", "El intent «$type» no está disponible en la pantalla activa")
        if (!dispatchable(route, intent)) {
            throw denied()
        }
        val viewModel = active.viewModel ?: throw unavailable()
        val remaining = timeout - started.elapsedNow()
        if (remaining <= Duration.ZERO) {
            throw KoreDispatchTimeoutException(
                timeout,
                started = false,
            )
        }
        val result = try {
            viewModel.dispatchAwaiting(type, json, remaining) {
                requireScreen(host, screen)
            }
        } catch (error: CancellationException) {
            currentCoroutineContext().ensureActive()
            requireScreen(host, active.id)
            throw unavailable()
        }
        val actionError = when (val error = result.error) {
            is KoreDispatchTimeoutException -> KoreDispatchTimeoutException(timeout, error.started)
            else -> error
        }
        if (actionError is KoreDriverException && actionError.code == "stale") {
            throw actionError
        }
        if (actionError is KoreDispatchTimeoutException && !actionError.started) {
            throw actionError
        }
        val commands = result.navigationCommands
        val budget = timeout - started.elapsedNow()
        if (budget > Duration.ZERO && commands.isNotEmpty()) {
            withTimeoutOrNull(budget) {
                for (command in commands) command.receipt?.await()
            }
        }
        val activeType = navigation.activeScreen(host)?.route?.type
        val excluded = !visible(route) || (activeType != null && !visible(activeType))
        var reachedExcluded = excluded
        val orders = commands.map { command ->
            val receipt = command.receipt
            val outcome = if (receipt != null && receipt.isCompleted && !receipt.isCancelled) {
                receipt.getCompleted()
            } else {
                null
            }
            val status = when (outcome?.status) {
                NavOutcome.Status.Applied -> KoreOrderStatus.Applied
                NavOutcome.Status.Redirected -> KoreOrderStatus.Redirected
                NavOutcome.Status.Cancelled -> KoreOrderStatus.Cancelled
                NavOutcome.Status.Rejected -> KoreOrderStatus.Rejected
                null -> KoreOrderStatus.TimedOut
            }
            val finalType = outcome?.routeType
            val excludedDestination = finalType != null && !visible(finalType)
            reachedExcluded = reachedExcluded || excludedDestination
            val hideOrder = excluded || excludedDestination || !visible(command)
            KoreDriverOrder(
                command.takeUnless { hideOrder },
                status,
                outcome?.error.takeUnless { hideOrder },
            )
        }
        if (reachedExcluded) {
            KoreDriverDispatchResult(
                effects = result.effects,
                navigation = orders,
                error = actionError,
            )
        } else {
            val encoded = runCatching { encodeState(viewModel, result.state) }
            val encodingError = encoded.exceptionOrNull()
            if (encodingError is CancellationException) {
                throw encodingError
            }
            KoreDriverDispatchResult(
                encoded.getOrNull(),
                model(route)?.obj("uiState"),
                result.effects,
                orders,
                actionError ?: encodingError,
            )
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        KoreDriverDispatchResult(error = error)
    }

    /** Abre un destino visible por nombre serial y argumentos JSON mediante sus guards. */
    public suspend fun navigate(
        type: String,
        json: String,
    ): KoreDriverNavigationResult {
        val result = when {
            destinations[type] == null -> KoreNavigationResult.UnknownRoute
            !navigable(type) -> KoreNavigationResult.Failed(denied())
            else -> navigation.navigate(type, json)
        }
        return result.redacted()
    }

    /** Retrocede en el host indicado mediante los guards del router. */
    public suspend fun back(host: KoreHostKey = MainHost): KoreDriverNavigationResult {
        val result = if (allow(KoreOperation.Back)) navigation.back(host) else KoreNavigationResult.Failed(denied())
        return result.redacted()
    }

    /** Retrocede en el host identificado por el nombre que devuelve [screens]. */
    public suspend fun back(host: String): KoreDriverNavigationResult = back(host(host))

    /** Flujo de las navegaciones efectivas cuyos destinos de origen y llegada son visibles. */
    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    public fun history(): StateFlow<List<KoreNavigationEvent>> {
        if (!allow(KoreOperation.History)) {
            throw denied()
        }
        val history = navigation.history

        fun visibleEvents(events: List<KoreNavigationEvent>): List<KoreNavigationEvent> {
            if (!allow(KoreOperation.History)) {
                throw denied()
            }
            return events.filter { visible(it.to.type) && it.from?.let { from -> visible(from.type) } != false }
        }
        return object : StateFlow<List<KoreNavigationEvent>> {
            override val value: List<KoreNavigationEvent> get() = visibleEvents(history.value)
            override val replayCache: List<List<KoreNavigationEvent>> get() = listOf(value)

            override suspend fun collect(collector: FlowCollector<List<KoreNavigationEvent>>): Nothing {
                var previous: List<KoreNavigationEvent>? = null
                history.collect { events ->
                    val visible = visibleEvents(events)
                    if (visible != previous) {
                        previous = visible
                        collector.emit(visible)
                    }
                }
            }
        }
    }

    /** Devuelve el Kore spec que generó la app. */
    public fun spec(): JsonObject {
        if (!allow(KoreOperation.Spec)) {
            throw denied()
        }
        return appSpec
    }

    /** Herramientas fijas habilitadas por el spec y el filtro actual. */
    public fun tools(): List<KoreTool> {
        val visible = destinations.keys.filterNotNull().filter(::visible)
        return driverTools(
            screens = visible.isNotEmpty(),
            dispatch = visible.any { intents(it).isNotEmpty() },
            navigate = visible.filter(::navigable).associateWith(::screenDescription),
            back = allow(KoreOperation.Back),
            history = allow(KoreOperation.History),
            spec = allow(KoreOperation.Spec),
        )
    }

    /**
     * Describe una llamada sin ejecutarla. Para un despacho usa el intent de la pantalla activa
     * si los argumentos identifican esa misma entrada y el driver permite consultar el intent.
     */
    public suspend fun toolDescription(
        name: String,
        arguments: JsonObject,
    ): String = withContext(Dispatchers.Main.immediate) {
        val description = if (name == "kore_dispatch") dispatchDescription(arguments) else null
        description ?: tools().firstOrNull { it.name == name }?.description
            ?: name
    }

    private suspend fun dispatchDescription(arguments: JsonObject): String? {
        val (type, _, screen, hostName) = try {
            toolArguments("kore_dispatch", arguments)
        } catch (_: KoreDriverException) {
            return null
        }
        val key = try {
            host(hostName)
        } catch (_: KoreDriverException) {
            return null
        }
        val active = navigation.activeScreen(key) ?: return null
        val route = active.route.type
        if (active.id != screen || active.viewModel == null || !visible(route)) {
            return null
        }
        val intent = intents(route).firstOrNull { it.string("type") == type } ?: return null
        return intentDescription(intent)?.takeIf { it.isNotBlank() } ?: "Ejecuta el intent `$type`."
    }

    /** Ejecuta una herramienta con un objeto JSON. Los fallos se devuelven con un código estable. */
    public suspend fun call(
        name: String,
        argumentsJson: JsonElement = JsonObject(emptyMap()),
    ): JsonElement = try {
        executeTool(name, argumentsJson)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        error.toDriverJson()
    }

    /** Decodifica los argumentos de texto y ejecuta la herramienta. */
    public suspend fun call(
        name: String,
        argumentsJson: String,
    ): JsonElement {
        val parsed = try {
            Json.parseToJsonElement(argumentsJson)
        } catch (error: IllegalArgumentException) {
            return KoreDriverException(
                "invalid_arguments",
                "Los argumentos deben formar un objeto JSON válido",
            ).toDriverJson()
        }
        return call(name, parsed)
    }

    internal suspend fun host(name: String?): KoreHostKey {
        if (name == null) {
            return MainHost
        }
        return navigation.activeHosts().singleOrNull { driverName(it) == name }
            ?: throw KoreDriverException("unknown_host", "El host «$name» no está disponible o su nombre es ambiguo")
    }

    internal suspend fun driverName(host: KoreHostKey): String? {
        host.serialName?.let { return it }
        for ((route, graph) in navigation.routeGraphs()) {
            val field = when (host) {
                graph.host -> "host"
                graph.compactHost -> "compactHost"
                else -> continue
            }
            val name = graphs[destinations[route]?.string("graph")]?.string(field)
            if (name != null && '.' in name) {
                return name
            }
        }
        return host.qualifiedHostName()
    }

    internal suspend fun describeRoute(route: Any): JsonElement {
        val observed = navigation.describeRoute(route) ?: return JsonNull
        return if (visible(observed.type)) observed.toDriverJson() else JsonNull
    }

    private suspend fun KoreNavigationResult.redacted(): KoreDriverNavigationResult {
        val excluded =
            this is KoreNavigationResult.Navigated && navigation.routeType(route::class)?.let(::visible) != true
        return KoreDriverNavigationResult(takeUnless { excluded })
    }

    private suspend fun visible(command: NavCommand): Boolean = when (command) {
        is NavCommand.Navigate -> navigation.routeType(command.route::class)?.let(::visible) == true &&
            (
                command.options.popUpTo
                    ?.route
                    ?.let { navigation.routeType(it)?.let(::visible) == true } ?: true
            )
        is NavCommand.ReplaceAll -> navigation.routeType(command.route::class)?.let(::visible) == true
        is NavCommand.BackTo -> navigation.routeType(command.route)?.let(::visible) == true
        is NavCommand.Back -> true
    }

    private fun allow(operation: KoreOperation): Boolean = policy?.allow(operation) ?: true

    private fun model(route: String): JsonObject? = models[destinations[route]?.string("viewModel")]

    private fun visible(type: String): Boolean =
        destinations[type]?.let { it["driver"] != JsonPrimitive(false) && allow(KoreOperation.Screen(type)) } == true

    private fun navigable(type: String): Boolean = visible(type) && allow(KoreOperation.Navigate(type))

    private fun declaredIntents(route: String): List<JsonObject> = model(route)?.objects("intents").orEmpty()

    private fun intents(route: String): List<JsonObject> = declaredIntents(route).filter { dispatchable(route, it) }

    private fun screenDescription(type: String): String? =
        destinations[type]?.string("description")?.takeIf { it.isNotBlank() }

    private fun navigationTarget(route: JsonObject): JsonObject? {
        val type = route.string("type")?.takeIf(::navigable) ?: return null
        val description = screenDescription(type) ?: return route
        return JsonObject(route + ("description" to JsonPrimitive(description)))
    }

    private fun intentDescription(intent: JsonObject): String? = intent.string("description")

    private fun dispatchable(
        route: String,
        intent: JsonObject,
    ): Boolean {
        val type = intent.string("type") ?: return false
        return model(route)?.get("dispatchable") == JsonPrimitive(true) &&
            intent.obj("action")?.get("driver") != JsonPrimitive(false) && allow(KoreOperation.Dispatch(route, type))
    }

    private fun encodeState(
        viewModel: KoreViewModel<*, *, *>,
        state: UiState,
    ): JsonElement? = viewModel.driverStateJson(state)?.let(Json::parseToJsonElement)
}

internal fun denied() = KoreDriverException("forbidden", "La operación no está permitida por el driver")

private fun unavailable() = KoreDriverException("unavailable", "No hay un ViewModel activo para este host")

@OptIn(KoreInternalApi::class)
internal fun Throwable.driverCode(): String = when (this) {
    is KoreDriverException -> code
    is KoreIntentDecodingException -> "decoding"
    is KoreIntentValidationException -> "validation"
    is KoreDispatchTimeoutException -> if (started) "timeout_running" else "timeout_not_started"
    else -> "execution"
}

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.objects(key: String): List<JsonObject> =
    (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

internal fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
