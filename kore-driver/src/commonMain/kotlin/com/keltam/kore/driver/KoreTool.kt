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

private val stringSchema = buildJsonObject { put("type", "string") }
private val intentTypeSchema = buildJsonObject {
    put("type", "string")
    put("description", "Uno de los intents que kore_screen devuelve para el host.")
}
private val screenSchema = buildJsonObject {
    put("type", "string")
    put("description", "El identificador screen que kore_screen devuelve para el host.")
}
private val jsonSchema = buildJsonObject { put("type", "object") }

private fun typeSchema(routes: Map<String, String?>) = buildJsonObject {
    put("type", "string")
    val types = routes.keys.sorted()
    put("enum", JsonArray(types.map { JsonPrimitive(it) }))
    put(
        "description",
        types.joinToString("\n") { type ->
            routes[type]?.let { "$type: " + it.lines().joinToString(" ") } ?: type
        },
    )
}

private class ToolInputs(
    vararg fields: Pair<String, JsonObject>,
    val host: Boolean = false,
) {
    val required = fields.toMap()

    fun schema(routes: Map<String, String?> = emptyMap()): JsonObject = buildJsonObject {
        put("\$schema", "https://json-schema.org/draft/2020-12/schema")
        put("type", "object")
        put(
            "properties",
            buildJsonObject {
                required.forEach { (key, value) ->
                    put(key, if (key == "type" && routes.isNotEmpty()) typeSchema(routes) else value)
                }
                if (host) {
                    put("host", stringSchema)
                }
            },
        )
        put("required", JsonArray(required.keys.map { JsonPrimitive(it) }))
        put("additionalProperties", false)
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

private fun unknownTool(name: String) = KoreDriverException("unknown_tool", "La herramienta «$name» no existe")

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
            KoreTool(
                "kore_screen",
                "Consulta las pantallas activas, sus descripciones, intents y destinos.",
                noInputs.schema(),
            ),
        )
    }
    if (dispatch) {
        add(
            KoreTool(
                "kore_dispatch",
                "Ejecuta un intent de la pantalla activa del host.",
                dispatchInputs.schema(),
            ),
        )
    }
    if (navigate.isNotEmpty()) {
        add(
            KoreTool(
                "kore_navigate",
                "Abre un destino por nombre serial y argumentos. Consulta los destinos en type.",
                navigateInputs.schema(navigate),
            ),
        )
    }
    if (back) {
        add(KoreTool("kore_back", "Retrocede en el host indicado.", backInputs.schema()))
    }
    if (history) {
        add(KoreTool("kore_history", "Consulta las últimas navegaciones del ámbito.", noInputs.schema()))
    }
    if (spec) {
        add(KoreTool("kore_spec", "Consulta el Kore spec de la app.", noInputs.schema()))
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
        else -> throw unknownTool(name)
    }
    val arguments = value as? JsonObject ?: throw invalidArguments()
    val required = inputs.required.keys
    if (!arguments.keys.containsAll(required) ||
        arguments.keys.any { it !in required && !(inputs.host && it == "host") }
    ) {
        throw invalidArguments()
    }
    val type = if ("type" in required) arguments.string("type") ?: throw invalidArguments() else ""
    val json = if ("json" in required) arguments.obj("json")?.toString() ?: throw invalidArguments() else "{}"
    val screen = if ("screen" in required) arguments.string("screen") ?: throw invalidArguments() else ""
    val host = if ("host" in arguments) arguments.string("host") ?: throw invalidArguments() else null
    return ToolArguments(type, json, screen, host)
}

internal suspend fun KoreDriver.executeTool(
    name: String,
    value: JsonElement,
): JsonElement {
    val (type, json, screen, hostName) = toolArguments(name, value)
    return when (name) {
        "kore_screen" -> screens()
        "kore_dispatch" -> dispatch(type, json, host(hostName), screen).toDriverJson(this)
        "kore_navigate" -> navigate(type, json).toDriverJson(this)
        "kore_back" -> back(host(hostName)).toDriverJson(this)
        "kore_history" -> JsonArray(
            history().value.mapNotNull { event ->
                val host = driverName(event.host) ?: return@mapNotNull null
                buildJsonObject {
                    put("host", host)
                    put("from", event.from?.toDriverJson() ?: JsonNull)
                    put("to", event.to.toDriverJson())
                    put("cause", event.cause.name)
                    put("moment", event.moment.toString())
                    event.viewModel?.let { put("viewModel", it) }
                    event.action?.let { put("action", it) }
                }
            },
        )
        "kore_spec" -> spec()
        else -> throw unknownTool(name)
    }
}

private fun invalidArguments() =
    KoreDriverException("invalid_arguments", "Los argumentos no coinciden con el esquema de la herramienta")

internal fun KoreObservedRoute.toDriverJson(): JsonObject = buildJsonObject {
    put("type", type)
    put("arguments", arguments)
}

internal fun Throwable.toDriverJson(): JsonObject = buildJsonObject {
    put("error", details())
}

private fun Throwable.details(): JsonObject = buildJsonObject {
    put("code", driverCode())
    put("message", message.orEmpty())
}

private suspend fun KoreDriverDispatchResult.toDriverJson(driver: KoreDriver): JsonObject {
    val orders = navigation.map { order ->
        if (order.status == KoreOrderStatus.TimedOut) {
            return@map buildJsonObject { put("status", "timed_out") }
        }
        val command = order.command
        val route = when (command) {
            is NavCommand.Navigate -> command.route
            is NavCommand.ReplaceAll -> command.route
            else -> null
        }
        buildJsonObject {
            if (command != null) {
                put("viewModel", command.viewModel)
                put("action", command.action)
                put("kind", command::class.simpleName.orEmpty())
            }
            put("status", order.status.name.lowercase())
            route?.let { put("route", driver.describeRoute(it)) }
            order.error?.let { put("error", it.details()) }
        }
    }
    return buildJsonObject {
        put("stateAvailable", stateAvailable)
        put("state", state ?: JsonNull)
        stateShape?.let { put("stateShape", it) }
        put(
            "effects",
            JsonArray(
                effects.map { effect ->
                    buildJsonObject { put("type", effect::class.simpleName.orEmpty()) }
                },
            ),
        )
        put("navigation", JsonArray(orders))
        error?.let { put("error", it.details()) }
    }
}

private suspend fun KoreDriverNavigationResult.toDriverJson(driver: KoreDriver): JsonObject =
    when (val result = outcome) {
        is KoreNavigationResult.Navigated -> buildJsonObject {
            put("status", "navigated")
            val route = try {
                driver.describeRoute(result.route)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                JsonNull
            }
            put("route", route)
        }
        null -> buildJsonObject {
            put("status", "navigated")
            put("excluded", true)
        }
        KoreNavigationResult.Applied -> buildJsonObject { put("status", "navigated") }
        KoreNavigationResult.Cancelled -> buildJsonObject { put("status", "cancelled") }
        is KoreNavigationResult.Failed -> result.error.toDriverJson()
        is KoreNavigationResult.InvalidArguments -> {
            val code = if (result.violations.any { it.rule == "json" }) "decoding" else "validation"
            KoreDriverException(code, result.violations.joinToString { "${it.field}: ${it.message}" }).toDriverJson()
        }
        KoreNavigationResult.UnknownLink, KoreNavigationResult.UnknownRoute ->
            KoreDriverException("unknown_route", "La ruta solicitada no está registrada").toDriverJson()
    }
