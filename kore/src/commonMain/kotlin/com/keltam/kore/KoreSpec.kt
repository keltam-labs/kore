package com.keltam.kore

import com.keltam.kore.spec.KoreSpec
import com.keltam.kore.spec.KoreSpecJson
import com.keltam.kore.spec.ModuleSpec
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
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
public fun decodeAppSpec(spec: JsonObject): KoreSpec = KoreSpec(
    schemaVersion = 4,
    modules = spec.driverModules().map { module ->
        val serializer = ModuleSpec.serializer()
        KoreSpecJson.decodeFromJsonElement(
            deserializer = serializer,
            element = module.compatibleFields(descriptor = serializer.descriptor),
        )
    },
)

// Un campo que cambió de tipo se trata como ausente solo en la lectura del driver.
// Los mapas abiertos de JSON Schema y el documento que expone kore_spec quedan intactos.
private fun JsonObject.compatibleFields(descriptor: SerialDescriptor): JsonObject = buildJsonObject {
    this@compatibleFields.forEach { (key, value) ->
        val index = descriptor.getElementIndex(name = key)
        if (index < 0) {
            return@forEach
        }
        val child = descriptor.getElementDescriptor(index = index)
        val compatible = value.compatibleValue(descriptor = child) ?: return@forEach
        put(
            key = key,
            element = compatible,
        )
    }
}

private fun JsonElement.compatibleValue(descriptor: SerialDescriptor): JsonElement? {
    if (this == JsonNull) {
        return takeIf { descriptor.isNullable }
    }
    return when (descriptor.kind) {
        StructureKind.CLASS -> (this as? JsonObject)?.compatibleFields(descriptor = descriptor)
        StructureKind.LIST -> (this as? JsonArray)?.let { items ->
            val child = descriptor.getElementDescriptor(index = 0)
            JsonArray(content = items.mapNotNull { it.compatibleValue(descriptor = child) })
        }
        StructureKind.MAP -> this as? JsonObject
        PrimitiveKind.STRING, SerialKind.ENUM -> (this as? JsonPrimitive)?.takeIf { it.isString }
        PrimitiveKind.BOOLEAN -> takeIf { it == JsonPrimitive(value = true) || it == JsonPrimitive(value = false) }
        else -> this
    }
}

private fun JsonObject.driverModules(): List<JsonObject> {
    val version = this["schemaVersion"]
    // Los generadores v2 y v3 también guardaban el módulo suelto, sin versión.
    val modules = when {
        isEmpty() -> emptyList()
        version == null && "modules" !in this -> listOf(element = this)
        else -> (this["modules"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
    }
    return when (version) {
        null, JsonPrimitive(value = 2) -> modules.map { it.upgradeV2Client().removeActionDescriptions() }
        JsonPrimitive(value = 3) -> modules.map { it.removeActionDescriptions() }
        else -> modules
    }
}

/** Extracts the module from a spec and upgrades earlier formats to v4. */
@KoreInternalApi
public fun normalizeKoreSpecModule(json: String): JsonObject {
    val spec = Json.parseToJsonElement(string = json).jsonObject

    fun module(): JsonObject = spec
        .getValue(key = "modules")
        .jsonArray
        .single()
        .jsonObject
    return when (val version = spec["schemaVersion"]) {
        // The v2 and v3 generators stored only the module in moduleSpecs, without a version.
        null -> spec.upgradeV2Client().removeActionDescriptions()
        JsonPrimitive(value = 2) -> module().upgradeV2Client().removeActionDescriptions()
        JsonPrimitive(value = 3) -> module().removeActionDescriptions()
        JsonPrimitive(value = 4) -> module()
        else -> throw IllegalArgumentException("Unsupported schemaVersion: $version. Expected 2, 3 or 4.")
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

/** Assembles the app's v4 spec from transitive fragments. */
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
