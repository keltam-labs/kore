package com.keltam.kore.driver

import com.keltam.kore.KoreDispatchTimeoutException
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.assembleKoreSpec
import com.keltam.kore.decodeAppSpec
import com.keltam.kore.navigation.KoreNavigation
import com.keltam.kore.navigation.KoreNavigationResult
import com.keltam.kore.navigation.Main
import com.keltam.kore.navigation.koreAppSpec
import com.keltam.kore.navigation.koreGraphSpec
import com.keltam.kore.spec.ScreenKind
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
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.time.Duration

@OptIn(ExperimentalCoroutinesApi::class, KoreInternalApi::class)
class KoreDriverTest {
    @BeforeTest
    fun setUpMain() {
        Dispatchers.setMain(dispatcher = UnconfinedTestDispatcher())
    }

    @AfterTest
    fun restoreMain() {
        Dispatchers.resetMain()
    }

    @Test
    fun givenV3Graph_whenOpeningApp_thenNormalizesBeforeReadingAndKeepsExtensions() {
        val module = """
            {"id":"app","graphs":[{"name":"Main"}],"future":42,"useCases":false,
             "screens":[{"route":{"name":"Home","type":"home"},"graph":"Main","kind":"Floating",
                         "viewModel":"Model","description":"Home","extension":true,"deepLink":{"legacy":1}}],
             "viewModels":[{"name":"Model","dispatchable":true,"intents":[
               {"type":"open","inputSchema":{"type":"string","additionalProperties":true},
                "action":{"description":"Previous","extra":1}}]}]}
        """.trimIndent()
        val graph = koreGraphSpec(
            moduleJson = """{"schemaVersion":3,"modules":[$module]}""",
            graphs = mapOf(pair = "Main" to Main),
        )
        assertEquals(
            expected = graph,
            actual = koreGraphSpec(
                moduleJson = module,
                graphs = mapOf(pair = "Main" to Main),
            ),
        )
        assertFalse(actual = "Previous" in graph)
        assertContains(
            charSequence = graph,
            other = """"kind":"Floating"""",
        )
        val app = koreAppSpec(moduleSpecs = mapOf(pair = "app" to graph))
        val driver = KoreDriver(
            navigation = KoreNavigation(),
            specJson = app,
        )
        val raw = driver.spec().objects(key = "modules").single()
        assertEquals(
            expected = JsonPrimitive(value = 42),
            actual = raw["future"],
        )
        assertEquals(
            expected = JsonPrimitive(value = true),
            actual = raw.objects(key = "screens").single()["extension"],
        )
        val typed = decodeAppSpec(spec = driver.spec()).modules.single()
        assertEquals(
            expected = ScreenKind.Unknown,
            actual = typed.screens
                .orEmpty()
                .single()
                .kind,
        )
        assertEquals(
            expected = "Home",
            actual = typed.viewModels.single().description,
        )
        assertContains(
            iterable = driver.tools().map { it.name },
            element = "kore_dispatch",
        )
    }

    @Test
    fun givenSparseLegacyModule_whenAssembledOrReadDirectly_thenUpgradesWithoutLosingData() {
        val module = """{"id":"app","extension":1,"apis":[{"ktorfit":"old"}]}"""
        val normalized = """{"id":"app","extension":1,"apis":[{"client":"old"}]}"""
        val expected = """{"schemaVersion":4,"modules":[$normalized]}"""
        for (json in listOf(module, """{"schemaVersion":2,"modules":[$module]}""", expected)) {
            val fragments = mapOf(pair = "app" to json)
            val assembled = assembleKoreSpec(moduleSpecs = fragments)
            val app = koreAppSpec(moduleSpecs = fragments)
            assertEquals(
                expected = expected,
                actual = assembled,
            )
            assertEquals(
                expected = expected,
                actual = app,
            )
            for (input in listOf(json, assembled, app)) {
                val driver = KoreDriver(
                    navigation = KoreNavigation(),
                    specJson = input,
                )
                assertEquals(
                    expected = input,
                    actual = driver.spec().toString(),
                )
                assertEquals(
                    expected = "old",
                    actual = decodeAppSpec(spec = driver.spec())
                        .modules
                        .single()
                        .apis
                        .single()
                        .client,
                )
            }
        }
    }

    @Test
    fun givenExplicitV4Defaults_whenAssembling_thenPreservesTextAndOrder() {
        val module = """{"id":"app","apis":[{"name":"Api","client":null,"endpoints":[]}],""" +
            """"screens":[{"driver":true}],"viewModels":[],"useCases":[],"repositories":[],""" +
            """"dataSources":[],"substates":[],"future":{}}"""
        val json = """{"schemaVersion":4,"modules":[$module]}"""
        val fragments = mapOf(pair = "app" to json)
        assertEquals(
            expected = json,
            actual = assembleKoreSpec(moduleSpecs = fragments),
        )
        assertEquals(
            expected = json,
            actual = koreAppSpec(moduleSpecs = fragments),
        )
    }

