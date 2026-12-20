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
import androidx.navigation.toRoute
import com.keltam.kore.DestinationKind
import com.keltam.kore.DispatcherProvider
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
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
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, KoreInternalApi::class)
class KoreDriverDesktopTest {
    @AfterTest
    fun closeKoin() {
        stopKoin()
    }

    // Capturas de origin/main (b2dd0107), una línea por operación. Solo cambia el ID de la entrada.
    @Test
    fun givenSpecVariants_whenReadingDriver_thenMatchesOriginalWireText() = runComposeUiTest {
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
                    driver.screens().toString(),
                    driver.spec().toString(),
                    Json.encodeToString(value = driver.tools()),
                ),
                message = name,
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
            .screens()
            .getValue(key = "screens")
            .jsonArray
            .associateBy { it.jsonObject["host"] }
        val panelName = "com.keltam.kore.driver.first.Panel"
        val otherName = "com.keltam.kore.driver.second.Panel"
        assertEquals(
            expected = setOf(MainHost.serialName, panelName, otherName).map { JsonPrimitive(value = it) }.toSet(),
            actual = screens.keys,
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
                    argumentsJson = """{"type":"secret","json":{},"host":"$otherName","screen":$otherScreen}""",
                ),
            ),
        )
        assertEquals(
            expected = "execution",
            actual = errorCode(
                json = driver.call(
                    name = "kore_back",
                    argumentsJson = """{"host":"$otherName"}""",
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
                ).error,
        )
        assertEquals(
            expected = "forbidden",
            actual = errorCode(
                json = driver.call(
                    name = "kore_dispatch",
                    argumentsJson = """{"type":"secret","json":{},"host":"$panelName","screen":${panel.getValue(
                        key = "screen",
                    )}}""",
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
                ).error,
        )
        allowDispatch = true

        val decoding =
            assertIs<KoreIntentDecodingException>(
                value = driver
                    .dispatch(
                        type = "open",
                        json = "{",
                        host = Panel,
                    ).error,
            )
        assertEquals(
            expected = "Invalid JSON (type: open)",
            actual = decoding.message,
        )
        val validation =
            assertIs<KoreIntentValidationException>(
                value = driver
                    .dispatch(
                        type = "open",
                        json = """{"value":0}""",
                        host = Panel,
                    ).error,
            )
        assertEquals(
            expected = "Intent 'open' violates its constraints: /value: Must be positive",
            actual = validation.message,
        )

        val execution =
            assertIs<IllegalStateException>(
                value = driver
                    .dispatch(
                        type = "open",
                        json = """{"fail":true}""",
                        host = Panel,
                    ).error,
            )
        assertEquals(
            expected = "Test action failed",
            actual = execution.message,
        )

        redirect = Target
        val dispatch = driver.dispatch(
            type = "open",
            json = "{}",
            host = Panel,
        )
        assertNull(actual = dispatch.error)
        assertEquals(
            expected = JsonPrimitive(value = 1),
            actual = dispatch.state?.jsonObject?.get(key = "count"),
        )
        assertEquals(
            expected = listOf(element = Changed),
            actual = dispatch.effects,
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
                .value
                .single()
                .cause,
        )
        assertEquals(
            expected = Panel,
            actual = driver
                .history()
                .value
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
                .value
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
                .value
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
        val excludedDispatch = driver.dispatch(
            type = "open",
            json = """{"hidden":true,"failAfterNavigation":true}""",
            host = panelName,
        )
        assertNull(actual = excludedDispatch.state)
        assertNull(actual = excludedDispatch.stateShape)
        assertEquals(
            expected = listOf(element = Changed),
            actual = excludedDispatch.effects,
        )
        assertEquals(
            expected = "execution",
            actual = excludedDispatch.error?.driverCode(),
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
                    host = panelName,
                ).error,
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
                argumentsJson = """{"type":"protected","json":{}}""",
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
        assertTrue(actual = driver.back(host = panelName).excluded)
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
        val screen = driver
            .screens()
            .getValue(key = "screens")
            .jsonArray
            .single()
            .jsonObject
            .getValue(key = "screen")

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
        val screen = driver
            .screens()
            .getValue(key = "screens")
            .jsonArray
            .single()
            .jsonObject
            .getValue(key = "screen")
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
                        argumentsJson = arguments,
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

        val first = driver
            .screens()
            .getValue(key = "screens")
            .jsonArray
            .single()
            .jsonObject
            .getValue(key = "screen")
        assertIs<KoreNavigationResult.Navigated>(
            value = driver
                .navigate(
                    type = "main",
                    json = "{}",
                ).outcome,
        )
        onNodeWithText(text = "main").assertIsDisplayed()
        val second = driver
            .screens()
            .getValue(key = "screens")
            .jsonArray
            .single()
            .jsonObject
            .getValue(key = "screen")
        assertNotEquals(
            illegal = first,
            actual = second,
        )
        assertEquals(
            expected = "stale",
            actual = errorCode(
                json = driver.call(
                    name = "kore_dispatch",
                    argumentsJson = """{"type":"open","json":{},"screen":$first}""",
                ),
            ),
        )

        withContext(context = Dispatchers.Main.immediate) {
            val model = checkNotNull(value = navigation.activeScreen(host = MainHost)?.viewModel)
            val dispatch = async(start = CoroutineStart.UNDISPATCHED) {
                driver.call(
                    name = "kore_dispatch",
                    argumentsJson = """{"type":"open","json":{},"screen":$second}""",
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
                .screens()
                .getValue(key = "screens")
                .jsonArray
                .single()
                .jsonObject["screen"],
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
        val first = driver
            .screens()
            .getValue(key = "screens")
            .jsonArray
            .single()
            .jsonObject
            .getValue(key = "screen")
        assertIs<KoreNavigationResult.Navigated>(
            value = driver
                .navigate(
                    type = "main",
                    json = "{}",
                ).outcome,
        )
        onNodeWithText(text = "main").assertIsDisplayed()
        val second = driver
            .screens()
            .getValue(key = "screens")
            .jsonArray
            .single()
            .jsonObject
            .getValue(key = "screen")
        assertNotEquals(
            illegal = first,
            actual = second,
        )

        coroutineScope {
            val request = async(context = Dispatchers.Main.immediate) {
                driver.call(
                    name = "kore_dispatch",
                    argumentsJson = """{"type":"open","json":{"back":true},"screen":$second}""",
                )
            }
            waitUntil(timeoutMillis = 3_000) { request.isCompleted }
            assertEquals(
                expected = "stale",
                actual = errorCode(json = request.await()),
            )
        }
        assertEquals(
            expected = first,
            actual = driver
                .screens()
                .getValue(key = "screens")
                .jsonArray
                .single()
                .jsonObject["screen"],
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
    fun givenUnnamedHost_whenDriverQueriesHosts_thenOmitsItAndKeepsMainAccessible() = runComposeUiTest {
        val navigation = startNavigation()
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
        )
        val unnamed = object : KoreHostKey {}
        val graph = object : KoreGraph(host = unnamed) {}
        val registry =
            KoreDestinationRegistry(
                destinations = listOf(
                    destination<Home>(type = "main"),
                    destination<PanelHome>(
                        type = "panel",
                        graph = graph,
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
        val screen = driver
            .screens()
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
                    argumentsJson = """{"host":"${MainHost.serialName}"}""",
                ),
            ),
        )
        assertEquals(
            expected = "unknown_host",
            actual = errorCode(
                json = driver.call(
                    name = "kore_back",
                    argumentsJson = """{"host":"unknown"}""",
                ),
            ),
        )
    }

    @Test
    fun givenSuspendedGuard_whenOrderTimesOut_thenReportsTimeoutWithoutDispatchError() = runComposeUiTest {
        val navigation = startNavigation()
        val driver = KoreDriver(
            navigation = navigation,
            specJson = driverSpec,
        )
        val releaseGuard = CompletableDeferred<Unit>()
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                destination<Home>(type = "main"),
                destination<Protected>(
                    type = "protected",
                    guarded = true,
                ),
            ),
            guards = listOf(
                element = KoreGuardEntry(key = Access::class) {
                    Guard {
                        releaseGuard.await()
                        GuardResult.Allow
                    }
                },
            ),
        )
        setContent {
            KoreNavHost(
                start = Home,
                registry = registry,
            )
        }
        onNodeWithText(text = "main").assertIsDisplayed()

        val screen = driver
            .screens()
            .getValue(key = "screens")
            .jsonArray
            .single()
            .jsonObject
            .getValue(key = "screen")
        try {
            val result = driver
                .call(
                    name = "kore_dispatch",
                    argumentsJson = """{"type":"open","json":{},"screen":$screen}""",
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

    private fun startNavigation(): KoreNavigation = startKoin {
        modules(
            modules = module {
                single { KoreNavigation() }
                viewModel { Model(handle = get()) }
            },
        )
    }.koin.get()

    private suspend fun assertExcludedScreen(
        driver: KoreDriver,
        host: String,
    ) {
        val screen = driver
            .screens()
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
    ) = KoreDestination(
        route = R::class,
        name = type,
        serialName = type,
        graph = graph,
        kind = DestinationKind.Screen,
        description = "",
        viewModel = Model::class,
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
    ) : UiIntent

    private data object Changed : UiEffect

    @Serializable private data class State(
        val count: Int = 0,
    ) : UiState

    private class Model(
        handle: SavedStateHandle,
    ) : KoreViewModel<State, Open, Changed>(
        savedStateHandle = handle,
        defaultUiState = { State() },
    ) {
        init {
            bindDriverState {
                Json.encodeToString(
                    serializer = State.serializer(),
                    value = it,
                )
            }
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
                        back = arguments["back"] == JsonPrimitive(value = true),
                    )
                },
                acceptsResult = { it is Open },
            ) { intent ->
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
