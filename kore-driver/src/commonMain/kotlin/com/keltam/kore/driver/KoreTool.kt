package com.keltam.kore.driver

import com.keltam.kore.navigation.KoreNavigationResult
import com.keltam.kore.navigation.KoreObservedRoute
import com.keltam.kore.navigation.NavCommand
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Name, description and JSON Schema contract of a driver tool. */
@Serializable
public data class KoreTool(
    public val name: String,
    public val description: String,
    public val inputSchema: JsonObject,
)

private val stringSchema = buildJsonObject {
    put(
        key = "type",
        value = "string",
    )
}
private val intentTypeSchema = buildJsonObject {
    put(
        key = "type",
        value = "string",
    )
    put(
        key = "description",
        value = "One of the intents returned by kore_screen for the host.",
    )
}
private val screenSchema = buildJsonObject {
    put(
        key = "type",
        value = "string",
    )
    put(
        key = "description",
        value = "The screen ID returned by kore_screen for the host.",
    )
}
private val jsonSchema = buildJsonObject {
    put(
        key = "type",
        value = "object",
    )
}

private fun typeSchema(routes: Map<String, String?>) = buildJsonObject {
    put(
        key = "type",
        value = "string",
    )
    val types = routes.keys.sorted()
    put(
        key = "enum",
        element = JsonArray(content = types.map { JsonPrimitive(value = it) }),
    )
    put(
        key = "description",
        value = types.joinToString(separator = "\n") { type ->
            routes[type]?.let { "$type: " + it.lines().joinToString(separator = " ") } ?: type
        },
    )
}

private class ToolInputs(
    vararg fields: Pair<String, JsonObject>,
    val host: Boolean = false,
) {
    val required = fields.toMap()

    fun schema(routes: Map<String, String?> = emptyMap()): JsonObject = buildJsonObject {
        put(
            key = "\$schema",
            value = "https://json-schema.org/draft/2020-12/schema",
        )
        put(
            key = "type",
            value = "object",
        )
        put(
            key = "properties",
            element = buildJsonObject {
                required.forEach { (key, value) ->
                    put(
                        key = key,
                        element = if (key == "type" && routes.isNotEmpty()) {
                            typeSchema(routes = routes)
                        } else {
                            value
                        },
                    )
                }
                if (host) {
                    put(
                        key = "host",
                        element = stringSchema,
                    )
                }
            },
        )
        put(
            key = "required",
            element = JsonArray(content = required.keys.map { JsonPrimitive(value = it) }),
        )
        put(
            key = "additionalProperties",
            value = false,
        )
    }
}

private val noInputs = ToolInputs()
private val dispatchInputs =
    ToolInputs(
        "type" to intentTypeSchema,
        "json" to jsonSchema,
        "screen" to screenSchema,
        host = true,
    )
private val navigateInputs = ToolInputs("type" to stringSchema, "json" to jsonSchema)
private val backInputs = ToolInputs(host = true)

private fun unknownTool(name: String) = KoreDriverException(
    code = KoreDriverErrorCode.UnknownTool,
    message = "Tool '$name' does not exist",
)

internal fun driverTools(
    screens: Boolean,
    dispatch: Boolean,
    navigate: Map<String, String?>,
    back: Boolean,
    history: Boolean,
    spec: Boolean,
): List<KoreTool> = buildList {
    if (screens) {
        add(
            element = KoreTool(
                name = "kore_screen",
                description = "Query active screens, their descriptions, intents and destinations.",
                inputSchema = noInputs.schema(),
            ),
        )
    }
    if (dispatch) {
        add(
            element = KoreTool(
                name = "kore_dispatch",
                description = "Dispatch an intent on the host's active screen.",
                inputSchema = dispatchInputs.schema(),
            ),
        )
    }
    if (navigate.isNotEmpty()) {
        add(
            element = KoreTool(
                name = "kore_navigate",
                description = "Open a destination by serial name and arguments. See type for the list of destinations.",
                inputSchema = navigateInputs.schema(routes = navigate),
            ),
        )
    }
    if (back) {
        add(
            element = KoreTool(
                name = "kore_back",
                description = "Go back on the specified host.",
                inputSchema = backInputs.schema(),
            ),
        )
    }
    if (history) {
        add(
            element = KoreTool(
                name = "kore_history",
                description = "Query the most recent navigations in the scope.",
                inputSchema = noInputs.schema(),
            ),
        )
    }
    if (spec) {
        add(
            element = KoreTool(
                name = "kore_spec",
                description = "Query the app's Kore spec.",
                inputSchema = noInputs.schema(),
            ),
        )
    }
}

