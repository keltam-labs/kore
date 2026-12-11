package com.gucodero.kore

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class KoreSpecTest {
    @Test
    fun givenDependencyFragmentsFromBothVersions_whenAssemblingSpec_thenUsesClient() {
        val fragments = mapOf(
            ":a" to """{"id":":a","apis":[{"name":"Legacy","ktorfit":"old","endpoints":[]}]}""",
            ":b" to """{"id":":b","apis":[{"name":"Current","client":"new","endpoints":[]}]}""",
        )
        val spec = Json.parseToJsonElement(assembleKoreSpec(fragments)).jsonObject
        assertEquals(3, spec.getValue("schemaVersion").jsonPrimitive.content.toInt())
        val apis = spec.getValue("modules").jsonArray.map { module ->
            module.jsonObject.getValue("apis").jsonArray.single().jsonObject
        }
        assertEquals(listOf("old", "new"), apis.map { it.getValue("client").jsonPrimitive.content })
        assertFalse(apis.any { "ktorfit" in it })
    }
}
