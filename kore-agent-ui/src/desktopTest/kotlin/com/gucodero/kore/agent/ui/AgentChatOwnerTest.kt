package com.gucodero.kore.agent.ui

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.lifecycle.viewModelScope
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
import kotlinx.coroutines.isActive
import kotlinx.serialization.Serializable
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame

@OptIn(ExperimentalTestApi::class)
class AgentChatOwnerTest {
    @AfterTest
    fun closeKoin() {
        stopKoin()
    }

    @Test
    fun givenChatOutsideDestinations_whenNavigating_thenKeepsTheConversationUntilUnmounted() = runComposeUiTest {
        val registry = KoreDestinationRegistry(listOf(destination<Home>("Inicio"), destination<Details>("Detalle")))
        startKoin {
            modules(AgentChatKore().koinModule, module {
                single { KoreDriver(KoreNavigation(), "{}") }
                single<LlmClient> {
                    LlmClient { LlmResponse(listOf(LlmBlock.Text("Respuesta")), LlmStopReason.EndTurn) }
                }
            })
        }

        val mounted = mutableStateOf(true)
        lateinit var controller: NavHostController
        lateinit var chat: AgentChatViewModel
        setContent {
            controller = rememberNavController()
            if (mounted.value) {
                val owner = rememberAgentChatOwner()
                // Vuelve a pedir el ViewModel cuando cambia la entrada activa.
                key(controller.currentBackStackEntryAsState().value) {
                    chat = agentChatViewModel(owner)
                }
            }
            KoreNavHost(Home, controller, registry = registry)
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
            mounted.value = false
        }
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
