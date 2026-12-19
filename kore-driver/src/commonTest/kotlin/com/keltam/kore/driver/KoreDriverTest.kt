package com.keltam.kore.driver

import com.keltam.kore.KoreDispatchTimeoutException
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.navigation.KoreNavigation
import com.keltam.kore.navigation.KoreNavigationResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.time.Duration

@OptIn(ExperimentalCoroutinesApi::class, KoreInternalApi::class)
class KoreDriverTest {
    @BeforeTest
    fun configurarMain() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun restaurarMain() {
        Dispatchers.resetMain()
    }

    @Test
    fun givenDriverSpec_whenToolsAreQueried_thenPublishesSchemasAndJsonResults() = runTest {
        val driver = KoreDriver(KoreNavigation(), driverSpec)
        val tools = driver.tools()
        assertEquals(
            listOf("kore_screen", "kore_dispatch", "kore_navigate", "kore_back", "kore_history", "kore_spec"),
            tools.map { it.name },
        )
        val tool = Json.encodeToJsonElement(KoreTool.serializer(), tools[1]).jsonObject
        val schema = tool.getValue("inputSchema").jsonObject
        assertEquals(JsonPrimitive(false), schema["additionalProperties"])
        assertEquals(
            JsonArray(
                listOf("type", "json", "screen").map {
                    JsonPrimitive(it)
                },
            ),
            schema.getValue("required").jsonArray,
        )
        val properties = schema.getValue("properties").jsonObject
        val type = properties.getValue("type").jsonObject
        assertEquals(JsonPrimitive("string"), type["type"])
        assertEquals(JsonPrimitive("Uno de los intents que kore_screen devuelve para el host."), type["description"])
        assertEquals(setOf("type", "description"), type.keys)
        assertEquals(JsonPrimitive("object"), properties.getValue("json").jsonObject["type"])
        assertEquals(JsonPrimitive("string"), properties.getValue("screen").jsonObject["type"])
        assertEquals(
            JsonPrimitive("El identificador screen que kore_screen devuelve para el host."),
            properties.getValue("screen").jsonObject["description"],
        )
        assertEquals(JsonPrimitive("string"), properties.getValue("host").jsonObject["type"])
        assertEquals(Json.parseToJsonElement("""{"screens":[]}"""), driver.call("kore_screen"))
        assertEquals(JsonArray(emptyList()), driver.call("kore_history"))
        assertEquals(Json.parseToJsonElement(driverSpec), driver.call("kore_spec"))
    }

    @Test
    fun givenDriverExclusionsAndPolicy_whenCallingToolsOrDriver_thenEnforcesBoth() = runTest {
        var allowNavigation = true
        val driver = KoreDriver(KoreNavigation(), driverSpec) {
            when (it) {
                is KoreOperation.Navigate -> allowNavigation
                KoreOperation.Back, KoreOperation.Spec -> false
                else -> true
            }
        }
        val tools = driver.tools()
        val navigate = tools.single { it.name == "kore_navigate" }
        val type = navigate.inputSchema
            .getValue("properties")
            .jsonObject
            .getValue("type")
            .jsonObject
        assertEquals(
            "main\nother\npanel: Panel lateral\nprotected: Panel protegido\ntarget: Destino final",
            type.string("description"),
        )
        assertEquals(
            listOf(
                JsonPrimitive("main"),
                JsonPrimitive("other"),
                JsonPrimitive("panel"),
                JsonPrimitive("protected"),
                JsonPrimitive("target"),
            ),
            type.getValue("enum").jsonArray.toList(),
        )
        assertEquals("forbidden", errorCode(driver.call("kore_navigate", """{"type":"hidden","json":{}}""")))
        val excluded = assertIs<KoreNavigationResult.Failed>(driver.navigate("hidden", "{}").outcome)
        assertForbidden(excluded.error)

        allowNavigation = false
        assertEquals(listOf("kore_screen", "kore_dispatch", "kore_history"), driver.tools().map { it.name })
        assertForbidden(assertIs<KoreNavigationResult.Failed>(driver.navigate("main", "{}").outcome).error)
        assertForbidden(assertIs<KoreNavigationResult.Failed>(driver.back().outcome).error)
        assertEquals("forbidden", errorCode(driver.call("kore_back")))
        assertEquals("forbidden", errorCode(driver.call("kore_spec")))
    }

