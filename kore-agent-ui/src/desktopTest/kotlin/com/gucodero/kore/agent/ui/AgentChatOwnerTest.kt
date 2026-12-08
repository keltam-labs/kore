package com.gucodero.kore.agent.ui

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.gucodero.kore.DestinationKind
import com.gucodero.kore.agent.LlmBlock
import com.gucodero.kore.agent.LlmClient
import com.gucodero.kore.agent.LlmResponse
import com.gucodero.kore.agent.LlmStopReason
import com.gucodero.kore.driver.KoreDriver
import com.gucodero.kore.navigation.KoreDestination
import com.gucodero.kore.navigation.KoreDestinationRegistry
import com.gucodero.kore.navigation.KoreNavHost
import com.gucodero.kore.navigation.KoreNavigation
import com.gucodero.kore.navigation.KoreNavigationResult
import com.gucodero.kore.navigation.Main
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.isActive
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

@OptIn(ExperimentalTestApi::class)
class AgentChatOwnerTest {
    @AfterTest
    fun closeKoin() {
        stopKoin()
    }

    @Test
    fun givenSameParent_whenNavigatingAndRecreatingContent_thenKeepsChatUntilParentClears() = runComposeUiTest {
        val registry = KoreDestinationRegistry(listOf(destination<Home>("Inicio"), destination<Details>("Detalle")))
        val waiting = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        var requests = 0
        startKoin {
            modules(AgentChatKore().koinModule, module {
                single { KoreDriver(KoreNavigation(), "{}") }
                single<LlmClient> {
                    LlmClient {
                        if (++requests == 2) {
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
            })
        }

        val parent = object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
        var shown by mutableStateOf(true)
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
                    KoreNavHost(Home, controller, registry = registry)
                }
            }
        }

        onNodeWithText("Inicio").assertIsDisplayed()
        val originalChat = runOnIdle {
            chat.execUiIntent(AgentChatUiIntent.UpdateInput("Hola"))
            chat.execUiIntent(AgentChatUiIntent.Send)
            chat
        }
        val conversation = listOf(AgentChatItem.User("Hola"), AgentChatItem.Assistant("Respuesta"))
        waitUntil(timeoutMillis = 5_000) { originalChat.uiState.items == conversation && !originalChat.uiState.running }

        runOnIdle { controller.navigate(Details) }
        onNodeWithText("Detalle").assertIsDisplayed()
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
        runOnIdle { shown = false }
        onNodeWithText("Detalle").assertDoesNotExist()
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
