package com.keltam.kore.driver

import com.keltam.kore.KoreInternalApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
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

@Serializable
internal class ScreenInput {
    companion object {
        val schema = ToolInputs().schema()
    }
}

@Serializable
internal data class DispatchInput(
    val type: String,
    val json: JsonObject,
    val screen: String,
    val host: String? = null,
) {
    companion object {
        val schema = ToolInputs(
            "type" to intentTypeSchema,
            "json" to jsonSchema,
            "screen" to screenSchema,
            host = true,
        ).schema()
    }
}

@Serializable
internal data class RouteInput(
    val to: String,
    val host: String? = null,
) {
    companion object {
        val schema = ToolInputs(
            "to" to stringSchema,
            host = true,
        ).schema()
    }
}

@Serializable
internal data class NavigateInput(
    val type: String,
    val json: JsonObject,
) {
    companion object {
        private val arguments = buildJsonObject {
            put(
                key = "type",
                value = "object",
            )
            put(
                key = "description",
                value = "Arguments for the destination; kore_route returns its inputSchema.",
            )
        }

        fun schema(routes: Map<String, String?>) =
            ToolInputs("type" to stringSchema, "json" to arguments).schema(routes = routes)
    }
}

@Serializable
internal data class BackInput(
    val host: String? = null,
) {
    companion object {
        val schema = ToolInputs(host = true).schema()
    }
}

@Serializable
internal class HistoryInput {
    companion object {
        val schema = ToolInputs().schema()
    }
}

@Serializable
internal class SpecInput {
    companion object {
        val schema = ToolInputs().schema()
    }
}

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
                inputSchema = ScreenInput.schema,
            ),
        )
    }
    if (dispatch) {
        add(
            element = KoreTool(
                name = "kore_dispatch",
                description = "Dispatch an intent on the host's active screen.",
                inputSchema = DispatchInput.schema,
            ),
        )
    }
    if (screens) {
        add(
            element = KoreTool(
                name = "kore_route",
                description = "Find how to reach a destination: directly with kore_navigate or through intents " +
                    "from the host's active screen.",
                inputSchema = RouteInput.schema,
            ),
        )
    }
    if (navigate.isNotEmpty()) {
        add(
            element = KoreTool(
                name = "kore_navigate",
                description = "Open a destination by serial name and arguments. See type for the list of destinations.",
                inputSchema = NavigateInput.schema(routes = navigate),
            ),
        )
    }
    if (back) {
        add(
            element = KoreTool(
                name = "kore_back",
                description = "Go back on the specified host.",
                inputSchema = BackInput.schema,
            ),
        )
    }
    if (history) {
        add(
            element = KoreTool(
                name = "kore_history",
                description = "Query the most recent navigations in the scope.",
                inputSchema = HistoryInput.schema,
            ),
        )
    }
    if (spec) {
        add(
            element = KoreTool(
                name = "kore_spec",
                description = "Query the app's Kore spec.",
                inputSchema = SpecInput.schema,
            ),
        )
    }
}

internal inline fun <reified T> decodeInput(value: JsonElement): T {
    // Optional fields may be absent, but no tool accepts an explicit null argument.
    if (value is JsonObject && JsonNull in value.values) {
        throw invalidArguments()
    }
    return try {
        toolJson.decodeFromJsonElement<T>(json = value)
    } catch (_: IllegalArgumentException) {
        throw invalidArguments()
    }
}

internal suspend fun KoreDriver.dispatchDescription(arguments: JsonObject): String? {
    val input = try {
        decodeInput<DispatchInput>(value = arguments)
    } catch (_: KoreDriverException) {
        return null
    }
    val key = try {
        host(name = input.host)
    } catch (_: KoreDriverException) {
        return null
    }
    return intentDescription(
        host = key,
        screen = input.screen,
        type = input.type,
    )
}

@OptIn(KoreInternalApi::class)
private suspend fun KoreDriver.screenEntries(): List<ScreenDto> = withContext(context = Dispatchers.Main.immediate) {
    // Resolve every name before reading routes: a host getter can revoke screen access.
    val names = buildMap {
        for (host in navigation.activeHosts()) {
            val name = driverName(host = host) ?: continue
            this[host] = name
        }
    }
    screensFor(hosts = names.keys).map { screen ->
        screen.toDto(hostName = names.getValue(key = screen.host))
    }
}

internal suspend fun KoreDriver.executeTool(
    name: String,
    value: JsonElement,
): JsonElement = when (name) {
    "kore_screen" -> {
        decodeInput<ScreenInput>(value = value)
        toolJson.encodeToJsonElement(value = ScreensOutput(screens = screenEntries()))
    }
    "kore_dispatch" -> {
        val input = decodeInput<DispatchInput>(value = value)
        dispatch(
            type = input.type,
            json = input.json.toString(),
            host = host(name = input.host),
            screen = input.screen,
        ).toDriverJson(driver = this)
    }
    "kore_route" -> {
        val input = decodeInput<RouteInput>(value = value)
        val result = route(
            to = input.to,
            host = host(name = input.host),
        )
        toolJson.encodeToJsonElement(value = result.toDto(driver = this))
    }
    "kore_navigate" -> {
        val input = decodeInput<NavigateInput>(value = value)
        navigate(
            type = input.type,
            json = input.json.toString(),
        ).toDriverJson(driver = this)
    }
    "kore_back" -> {
        val input = decodeInput<BackInput>(value = value)
        back(host = host(name = input.host)).toDriverJson(driver = this)
    }
    "kore_history" -> {
        decodeInput<HistoryInput>(value = value)
        val events = history().first().mapNotNull { event ->
            driverName(host = event.host)?.let { event.toDto(hostName = it) }
        }
        toolJson.encodeToJsonElement(value = events)
    }
    "kore_spec" -> {
        decodeInput<SpecInput>(value = value)
        spec()
    }
    else -> throw unknownTool(name = name)
}

private fun invalidArguments() = KoreDriverException(
    code = KoreDriverErrorCode.InvalidArguments,
    message = "Arguments do not match the tool schema",
)
