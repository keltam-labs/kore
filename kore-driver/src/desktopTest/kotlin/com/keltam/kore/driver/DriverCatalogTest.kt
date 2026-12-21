package com.keltam.kore.driver

import com.keltam.kore.navigation.KoreNavigation
import com.keltam.kore.spec.decodeKoreSpec
import com.keltam.kore.spec.encodeKoreSpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class DriverCatalogTest {
    @Test
    fun givenFilteredSpec_whenCheckingTheV4Codec_thenRetainsAValidDocument() {
        val driver = KoreDriver(
            navigation = KoreNavigation(),
            specJson = File("src/desktopTest/resources/driver/complete.input.json").readText(),
        ) { it != KoreOperation.Screen(type = "protected") }
        val filtered = decodeKoreSpec(json = driver.spec().toString())
        val encoded = encodeKoreSpec(spec = filtered)
        assertEquals(
            expected = listOf(element = "target"),
            actual = decodeKoreSpec(json = encoded)
                .modules
                .single()
                .viewModels
                .single()
                .intents
                .single()
                .action.navigatesTo
                .map { it.type },
        )
    }

    @Test
    fun givenDriverErrorCodes_whenSerialized_thenMatchTheProtocol() {
        assertEquals(
            expected = listOf(
                "decoding",
                "execution",
                "forbidden",
                "invalid_arguments",
                "stale",
                "timeout_not_started",
                "timeout_running",
                "unavailable",
                "unknown_host",
                "unknown_intent",
                "unknown_route",
                "unknown_tool",
                "validation",
            ),
            actual = KoreDriverErrorCode.entries.map { it.wire }.sorted(),
        )
    }

    private fun catalog(): JsonArray {
        val driver = KoreDriver(
            navigation = KoreNavigation(),
            specJson = driverSpec,
        )
        return JsonArray(
            content = driver.tools().map {
                Json.encodeToJsonElement(
                    serializer = KoreTool.serializer(),
                    value = it,
                )
            },
        )
    }

    private fun contract(value: JsonElement): JsonElement = when (value) {
        is JsonArray -> JsonArray(content = value.map { contract(value = it) })
        is JsonObject -> JsonObject(
            content = value.mapValues { (key, child) ->
                if (key == "description" && child is JsonPrimitive && child.isString) {
                    JsonPrimitive(value = "")
                } else {
                    contract(value = child)
                }
            },
        )
        else -> value
    }

    @Test
    fun givenDriverSpec_whenPublishingTools_thenPreservesContract() {
        val fixture = File("../cli/testdata/contracts/driver-tools.json")
        assertEquals(
            expected = Json.parseToJsonElement(string = fixture.readText()),
            actual = contract(value = catalog()),
        )
    }

    @Test
    fun givenDriverSpec_whenPublishingTools_thenMatchesFixtureIncludingDescriptions() {
        val fixture = File("../cli/testdata/driver-tools.json")
        assertEquals(
            expected = Json.parseToJsonElement(string = fixture.readText()),
            actual = catalog(),
        )
    }
}
