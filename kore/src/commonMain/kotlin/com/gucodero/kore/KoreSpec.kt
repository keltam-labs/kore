package com.gucodero.kore

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Lee un fragmento de módulo y normaliza el nombre del cliente del spec v2. */
@KoreInternalApi
public fun normalizeKoreSpecModule(json: String): JsonObject {
    val module = Json.parseToJsonElement(json).jsonObject
    val apis = module["apis"] as? JsonArray ?: return module
    if (apis.none { "ktorfit" in it.jsonObject }) return module
    return JsonObject(module + ("apis" to JsonArray(apis.map { element ->
        val api = element.jsonObject
        val client = api["client"] ?: api["ktorfit"]
        if (client == null) api else JsonObject((api - "ktorfit") + ("client" to client))
    })))
}

/** Arma el spec v3 de la app a partir de los fragmentos transitivos. */
@KoreInternalApi
public fun assembleKoreSpec(moduleSpecs: Map<String, String>): String = buildJsonObject {
    put("schemaVersion", 3)
    putJsonArray("modules") {
        moduleSpecs.entries.sortedBy { it.key }.forEach { add(normalizeKoreSpecModule(it.value)) }
    }
}.toString()
