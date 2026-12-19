package com.keltam.kore

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class KoreSpecTest {
    @Test
    fun givenLegacyActions_whenNormalizingModule_thenRemovesOnlyActionDescriptions() {
        val current = """
            {"viewModels":[
                {"intents":[
                    {"type":"open","description":"Abre","action":{"driver":false}},
                    {"type":"close","action":{}}
                ]},
                {"intents":[{"type":"save","action":{"name":"save"}}]}
            ]}
        """.trimIndent()
        val legacy = """
            {"viewModels":[
                {"intents":[
                    {"type":"open","description":"Abre","action":{"driver":false,"description":"Anterior"}},
                    {"type":"close","action":{"description":"Cierra"}}
                ]},
                {"intents":[{"type":"save","action":{"name":"save","description":"Guarda"}}]}
            ]}
        """.trimIndent()
        val expected = Json.parseToJsonElement(string = current).jsonObject
        assertEquals(
            expected = expected,
            actual = normalizeKoreSpecModule(json = legacy),
        )
        for (version in listOf(2, 3)) {
            val fragment = """{"schemaVersion":$version,"modules":[$legacy]}"""
            val spec = Json
                .parseToJsonElement(
                    string = assembleKoreSpec(moduleSpecs = mapOf(pair = ":app" to fragment)),
                ).jsonObject
            assertEquals(
                expected = 4,
                actual = spec
                    .getValue(key = "schemaVersion")
                    .jsonPrimitive.content
                    .toInt(),
            )
            assertEquals(
                expected = expected,
                actual = spec.getValue(key = "modules").jsonArray.single(),
            )
        }
        val v4 = """{"schemaVersion":4,"modules":[$legacy]}"""
        assertEquals(
            expected = Json.parseToJsonElement(string = legacy),
            actual = normalizeKoreSpecModule(json = v4),
        )
    }

    @Test
    fun givenUnknownVersion_whenAssemblingSpec_thenRejectsIt() {
        assertFailsWith<IllegalArgumentException> {
            assembleKoreSpec(moduleSpecs = mapOf(pair = ":app" to """{"schemaVersion":5,"modules":[{}]}"""))
        }
    }

    @Test
    fun givenVersionedAndLegacyFragments_whenAssemblingSpec_thenUsesClient() {
        val fragments = mapOf(
            ":a" to """{"id":":a","apis":[{"name":"Legacy","ktorfit":"old","endpoints":[]}]}""",
            ":b" to """{"schemaVersion":2,"modules":[{"id":":b","apis":[{"ktorfit":"v2"}]}]}""",
            ":c" to """{"schemaVersion":4,"modules":[{"id":":c","apis":[{"client":"new"}]}]}""",
        )
        val spec = Json.parseToJsonElement(string = assembleKoreSpec(moduleSpecs = fragments)).jsonObject
        assertEquals(
            expected = 4,
            actual = spec
                .getValue(key = "schemaVersion")
                .jsonPrimitive.content
                .toInt(),
        )
        val apis = spec.getValue(key = "modules").jsonArray.map { module ->
            module.jsonObject
                .getValue(key = "apis")
                .jsonArray
                .single()
                .jsonObject
        }
        assertEquals(
            expected = listOf("old", "v2", "new"),
            actual = apis.map { it.getValue(key = "client").jsonPrimitive.content },
        )
        assertFalse(actual = apis.any { "ktorfit" in it })
    }
}