    @Test
    fun givenDriverSpec_whenToolsAreQueried_thenPublishesSchemasAndJsonResults() = runTest {
        val driver = KoreDriver(
            navigation = KoreNavigation(),
            specJson = driverSpec,
        )
        val tools = driver.tools()
        assertEquals(
            expected = listOf(
                "kore_screen",
                "kore_dispatch",
                "kore_navigate",
                "kore_back",
                "kore_history",
                "kore_spec",
            ),
            actual = tools.map { it.name },
        )
        val tool = Json
            .encodeToJsonElement(
                serializer = KoreTool.serializer(),
                value = tools[1],
            ).jsonObject
        val schema = tool.getValue(key = "inputSchema").jsonObject
        assertEquals(
            expected = JsonPrimitive(value = false),
            actual = schema["additionalProperties"],
        )
        assertEquals(
            expected = JsonArray(
                content = listOf("type", "json", "screen").map {
                    JsonPrimitive(value = it)
                },
            ),
            actual = schema.getValue(key = "required").jsonArray,
        )
        val properties = schema.getValue(key = "properties").jsonObject
        val type = properties.getValue(key = "type").jsonObject
        assertEquals(
            expected = JsonPrimitive(value = "string"),
            actual = type["type"],
        )
        assertEquals(
            expected = JsonPrimitive(value = "One of the intents returned by kore_screen for the host."),
            actual = type["description"],
        )
        assertEquals(
            expected = setOf("type", "description"),
            actual = type.keys,
        )
        assertEquals(
            expected = JsonPrimitive(value = "object"),
            actual = properties.getValue(key = "json").jsonObject["type"],
        )
        assertEquals(
            expected = JsonPrimitive(value = "string"),
            actual = properties.getValue(key = "screen").jsonObject["type"],
        )
        assertEquals(
            expected = JsonPrimitive(value = "The screen ID returned by kore_screen for the host."),
            actual = properties.getValue(key = "screen").jsonObject["description"],
        )
        assertEquals(
            expected = JsonPrimitive(value = "string"),
            actual = properties.getValue(key = "host").jsonObject["type"],
        )
        assertEquals(
            expected = Json.parseToJsonElement(string = """{"screens":[]}"""),
            actual = driver.call(name = "kore_screen"),
        )
        assertEquals(
            expected = JsonArray(content = emptyList()),
            actual = driver.call(name = "kore_history"),
        )
        assertEquals(
            expected = Json.parseToJsonElement(string = driverSpec),
            actual = driver.call(name = "kore_spec"),
        )
    }

    @Test
    fun givenDriverExclusionsAndPolicy_whenCallingToolsOrDriver_thenEnforcesBoth() = runTest {
        var allowNavigation = true
        val driver = KoreDriver(
            navigation = KoreNavigation(),
            specJson = driverSpec,
        ) {
            when (it) {
                is KoreOperation.Navigate -> allowNavigation
                KoreOperation.Back, KoreOperation.Spec -> false
                else -> true
            }
        }
        val tools = driver.tools()
        val navigate = tools.single { it.name == "kore_navigate" }
        val type = navigate.inputSchema
            .getValue(key = "properties")
            .jsonObject
            .getValue(key = "type")
            .jsonObject
        assertEquals(
            expected = "main\nother\npanel: Side panel\nprotected: Protected panel\ntarget: Final destination",
            actual = type.string(key = "description"),
        )
        assertEquals(
            expected = listOf(
                JsonPrimitive(value = "main"),
                JsonPrimitive(value = "other"),
                JsonPrimitive(value = "panel"),
                JsonPrimitive(value = "protected"),
                JsonPrimitive(value = "target"),
            ),
            actual = type.getValue(key = "enum").jsonArray.toList(),
        )
        assertEquals(
            expected = "forbidden",
            actual = errorCode(
                json = driver.call(
                    name = "kore_navigate",
                    argumentsJson = """{"type":"hidden","json":{}}""",
                ),
            ),
        )
        val excluded =
            assertIs<KoreNavigationResult.Failed>(
                value = driver
                    .navigate(
                        type = "hidden",
                        json = "{}",
                    ).outcome,
            )
        assertForbidden(error = excluded.error)

        allowNavigation = false
        assertEquals(
            expected = listOf("kore_screen", "kore_dispatch", "kore_history"),
            actual = driver.tools().map { it.name },
        )
        assertForbidden(
            error = assertIs<KoreNavigationResult.Failed>(
                value = driver
                    .navigate(
                        type = "main",
                        json = "{}",
                    ).outcome,
            ).error,
        )
        assertForbidden(error = assertIs<KoreNavigationResult.Failed>(value = driver.back().outcome).error)
        assertEquals(
            expected = "forbidden",
            actual = errorCode(json = driver.call(name = "kore_back")),
        )
        assertEquals(
            expected = "forbidden",
            actual = errorCode(json = driver.call(name = "kore_spec")),
        )
    }

