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
    fun cerrarKoin() {
        stopKoin()
    }

    @Test
    fun givenMultipleHosts_whenDispatchingToOne_thenReportsTheRedirectedNavigation() = runComposeUiTest {
        var redirect: Any? = null
        var allowTarget = true
        var allowDispatch = true
        val registry = KoreDestinationRegistry(
            listOf(
                destination<Home>("main"),
                destination<PanelHome>("panel", PanelGraph),
                destination<OtherHome>("other", OtherGraph),
                destination<Protected>("protected", PanelGraph, true),
                destination<Target>("target", PanelGraph),
                destination<Hidden>("hidden"),
            ),
            guards = listOf(
                KoreGuardEntry(Access::class) {
                    Guard { redirect?.let { GuardResult.Redirect(it) } ?: GuardResult.Allow }
                },
            ),
        )
        val koin = startKoin {
            modules(
                module {
                    viewModel { Model(get()) }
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
                    single { KoreDriver(get(), driverSpec, getOrNull()) }
                },
            )
        }.koin
        val driver = koin.get<KoreDriver>()
        val navigation = koin.get<KoreNavigation>()
        setContent {
            KoreNavigationScope(registry) {
                Row {
                    KoreNavHost(Home)
                    KoreNavHost(
                        PanelHome,
                        host = Panel,
                    )
                    KoreNavHost(
                        OtherHome,
                        host = OtherPanel,
                    )
                }
            }
            KoreNavHost(
                Hidden,
                registry = registry,
            )
        }
        onNodeWithText("main").assertIsDisplayed()
        onNodeWithText("panel").assertIsDisplayed()
        val screens = driver
            .screens()
            .getValue("screens")
            .jsonArray
            .associateBy { it.jsonObject["host"] }
        val panelName = "com.keltam.kore.driver.first.Panel"
        val otherName = "com.keltam.kore.driver.second.Panel"
        assertEquals(setOf(MainHost.serialName, panelName, otherName).map { JsonPrimitive(it) }.toSet(), screens.keys)
        val panel = screens.getValue(JsonPrimitive(panelName)).jsonObject
        assertEquals(
            "other",
            screens
                .getValue(JsonPrimitive(otherName))
                .jsonObject
                .obj("route")
                ?.string("type"),
        )
        val otherScreen = screens.getValue(JsonPrimitive(otherName)).jsonObject.getValue("screen")
        assertEquals(
            "forbidden",
            errorCode(
                driver.call(
                    "kore_dispatch",
                    """{"type":"secret","json":{},"host":"$otherName","screen":$otherScreen}""",
                ),
            ),
        )
        assertEquals("execution", errorCode(driver.call("kore_back", """{"host":"$otherName"}""")))
        val toolsBefore = driver.tools()
        assertEquals(JsonPrimitive("Panel lateral"), panel["description"])
        assertNull(screens.getValue(JsonPrimitive(otherName)).jsonObject["description"])
        assertEquals(JsonPrimitive(true), panel["stateAvailable"])
        val intent = panel
            .getValue("intents")
            .jsonArray
            .single()
            .jsonObject
        val destinations = intent.objects("navigatesTo")
        assertEquals(listOf("protected", "target"), destinations.map { it.string("type") })
        val destination = destinations.first()
        assertEquals("protected", destination.string("type"))
        assertEquals("Panel protegido", destination.string("description"))
        assertEquals(JsonPrimitive("open"), intent["type"])
        assertEquals(JsonPrimitive("Abre el panel protegido"), intent["description"])

        assertForbidden(driver.dispatch("secret", "{}", Panel).error)
        assertEquals(
            "forbidden",
            errorCode(
                driver.call(
                    "kore_dispatch",
                    """{"type":"secret","json":{},"host":"$panelName","screen":${panel.getValue("screen")}}""",
                ),
            ),
        )
        allowDispatch = false
        assertForbidden(driver.dispatch("open", "{}", Panel).error)
        allowDispatch = true

        val decoding = assertIs<KoreIntentDecodingException>(driver.dispatch("open", "{", Panel).error)
        assertEquals("JSON incorrecto (type: open)", decoding.message)
        val validation =
            assertIs<KoreIntentValidationException>(driver.dispatch("open", """{"value":0}""", Panel).error)
        assertEquals("El intent «open» incumple sus restricciones: /value: Debe ser positivo", validation.message)

        val execution = assertIs<IllegalStateException>(driver.dispatch("open", """{"fail":true}""", Panel).error)
        assertEquals("Fallo de la acción de prueba", execution.message)

        redirect = Target
        val dispatch = driver.dispatch("open", "{}", Panel)
        assertNull(dispatch.error)
        assertEquals(JsonPrimitive(1), dispatch.state?.jsonObject?.get("count"))
        assertEquals(listOf(Changed), dispatch.effects)
        assertEquals(KoreOrderStatus.Redirected, dispatch.navigation.single().status)
        onNodeWithText("target").assertIsDisplayed()
        assertEquals(
            KoreNavigationCause.GuardRedirect,
            driver
                .history()
                .value
                .single()
                .cause,
        )
        assertEquals(
            Panel,
            driver
                .history()
                .value
                .single()
                .host,
        )
        assertEquals(toolsBefore, driver.tools())

        redirect = null
        assertIs<KoreNavigationResult.Navigated>(driver.navigate("protected", "{}").outcome)
        onNodeWithText("protected").assertIsDisplayed()
        assertIs<KoreNavigationResult.Navigated>(driver.navigate("panel", "{}").outcome)
        onNodeWithText("panel").assertIsDisplayed()
        redirect = Target
        assertEquals(Target, assertIs<KoreNavigationResult.Navigated>(driver.back(Panel).outcome).route)
        assertEquals(
            KoreNavigationCause.GuardRedirect,
            driver
                .history()
                .value
                .last()
                .cause,
        )
        assertIs<KoreNavigationResult.Navigated>(driver.navigate("panel", "{}").outcome)
        onNodeWithText("panel").assertIsDisplayed()
        assertEquals(Target, assertIs<KoreNavigationResult.Navigated>(driver.back(Panel).outcome).route)
        assertEquals(
            KoreNavigationCause.Back,
            driver
                .history()
                .value
                .last()
                .cause,
        )
        assertEquals(JsonPrimitive(4), driver.spec()["schemaVersion"])

        // Un intent permitido puede pedir una ruta que la política oculta.
        redirect = null
        driver.navigate("panel", "{}")
        allowTarget = false
        onNodeWithText("panel").assertIsDisplayed()
        val filtered = driver
            .call(
                "kore_screen",
            ).jsonObject
            .objects("screens")
            .single { it.string("host") == panelName }
        val targets = filtered.objects("intents").single().objects("navigatesTo")
        assertEquals(listOf(destination), targets)
        val excludedDispatch = driver.dispatch("open", """{"hidden":true,"failAfterNavigation":true}""", panelName)
        assertNull(excludedDispatch.state)
        assertNull(excludedDispatch.stateShape)
        assertEquals(listOf(Changed), excludedDispatch.effects)
        assertEquals("execution", excludedDispatch.error?.driverCode())
        assertEquals("Fallo después de encolar la navegación", excludedDispatch.error?.message)
        assertNull(excludedDispatch.navigation.single().command)
        assertEquals(KoreOrderStatus.Applied, excludedDispatch.navigation.single().status)
        assertExcludedScreen(driver, panelName)
        assertForbidden(driver.dispatch("open", "{}", panelName).error)

        // Los redirects guardan el éxito y ocultan el destino final.
        redirect = Hidden
        assertTrue(driver.navigate("protected", "{}").excluded)
        assertExcludedScreen(driver, MainHost.serialName)
        val excludedJson = driver.call("kore_navigate", """{"type":"protected","json":{}}""").jsonObject
        assertEquals(setOf("status", "excluded"), excludedJson.keys)
        assertEquals(JsonPrimitive(true), excludedJson["excluded"])

        // Atrás puede volver a una entrada que la política excluyó tras montarla.
        redirect = null
        allowTarget = true
        assertIs<KoreNavigationResult.Navigated>(driver.navigate("target", "{}").outcome)
        assertIs<KoreNavigationResult.Navigated>(driver.navigate("panel", "{}").outcome)
        allowTarget = false
        assertTrue(driver.back(panelName).excluded)
        assertExcludedScreen(driver, panelName)
        assertTrue(navigation.activeHosts().contains(Panel))
    }

    @Test
    fun givenUndescribedIntents_whenDescribingDispatch_thenNamesOnlyVisibleIntents() = runComposeUiTest {
        val registry = KoreDestinationRegistry(listOf(destination<Home>("main")))
        val navigation = startNavigation()
        val spec = """
            {"schemaVersion":3,"modules":[{
                "screens":[{"route":{"type":"main"},"viewModel":"Model"}],
                "viewModels":[{"name":"Model","dispatchable":true,"intents":[
                    {"type":"open","action":{"description":"Anterior"}},
                    {"type":"close","description":"  ","action":{}},
                    {"type":"secret","action":{"driver":false}}
                ]}]
            }]}
        """.trimIndent()
        val driver = KoreDriver(navigation, spec)
        setContent {
            KoreNavigationScope(registry) { KoreNavHost(Home) }
        }
        onNodeWithText("main").assertIsDisplayed()
        val screen = driver
            .screens()
            .getValue("screens")
            .jsonArray
            .single()
            .jsonObject
            .getValue("screen")

        suspend fun describe(type: String): String {
            val arguments = Json.parseToJsonElement("""{"type":"$type","json":{},"screen":$screen}""").jsonObject
            return driver.toolDescription("kore_dispatch", arguments)
        }

        assertEquals("Ejecuta el intent `open`.", describe("open"))
        assertEquals("Ejecuta el intent `close`.", describe("close"))
        val generic = driver.tools().single { it.name == "kore_dispatch" }.description
        assertEquals(generic, describe("secret"))
        assertEquals(generic, describe("unknown"))
    }

    @Test
    fun givenMalformedDispatch_whenDescribingIt_thenUsesTheGenericDescription() = runComposeUiTest {
        val registry = KoreDestinationRegistry(listOf(destination<Home>("main")))
        val navigation = startNavigation()
        val driver = KoreDriver(navigation, driverSpec)
        setContent {
            KoreNavigationScope(registry) { KoreNavHost(Home) }
        }
        onNodeWithText("main").assertIsDisplayed()
        val screen = driver
            .screens()
            .getValue("screens")
            .jsonArray
            .single()
            .jsonObject
            .getValue("screen")
        val valid = Json.parseToJsonElement("""{"type":"open","json":{},"screen":$screen}""").jsonObject
        assertEquals("Abre el panel protegido", driver.toolDescription("kore_dispatch", valid))

        val generic = driver.tools().single { it.name == "kore_dispatch" }.description
        val invalid = listOf(
            valid - "json",
            valid + ("json" to JsonPrimitive("{}")),
            valid + ("extra" to JsonPrimitive(true)),
            valid + ("host" to JsonPrimitive(false)),
        )
        for (arguments in invalid.map(::JsonObject)) {
            assertEquals("invalid_arguments", errorCode(driver.call("kore_dispatch", arguments)))
            assertEquals(generic, driver.toolDescription("kore_dispatch", arguments))
        }
    }

    @Test
    fun givenReplacedScreenOnSameRoute_whenDispatchingToIt_thenReturnsStale() = runComposeUiTest {
        val queue = TestCoroutineScheduler()
        val registry = KoreDestinationRegistry(listOf(destination<Home>("main")))
        val koin = startKoin {
            modules(
                module {
                    single { KoreNavigation() }
                    viewModel {
                        val previous = KoreDispatchers.provider
                        KoreDispatchers.provider = object : DispatcherProvider {
                            override val main = StandardTestDispatcher(queue)
                        }
                        try {
                            Model(get())
                        } finally {
                            KoreDispatchers.provider = previous
                        }
                    }
                },
            )
        }.koin
        val navigation = koin.get<KoreNavigation>()
        val driver = KoreDriver(navigation, driverSpec)
        setContent {
            KoreNavHost(
                Home,
                registry = registry,
            )
        }
        onNodeWithText("main").assertIsDisplayed()

        val first = driver
            .screens()
            .getValue("screens")
            .jsonArray
            .single()
            .jsonObject
            .getValue("screen")
        assertIs<KoreNavigationResult.Navigated>(driver.navigate("main", "{}").outcome)
        onNodeWithText("main").assertIsDisplayed()
        val second = driver
            .screens()
            .getValue("screens")
            .jsonArray
            .single()
            .jsonObject
            .getValue("screen")
        assertNotEquals(first, second)
        assertEquals(
            "stale",
            errorCode(
                driver.call(
                    "kore_dispatch",
                    """{"type":"open","json":{},"screen":$first}""",
                ),
            ),
        )

        withContext(Dispatchers.Main.immediate) {
            val model = checkNotNull(navigation.activeScreen(MainHost)?.viewModel)
            val dispatch = async(start = CoroutineStart.UNDISPATCHED) {
                driver.call("kore_dispatch", """{"type":"open","json":{},"screen":$second}""")
            }
            assertTrue(!model.pendingWork.isIdle)
            assertIs<KoreNavigationResult.Navigated>(driver.navigate("main", "{}").outcome)
            queue.runCurrent()
            assertEquals("stale", errorCode(dispatch.await()))
            assertEquals(State(), model.uiState)
        }

        // La ruta anterior carece de guard y lector generado.
        val back = driver.call("kore_back").jsonObject
        assertEquals("navigated", back.string("status"))
        assertEquals("main", back.obj("route")?.string("type"))
        assertEquals(
            second,
            driver
                .screens()
                .getValue("screens")
                .jsonArray
                .single()
                .jsonObject["screen"],
        )
    }

    @Test
    fun givenSuspendingAction_whenItLeavesItsScreen_thenDispatchReturnsStale() = runComposeUiTest {
        val navigation = startNavigation()
        val driver = KoreDriver(navigation, driverSpec)
        val registry = KoreDestinationRegistry(listOf(destination<Home>("main")))
        setContent {
            KoreNavHost(
                Home,
                registry = registry,
            )
        }
        onNodeWithText("main").assertIsDisplayed()
        val first = driver
            .screens()
            .getValue("screens")
            .jsonArray
            .single()
            .jsonObject
            .getValue("screen")
        assertIs<KoreNavigationResult.Navigated>(driver.navigate("main", "{}").outcome)
        onNodeWithText("main").assertIsDisplayed()
        val second = driver
            .screens()
            .getValue("screens")
            .jsonArray
            .single()
            .jsonObject
            .getValue("screen")
        assertNotEquals(first, second)

        coroutineScope {
            val request = async(Dispatchers.Main.immediate) {
                driver.call("kore_dispatch", """{"type":"open","json":{"back":true},"screen":$second}""")
            }
            waitUntil(timeoutMillis = 3_000) { request.isCompleted }
            assertEquals("stale", errorCode(request.await()))
        }
        assertEquals(
            first,
            driver
                .screens()
                .getValue("screens")
                .jsonArray
                .single()
                .jsonObject["screen"],
        )
    }

    @Test
    fun givenKoinNavigation_whenScopeReceivesAnotherInstance_thenRejectsIt() {
        startNavigation()
        val registry = KoreDestinationRegistry(listOf(destination<Home>("main")))
        val error = assertFailsWith<IllegalStateException> {
            runComposeUiTest {
                setContent {
                    KoreNavigationScope(
                        registry,
                        navigation = KoreNavigation(),
                    ) {}
                }
                waitForIdle()
            }
        }
        assertContains(error.message.orEmpty(), "[Kore]")
        assertContains(error.message.orEmpty(), "koinInject<KoreNavigation>()")
    }

    @Test
    fun givenTwoScopes_whenOwnerUnmounts_thenNextScopeKeepsItsStackAndTakesOver() = runComposeUiTest {
        val navigation = startNavigation()
        val registry = KoreDestinationRegistry(listOf(destination<Home>("main"), destination<Hidden>("hidden")))
        val firstMounted = mutableStateOf(true)
        setContent {
            Row {
                if (firstMounted.value) {
                    KoreNavHost(
                        Home,
                        registry = registry,
                    )
                }
                KoreNavigationScope(
                    registry,
                    navigation = navigation,
                ) {
                    KoreNavHost(Hidden)
                }
            }
        }
        onNodeWithText("main").assertIsDisplayed()
        onNodeWithText("hidden").assertIsDisplayed()
        assertEquals("main", navigation.activeScreen(MainHost)?.route?.type)
        val before = navigation.activeScreenId(MainHost)

        runOnIdle { firstMounted.value = false }
        waitForIdle()
        assertEquals("hidden", navigation.activeScreen(MainHost)?.route?.type)
        assertNotEquals(before, navigation.activeScreenId(MainHost))
        assertIs<KoreNavigationResult.Navigated>(navigation.navigate("main", "{}"))
        assertEquals(
            "main",
            navigation.history.value
                .last()
                .to.type,
        )
        assertEquals(Hidden, assertIs<KoreNavigationResult.Navigated>(navigation.back()).route)
    }

    @Test
    fun givenUnnamedHost_whenDriverQueriesHosts_thenOmitsItAndKeepsMainAccessible() = runComposeUiTest {
        val navigation = startNavigation()
        val driver = KoreDriver(navigation, driverSpec)
        val unnamed = object : KoreHostKey {}
        val graph = object : KoreGraph(host = unnamed) {}
        val registry =
            KoreDestinationRegistry(listOf(destination<Home>("main"), destination<PanelHome>("panel", graph)))
        setContent {
            KoreNavigationScope(registry) {
                Row {
                    KoreNavHost(
                        PanelHome,
                        host = unnamed,
                    )
                    KoreNavHost(Home)
                }
            }
        }
        onNodeWithText("panel").assertIsDisplayed()
        assertTrue(unnamed in navigation.activeHosts())
        val screen = driver
            .screens()
            .getValue("screens")
            .jsonArray
            .single()
            .jsonObject
        assertEquals(MainHost.serialName, screen.string("host"))
        assertEquals("execution", errorCode(driver.call("kore_back", """{"host":"${MainHost.serialName}"}""")))
        assertEquals("unknown_host", errorCode(driver.call("kore_back", """{"host":"desconocido"}""")))
    }

    @Test
    fun givenSuspendedGuard_whenOrderTimesOut_thenReportsTimeoutWithoutDispatchError() = runComposeUiTest {
        val navigation = startNavigation()
        val driver = KoreDriver(navigation, driverSpec)
        val releaseGuard = CompletableDeferred<Unit>()
        val registry = KoreDestinationRegistry(
            listOf(
                destination<Home>("main"),
                destination<Protected>(
                    "protected",
                    guarded = true,
                ),
            ),
            guards = listOf(
                KoreGuardEntry(Access::class) {
                    Guard {
                        releaseGuard.await()
                        GuardResult.Allow
                    }
                },
            ),
        )
        setContent {
            KoreNavHost(
                Home,
                registry = registry,
            )
        }
        onNodeWithText("main").assertIsDisplayed()

        val screen = driver
            .screens()
            .getValue("screens")
            .jsonArray
            .single()
            .jsonObject
            .getValue("screen")
        try {
            val result = driver.call("kore_dispatch", """{"type":"open","json":{},"screen":$screen}""").jsonObject
            assertNull(result["error"])
            val order = result
                .getValue("navigation")
                .jsonArray
                .single()
                .jsonObject
            assertEquals(setOf("status"), order.keys)
            assertEquals("timed_out", order.string("status"))
        } finally {
            releaseGuard.complete(Unit)
        }
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithText(
                "protected",
                useUnmergedTree = true,
            ).fetchSemanticsNodes().size == 1
        }
        onNodeWithText(
            "protected",
            useUnmergedTree = true,
        ).assertIsDisplayed()
    }

    private fun startNavigation(): KoreNavigation = startKoin {
        modules(
            module {
                single { KoreNavigation() }
                viewModel { Model(get()) }
            },
        )
    }.koin.get()

    private suspend fun assertExcludedScreen(
        driver: KoreDriver,
        host: String,
    ) {
        val screen = driver
            .screens()
            .getValue("screens")
            .jsonArray
            .map { it.jsonObject }
            .single { it["host"] == JsonPrimitive(host) }
        assertEquals(setOf("host", "excluded"), screen.keys)
        assertEquals(JsonPrimitive(true), screen["excluded"])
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
        decode = { KoreNavigationResult.Navigated(Json.decodeFromString<R>(it)) },
        install = { nav, transition, registry ->
            koreDestination<R, Model>(DestinationKind.Screen, nav, transition, registry) { BasicText(type) }
        },
        screenGuards = if (guarded) listOf(Access::class) else emptyList(),
        readRoute = if (guarded) ({ it.toRoute<R>() }) else null,
        encodeRoute = { Json.encodeToJsonElement(serializer<R>(), it as R).jsonObject },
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
    ) : KoreViewModel<State, Open, Changed>(handle, { State() }) {
        init {
            bindDriverState { Json.encodeToString(State.serializer(), it) }
            bindKoreIntents(
                { type, json ->
                    if (json == "{") {
                        throw KoreIntentDecodingException(type, "JSON incorrecto")
                    }
                    if (json == """{"value":0}""") {
                        throw KoreIntentValidationException(
                            type,
                            listOf(KoreIntentViolation("/value", "min", "Debe ser positivo")),
                        )
                    }
                    val arguments = Json.parseToJsonElement(json).jsonObject
                    Open(
                        fail = arguments["fail"] == JsonPrimitive(true),
                        hidden = arguments["hidden"] == JsonPrimitive(true),
                        failAfterNavigation = arguments["failAfterNavigation"] == JsonPrimitive(true),
                        back = arguments["back"] == JsonPrimitive(true),
                    )
                },
                { it is Open },
            ) { intent ->
                check(!intent.fail) { "Fallo de la acción de prueba" }
                setUiState { copy(count = count + 1) }
                sendUiEffect(Changed)
                val navigator = navigatorForAction(
                    "Model",
                    "open",
                    setOf(Protected::class, Target::class),
                    emptySet(),
                    currentCoroutineContext(),
                )
                if (intent.back) {
                    navigator.back()
                    awaitCancellation()
                }
                navigator.navigate(if (intent.hidden) Target else Protected)
                check(!intent.failAfterNavigation) { "Fallo después de encolar la navegación" }
            }
        }
    }
}
