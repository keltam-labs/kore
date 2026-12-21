package com.keltam.kore.driver

import com.keltam.kore.KoreDispatchResult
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
import com.keltam.kore.navigation.KoreObservedRoute
import com.keltam.kore.navigation.MainHost
import com.keltam.kore.navigation.NavCommand
import com.keltam.kore.navigation.NavOutcome
import com.keltam.kore.spec.IntentSpec
import com.keltam.kore.spec.ScreenSpec
import com.keltam.kore.spec.ViewModelSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Optional Koin filter the driver checks on each read. Changes during a call take effect
 * on the next call. The current call can return data already read and approved.
 * [KoreDriver.dispatch] rechecks permission immediately before running the handler.
 */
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

/** Stable error categories shared by Kotlin callers and tools. */
public enum class KoreDriverErrorCode(
    public val wire: String,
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
    public val code: KoreDriverErrorCode,
    message: String,
) : IllegalStateException(message)

/** Result of navigating or going back. Excluded final destinations omit [outcome]. */
public class KoreDriverNavigationResult internal constructor(
    public val outcome: KoreNavigationResult?,
) {
    public val excluded: Boolean get() = outcome == null

    /** The driver classification alongside the router's full outcome. */
    public val error: KoreDriverError? = when (outcome) {
        is KoreNavigationResult.Failed -> outcome.error.driverError()
        is KoreNavigationResult.InvalidArguments -> KoreDriverError(
            code = if (outcome.violations.any { it.rule == "json" }) {
                KoreDriverErrorCode.Decoding
            } else {
                KoreDriverErrorCode.Validation
            },
            message = outcome.violations.joinToString { "${it.field}: ${it.message}" },
        )
        KoreNavigationResult.UnknownLink, KoreNavigationResult.UnknownRoute -> KoreDriverError(
            code = KoreDriverErrorCode.UnknownRoute,
            message = "The requested route is not registered",
        )
        else -> null
    }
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

/** A classified failure with the original exception when available. */
public data class KoreDriverError(
    public val code: KoreDriverErrorCode,
    public val message: String,
    public val cause: Throwable? = null,
)

/** A captured emission and its independently encoded tool content. */
public data class KoreDriverEffect(
    public val effect: UiEffect,
    public val content: KoreDriverEffectContent,
)

/** The tool publishes only [Encoded], including an explicit JSON null. */
public sealed interface KoreDriverEffectContent {
    public data class Encoded(
        public val value: JsonElement,
    ) : KoreDriverEffectContent

    public data object NoEncoder : KoreDriverEffectContent

    public data class Failed(
        public val error: Throwable,
    ) : KoreDriverEffectContent

    /** The original emission remains available in Kotlin, but the tool only reports its type. */
    public data object Excluded : KoreDriverEffectContent
}

/**
 * Retry safety depends on the branch, including for stale and unavailable screens.
 * Either can prevent dispatch or interrupt a turn when the ViewModel is cancelled.
 */
public sealed interface KoreDriverDispatchResult {
    public val error: KoreDriverError?

    /** The action did not run and will never run for this request. Retrying is safe. */
    public class Rejected internal constructor(
        override val error: KoreDriverError,
        // Tools report the state captured by the queue even on decoding and validation failures.
        internal val snapshot: KoreDriverState? = null,
    ) : KoreDriverDispatchResult

    /** The action may have run or may still run. Check the captured result and avoid blind retries. */
    public data class Handled(
        public val state: KoreDriverState,
        public val effects: List<KoreDriverEffect>,
        public val navigation: List<KoreDriverOrder>,
        override val error: KoreDriverError?,
    ) : KoreDriverDispatchResult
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
 * @param policy [KoreDriverPolicy] checked on each read and again just before `dispatch` runs the handler.
 */
@OptIn(KoreInternalApi::class)
public class KoreDriver(
    internal val navigation: KoreNavigation,
    specJson: String,
    private val policy: KoreDriverPolicy? = null,
) {
    // Filter the source tree to preserve version, key order and explicit defaults.
    private val document = Json.parseToJsonElement(string = specJson).jsonObject

    // Only assembly accepts a standalone module. The driver always reads the app's modules array.
    private val modules = document.objects(key = "modules").zip(
        other = if ("modules" in document) decodeAppSpec(spec = document).modules else emptyList(),
    )
    private val modelsByModule = modules.map { (raw, module) ->
        raw
            .objects(key = "viewModels")
            .zip(other = module.viewModels)
            .associate { (source, model) ->
                source.string(key = "name") to DriverModel(
                    raw = source,
                    model = model,
                )
            }
    }
    private val modelsByName = modelsByModule
        .flatMap { it.entries }
        .groupBy { it.key }
    private val destinations = modules
        .flatMapIndexed { index, (raw, module) ->
            val local = modelsByModule[index]
            raw
                .objects(key = "screens")
                .zip(other = module.screens.orEmpty())
                .filter { (source, _) -> source.obj(key = "route")?.string(key = "type") != null }
                .map { (source, screen) ->
                    DriverDestination(
                        raw = source,
                        screen = screen,
                        model = source.string(key = "viewModel")?.let { name ->
                            // A screen can reference another module only when the name is unambiguous.
                            local[name] ?: modelsByName[name]?.singleOrNull()?.value
                        },
                    )
                }
        }.associateBy { it.screen.route.type }
    private val ownersByModel = destinations.values
        .filter { it.model != null }
        .groupBy(
            keySelector = { it.model },
            valueTransform = { it.screen.route.type },
        )
    private val graphs = modules
        .flatMap { (raw, module) -> raw.objects(key = "graphs").zip(other = module.graphs.orEmpty()) }
        .associate { (raw, graph) -> raw.string(key = "name") to graph }

    /** Returns all active screens, exposing only host identity for excluded entries. */
    public suspend fun screens(): List<KoreDriverScreen> = withContext(context = Dispatchers.Main.immediate) {
        screensFor(hosts = navigation.activeHosts())
    }

    internal suspend fun screensFor(hosts: Collection<KoreHostKey>): List<KoreDriverScreen> = hosts.mapNotNull { host ->
        val type = navigation.activeScreenType(host = host) ?: return@mapNotNull null
        val excluded = KoreDriverScreen.Excluded(host = host)
        val active = readVisibleRoute(type = type) {
            navigation.activeScreen(host = host) ?: return@mapNotNull null
        } ?: return@mapNotNull excluded
        val entry = KoreDriverScreen.Visible(
            host = host,
            screen = active.id,
            route = active.route,
            description = screenDescription(type = type),
            state = liveState(
                route = type,
                viewModel = active.viewModel,
            ),
            intents = if (active.viewModel == null) {
                emptyList()
            } else {
                intents(route = type).map { intent ->
                    KoreDriverIntent(
                        type = intent.type,
                        description = intent.description,
                        inputSchema = intent.spec.inputSchema,
                        navigatesTo = intent.targets.mapNotNull(transform = ::navigationTarget),
                    )
                }
            },
        )
        if (visible(type = type)) entry else excluded
    }

    /**
     * Waits for the action and router confirmations within a shared timeout.
     * For [screen], use the ID returned by [screens]. If the entry changes
     * before intent handling starts, dispatch returns `stale`.
     * Only [KoreDriverDispatchResult.Rejected] guarantees a safe retry, even for stale or unavailable.
     * A running timeout can precede binding and decoding.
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
            return KoreDriverDispatchResult.Rejected(error = notStarted(timeout = timeout).driverError())
        }
        val started = TimeSource.Monotonic.markNow()
        return withContext(context = Dispatchers.Main.immediate) {
            val target = try {
                resolveTarget(
                    type = type,
                    host = host,
                    screen = screen,
                )
            } catch (error: Throwable) {
                currentCoroutineContext().ensureActive()
                return@withContext KoreDriverDispatchResult.Rejected(error = error.rejectedError())
            }
            val remaining = timeout - started.elapsedNow()
            if (remaining <= Duration.ZERO) {
                return@withContext KoreDriverDispatchResult.Rejected(
                    error = notStarted(timeout = timeout).driverError(),
                )
            }

            // Only the queue can rule out execution once dispatchAwaiting has been called.
            val result = try {
                target.viewModel.dispatchAwaiting(
                    type = type,
                    json = json,
                    timeout = remaining,
                ) {
                    requireScreen(
                        host = target.host,
                        screen = screen,
                    )
                    requireDispatch(
                        route = target.route,
                        type = type,
                    )
                }
            } catch (error: Throwable) {
                currentCoroutineContext().ensureActive()
                return@withContext KoreDriverDispatchResult.Handled(
                    state = KoreDriverState.Unavailable(
                        shape = null,
                        error = error,
                    ),
                    effects = emptyList(),
                    navigation = emptyList(),
                    error = error.handledError(),
                )
            }
            finishDispatch(
                target = target,
                result = result,
                timeout = timeout,
                budget = timeout - started.elapsedNow(),
            )
        }
    }

    private suspend fun requireScreen(
        host: KoreHostKey,
        screen: String?,
    ) {
        if (screen != null && screen != navigation.activeScreenId(host = host)) {
            throw stale()
        }
    }

    private class Target(
        val host: KoreHostKey,
        val id: String,
        val route: String,
        val viewModel: KoreViewModel<*, *, *>,
    )

    private suspend fun resolveTarget(
        type: String,
        host: KoreHostKey,
        screen: String?,
    ): Target {
        requireScreen(
            host = host,
            screen = screen,
        )
        val route = navigation.activeScreenType(host = host) ?: throw unavailable()
        val active = readVisibleRoute(type = route) {
            navigation.activeScreen(host = host) ?: throw unavailable()
        } ?: throw denied()
        requireDispatch(
            route = route,
            type = type,
        )
        return Target(
            host = host,
            id = active.id,
            route = route,
            viewModel = active.viewModel ?: throw unavailable(),
        )
    }

    private fun requireDispatch(
        route: String,
        type: String,
    ) {
        if (!visible(type = route)) {
            throw denied()
        }
        val intent = declaredIntents(route = route).firstOrNull { it.type == type }
            ?: throw KoreDriverException(
                code = KoreDriverErrorCode.UnknownIntent,
                message = "Intent '$type' is unavailable on the active screen",
            )
        if (!dispatchable(
                route = route,
                intent = intent,
            )
        ) {
            throw denied()
        }
    }

    private suspend fun finishDispatch(
        target: Target,
        result: KoreDispatchResult,
        timeout: Duration,
        budget: Duration,
    ): KoreDriverDispatchResult {
        val orders = mutableListOf<KoreDriverOrder>()
        var actionError: KoreDriverError? = null
        val receiptFailures = mutableMapOf<Int, Throwable>()
        var effects: List<KoreDriverEffect>? = null
        var state: KoreDriverState = KoreDriverState.Excluded
        try {
            // Only this request's queue signal can establish a timeout.
            actionError = when {
                result.timedOut -> KoreDispatchTimeoutException(
                    timeout = timeout,
                    started = result.mayHaveRun,
                ).driverError()
                result.cancelled -> {
                    val sameScreen = target.id == navigation.activeScreenId(host = target.host)
                    (if (sameScreen) unavailable() else stale()).driverError()
                }
                result.mayHaveRun -> result.error?.handledError()
                else -> result.error?.rejectedError()
            }
            val omitSnapshot = result.cancelled || result.timedOut || result.stateError != null ||
                actionError?.code == KoreDriverErrorCode.Stale || actionError?.code == KoreDriverErrorCode.Forbidden
            if (!result.mayHaveRun && omitSnapshot) {
                return KoreDriverDispatchResult.Rejected(error = checkNotNull(value = actionError))
            }
            if (budget > Duration.ZERO && result.navigationCommands.isNotEmpty()) {
                withTimeoutOrNull(timeout = budget) {
                    for ((index, command) in result.navigationCommands.withIndex()) {
                        try {
                            command.receipt?.await()
                        } catch (error: Throwable) {
                            currentCoroutineContext().ensureActive()
                            // Report the failure only if the order remains visible.
                            receiptFailures[index] = error
                        }
                    }
                }
            }

            suspend fun collectOrdersAndCheckExclusion(): Boolean {
                orders.clear()
                return collectOrders(
                    target = target,
                    commands = result.navigationCommands,
                    orders = orders,
                )
            }
            if (!collectOrdersAndCheckExclusion()) {
                state = result.stateError?.let { error ->
                    KoreDriverState.Unavailable(
                        shape = model(route = target.route)?.uiState,
                        error = error,
                    )
                } ?: encodeState(
                    route = target.route,
                    viewModel = target.viewModel,
                    state = result.state,
                )
                // Either encoder can revoke access to the source or any destination.
                if (result.state != null && collectOrdersAndCheckExclusion()) {
                    state = KoreDriverState.Excluded
                } else if (result.effects.isNotEmpty()) {
                    val encoded = result.effects.map { effect ->
                        KoreDriverEffect(
                            effect = effect,
                            content = target.viewModel.encodeEffect(effect = effect),
                        )
                    }
                    if (collectOrdersAndCheckExclusion()) {
                        state = KoreDriverState.Excluded
                    } else {
                        effects = encoded
                    }
                }
            }
        } catch (error: Throwable) {
            currentCoroutineContext().ensureActive()
            if (!result.mayHaveRun) {
                return KoreDriverDispatchResult.Rejected(error = actionError ?: error.rejectedError())
            }
            state = KoreDriverState.Unavailable(
                shape = null,
                error = error,
            )
            // Visibility could not be established. Keep confirmations without exposing private routes.
            for (command in result.navigationCommands.drop(n = orders.size)) {
                orders.add(
                    element = KoreDriverOrder(
                        command = null,
                        status = runCatching { command.outcome() }.getOrNull().orderStatus(),
                    ),
                )
            }
        }
        if (!result.mayHaveRun) {
            return KoreDriverDispatchResult.Rejected(
                error = checkNotNull(value = actionError),
                snapshot = state,
            )
        }
        val receiptFailure = receiptFailures.entries.firstOrNull { orders[it.key].command != null }?.value
        val stateFailure = (state as? KoreDriverState.Unavailable)?.error
        return KoreDriverDispatchResult.Handled(
            state = state,
            effects = effects ?: result.effects.map {
                KoreDriverEffect(
                    effect = it,
                    content = KoreDriverEffectContent.Excluded,
                )
            },
            navigation = orders,
            error = actionError ?: (receiptFailure ?: stateFailure)?.handledError(),
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun NavCommand.outcome(): NavOutcome? {
        val confirmation = receipt ?: return null
        return if (confirmation.isCompleted && !confirmation.isCancelled) confirmation.getCompleted() else null
    }

    private fun NavOutcome?.orderStatus(): KoreOrderStatus = when (this?.status) {
        NavOutcome.Status.Applied -> KoreOrderStatus.Applied
        NavOutcome.Status.Redirected -> KoreOrderStatus.Redirected
        NavOutcome.Status.Cancelled -> KoreOrderStatus.Cancelled
        NavOutcome.Status.Rejected -> KoreOrderStatus.Rejected
        null -> KoreOrderStatus.TimedOut
    }

    private suspend fun collectOrders(
        target: Target,
        commands: List<NavCommand>,
        orders: MutableList<KoreDriverOrder>,
    ): Boolean {
        val activeType = navigation.activeScreenType(host = target.host)
        val excluded = !visible(type = target.route) || (activeType != null && !visible(type = activeType))
        var reachedExcluded = excluded
        for (command in commands) {
            val outcome = command.outcome()
            val finalType = outcome?.routeType
            val excludedDestination = finalType != null && !visible(type = finalType)
            reachedExcluded = reachedExcluded || excludedDestination
            val hideOrder = excluded || excludedDestination || !visible(command = command)
            orders.add(
                element = KoreDriverOrder(
                    command = command.takeUnless { hideOrder },
                    status = outcome.orderStatus(),
                    error = outcome?.error.takeUnless { hideOrder },
                ),
            )
        }
        return reachedExcluded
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

    /** Checks history access at collection and on every upstream emission. */
    public fun history(): Flow<List<KoreNavigationEvent>> = navigation.history
        .map { events ->
            if (!allow(operation = KoreOperation.History)) {
                throw denied()
            }
            events.filter {
                visible(type = it.to.type) && it.from?.let { from -> visible(type = from.type) } != false
            }
        }.distinctUntilChanged()

    /**
     * Finds direct access and the shortest intent path from the active screen.
     * Ties follow intent order, then target order in the spec. A null path means
     * no usable path was found. An empty path means the destination is active.
     */
    public suspend fun route(
        to: String,
        host: KoreHostKey = MainHost,
    ): KoreDriverRoute = withContext(context = Dispatchers.Main.immediate) {
        if (!visible(type = to)) {
            throw KoreDriverException(
                code = KoreDriverErrorCode.UnknownRoute,
                message = "The requested route is not registered",
            )
        }
        val direct = allow(operation = KoreOperation.Navigate(type = to))
        KoreDriverRoute(
            to = to,
            direct = direct,
            inputSchema = if (direct) destinations.getValue(key = to).screen.inputSchema else null,
            path = shortestPath(
                host = host,
                to = to,
            ),
        )
    }

    // The destination has already passed the visibility check for this read.
    private suspend fun shortestPath(
        host: KoreHostKey,
        to: String,
    ): List<KoreDriverStep>? {
        val from = navigation.activeScreenType(host = host) ?: return null
        val active = readVisibleRoute(type = from) { navigation.activeScreen(host = host) } ?: return null
        if (from == to) {
            return emptyList()
        }
        if (active.viewModel == null) {
            return null
        }
        val routeGraphs = navigation.routeGraphs()
        val queue = ArrayDeque<Pair<String, KoreHostKey>>()
        val visited = mutableSetOf(from)
        val previous = mutableMapOf<String, KoreDriverStep>()
        queue.addLast(element = from to host)
        while (queue.isNotEmpty()) {
            val (screen, sourceHost) = queue.removeFirst()
            for (intent in intents(route = screen)) {
                for (target in intent.targets) {
                    val next = target.string(key = "type") ?: continue
                    if (!visited.add(element = next) || (next != to && !visible(type = next))) {
                        continue
                    }
                    val step = KoreDriverStep(
                        host = sourceHost,
                        screen = screen,
                        intent = intent.type,
                        to = next,
                    )
                    previous[next] = step
                    if (next == to) {
                        return generateSequence(seed = step) { previous[it.screen] }.toList().asReversed()
                    }
                    val graph = routeGraphs[next]
                    if (graph?.compactHost != null && graph.compactHost != graph.host) {
                        continue
                    }
                    // Like the router, keep the source host for a route without a registered graph.
                    queue.addLast(element = next to (graph?.host ?: sourceHost))
                }
            }
        }
        return null
    }

    /** Pair the development capture with the exact catalog that authorized it. */
    @KoreInternalApi
    public fun toolsWithCapture(): Pair<List<KoreTool>, JsonObject?> {
        val catalog = tools()
        val capture = if (catalog.any { it.name == "kore_spec" }) document else null
        return catalog to capture
    }

    /** Returns the app spec restricted to visible screens and dispatchable actions. */
    public fun spec(): JsonObject {
        if (!allow(operation = KoreOperation.Spec)) {
            throw denied()
        }
        val source = document
        if ("modules" !in source) {
            // Standalone modules register no destinations or models in the driver.
            return source
                .mapObjects(key = "screens") { null }
                .mapObjects(key = "graphs") { null }
                .mapObjects(key = "viewModels") { null }
        }
        val routes = destinations.keys.filterTo(
            destination = mutableSetOf(),
            predicate = ::visible,
        )
        val visibleGraphs = routes.mapNotNull { destinations[it]?.raw?.string(key = "graph") }.toSet()
        return source.mapIndexedObjects(key = "modules") { index, module ->
            module
                .mapObjects(key = "screens") { screen ->
                    val type = screen.obj(key = "route")?.string(key = "type")
                    screen.takeIf { type in routes && destinations[type]?.raw === screen }
                }.mapObjects(key = "graphs") { graph ->
                    graph.takeIf { it.string(key = "name") in visibleGraphs }
                }.mapObjects(key = "viewModels") { model ->
                    val declaration = modelsByModule[index][model.string(key = "name")]
                    filterModel(
                        model = model,
                        owners = ownersByModel[declaration].orEmpty(),
                        routes = routes,
                    )
                }
        }
    }

    private fun filterModel(
        model: JsonObject,
        owners: List<String>,
        routes: Set<String>,
    ): JsonObject? {
        val visibleOwners = owners.filter { it in routes }
        if (owners.isNotEmpty() && visibleOwners.isEmpty()) {
            return null
        }
        // A shared model declares each intent once, even when only one owner allows it.
        val allowed = visibleOwners.flatMap { intents(route = it) }.associateBy { it.type }
        // App assembly copies descriptions by name, even across unrelated modules.
        val description = visibleOwners
            .firstNotNullOfOrNull { route ->
                destinations[route]?.screen?.description?.takeIf { it.isNotEmpty() }
            }.orEmpty()
        val filteredModel = JsonObject(content = model + ("description" to JsonPrimitive(value = description)))
        return filteredModel.mapObjects(key = "intents") { intent ->
            if (allowed[intent.string(key = "type")]?.raw !== intent) {
                return@mapObjects null
            }
            val action = intent.obj(key = "action") ?: return@mapObjects intent
            val filtered = action.mapObjects(key = "navigatesTo") { target ->
                target.takeIf { it.string(key = "type") in routes }
            }
            JsonObject(content = intent + ("action" to filtered))
        }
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

    internal suspend fun intentDescription(
        host: KoreHostKey,
        screen: String,
        type: String,
    ): String? {
        val route = navigation.activeScreenType(host = host) ?: return null
        val active = readVisibleRoute(type = route) { navigation.activeScreen(host = host) } ?: return null
        if (active.id != screen || active.viewModel == null) {
            return null
        }
        val intent = intents(route = route).firstOrNull { it.type == type } ?: return null
        return intent.description?.takeIf { it.isNotBlank() } ?: "Execute the `$type` intent."
    }

    /** Runs a tool with a JSON object. Failures include a stable code. */
    public suspend fun call(
        name: String,
        arguments: JsonElement = JsonObject(content = emptyMap()),
    ): JsonElement = try {
        executeTool(
            name = name,
            value = arguments,
        )
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        error.toDriverJson()
    }

    internal fun graphDeclaration(route: String) = graphs[destinations[route]?.raw?.string(key = "graph")]

    // Reading arguments can run application code and change the policy.
    private suspend inline fun <T> readVisibleRoute(
        type: String,
        read: () -> T,
    ): T? {
        if (!visible(type = type)) {
            return null
        }
        val result = runCatching(block = read)
        currentCoroutineContext().ensureActive()
        return if (visible(type = type)) result.getOrThrow() else null
    }

    internal suspend fun observedRoute(route: Any): KoreObservedRoute? {
        val type = navigation.routeType(route = route::class) ?: return null
        return readVisibleRoute(type = type) { navigation.describeRoute(route = route) }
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

    private fun model(route: String): DriverModel? = destinations[route]?.model

    private fun visible(type: String): Boolean = destinations[type]?.let {
        it.screen.driver != false && allow(operation = KoreOperation.Screen(type = type))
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

    private fun screenDescription(type: String): String? = destinations[type]?.screen?.description?.takeIf {
        it.isNotBlank()
    }

    private fun navigationTarget(route: JsonObject): KoreDriverTarget? {
        val type = route.string(key = "type")?.takeIf(predicate = ::navigable) ?: return null
        val description = screenDescription(type = type)
        return KoreDriverTarget(
            type = type,
            fragment = if (description == null) {
                route
            } else {
                JsonObject(content = route + ("description" to JsonPrimitive(value = description)))
            },
        )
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

    private suspend fun liveState(
        route: String,
        viewModel: KoreViewModel<*, *, *>?,
    ): KoreDriverState {
        val state = try {
            viewModel?.uiState
        } catch (error: Throwable) {
            currentCoroutineContext().ensureActive()
            return KoreDriverState.Unavailable(
                shape = model(route = route)?.uiState,
                error = error,
                readFailure = true,
            )
        }
        return encodeState(
            route = route,
            viewModel = viewModel,
            state = state,
        )
    }

    private suspend fun encodeState(
        route: String,
        viewModel: KoreViewModel<*, *, *>?,
        state: UiState?,
    ): KoreDriverState {
        val shape = model(route = route)?.uiState
        return try {
            val json = state?.let { viewModel?.driverStateJson(state = it) }
            if (json == null) {
                KoreDriverState.Unavailable(
                    shape = shape,
                    error = null,
                )
            } else {
                KoreDriverState.Encoded(
                    value = json.parseDriverJson(source = "state"),
                    shape = shape,
                )
            }
        } catch (error: Throwable) {
            currentCoroutineContext().ensureActive()
            KoreDriverState.Unavailable(
                shape = shape,
                error = error,
            )
        }
    }
}

@OptIn(KoreInternalApi::class)
private suspend fun KoreViewModel<*, *, *>.encodeEffect(effect: UiEffect): KoreDriverEffectContent = try {
    val json = driverEffectJson(effect = effect)
    if (json == null) {
        KoreDriverEffectContent.NoEncoder
    } else {
        KoreDriverEffectContent.Encoded(value = json.parseDriverJson(source = "effect"))
    }
} catch (error: Throwable) {
    currentCoroutineContext().ensureActive()
    KoreDriverEffectContent.Failed(error = error)
}

private fun String.parseDriverJson(source: String): JsonElement =
    Json.parseToJsonElement(string = this).also { it.validateLiterals(source = source) }

private val jsonLiteral = Regex(pattern = """null|true|false|-?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][+-]?[0-9]+)?""")

internal fun JsonPrimitive.isJsonLiteral(): Boolean = jsonLiteral.matches(input = content)

private fun JsonElement.validateLiterals(source: String) {
    when (this) {
        is JsonObject -> values.forEach { it.validateLiterals(source = source) }
        is JsonArray -> forEach { it.validateLiterals(source = source) }
        is JsonPrimitive -> require(value = isString || isJsonLiteral()) {
            "The $source encoder produced invalid JSON: $content"
        }
    }
}

@OptIn(KoreInternalApi::class)
private fun notStarted(timeout: Duration) = KoreDispatchTimeoutException(
    timeout = timeout,
    started = false,
)

internal fun denied() = KoreDriverException(
    code = KoreDriverErrorCode.Forbidden,
    message = "The driver does not allow this operation",
)

private fun stale() = KoreDriverException(
    code = KoreDriverErrorCode.Stale,
    message = "The screen instance is no longer active on the host",
)

private fun unavailable() = KoreDriverException(
    code = KoreDriverErrorCode.Unavailable,
    message = "There is no active ViewModel for this host",
)

@OptIn(KoreInternalApi::class)
private fun Throwable.driverCode(): KoreDriverErrorCode = when (this) {
    is KoreDriverException -> code
    is KoreIntentDecodingException -> KoreDriverErrorCode.Decoding
    is KoreIntentValidationException -> KoreDriverErrorCode.Validation
    is KoreDispatchTimeoutException -> if (started) {
        KoreDriverErrorCode.TimeoutRunning
    } else {
        KoreDriverErrorCode.TimeoutNotStarted
    }
    else -> KoreDriverErrorCode.Execution
}

internal fun Throwable.handledError(): KoreDriverError = when (driverCode()) {
    KoreDriverErrorCode.Stale, KoreDriverErrorCode.Unavailable -> driverError()
    else -> driverError(code = KoreDriverErrorCode.Execution)
}

// An unexpected failure before admission makes dispatch unavailable, never a running timeout.
private fun Throwable.rejectedError(): KoreDriverError = when (driverCode()) {
    KoreDriverErrorCode.Forbidden,
    KoreDriverErrorCode.UnknownIntent,
    KoreDriverErrorCode.Decoding,
    KoreDriverErrorCode.Validation,
    KoreDriverErrorCode.Stale,
    KoreDriverErrorCode.Unavailable,
    KoreDriverErrorCode.InvalidArguments,
    KoreDriverErrorCode.UnknownHost,
    -> driverError()
    else -> driverError(code = KoreDriverErrorCode.Unavailable)
}

internal fun Throwable.driverError(code: KoreDriverErrorCode = driverCode()) = KoreDriverError(
    code = code,
    message = message.orEmpty(),
    cause = this,
)

// Model defaults hide whether the producer supplied a key.
// Keep the original object for fragments returned verbatim.
private class DriverDestination(
    val raw: JsonObject,
    val screen: ScreenSpec,
    val model: DriverModel?,
)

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
        .distinctBy { (_, intent) -> intent.type }
        .map { (source, intent) ->
            DriverIntent(
                raw = source,
                spec = intent,
            )
        }
}

private class DriverIntent(
    val raw: JsonObject,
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

private fun JsonObject.mapObjects(
    key: String,
    transform: (JsonObject) -> JsonObject?,
): JsonObject = mapIndexedObjects(key = key) { _, item -> transform(item) }

private fun JsonObject.mapIndexedObjects(
    key: String,
    transform: (Int, JsonObject) -> JsonObject?,
): JsonObject {
    if (this[key] !is JsonArray) {
        return this
    }
    val items = objects(key = key).mapIndexedNotNull(transform = transform)
    return JsonObject(content = this + (key to JsonArray(content = items)))
}
