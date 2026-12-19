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
                    single { KoreDriver(KoreNavigation(), """{"modules":[]}""") }
                    single<LlmClient> { LlmClient { error("El test no envía mensajes") } }
                },
            )
        }
        var shown by mutableStateOf(true)
        lateinit var chat: AgentChatViewModel
        setContent {
            // Compose Desktop aporta un propietario por defecto: se prueba directamente la rama sin propietario.
            if (shown) {
                chat = agentChatViewModel(rememberAgentChatOwner(parent = null))
            }
        }

        val original = runOnIdle {
            assertTrue(chat.viewModelScope.isActive)
            chat.also { shown = false }
        }
        runOnIdle {
            assertFalse(original.viewModelScope.isActive)
            shown = true
        }
        runOnIdle {
            assertNotSame(original, chat)
            assertTrue(chat.viewModelScope.isActive)
        }
    }

    @Test
    fun givenSameParent_whenNavigatingAndRecreatingContent_thenKeepsChatUntilParentClears() = runComposeUiTest {
        val registry = KoreDestinationRegistry(listOf(destination<Home>("Inicio"), destination<Details>("Detalle")))
        val waiting = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        var requests = 0
        val configuredPrompts = mutableListOf<String>()
        val navigation = KoreNavigation()
        val driver = KoreDriver(navigation, "{}")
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
                                waiting.complete(Unit)
                                try {
                                    awaitCancellation()
                                } finally {
                                    cancelled.complete(Unit)
                                }
                            }
                            LlmResponse(listOf(LlmBlock.Text("Respuesta")), LlmStopReason.EndTurn)
                        }
                    }
                },
            )
        }

        val parent = object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
        var shown by mutableStateOf(true)
        var mode by mutableStateOf(AgentChatMode.Bubble)
        var extent by mutableStateOf(360.dp)
        var direction by mutableStateOf(LayoutDirection.Ltr)
        lateinit var controller: NavHostController
        lateinit var chat: AgentChatViewModel
        lateinit var chatOwner: AgentChatOwner
        setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides parent) {
                if (shown) {
                    controller = rememberNavController()
                    chatOwner = rememberAgentChatOwner()
                    // Vuelve a pedir el ViewModel cuando cambia la entrada activa.
                    key(controller.currentBackStackEntryAsState().value) {
                        chat = agentChatViewModel(chatOwner)
                    }
                    Box(Modifier.fillMaxSize()) {
                        KoreNavigationScope(registry, navigation) {
                            KoreNavHost(
                                Home,
                                controller,
                                registry = registry,
                            )
                        }
                        CompositionLocalProvider(LocalLayoutDirection provides direction) {
                            Box(
                                Modifier
                                    .size(extent)
                                    .testTag("zona-chat"),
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

        onNodeWithText("Inicio").assertIsDisplayed()
        val launcher = onNodeWithContentDescription("Abrir chat")
        val area = onNodeWithTag("zona-chat")

        fun assertEdge(right: Boolean) {
            val bounds = launcher.fetchSemanticsNode().boundsInRoot
            val zone = area.fetchSemanticsNode().boundsInRoot
            assertTrue(kotlin.math.abs(if (right) bounds.right - zone.right else bounds.left - zone.left) <= 1f)
        }

        assertEdge(right = true)
        launcher.performTouchInput { swipe(center, center - Offset(260f, 90f)) }
        assertEdge(right = false)
        launcher.performTouchInput { swipe(center, center + Offset(260f, 30f)) }
        assertEdge(right = true)
        val beforeResize = launcher.fetchSemanticsNode().boundsInRoot
        val beforeZone = area.fetchSemanticsNode().boundsInRoot
        runOnIdle { extent = 260.dp }
        val afterResize = launcher.fetchSemanticsNode().boundsInRoot
        val afterZone = area.fetchSemanticsNode().boundsInRoot
        assertTrue(
            kotlin.math.abs(
                (beforeResize.top - beforeZone.top) / (beforeZone.height - beforeResize.height) -
                    (afterResize.top - afterZone.top) / (afterZone.height - afterResize.height),
            ) < 0.02f,
        )
        assertEdge(right = true)
        runOnIdle { direction = LayoutDirection.Rtl }
        assertEdge(right = false)
        launcher.performClick()
        onNodeWithContentDescription("Minimizar chat").performClick()
        onNodeWithContentDescription("Restaurar burbuja del chat").performClick()
        launcher.performKeyInput { pressKey(Key.DirectionRight) }
        assertEdge(right = false)
        launcher.performKeyInput { withKeyDown(Key.AltLeft) { pressKey(Key.DirectionRight) } }
        assertEdge(right = true)
        launcher.performKeyInput { pressKey(Key.Enter) }
        onNodeWithContentDescription("Expandir a panel").performClick()
        onNodeWithContentDescription("Volver a la burbuja").assertIsDisplayed()
        runOnIdle {
            extent = 360.dp
            direction = LayoutDirection.Ltr
        }
        onNodeWithContentDescription("Mensaje").performTextInput("Hola visible")
        onNodeWithText("Enviar").performClick()
        waitUntilExactlyOneExists(
            hasText("Respuesta"),
            timeoutMillis = 5_000,
        )
        assertTrue(runOnIdle { configuredPrompts.first().contains("Instrucción de prueba") })
        for (target in listOf(AgentChatMode.Panel, AgentChatMode.Embedded)) {
            runOnIdle { mode = target }
            onNodeWithText("Hola visible").assertIsDisplayed()
            onNodeWithText("Respuesta").assertIsDisplayed()
        }
        runOnIdle { mode = AgentChatMode.Bubble }
        onNodeWithContentDescription("Abrir chat").assertIsDisplayed()

        val originalChat = runOnIdle {
            chat.execUiIntent(AgentChatUiIntent.UpdateInput("Hola"))
            chat.execUiIntent(AgentChatUiIntent.Send)
            chat
        }
        val conversation = listOf(AgentChatItem.User("Hola"), AgentChatItem.Assistant("Respuesta"))
        waitUntil(timeoutMillis = 5_000) { originalChat.uiState.items == conversation && !originalChat.uiState.running }

        assertTrue(runOnIdle { configuredPrompts[1].contains("Instrucción de Koin") })
        runOnIdle { controller.navigate(Details) }
        onNodeWithText("Detalle").assertIsDisplayed()
        onNodeWithContentDescription("Abrir chat").performClick()
        onNodeWithText("Hola visible").assertIsDisplayed()
        onNodeWithText("Respuesta").assertIsDisplayed()
        onNodeWithContentDescription("Cerrar chat").performClick()
        runOnIdle {
            assertSame(originalChat, chat)
            assertEquals(conversation, chat.uiState.items)
        }

        val originalOwner = runOnIdle {
            chat.execUiIntent(AgentChatUiIntent.UpdateInput("Pendiente"))
            chat.execUiIntent(AgentChatUiIntent.Send)
            chatOwner
        }
        waitUntil(timeoutMillis = 5_000) {
            waiting.isCompleted && originalChat.uiState.items.lastOrNull() == AgentChatItem.User("Pendiente")
        }
        runBlocking { driver.back() }
        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle {
            assertSame(originalChat, chat)
            assertFalse(cancelled.isCompleted)
            shown = false
        }
        onNodeWithText("Inicio").assertDoesNotExist()
        runOnIdle { shown = true }
        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle {
            assertNotSame(originalOwner, chatOwner)
            assertSame(originalChat, chat)
            assertEquals(conversation + AgentChatItem.User("Pendiente"), chat.uiState.items)
            assertFalse(cancelled.isCompleted)
            parent.viewModelStore.clear()
        }
        waitUntil(timeoutMillis = 5_000) { cancelled.isCompleted }
        runOnIdle { assertFalse(originalChat.viewModelScope.isActive) }
    }

    @Test
    fun givenOpenMicrophone_whenClosingBubbleOrClearingParent_thenReleasesCapture() = runComposeUiTest {
        val speech = FakeSpeechRecognizer()
        startKoin {
            modules(
                AgentChatKore().koinModule,
                module {
                    single { KoreDriver(KoreNavigation(), """{"modules":[]}""") }
                    single<SpeechRecognizer> { speech }
                    single<LlmClient> { LlmClient { error("El dictado no envía mensajes") } }
                },
            )
        }
        val parent = object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
        setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides parent) {
                Box(Modifier.size(180.dp, 150.dp)) { AgentChat() }
            }
        }

        onNodeWithContentDescription("Abrir chat").performClick()
        onNodeWithContentDescription("Iniciar dictado").performClick()
        waitUntil(timeoutMillis = 5_000) { speech.listenCount == 1 }
        runOnIdle { speech.emit(SpeechEvent.Partial("una nota")) }
        waitUntilExactlyOneExists(
            hasText("Escuchando… · una nota"),
            timeoutMillis = 5_000,
        )
        onNodeWithContentDescription("Cerrar chat").performClick()
        onNodeWithContentDescription("Abrir chat").assertIsDisplayed()
        runOnIdle {
            speech.stop()
            assertEquals(0, speech.stopCount)
        }

        onNodeWithContentDescription("Abrir chat").performClick()
        onNodeWithContentDescription("Activar modo voz").performClick()
        waitUntil(timeoutMillis = 5_000) { speech.listenCount == 2 }
        runOnIdle { parent.viewModelStore.clear() }
        runOnIdle {
            speech.stop()
            assertEquals(0, speech.stopCount)
        }
    }

    private inline fun <reified R : Any> destination(label: String): KoreDestination = KoreDestination(
        route = R::class,
        name = requireNotNull(R::class.qualifiedName),
        serialName = label,
        graph = Main,
        kind = DestinationKind.Screen,
        description = "",
        viewModel = Unit::class,
        decode = { KoreNavigationResult.UnknownRoute },
        install = { _, _, _ -> composable<R> { BasicText(label) } },
    )

    @Serializable internal data object Home

    @Serializable internal data object Details
}