internal data class ToolArguments(
    val type: String,
    val json: String,
    val screen: String,
    val host: String?,
)

internal fun toolArguments(
    name: String,
    value: JsonElement,
): ToolArguments {
    val inputs = when (name) {
        "kore_screen", "kore_history", "kore_spec" -> noInputs
        "kore_dispatch" -> dispatchInputs
        "kore_navigate" -> navigateInputs
        "kore_back" -> backInputs
        else -> throw unknownTool(name = name)
    }
    val arguments = value as? JsonObject ?: throw invalidArguments()
    val required = inputs.required.keys
    if (!arguments.keys.containsAll(elements = required) ||
        arguments.keys.any { it !in required && !(inputs.host && it == "host") }
    ) {
        throw invalidArguments()
    }
    val type = if ("type" in required) arguments.string(key = "type") ?: throw invalidArguments() else ""
    val json = if ("json" in required) arguments.obj(key = "json")?.toString() ?: throw invalidArguments() else "{}"
    val screen = if ("screen" in required) arguments.string(key = "screen") ?: throw invalidArguments() else ""
    val host = if ("host" in arguments) arguments.string(key = "host") ?: throw invalidArguments() else null
    return ToolArguments(
        type = type,
        json = json,
        screen = screen,
        host = host,
    )
}

internal suspend fun KoreDriver.executeTool(
    name: String,
    value: JsonElement,
): JsonElement {
    val (type, json, screen, hostName) = toolArguments(
        name = name,
        value = value,
    )
    return when (name) {
        "kore_screen" -> {
            val entries = screens(omitReadErrors = true)
            buildJsonObject {
                put(
                    key = "screens",
                    element = JsonArray(content = entries.map { it.toDriverJson() }),
                )
            }
        }
        "kore_dispatch" -> dispatch(
            type = type,
            json = json,
            host = host(name = hostName),
            screen = screen,
        ).toDriverJson(driver = this)
        "kore_navigate" -> navigate(
            type = type,
            json = json,
        ).toDriverJson(driver = this)
        "kore_back" -> back(host = host(name = hostName)).toDriverJson(driver = this)
        "kore_history" -> JsonArray(
            content = history().first().mapNotNull { event ->
                val host = driverName(host = event.host) ?: return@mapNotNull null
                buildJsonObject {
                    put(
                        key = "host",
                        value = host,
                    )
                    put(
                        key = "from",
                        element = event.from?.toDriverJson() ?: JsonNull,
                    )
                    put(
                        key = "to",
                        element = event.to.toDriverJson(),
                    )
                    put(
                        key = "cause",
                        value = event.cause.name,
                    )
                    put(
                        key = "moment",
                        value = event.moment.toString(),
                    )
                    event.viewModel?.let {
                        put(
                            key = "viewModel",
                            value = it,
                        )
                    }
                    event.action?.let {
                        put(
                            key = "action",
                            value = it,
                        )
                    }
                }
            },
        )
        "kore_spec" -> spec()
        else -> throw unknownTool(name = name)
    }
}

private fun invalidArguments() = KoreDriverException(
    code = KoreDriverErrorCode.InvalidArguments,
    message = "Arguments do not match the tool schema",
)

internal fun KoreObservedRoute.toDriverJson(): JsonObject = buildJsonObject {
    put(
        key = "type",
        value = type,
    )
    put(
        key = "arguments",
        element = arguments,
    )
}

private fun KoreDriverScreen.toDriverJson(): JsonObject = buildJsonObject {
    put(
        key = "host",
        value = hostName,
    )
    when (this@toDriverJson) {
        is KoreDriverScreen.Excluded -> put(
            key = "excluded",
            value = true,
        )
        is KoreDriverScreen.Visible -> {
            put(
                key = "screen",
                value = screen,
            )
            put(
                key = "route",
                element = route.toDriverJson(),
            )
            description?.let {
                put(
                    key = "description",
                    value = it,
                )
            }
            // Una dependencia cancelada solo afecta al estado de este host.
            (state as? KoreDriverState.Unavailable)?.error?.let { error ->
                if (error !is CancellationException) {
                    throw error
                }
            }
            putState(state = state)
            put(
                key = "intents",
                element = JsonArray(content = intents.map { it.toDriverJson() }),
            )
        }
    }
}

