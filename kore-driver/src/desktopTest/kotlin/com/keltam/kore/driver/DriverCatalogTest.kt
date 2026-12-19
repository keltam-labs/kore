package com.keltam.kore.driver

import com.keltam.kore.navigation.KoreNavigation
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class DriverCatalogTest {
    @Test
    fun givenDriverSpec_whenPublishingTools_thenMatchesCliFixture() {
        val driver = KoreDriver(
            navigation = KoreNavigation(),
            specJson = driverSpec,
        )
        val catalog =
            JsonArray(
                content = driver.tools().map {
                    Json.encodeToJsonElement(
                        serializer = KoreTool.serializer(),
                        value = it,
                    )
                },
            )
        val fixture = File("../cli/testdata/driver-tools.json")
        assertEquals(
            expected = Json.parseToJsonElement(string = fixture.readText()),
            actual = catalog,
        )
    }
}
