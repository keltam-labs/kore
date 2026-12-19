package com.keltam.kore.sample.app

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import com.keltam.kore.UncaughtIntentErrors
import com.keltam.kore.agent.ui.AgentChatConfig
import org.koin.core.Koin
import org.koin.core.context.stopKoin
import kotlin.time.Duration

internal fun startApp(server: FakeServer = FakeServer(latency = Duration.ZERO)): Koin {
    val chatConfig = AgentChatConfig(voiceEnabled = false)
    return startKore {
        modules(
            serverModule(
                server = server,
            ),
            notesChatModule(
                llm = FakeNotesLlm(),
                config = chatConfig,
            ),
        )
    }.koin
}

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.awaitText(text: String) =
    waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(text = text).fetchSemanticsNodes().isNotEmpty() }

internal fun stopApp() {
    UncaughtIntentErrors.uninstall()
    stopKoin()
}
