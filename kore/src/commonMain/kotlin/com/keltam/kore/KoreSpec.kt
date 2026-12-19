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
    val spec = Json.parseToJsonElement(json).jsonObject

    fun module(): JsonObject = spec
        .getValue("modules")
        .jsonArray
        .single()
        .jsonObject
    return when (val version = spec["schemaVersion"]) {
        // Los generadores v2 y v3 guardaban solo el módulo en moduleSpecs, sin la versión.
        null -> spec.upgradeV2Client().removeActionDescriptions()
        JsonPrimitive(2) -> module().upgradeV2Client().removeActionDescriptions()
        JsonPrimitive(3) -> module().removeActionDescriptions()
        JsonPrimitive(4) -> module()
        else -> throw IllegalArgumentException("schemaVersion no compatible: $version. Se admite 2, 3 o 4.")
    }
}

private fun JsonObject.upgradeV2Client(): JsonObject = mapObjects("apis") { api ->
    val legacy = api["ktorfit"]
    if (legacy == null) api else JsonObject((api - "ktorfit") + ("client" to (api["client"] ?: legacy)))
}

private fun JsonObject.removeActionDescriptions(): JsonObject = mapObjects("viewModels") { model ->
    model.mapObjects("intents") { intent ->
        val action = intent["action"] as? JsonObject
        if (action == null || "description" !in action) {
            intent
        } else {
            JsonObject(intent + ("action" to JsonObject(action - "description")))
        }
    }
}

private fun JsonObject.mapObjects(
    key: String,
    transform: (JsonObject) -> JsonObject,
): JsonObject {
    val items = this[key] as? JsonArray ?: return this
    val updated = items.map { if (it is JsonObject) transform(it) else it }
    return if (updated == items) this else JsonObject(this + (key to JsonArray(updated)))
}

/** Arma el spec v4 de la app a partir de los fragmentos transitivos. */
@KoreInternalApi
public fun assembleKoreSpec(moduleSpecs: Map<String, String>): String = buildJsonObject {
    put("schemaVersion", 4)
    putJsonArray("modules") {
        moduleSpecs.entries.sortedBy { it.key }.forEach { add(normalizeKoreSpecModule(it.value)) }
    }
}.toString()
