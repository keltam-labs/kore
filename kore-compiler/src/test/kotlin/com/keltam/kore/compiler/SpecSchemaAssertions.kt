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
    val document = Json.parseToJsonElement(string = json).jsonObject
    val schema = Json.parseToJsonElement(string = File(System.getProperty("kore.spec.schema")).readText()).jsonObject
    validate(
        root = schema,
        schema = schema,
        value = document,
        path = "$",
    )
    return document.objects(key = "modules")
}

/** Evaluates the contract's JSON Schema subset and fails on new rules. */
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
                assertTrue(
                    actual = reference.startsWith(prefix = "#/\$defs/"),
                    message = reference,
                )
                validate(
                    root = root,
                    schema = root
                        .getValue(key = "\$defs")
                        .jsonObject
                        .getValue(key = reference.substringAfterLast(delimiter = '/'))
                        .jsonObject,
                    value = value,
                    path = path,
                )
            }
            "const" -> assertEquals(
                expected = rule,
                actual = value,
                message = path,
            )
            "enum" -> assertTrue(
                actual = value in rule.jsonArray,
                message = path,
            )
            "type" -> when (rule.jsonPrimitive.content) {
                "object" -> assertTrue(
                    actual = value is JsonObject,
                    message = path,
                )
                "array" -> assertTrue(
                    actual = value is JsonArray,
                    message = path,
                )
                "string" -> assertTrue(
                    actual = value is JsonPrimitive && value.isString,
                    message = path,
                )
                "boolean" -> assertTrue(
                    actual =
                        value is JsonPrimitive && !value.isString && value.booleanOrNull != null,
                    message = path,
                )
                else -> error(message = "Unknown schema type: $rule")
            }
            "uniqueItems" -> {
                assertEquals(
                    expected = JsonPrimitive(value = true),
                    actual = rule,
                )
                assertEquals(
                    expected = value.jsonArray.distinct().size,
                    actual = value.jsonArray.size,
                    message = path,
                )
            }
            "items" -> value.jsonArray.forEachIndexed {
                index,
                item,
                ->
                validate(
                    root = root,
                    schema = rule.jsonObject,
                    value = item,
                    path = "$path[$index]",
                )
            }
            "required" -> rule.jsonArray.forEach {
                assertTrue(
                    actual = it.jsonPrimitive.content in value.jsonObject,
                    message = "$path: missing $it",
                )
            }
            "properties" -> rule.jsonObject.forEach { (name, property) ->
                value.jsonObject[name]?.let {
                    validate(
                        root = root,
                        schema = property.jsonObject,
                        value = it,
                        path = "$path.$name",
                    )
                }
            }
            "additionalProperties" -> {
                assertEquals(
                    expected = JsonPrimitive(value = false),
                    actual = rule,
                )
                assertEquals(
                    expected = emptySet(),
                    actual =
                        value.jsonObject.keys - schema.getValue(key = "properties").jsonObject.keys,
                    message = path,
                )
            }
            else -> error(message = "Unknown schema rule: $keyword")
        }
    }
}

internal fun JsonObject.objects(key: String) = getValue(key = key).jsonArray.map { it.jsonObject }

internal fun JsonObject.string(key: String) = getValue(key = key).jsonPrimitive.content

/** Salidas de origin/main (b2dd0107), capturadas antes y después de koreGraphSpec y sin navegación. */
internal fun specFixture(name: String): String =
    checkNotNull(value = KoreSpecProcessorTest::class.java.getResource("/spec/$name.json")).readText()
