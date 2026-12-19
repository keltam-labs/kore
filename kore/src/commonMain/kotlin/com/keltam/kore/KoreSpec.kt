package com.keltam.kore

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Normaliza el cliente del spec v2 y retira las descripciones antiguas de las acciones. */
@KoreInternalApi
public fun normalizeKoreSpecModule(json: String): JsonObject {
    val module = Json.parseToJsonElement(json).jsonObject
    return module.mapObjects("apis") { api ->
        val legacy = api["ktorfit"]
        if (legacy == null) api else JsonObject((api - "ktorfit") + ("client" to (api["client"] ?: legacy)))
    }.mapObjects("viewModels") { model ->
        model.mapObjects("intents") { intent ->
            val action = intent["action"] as? JsonObject
            if (action == null || "description" !in action) intent
            else JsonObject(intent + ("action" to JsonObject(action - "description")))
        }
    }
}

private fun JsonObject.mapObjects(key: String, transform: (JsonObject) -> JsonObject): JsonObject {
    val items = this[key] as? JsonArray ?: return this
    val updated = items.map { if (it is JsonObject) transform(it) else it }
    return if (updated == items) this else JsonObject(this + (key to JsonArray(updated)))
}

/** Arma el spec v3 de la app a partir de los fragmentos transitivos. */
@KoreInternalApi
public fun assembleKoreSpec(moduleSpecs: Map<String, String>): String = buildJsonObject {
    put("schemaVersion", 3)
    putJsonArray("modules") {
        moduleSpecs.entries.sortedBy { it.key }.forEach { add(normalizeKoreSpecModule(it.value)) }
    }
}.toString()
