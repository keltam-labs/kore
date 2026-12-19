package com.keltam.kore.compiler

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal fun modules(json: String): List<JsonObject> {
    val document = Json.parseToJsonElement(json).jsonObject
    val schema = Json.parseToJsonElement(File(System.getProperty("kore.spec.schema")).readText()).jsonObject
    validate(schema, schema, document, "$")
    return document.objects("modules")
}

/** Evalúa el subconjunto de JSON Schema que usa el contrato, y falla si aparece una regla nueva. */
private fun validate(
    root: JsonObject,
    schema: JsonObject,
    value: JsonElement,
    path: String,
) {
    schema.forEach { (keyword, rule) ->
        when (keyword) {
            "\$schema", "\$defs", "title", "description" -> Unit
            "\$ref" -> {
                val reference = rule.jsonPrimitive.content
                assertTrue(reference.startsWith("#/\$defs/"), reference)
                validate(
                    root,
                    root
                        .getValue("\$defs")
                        .jsonObject
                        .getValue(reference.substringAfterLast('/'))
                        .jsonObject,
                    value,
                    path,
                )
            }
            "const" -> assertEquals(rule, value, path)
            "enum" -> assertTrue(value in rule.jsonArray, path)
            "type" -> when (rule.jsonPrimitive.content) {
                "object" -> assertTrue(value is JsonObject, path)
                "array" -> assertTrue(value is JsonArray, path)
                "string" -> assertTrue(value is JsonPrimitive && value.isString, path)
                "boolean" -> assertTrue(value is JsonPrimitive && !value.isString && value.booleanOrNull != null, path)
                else -> error("Tipo de esquema desconocido: $rule")
            }
            "uniqueItems" -> {
                assertEquals(JsonPrimitive(true), rule)
                assertEquals(value.jsonArray.distinct().size, value.jsonArray.size, path)
            }
            "items" -> value.jsonArray.forEachIndexed {
                index,
                item,
                ->
                validate(root, rule.jsonObject, item, "$path[$index]")
            }
            "required" -> rule.jsonArray.forEach {
                assertTrue(
                    it.jsonPrimitive.content in value.jsonObject,
                    "$path: falta $it",
                )
            }
            "properties" -> rule.jsonObject.forEach { (name, property) ->
                value.jsonObject[name]?.let { validate(root, property.jsonObject, it, "$path.$name") }
            }
            "additionalProperties" -> {
                assertEquals(JsonPrimitive(false), rule)
                assertEquals(emptySet(), value.jsonObject.keys - schema.getValue("properties").jsonObject.keys, path)
            }
            else -> error("Regla de esquema desconocida: $keyword")
        }
    }
}

internal fun JsonObject.objects(key: String) = getValue(key).jsonArray.map { it.jsonObject }

internal fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.content
