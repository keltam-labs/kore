package com.keltam.kore.agent.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.waitUntilExactlyOneExists
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.keltam.kore.DestinationKind
import com.keltam.kore.agent.LlmBlock
import com.keltam.kore.agent.LlmClient
import com.keltam.kore.agent.LlmResponse
import com.keltam.kore.agent.LlmStopReason
import com.keltam.kore.driver.KoreDriver
import com.keltam.kore.navigation.KoreDestination
import com.keltam.kore.navigation.KoreDestinationRegistry
import com.keltam.kore.navigation.KoreNavHost
import com.keltam.kore.navigation.KoreNavigation
import com.keltam.kore.navigation.KoreNavigationResult
import com.keltam.kore.navigation.KoreNavigationScope
import com.keltam.kore.navigation.Main
import com.keltam.kore.speech.FakeSpeechRecognizer
import com.keltam.kore.speech.SpeechEvent
import com.keltam.kore.speech.SpeechRecognizer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.isActive
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class AgentChatOwnerTest {
    @AfterTest
    fun closeKoin() {
        stopKoin()
    }

    @Test
    fun givenNoParent_whenChatLeavesComposition_thenClearsViewModelAndStartsFresh() = runComposeUiTest {
        startKoin {
            modules(
                AgentChatKore().koinModule,
                module {
                    single {
                        KoreDriver(
                            navigation = KoreNavigation(),
                            specJson = """{"modules":[]}""",
                        )
                    }
                    single<LlmClient> { LlmClient { error(message = "El test no envía mensajes") } }
                },
            )
        }
        var shown by mutableStateOf(value = true)
        lateinit var chat: AgentChatViewModel
        setContent {
            // Compose Desktop aporta un propietario por defecto: se prueba directamente la rama sin propietario.
            if (shown) {
                chat = agentChatViewModel(owner = rememberAgentChatOwner(parent = null))
            }
        }

        val original = runOnIdle {
            assertTrue(actual = chat.viewModelScope.isActive)
            chat.also { shown = false }
        }
        runOnIdle {
            assertFalse(actual = original.viewModelScope.isActive)
            shown = true
        }
        runOnIdle {
            assertNotSame(
                illegal = original,
                actual = chat,
            )
            assertTrue(actual = chat.viewModelScope.isActive)
        }
    }

    @Test
    fun givenSameParent_whenNavigatingAndRecreatingContent_thenKeepsChatUntilParentClears() = runComposeUiTest {
        val registry =
            KoreDestinationRegistry(
                destinations = listOf(destination<Home>(label = "Inicio"), destination<Details>(label = "Detalle")),
            )
        val waiting = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        var requests = 0
        val configuredPrompts = mutableListOf<String>()
        val navigation = KoreNavigation()
        val driver = KoreDriver(
            navigation = navigation,
            specJson = "{}",
        )
        startKoin {
            modules(
                AgentChatKore().koinModule,
                module {
                    single { driver }
                    single { AgentChatConfig(systemPrompt = "Instrucción de Koin") }
                    single<LlmClient> {
                        LlmClient { request ->
                            requests++
                            configuredPrompts += request.system
                            if (requests == 3) {
                                waiting.complete(value = Unit)
                                try {
                                    awaitCancellation()
                                } finally {
                                    cancelled.complete(value = Unit)
                                }
                            }
                            LlmResponse(
                                content = listOf(element = LlmBlock.Text(text = "Respuesta")),
                                stopReason = LlmStopReason.EndTurn,
                            )
                        }
                    }
                },
            )
        }

        val parent = object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
        var shown by mutableStateOf(value = true)
        var mode by mutableStateOf(value = AgentChatMode.Bubble)
        var extent by mutableStateOf(value = 360.dp)
        var direction by mutableStateOf(value = LayoutDirection.Ltr)
        lateinit var controller: NavHostController
        lateinit var chat: AgentChatViewModel
        lateinit var chatOwner: AgentChatOwner
        setContent {
            CompositionLocalProvider(value = LocalViewModelStoreOwner provides parent) {
                if (shown) {
                    controller = rememberNavController()
                    chatOwner = rememberAgentChatOwner()
                    // Vuelve a pedir el ViewModel cuando cambia la entrada activa.
                    key(controller.currentBackStackEntryAsState().value) {
                        chat = agentChatViewModel(owner = chatOwner)
                    }
                    Box(modifier = Modifier.fillMaxSize()) {
                        KoreNavigationScope(
                            registry = registry,
                            navigation = navigation,
                        ) {
                            KoreNavHost(
                                start = Home,
                                navController = controller,
                                registry = registry,
                            )
                        }
                        CompositionLocalProvider(value = LocalLayoutDirection provides direction) {
                            Box(
                                modifier = Modifier
                                    .size(size = extent)
                                    .testTag(tag = "zona-chat"),
                            ) {
                                AgentChat(
                                    mode = mode,
                                    config = AgentChatConfig(systemPrompt = "Instrucción de prueba"),
                                )
                            }
                        }
                    }
                }
            }
        }

        onNodeWithText(text = "Inicio").assertIsDisplayed()
        val launcher = onNodeWithContentDescription(label = "Abrir chat")
        val area = onNodeWithTag(testTag = "zona-chat")

        fun assertEdge(right: Boolean) {
            val bounds = launcher.fetchSemanticsNode().boundsInRoot
            val zone = area.fetchSemanticsNode().boundsInRoot
            assertTrue(
                actual =
                    kotlin.math.abs(x = if (right) bounds.right - zone.right else bounds.left - zone.left) <= 1f,
            )
        }

        assertEdge(right = true)
        launcher.performTouchInput {
            swipe(
                start = center,
                end = center - Offset(
                    x = 260f,
                    y = 90f,
                ),
            )
        }
        assertEdge(right = false)
        launcher.performTouchInput {
            swipe(
                start = center,
                end = center + Offset(
                    x = 260f,
                    y = 30f,
                ),
            )
        }
        assertEdge(right = true)
        val beforeResize = launcher.fetchSemanticsNode().boundsInRoot
        val beforeZone = area.fetchSemanticsNode().boundsInRoot
        runOnIdle { extent = 260.dp }
        val afterResize = launcher.fetchSemanticsNode().boundsInRoot
        val afterZone = area.fetchSemanticsNode().boundsInRoot
        assertTrue(
            actual = kotlin.math.abs(
                x = (beforeResize.top - beforeZone.top) / (beforeZone.height - beforeResize.height) -
                    (afterResize.top - afterZone.top) / (afterZone.height - afterResize.height),
            ) < 0.02f,
        )
        assertEdge(right = true)
        runOnIdle { direction = LayoutDirection.Rtl }
        assertEdge(right = false)
        launcher.performClick()
        onNodeWithContentDescription(label = "Minimizar chat").performClick()
        onNodeWithContentDescription(label = "Restaurar burbuja del chat").performClick()
        launcher.performKeyInput { pressKey(key = Key.DirectionRight) }
        assertEdge(right = false)
        launcher.performKeyInput { withKeyDown(key = Key.AltLeft) { pressKey(key = Key.DirectionRight) } }
        assertEdge(right = true)
        launcher.performKeyInput { pressKey(key = Key.Enter) }
        onNodeWithContentDescription(label = "Expandir a panel").performClick()
        onNodeWithContentDescription(label = "Volver a la burbuja").assertIsDisplayed()
        runOnIdle {
            extent = 360.dp
            direction = LayoutDirection.Ltr
        }
        onNodeWithContentDescription(label = "Mensaje").performTextInput(text = "Hola visible")
        onNodeWithText(text = "Enviar").performClick()
        waitUntilExactlyOneExists(
            matcher = hasText(text = "Respuesta"),
            timeoutMillis = 5_000,
        )
        assertTrue(actual = runOnIdle { configuredPrompts.first().contains(other = "Instrucción de prueba") })
        for (target in listOf(AgentChatMode.Panel, AgentChatMode.Embedded)) {
            runOnIdle { mode = target }
            onNodeWithText(text = "Hola visible").assertIsDisplayed()
            onNodeWithText(text = "Respuesta").assertIsDisplayed()
        }
        runOnIdle { mode = AgentChatMode.Bubble }
        onNodeWithContentDescription(label = "Abrir chat").assertIsDisplayed()

        val originalChat = runOnIdle {
            chat.execUiIntent(intent = AgentChatUiIntent.UpdateInput(text = "Hola"))
            chat.execUiIntent(intent = AgentChatUiIntent.Send)
            chat
        }
        val conversation = listOf(AgentChatItem.User(text = "Hola"), AgentChatItem.Assistant(text = "Respuesta"))
        waitUntil(timeoutMillis = 5_000) { originalChat.uiState.items == conversation && !originalChat.uiState.running }

        assertTrue(actual = runOnIdle { configuredPrompts[1].contains(other = "Instrucción de Koin") })
        runOnIdle { controller.navigate(route = Details) }
        onNodeWithText(text = "Detalle").assertIsDisplayed()
        onNodeWithContentDescription(label = "Abrir chat").performClick()
        onNodeWithText(text = "Hola visible").assertIsDisplayed()
        onNodeWithText(text = "Respuesta").assertIsDisplayed()
        onNodeWithContentDescription(label = "Cerrar chat").performClick()
        runOnIdle {
            assertSame(
                expected = originalChat,
                actual = chat,
            )
            assertEquals(
                expected = conversation,
                actual = chat.uiState.items,
            )
        }

        val originalOwner = runOnIdle {
            chat.execUiIntent(intent = AgentChatUiIntent.UpdateInput(text = "Pendiente"))
            chat.execUiIntent(intent = AgentChatUiIntent.Send)
            chatOwner
        }
        waitUntil(timeoutMillis = 5_000) {
            waiting.isCompleted && originalChat.uiState.items.lastOrNull() == AgentChatItem.User(text = "Pendiente")
        }
        runBlocking { driver.back() }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
        runOnIdle {
            assertSame(
                expected = originalChat,
                actual = chat,
            )
            assertFalse(actual = cancelled.isCompleted)
            shown = false
        }
        onNodeWithText(text = "Inicio").assertDoesNotExist()
        runOnIdle { shown = true }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
        runOnIdle {
            assertNotSame(
                illegal = originalOwner,
                actual = chatOwner,
            )
            assertSame(
                expected = originalChat,
                actual = chat,
            )
            assertEquals(
                expected = conversation + AgentChatItem.User(text = "Pendiente"),
                actual = chat.uiState.items,
            )
            assertFalse(actual = cancelled.isCompleted)
            parent.viewModelStore.clear()
        }
        waitUntil(timeoutMillis = 5_000) { cancelled.isCompleted }
        runOnIdle { assertFalse(actual = originalChat.viewModelScope.isActive) }
    }

    @Test
    fun givenOpenMicrophone_whenClosingBubbleOrClearingParent_thenReleasesCapture() = runComposeUiTest {
        val speech = FakeSpeechRecognizer()
        startKoin {
            modules(
                AgentChatKore().koinModule,
                module {
                    single {
                        KoreDriver(
                            navigation = KoreNavigation(),
                            specJson = """{"modules":[]}""",
                        )
                    }
                    single<SpeechRecognizer> { speech }
                    single<LlmClient> { LlmClient { error(message = "El dictado no envía mensajes") } }
                },
            )
        }
        val parent = object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
        setContent {
            CompositionLocalProvider(value = LocalViewModelStoreOwner provides parent) {
                Box(
                    modifier = Modifier.size(
                        width = 180.dp,
                        height = 150.dp,
                    ),
                ) { AgentChat() }
            }
        }

        onNodeWithContentDescription(label = "Abrir chat").performClick()
        onNodeWithContentDescription(label = "Iniciar dictado").performClick()
        waitUntil(timeoutMillis = 5_000) { speech.listenCount == 1 }
        runOnIdle { speech.emit(event = SpeechEvent.Partial(text = "una nota")) }
        waitUntilExactlyOneExists(
            matcher = hasText(text = "Escuchando… · una nota"),
            timeoutMillis = 5_000,
        )
        onNodeWithContentDescription(label = "Cerrar chat").performClick()
        onNodeWithContentDescription(label = "Abrir chat").assertIsDisplayed()
        runOnIdle {
            speech.stop()
            assertEquals(
                expected = 0,
                actual = speech.stopCount,
            )
        }

        onNodeWithContentDescription(label = "Abrir chat").performClick()
        onNodeWithContentDescription(label = "Activar modo voz").performClick()
        waitUntil(timeoutMillis = 5_000) { speech.listenCount == 2 }
        runOnIdle { parent.viewModelStore.clear() }
        runOnIdle {
            speech.stop()
            assertEquals(
                expected = 0,
                actual = speech.stopCount,
            )
        }
    }

    private inline fun <reified R : Any> destination(label: String): KoreDestination = KoreDestination(
        route = R::class,
        name = requireNotNull(value = R::class.qualifiedName),
        serialName = label,
        graph = Main,
        kind = DestinationKind.Screen,
        description = "",
        viewModel = Unit::class,
        decode = { KoreNavigationResult.UnknownRoute },
        install = { _, _, _ -> composable<R> { BasicText(text = label) } },
    )

    @Serializable internal data object Home

    @Serializable internal data object Details
}
