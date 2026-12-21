package com.keltam.kore.driver

import com.keltam.kore.navigation.KoreNavigationEvent
import com.keltam.kore.navigation.KoreNavigationResult
import com.keltam.kore.navigation.KoreObservedRoute
import com.keltam.kore.navigation.NavCommand
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

// A null default omits the key. Required nullable fields (history.from) retain null.
internal val toolJson = Json {
    encodeDefaults = false
    explicitNulls = true
}

@Serializable
internal data class ScreensOutput(
    val screens: List<ScreenDto>,
)

@Serializable
internal data class ScreenDto(
    val host: String,
    val excluded: Boolean? = null,
    val screen: String? = null,
    val route: RouteDto? = null,
    val description: String? = null,
    val stateAvailable: Boolean? = null,
    val state: JsonElement? = null,
    val stateShape: JsonObject? = null,
    val intents: List<IntentDto>? = null,
)

@Serializable
internal data class RouteDto(
    val type: String,
    val arguments: JsonObject,
)

@Serializable
internal data class IntentDto(
    val type: String,
    val description: String? = null,
    val inputSchema: JsonObject? = null,
    val navigatesTo: List<JsonObject>,
)

@Serializable
internal data class DispatchOutput(
    val stateAvailable: Boolean,
    val state: JsonElement,
    val stateShape: JsonObject? = null,
    val effects: List<EffectDto>,
    val navigation: List<OrderDto>,
    val error: ErrorDto? = null,
)

@Serializable
internal data class EffectDto(
    val type: String,
    val content: JsonElement? = null,
)

@Serializable
internal data class OrderDto(
    val viewModel: String? = null,
    val action: String? = null,
    val kind: String? = null,
    val status: String,
    val route: JsonElement? = null,
    val error: ErrorDto? = null,
)

@Serializable
internal data class NavigationOutput(
    val status: String,
    val route: JsonElement? = null,
    val excluded: Boolean? = null,
)

@Serializable
internal data class HistoryEventDto(
    val host: String,
    val from: RouteDto?,
    val to: RouteDto,
    val cause: String,
    val moment: String,
    val viewModel: String? = null,
    val action: String? = null,
)

@Serializable
internal data class ErrorOutput(
    val error: ErrorDto,
)

@Serializable
internal data class ErrorDto(
    val code: String,
    val message: String,
)

private fun JsonObject.withExactNumbers() = JsonObject(content = mapValues { it.value.withExactNumbers() })

@OptIn(ExperimentalSerializationApi::class)
private fun JsonElement.withExactNumbers(): JsonElement = when (this) {
    is JsonObject -> withExactNumbers()
    is JsonArray -> JsonArray(content = map { it.withExactNumbers() })
    JsonNull -> JsonNull
    // Only valid JSON literals keep their exact text, so the MCP bridge always sends valid JSON.
    is JsonPrimitive -> if (!isString && isJsonLiteral()) {
        JsonUnquotedLiteral(value = content)
    } else {
        this
    }
}

internal fun KoreObservedRoute.toDto() = RouteDto(
    type = type,
    arguments = arguments.withExactNumbers(),
)

internal fun KoreNavigationEvent.toDto(hostName: String) = HistoryEventDto(
    host = hostName,
    from = from?.toDto(),
    to = to.toDto(),
    cause = cause.name,
    moment = moment.toString(),
    viewModel = viewModel,
    action = action,
)

internal fun KoreDriverScreen.toDto(hostName: String): ScreenDto = when (this) {
    is KoreDriverScreen.Excluded -> ScreenDto(
        host = hostName,
        excluded = true,
    )
    is KoreDriverScreen.Visible -> {
        // A failed getter or a cancelled dependency affects only this host's state.
        if (state is KoreDriverState.Unavailable && !state.readFailure) {
            val error = state.error
            if (error != null && error !is CancellationException) {
                throw error
            }
        }
        ScreenDto(
            host = hostName,
            screen = screen,
            route = route.toDto(),
            description = description,
            stateAvailable = state is KoreDriverState.Encoded,
            state = state.valueOrNull(),
            stateShape = state.shape?.withExactNumbers(),
            intents = intents.map { it.toDto() },
        )
    }
}

private fun KoreDriverState?.valueOrNull(): JsonElement =
    (this as? KoreDriverState.Encoded)?.value?.withExactNumbers() ?: JsonNull

