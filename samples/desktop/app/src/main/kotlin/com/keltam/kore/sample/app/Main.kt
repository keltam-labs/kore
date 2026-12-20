package com.keltam.kore.sample.app

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.keltam.kore.agent.ClaudeClient
import com.keltam.kore.agent.LlmClient
import com.keltam.kore.agent.ui.AgentChatConfig
import com.keltam.kore.speech.SpeechRecognizer
import com.keltam.kore.speech.whisper.KoreSpeechWhisper
import org.koin.core.context.stopKoin
import org.koin.dsl.module

fun main(args: Array<String>) {
    val apiKey = System.getenv("ANTHROPIC_API_KEY")?.takeIf { it.isNotBlank() }
    val client = apiKey?.let { ClaudeClient(apiKey = it) }
    client.use { llm ->
        runNotesApp(
            llm = llm ?: FakeNotesLlm(),
            voiceEnabled = "--voice" in args,
            args = args,
        )
    }
}

internal fun notesChatModule(
    llm: LlmClient,
    config: AgentChatConfig,
) = module {
    single<LlmClient> { llm }
    single { config }
    if (config.voiceEnabled) {
        single<SpeechRecognizer> { KoreSpeechWhisper.recognizer() }
    }
}

private fun runNotesApp(
    llm: LlmClient,
    voiceEnabled: Boolean,
    args: Array<String>,
) {
    val config = AgentChatConfig(
        systemPrompt = "Help the user view, add and delete notes. " +
            "Use kore_screen to inspect the state and intents. " +
            "To create a note, call Add with the text to save. " +
            "To delete a note, pass the retrieved note with its ID and text to ConfirmDelete. " +
            "Respect permission decisions and stop if the user rejects an operation.",
        voiceEnabled = voiceEnabled,
    )
    startKore {
        modules(
            serverModule(server = FakeServer()),
            notesChatModule(
                llm = llm,
                config = config,
            ),
        )
    }
    try {
        application(exitProcessOnExit = false) {
            Window(
                onCloseRequest = ::exitApplication,
                title = "Notes · Kore",
                state = rememberWindowState(
                    width = 720.dp,
                    height = 640.dp,
                ),
            ) {
                App {
                    when {
                        "--styled-chat" in args -> StyledNotesChat()
                        "--custom-chat" in args -> CustomNotesChat()
                        else -> NotesChat(config = config)
                    }
                }
            }
        }
    } finally {
        stopKoin()
    }
}
