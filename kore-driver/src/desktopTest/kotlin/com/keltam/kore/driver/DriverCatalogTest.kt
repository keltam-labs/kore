package com.keltam.kore.driver

import com.keltam.kore.navigation.KoreNavigation
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlin.test.Test
import kotlin.test.assertEquals

class DriverCatalogTest {
    @Test
    fun givenDriverSpec_whenPublishingTools_thenMatchesCliFixture() {
        val driver = KoreDriver(KoreNavigation(), driverSpec)
        val catalog = JsonArray(driver.tools().map { Json.encodeToJsonElement(KoreTool.serializer(), it) })
        val fixture = File("../cli/testdata/driver-tools.json")
        assertEquals(Json.parseToJsonElement(fixture.readText()), catalog)
    }
}