private fun KoreDriverIntent.toDto() = IntentDto(
    type = type,
    description = description,
    inputSchema = inputSchema?.withExactNumbers(),
    navigatesTo = navigatesTo.map { it.fragment.withExactNumbers() },
)

internal fun Throwable.toDriverJson(): JsonObject =
    toolJson.encodeToJsonElement(value = ErrorOutput(error = driverError().toDto())).jsonObject

private fun KoreDriverError.toDto() = ErrorDto(
    code = code.wire,
    message = message,
)

internal suspend fun KoreDriver.describeRoute(route: Any): JsonElement =
    toolJson.encodeToJsonElement(value = observedRoute(route = route)?.toDto())

private suspend fun KoreDriverOrder.toDto(
    driver: KoreDriver,
    onFailure: (Throwable) -> Unit,
): OrderDto {
    if (status == KoreOrderStatus.TimedOut) {
        return OrderDto(status = "timed_out")
    }
    val destination = when (command) {
        is NavCommand.Navigate -> command.route
        is NavCommand.ReplaceAll -> command.route
        else -> null
    }
    return OrderDto(
        viewModel = command?.viewModel,
        action = command?.action,
        kind = command?.let { it::class.simpleName.orEmpty() },
        status = status.name.lowercase(),
        route = destination?.let {
            try {
                driver.describeRoute(route = it)
            } catch (failure: Throwable) {
                currentCoroutineContext().ensureActive()
                onFailure(failure)
                JsonNull
            }
        },
        error = error?.driverError()?.toDto(),
    )
}

internal suspend fun KoreDriverDispatchResult.toDriverJson(driver: KoreDriver): JsonObject {
    val handled = this as? KoreDriverDispatchResult.Handled
    val state = when (this) {
        is KoreDriverDispatchResult.Rejected -> snapshot
        is KoreDriverDispatchResult.Handled -> state
    }
    var dispatchError = error
    val orders = handled?.navigation.orEmpty().map { order ->
        order.toDto(driver = driver) { failure ->
            dispatchError = dispatchError ?: failure.handledError()
        }
    }
    val output = DispatchOutput(
        stateAvailable = state is KoreDriverState.Encoded,
        state = state.valueOrNull(),
        stateShape = state?.shape?.withExactNumbers(),
        effects = handled?.effects.orEmpty().map {
            EffectDto(
                type = it.effect::class.simpleName.orEmpty(),
                content = (it.content as? KoreDriverEffectContent.Encoded)?.value?.withExactNumbers(),
            )
        },
        navigation = orders,
        error = dispatchError?.toDto(),
    )
    return toolJson.encodeToJsonElement(value = output).jsonObject
}

internal suspend fun KoreDriverNavigationResult.toDriverJson(driver: KoreDriver): JsonObject {
    val output = when (val result = outcome) {
        is KoreNavigationResult.Navigated -> NavigationOutput(
            status = "navigated",
            route = try {
                driver.describeRoute(route = result.route)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                JsonNull
            },
        )
        null -> NavigationOutput(
            status = "navigated",
            excluded = true,
        )
        KoreNavigationResult.Applied -> NavigationOutput(status = "navigated")
        KoreNavigationResult.Cancelled -> NavigationOutput(status = "cancelled")
        is KoreNavigationResult.Failed,
        is KoreNavigationResult.InvalidArguments,
        KoreNavigationResult.UnknownLink,
        KoreNavigationResult.UnknownRoute,
        -> {
            val failure = ErrorOutput(error = checkNotNull(value = error).toDto())
            return toolJson.encodeToJsonElement(value = failure).jsonObject
        }
    }
    return toolJson.encodeToJsonElement(value = output).jsonObject
}

@Serializable
internal data class RouteOutput(
    val to: String,
    val direct: Boolean,
    val path: List<StepDto>?,
    val inputSchema: JsonObject? = null,
)

@Serializable
internal data class StepDto(
    val host: String,
    val screen: String,
    val intent: String,
    val to: String,
)

internal suspend fun KoreDriverRoute.toDto(driver: KoreDriver): RouteOutput = RouteOutput(
    to = to,
    direct = direct,
    path = path?.toSteps(driver = driver),
    inputSchema = inputSchema,
)

private suspend fun List<KoreDriverStep>.toSteps(driver: KoreDriver): List<StepDto>? = map {
    StepDto(
        host = driver.driverName(host = it.host) ?: return null,
        screen = it.screen,
        intent = it.intent,
        to = it.to,
    )
}
