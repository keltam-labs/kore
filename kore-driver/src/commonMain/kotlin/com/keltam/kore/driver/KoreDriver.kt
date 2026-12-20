package com.keltam.kore.driver

import com.keltam.kore.KoreDispatchTimeoutException
import com.keltam.kore.KoreIntentDecodingException
import com.keltam.kore.KoreIntentValidationException
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UiEffect
import com.keltam.kore.UiState
import com.keltam.kore.decodeAppSpec
import com.keltam.kore.navigation.KoreHostKey
import com.keltam.kore.navigation.KoreNavigation
import com.keltam.kore.navigation.KoreNavigationEvent
import com.keltam.kore.navigation.KoreNavigationResult
import com.keltam.kore.navigation.MainHost
import com.keltam.kore.navigation.NavCommand
import com.keltam.kore.navigation.NavOutcome
import com.keltam.kore.spec.IntentSpec
import com.keltam.kore.spec.ViewModelSpec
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

/** Optional Koin filter evaluated on every driver query or operation. */
public fun interface KoreDriverPolicy {
    public fun allow(operation: KoreOperation): Boolean
}

/** Operations the app can allow or deny on each call. */
public sealed interface KoreOperation {
    /** Query for a specific screen by route serial name. */
    public data class Screen(
        public val type: String,
    ) : KoreOperation

    /** Intent dispatch for the specified route. */
    public data class Dispatch(
        public val route: String,
        public val type: String,
    ) : KoreOperation

    /** Opening a destination by route serial name. */
    public data class Navigate(
        public val type: String,
    ) : KoreOperation

    /** Going back through the router. */
    public data object Back : KoreOperation

    /** Navigation history query. */
    public data object History : KoreOperation

    /** App spec query. */
    public data object Spec : KoreOperation
}

internal enum class DriverErrorCode(
    val wire: String,
) {
    Decoding(wire = "decoding"),
    Execution(wire = "execution"),
    Forbidden(wire = "forbidden"),
    InvalidArguments(wire = "invalid_arguments"),
    Stale(wire = "stale"),
    TimeoutNotStarted(wire = "timeout_not_started"),
    TimeoutRunning(wire = "timeout_running"),
    Unavailable(wire = "unavailable"),
    UnknownHost(wire = "unknown_host"),
    UnknownIntent(wire = "unknown_intent"),
    UnknownRoute(wire = "unknown_route"),
    UnknownTool(wire = "unknown_tool"),
    Validation(wire = "validation"),
}

/** Driver failure with a code that tool consumers can use. */
public class KoreDriverException(
    public val code: String,
    message: String,
) : IllegalStateException(message)

/** Result of navigating or going back. Excluded final destinations omit [outcome]. */
public class KoreDriverNavigationResult internal constructor(
    public val outcome: KoreNavigationResult?,
) {
    public val excluded: Boolean get() = outcome == null
}

/** Outcome of a navigation command queued by the intent. */
public enum class KoreOrderStatus {
    Applied,
    Redirected,
    Cancelled,
    Rejected,
    TimedOut,
}

/** Individual router confirmation. An excluded command retains only its outcome. */
public data class KoreDriverOrder(
    public val command: NavCommand?,
    public val status: KoreOrderStatus,
    public val error: Throwable? = null,
)

/** Resulting state, effects and commands emitted by dispatch. */
public data class KoreDriverDispatchResult(
    public val state: JsonElement? = null,
    public val stateShape: JsonObject? = null,
    public val effects: List<UiEffect> = emptyList(),
    public val navigation: List<KoreDriverOrder> = emptyList(),
    public val error: Throwable? = null,
) {
    /** Indicates whether the state could be encoded. */
    public val stateAvailable: Boolean get() = state != null
}

/**
 * Queries and operates the navigation scope of an in-process app.
 *
 * Exclusions limit screen queries and direct driver requests.
 * An allowed action, a redirect or Back can activate an excluded destination. In that case,
 * the host is marked as excluded and results omit the route and state.
 *
 * @param navigation Access to the same scope the UI uses.
 * @param specJson JSON produced by `koreSpecToJson()` in the app.
 * @param policy Filter evaluated on queries and operations. It can change during the session.
 */
