package com.keltam.kore.driver

import com.keltam.kore.navigation.KoreNavigationResult
import com.keltam.kore.navigation.KoreObservedRoute
import com.keltam.kore.navigation.NavCommand
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Nombre, descripción y contrato JSON Schema de una herramienta del driver. */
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
        value = "Uno de los intents que kore_screen devuelve para el host.",
    )
}
private val screenSchema = buildJsonObject {
    put(
        key = "type",
        value = "string",
    )
    put(
        key = "description",
        value = "El identificador screen que kore_screen devuelve para el host.",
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
    code = DriverErrorCode.UnknownTool.wire,
    message = "La herramienta «$name» no existe",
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
                description = "Consulta las pantallas activas, sus descripciones, intents y destinos.",
                inputSchema = noInputs.schema(),
            ),
        )
    }
    if (dispatch) {
        add(
            element = KoreTool(
                name = "kore_dispatch",
                description = "Ejecuta un intent de la pantalla activa del host.",
                inputSchema = dispatchInputs.schema(),
            ),
        )
    }
    if (navigate.isNotEmpty()) {
        add(
            element = KoreTool(
                name = "kore_navigate",
                description = "Abre un destino por nombre serial y argumentos. Consulta los destinos en type.",
                inputSchema = navigateInputs.schema(routes = navigate),
            ),
        )
    }
    if (back) {
        add(
            element = KoreTool(
                name = "kore_back",
                description = "Retrocede en el host indicado.",
                inputSchema = backInputs.schema(),
            ),
        )
    }
    if (history) {
        add(
            element = KoreTool(
                name = "kore_history",
                description = "Consulta las últimas navegaciones del ámbito.",
                inputSchema = noInputs.schema(),
            ),
        )
    }
    if (spec) {
        add(
            element = KoreTool(
                name = "kore_spec",
                description = "Consulta el Kore spec de la app.",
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
        "kore_screen" -> screens()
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
            content = history().value.mapNotNull { event ->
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
    code = DriverErrorCode.InvalidArguments.wire,
    message = "Los argumentos no coinciden con el esquema de la herramienta",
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

internal fun Throwable.toDriverJson(): JsonObject = buildJsonObject {
    put(
        key = "error",
        element = details(),
    )
}

private fun Throwable.details(): JsonObject = buildJsonObject {
    put(
        key = "code",
        value = driverCode(),
    )
    put(
        key = "message",
        value = message.orEmpty(),
    )
}

private suspend fun KoreDriverDispatchResult.toDriverJson(driver: KoreDriver): JsonObject {
    val orders = navigation.map { order ->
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
                    element = driver.describeRoute(route = it),
                )
            }
            order.error?.let {
                put(
                    key = "error",
                    element = it.details(),
                )
            }
        }
    }
    return buildJsonObject {
        put(
            key = "stateAvailable",
            value = stateAvailable,
        )
        put(
            key = "state",
            element = state ?: JsonNull,
        )
        stateShape?.let {
            put(
                key = "stateShape",
                element = it,
            )
        }
        put(
            key = "effects",
            element = JsonArray(
                content = effects.map { effect ->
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
        error?.let {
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
        is KoreNavigationResult.Failed -> result.error.toDriverJson()
        is KoreNavigationResult.InvalidArguments -> {
            val code = if (result.violations.any { it.rule == "json" }) {
                DriverErrorCode.Decoding.wire
            } else {
                DriverErrorCode.Validation.wire
            }
            KoreDriverException(
                code = code,
                message = result.violations.joinToString { "${it.field}: ${it.message}" },
            ).toDriverJson()
        }
        KoreNavigationResult.UnknownLink, KoreNavigationResult.UnknownRoute ->
            KoreDriverException(
                code = DriverErrorCode.UnknownRoute.wire,
                message = "La ruta solicitada no está registrada",
            ).toDriverJson()
    }
