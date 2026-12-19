package com.keltam.kore.navigation

import androidx.lifecycle.ViewModelStore
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.DialogNavigator
import androidx.navigation.compose.composable
import androidx.navigation.compose.dialog
import androidx.navigation.createGraph
import androidx.navigation.toRoute
import com.keltam.kore.DestinationKind
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.serializer
import org.w3c.dom.HTMLBaseElement
import org.w3c.dom.events.Event
import kotlin.coroutines.resume
import kotlin.reflect.KClass
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class BrowserHistoryTest {
    private lateinit var base: HTMLBaseElement

    @BeforeTest
    fun setBase() {
        base = (document.createElement("base") as HTMLBaseElement).apply { href = "/" }
        val head = checkNotNull(document.head)
        head.insertBefore(base, head.firstChild)
    }

    @AfterTest
    fun removeBase() {
        base.parentNode?.removeChild(base)
    }

    @Test
    fun givenDocumentBase_whenOpeningAndWritingUrls_thenKeepsTheAppUnderItsBasePath() = runTest {
        val history = window.history
        val originalUrl = window.location.href
        val originalState = history.state
        base.href = "/notas/"
        val controller = NavHostController()
        controller.navigatorProvider.addNavigator(ComposeNavigator())
        controller.graph = controller.createGraph(startDestination = Home) {
            composable<Home> {}
            composable<Note> {}
            composable<Hidden> {}
        }
        val router = KoreHostRouter(
            KoreDestinationRegistry(
                listOf(
                    destination<Home>("home", "notes"),
                    destination<Note>("note", "notes/{id}"),
                    destination<Hidden>("hidden", null),
                ),
            ),
            backgroundScope,
        ) { false }
        val unmount = router.mount(MainHost, controller, Home)
        val binding = backgroundScope.launch { bindKoreBrowserHistory(controller, router) }
        try {
            history.replaceState(null, "", "/notas/notes/42?title=Entrada#ignorado")
            val initialUrl = checkNotNull(browserInitialUrl).invoke()
            assertEquals("/notes/42?title=Entrada", initialUrl)
            assertEquals(KoreNavigationResult.Navigated(Note(42, "Entrada")), router.open(initialUrl))
            runCurrent()
            assertEquals("/notas/notes/42?title=Entrada", window.location.pathname + window.location.search)

            controller.navigate(Hidden) { popUpTo(controller.graph.id) { inclusive = true } }
            runCurrent()
            assertEquals("/notas/", window.location.pathname)
            assertEquals("", window.location.search)
        } finally {
            binding.cancel()
            unmount()
            runCurrent()
            history.replaceState(originalState, "", originalUrl)
        }
    }

    @Test
    fun givenUnrestorableHistoryEntries_whenGoingBack_thenReplacesTheirStateAndUrl() = runTest {
        val history = window.history
        val originalUrl = window.location.href
        val originalState = history.state
        val controller = NavHostController()
        controller.navigatorProvider.addNavigator(ComposeNavigator())
        controller.graph = controller.createGraph(startDestination = Home) { composable<Home> {} }
        val router = KoreHostRouter(
            KoreDestinationRegistry(
                listOf(
                    destination<Home>("home", "notes"),
                    destination<Exit>("exit", "salida"),
                ),
            ),
            backgroundScope,
        ) { false }
        val unmount = router.mount(MainHost, controller, Home)
        val binding = backgroundScope.launch { bindKoreBrowserHistory(controller, router) }
        try {
            runCurrent()
            val currentState = history.state
            history.pushState("""kore:[["unknown",{}]]""", "", "/desconocida")
            history.pushState("""kore:[["exit",{}]]""", "", "/salida")
            history.pushState(currentState, "", "/notes")
            val length = history.length

            repeat(2) {
                moveHistory(-1)
                runCurrent()
                assertEquals(Home, controller.currentBackStackEntry?.toRoute<Home>())
                assertEquals("/notes", window.location.pathname)
                assertEquals(currentState, history.state)
                assertEquals(length, history.length)
            }
            moveHistory(1)
            runCurrent()
            assertEquals("/notes", window.location.pathname)
            assertEquals(currentState, history.state)
        } finally {
            binding.cancel()
            unmount()
            runCurrent()
            history.replaceState(originalState, "", originalUrl)
        }
    }

    @Test
    fun givenInitialUrl_whenNavigatingAndMovingHistory_thenRestoresRoutesAndUrls() = runTest {
        removeBase()
        val history = window.history
        val originalUrl = window.location.href
        val originalState = history.state
        val controller = NavHostController()
        controller.navigatorProvider.addNavigator(ComposeNavigator())
        controller.navigatorProvider.addNavigator(DialogNavigator())
        controller.graph = controller.createGraph(startDestination = Home) {
            composable<Home> {}
            composable<Note> {}
            composable<Exit> {}
            composable<Hidden> {}
            composable<Protected> {}
            dialog<Overlay> {}
        }
        val registry = KoreDestinationRegistry(
            listOf(
                destination<Home>("home", "notes"),
                destination<Note>("note", "notes/{id}"),
                destination<Exit>("exit", "salida"),
                destination<Hidden>("hidden", null),
                destination<Overlay>("overlay", "overlay", DestinationKind.Dialog),
                destination<Protected>(
                    "protected",
                    "privado",
                    guards = listOf(Private::class),
                ),
            ),
            guards = listOf(KoreGuardEntry(Private::class) { Guard { GuardResult.Redirect(Hidden) } }),
        )
        val router = KoreHostRouter(registry, backgroundScope) { false }
        val unmount = router.mount(MainHost, controller, Home)
        val binding = backgroundScope.launch { bindKoreBrowserHistory(controller, router) }
        try {
            history.replaceState(null, "", "/notes/4?title=Inicial")
            val initialUrl = checkNotNull(browserInitialUrl).invoke()
            runCurrent()
            assertEquals(KoreNavigationResult.Navigated(Note(4, "Inicial")), router.open(initialUrl))
            runCurrent()
            assertEquals(Note(4, "Inicial"), controller.currentBackStackEntry?.toRoute<Note>())
            assertEquals(Home, controller.previousBackStackEntry?.toRoute<Home>())
            assertEquals("/notes/4?title=Inicial", window.location.pathname + window.location.search)

            controller.navigate(Exit) { popUpTo(controller.graph.id) { inclusive = true } }
            runCurrent()
            assertNull(controller.previousBackStackEntry)
            assertEquals("/salida", window.location.pathname)

            controller.navigate(Note(7, "a/b"))
            runCurrent()
            assertEquals("/notes/7?title=a%2Fb", window.location.pathname + window.location.search)

            controller.navigate(Overlay)
            runCurrent()
            assertEquals("/notes/7?title=a%2Fb", window.location.pathname + window.location.search)

            moveHistory(-1)
            runCurrent()
            assertEquals(Note(7, "a/b"), controller.currentBackStackEntry?.toRoute<Note>())
            moveHistory(-1)
            runCurrent()
            assertEquals(Exit, controller.currentBackStackEntry?.toRoute<Exit>())
            assertNull(controller.previousBackStackEntry)
            assertEquals("/salida", window.location.pathname)

            moveHistory(1)
            runCurrent()
            assertEquals(Note(7, "a/b"), controller.currentBackStackEntry?.toRoute<Note>())
            assertEquals(Exit, controller.previousBackStackEntry?.toRoute<Exit>())
            moveHistory(1)
            runCurrent()
            assertEquals(Overlay, controller.currentBackStackEntry?.toRoute<Overlay>())
            assertEquals("/notes/7?title=a%2Fb", window.location.pathname + window.location.search)

            controller.navigate(Hidden)
            runCurrent()
            assertEquals("/notes/7?title=a%2Fb", window.location.pathname + window.location.search)

            controller.navigate(Hidden) { popUpTo(controller.graph.id) { inclusive = true } }
            runCurrent()
            assertNull(controller.previousBackStackEntry)
            assertEquals("/", window.location.pathname)
            assertEquals("", window.location.search)

            controller.navigate(Exit)
            runCurrent()
            assertEquals("/salida", window.location.pathname)
            assertEquals(KoreNavigationResult.Navigated(Hidden), router.open("/privado"))
            runCurrent()
            assertNull(controller.previousBackStackEntry)
            assertEquals("/", window.location.pathname)
        } finally {
            binding.cancel()
            unmount()
            runCurrent()
            history.replaceState(originalState, "", originalUrl)
        }
    }

    @Test
    fun givenRevokedAccess_whenGoingBack_thenReplacesProtectedEntryAndPreservesForward() = runTest {
        val history = window.history
        val originalUrl = window.location.href
        val originalState = history.state
        val decision = CompletableDeferred<GuardResult>()
        var allowed = true
        val registry = KoreDestinationRegistry(
            listOf(
                destination<Home>("home", "notes"),
                destination<Protected>(
                    "protected",
                    "privado",
                    guards = listOf(Private::class),
                ),
                destination<Exit>("exit", "salida"),
                destination<Hidden>("login", "entrar"),
            ),
            guards = listOf(
                KoreGuardEntry(Private::class) {
                    Guard { if (allowed) GuardResult.Allow else decision.await() }
                },
            ),
        )
        val controller = NavHostController()
        // El guard lee el SavedStateHandle de la entrada: sin composición, el almacén se asigna a mano.
        controller.setViewModelStore(ViewModelStore())
        controller.navigatorProvider.addNavigator(ComposeNavigator())
        controller.graph = controller.createGraph(startDestination = Home) {
            composable<Home> {}
            composable<Protected> {}
            composable<Exit> {}
            composable<Hidden> {}
        }
        val router = KoreHostRouter(registry, backgroundScope) { false }
        val unmount = router.mount(MainHost, controller, Home)
        val binding = backgroundScope.launch { bindKoreBrowserHistory(controller, router) }
        try {
            runCurrent()
            assertEquals(KoreNavigationResult.Navigated(Protected), router.open("/privado"))
            runCurrent()
            controller.navigate(Exit)
            runCurrent()
            val length = history.length
            allowed = false

            moveHistory(-1)
            runCurrent()
            assertEquals(Protected, controller.currentBackStackEntry?.toRoute<Protected>())
            val restored = checkNotNull(router.activation(controller))
            // El runner no compone. Se ejecuta el mismo check que dispara el destino al dibujarse.
            val check = launch { router.approve(controller, restored) }
            runCurrent()
            assertEquals("/privado", window.location.pathname)
            decision.complete(GuardResult.Redirect(Hidden))
            check.join()
            runCurrent()
            assertEquals("/entrar", window.location.pathname)
            assertEquals(length, history.length)

            moveHistory(-1)
            runCurrent()
            assertEquals(Home, controller.currentBackStackEntry?.toRoute<Home>())
            moveHistory(1)
            runCurrent()
            assertEquals(Hidden, controller.currentBackStackEntry?.toRoute<Hidden>())
            moveHistory(1)
            runCurrent()
            assertEquals(Exit, controller.currentBackStackEntry?.toRoute<Exit>())
            assertEquals("/salida", window.location.pathname)
        } finally {
            binding.cancel()
            unmount()
            runCurrent()
            history.replaceState(originalState, "", originalUrl)
        }
    }

    private inline fun <reified R : Any> destination(
        name: String,
        pattern: String?,
        kind: DestinationKind = DestinationKind.Screen,
        guards: List<KClass<out KoreGuardKey>> = emptyList(),
    ): KoreDestination {
        val serializer = serializer<R>()
        return KoreDestination(
            R::class,
            name,
            name,
            Main,
            kind,
            "",
            Unit::class,
            decode = { KoreNavigationResult.Navigated(Json.decodeFromString(serializer, it)) },
            install = { _, _, _ ->
                if (kind == DestinationKind.Dialog) {
                    dialog<R> {}
                } else {
                    composable<R> {}
                }
            },
            screenGuards = guards,
            readRoute = { it.toRoute<R>() },
            encodeRoute = { Json.encodeToJsonElement(serializer, it as R).jsonObject },
            deepLink = pattern,
            routeDescriptor = serializer.descriptor,
        )
    }

    private suspend fun moveHistory(delta: Int): Unit = suspendCancellableCoroutine { continuation ->
        lateinit var listener: (Event) -> Unit
        listener = {
            window.removeEventListener("popstate", listener)
            continuation.resume(Unit)
        }
        window.addEventListener("popstate", listener)
        continuation.invokeOnCancellation { window.removeEventListener("popstate", listener) }
        window.history.go(delta)
    }

    @Serializable private data object Home

    @Serializable private data object Exit

    @Serializable private data object Hidden

    @Serializable private data object Overlay

    @Serializable private data object Protected

    private object Private : KoreGuardKey

    @Serializable private data class Note(
        val id: Int,
        val title: String = "",
    )
}
