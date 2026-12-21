package com.keltam.kore.driver

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.keltam.kore.DestinationKind
import com.keltam.kore.DispatcherProvider
import com.keltam.kore.KoreDispatchTimeoutException
import com.keltam.kore.KoreDispatchers
import com.keltam.kore.KoreIntentDecodingException
import com.keltam.kore.KoreIntentValidationException
import com.keltam.kore.KoreIntentViolation
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UiEffect
import com.keltam.kore.UiIntent
import com.keltam.kore.UiState
import com.keltam.kore.driver.first.Panel
import com.keltam.kore.driver.second.Panel as OtherPanel
import com.keltam.kore.navigation.Guard
import com.keltam.kore.navigation.GuardResult
import com.keltam.kore.navigation.KoreDestination
import com.keltam.kore.navigation.KoreDestinationRegistry
import com.keltam.kore.navigation.KoreGraph
import com.keltam.kore.navigation.KoreGuardEntry
import com.keltam.kore.navigation.KoreGuardKey
import com.keltam.kore.navigation.KoreHostKey
import com.keltam.kore.navigation.KoreNavHost
import com.keltam.kore.navigation.KoreNavigation
import com.keltam.kore.navigation.KoreNavigationCause
import com.keltam.kore.navigation.KoreNavigationResult
import com.keltam.kore.navigation.KoreNavigationScope
import com.keltam.kore.navigation.Main
import com.keltam.kore.navigation.MainHost
import com.keltam.kore.navigation.koreDestination
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.serializer
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalTestApi::class, KoreInternalApi::class)
class KoreDriverDesktopTest {
    @AfterTest
    fun closeKoin() {
        stopKoin()
    }

