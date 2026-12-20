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
                    single<LlmClient> { LlmClient { error(message = "This test does not send messages") } }
                },
            )
        }
        var shown by mutableStateOf(value = true)
        lateinit var chat: AgentChatViewModel
        setContent {
            // Compose Desktop supplies a default owner, so test the branch without an owner directly.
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
                destinations = listOf(destination<Home>(label = "Home"), destination<Details>(label = "Details")),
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
                    single { AgentChatConfig(systemPrompt = "Koin instruction") }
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
                                content = listOf(element = LlmBlock.Text(text = "Response")),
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
                    // Request the ViewModel again when the active entry changes.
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
                                    .testTag(tag = "chat-area"),
                            ) {
                                AgentChat(
                                    mode = mode,
                                    config = AgentChatConfig(systemPrompt = "Test instruction"),
                                )
                            }
                        }
                    }
                }
            }
        }

        onNodeWithText(text = "Home").assertIsDisplayed()
        val launcher = onNodeWithContentDescription(label = "Open chat")
        val area = onNodeWithTag(testTag = "chat-area")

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
        onNodeWithContentDescription(label = "Minimize chat").performClick()
        onNodeWithContentDescription(label = "Restore chat bubble").performClick()
        launcher.performKeyInput { pressKey(key = Key.DirectionRight) }
        assertEdge(right = false)
        launcher.performKeyInput { withKeyDown(key = Key.AltLeft) { pressKey(key = Key.DirectionRight) } }
        assertEdge(right = true)
        launcher.performKeyInput { pressKey(key = Key.Enter) }
        onNodeWithContentDescription(label = "Expand to panel").performClick()
        onNodeWithContentDescription(label = "Return to bubble").assertIsDisplayed()
        runOnIdle {
            extent = 360.dp
            direction = LayoutDirection.Ltr
        }
        onNodeWithContentDescription(label = "Message").performTextInput(text = "Visible greeting")
        onNodeWithText(text = "Send").performClick()
        waitUntilExactlyOneExists(
            matcher = hasText(text = "Response"),
            timeoutMillis = 5_000,
        )
        assertTrue(actual = runOnIdle { configuredPrompts.first().contains(other = "Test instruction") })
        for (target in listOf(AgentChatMode.Panel, AgentChatMode.Embedded)) {
            runOnIdle { mode = target }
            onNodeWithText(text = "Visible greeting").assertIsDisplayed()
            onNodeWithText(text = "Response").assertIsDisplayed()
        }
        runOnIdle { mode = AgentChatMode.Bubble }
        onNodeWithContentDescription(label = "Open chat").assertIsDisplayed()

        val originalChat = runOnIdle {
            chat.execUiIntent(intent = AgentChatUiIntent.UpdateInput(text = "Hello"))
            chat.execUiIntent(intent = AgentChatUiIntent.Send)
            chat
        }
        val conversation = listOf(AgentChatItem.User(text = "Hello"), AgentChatItem.Assistant(text = "Response"))
        waitUntil(timeoutMillis = 5_000) { originalChat.uiState.items == conversation && !originalChat.uiState.running }

        assertTrue(actual = runOnIdle { configuredPrompts[1].contains(other = "Koin instruction") })
        runOnIdle { controller.navigate(route = Details) }
        onNodeWithText(text = "Details").assertIsDisplayed()
        onNodeWithContentDescription(label = "Open chat").performClick()
        onNodeWithText(text = "Visible greeting").assertIsDisplayed()
        onNodeWithText(text = "Response").assertIsDisplayed()
        onNodeWithContentDescription(label = "Close chat").performClick()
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
            chat.execUiIntent(intent = AgentChatUiIntent.UpdateInput(text = "Pending"))
            chat.execUiIntent(intent = AgentChatUiIntent.Send)
            chatOwner
        }
        waitUntil(timeoutMillis = 5_000) {
            waiting.isCompleted && originalChat.uiState.items.lastOrNull() == AgentChatItem.User(text = "Pending")
        }
        runBlocking { driver.back() }
        onNodeWithText(text = "Home").assertIsDisplayed()
        runOnIdle {
            assertSame(
                expected = originalChat,
                actual = chat,
            )
            assertFalse(actual = cancelled.isCompleted)
            shown = false
        }
        onNodeWithText(text = "Home").assertDoesNotExist()
        runOnIdle { shown = true }
        onNodeWithText(text = "Home").assertIsDisplayed()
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
                expected = conversation + AgentChatItem.User(text = "Pending"),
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
                    single<LlmClient> { LlmClient { error(message = "Dictation does not send messages") } }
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

        onNodeWithContentDescription(label = "Open chat").performClick()
        onNodeWithContentDescription(label = "Start dictation").performClick()
        waitUntil(timeoutMillis = 5_000) { speech.listenCount == 1 }
        runOnIdle { speech.emit(event = SpeechEvent.Partial(text = "a note")) }
        waitUntilExactlyOneExists(
            matcher = hasText(text = "Listening… · a note"),
            timeoutMillis = 5_000,
        )
        onNodeWithContentDescription(label = "Close chat").performClick()
        onNodeWithContentDescription(label = "Open chat").assertIsDisplayed()
        runOnIdle {
            speech.stop()
            assertEquals(
                expected = 0,
                actual = speech.stopCount,
            )
        }

        onNodeWithContentDescription(label = "Open chat").performClick()
        onNodeWithContentDescription(label = "Enable voice mode").performClick()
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
