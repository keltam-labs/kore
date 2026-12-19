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
        base = (document.createElement(localName = "base") as HTMLBaseElement).apply { href = "/" }
        val head = checkNotNull(value = document.head)
        head.insertBefore(
            node = base,
            child = head.firstChild,
        )
    }

    @AfterTest
    fun removeBase() {
        base.parentNode?.removeChild(child = base)
    }

    @Test
    fun givenDocumentBase_whenOpeningAndWritingUrls_thenKeepsTheAppUnderItsBasePath() = runTest {
        val history = window.history
        val originalUrl = window.location.href
        val originalState = history.state
        base.href = "/notas/"
        val controller = NavHostController()
        controller.navigatorProvider.addNavigator(navigator = ComposeNavigator())
        controller.graph = controller.createGraph(startDestination = Home) {
            composable<Home> {}
            composable<Note> {}
            composable<Hidden> {}
        }
        val router = KoreHostRouter(
            registry = KoreDestinationRegistry(
                destinations = listOf(
                    destination<Home>(
                        name = "home",
                        pattern = "notes",
                    ),
                    destination<Note>(
                        name = "note",
                        pattern = "notes/{id}",
                    ),
                    destination<Hidden>(
                        name = "hidden",
                        pattern = null,
                    ),
                ),
            ),
            scope = backgroundScope,
        ) { false }
        val unmount = router.mount(
            host = MainHost,
            controller = controller,
            start = Home,
        )
        val binding = backgroundScope.launch {
            bindKoreBrowserHistory(
                controller = controller,
                router = router,
            )
        }
        try {
            history.replaceState(
                data = null,
                title = "",
                url = "/notas/notes/42?title=Entrada#ignorado",
            )
            val initialUrl = checkNotNull(value = browserInitialUrl).invoke()
            assertEquals(
                expected = "/notes/42?title=Entrada",
                actual = initialUrl,
            )
            assertEquals(
                expected = KoreNavigationResult.Navigated(
                    route = Note(
                        id = 42,
                        title = "Entrada",
                    ),
                ),
                actual = router.open(url = initialUrl),
            )
            runCurrent()
            assertEquals(
                expected = "/notas/notes/42?title=Entrada",
                actual =
                    window.location.pathname + window.location.search,
            )

            controller.navigate(route = Hidden) { popUpTo(id = controller.graph.id) { inclusive = true } }
            runCurrent()
            assertEquals(
                expected = "/notas/",
                actual = window.location.pathname,
            )
            assertEquals(
                expected = "",
                actual = window.location.search,
            )
        } finally {
            binding.cancel()
            unmount()
            runCurrent()
            history.replaceState(
                data = originalState,
                title = "",
                url = originalUrl,
            )
        }
    }

    @Test
    fun givenUnrestorableHistoryEntries_whenGoingBack_thenReplacesTheirStateAndUrl() = runTest {
        val history = window.history
        val originalUrl = window.location.href
        val originalState = history.state
        val controller = NavHostController()
        controller.navigatorProvider.addNavigator(navigator = ComposeNavigator())
        controller.graph = controller.createGraph(startDestination = Home) { composable<Home> {} }
        val router = KoreHostRouter(
            registry = KoreDestinationRegistry(
                destinations = listOf(
                    destination<Home>(
                        name = "home",
                        pattern = "notes",
                    ),
                    destination<Exit>(
                        name = "exit",
                        pattern = "salida",
                    ),
                ),
            ),
            scope = backgroundScope,
        ) { false }
        val unmount = router.mount(
            host = MainHost,
            controller = controller,
            start = Home,
        )
        val binding = backgroundScope.launch {
            bindKoreBrowserHistory(
                controller = controller,
                router = router,
            )
        }
        try {
            runCurrent()
            val currentState = history.state
            history.pushState(
                data = """kore:[["unknown",{}]]""",
                title = "",
                url = "/desconocida",
            )
            history.pushState(
                data = """kore:[["exit",{}]]""",
                title = "",
                url = "/salida",
            )
            history.pushState(
                data = currentState,
                title = "",
                url = "/notes",
            )
            val length = history.length

            repeat(times = 2) {
                moveHistory(delta = -1)
                runCurrent()
                assertEquals(
                    expected = Home,
                    actual = controller.currentBackStackEntry?.toRoute<Home>(),
                )
                assertEquals(
                    expected = "/notes",
                    actual = window.location.pathname,
                )
                assertEquals(
                    expected = currentState,
                    actual = history.state,
                )
                assertEquals(
                    expected = length,
                    actual = history.length,
                )
            }
            moveHistory(delta = 1)
            runCurrent()
            assertEquals(
                expected = "/notes",
                actual = window.location.pathname,
            )
            assertEquals(
                expected = currentState,
                actual = history.state,
            )
        } finally {
            binding.cancel()
            unmount()
            runCurrent()
            history.replaceState(
                data = originalState,
                title = "",
                url = originalUrl,
            )
        }
    }

    @Test
    fun givenInitialUrl_whenNavigatingAndMovingHistory_thenRestoresRoutesAndUrls() = runTest {
        removeBase()
        val history = window.history
        val originalUrl = window.location.href
        val originalState = history.state
        val controller = NavHostController()
        controller.navigatorProvider.addNavigator(navigator = ComposeNavigator())
        controller.navigatorProvider.addNavigator(navigator = DialogNavigator())
        controller.graph = controller.createGraph(startDestination = Home) {
            composable<Home> {}
            composable<Note> {}
            composable<Exit> {}
            composable<Hidden> {}
            composable<Protected> {}
            dialog<Overlay> {}
        }
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                destination<Home>(
                    name = "home",
                    pattern = "notes",
                ),
                destination<Note>(
                    name = "note",
                    pattern = "notes/{id}",
                ),
                destination<Exit>(
                    name = "exit",
                    pattern = "salida",
                ),
                destination<Hidden>(
                    name = "hidden",
                    pattern = null,
                ),
                destination<Overlay>(
                    name = "overlay",
                    pattern = "overlay",
                    kind = DestinationKind.Dialog,
                ),
                destination<Protected>(
                    name = "protected",
                    pattern = "privado",
                    guards = listOf(element = Private::class),
                ),
            ),
            guards = listOf(
                element = KoreGuardEntry(key = Private::class) { Guard { GuardResult.Redirect(route = Hidden) } },
            ),
        )
        val router = KoreHostRouter(
            registry = registry,
            scope = backgroundScope,
        ) { false }
        val unmount = router.mount(
            host = MainHost,
            controller = controller,
            start = Home,
        )
        val binding = backgroundScope.launch {
            bindKoreBrowserHistory(
                controller = controller,
                router = router,
            )
        }
        try {
            history.replaceState(
                data = null,
                title = "",
                url = "/notes/4?title=Inicial",
            )
            val initialUrl = checkNotNull(value = browserInitialUrl).invoke()
            runCurrent()
            assertEquals(
                expected = KoreNavigationResult.Navigated(
                    route = Note(
                        id = 4,
                        title = "Inicial",
                    ),
                ),
                actual = router.open(url = initialUrl),
            )
            runCurrent()
            assertEquals(
                expected = Note(
                    id = 4,
                    title = "Inicial",
                ),
                actual = controller.currentBackStackEntry?.toRoute<Note>(),
            )
            assertEquals(
                expected = Home,
                actual = controller.previousBackStackEntry?.toRoute<Home>(),
            )
            assertEquals(
                expected = "/notes/4?title=Inicial",
                actual = window.location.pathname + window.location.search,
            )

            controller.navigate(route = Exit) { popUpTo(id = controller.graph.id) { inclusive = true } }
            runCurrent()
            assertNull(actual = controller.previousBackStackEntry)
            assertEquals(
                expected = "/salida",
                actual = window.location.pathname,
            )

            controller.navigate(
                route = Note(
                    id = 7,
                    title = "a/b",
                ),
            )
            runCurrent()
            assertEquals(
                expected = "/notes/7?title=a%2Fb",
                actual = window.location.pathname + window.location.search,
            )

            controller.navigate(route = Overlay)
            runCurrent()
            assertEquals(
                expected = "/notes/7?title=a%2Fb",
                actual = window.location.pathname + window.location.search,
            )

            moveHistory(delta = -1)
            runCurrent()
            assertEquals(
                expected = Note(
                    id = 7,
                    title = "a/b",
                ),
                actual = controller.currentBackStackEntry?.toRoute<Note>(),
            )
            moveHistory(delta = -1)
            runCurrent()
            assertEquals(
                expected = Exit,
                actual = controller.currentBackStackEntry?.toRoute<Exit>(),
            )
            assertNull(actual = controller.previousBackStackEntry)
            assertEquals(
                expected = "/salida",
                actual = window.location.pathname,
            )

            moveHistory(delta = 1)
            runCurrent()
            assertEquals(
                expected = Note(
                    id = 7,
                    title = "a/b",
                ),
                actual = controller.currentBackStackEntry?.toRoute<Note>(),
            )
            assertEquals(
                expected = Exit,
                actual = controller.previousBackStackEntry?.toRoute<Exit>(),
            )
            moveHistory(delta = 1)
            runCurrent()
            assertEquals(
                expected = Overlay,
                actual = controller.currentBackStackEntry?.toRoute<Overlay>(),
            )
            assertEquals(
                expected = "/notes/7?title=a%2Fb",
                actual = window.location.pathname + window.location.search,
            )

            controller.navigate(route = Hidden)
            runCurrent()
            assertEquals(
                expected = "/notes/7?title=a%2Fb",
                actual = window.location.pathname + window.location.search,
            )

            controller.navigate(route = Hidden) { popUpTo(id = controller.graph.id) { inclusive = true } }
            runCurrent()
            assertNull(actual = controller.previousBackStackEntry)
            assertEquals(
                expected = "/",
                actual = window.location.pathname,
            )
            assertEquals(
                expected = "",
                actual = window.location.search,
            )

            controller.navigate(route = Exit)
            runCurrent()
            assertEquals(
                expected = "/salida",
                actual = window.location.pathname,
            )
            assertEquals(
                expected = KoreNavigationResult.Navigated(route = Hidden),
                actual = router.open(url = "/privado"),
            )
            runCurrent()
            assertNull(actual = controller.previousBackStackEntry)
            assertEquals(
                expected = "/",
                actual = window.location.pathname,
            )
        } finally {
            binding.cancel()
            unmount()
            runCurrent()
            history.replaceState(
                data = originalState,
                title = "",
                url = originalUrl,
            )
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
            destinations = listOf(
                destination<Home>(
                    name = "home",
                    pattern = "notes",
                ),
                destination<Protected>(
                    name = "protected",
                    pattern = "privado",
                    guards = listOf(element = Private::class),
                ),
                destination<Exit>(
                    name = "exit",
                    pattern = "salida",
                ),
                destination<Hidden>(
                    name = "login",
                    pattern = "entrar",
                ),
            ),
            guards = listOf(
                element = KoreGuardEntry(key = Private::class) {
                    Guard { if (allowed) GuardResult.Allow else decision.await() }
                },
            ),
        )
        val controller = NavHostController()
        // El guard lee el SavedStateHandle de la entrada: sin composición, el almacén se asigna a mano.
        controller.setViewModelStore(viewModelStore = ViewModelStore())
        controller.navigatorProvider.addNavigator(navigator = ComposeNavigator())
        controller.graph = controller.createGraph(startDestination = Home) {
            composable<Home> {}
            composable<Protected> {}
            composable<Exit> {}
            composable<Hidden> {}
        }
        val router = KoreHostRouter(
            registry = registry,
            scope = backgroundScope,
        ) { false }
        val unmount = router.mount(
            host = MainHost,
            controller = controller,
            start = Home,
        )
        val binding = backgroundScope.launch {
            bindKoreBrowserHistory(
                controller = controller,
                router = router,
            )
        }
        try {
            runCurrent()
            assertEquals(
                expected = KoreNavigationResult.Navigated(route = Protected),
                actual = router.open(url = "/privado"),
            )
            runCurrent()
            controller.navigate(route = Exit)
            runCurrent()
            val length = history.length
            allowed = false

            moveHistory(delta = -1)
            runCurrent()
            assertEquals(
                expected = Protected,
                actual = controller.currentBackStackEntry?.toRoute<Protected>(),
            )
            val restored = checkNotNull(value = router.activation(controller = controller))
            // El runner no compone. Se ejecuta el mismo check que dispara el destino al dibujarse.
            val check = launch {
                router.approve(
                    controller = controller,
                    active = restored,
                )
            }
            runCurrent()
            assertEquals(
                expected = "/privado",
                actual = window.location.pathname,
            )
            decision.complete(value = GuardResult.Redirect(route = Hidden))
            check.join()
            runCurrent()
            assertEquals(
                expected = "/entrar",
                actual = window.location.pathname,
            )
            assertEquals(
                expected = length,
                actual = history.length,
            )

            moveHistory(delta = -1)
            runCurrent()
            assertEquals(
                expected = Home,
                actual = controller.currentBackStackEntry?.toRoute<Home>(),
            )
            moveHistory(delta = 1)
            runCurrent()
            assertEquals(
                expected = Hidden,
                actual = controller.currentBackStackEntry?.toRoute<Hidden>(),
            )
            moveHistory(delta = 1)
            runCurrent()
            assertEquals(
                expected = Exit,
                actual = controller.currentBackStackEntry?.toRoute<Exit>(),
            )
            assertEquals(
                expected = "/salida",
                actual = window.location.pathname,
            )
        } finally {
            binding.cancel()
            unmount()
            runCurrent()
            history.replaceState(
                data = originalState,
                title = "",
                url = originalUrl,
            )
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
            route = R::class,
            name = name,
            serialName = name,
            graph = Main,
            kind = kind,
            description = "",
            viewModel = Unit::class,
            decode = {
                KoreNavigationResult.Navigated(
                    route = Json.decodeFromString(
                        deserializer = serializer,
                        string = it,
                    ),
                )
            },
            install = { _, _, _ ->
                if (kind == DestinationKind.Dialog) {
                    dialog<R> {}
                } else {
                    composable<R> {}
                }
            },
            screenGuards = guards,
            readRoute = { it.toRoute<R>() },
            encodeRoute = {
                Json
                    .encodeToJsonElement(
                        serializer = serializer,
                        value = it as R,
                    ).jsonObject
            },
            deepLink = pattern,
            routeDescriptor = serializer.descriptor,
        )
    }

    private suspend fun moveHistory(delta: Int): Unit = suspendCancellableCoroutine { continuation ->
        lateinit var listener: (Event) -> Unit
        listener = {
            window.removeEventListener(
                type = "popstate",
                callback = listener,
            )
            continuation.resume(value = Unit)
        }
        window.addEventListener(
            type = "popstate",
            callback = listener,
        )
        continuation.invokeOnCancellation {
            window.removeEventListener(
                type = "popstate",
                callback = listener,
            )
        }
        window.history.go(delta = delta)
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