private fun KoreDriverIntent.toDriverJson(): JsonObject = buildJsonObject {
    put(
        key = "type",
        value = type,
    )
    description?.let {
        put(
            key = "description",
            value = it,
        )
    }
    inputSchema?.let {
        put(
            key = "inputSchema",
            element = it,
        )
    }
    put(
        key = "navigatesTo",
        element = JsonArray(content = navigatesTo.map { it.fragment }),
    )
}

private fun JsonObjectBuilder.putState(state: KoreDriverState?) {
    put(
        key = "stateAvailable",
        value = state is KoreDriverState.Encoded,
    )
    put(
        key = "state",
        element = (state as? KoreDriverState.Encoded)?.value ?: JsonNull,
    )
    state?.shape?.let {
        put(
            key = "stateShape",
            element = it,
        )
    }
}

internal fun Throwable.toDriverJson(): JsonObject = buildJsonObject {
    put(
        key = "error",
        element = driverError().details(),
    )
}

private fun KoreDriverError.details(): JsonObject = buildJsonObject {
    put(
        key = "code",
        value = code.wire,
    )
    put(
        key = "message",
        value = message,
    )
}

internal suspend fun KoreDriverDispatchResult.toDriverJson(driver: KoreDriver): JsonObject {
    val handled = this as? KoreDriverDispatchResult.Handled
    val state = when (val result = this) {
        is KoreDriverDispatchResult.Rejected -> result.snapshot
        is KoreDriverDispatchResult.Handled -> result.state
    }
    var dispatchError = error
    val orders = handled?.navigation.orEmpty().map { order ->
        if (order.status == KoreOrderStatus.TimedOut) {
            return@map buildJsonObject {
                put(
                    key = "status",
                    value = "timed_out",
                )
            }
        }
        val command = order.command
        val route = when (command) {
            is NavCommand.Navigate -> command.route
            is NavCommand.ReplaceAll -> command.route
            else -> null
        }
        buildJsonObject {
            if (command != null) {
                put(
                    key = "viewModel",
                    value = command.viewModel,
                )
                put(
                    key = "action",
                    value = command.action,
                )
                put(
                    key = "kind",
                    value = command::class.simpleName.orEmpty(),
                )
            }
            put(
                key = "status",
                value = order.status.name.lowercase(),
            )
            route?.let {
                put(
                    key = "route",
                    element = try {
                        driver.describeRoute(route = it)
                    } catch (failure: Throwable) {
                        currentCoroutineContext().ensureActive()
                        dispatchError = dispatchError ?: failure.handledError()
                        JsonNull
                    },
                )
            }
            order.error?.let {
                put(
                    key = "error",
                    element = it.driverError().details(),
                )
            }
        }
    }
    return buildJsonObject {
        putState(state = state)
        put(
            key = "effects",
            element = JsonArray(
                content = handled?.effects.orEmpty().map { effect ->
                    buildJsonObject {
                        put(
                            key = "type",
                            value = effect::class.simpleName.orEmpty(),
                        )
                    }
                },
            ),
        )
        put(
            key = "navigation",
            element = JsonArray(content = orders),
        )
        dispatchError?.let {
            put(
                key = "error",
                element = it.details(),
            )
        }
    }
}

private suspend fun KoreDriverNavigationResult.toDriverJson(driver: KoreDriver): JsonObject =
    when (val result = outcome) {
        is KoreNavigationResult.Navigated -> buildJsonObject {
            put(
                key = "status",
                value = "navigated",
            )
            val route = try {
                driver.describeRoute(route = result.route)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                JsonNull
            }
            put(
                key = "route",
                element = route,
            )
        }
        null -> buildJsonObject {
            put(
                key = "status",
                value = "navigated",
            )
            put(
                key = "excluded",
                value = true,
            )
        }
        KoreNavigationResult.Applied -> buildJsonObject {
            put(
                key = "status",
                value = "navigated",
            )
        }
        KoreNavigationResult.Cancelled -> buildJsonObject {
            put(
                key = "status",
                value = "cancelled",
            )
        }
        is KoreNavigationResult.Failed,
        is KoreNavigationResult.InvalidArguments,
        KoreNavigationResult.UnknownLink,
        KoreNavigationResult.UnknownRoute,
        -> buildJsonObject {
            put(
                key = "error",
                element = checkNotNull(value = error).details(),
            )
        }
    }