    @Test
    fun givenDeniedDestination_whenListingTools_thenOmitsItsNameAndDescription() {
        val driver = KoreDriver(KoreNavigation(), driverSpec) {
            it !is KoreOperation.Navigate || it.type != "target"
        }
        val schema = driver.tools().single { it.name == "kore_navigate" }.inputSchema
        val type = schema
            .getValue("properties")
            .jsonObject
            .getValue("type")
            .jsonObject
        assertEquals("main\nother\npanel: Panel lateral\nprotected: Panel protegido", type.string("description"))
        assertFalse(JsonPrimitive("target") in type.getValue("enum").jsonArray)
    }

    @Test
    fun givenDispatchDeadline_whenItExpires_thenCodeIndicatesWhetherRetryIsSafe() = runTest {
        val driver = KoreDriver(KoreNavigation(), driverSpec)
        assertEquals(
            "timeout_not_started",
            driver
                .dispatch(
                    "open",
                    "{}",
                    timeout = Duration.ZERO,
                ).error
                ?.driverCode(),
        )
        assertEquals(
            "timeout_running",
            KoreDispatchTimeoutException(
                Duration.ZERO,
                started = true,
            ).driverCode(),
        )
    }

    @Test
    fun givenDriverTools_whenCalledWithInvalidRequests_thenReturnStableErrorCodes() = runTest {
        val driver = KoreDriver(KoreNavigation(), driverSpec)
        assertEquals("unknown_tool", errorCode(driver.call("kore_find")))
        assertEquals("invalid_arguments", errorCode(driver.call("kore_back", "{")))
        assertEquals("invalid_arguments", errorCode(driver.call("kore_history", """{"host":"Panel"}""")))
        assertEquals("invalid_arguments", errorCode(driver.call("kore_dispatch", """{"type":17,"json":{}}""")))
        assertEquals("unknown_host", errorCode(driver.call("kore_back", """{"host":"Otro"}""")))
        assertEquals("unknown_route", errorCode(driver.call("kore_navigate", """{"type":"otro","json":{}}""")))
        assertEquals("invalid_arguments", errorCode(driver.call("kore_dispatch", """{"type":"open","json":{}}""")))
        assertEquals(
            "invalid_arguments",
            errorCode(driver.call("kore_dispatch", """{"type":"open","json":{},"screen":42}""")),
        )
        assertEquals(
            "stale",
            errorCode(driver.call("kore_dispatch", """{"type":"open","json":{},"screen":"anterior"}""")),
        )
    }
}

internal fun errorCode(json: JsonElement): String = (
    json.jsonObject
        .getValue("error")
        .jsonObject
        .getValue("code") as JsonPrimitive
).content

internal fun assertForbidden(error: Throwable?) {
    val denied = assertIs<KoreDriverException>(error)
    assertEquals("forbidden", denied.code)
    assertEquals("La operación no está permitida por el driver", denied.message)
}

internal val driverSpec = """
    {
      "schemaVersion":4,
      "modules":[{
        "graphs":[{"name":"OtherGraph","host":"com.keltam.kore.driver.second.Panel"}],
        "screens":[
          {"route":{"type":"main"},"viewModel":"Model"},
          {"route":{"type":"panel"},"description":"Panel lateral","viewModel":"Model"},
          {"route":{"type":"protected"},"description":"Panel protegido","viewModel":"Model"},
          {"route":{"type":"target"},"description":"Destino final","viewModel":"Model"},
          {"route":{"type":"hidden"},"description":"Privado","viewModel":"Model","driver":false},
          {"route":{"type":"other"},"description":"","viewModel":"Model","graph":"OtherGraph"}
        ],
        "viewModels":[{
          "name":"Model","dispatchable":true,"uiState":{"name":"State","fields":[]},
          "intents":[
            {"type":"open","description":"Abre el panel protegido","inputSchema":{"type":"object"},"action":{"navigatesTo":[{"type":"protected"},{"type":"target"}]}},
            {"type":"secret","inputSchema":{"type":"object"},"action":{"driver":false}}
          ]
        }]
      }]
    }
""".trimIndent()