@OptIn(KoreInternalApi::class)
public class KoreDriver(
    private val navigation: KoreNavigation,
    specJson: String,
    private val policy: KoreDriverPolicy? = null,
) {
    // The spec tool forwards the original document, including its version and key order.
    private val document = Json.parseToJsonElement(string = specJson).jsonObject

    // Solo el ensamblado admite un módulo suelto. El driver siempre lee el array de la app.
    private val modules = document.objects(key = "modules").zip(
        other = if ("modules" in document) decodeAppSpec(spec = document).modules else emptyList(),
    )
    private val destinations = modules
        .flatMap { (raw, module) -> raw.objects(key = "screens").zip(other = module.screens.orEmpty()) }
        .filter { (raw, _) -> raw.obj(key = "route")?.string(key = "type") != null }
        .associateBy { (_, screen) -> screen.route.type }
    private val graphs = modules
        .flatMap { (raw, module) -> raw.objects(key = "graphs").zip(other = module.graphs.orEmpty()) }
        .associate { (raw, graph) -> raw.string(key = "name") to graph }
    private val models = modules
        .flatMap { (raw, module) -> raw.objects(key = "viewModels").zip(other = module.viewModels) }
        .associate { (raw, model) ->
            raw.string(key = "name") to DriverModel(
                raw = raw,
                model = model,
            )
        }

    /** Returns active hosts. For excluded screens, exposes only the host and the exclusion flag. */
    public suspend fun screens(): JsonObject = withContext(context = Dispatchers.Main.immediate) {
        val screens = navigation.activeHosts().mapNotNull { host ->
            val name = driverName(host = host) ?: return@mapNotNull null
            val active = navigation.activeScreen(host = host) ?: return@mapNotNull null
            val type = active.route.type
            if (!visible(type = type)) {
                return@mapNotNull buildJsonObject {
                    put(
                        key = "host",
                        value = name,
                    )
                    put(
                        key = "excluded",
                        value = true,
                    )
                }
            }
            val state = active.viewModel?.let {
                encodeState(
                    viewModel = it,
                    state = it.uiState,
                )
            }
            buildJsonObject {
                put(
                    key = "host",
                    value = name,
                )
                put(
                    key = "screen",
                    value = active.id,
                )
                put(
                    key = "route",
                    element = active.route.toDriverJson(),
                )
                screenDescription(type = type)?.let {
                    put(
                        key = "description",
                        value = it,
                    )
                }
                put(
                    key = "stateAvailable",
                    value = state != null,
                )
                put(
                    key = "state",
                    element = state ?: JsonNull,
                )
                model(route = type)?.uiState?.let {
                    put(
                        key = "stateShape",
                        element = it,
                    )
                }
                put(
                    key = "intents",
                    element = JsonArray(
                        content = if (active.viewModel == null) {
                            emptyList()
                        } else {
                            intents(route = type).map { intent ->
                                buildJsonObject {
                                    put(
                                        key = "type",
                                        value = intent.type,
                                    )
                                    intent.description?.let {
                                        put(
                                            key = "description",
                                            value = it,
                                        )
                                    }
                                    intent.spec.inputSchema?.let {
                                        put(
                                            key = "inputSchema",
                                            element = it,
                                        )
                                    }
                                    put(
                                        key = "navigatesTo",
                                        element = JsonArray(
                                            content = intent.targets
                                                .mapNotNull(transform = ::navigationTarget),
                                        ),
                                    )
                                }
                            }
                        },
                    ),
                )
            }
        }
        buildJsonObject {
            put(
                key = "screens",
                element = JsonArray(content = screens),
            )
        }
    }

    /**
     * Waits for the action and router confirmations within a shared timeout.
     * For [screen], use the ID returned by [screens]. If the entry changes
     * before intent handling starts, dispatch returns `stale`.
     * You can retry after `timeout_not_started`. Avoid retrying after `timeout_running`.
     * The intent is still running and subsequent failures go to `UncaughtIntentErrors`.
     * Navigation commands already in the queue keep their place.
     */
    public suspend fun dispatch(
        type: String,
        json: String,
        host: KoreHostKey = MainHost,
        screen: String? = null,
        timeout: Duration = 5.seconds,
    ): KoreDriverDispatchResult {
        if (timeout <= Duration.ZERO) {
            return KoreDriverDispatchResult(
                error = KoreDispatchTimeoutException(
                    timeout = timeout,
                    started = false,
                ),
            )
        }
        val started = TimeSource.Monotonic.markNow()
        return withContext(context = Dispatchers.Main.immediate) {
            dispatchActive(
                type = type,
                json = json,
                host = host,
                screen = screen,
                timeout = timeout,
                started = started,
            )
        }
    }

    /** Dispatches to the host identified by the name returned by [screens]. */
    public suspend fun dispatch(
        type: String,
        json: String,
        host: String,
        screen: String? = null,
        timeout: Duration = 5.seconds,
    ): KoreDriverDispatchResult = dispatch(
        type = type,
        json = json,
        host = host(name = host),
        screen = screen,
        timeout = timeout,
    )

    /** Dispatches with an explicit timeout on the given host. */
    public suspend fun dispatch(
        type: String,
        json: String,
        host: KoreHostKey,
        timeout: Duration,
    ): KoreDriverDispatchResult = dispatch(
        type = type,
        json = json,
        host = host,
        screen = null,
        timeout = timeout,
    )

    /** Dispatches with an explicit timeout on the host identified by name. */
    public suspend fun dispatch(
        type: String,
        json: String,
        host: String,
        timeout: Duration,
    ): KoreDriverDispatchResult = dispatch(
        type = type,
        json = json,
        host = host,
        screen = null,
        timeout = timeout,
    )

    private suspend fun requireScreen(
        host: KoreHostKey,
        screen: String?,
    ) {
        if (screen != null && screen != navigation.activeScreenId(host = host)) {
            throw KoreDriverException(
                code = DriverErrorCode.Stale.wire,
                message = "The screen instance is no longer active on the host",
            )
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
        requireScreen(
            host = host,
            screen = screen,
        )
        val active = navigation.activeScreen(host = host) ?: throw unavailable()
        val route = active.route.type
        if (!visible(type = route)) {
            throw denied()
        }
        val intent = declaredIntents(route = route).firstOrNull { it.type == type }
            ?: throw KoreDriverException(
                code = DriverErrorCode.UnknownIntent.wire,
                message = "Intent '$type' is unavailable on the active screen",
            )
        if (!dispatchable(
                route = route,
                intent = intent,
            )
        ) {
            throw denied()
        }
        val viewModel = active.viewModel ?: throw unavailable()
        val remaining = timeout - started.elapsedNow()
        if (remaining <= Duration.ZERO) {
            throw KoreDispatchTimeoutException(
                timeout = timeout,
                started = false,
            )
        }
        val result = try {
            viewModel.dispatchAwaiting(
                type = type,
                json = json,
                timeout = remaining,
            ) {
                requireScreen(
                    host = host,
                    screen = screen,
                )
            }
        } catch (error: CancellationException) {
            currentCoroutineContext().ensureActive()
            requireScreen(
                host = host,
                screen = active.id,
            )
            throw unavailable()
        }
        val actionError = when (val error = result.error) {
            is KoreDispatchTimeoutException -> KoreDispatchTimeoutException(
                timeout = timeout,
                started = error.started,
            )
            else -> error
        }
        if (actionError is KoreDriverException && actionError.code == DriverErrorCode.Stale.wire) {
            throw actionError
        }
        if (actionError is KoreDispatchTimeoutException && !actionError.started) {
            throw actionError
        }
        val commands = result.navigationCommands
        val budget = timeout - started.elapsedNow()
        if (budget > Duration.ZERO && commands.isNotEmpty()) {
            withTimeoutOrNull(timeout = budget) {
                for (command in commands) command.receipt?.await()
            }
        }
        val activeType = navigation.activeScreen(host = host)?.route?.type
        val excluded = !visible(type = route) || (activeType != null && !visible(type = activeType))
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
            val excludedDestination = finalType != null && !visible(type = finalType)
            reachedExcluded = reachedExcluded || excludedDestination
            val hideOrder = excluded || excludedDestination || !visible(command = command)
            KoreDriverOrder(
                command = command.takeUnless { hideOrder },
                status = status,
                error = outcome?.error.takeUnless { hideOrder },
            )
        }
        if (reachedExcluded) {
            KoreDriverDispatchResult(
                effects = result.effects,
                navigation = orders,
                error = actionError,
            )
        } else {
            val encoded = runCatching {
                encodeState(
                    viewModel = viewModel,
                    state = result.state,
                )
            }
            val encodingError = encoded.exceptionOrNull()
            if (encodingError is CancellationException) {
                throw encodingError
            }
            KoreDriverDispatchResult(
                state = encoded.getOrNull(),
                stateShape = model(route = route)?.uiState,
                effects = result.effects,
                navigation = orders,
                error = actionError ?: encodingError,
            )
        }
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        KoreDriverDispatchResult(error = error)
    }

    /** Opens a visible destination by serial name and JSON arguments through its guards. */
    public suspend fun navigate(
        type: String,
        json: String,
    ): KoreDriverNavigationResult {
        val result = when {
            destinations[type] == null -> KoreNavigationResult.UnknownRoute
            !navigable(type = type) -> KoreNavigationResult.Failed(error = denied())
            else -> navigation.navigate(
                type = type,
                json = json,
            )
        }
        return result.redacted()
    }

    /** Goes back on the specified host through the router's guards. */
    public suspend fun back(host: KoreHostKey = MainHost): KoreDriverNavigationResult {
        val result = if (allow(operation = KoreOperation.Back)) {
            navigation.back(host = host)
        } else {
            KoreNavigationResult.Failed(error = denied())
        }
        return result.redacted()
    }

    /** Goes back on the host identified by the name returned by [screens]. */
    public suspend fun back(host: String): KoreDriverNavigationResult = back(host = host(name = host))

    /** Flow of completed navigations whose source and target destinations are visible. */
    @OptIn(ExperimentalForInheritanceCoroutinesApi::class)
    public fun history(): StateFlow<List<KoreNavigationEvent>> {
        if (!allow(operation = KoreOperation.History)) {
            throw denied()
        }
        val history = navigation.history

        fun visibleEvents(events: List<KoreNavigationEvent>): List<KoreNavigationEvent> {
            if (!allow(operation = KoreOperation.History)) {
                throw denied()
            }
            return events.filter {
                visible(type = it.to.type) && it.from?.let { from -> visible(type = from.type) } != false
            }
        }
        return object : StateFlow<List<KoreNavigationEvent>> {
            override val value: List<KoreNavigationEvent> get() = visibleEvents(events = history.value)
            override val replayCache: List<List<KoreNavigationEvent>> get() = listOf(element = value)

            override suspend fun collect(collector: FlowCollector<List<KoreNavigationEvent>>): Nothing {
                var previous: List<KoreNavigationEvent>? = null
                history.collect { events ->
                    val visible = visibleEvents(events = events)
                    if (visible != previous) {
                        previous = visible
                        collector.emit(value = visible)
                    }
                }
            }
        }
    }

    /** Returns the Kore spec generated by the app. */
    public fun spec(): JsonObject {
        if (!allow(operation = KoreOperation.Spec)) {
            throw denied()
        }
        return document
    }

    /** Fixed tools enabled by the spec and the current filter. */
    public fun tools(): List<KoreTool> {
        val visible = destinations.keys.filter(predicate = ::visible)
        return driverTools(
            screens = visible.isNotEmpty(),
            dispatch = visible.any { intents(route = it).isNotEmpty() },
            navigate = visible.filter(predicate = ::navigable).associateWith(valueSelector = ::screenDescription),
            back = allow(operation = KoreOperation.Back),
            history = allow(operation = KoreOperation.History),
            spec = allow(operation = KoreOperation.Spec),
        )
    }

    /**
     * Describes a call without executing it. For dispatch, uses the active screen's intent
     * if the arguments identify that same entry and the driver allows querying the intent.
     */
    public suspend fun toolDescription(
        name: String,
        arguments: JsonObject,
    ): String = withContext(context = Dispatchers.Main.immediate) {
        val description = if (name == "kore_dispatch") dispatchDescription(arguments = arguments) else null
        description ?: tools().firstOrNull { it.name == name }?.description ?: name
    }

    private suspend fun dispatchDescription(arguments: JsonObject): String? {
        val (type, _, screen, hostName) = try {
            toolArguments(
                name = "kore_dispatch",
                value = arguments,
            )
        } catch (_: KoreDriverException) {
            return null
        }
        val key = try {
            host(name = hostName)
        } catch (_: KoreDriverException) {
            return null
        }
        val active = navigation.activeScreen(host = key) ?: return null
        val route = active.route.type
        if (active.id != screen || active.viewModel == null || !visible(type = route)) {
            return null
        }
        val intent = intents(route = route).firstOrNull { it.type == type } ?: return null
        return intent.description?.takeIf { it.isNotBlank() } ?: "Execute the `$type` intent."
    }

    /** Runs a tool with a JSON object. Failures include a stable code. */
    public suspend fun call(
        name: String,
        argumentsJson: JsonElement = JsonObject(content = emptyMap()),
    ): JsonElement = try {
        executeTool(
            name = name,
            value = argumentsJson,
        )
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        error.toDriverJson()
    }

    /** Decodes text arguments and runs the tool. */
    public suspend fun call(
        name: String,
        argumentsJson: String,
    ): JsonElement {
        val parsed = try {
            Json.parseToJsonElement(string = argumentsJson)
        } catch (error: IllegalArgumentException) {
            return KoreDriverException(
                code = DriverErrorCode.InvalidArguments.wire,
                message = "Arguments must form a valid JSON object",
            ).toDriverJson()
        }
        return call(
            name = name,
            argumentsJson = parsed,
        )
    }

    internal suspend fun host(name: String?): KoreHostKey {
        if (name == null) {
            return MainHost
        }
        return navigation.activeHosts().singleOrNull { driverName(host = it) == name }
            ?: throw KoreDriverException(
                code = DriverErrorCode.UnknownHost.wire,
                message = "Host '$name' is unavailable or its name is ambiguous",
            )
    }

    internal suspend fun driverName(host: KoreHostKey): String? {
        host.serialName?.let { return it }
        for ((route, graph) in navigation.routeGraphs()) {
            val declaration = graphs[destinations[route]?.first?.string(key = "graph")] ?: continue
            val name = when (host) {
                graph.host -> declaration.host
                graph.compactHost -> declaration.compactHost
                else -> continue
            }
            if (name != null && '.' in name) {
                return name
            }
        }
        return host.qualifiedHostName()
    }

    internal suspend fun describeRoute(route: Any): JsonElement {
        val observed = navigation.describeRoute(route = route) ?: return JsonNull
        return if (visible(type = observed.type)) observed.toDriverJson() else JsonNull
    }

    private suspend fun KoreNavigationResult.redacted(): KoreDriverNavigationResult {
        val excluded =
            this is KoreNavigationResult.Navigated &&
                navigation.routeType(route = route::class)?.let(block = ::visible) != true
        return KoreDriverNavigationResult(outcome = takeUnless { excluded })
    }

    private suspend fun visible(command: NavCommand): Boolean = when (command) {
        is NavCommand.Navigate -> navigation.routeType(route = command.route::class)?.let(block = ::visible) == true &&
            (
                command.options.popUpTo
                    ?.route
                    ?.let { navigation.routeType(route = it)?.let(block = ::visible) == true } ?: true
            )
        is NavCommand.ReplaceAll -> navigation.routeType(route = command.route::class)?.let(block = ::visible) == true
        is NavCommand.BackTo -> navigation.routeType(route = command.route)?.let(block = ::visible) == true
        is NavCommand.Back -> true
    }

    private fun allow(operation: KoreOperation): Boolean = policy?.allow(operation = operation) ?: true

    private fun model(route: String): DriverModel? = models[destinations[route]?.first?.string(key = "viewModel")]

    private fun visible(type: String): Boolean = destinations[type]?.let {
        it.second.driver != false && allow(operation = KoreOperation.Screen(type = type))
    } == true

    private fun navigable(type: String): Boolean =
        visible(type = type) && allow(operation = KoreOperation.Navigate(type = type))

    private fun declaredIntents(route: String): List<DriverIntent> = model(route = route)?.intents.orEmpty()

    private fun intents(route: String): List<DriverIntent> = declaredIntents(route = route).filter {
        dispatchable(
            route = route,
            intent = it,
        )
    }

    private fun screenDescription(type: String): String? = destinations[type]?.second?.description?.takeIf {
        it.isNotBlank()
    }

    private fun navigationTarget(route: JsonObject): JsonObject? {
        val type = route.string(key = "type")?.takeIf(predicate = ::navigable) ?: return null
        val description = screenDescription(type = type) ?: return route
        return JsonObject(content = route + ("description" to JsonPrimitive(value = description)))
    }

    private fun dispatchable(
        route: String,
        intent: DriverIntent,
    ): Boolean = model(route = route)?.dispatchable == true && intent.spec.action.driver != false &&
        allow(
            operation = KoreOperation.Dispatch(
                route = route,
                type = intent.type,
            ),
        )

    private fun encodeState(
        viewModel: KoreViewModel<*, *, *>,
        state: UiState,
    ): JsonElement? = viewModel.driverStateJson(state = state)?.let(block = Json::parseToJsonElement)
}