    @Test
    fun givenActiveScreen_whenPlanning_thenUsesOnlyAllowedShortestPathsInSpecOrder() = runComposeUiTest {
        val navigation = startNavigation()
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination<Home>(type = "main")))
        setContent {
            KoreNavigationScope(registry = registry) { KoreNavHost(start = Home) }
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        val spec = """
            {"schemaVersion":4,"modules":[{
              "screens":[
                {"route":{"type":"main"},"viewModel":"Home"},
                {"route":{"type":"b"},"viewModel":"Middle"},
                {"route":{"type":"a"},"viewModel":"Middle"},
                {"route":{"type":"end"},"inputSchema":{"type":"object"}},
                {"route":{"type":"dead"},"viewModel":"Disabled"},
                {"route":{"type":"isolated"}}
              ],
              "viewModels":[
                {"name":"Home","dispatchable":true,"intents":[
                  {"type":"hidden","action":{"driver":false,"navigatesTo":[{"type":"end"}]}},
                  {"type":"choose","action":{"navigatesTo":[{"type":"b"},{"type":"a"},{"type":"dead"}]}},
                  {"type":"alternate","action":{"navigatesTo":[{"type":"a"}]}},
                  {"type":"shortcut","action":{"navigatesTo":[{"type":"end"}]}}
                ]},
                {"name":"Middle","dispatchable":true,"intents":[
                  {"type":"loop","action":{"navigatesTo":[{"type":"main"}]}},
                  {"type":"finish","action":{"navigatesTo":[{"type":"end"}]}}
                ]},
                {"name":"Disabled","dispatchable":false,"intents":[
                  {"type":"skip","action":{"navigatesTo":[{"type":"end"}]}}
                ]}
              ]
            }]}
        """.trimIndent()
        val denied = mutableSetOf<KoreOperation>()
        val driver = KoreDriver(
            navigation = navigation,
            specJson = spec,
        ) { it !in denied }

        suspend fun checkRoute(
            to: String,
            expected: String,
        ) {
            val input = Json.parseToJsonElement(string = """{"to":"$to"}""")
            assertEquals(
                expected = Json.parseToJsonElement(string = expected),
                actual = driver.call(
                    name = "kore_route",
                    arguments = input,
                ),
            )
        }
        assertEquals(
            expected = emptyList(),
            actual = driver.route(to = "main").path,
        )
        assertEquals(
            expected = null,
            actual = driver.route(to = "isolated").path,
        )
        val shortcut = """{"host":"${MainHost.serialName}","screen":"main","intent":"shortcut","to":"end"}"""
        checkRoute(
            to = "end",
            expected = """{"to":"end","direct":true,"inputSchema":{"type":"object"},"path":[$shortcut]}""",
        )
        denied.add(element = KoreOperation.Spec)
        denied.add(element = KoreOperation.Navigate(type = "end"))
        denied.add(
            element = KoreOperation.Dispatch(
                route = "main",
                type = "shortcut",
            ),
        )
        val first = """{"host":"${MainHost.serialName}","screen":"main","intent":"choose","to":"b"}"""
        val last = """{"host":"${MainHost.serialName}","screen":"b","intent":"finish","to":"end"}"""
        checkRoute(
            to = "end",
            expected = """{"to":"end","direct":false,"path":[$first,$last]}""",
        )
        denied.add(element = KoreOperation.Screen(type = "b"))
        assertEquals(
            expected = listOf("choose", "finish"),
            actual = driver.route(to = "end").path?.map { it.intent },
        )
        denied.add(element = KoreOperation.Screen(type = "a"))
        checkRoute(
            to = "end",
            expected = """{"to":"end","direct":false,"path":null}""",
        )
        denied.clear()
        denied.add(element = KoreOperation.Screen(type = "main"))
        checkRoute(
            to = "end",
            expected = """{"to":"end","direct":true,"inputSchema":{"type":"object"},"path":null}""",
        )
    }

    @Test
    fun givenMultipleGraphs_whenPlanning_thenTracksTheHostOfEachDispatch() = runComposeUiTest {
        val navigation = startNavigation()
        val unnamed = object : KoreHostKey {}
        val adaptive = object : KoreGraph(
            host = Panel,
            compactHost = MainHost,
        ) {}
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                destination<Home>(type = "main"),
                destination<PanelHome>(
                    type = "panel",
                    graph = PanelGraph,
                ),
                destination<OtherHome>(
                    type = "adaptive",
                    graph = adaptive,
                ),
                destination<Hidden>(
                    type = "unnamed",
                    graph = object : KoreGraph(host = unnamed) {},
                ),
            ),
        )
        setContent {
            KoreNavigationScope(registry = registry) { KoreNavHost(start = Home) }
        }
        onNodeWithText(text = "main").assertIsDisplayed()

        fun driverVia(middle: String) = KoreDriver(
            navigation = navigation,
            specJson = """
                {"schemaVersion":4,"modules":[{
                  "screens":[{"route":{"type":"main"},"viewModel":"Start"},
                    {"route":{"type":"$middle"},"viewModel":"Middle"},{"route":{"type":"end"}}],
                  "viewModels":[
                    {"name":"Start","dispatchable":true,"intents":[
                      {"type":"open","action":{"navigatesTo":[{"type":"$middle"}]}}]},
                    {"name":"Middle","dispatchable":true,"intents":[
                      {"type":"finish","action":{"navigatesTo":[{"type":"end"}]}}]}
                  ]
                }]}
            """.trimIndent(),
        )

        suspend fun KoreDriver.toolPath() = call(
            name = "kore_route",
            arguments = Json.parseToJsonElement(string = """{"to":"end"}"""),
        ).jsonObject["path"]

        val panel = driverVia(middle = "panel")
        assertEquals(
            expected = listOf(MainHost, Panel),
            actual = panel.route(to = "end").path?.map { it.host },
        )
        assertEquals(
            expected = listOf(MainHost.serialName, Panel::class.qualifiedName),
            actual = panel.toolPath()?.jsonArray?.map { it.jsonObject.string(key = "host") },
        )
        val ambiguous = driverVia(middle = "adaptive")
        assertNull(actual = ambiguous.route(to = "end").path)
        assertEquals(
            expected = 1,
            actual = ambiguous.route(to = "adaptive").path?.size,
        )
        val anonymous = driverVia(middle = "unnamed")
        assertSame(
            expected = unnamed,
            actual = anonymous
                .route(to = "end")
                .path
                ?.last()
                ?.host,
        )
        assertEquals(
            expected = JsonNull,
            actual = anonymous.toolPath(),
        )
    }

    @Test
    fun givenNoLocalModel_whenResolvingAcrossModules_thenRequiresOneDeclaration() = runComposeUiTest {
        val navigation = startNavigation()
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination<Home>(type = "main")))
        setContent {
            KoreNavigationScope(registry = registry) { KoreNavHost(start = Home) }
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        val screens = """{"screens":[{"route":{"type":"main"},"viewModel":"Model"},{"route":{"type":"end"}}]}"""
        val models = """
            {"viewModels":[{"name":"Model","description":"","dispatchable":true,"uiState":{"name":"State","fields":[]},
             "intents":[{"type":"open","action":{"navigatesTo":[{"type":"end"}]}}]}]}
        """.trimIndent()

        fun driver(modules: String) = KoreDriver(
            navigation = navigation,
            specJson = """{"schemaVersion":4,"modules":[$modules]}""",
        )

        suspend fun KoreDriver.active() = call(name = "kore_screen")
            .jsonObject
            .objects(key = "screens")
            .single()

        suspend fun KoreDriver.filteredModels() = call(name = "kore_spec")
            .jsonObject
            .objects(key = "modules")
            .flatMap { it.objects(key = "viewModels") }

        suspend fun KoreDriver.open() = dispatch(
            type = "open",
            json = """{"stay":true}""",
        ).error

        val unique = driver(modules = "$screens,$models")
        val screen = unique.active()
        assertEquals(
            expected = "State",
            actual = screen.obj(key = "stateShape")?.string(key = "name"),
        )
        assertEquals(
            expected = "open",
            actual = screen.objects(key = "intents").single().string(key = "type"),
        )
        assertEquals(
            expected = Json.parseToJsonElement(string = models).jsonObject.objects(key = "viewModels"),
            actual = unique.filteredModels(),
        )
        assertEquals(
            expected = "open",
            actual = unique
                .route(to = "end")
                .path
                ?.single()
                ?.intent,
        )
        assertNull(actual = unique.open())

        val ambiguous = driver(modules = "$models,$screens,$models")
        val unresolved = ambiguous.active()
        assertNull(actual = unresolved.obj(key = "stateShape"))
        assertTrue(actual = unresolved.objects(key = "intents").isEmpty())
        assertTrue(actual = ambiguous.filteredModels().all { it.objects(key = "intents").isEmpty() })
        assertNull(actual = ambiguous.route(to = "end").path)
        assertEquals(
            expected = KoreDriverErrorCode.UnknownIntent,
            actual = ambiguous.open()?.code,
        )
    }

    @Test
    fun givenSameModelNameInTwoModules_whenResolvingIntents_thenUsesTheScreenModule() = runComposeUiTest {
        val navigation = startNavigation()
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination<Home>(type = "main")))
        setContent {
            KoreNavigationScope(registry = registry) { KoreNavHost(start = Home) }
        }
        onNodeWithText(text = "main").assertIsDisplayed()

        fun moduleFor(
            route: String,
            intent: String,
        ) = """
            {"screens":[{"route":{"type":"$route"},"viewModel":"Model"},{"route":{"type":"$intent"}}],
             "viewModels":[{"name":"Model","description":"","dispatchable":true,"intents":[
               {"type":"$intent","action":{"navigatesTo":[{"type":"$intent"}]}}]}]}
            """.trimIndent()

        val home = moduleFor(
            route = "main",
            intent = "open",
        )
        val other = moduleFor(
            route = "other",
            intent = "secret",
        )
        for (modules in listOf("$home,$other", "$other,$home")) {
            var hideOther = false
            val source = """{"schemaVersion":4,"modules":[$modules]}"""
            val driver = KoreDriver(
                navigation = navigation,
                specJson = source,
            ) {
                !hideOther || it != KoreOperation.Screen(type = "other")
            }
            assertEquals(
                expected = Json.parseToJsonElement(string = source),
                actual = driver.spec(),
            )
            hideOther = true
            val filtered = driver.call(name = "kore_spec").jsonObject.objects(key = "modules")
            val model = filtered.flatMap { it.objects(key = "viewModels") }.single()
            assertEquals(
                expected = "open",
                actual = model.objects(key = "intents").single().string(key = "type"),
            )
            val screen = driver
                .call(name = "kore_screen")
                .jsonObject
                .objects(key = "screens")
                .single()
            assertEquals(
                expected = "open",
                actual = screen.objects(key = "intents").single().string(key = "type"),
            )
            assertEquals(
                expected = "open",
                actual = driver
                    .route(to = "open")
                    .path
                    ?.single()
                    ?.intent,
            )
            assertNull(actual = driver.route(to = "secret").path)
            assertEquals(
                expected = KoreDriverErrorCode.UnknownIntent,
                actual = driver
                    .dispatch(
                        type = "secret",
                        json = "{}",
                    ).error
                    ?.code,
            )
            assertNull(
                actual = driver
                    .dispatch(
                        type = "open",
                        json = """{"stay":true}""",
                    ).error,
            )
        }
    }

    @Test
    fun givenDuplicateIntents_whenCheckingAccess_thenOnlyTheFirstDeclarationCounts() = runComposeUiTest {
        val navigation = startNavigation()
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination<Home>(type = "main")))
        setContent {
            KoreNavigationScope(registry = registry) { KoreNavHost(start = Home) }
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        val first = """{"type":"open","action":{"navigatesTo":[{"type":"a"}]}}"""
        val driver = KoreDriver(
            navigation = navigation,
            specJson = """
                {"schemaVersion":4,"modules":[{
                  "screens":[{"route":{"type":"main"},"viewModel":"Model"},
                    {"route":{"type":"a"}},{"route":{"type":"b"}}],
                  "viewModels":[{"name":"Model","dispatchable":true,"intents":[
                    {"type":"blocked","action":{"driver":false}},
                    {"type":"blocked","action":{"navigatesTo":[{"type":"b"}]}},
                    $first,$first,{"type":"open","action":{"navigatesTo":[{"type":"b"}]}}
                  ]}]
                }]}
            """.trimIndent(),
        )
        val screen = driver
            .call(name = "kore_screen")
            .jsonObject
            .objects(key = "screens")
            .single()
        val intent = screen.objects(key = "intents").single()
        assertEquals(
            expected = "open",
            actual = intent.string(key = "type"),
        )
        assertEquals(
            expected = "a",
            actual = intent.objects(key = "navigatesTo").single().string(key = "type"),
        )
        assertEquals(
            expected = KoreDriverErrorCode.Forbidden,
            actual = driver
                .dispatch(
                    type = "blocked",
                    json = "{}",
                ).error
                ?.code,
        )
        assertEquals(
            expected = "open",
            actual = driver
                .route(to = "a")
                .path
                ?.single()
                ?.intent,
        )
        assertNull(actual = driver.route(to = "b").path)
        val module = driver
            .call(name = "kore_spec")
            .jsonObject
            .objects(key = "modules")
            .single()
        assertEquals(
            expected = first,
            actual = module
                .objects(key = "viewModels")
                .single()
                .objects(key = "intents")
                .single()
                .toString(),
        )
    }

    // Wire snapshots, one line per operation. Only the entry ID varies.
    @Test
    fun givenSpecVariants_whenReadingDriver_thenMatchesFilteredWireText() = runComposeUiTest {
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination<Home>(type = "main")))
        val navigation = startNavigation()
        setContent {
            KoreNavigationScope(registry = registry) { KoreNavHost(start = Home) }
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        val active = checkNotNull(value = navigation.activeScreenId(host = MainHost))
        val directory = File("src/desktopTest/resources/driver")
        val inputs = directory.listFiles().orEmpty().filter { it.name.endsWith(suffix = ".input.json") }
        assertTrue(actual = inputs.isNotEmpty())
        for (input in inputs) {
            val driver = KoreDriver(
                navigation = navigation,
                specJson = input.readText(),
            )
            val name = input.name.removeSuffix(suffix = ".input.json")
            val expected = directory.resolve(relative = "$name.expected.jsonl").readLines()
            val screen = Json
                .parseToJsonElement(string = expected.first())
                .jsonObject
                .objects(key = "screens")
                .single()
            val recorded = screen.string(key = "screen")
            val screens = if (recorded == null) {
                expected.first()
            } else {
                expected.first().replace(
                    oldValue = """"screen":"$recorded"""",
                    newValue = """"screen":"$active"""",
                )
            }
            assertEquals(
                expected = listOf(element = screens) + expected.drop(n = 1),
                actual = listOf(
                    driver.call(name = "kore_screen").toString(),
                    driver.call(name = "kore_spec").toString(),
                    Json.encodeToString(value = driver.tools()),
                ),
                message = name,
            )
        }
    }

    @Test
    fun givenMissingViewModel_whenInspecting_thenShowsOnlyShapeAndNoIntents() = runComposeUiTest {
        val driver = KoreDriver(
            navigation = startNavigation(),
            specJson = driverSpec,
        )
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                element = destination<Home>(
                    type = "main",
                    modelRegistered = false,
                ),
            ),
        )
        setContent {
            KoreNavHost(
                start = Home,
                registry = registry,
            )
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        val entry = assertIs<KoreDriverScreen.Visible>(value = driver.screens().single())
        val state = assertIs<KoreDriverState.Unavailable>(value = entry.state)
        assertNull(actual = state.error)
        assertEquals(
            expected = "State",
            actual = state.shape?.string(key = "name"),
        )
        assertTrue(actual = entry.intents.isEmpty())

        suspend fun path(to: String) = driver
            .call(
                name = "kore_route",
                arguments = Json.parseToJsonElement(string = """{"to":"$to"}"""),
            ).jsonObject["path"]
        assertEquals(
            expected = JsonNull,
            actual = path(to = "target"),
        )
        assertEquals(
            expected = JsonArray(content = emptyList()),
            actual = path(to = "main"),
        )
        val result = driver.dispatch(
            type = "open",
            json = "{}",
        )
        assertIs<KoreDriverDispatchResult.Rejected>(value = result)
        assertEquals(
            expected = KoreDriverErrorCode.Unavailable,
            actual = result.error.code,
        )
        val screen = driver
            .call(name = "kore_screen")
            .jsonObject
            .objects(key = "screens")
            .single()
        assertEquals(
            expected = JsonPrimitive(value = false),
            actual = screen["stateAvailable"],
        )
        assertEquals(
            expected = "[]",
            actual = screen["intents"].toString(),
        )
    }

    @Test
    fun givenMultipleHosts_whenStateGetterFails_thenOnlyThatStateIsUnavailable() =
        checkUnavailableState(failure = IllegalStateException("State read failed")) { stateReadFailure = it }

    @Test
    fun givenMultipleHosts_whenStateGetterThrowsCancellation_thenOnlyThatStateIsUnavailable() =
        checkUnavailableState(failure = CancellationException("State dependency cancelled")) { stateReadFailure = it }

    @Test
    fun givenMultipleHosts_whenEncoderThrowsCancellation_thenOnlyThatStateIsUnavailable() = checkUnavailableState(
        failure = CancellationException("Encoder dependency cancelled"),
    ) { failure -> bindDriverState { throw failure } }

    private fun checkUnavailableState(
        failure: Throwable,
        configure: Model.(Throwable) -> Unit,
    ) = runComposeUiTest {
        val navigation = startNavigation()
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
        )
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                destination<Home>(type = "main"),
                destination<PanelHome>(
                    type = "panel",
                    graph = PanelGraph,
                ),
            ),
        )
        setContent {
            KoreNavigationScope(registry = registry) {
                Row {
                    KoreNavHost(start = Home)
                    KoreNavHost(
                        start = PanelHome,
                        host = Panel,
                    )
                }
            }
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        onNodeWithText(text = "panel").assertIsDisplayed()
        val before = driver
            .call(name = "kore_screen")
            .jsonObject
            .getValue(key = "screens")
            .jsonArray
        val model = assertIs<Model>(value = navigation.activeScreen(host = MainHost)?.viewModel)
        model.configure(failure)
        val screens = driver.screens()
        val main = assertIs<KoreDriverScreen.Visible>(value = screens.single { it.host == MainHost })
        val panel = assertIs<KoreDriverScreen.Visible>(value = screens.single { it.host == Panel })
        val unavailable = assertIs<KoreDriverState.Unavailable>(value = main.state)
        assertSame(
            expected = failure,
            actual = unavailable.error,
        )
        assertIs<KoreDriverState.Encoded>(value = panel.state)
        val expected = before.map { entry ->
            if (entry.jsonObject.string(key = "host") == MainHost.serialName) {
                JsonObject(
                    content = entry.jsonObject + mapOf(
                        "stateAvailable" to JsonPrimitive(value = false),
                        "state" to JsonNull,
                    ),
                )
            } else {
                entry
            }
        }
        assertEquals(
            expected = """{"screens":${JsonArray(content = expected)}}""",
            actual = driver.call(name = "kore_screen").toString(),
        )
    }

    @Test
    fun givenEncodingFailure_whenInspectingAndDispatching_thenPreservesToolErrors() = runComposeUiTest {
        val navigation = startNavigation()
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
        )
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination<Home>(type = "main")))
        setContent {
            KoreNavHost(
                start = Home,
                registry = registry,
            )
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        val model = assertIs<Model>(value = navigation.activeScreen(host = MainHost)?.viewModel)
        val entry = assertIs<KoreDriverScreen.Visible>(value = driver.screens().single())
        val id = JsonPrimitive(value = entry.screen)
        val shape = """"stateShape":{"name":"State","fields":[]}"""
        val validation = driver.call(
            name = "kore_dispatch",
            arguments = Json.parseToJsonElement(string = """{"type":"open","json":{"value":0},"screen":$id}"""),
        )
        assertEquals(
            expected = """{"stateAvailable":true,"state":{},$shape,"effects":[],"navigation":[],"error":""" +
                """{"code":"validation","message":"Intent 'open' violates its constraints: /value: Must be positive"}}""",
            actual = validation.toString(),
        )
        model.bindDriverState { "null" }
        val encoded = assertIs<KoreDriverScreen.Visible>(value = driver.screens().single()).state
        assertIs<KoreDriverState.Encoded>(value = encoded)
        assertEquals(
            expected = JsonNull,
            actual = encoded.value,
        )
        model.bindDriverState { error(message = "Bad state") }
        val visible = assertIs<KoreDriverScreen.Visible>(value = driver.screens().single())
        val unavailable = assertIs<KoreDriverState.Unavailable>(value = visible.state)
        assertEquals(
            expected = "Bad state",
            actual = unavailable.error?.message,
        )
        val failure = """{"code":"execution","message":"Bad state"}"""
        assertEquals(
            expected = """{"error":$failure}""",
            actual = driver.call(name = "kore_screen").toString(),
        )
        val handled = driver.dispatch(
            type = "open",
            json = """{"stay":true}""",
        )
        assertIs<KoreDriverDispatchResult.Handled>(value = handled)
        assertIs<KoreDriverState.Unavailable>(value = handled.state)
        assertEquals(
            expected = KoreDriverErrorCode.Execution,
            actual = handled.error?.code,
        )
        assertEquals(
            expected = handled.state.error,
            actual = handled.error?.cause,
        )
        assertEquals(
            expected = """{"stateAvailable":false,"state":null,$shape,"effects":[],"navigation":[],"error":$failure}""",
            actual = driver
                .call(
                    name = "kore_dispatch",
                    arguments = Json.parseToJsonElement(
                        string = """{"type":"open","json":{"stay":true},"screen":$id}""",
                    ),
                ).toString(),
        )
        model.bindDriverState {
            throw KoreDriverException(
                code = KoreDriverErrorCode.Forbidden,
                message = "Bad state",
            )
        }
        val failedEncoding = driver.dispatch(
            type = "open",
            json = """{"stay":true}""",
        )
        assertIs<KoreDriverDispatchResult.Handled>(value = failedEncoding)
        assertEquals(
            expected = KoreDriverErrorCode.Execution,
            actual = failedEncoding.error?.code,
        )
        assertEquals(
            expected = """{"stateAvailable":false,"state":null,$shape,"effects":[],"navigation":[],"error":""" +
                """{"code":"execution","message":"Bad state"}}""",
            actual = driver
                .call(
                    name = "kore_dispatch",
                    arguments = Json.parseToJsonElement(
                        string = """{"type":"open","json":{"stay":true},"screen":$id}""",
                    ),
                ).toString(),
        )
        val timed = driver.dispatch(
            type = "open",
            json = """{"wait":true}""",
            timeout = 200.milliseconds,
        )
        assertIs<KoreDriverDispatchResult.Handled>(value = timed)
        assertEquals(
            expected = KoreDriverErrorCode.TimeoutRunning,
            actual = timed.error?.code,
        )
    }

    @Test
    fun givenVisibleRoute_whenNavigatingAndGoingBack_thenPreservesToolWireText() = runComposeUiTest {
        val driver = KoreDriver(
            navigation = startNavigation(),
            specJson = driverSpec,
        )
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination<Home>(type = "main")))
        setContent {
            KoreNavHost(
                start = Home,
                registry = registry,
            )
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        val route = """{"type":"main","arguments":{}}"""
        val success = """{"status":"navigated","route":$route}"""
        assertEquals(
            expected = success,
            actual = driver
                .call(
                    name = "kore_navigate",
                    arguments = Json.parseToJsonElement(string = """{"type":"main","json":{}}"""),
                ).toString(),
        )
        val event = driver.history().first().single()
        assertEquals(
            expected = """[{"host":"com.keltam.kore.navigation.MainHost","from":$route,"to":$route,""" +
                """"cause":"Text","moment":"${event.moment}"}]""",
            actual = driver.call(name = "kore_history").toString(),
        )
        assertEquals(
            expected = success,
            actual = driver.call(name = "kore_back").toString(),
        )
        val unknown = driver.navigate(
            type = "missing",
            json = "{}",
        )
        assertEquals(
            expected = KoreDriverErrorCode.UnknownRoute,
            actual = unknown.error?.code,
        )
        assertEquals(
            expected = """{"error":{"code":"unknown_route","message":"The requested route is not registered"}}""",
            actual = driver
                .call(
                    name = "kore_navigate",
                    arguments = Json.parseToJsonElement(string = """{"type":"missing","json":{}}"""),
                ).toString(),
        )
    }

    @Test
    fun givenHistoryCollector_whenPolicyChanges_thenFiltersDuplicatesAndStopsOnDenial() = runComposeUiTest {
        val navigation = startNavigation()
        var visible = false
        var allowed = true
        var checks = 0
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
            policy = KoreDriverPolicy {
                when (it) {
                    KoreOperation.History -> {
                        checks++
                        allowed
                    }
                    is KoreOperation.Screen -> visible
                    else -> true
                }
            },
        )
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination<Home>(type = "main")))
        setContent {
            KoreNavHost(
                start = Home,
                registry = registry,
            )
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        withContext(context = Dispatchers.Main.immediate) {
            val sizes = mutableListOf<Int>()
            val collector = launch(start = CoroutineStart.UNDISPATCHED) {
                assertForbidden(
                    error = assertFailsWith<KoreDriverException> {
                        driver.history().collect { events -> sizes.add(element = events.size) }
                    },
                )
            }
            navigation.navigate(
                type = "main",
                json = "{}",
            )
            yield()
            assertEquals(
                expected = 2,
                actual = checks,
            )
            assertEquals(
                expected = listOf(element = 0),
                actual = sizes,
            )
            visible = true
            navigation.back(host = MainHost)
            yield()
            assertEquals(
                expected = listOf(0, 2),
                actual = sizes,
            )
            allowed = false
            navigation.navigate(
                type = "main",
                json = "{}",
            )
            collector.join()
            assertEquals(
                expected = listOf(0, 2),
                actual = sizes,
            )
        }
    }

    @Test
    fun givenMultipleHosts_whenDispatchingToOne_thenReportsTheRedirectedNavigation() = runComposeUiTest {
        var redirect: Any? = null
        var allowTarget = true
        var allowDispatch = true
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                destination<Home>(type = "main"),
                destination<PanelHome>(
                    type = "panel",
                    graph = PanelGraph,
                ),
                destination<OtherHome>(
                    type = "other",
                    graph = OtherGraph,
                ),
                destination<Protected>(
                    type = "protected",
                    graph = PanelGraph,
                    guarded = true,
                ),
                destination<Target>(
                    type = "target",
                    graph = PanelGraph,
                ),
                destination<Hidden>(type = "hidden"),
            ),
            guards = listOf(
                element = KoreGuardEntry(key = Access::class) {
                    Guard { redirect?.let { GuardResult.Redirect(route = it) } ?: GuardResult.Allow }
                },
            ),
        )
        val koin = startKoin {
            modules(
                modules = module {
                    viewModel { Model(handle = get()) }
                    single { KoreNavigation() }
                    single<KoreDriverPolicy> {
                        KoreDriverPolicy {
                            when (it) {
                                is KoreOperation.Dispatch -> allowDispatch
                                is KoreOperation.Screen -> it.type != "target" || allowTarget
                                else -> true
                            }
                        }
                    }
                    single {
                        KoreDriver(
                            navigation = get(),
                            specJson = driverSpec,
                            policy = getOrNull(),
                        )
                    }
                },
            )
        }.koin
        val driver = koin.get<KoreDriver>()
        val navigation = koin.get<KoreNavigation>()
        setContent {
            KoreNavigationScope(registry = registry) {
                Row {
                    KoreNavHost(start = Home)
                    KoreNavHost(
                        start = PanelHome,
                        host = Panel,
                    )
                    KoreNavHost(
                        start = OtherHome,
                        host = OtherPanel,
                    )
                }
            }
            KoreNavHost(
                start = Hidden,
                registry = registry,
            )
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        onNodeWithText(text = "panel").assertIsDisplayed()
        val screens = driver
            .call(name = "kore_screen")
            .jsonObject
            .getValue(key = "screens")
            .jsonArray
            .associateBy { it.jsonObject["host"] }
        val panelName = "com.keltam.kore.driver.first.Panel"
        val otherName = "com.keltam.kore.driver.second.Panel"
        assertEquals(
            expected = JsonArray(content = emptyList()),
            actual = driver
                .call(
                    name = "kore_route",
                    arguments = Json.parseToJsonElement(string = """{"host":"$panelName","to":"panel"}"""),
                ).jsonObject["path"],
        )
        assertEquals(
            expected = setOf(MainHost.serialName, panelName, otherName).map { JsonPrimitive(value = it) }.toSet(),
            actual = screens.keys,
        )
        val entry = assertIs<KoreDriverScreen.Visible>(value = driver.screens().single { it.host == Panel })
        assertEquals(
            expected = panelName,
            actual = driver.driverName(host = entry.host),
        )
        assertEquals(
            expected = "panel",
            actual = entry.route.type,
        )
        assertEquals(
            expected = "Side panel",
            actual = entry.description,
        )
        assertIs<KoreDriverState.Encoded>(value = entry.state)
        val open = entry.intents.single()
        assertEquals(
            expected = "open",
            actual = open.type,
        )
        assertEquals(
            expected = "Protected panel",
            actual = open.navigatesTo.first().description,
        )
        val panel = screens.getValue(key = JsonPrimitive(value = panelName)).jsonObject
        assertEquals(
            expected = "other",
            actual = screens
                .getValue(key = JsonPrimitive(value = otherName))
                .jsonObject
                .obj(key = "route")
                ?.string(key = "type"),
        )
        val otherScreen = screens.getValue(key = JsonPrimitive(value = otherName)).jsonObject.getValue(key = "screen")
        assertEquals(
            expected = "forbidden",
            actual = errorCode(
                json = driver.call(
                    name = "kore_dispatch",
                    arguments = Json.parseToJsonElement(
                        string = """{"type":"secret","json":{},"host":"$otherName","screen":$otherScreen}""",
                    ),
                ),
            ),
        )
        assertEquals(
            expected = "execution",
            actual = errorCode(
                json = driver.call(
                    name = "kore_back",
                    arguments = Json.parseToJsonElement(string = """{"host":"$otherName"}"""),
                ),
            ),
        )
        val toolsBefore = driver.tools()
        assertEquals(
            expected = JsonPrimitive(value = "Side panel"),
            actual = panel["description"],
        )
        assertNull(actual = screens.getValue(key = JsonPrimitive(value = otherName)).jsonObject["description"])
        assertEquals(
            expected = JsonPrimitive(value = true),
            actual = panel["stateAvailable"],
        )
        val intent = panel
            .getValue(key = "intents")
            .jsonArray
            .single()
            .jsonObject
        val destinations = intent.objects(key = "navigatesTo")
        assertEquals(
            expected = listOf("protected", "target"),
            actual = destinations.map { it.string(key = "type") },
        )
        val destination = destinations.first()
        assertEquals(
            expected = "protected",
            actual = destination.string(key = "type"),
        )
        assertEquals(
            expected = "Protected panel",
            actual = destination.string(key = "description"),
        )
        assertEquals(
            expected = JsonPrimitive(value = "open"),
            actual = intent["type"],
        )
        assertEquals(
            expected = JsonPrimitive(value = "Open the protected panel"),
            actual = intent["description"],
        )

        assertForbidden(
            error = driver
                .dispatch(
                    type = "secret",
                    json = "{}",
                    host = Panel,
                ).error
                ?.cause,
        )
        assertEquals(
            expected = "forbidden",
            actual = errorCode(
                json = driver.call(
                    name = "kore_dispatch",
                    arguments = Json.parseToJsonElement(
                        string = """{"type":"secret","json":{},"host":"$panelName","screen":${panel.getValue(
                            key = "screen",
                        )}}""",
                    ),
                ),
            ),
        )
        allowDispatch = false
        assertForbidden(
            error = driver
                .dispatch(
                    type = "open",
                    json = "{}",
                    host = Panel,
                ).error
                ?.cause,
        )
        allowDispatch = true

        suspend fun rejected(
            type: String,
            json: String,
            code: KoreDriverErrorCode,
        ): KoreDriverError {
            val result = driver.dispatch(
                type = type,
                json = json,
                host = Panel,
            )
            assertIs<KoreDriverDispatchResult.Rejected>(value = result)
            assertEquals(
                expected = code,
                actual = result.error.code,
            )
            return result.error
        }
        rejected(
            type = "missing",
            json = "{}",
            code = KoreDriverErrorCode.UnknownIntent,
        )
        rejected(
            type = "secret",
            json = "{}",
            code = KoreDriverErrorCode.Forbidden,
        )
        val decoding = rejected(
            type = "open",
            json = "{",
            code = KoreDriverErrorCode.Decoding,
        )
        assertIs<KoreIntentDecodingException>(value = decoding.cause)
        assertEquals(
            expected = "Invalid JSON (type: open)",
            actual = decoding.message,
        )
        val validation = rejected(
            type = "open",
            json = """{"value":0}""",
            code = KoreDriverErrorCode.Validation,
        )
        assertIs<KoreIntentValidationException>(value = validation.cause)
        assertEquals(
            expected = "Intent 'open' violates its constraints: /value: Must be positive",
            actual = validation.message,
        )
        val execution = driver.dispatch(
            type = "open",
            json = """{"fail":true}""",
            host = Panel,
        )
        assertIs<KoreDriverDispatchResult.Handled>(value = execution)
        assertEquals(
            expected = KoreDriverErrorCode.Execution,
            actual = execution.error?.code,
        )
        assertIs<IllegalStateException>(value = execution.error?.cause)
        assertEquals(
            expected = "Test action failed",
            actual = execution.error?.message,
        )

        redirect = Target
        val dispatch = driver.dispatch(
            type = "open",
            json = "{}",
            host = Panel,
        )
        assertIs<KoreDriverDispatchResult.Handled>(value = dispatch)
        assertNull(actual = dispatch.error)
        assertEquals(
            expected = JsonPrimitive(value = 1),
            actual = assertIs<KoreDriverState.Encoded>(value = dispatch.state).value.jsonObject["count"],
        )
        assertEquals(
            expected = listOf(element = Changed),
            actual = dispatch.effects.map { it.effect },
        )
        assertEquals(
            expected = KoreOrderStatus.Redirected,
            actual = dispatch.navigation.single().status,
        )
        onNodeWithText(text = "target").assertIsDisplayed()
        assertEquals(
            expected = KoreNavigationCause.GuardRedirect,
            actual = driver
                .history()
                .first()
                .single()
                .cause,
        )
        assertEquals(
            expected = Panel,
            actual = driver
                .history()
                .first()
                .single()
                .host,
        )
        assertEquals(
            expected = toolsBefore,
            actual = driver.tools(),
        )

        redirect = null
        assertIs<KoreNavigationResult.Navigated>(
            value = driver
                .navigate(
                    type = "protected",
                    json = "{}",
                ).outcome,
        )
        onNodeWithText(text = "protected").assertIsDisplayed()
        assertIs<KoreNavigationResult.Navigated>(
            value = driver
                .navigate(
                    type = "panel",
                    json = "{}",
                ).outcome,
        )
        onNodeWithText(text = "panel").assertIsDisplayed()
        redirect = Target
        assertEquals(
            expected = Target,
            actual = assertIs<KoreNavigationResult.Navigated>(value = driver.back(host = Panel).outcome).route,
        )
        assertEquals(
            expected = KoreNavigationCause.GuardRedirect,
            actual = driver
                .history()
                .first()
                .last()
                .cause,
        )
        assertIs<KoreNavigationResult.Navigated>(
            value = driver
                .navigate(
                    type = "panel",
                    json = "{}",
                ).outcome,
        )
        onNodeWithText(text = "panel").assertIsDisplayed()
        assertEquals(
            expected = Target,
            actual = assertIs<KoreNavigationResult.Navigated>(value = driver.back(host = Panel).outcome).route,
        )
        assertEquals(
            expected = KoreNavigationCause.Back,
            actual = driver
                .history()
                .first()
                .last()
                .cause,
        )
        assertEquals(
            expected = JsonPrimitive(value = 4),
            actual = driver.spec()["schemaVersion"],
        )

        // An allowed intent can request a route hidden by the policy.
        redirect = null
        driver.navigate(
            type = "panel",
            json = "{}",
        )
        allowTarget = false
        onNodeWithText(text = "panel").assertIsDisplayed()
        val filtered = driver
            .call(name = "kore_screen")
            .jsonObject
            .objects(key = "screens")
            .single { it.string(key = "host") == panelName }
        val targets = filtered.objects(key = "intents").single().objects(key = "navigatesTo")
        assertEquals(
            expected = listOf(element = destination),
            actual = targets,
        )
        val source = assertIs<Model>(value = navigation.activeScreen(host = Panel)?.viewModel)
        var encodedEffect = false
        source.bindDriverEffect {
            encodedEffect = true
            """{"private":true}"""
        }
        val excludedDispatch = driver.dispatch(
            type = "open",
            json = """{"hidden":true,"failAfterNavigation":true}""",
            host = Panel,
        )
        assertIs<KoreDriverDispatchResult.Handled>(value = excludedDispatch)
        assertIs<KoreDriverState.Excluded>(value = excludedDispatch.state)
        assertIs<KoreDriverEffectContent.Excluded>(value = excludedDispatch.effects.single().content)
        assertTrue(actual = !encodedEffect)
        assertEquals(
            expected = """[{"type":"Changed"}]""",
            actual = excludedDispatch.toDriverJson(driver = driver).getValue(key = "effects").toString(),
        )
        assertEquals(
            expected = listOf(element = Changed),
            actual = excludedDispatch.effects.map { it.effect },
        )
        assertEquals(
            expected = "execution",
            actual = excludedDispatch.error?.code?.wire,
        )
        assertEquals(
            expected = "Failure after queuing navigation",
            actual = excludedDispatch.error?.message,
        )
        assertNull(actual = excludedDispatch.navigation.single().command)
        assertEquals(
            expected = KoreOrderStatus.Applied,
            actual = excludedDispatch.navigation.single().status,
        )
        assertExcludedScreen(
            driver = driver,
            host = panelName,
        )
        assertForbidden(
            error = driver
                .dispatch(
                    type = "open",
                    json = "{}",
                    host = Panel,
                ).error
                ?.cause,
        )

        // Redirects preserve the success status and hide the final destination.
        redirect = Hidden
        assertTrue(
            actual = driver
                .navigate(
                    type = "protected",
                    json = "{}",
                ).excluded,
        )
        assertExcludedScreen(
            driver = driver,
            host = MainHost.serialName,
        )
        val excludedJson = driver
            .call(
                name = "kore_navigate",
                arguments = Json.parseToJsonElement(string = """{"type":"protected","json":{}}"""),
            ).jsonObject
        assertEquals(
            expected = setOf("status", "excluded"),
            actual = excludedJson.keys,
        )
        assertEquals(
            expected = JsonPrimitive(value = true),
            actual = excludedJson["excluded"],
        )

        // Back can return to an entry the policy excluded after it was mounted.
        redirect = null
        allowTarget = true
        assertIs<KoreNavigationResult.Navigated>(
            value = driver
                .navigate(
                    type = "target",
                    json = "{}",
                ).outcome,
        )
        assertIs<KoreNavigationResult.Navigated>(
            value = driver
                .navigate(
                    type = "panel",
                    json = "{}",
                ).outcome,
        )
        allowTarget = false
        assertTrue(actual = driver.back(host = Panel).excluded)
        assertExcludedScreen(
            driver = driver,
            host = panelName,
        )
        assertTrue(actual = navigation.activeHosts().contains(element = Panel))
    }

    @Test
    fun givenUndescribedIntents_whenDescribingDispatch_thenNamesOnlyVisibleIntents() = runComposeUiTest {
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination<Home>(type = "main")))
        val navigation = startNavigation()
        val spec = """
            {"schemaVersion":3,"modules":[{
                "screens":[{"route":{"type":"main"},"viewModel":"Model"}],
                "viewModels":[{"name":"Model","dispatchable":true,"intents":[
                    {"type":"open","action":{"description":"Previous"}},
                    {"type":"close","description":"  ","action":{}},
                    {"type":"secret","action":{"driver":false}}
                ]}]
            }]}
        """.trimIndent()
        val driver = KoreDriver(
            navigation = navigation,
            specJson = spec,
        )
        setContent {
            KoreNavigationScope(registry = registry) { KoreNavHost(start = Home) }
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        val screen = driver.screenId()

        suspend fun describe(type: String): String {
            val arguments = Json
                .parseToJsonElement(string = """{"type":"$type","json":{},"screen":$screen}""")
                .jsonObject
            return driver.toolDescription(
                name = "kore_dispatch",
                arguments = arguments,
            )
        }

        assertEquals(
            expected = "Execute the `open` intent.",
            actual = describe(type = "open"),
        )
        assertEquals(
            expected = "Execute the `close` intent.",
            actual = describe(type = "close"),
        )
        val generic = driver.tools().single { it.name == "kore_dispatch" }.description
        assertEquals(
            expected = generic,
            actual = describe(type = "secret"),
        )
        assertEquals(
            expected = generic,
            actual = describe(type = "unknown"),
        )
    }

    @Test
    fun givenMalformedDispatch_whenDescribingIt_thenUsesTheGenericDescription() = runComposeUiTest {
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination<Home>(type = "main")))
        val navigation = startNavigation()
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
        )
        setContent {
            KoreNavigationScope(registry = registry) { KoreNavHost(start = Home) }
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        val screen = driver.screenId()
        val valid = Json.parseToJsonElement(string = """{"type":"open","json":{},"screen":$screen}""").jsonObject
        assertEquals(
            expected = "Open the protected panel",
            actual = driver.toolDescription(
                name = "kore_dispatch",
                arguments = valid,
            ),
        )

        val generic = driver.tools().single { it.name == "kore_dispatch" }.description
        val invalid = listOf(
            valid - "json",
            valid + ("json" to JsonPrimitive(value = "{}")),
            valid + ("extra" to JsonPrimitive(value = true)),
            valid + ("host" to JsonPrimitive(value = false)),
        )
        for (arguments in invalid.map(transform = ::JsonObject)) {
            assertEquals(
                expected = "invalid_arguments",
                actual = errorCode(
                    json = driver.call(
                        name = "kore_dispatch",
                        arguments = arguments,
                    ),
                ),
            )
            assertEquals(
                expected = generic,
                actual = driver.toolDescription(
                    name = "kore_dispatch",
                    arguments = arguments,
                ),
            )
        }
    }

    @Test
    fun givenReplacedScreenOnSameRoute_whenDispatchingToIt_thenReturnsStale() = runComposeUiTest {
        val queue = TestCoroutineScheduler()
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination<Home>(type = "main")))
        val koin = startKoin {
            modules(
                modules = module {
                    single { KoreNavigation() }
                    viewModel {
                        val previous = KoreDispatchers.provider
                        KoreDispatchers.provider = object : DispatcherProvider {
                            override val main = StandardTestDispatcher(scheduler = queue)
                        }
                        try {
                            Model(handle = get())
                        } finally {
                            KoreDispatchers.provider = previous
                        }
                    }
                },
            )
        }.koin
        val navigation = koin.get<KoreNavigation>()
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
        )
        setContent {
            KoreNavHost(
                start = Home,
                registry = registry,
            )
        }
        onNodeWithText(text = "main").assertIsDisplayed()

        val first = driver.screenId()
        assertIs<KoreNavigationResult.Navigated>(
            value = driver
                .navigate(
                    type = "main",
                    json = "{}",
                ).outcome,
        )
        onNodeWithText(text = "main").assertIsDisplayed()
        val second = driver.screenId()
        assertNotEquals(
            illegal = first,
            actual = second,
        )
        val stale = driver.dispatch(
            type = "open",
            json = "{}",
            screen = first.content,
        )
        assertIs<KoreDriverDispatchResult.Rejected>(value = stale)
        assertEquals(
            expected = KoreDriverErrorCode.Stale,
            actual = stale.error.code,
        )
        assertEquals(
            expected = "stale",
            actual = errorCode(
                json = driver.call(
                    name = "kore_dispatch",
                    arguments = Json.parseToJsonElement(string = """{"type":"open","json":{},"screen":$first}"""),
                ),
            ),
        )

        withContext(context = Dispatchers.Main.immediate) {
            val model = checkNotNull(value = navigation.activeScreen(host = MainHost)?.viewModel)
            val dispatch = async(start = CoroutineStart.UNDISPATCHED) {
                driver.call(
                    name = "kore_dispatch",
                    arguments = Json.parseToJsonElement(string = """{"type":"open","json":{},"screen":$second}"""),
                )
            }
            assertTrue(actual = !model.pendingWork.isIdle)
            assertIs<KoreNavigationResult.Navigated>(
                value = driver
                    .navigate(
                        type = "main",
                        json = "{}",
                    ).outcome,
            )
            queue.runCurrent()
            assertEquals(
                expected = "stale",
                actual = errorCode(json = dispatch.await()),
            )
            assertEquals(
                expected = State(),
                actual = model.uiState,
            )
        }

        // The previous route has no guard or generated reader.
        val back = driver.call(name = "kore_back").jsonObject
        assertEquals(
            expected = "navigated",
            actual = back.string(key = "status"),
        )
        assertEquals(
            expected = "main",
            actual = back.obj(key = "route")?.string(key = "type"),
        )
        assertEquals(
            expected = second,
            actual = driver
                .call(name = "kore_screen")
                .jsonObject
                .getValue(key = "screens")
                .jsonArray
                .single()
                .jsonObject["screen"],
        )
    }

    @Test
    fun givenDelayedBinding_whenDispatchIsRevoked_thenRejectsBeforeDecoding() = checkRevocation(
        revoked = KoreOperation.Dispatch(
            route = "main",
            type = "open",
        ),
    )

    @Test
    fun givenDelayedBinding_whenScreenIsHidden_thenRejectsBeforeDecoding() =
        checkRevocation(revoked = KoreOperation.Screen(type = "main"))

    private fun checkRevocation(revoked: KoreOperation) = runComposeUiTest {
        val navigation = startNavigation(bindImmediately = false)
        var allowed = true
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
            policy = KoreDriverPolicy { allowed || it != revoked },
        )
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination<Home>(type = "main")))
        setContent {
            KoreNavHost(
                start = Home,
                registry = registry,
            )
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        val model = assertIs<Model>(value = navigation.activeScreen(host = MainHost)?.viewModel)
        val id = driver.screenId()
        withContext(context = Dispatchers.Main.immediate) {
            val dispatch = async(start = CoroutineStart.UNDISPATCHED) {
                driver.dispatch(
                    type = "open",
                    json = "{}",
                    screen = id.content,
                )
            }
            val tool = async(start = CoroutineStart.UNDISPATCHED) {
                driver.call(
                    name = "kore_dispatch",
                    arguments = Json.parseToJsonElement(string = """{"type":"open","json":{},"screen":$id}"""),
                )
            }
            yield()
            assertTrue(actual = !model.pendingWork.isIdle)
            allowed = false
            var decoded = false
            var handled = false
            model.bindKoreIntents(
                decoder = { _, _ ->
                    decoded = true
                    Open()
                },
            ) { handled = true }
            val rejected = assertIs<KoreDriverDispatchResult.Rejected>(value = dispatch.await())
            assertEquals(
                expected = KoreDriverErrorCode.Forbidden,
                actual = rejected.error.code,
            )
            assertEquals(
                expected = """{"stateAvailable":false,"state":null,"effects":[],"navigation":[],"error":""" +
                    """{"code":"forbidden","message":"The driver does not allow this operation"}}""",
                actual = tool.await().toString(),
            )
            assertTrue(actual = !decoded)
            assertTrue(actual = !handled)
        }
    }

    @Test
    fun givenPolicyTimeout_whenDispatchIsRejected_thenDoesNotReportQueueTimeout() = runComposeUiTest {
        val navigation = startNavigation()
        val failure = KoreDriverException(
            code = KoreDriverErrorCode.TimeoutRunning,
            message = "Policy timed out",
        )
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
            policy = KoreDriverPolicy { operation ->
                if (operation is KoreOperation.Dispatch) {
                    throw failure
                }
                true
            },
        )
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination<Home>(type = "main")))
        setContent {
            KoreNavHost(
                start = Home,
                registry = registry,
            )
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        val result = driver.dispatch(
            type = "open",
            json = "{}",
        )
        val rejected = assertIs<KoreDriverDispatchResult.Rejected>(value = result)
        assertSame(
            expected = failure,
            actual = rejected.error.cause,
        )
        assertEquals(
            expected = KoreDriverErrorCode.Unavailable,
            actual = rejected.error.code,
        )
        assertEquals(
            expected = "unavailable",
            actual = errorCode(json = rejected.toDriverJson(driver = driver)),
        )
    }

    @Test
    fun givenDelayedBinding_whenVisibilityFailsAfterTimeout_thenTurnCanStillRun() = runComposeUiTest {
        val navigation = startNavigation(bindImmediately = false)
        var dispatched = false
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
            policy = KoreDriverPolicy { operation ->
                if (operation is KoreOperation.Dispatch) {
                    dispatched = true
                }
                check(value = !dispatched || operation !is KoreOperation.Screen) { "Visibility failed" }
                true
            },
        )
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination<Home>(type = "main")))
        setContent {
            KoreNavHost(
                start = Home,
                registry = registry,
            )
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        val model = assertIs<Model>(value = navigation.activeScreen(host = MainHost)?.viewModel)
        val report = driver.dispatch(
            type = "open",
            json = "{}",
            host = MainHost,
            screen = navigation.activeScreenId(host = MainHost),
            timeout = 200.milliseconds,
        )
        val result = assertIs<KoreDriverDispatchResult.Handled>(value = report)
        assertEquals(
            expected = KoreDriverErrorCode.TimeoutRunning,
            actual = result.error?.code,
        )
        assertEquals(
            expected = "Visibility failed",
            actual = assertIs<KoreDriverState.Unavailable>(value = result.state).error?.message,
        )
        assertEquals(
            expected = "timeout_running",
            actual = errorCode(json = report.toDriverJson(driver = driver)),
        )
        dispatched = false
        model.bindKoreIntents(decoder = { _, _ -> Open() }) {
            model.setUiState(uiState = State(count = model.uiState.count + 1))
        }
        waitUntil(timeoutMillis = 3_000) { model.pendingWork.isIdle }
        assertEquals(
            expected = State(count = 1),
            actual = model.uiState,
        )
    }

    @Test
    fun givenSuspendingAction_whenItLeavesItsScreen_thenDispatchReturnsStale() = runComposeUiTest {
        val navigation = startNavigation()
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
        )
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination<Home>(type = "main")))
        setContent {
            KoreNavHost(
                start = Home,
                registry = registry,
            )
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        val first = driver.screenId()
        assertIs<KoreNavigationResult.Navigated>(
            value = driver
                .navigate(
                    type = "main",
                    json = "{}",
                ).outcome,
        )
        onNodeWithText(text = "main").assertIsDisplayed()
        val second = driver.screenId()
        assertNotEquals(
            illegal = first,
            actual = second,
        )

        coroutineScope {
            val request = async(context = Dispatchers.Main.immediate) {
                driver.call(
                    name = "kore_dispatch",
                    arguments = Json.parseToJsonElement(
                        string = """{"type":"open","json":{"back":true},"screen":$second}""",
                    ),
                )
            }
            waitUntil(timeoutMillis = 3_000) { request.isCompleted }
            val json = request.await().jsonObject
            assertEquals(
                expected = "stale",
                actual = errorCode(json = json),
            )
            assertEquals(
                expected = "Changed",
                actual = json
                    .getValue(key = "effects")
                    .jsonArray
                    .single()
                    .jsonObject
                    .string(key = "type"),
            )
            assertEquals(
                expected = 1,
                actual = json.getValue(key = "navigation").jsonArray.size,
            )
        }
        assertEquals(
            expected = first,
            actual = driver
                .call(name = "kore_screen")
                .jsonObject
                .getValue(key = "screens")
                .jsonArray
                .single()
                .jsonObject["screen"],
        )
        driver.navigate(
            type = "main",
            json = "{}",
        )
        onNodeWithText(text = "main").assertIsDisplayed()
        coroutineScope {
            val request = async(context = Dispatchers.Main.immediate) {
                driver.dispatch(
                    type = "open",
                    json = """{"back":true}""",
                )
            }
            waitUntil(timeoutMillis = 3_000) { request.isCompleted }
            val result = assertIs<KoreDriverDispatchResult.Handled>(value = request.await())
            assertEquals(
                expected = KoreDriverErrorCode.Stale,
                actual = result.error?.code,
            )
            assertEquals(
                expected = listOf(element = Changed),
                actual = result.effects.map { it.effect },
            )
            assertEquals(
                expected = JsonPrimitive(value = 1),
                actual = assertIs<KoreDriverState.Encoded>(value = result.state).value.jsonObject["count"],
            )
            assertEquals(
                expected = 1,
                actual = result.navigation.size,
            )
        }
    }

    @Test
    fun givenSuccessfulAction_whenVisibilityIsRevoked_thenOmitsPrivateStateFailure() = runComposeUiTest {
        val navigation = startNavigation(bindImmediately = false)
        var visible = true
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
            policy = KoreDriverPolicy { it !is KoreOperation.Screen || visible },
        )
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination<Home>(type = "main")))
        setContent {
            KoreNavHost(
                start = Home,
                registry = registry,
            )
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        val model = assertIs<Model>(value = navigation.activeScreen(host = MainHost)?.viewModel)
        val sentinel = "private-getter-sentinel"
        model.bindKoreIntents(decoder = { _, _ -> Open() }) {
            model.sendUiEffect(effect = Changed)
            visible = false
            model.stateReadFailure = IllegalStateException(sentinel)
        }
        val result = driver.dispatch(
            type = "open",
            json = "{}",
        )
        val handled = assertIs<KoreDriverDispatchResult.Handled>(value = result)
        assertIs<KoreDriverState.Excluded>(value = handled.state)
        assertNull(actual = handled.error)
        assertEquals(
            expected = listOf(element = Changed),
            actual = handled.effects.map { it.effect },
        )
        assertTrue(actual = sentinel !in handled.toString())
        val json = handled.toDriverJson(driver = driver)
        assertNull(actual = json["error"])
        assertTrue(actual = sentinel !in json.toString())
        assertExcludedScreen(
            driver = driver,
            host = MainHost.serialName,
        )
    }

    @Test
    fun givenRevocationDuringEncoding_whenInspectingOrDispatching_thenOmitsPrivateFailure() = runComposeUiTest {
        val navigation = startNavigation()
        var excluded: String? = null
        var revoke = "main"
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
            policy = KoreDriverPolicy { it !is KoreOperation.Screen || it.type != excluded },
        )
        val registry = guardedRegistry { GuardResult.Allow }
        setContent {
            KoreNavHost(
                start = Home,
                registry = registry,
            )
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        val model = assertIs<Model>(value = navigation.activeScreen(host = MainHost)?.viewModel)
        model.bindDriverState {
            excluded = revoke
            error(message = "private-encoder-sentinel")
        }
        assertIs<KoreDriverScreen.Excluded>(value = driver.screens().single())
        excluded = null
        val screens = driver
            .call(name = "kore_screen")
            .jsonObject
            .getValue(key = "screens")
            .jsonArray
        assertEquals(
            expected = setOf("host", "excluded"),
            actual = screens.single().jsonObject.keys,
        )
        excluded = null
        revoke = "protected"
        val result = driver.dispatch(
            type = "open",
            json = "{}",
        )
        val handled = assertIs<KoreDriverDispatchResult.Handled>(value = result)
        assertIs<KoreDriverState.Excluded>(value = handled.state)
        assertNull(actual = handled.navigation.single().command)
        assertNull(actual = handled.error)
        assertNull(actual = handled.toDriverJson(driver = driver)["error"])
    }

    @Test
    fun givenPrivateRoute_whenReadingArguments_thenHidesEncoderFailure() = runComposeUiTest {
        val navigation = startNavigation()
        var visible = true
        var failEncoding = false
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
            policy = KoreDriverPolicy { it !is KoreOperation.Screen || visible },
        )
        val home = destination<Home>(type = "main") {
            if (failEncoding) {
                visible = false
                error(message = "private-route-sentinel")
            }
        }
        val registry = KoreDestinationRegistry(destinations = listOf(element = home))
        setContent {
            KoreNavHost(
                start = Home,
                registry = registry,
            )
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        failEncoding = true
        assertExcludedScreen(
            driver = driver,
            host = MainHost.serialName,
        )
        visible = true
        assertEquals(
            expected = JsonNull,
            actual = driver.describeRoute(route = Home),
        )
    }

    @Test
    fun givenEffects_whenDispatching_thenOnlyEncodedContentReachesTheTool() = runComposeUiTest {
        val navigation = startNavigation(bindImmediately = false)
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
        )
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination<Home>(type = "main")))
        setContent {
            KoreNavHost(
                start = Home,
                registry = registry,
            )
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        val active = checkNotNull(value = navigation.activeScreen(host = MainHost))
        val model = assertIs<Model>(value = active.viewModel)
        var fail = false
        model.bindKoreIntents(decoder = { _, _ -> Open() }) {
            model.sendUiEffect(effect = Saved())
            model.sendUiEffect(effect = Changed)
            check(value = !fail) { "Action failed" }
        }

        suspend fun dispatch() = assertIs<KoreDriverDispatchResult.Handled>(
            value = driver.dispatch(
                type = "open",
                json = "{}",
            ),
        )

        val plain = dispatch()
        assertTrue(actual = plain.effects.all { it.content == KoreDriverEffectContent.NoEncoder })
        val types = """[{"type":"Saved"},{"type":"Changed"}]"""
        assertEquals(
            expected = types,
            actual = plain.toDriverJson(driver = driver).getValue(key = "effects").toString(),
        )
        val json = Json { encodeDefaults = true }
        model.bindDriverEffect {
            when (it) {
                is Saved -> json.encodeToString(value = it)
                else -> json.encodeToString(value = Changed)
            }
        }
        val encoded = dispatch()
        assertEquals(
            expected = listOf("""{"id":1}""", "{}"),
            actual = encoded.effects.map {
                assertIs<KoreDriverEffectContent.Encoded>(value = it.content).value.toString()
            },
        )
        val output = driver.call(
            name = "kore_dispatch",
            arguments = Json.parseToJsonElement(string = """{"type":"open","json":{},"screen":"${active.id}"}"""),
        )
        assertEquals(
            expected = """[{"type":"Saved","content":{"id":1}},{"type":"Changed","content":{}}]""",
            actual = output.jsonObject.getValue(key = "effects").toString(),
        )
        model.bindDriverEffect { "null" }
        val nullable = dispatch()
        assertEquals(
            expected = """[{"type":"Saved","content":null},{"type":"Changed","content":null}]""",
            actual = nullable.toDriverJson(driver = driver).getValue(key = "effects").toString(),
        )
        val numbers = """[9007199254740993,1.20E+03,-0]"""
        val failure = IllegalStateException("Encoder failed")
        model.bindDriverEffect {
            if (it is Saved) {
                throw failure
            }
            numbers
        }
        val partial = dispatch()
        assertNull(actual = partial.error)
        assertSame(
            expected = failure,
            actual = assertIs<KoreDriverEffectContent.Failed>(value = partial.effects.first().content).error,
        )
        assertEquals(
            expected = """[{"type":"Saved"},{"type":"Changed","content":$numbers}]""",
            actual = partial.toDriverJson(driver = driver).getValue(key = "effects").toString(),
        )
        model.bindDriverEffect { """{"values":[NaN]}""" }
        fail = true
        val invalid = dispatch()
        assertEquals(
            expected = "Action failed",
            actual = invalid.error?.message,
        )
        assertTrue(actual = invalid.effects.all { it.content is KoreDriverEffectContent.Failed })
        assertEquals(
            expected = types,
            actual = invalid.toDriverJson(driver = driver).getValue(key = "effects").toString(),
        )
    }

    @Test
    fun givenRunningTimeout_whenEffectArrivesLater_thenSnapshotStaysEmpty() = runComposeUiTest {
        val navigation = startNavigation(bindImmediately = false)
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
        )
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination<Home>(type = "main")))
        setContent {
            KoreNavHost(
                start = Home,
                registry = registry,
            )
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        val model = assertIs<Model>(value = navigation.activeScreen(host = MainHost)?.viewModel)
        val release = CompletableDeferred<Unit>()
        val emitted = CompletableDeferred<Unit>()
        model.bindKoreIntents(decoder = { _, _ -> Open() }) {
            release.await()
            model.sendUiEffect(effect = Changed)
            emitted.complete(value = Unit)
        }
        val report = driver.dispatch(
            type = "open",
            json = "{}",
            timeout = 200.milliseconds,
        )
        release.complete(value = Unit)
        waitUntil(timeoutMillis = 3_000) { emitted.isCompleted }
        val handled = assertIs<KoreDriverDispatchResult.Handled>(value = report)
        assertEquals(
            expected = KoreDriverErrorCode.TimeoutRunning,
            actual = handled.error?.code,
        )
        assertTrue(actual = handled.effects.isEmpty())
        assertEquals(
            expected = "[]",
            actual = handled.toDriverJson(driver = driver).getValue(key = "effects").toString(),
        )
    }

    @Test
    fun givenEffectSent_whenStateGetterFails_thenDispatchIsHandled() = checkStateReadFailure()

    @Test
    fun givenEffectSent_whenStateGetterFailsAtTimeout_thenKeepsRunningTimeout() = checkStateReadFailure(
        expectedCode = KoreDriverErrorCode.TimeoutRunning,
    ) {
        awaitCancellation()
    }

    @Test
    fun givenEffectSent_whenStateGetterFailsAtCancellation_thenDispatchIsHandled() = checkStateReadFailure(
        expectedCode = KoreDriverErrorCode.Unavailable,
    ) {
        viewModelScope.cancel()
        awaitCancellation()
    }

    private fun checkStateReadFailure(
        expectedCode: KoreDriverErrorCode = KoreDriverErrorCode.Execution,
        afterEffect: suspend Model.() -> Unit = {},
    ) = runComposeUiTest {
        val navigation = startNavigation(bindImmediately = false)
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
        )
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination<Home>(type = "main")))
        setContent {
            KoreNavHost(
                start = Home,
                registry = registry,
            )
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        val model = assertIs<Model>(value = navigation.activeScreen(host = MainHost)?.viewModel)
        model.bindKoreIntents(decoder = { _, _ -> Open() }) {
            model.sendUiEffect(effect = Changed)
            model.stateReadFailure = IllegalStateException("State read failed")
            model.afterEffect()
        }
        val report = driver.dispatch(
            type = "open",
            json = "{}",
            host = MainHost,
            screen = navigation.activeScreenId(host = MainHost),
            timeout = 200.milliseconds,
        )
        val handled = assertIs<KoreDriverDispatchResult.Handled>(value = report)
        val state = assertIs<KoreDriverState.Unavailable>(value = handled.state)
        assertEquals(
            expected = "State read failed",
            actual = state.error?.message,
        )
        assertEquals(
            expected = expectedCode,
            actual = handled.error?.code,
        )
        assertEquals(
            expected = listOf(element = Changed),
            actual = handled.effects.map { it.effect },
        )
        val json = report.toDriverJson(driver = driver)
        assertEquals(
            expected = expectedCode.wire,
            actual = errorCode(json = json),
        )
        assertEquals(
            expected = "Changed",
            actual = json
                .getValue(key = "effects")
                .jsonArray
                .single()
                .jsonObject
                .string(key = "type"),
        )
        assertEquals(
            expected = JsonPrimitive(value = false),
            actual = json["stateAvailable"],
        )
    }

    @Test
    fun givenActiveScreen_whenModelIsCancelled_thenOnlyTheUnstartedRequestIsRejected() = runComposeUiTest {
        val navigation = startNavigation(bindImmediately = false)
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
        )
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination<Home>(type = "main")))
        setContent {
            KoreNavHost(
                start = Home,
                registry = registry,
            )
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        val model = assertIs<Model>(value = navigation.activeScreen(host = MainHost)?.viewModel)
        model.bindKoreIntents(decoder = { _, _ -> Open() }) {
            model.setUiState(uiState = State(count = 1))
            model.sendUiEffect(effect = Changed)
            model.viewModelScope.cancel()
            awaitCancellation()
        }
        val started = driver.dispatch(
            type = "open",
            json = "{}",
        )
        assertIs<KoreDriverDispatchResult.Handled>(value = started)
        assertEquals(
            expected = KoreDriverErrorCode.Unavailable,
            actual = started.error?.code,
        )
        assertEquals(
            expected = listOf(element = Changed),
            actual = started.effects.map { it.effect },
        )
        assertEquals(
            expected = JsonPrimitive(value = 1),
            actual = assertIs<KoreDriverState.Encoded>(value = started.state).value.jsonObject["count"],
        )
        val next = driver.dispatch(
            type = "open",
            json = "{}",
        )
        assertIs<KoreDriverDispatchResult.Rejected>(value = next)
        assertEquals(
            expected = KoreDriverErrorCode.Unavailable,
            actual = next.error.code,
        )
    }

    @Test
    fun givenKoinNavigation_whenScopeReceivesAnotherInstance_thenRejectsIt() {
        startNavigation()
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination<Home>(type = "main")))
        val error = assertFailsWith<IllegalStateException> {
            runComposeUiTest {
                setContent {
                    KoreNavigationScope(
                        registry = registry,
                        navigation = KoreNavigation(),
                    ) {}
                }
                waitForIdle()
            }
        }
        assertContains(
            charSequence = error.message.orEmpty(),
            other = "[Kore]",
        )
        assertContains(
            charSequence = error.message.orEmpty(),
            other = "koinInject<KoreNavigation>()",
        )
    }

    @Test
    fun givenTwoScopes_whenOwnerUnmounts_thenNextScopeKeepsItsStackAndTakesOver() = runComposeUiTest {
        val navigation = startNavigation()
        val registry =
            KoreDestinationRegistry(
                destinations = listOf(destination<Home>(type = "main"), destination<Hidden>(type = "hidden")),
            )
        val firstMounted = mutableStateOf(value = true)
        setContent {
            Row {
                if (firstMounted.value) {
                    KoreNavHost(
                        start = Home,
                        registry = registry,
                    )
                }
                KoreNavigationScope(
                    registry = registry,
                    navigation = navigation,
                ) {
                    KoreNavHost(start = Hidden)
                }
            }
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        onNodeWithText(text = "hidden").assertIsDisplayed()
        assertEquals(
            expected = "main",
            actual = navigation.activeScreen(host = MainHost)?.route?.type,
        )
        val before = navigation.activeScreenId(host = MainHost)

        runOnIdle { firstMounted.value = false }
        waitForIdle()
        assertEquals(
            expected = "hidden",
            actual = navigation.activeScreen(host = MainHost)?.route?.type,
        )
        assertNotEquals(
            illegal = before,
            actual = navigation.activeScreenId(host = MainHost),
        )
        assertIs<KoreNavigationResult.Navigated>(
            value = navigation.navigate(
                type = "main",
                json = "{}",
            ),
        )
        assertEquals(
            expected = "main",
            actual = navigation.history.value
                .last()
                .to.type,
        )
        assertEquals(
            expected = Hidden,
            actual = assertIs<KoreNavigationResult.Navigated>(value = navigation.back()).route,
        )
    }

    @Test
    fun givenHostNameRevokesVisibility_whenQueryingScreens_thenReturnsOnlyExcludedHost() = runComposeUiTest {
        val navigation = startNavigation()
        var visible = true
        val host = object : KoreHostKey {
            override val serialName: String
                get() {
                    visible = false
                    return "panelHost"
                }
        }
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
            policy = KoreDriverPolicy { it !is KoreOperation.Screen || visible },
        )
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                element = destination<PanelHome>(
                    type = "panel",
                    graph = object : KoreGraph(host = host) {},
                ),
            ),
        )
        setContent {
            KoreNavHost(
                start = PanelHome,
                host = host,
                registry = registry,
            )
        }
        onNodeWithText(text = "panel").assertIsDisplayed()
        visible = true
        assertEquals(
            expected = """{"screens":[{"host":"panelHost","excluded":true}]}""",
            actual = driver.call(name = "kore_screen").toString(),
        )
    }

    @Test
    fun givenValidStateLiterals_whenInspectingAndDispatching_thenPreservesExactText() = runComposeUiTest {
        val navigation = startNavigation()
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
        )
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination<Home>(type = "main")))
        setContent {
            KoreNavHost(
                start = Home,
                registry = registry,
            )
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        val active = checkNotNull(value = navigation.activeScreen(host = MainHost))
        val model = assertIs<Model>(value = active.viewModel)
        val state = """{"values":[9007199254740993,1.20E+03,1.50,-0,true,false,null,"NaN"]}"""
        model.bindDriverState { state }
        val bridgeJson = Json { ignoreUnknownKeys = true }
        val screen = driver.call(name = "kore_screen")
        val result = driver.call(
            name = "kore_dispatch",
            arguments = Json.parseToJsonElement(
                string = """{"type":"open","json":{"stay":true},"screen":"${active.id}"}""",
            ),
        )
        val screenEntry = screen.jsonObject.objects(key = "screens").single()
        for (entry in listOf(screenEntry, result.jsonObject)) {
            assertEquals(
                expected = state,
                actual = entry.getValue(key = "state").toString(),
            )
        }
        for (output in listOf(screen, result)) {
            assertEquals(
                expected = output.toString(),
                actual = bridgeJson.encodeToString<JsonElement>(value = output),
            )
        }
    }

    @Test
    fun givenInvalidStateLiterals_whenInspectingAndDispatching_thenReportsEncodingFailure() = runComposeUiTest {
        val navigation = startNavigation()
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
        )
        val registry = guardedRegistry { GuardResult.Allow }
        setContent {
            KoreNavHost(
                start = Home,
                registry = registry,
            )
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        val active = checkNotNull(value = navigation.activeScreen(host = MainHost))
        val model = assertIs<Model>(value = active.viewModel)
        for (literal in listOf("NaN", "Infinity", "+1", "foo")) {
            model.bindDriverState { """{"values":[true,$literal]}""" }
            val visible = assertIs<KoreDriverScreen.Visible>(value = driver.screens().single())
            val unavailable = assertIs<KoreDriverState.Unavailable>(value = visible.state)
            val message = "The state encoder produced invalid JSON: $literal"
            assertEquals(
                expected = message,
                actual = unavailable.error?.message,
            )
            assertEquals(
                expected = """{"error":{"code":"execution","message":"$message"}}""",
                actual = driver.call(name = "kore_screen").toString(),
            )
        }
        model.bindDriverState { """{"value":NaN}""" }
        val dispatch = driver.call(
            name = "kore_dispatch",
            arguments = Json.parseToJsonElement(string = """{"type":"open","json":{},"screen":"${active.id}"}"""),
        )
        assertEquals(
            expected = """{"stateAvailable":false,"state":null,"stateShape":{"name":"State","fields":[]},""" +
                """"effects":[{"type":"Changed"}],"navigation":[{"viewModel":"Model","action":"open",""" +
                """"kind":"Navigate","status":"applied","route":{"type":"protected","arguments":{}}}],""" +
                """"error":{"code":"execution","message":"The state encoder produced invalid JSON: NaN"}}""",
            actual = dispatch.toString(),
        )
    }

    @Test
    fun givenUnnamedHost_whenQueryingScreensAndHistory_thenOnlyToolsOmitIt() = runComposeUiTest {
        val navigation = startNavigation()
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
        )
        var failOnRead = false
        val unnamed = object : KoreHostKey {}
        val graph = object : KoreGraph(host = unnamed) {}
        val registry =
            KoreDestinationRegistry(
                destinations = listOf(
                    destination<Home>(type = "main"),
                    destination<PanelHome>(
                        type = "panel",
                        graph = graph,
                        beforeEncode = { check(value = !failOnRead) { "Unnamed host route was read" } },
                    ),
                ),
            )
        setContent {
            KoreNavigationScope(registry = registry) {
                Row {
                    KoreNavHost(
                        start = PanelHome,
                        host = unnamed,
                    )
                    KoreNavHost(start = Home)
                }
            }
        }
        onNodeWithText(text = "panel").assertIsDisplayed()
        assertTrue(actual = unnamed in navigation.activeHosts())
        assertIs<KoreDriverScreen.Visible>(value = driver.screens().single { it.host == unnamed })
        assertIs<KoreNavigationResult.Navigated>(
            value = driver
                .navigate(
                    type = "panel",
                    json = "{}",
                ).outcome,
        )
        assertTrue(actual = driver.history().first().any { it.host == unnamed })
        assertEquals(
            expected = "[]",
            actual = driver.call(name = "kore_history").toString(),
        )
        failOnRead = true
        val screen = driver
            .call(name = "kore_screen")
            .jsonObject
            .getValue(key = "screens")
            .jsonArray
            .single()
            .jsonObject
        assertEquals(
            expected = MainHost.serialName,
            actual = screen.string(key = "host"),
        )
        assertEquals(
            expected = "execution",
            actual = errorCode(
                json = driver.call(
                    name = "kore_back",
                    arguments = Json.parseToJsonElement(string = """{"host":"${MainHost.serialName}"}"""),
                ),
            ),
        )
        assertEquals(
            expected = "unknown_host",
            actual = errorCode(
                json = driver.call(
                    name = "kore_back",
                    arguments = Json.parseToJsonElement(string = """{"host":"unknown"}"""),
                ),
            ),
        )
    }

    @Test
    fun givenNestedTimeout_whenActionMutatesState_thenReportsExecutionFailure() = checkActionFailure {
        val result = dispatchAwaiting(
            type = "open",
            json = "{}",
            timeout = 0.milliseconds,
        )
        assertIs<KoreDispatchTimeoutException>(value = result.error)
    }

    @Test
    fun givenDriverTimeout_whenActionMutatesState_thenReportsExecutionFailure() = checkActionFailure {
        KoreDriverException(
            code = KoreDriverErrorCode.TimeoutNotStarted,
            message = "Nested request did not start",
        )
    }

    private fun checkActionFailure(failure: suspend Model.() -> Throwable) = runComposeUiTest {
        val navigation = startNavigation(bindImmediately = false)
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
        )
        val registry = KoreDestinationRegistry(destinations = listOf(element = destination<Home>(type = "main")))
        setContent {
            KoreNavHost(
                start = Home,
                registry = registry,
            )
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        val model = assertIs<Model>(value = navigation.activeScreen(host = MainHost)?.viewModel)
        lateinit var nested: Throwable
        model.bindKoreIntents(decoder = { _, _ -> Open() }) {
            model.setUiState(uiState = State(count = 1))
            nested = model.failure()
            throw nested
        }
        val result = driver.dispatch(
            type = "open",
            json = "{}",
        )
        val handled = assertIs<KoreDriverDispatchResult.Handled>(value = result)
        assertEquals(
            expected = JsonPrimitive(value = 1),
            actual = assertIs<KoreDriverState.Encoded>(value = handled.state).value.jsonObject["count"],
        )
        assertEquals(
            expected = KoreDriverErrorCode.Execution,
            actual = handled.error?.code,
        )
        assertSame(
            expected = nested,
            actual = handled.error?.cause,
        )
        val screen = driver.screenId()
        assertEquals(
            expected = "execution",
            actual = errorCode(
                json = driver.call(
                    name = "kore_dispatch",
                    arguments = Json.parseToJsonElement(string = """{"type":"open","json":{},"screen":$screen}"""),
                ),
            ),
        )
    }

    @Test
    fun givenDelayedGuard_whenStateGetterFails_thenWaitsForAppliedOrder() = runComposeUiTest {
        val navigation = startNavigation(bindImmediately = false)
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
        )
        val registry = guardedRegistry {
            delay(duration = 50.milliseconds)
            GuardResult.Allow
        }
        setContent {
            KoreNavHost(
                start = Home,
                registry = registry,
            )
        }
        onNodeWithText(text = "main").assertIsDisplayed()
        val model = assertIs<Model>(value = navigation.activeScreen(host = MainHost)?.viewModel)
        model.bindKoreIntents(decoder = { _, _ -> Open() }) {
            model
                .navigatorForAction(
                    viewModel = "Model",
                    action = "open",
                    navigatesTo = setOf(element = Protected::class),
                    returnsResult = emptySet(),
                    context = currentCoroutineContext(),
                ).navigate(route = Protected)
            model.stateReadFailure = IllegalStateException("State read failed")
        }
        val result = driver.dispatch(
            type = "open",
            json = "{}",
        )
        val handled = assertIs<KoreDriverDispatchResult.Handled>(value = result)
        assertEquals(
            expected = "State read failed",
            actual = handled.error?.cause?.message,
        )
        assertEquals(
            expected = KoreOrderStatus.Applied,
            actual = handled.navigation.single().status,
        )
        val json = handled.toDriverJson(driver = driver)
        assertEquals(
            expected = """[{"viewModel":"Model","action":"open","kind":"Navigate","status":"applied",""" +
                """"route":{"type":"protected","arguments":{}}}]""",
            actual = json.getValue(key = "navigation").toString(),
        )
        assertEquals(
            expected = "applied",
            actual = json
                .getValue(key = "navigation")
                .jsonArray
                .single()
                .jsonObject
                .string(key = "status"),
        )
    }

    private fun guardedRegistry(guard: Guard) = KoreDestinationRegistry(
        destinations = listOf(
            destination<Home>(type = "main"),
            destination<Protected>(
                type = "protected",
                guarded = true,
            ),
        ),
        guards = listOf(element = KoreGuardEntry(key = Access::class) { guard }),
    )

    @Test
    fun givenSuspendedGuard_whenOrderTimesOut_thenReportsTimeoutWithoutDispatchError() = runComposeUiTest {
        val navigation = startNavigation()
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
        )
        val releaseGuard = CompletableDeferred<Unit>()
        val registry = guardedRegistry {
            releaseGuard.await()
            GuardResult.Allow
        }
        setContent {
            KoreNavHost(
                start = Home,
                registry = registry,
            )
        }
        onNodeWithText(text = "main").assertIsDisplayed()

        val screen = driver.screenId()
        try {
            val result = driver
                .call(
                    name = "kore_dispatch",
                    arguments = Json.parseToJsonElement(string = """{"type":"open","json":{},"screen":$screen}"""),
                ).jsonObject
            assertNull(actual = result["error"])
            val order = result
                .getValue(key = "navigation")
                .jsonArray
                .single()
                .jsonObject
            assertEquals(
                expected = setOf(element = "status"),
                actual = order.keys,
            )
            assertEquals(
                expected = "timed_out",
                actual = order.string(key = "status"),
            )
        } finally {
            releaseGuard.complete(value = Unit)
        }
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithText(
                text = "protected",
                useUnmergedTree = true,
            ).fetchSemanticsNodes().size == 1
        }
        onNodeWithText(
            text = "protected",
            useUnmergedTree = true,
        ).assertIsDisplayed()
    }

    private suspend fun KoreDriver.screenId(): JsonPrimitive {
        val entry = assertIs<KoreDriverScreen.Visible>(value = screens().single())
        return JsonPrimitive(value = entry.screen)
    }

    private fun startNavigation(bindImmediately: Boolean = true): KoreNavigation = startKoin {
        modules(
            modules = module {
                single { KoreNavigation() }
                viewModel {
                    Model(
                        handle = get(),
                        bindImmediately = bindImmediately,
                    )
                }
            },
        )
    }.koin.get()

    private suspend fun assertExcludedScreen(
        driver: KoreDriver,
        host: String,
    ) {
        assertIs<KoreDriverScreen.Excluded>(
            value = driver.screens().single { driver.driverName(host = it.host) == host },
        )
        val screen = driver
            .call(name = "kore_screen")
            .jsonObject
            .getValue(key = "screens")
            .jsonArray
            .map { it.jsonObject }
            .single { it["host"] == JsonPrimitive(value = host) }
        assertEquals(
            expected = setOf("host", "excluded"),
            actual = screen.keys,
        )
        assertEquals(
            expected = JsonPrimitive(value = true),
            actual = screen["excluded"],
        )
    }

    private inline fun <reified R : Any> destination(
        type: String,
        graph: KoreGraph = Main,
        guarded: Boolean = false,
        modelRegistered: Boolean = true,
        crossinline beforeEncode: () -> Unit = {},
    ) = KoreDestination(
        route = R::class,
        name = type,
        serialName = type,
        graph = graph,
        kind = DestinationKind.Screen,
        description = "",
        viewModel = if (modelRegistered) Model::class else androidx.lifecycle.ViewModel::class,
        decode = { KoreNavigationResult.Navigated(route = Json.decodeFromString<R>(string = it)) },
        install = { nav, transition, registry ->
            koreDestination<R, Model>(
                kind = DestinationKind.Screen,
                navController = nav,
                transition = transition,
                registry = registry,
            ) { BasicText(text = type) }
        },
        screenGuards = if (guarded) listOf(element = Access::class) else emptyList(),
        readRoute = if (guarded) ({ it.toRoute<R>() }) else null,
        encodeRoute = {
            beforeEncode()
            Json
                .encodeToJsonElement(
                    serializer = serializer<R>(),
                    value = it as R,
                ).jsonObject
        },
    )

    @Serializable internal data object Home

    @Serializable internal data object OtherHome

    @Serializable internal data object PanelHome

    @Serializable internal data object Protected

    @Serializable internal data object Target

    @Serializable internal data object Hidden

    private object Access : KoreGuardKey

    private object PanelGraph : KoreGraph(host = Panel)

    private object OtherGraph : KoreGraph(host = OtherPanel)

    private data class Open(
        val fail: Boolean = false,
        val hidden: Boolean = false,
        val failAfterNavigation: Boolean = false,
        val back: Boolean = false,
        val wait: Boolean = false,
        val stay: Boolean = false,
    ) : UiIntent

    @Serializable private data object Changed : UiEffect

    @Serializable private data class Saved(
        val id: Int = 1,
    ) : UiEffect

    @Serializable private data class State(
        val count: Int = 0,
    ) : UiState

    private class Model(
        handle: SavedStateHandle,
        bindImmediately: Boolean = true,
    ) : KoreViewModel<State, Open, UiEffect>(
        savedStateHandle = handle,
        defaultUiState = { State() },
    ) {
        var stateReadFailure: Throwable? = null

        override val uiState: State
            get() {
                stateReadFailure?.let { throw it }
                return super.uiState
            }

        init {
            bindDriverState {
                Json.encodeToString(
                    serializer = State.serializer(),
                    value = it,
                )
            }
            if (bindImmediately) {
                bind()
            }
        }

        private fun bind() {
            bindKoreIntents(
                decoder = { type, json ->
                    if (json == "{") {
                        throw KoreIntentDecodingException(
                            type = type,
                            message = "Invalid JSON",
                        )
                    }
                    if (json == """{"value":0}""") {
                        throw KoreIntentValidationException(
                            type = type,
                            violations = listOf(
                                element = KoreIntentViolation(
                                    field = "/value",
                                    rule = "min",
                                    message = "Must be positive",
                                ),
                            ),
                        )
                    }
                    val arguments = Json.parseToJsonElement(string = json).jsonObject
                    Open(
                        fail = arguments["fail"] == JsonPrimitive(value = true),
                        hidden = arguments["hidden"] == JsonPrimitive(value = true),
                        failAfterNavigation = arguments["failAfterNavigation"] == JsonPrimitive(value = true),
                        wait = arguments["wait"] == JsonPrimitive(value = true),
                        stay = arguments["stay"] == JsonPrimitive(value = true),
                        back = arguments["back"] == JsonPrimitive(value = true),
                    )
                },
                acceptsResult = { it is Open },
            ) { intent ->
                if (intent.wait) {
                    awaitCancellation()
                }
                if (intent.stay) {
                    return@bindKoreIntents
                }
                check(value = !intent.fail) { "Test action failed" }
                setUiState { copy(count = count + 1) }
                sendUiEffect(effect = Changed)
                val navigator = navigatorForAction(
                    viewModel = "Model",
                    action = "open",
                    navigatesTo = setOf(Protected::class, Target::class),
                    returnsResult = emptySet(),
                    context = currentCoroutineContext(),
                )
                if (intent.back) {
                    navigator.back()
                    awaitCancellation()
                }
                navigator.navigate(route = if (intent.hidden) Target else Protected)
                check(value = !intent.failAfterNavigation) { "Failure after queuing navigation" }
            }
        }
    }
}
