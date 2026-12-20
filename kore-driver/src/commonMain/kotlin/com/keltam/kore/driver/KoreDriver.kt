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
import com.keltam.kore.navigation.MainHost
import com.keltam.kore.navigation.NavCommand
import com.keltam.kore.navigation.NavOutcome
import com.keltam.kore.spec.IntentSpec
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
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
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
        public val effects: List<UiEffect>,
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

    // Only assembly accepts a standalone module. The driver always reads the app's modules array.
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

    /** Returns named active hosts, exposing only host identity for excluded entries. */
    public suspend fun screens(): List<KoreDriverScreen> = screens(omitReadErrors = false)

    internal suspend fun screens(omitReadErrors: Boolean): List<KoreDriverScreen> = withContext(
        context = Dispatchers.Main.immediate,
    ) {
        navigation.activeHosts().mapNotNull { host ->
            val name = driverName(host = host) ?: return@mapNotNull null
            val active = navigation.activeScreen(host = host) ?: return@mapNotNull null
            val type = active.route.type
            if (!visible(type = type)) {
                return@mapNotNull KoreDriverScreen.Excluded(
                    host = host,
                    hostName = name,
                )
            }
            KoreDriverScreen.Visible(
                host = host,
                hostName = name,
                screen = active.id,
                route = active.route,
                description = screenDescription(type = type),
                state = liveState(
                    omitReadErrors = omitReadErrors,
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
        }
    }

    // Tools historically returned only the outer failure and empty captures in this case.
    internal class DispatchReport(
        val result: KoreDriverDispatchResult,
        val toolFailure: KoreDriverError? = null,
    ) {
        // Tools retain the encoder exception's original code. For callers it is an execution failure.
        fun apiResult(): KoreDriverDispatchResult {
            val handled = result as? KoreDriverDispatchResult.Handled ?: return result
            val failure = (handled.state as? KoreDriverState.Unavailable)?.error ?: return handled
            if (handled.error?.cause !== failure || handled.error.code == KoreDriverErrorCode.Execution) {
                return handled
            }
            return handled.copy(error = failure.executionError())
        }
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
    ): KoreDriverDispatchResult = dispatchReport(
        type = type,
        json = json,
        host = host,
        screen = screen,
        timeout = timeout,
    ).apiResult()

    internal suspend fun dispatchReport(
        type: String,
        json: String,
        host: KoreHostKey,
        screen: String?,
        timeout: Duration = 5.seconds,
    ): DispatchReport {
        if (timeout <= Duration.ZERO) {
            return DispatchReport(
                result = KoreDriverDispatchResult.Rejected(error = notStarted(timeout = timeout).driverError()),
            )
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
                return@withContext DispatchReport(
                    result = KoreDriverDispatchResult.Rejected(error = error.driverError()),
                )
            }
            val remaining = timeout - started.elapsedNow()
            if (remaining <= Duration.ZERO) {
                return@withContext DispatchReport(
                    result = KoreDriverDispatchResult.Rejected(error = notStarted(timeout = timeout).driverError()),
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
                return@withContext DispatchReport(
                    result = KoreDriverDispatchResult.Handled(
                        state = KoreDriverState.Unavailable(
                            shape = null,
                            error = error,
                        ),
                        effects = emptyList(),
                        navigation = emptyList(),
                        error = error.executionError(),
                    ),
                    toolFailure = error.driverError(),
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
        val active = navigation.activeScreen(host = host) ?: throw unavailable()
        val route = active.route.type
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
    ): DispatchReport {
        val failureBeforeAction = result.error as? KoreDriverException
        if (!result.mayHaveRun && failureBeforeAction?.code == KoreDriverErrorCode.Forbidden) {
            return DispatchReport(result = KoreDriverDispatchResult.Rejected(error = failureBeforeAction.driverError()))
        }
        val orders = mutableListOf<KoreDriverOrder>()
        var actionError: KoreDriverError? = null
        var executionFailure = result.stateError
        var toolFailure = executionFailure?.driverError()
        if (!result.mayHaveRun && toolFailure != null) {
            return DispatchReport(result = KoreDriverDispatchResult.Rejected(error = toolFailure))
        }
        var state: KoreDriverState = KoreDriverState.Excluded
        try {
            val failure = result.error
            actionError = when {
                result.cancelled -> {
                    val sameScreen = target.id == navigation.activeScreenId(host = target.host)
                    (if (sameScreen) unavailable() else stale()).driverError()
                }
                result.timedOut -> KoreDispatchTimeoutException(
                    timeout = timeout,
                    started = result.mayHaveRun,
                ).driverError()
                failure is KoreDispatchTimeoutException -> failure.executionError()
                else -> failure?.driverError()
            }

            // The original tool response omitted the snapshot on these early exits.
            if (result.cancelled || actionError?.code == KoreDriverErrorCode.Stale ||
                actionError?.code == KoreDriverErrorCode.TimeoutNotStarted
            ) {
                toolFailure = toolFailure ?: checkNotNull(value = actionError)
                if (!result.mayHaveRun) {
                    return DispatchReport(result = KoreDriverDispatchResult.Rejected(error = toolFailure))
                }
            }
            if (budget > Duration.ZERO && result.navigationCommands.isNotEmpty()) {
                var receiptFailure: Throwable? = null
                withTimeoutOrNull(timeout = budget) {
                    for (command in result.navigationCommands) {
                        try {
                            command.receipt?.await()
                        } catch (error: Throwable) {
                            currentCoroutineContext().ensureActive()
                            // Keep the first failure and wait for the remaining receipts.
                            receiptFailure = receiptFailure ?: error
                        }
                    }
                }
                executionFailure = executionFailure ?: receiptFailure
                toolFailure = toolFailure ?: receiptFailure?.driverError()
            }
            val excluded = collectOrders(
                target = target,
                commands = result.navigationCommands,
                orders = orders,
            )
            if (!excluded) {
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
            }
        } catch (error: Throwable) {
            currentCoroutineContext().ensureActive()
            if (!result.mayHaveRun) {
                return DispatchReport(result = KoreDriverDispatchResult.Rejected(error = error.driverError()))
            }
            executionFailure = executionFailure ?: error
            toolFailure = toolFailure ?: error.driverError()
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
        val error = when {
            actionError?.code == KoreDriverErrorCode.TimeoutRunning -> actionError
            executionFailure != null -> executionFailure.executionError()
            else -> actionError ?: (state as? KoreDriverState.Unavailable)?.error?.driverError()
        }
        val outcome = if (!result.mayHaveRun) {
            KoreDriverDispatchResult.Rejected(
                error = checkNotNull(value = error),
                snapshot = state,
            )
        } else {
            KoreDriverDispatchResult.Handled(
                state = state,
                effects = result.effects,
                navigation = orders,
                error = error,
            )
        }
        return DispatchReport(
            result = outcome,
            toolFailure = toolFailure,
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
        val activeType = navigation.activeScreen(host = target.host)?.route?.type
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
                code = KoreDriverErrorCode.InvalidArguments,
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
                code = KoreDriverErrorCode.UnknownHost,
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

    private fun liveState(
        omitReadErrors: Boolean,
        route: String,
        viewModel: KoreViewModel<*, *, *>?,
    ): KoreDriverState {
        val state = try {
            viewModel?.uiState
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            return KoreDriverState.Unavailable(
                shape = model(route = route)?.uiState,
                error = if (omitReadErrors) null else error,
            )
        }
        return encodeState(
            route = route,
            viewModel = viewModel,
            state = state,
        )
    }

    private fun encodeState(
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
                    value = Json.parseToJsonElement(string = json),
                    shape = shape,
                )
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            KoreDriverState.Unavailable(
                shape = shape,
                error = error,
            )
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

private fun Throwable.executionError() = KoreDriverError(
    code = KoreDriverErrorCode.Execution,
    message = message.orEmpty(),
    cause = this,
)

internal fun Throwable.driverError() = KoreDriverError(
    code = driverCode(),
    message = message.orEmpty(),
    cause = this,
)

// Model defaults hide whether the producer supplied a key.
// Keep the original object for fragments returned verbatim.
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