internal fun denied() = KoreDriverException(
    code = DriverErrorCode.Forbidden.wire,
    message = "The driver does not allow this operation",
)

private fun unavailable() = KoreDriverException(
    code = DriverErrorCode.Unavailable.wire,
    message = "There is no active ViewModel for this host",
)

@OptIn(KoreInternalApi::class)
internal fun Throwable.driverCode(): String = when (this) {
    is KoreDriverException -> code
    is KoreIntentDecodingException -> DriverErrorCode.Decoding.wire
    is KoreIntentValidationException -> DriverErrorCode.Validation.wire
    is KoreDispatchTimeoutException -> if (started) {
        DriverErrorCode.TimeoutRunning.wire
    } else {
        DriverErrorCode.TimeoutNotStarted.wire
    }
    else -> DriverErrorCode.Execution.wire
}

// Los valores por defecto del modelo no indican si el productor incluyó una clave.
// Conservamos el objeto correspondiente para los fragmentos que se devuelven literalmente.
private class DriverModel(
    raw: JsonObject,
    model: ViewModelSpec,
) {
    val dispatchable = model.dispatchable
    val uiState = raw.obj(key = "uiState")
    val intents = raw
        .objects(key = "intents")
        .zip(other = model.intents)
        .filter { (source, _) -> source.string(key = "type") != null }
        .map { (source, intent) ->
            DriverIntent(
                raw = source,
                spec = intent,
            )
        }
}

private class DriverIntent(
    raw: JsonObject,
    val spec: IntentSpec,
) {
    val type = spec.type
    val description = raw.string(key = "description")
    val targets = raw.obj(key = "action")?.objects(key = "navigatesTo").orEmpty()
}

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.objects(key: String): List<JsonObject> =
    (this[key] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

internal fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
