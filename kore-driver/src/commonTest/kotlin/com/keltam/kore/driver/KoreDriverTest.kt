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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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

    private val emptySchema = $$"""{"$schema":"https://json-schema.org/draft/2020-12/schema","type":"object",""" +
        """"properties":{},"required":[],"additionalProperties":false}"""

    @Test
    fun givenNoActiveScreen_whenPlanning_thenChecksVisibilityAndDirectAccessOnEachRead() = runTest {
        var allowed = true
        val driver = KoreDriver(
            navigation = KoreNavigation(),
            specJson = driverSpec.replace(
                oldValue = """"type":"target"},"description"""",
                newValue = """"type":"target"},"inputSchema":$emptySchema,"description"""",
            ),
        ) {
            when (it) {
                is KoreOperation.Screen -> it.type != "protected" && allowed
                is KoreOperation.Navigate -> allowed.also { allowed = false }
                else -> true
            }
        }

        suspend fun query(arguments: String) = driver.call(
            name = "kore_route",
            arguments = Json.parseToJsonElement(string = arguments),
        )
        val unknown = query(arguments = """{"to":"missing"}""")
        assertEquals(
            expected = "unknown_route",
            actual = errorCode(json = unknown),
        )
        for (to in listOf("hidden", "protected", "")) {
            assertEquals(
                expected = unknown,
                actual = query(arguments = """{"to":"$to"}"""),
            )
        }
        assertEquals(
            expected = "unknown_host",
            actual = errorCode(json = query(arguments = """{"to":"target","host":"missing"}""")),
        )
        val input = """{"to":"target"}"""
        assertEquals(
            expected = Json.parseToJsonElement(
                string = """{"to":"target","direct":true,"path":null,"inputSchema":$emptySchema}""",
            ),
            actual = query(arguments = input),
        )
        assertEquals(
            expected = unknown,
            actual = query(arguments = input),
        )
        assertFalse(actual = driver.tools().any { it.name == "kore_route" || it.name == "kore_screen" })
    }

    @Test
    fun givenDuplicateRoutes_whenFilteringSpec_thenOnlyTheLastDeclarationCanBeVisible() = runTest {
        val visible = """{"route":{"type":"home"}}"""
        val hidden = """{"route":{"type":"home"},"driver":false}"""
        for ((screens, expected) in listOf("$hidden,$visible" to visible, "$visible,$hidden" to "")) {
            val driver = KoreDriver(
                navigation = KoreNavigation(),
                specJson = """{"schemaVersion":4,"modules":[{"screens":[$screens]}]}""",
            )
            assertEquals(
                expected = """{"schemaVersion":4,"modules":[{"screens":[$expected]}]}""",
                actual = driver.call(name = "kore_spec").toString(),
            )
        }
    }

    @Test
    fun givenStandaloneModule_whenFilteringSpec_thenOmitsUnregisteredDeclarations() = runTest {
        val driver = KoreDriver(
            navigation = KoreNavigation(),
            specJson = """
                {"id":"app","screens":[{"route":{"type":"home"},"viewModel":"Model","graph":"Root"}],
                 "graphs":[{"name":"Root"}],"viewModels":[{"name":"Model","intents":[{"type":"go"}]}]}
            """.trimIndent(),
        )
        assertEquals(
            expected = """{"id":"app","screens":[],"graphs":[],"viewModels":[]}""",
            actual = driver.call(name = "kore_spec").toString(),
        )
    }

    @Test
    fun givenHiddenOwnersInAnotherModule_whenFilteringSpec_thenRemovesPrivateMetadata() = runTest {
        val source = koreAppSpec(
            moduleSpecs = mapOf(
                "screens" to """
                    {"viewModels":[],"screens":[
                      {"route":{"name":"A","type":"hidden"},"viewModel":"Shared","description":"SENTINEL"},
                      {"route":{"name":"B","type":"visible"},"viewModel":"Shared","description":"Public"},
                      {"route":{"name":"C","type":"private"},"viewModel":"Private","description":"Secret"}]}
                """.trimIndent(),
                "models" to """
                    {"viewModels":[{"name":"Shared","description":""},{"name":"Private","description":""}]}
                """.trimIndent(),
            ),
        )
        var hide = false
        val driver = KoreDriver(
            navigation = KoreNavigation(),
            specJson = source,
        ) { !hide || it !is KoreOperation.Screen || it.type == "visible" }

        suspend fun models() = driver
            .call(name = "kore_spec")
            .jsonObject
            .objects(key = "modules")
            .flatMap { it.objects(key = "viewModels") }

        assertEquals(
            expected = "SENTINEL",
            actual = models().first().string(key = "description"),
        )
        hide = true
        assertEquals(
            expected = Json.parseToJsonElement(string = """{"name":"Shared","description":"Public"}"""),
            actual = models().single(),
        )
        assertFalse(actual = "SENTINEL" in driver.spec().toString())
    }

    @Test
    fun givenSameNamedModels_whenFilteringAppSpec_thenUsesVisibleOwnersInDocumentOrder() = runTest {
        val source = koreAppSpec(
            moduleSpecs = mapOf(
                "first" to """
                    {"viewModels":[{"name":"Model","description":""}],"screens":[
                      {"route":{"name":"A","type":"hidden"},"viewModel":"Model","description":"SENTINEL"},
                      {"route":{"name":"B","type":"empty"},"viewModel":"Model","description":""}]}
                """.trimIndent(),
                "second" to """
                    {"viewModels":[{"name":"Model","description":""}],"screens":[
                      {"route":{"name":"C","type":"start"},"viewModel":"Model","description":""},
                      {"route":{"name":"Z","type":"first"},"viewModel":"Model","description":"First"},
                      {"route":{"name":"D","type":"later"},"viewModel":"Model","description":"Later"}]}
                """.trimIndent(),
            ),
        )

        fun descriptions(spec: JsonObject) = spec.objects(key = "modules").map {
            it.objects(key = "viewModels").single().string(key = "description")
        }

        assertEquals(
            expected = listOf("SENTINEL", "SENTINEL"),
            actual = descriptions(spec = Json.parseToJsonElement(string = source).jsonObject),
        )
        val driver = KoreDriver(
            navigation = KoreNavigation(),
            specJson = source,
        ) { it != KoreOperation.Screen(type = "hidden") }
        val filtered = driver.call(name = "kore_spec").jsonObject
        assertEquals(
            expected = listOf("", "First"),
            actual = descriptions(spec = filtered),
        )
        assertFalse(actual = "SENTINEL" in filtered.toString())
    }

    @Test
    fun givenSharedModels_whenFilteringSpec_thenKeepsOnlyUsableDeclarationsInSourceOrder() = runTest {
        val visible = """{"route":{"type":"home"},"graph":"Public","viewModel":"Shared"}"""
        val second = """{"route":{"type":"other"},"graph":"Public","viewModel":"Shared"}"""
        val disabled = """{"route":{"type":"stop"},"graph":"Public","viewModel":"Disabled"}"""
        val metadata = """"effects":[{"name":"Saved"}],"uiState":{"name":"State"},"substates":[]"""
        val kept = """{"type":"go","action":{"name":"go","navigatesTo":[{"type":"stop"}]}}"""
        val source = """
            {"schemaVersion":4,"modules":[
              {"screens":[$visible,$second,$disabled,
                {"route":{"type":"private"},"graph":"Secret","viewModel":"Private"},
                {"route":{"type":"hidden"},"driver":false,"viewModel":"Private"}],
              "graphs":[{"name":"Secret"},{"name":"Public"}],"extension":1.00,"substates":[],
               "viewModels":[{"name":"Private"},
                {"name":"Shared",$metadata,"dispatchable":true,"intents":[
                  {"type":"go","action":{"name":"go","navigatesTo":[
                    {"type":"private"},{"type":"stop"},{"type":"hidden"},{"type":"unknown"}]}},
                  {"type":"secret","action":{"driver":false}},{"type":"denied"}]},
                {"name":"Disabled","dispatchable":false,"intents":[{"type":"skip"}]}]}
            ]}
        """.trimIndent()
        val driver = KoreDriver(
            navigation = KoreNavigation(),
            specJson = source,
        ) {
            when (it) {
                is KoreOperation.Screen -> it.type != "private"
                is KoreOperation.Dispatch ->
                    (it.route == "other" && it.type == "go") || it.type == "secret" || it.type == "skip"
                is KoreOperation.Navigate -> false
                else -> true
            }
        }
        val expected = """
            {"schemaVersion":4,"modules":[{"screens":[$visible,$second,$disabled],
             "graphs":[{"name":"Public"}],"extension":1.00,"substates":[],
              "viewModels":[{"name":"Shared",$metadata,"dispatchable":true,"intents":[$kept],"description":""},
               {"name":"Disabled","dispatchable":false,"intents":[],"description":""}]}]}
        """.trimIndent()
        assertEquals(
            expected = Json.parseToJsonElement(string = expected).toString(),
            actual = driver.spec().toString(),
        )
        assertEquals(
            expected = driver.spec(),
            actual = driver.call(name = "kore_spec"),
        )
    }

    @Test
    fun givenV3Graph_whenOpeningApp_thenRemovesActionDescriptionAndKeepsIntent() {
        // The v3 generator resolved the graph before wrapping the module with schemaVersion.
        val main = "com.keltam.kore.navigation.Main"
        val module = """
            {"id":"app","screens":[{"route":{"name":"demo.Home","type":"home"},"graph":"$main",
             "kind":"Screen","guards":[],"description":"Home","viewModel":"demo.Model","inputSchema":$emptySchema}],
             "shells":[],"graphs":[{"name":"$main"}],
             "viewModels":[{"name":"demo.Model","dispatchable":true,"description":"Home",
             "uiState":{"name":"demo.State","fields":[]},
             "intents":[{"name":"demo.Open","type":"open","description":"","inputSchema":$emptySchema,"fields":[],
             "action":{"name":"open","description":"Previous","handles":"demo.Open",
                       "navigatesTo":[],"returnsResult":[]}}],
             "effects":[{"name":"com.keltam.kore.UiEffect","fields":[]}],"substates":[]}],
             "useCases":[],"repositories":[],"dataSources":[],"apis":[],"substates":[]}
        """.trimIndent()
        val graph = koreGraphSpec(
            moduleJson = module,
            graphs = mapOf(pair = main to Main),
        )
        assertContains(
            charSequence = graph,
            other = """"description":"Previous"""",
        )
        val app = koreAppSpec(moduleSpecs = mapOf(pair = "app" to graph))
        assertEquals(
            expected = app,
            actual = koreAppSpec(moduleSpecs = mapOf(pair = "app" to """{"schemaVersion":3,"modules":[$graph]}""")),
        )
        val driver = KoreDriver(
            navigation = KoreNavigation(),
            specJson = app,
        )
        val document = driver.spec()
        assertEquals(
            expected = JsonPrimitive(value = 4),
            actual = document["schemaVersion"],
        )
        val moduleSpec = document.objects(key = "modules").single()
        val model = moduleSpec.objects(key = "viewModels").single()
        val intent = model.objects(key = "intents").single()
        assertFalse(actual = "description" in intent.getValue(key = "action").jsonObject)
        assertEquals(
            expected = JsonPrimitive(value = "open"),
            actual = intent["type"],
        )
        assertEquals(
            expected = "Home",
            actual = decodeAppSpec(spec = document)
                .modules
                .single()
                .viewModels
                .single()
                .description,
        )
        assertContains(
            iterable = driver.tools().map { it.name },
            element = "kore_dispatch",
        )
    }

    @Test
    fun givenSparseLegacyModule_whenAssembledOrReadDirectly_thenUpgradesWithoutLosingData() {
        val module = """{"id":"app","extension":1,"apis":[{"name":"demo.Api","ktorfit":"old","endpoints":[]}]}"""
        val normalized = """{"id":"app","extension":1,"apis":[{"name":"demo.Api","endpoints":[],"client":"old"}]}"""
        val expected = """{"schemaVersion":4,"modules":[$normalized]}"""
        for (json in listOf(module, """{"schemaVersion":2,"modules":[$module]}""", expected)) {
            val fragments = mapOf(pair = "app" to json)
            val assembled = assembleKoreSpec(moduleSpecs = fragments)
            assertEquals(
                expected = expected,
                actual = assembled,
            )
            for (input in listOf(json, assembled)) {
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
        val module = """{"id":"app","screens":[{"route":{"name":"demo.Home","type":"home"},""" +
            """"graph":"com.keltam.kore.navigation.Main","kind":"Screen","guards":[],"description":"",""" +
            """"viewModel":"demo.Model","inputSchema":$emptySchema,"driver":true,"shell":null}],""" +
            """"shells":[],"graphs":[{"name":"com.keltam.kore.navigation.Main",""" +
            """"host":"com.keltam.kore.navigation.MainHost"}],""" +
            """"viewModels":[],"useCases":[],"repositories":[],"dataSources":[],""" +
            """"apis":[{"name":"demo.Api","client":null,"endpoints":[]}],"substates":[]}"""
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
                "kore_route",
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
            expected = driver.spec(),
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
                    arguments = Json.parseToJsonElement(string = """{"type":"hidden","json":{}}"""),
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
            expected = listOf("kore_screen", "kore_dispatch", "kore_route", "kore_history"),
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
        val result = driver.dispatch(
            type = "open",
            json = "{}",
            timeout = Duration.ZERO,
        )
        assertIs<KoreDriverDispatchResult.Rejected>(value = result)
        assertEquals(
            expected = KoreDriverErrorCode.TimeoutNotStarted,
            actual = result.error.code,
        )
        assertEquals(
            expected = KoreDriverErrorCode.TimeoutRunning,
            actual = KoreDispatchTimeoutException(
                timeout = Duration.ZERO,
                started = true,
            ).driverError().code,
        )
        val unavailable = driver.dispatch(
            type = "open",
            json = "{}",
        )
        assertIs<KoreDriverDispatchResult.Rejected>(value = unavailable)
        assertEquals(
            expected = KoreDriverErrorCode.Unavailable,
            actual = unavailable.error.code,
        )
    }

    @Test
    fun givenHistoryPolicy_whenCollectionStarts_thenChecksCurrentPermission() = runTest {
        var allowed = false
        val driver = KoreDriver(
            navigation = KoreNavigation(),
            specJson = driverSpec,
            policy = KoreDriverPolicy { it != KoreOperation.History || allowed },
        )
        val history = driver.history()
        assertForbidden(error = assertFailsWith<KoreDriverException> { history.first() })
        allowed = true
        assertEquals(
            expected = emptyList(),
            actual = history.first(),
        )
        allowed = false
        assertForbidden(error = assertFailsWith<KoreDriverException> { history.first() })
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
                    arguments = JsonPrimitive(value = "{"),
                ),
            ),
        )
        assertEquals(
            expected = "invalid_arguments",
            actual = errorCode(
                json = driver.call(
                    name = "kore_history",
                    arguments = Json.parseToJsonElement(string = """{"host":"Panel"}"""),
                ),
            ),
        )
        assertEquals(
            expected = "invalid_arguments",
            actual = errorCode(
                json = driver.call(
                    name = "kore_dispatch",
                    arguments = Json.parseToJsonElement(string = """{"type":17,"json":{}}"""),
                ),
            ),
        )
        assertEquals(
            expected = "unknown_host",
            actual = errorCode(
                json = driver.call(
                    name = "kore_back",
                    arguments = Json.parseToJsonElement(string = """{"host":"Other"}"""),
                ),
            ),
        )
        assertEquals(
            expected = "unknown_route",
            actual = errorCode(
                json = driver.call(
                    name = "kore_navigate",
                    arguments = Json.parseToJsonElement(string = """{"type":"unknown","json":{}}"""),
                ),
            ),
        )
        assertEquals(
            expected = "invalid_arguments",
            actual = errorCode(
                json = driver.call(
                    name = "kore_dispatch",
                    arguments = Json.parseToJsonElement(string = """{"type":"open","json":{}}"""),
                ),
            ),
        )
        assertEquals(
            expected = "invalid_arguments",
            actual = errorCode(
                json = driver.call(
                    name = "kore_dispatch",
                    arguments = Json.parseToJsonElement(string = """{"type":"open","json":{},"screen":42}"""),
                ),
            ),
        )
        assertEquals(
            expected = "stale",
            actual = errorCode(
                json = driver.call(
                    name = "kore_dispatch",
                    arguments = Json.parseToJsonElement(string = """{"type":"open","json":{},"screen":"previous"}"""),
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
        expected = KoreDriverErrorCode.Forbidden,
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
