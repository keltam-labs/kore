package com.keltam.kore

import com.keltam.kore.spec.KoreSpec
import com.keltam.kore.spec.KoreSpecJson
import com.keltam.kore.spec.ModuleSpec
import com.keltam.kore.spec.encodeKoreSpec
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.MissingFieldException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Decodes an app spec after upgrading any v2 or v3 modules. */
@KoreInternalApi
public fun decodeAppSpec(spec: JsonObject): KoreSpec {
    // A driver without a generated catalog can still expose history and the original empty spec.
    if (spec.isEmpty() || (spec.size == 1 && (spec["modules"] as? JsonArray)?.isEmpty() == true)) {
        return KoreSpec(
            schemaVersion = 4,
            modules = emptyList(),
        )
    }
    val version = spec["schemaVersion"]
    if (version == JsonPrimitive(value = 4)) {
        return KoreSpecJson.decodeFromJsonElement(
            deserializer = KoreSpec.serializer(),
            element = spec,
        )
    }
    require(value = version == JsonPrimitive(value = 2) || version == JsonPrimitive(value = 3)) {
        "Unsupported schemaVersion: $version. Expected 2, 3 or 4."
    }
    return KoreSpec(
        schemaVersion = 4,
        modules = spec.getValue(key = "modules").jsonArray.map {
            it.jsonObject.upgrade(version = version).decodeModule()
        },
    )
}

private fun JsonObject.decodeModule(): ModuleSpec = KoreSpecJson.decodeFromJsonElement(
    deserializer = ModuleSpec.serializer(),
    element = this,
)

/** Extracts the raw fragment so sparse legacy specs can also be upgraded losslessly. */
internal fun normalizeKoreSpecModule(json: String): JsonObject =
    KoreSpecJson.parseToJsonElement(string = json).jsonObject.normalizedModule()

private fun JsonObject.normalizedModule(): JsonObject {
    val version = this["schemaVersion"]
    // The v2 and v3 generators stored only the module in moduleSpecs, without a version.
    val module = if (version == null) {
        this
    } else {
        this
            .getValue(key = "modules")
            .jsonArray
            .single()
            .jsonObject
    }
    return module.upgrade(version = version)
}

private fun JsonObject.upgrade(version: JsonElement?): JsonObject = when (version) {
    null, JsonPrimitive(value = 2) -> upgradeV2Client().removeActionDescriptions()
    JsonPrimitive(value = 3) -> removeActionDescriptions()
    JsonPrimitive(value = 4) -> this
    else -> throw IllegalArgumentException("Unsupported schemaVersion: $version. Expected 2, 3 or 4.")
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

/** Upgrades and decodes transitive module specs in module ID order. */
@KoreInternalApi
public fun normalizedKoreSpec(moduleSpecs: Map<String, String>): KoreSpec = KoreSpec(
    schemaVersion = 4,
    modules = moduleSpecs.entries.sortedBy { it.key }.map { (_, json) ->
        normalizeKoreSpecModule(json = json).decodeModule()
    },
)

/** Assembles the app's v4 spec from transitive fragments. */
@KoreInternalApi
@OptIn(ExperimentalSerializationApi::class)
public fun assembleKoreSpec(moduleSpecs: Map<String, String>): String = try {
    encodeKoreSpec(spec = normalizedKoreSpec(moduleSpecs = moduleSpecs))
} catch (error: MissingFieldException) {
    // Only legacy assemblies may contain sparse fragments. Never relax v4 decoding on its own.
    val fragments = moduleSpecs.entries.sortedBy { it.key }.map {
        KoreSpecJson
            .parseToJsonElement(string = it.value)
            .jsonObject
    }
    if (fragments.all { it["schemaVersion"] == JsonPrimitive(value = 4) }) {
        throw error
    }
    buildJsonObject {
        put(
            key = "schemaVersion",
            value = 4,
        )
        putJsonArray(key = "modules") {
            fragments.forEach { add(element = it.normalizedModule()) }
        }
    }.toString()
}