    @Test
    fun givenDeniedDestination_whenListingTools_thenOmitsItsNameAndDescription() {
        val driver = KoreDriver(
            navigation = KoreNavigation(),
            specJson = driverSpec,
        ) {
            it !is KoreOperation.Navigate || it.type != "target"
        }
        val schema = driver.tools().single { it.name == "kore_navigate" }.inputSchema
        val type = schema
            .getValue(key = "properties")
            .jsonObject
            .getValue(key = "type")
            .jsonObject
        assertEquals(
            expected = "main\nother\npanel: Side panel\nprotected: Protected panel",
            actual = type.string(key = "description"),
        )
        assertFalse(actual = JsonPrimitive(value = "target") in type.getValue(key = "enum").jsonArray)
    }

    @Test
    fun givenDispatchDeadline_whenItExpires_thenCodeIndicatesWhetherRetryIsSafe() = runTest {
        val driver = KoreDriver(
            navigation = KoreNavigation(),
            specJson = driverSpec,
        )
        assertEquals(
            expected = "timeout_not_started",
            actual = driver
                .dispatch(
                    type = "open",
                    json = "{}",
                    timeout = Duration.ZERO,
                ).error
                ?.driverCode(),
        )
        assertEquals(
            expected = "timeout_running",
            actual = KoreDispatchTimeoutException(
                timeout = Duration.ZERO,
                started = true,
            ).driverCode(),
        )
    }

    @Test
    fun givenDriverTools_whenCalledWithInvalidRequests_thenReturnStableErrorCodes() = runTest {
        val driver = KoreDriver(
            navigation = KoreNavigation(),
            specJson = driverSpec,
        )
        assertEquals(
            expected = "unknown_tool",
            actual = errorCode(json = driver.call(name = "kore_find")),
        )
        assertEquals(
            expected = "invalid_arguments",
            actual = errorCode(
                json = driver.call(
                    name = "kore_back",
                    argumentsJson = "{",
                ),
            ),
        )
        assertEquals(
            expected = "invalid_arguments",
            actual = errorCode(
                json = driver.call(
                    name = "kore_history",
                    argumentsJson = """{"host":"Panel"}""",
                ),
            ),
        )
        assertEquals(
            expected = "invalid_arguments",
            actual = errorCode(
                json = driver.call(
                    name = "kore_dispatch",
                    argumentsJson = """{"type":17,"json":{}}""",
                ),
            ),
        )
        assertEquals(
            expected = "unknown_host",
            actual = errorCode(
                json = driver.call(
                    name = "kore_back",
                    argumentsJson = """{"host":"Other"}""",
                ),
            ),
        )
        assertEquals(
            expected = "unknown_route",
            actual = errorCode(
                json = driver.call(
                    name = "kore_navigate",
                    argumentsJson = """{"type":"unknown","json":{}}""",
                ),
            ),
        )
        assertEquals(
            expected = "invalid_arguments",
            actual = errorCode(
                json = driver.call(
                    name = "kore_dispatch",
                    argumentsJson = """{"type":"open","json":{}}""",
                ),
            ),
        )
        assertEquals(
            expected = "invalid_arguments",
            actual = errorCode(
                json = driver.call(
                    name = "kore_dispatch",
                    argumentsJson = """{"type":"open","json":{},"screen":42}""",
                ),
            ),
        )
        assertEquals(
            expected = "stale",
            actual = errorCode(
                json = driver.call(
                    name = "kore_dispatch",
                    argumentsJson = """{"type":"open","json":{},"screen":"previous"}""",
                ),
            ),
        )
    }
}

internal fun errorCode(json: JsonElement): String = (
    json.jsonObject
        .getValue(key = "error")
        .jsonObject
        .getValue(key = "code") as JsonPrimitive
).content

internal fun assertForbidden(error: Throwable?) {
    val denied = assertIs<KoreDriverException>(value = error)
    assertEquals(
        expected = "forbidden",
        actual = denied.code,
    )
    assertEquals(
        expected = "The driver does not allow this operation",
        actual = denied.message,
    )
}

internal val driverSpec = """
    {
      "schemaVersion":4,
      "modules":[{
        "graphs":[{"name":"OtherGraph","host":"com.keltam.kore.driver.second.Panel"}],
        "screens":[
          {"route":{"type":"main"},"viewModel":"Model"},
          {"route":{"type":"panel"},"description":"Side panel","viewModel":"Model"},
          {"route":{"type":"protected"},"description":"Protected panel","viewModel":"Model"},
          {"route":{"type":"target"},"description":"Final destination","viewModel":"Model"},
          {"route":{"type":"hidden"},"description":"Private","viewModel":"Model","driver":false},
          {"route":{"type":"other"},"description":"","viewModel":"Model","graph":"OtherGraph"}
        ],
        "viewModels":[{
          "name":"Model","dispatchable":true,"uiState":{"name":"State","fields":[]},
          "intents":[
            {"type":"open","description":"Open the protected panel","inputSchema":{"type":"object"},"action":{"navigatesTo":[{"type":"protected"},{"type":"target"}]}},
            {"type":"secret","inputSchema":{"type":"object"},"action":{"driver":false}}
          ]
        }]
      }]
    }
""".trimIndent()
