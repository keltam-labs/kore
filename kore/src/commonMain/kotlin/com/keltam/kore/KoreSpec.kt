package com.keltam.kore

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Extrae el módulo de un spec y migra los formatos anteriores a v4. */
@KoreInternalApi
public fun normalizeKoreSpecModule(json: String): JsonObject {
    val spec = Json.parseToJsonElement(string = json).jsonObject

    fun module(): JsonObject = spec
        .getValue(key = "modules")
        .jsonArray
        .single()
        .jsonObject
    return when (val version = spec["schemaVersion"]) {
        // Los generadores v2 y v3 guardaban solo el módulo en moduleSpecs, sin la versión.
        null -> spec.upgradeV2Client().removeActionDescriptions()
        JsonPrimitive(value = 2) -> module().upgradeV2Client().removeActionDescriptions()
        JsonPrimitive(value = 3) -> module().removeActionDescriptions()
        JsonPrimitive(value = 4) -> module()
        else -> throw IllegalArgumentException("schemaVersion no compatible: $version. Se admite 2, 3 o 4.")
    }
}

private fun JsonObject.upgradeV2Client(): JsonObject = mapObjects(key = "apis") { api ->
    val legacy = api["ktorfit"]
    if (legacy == null) api else JsonObject(content = (api - "ktorfit") + ("client" to (api["client"] ?: legacy)))
}

private fun JsonObject.removeActionDescriptions(): JsonObject = mapObjects(key = "viewModels") { model ->
    model.mapObjects(key = "intents") { intent ->
        val action = intent["action"] as? JsonObject
        if (action == null || "description" !in action) {
            intent
        } else {
            JsonObject(content = intent + ("action" to JsonObject(content = action - "description")))
        }
    }
}

private fun JsonObject.mapObjects(
    key: String,
    transform: (JsonObject) -> JsonObject,
): JsonObject {
    val items = this[key] as? JsonArray ?: return this
    val updated = items.map { if (it is JsonObject) transform(it) else it }
    return if (updated == items) this else JsonObject(content = this + (key to JsonArray(content = updated)))
}

/** Arma el spec v4 de la app a partir de los fragmentos transitivos. */
@KoreInternalApi
public fun assembleKoreSpec(moduleSpecs: Map<String, String>): String = buildJsonObject {
    put(
        key = "schemaVersion",
        value = 4,
    )
    putJsonArray(key = "modules") {
        moduleSpecs.entries.sortedBy { it.key }.forEach { add(element = normalizeKoreSpecModule(json = it.value)) }
    }
}.toString()
