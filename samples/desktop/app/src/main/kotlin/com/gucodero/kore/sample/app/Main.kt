package com.gucodero.kore.sample.app

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.gucodero.kore.agent.ClaudeClient
import com.gucodero.kore.agent.LlmClient
import com.gucodero.kore.agent.ui.AgentChatConfig
import com.gucodero.kore.speech.SpeechRecognizer
import com.gucodero.kore.speech.whisper.KoreSpeechWhisper
import org.koin.core.context.stopKoin
import org.koin.dsl.module

fun main(args: Array<String>) {
    val apiKey = System.getenv("ANTHROPIC_API_KEY")?.takeIf { it.isNotBlank() }
    val client = apiKey?.let { ClaudeClient(apiKey = it) }
    client.use { llm ->
        runNotesApp(llm ?: FakeNotesLlm(), voiceEnabled = "--voice" in args, args = args)
    }
}

internal fun notesChatModule(llm: LlmClient, config: AgentChatConfig) = module {
    single<LlmClient> { llm }
    single { config }
    if (config.voiceEnabled) single<SpeechRecognizer> { KoreSpeechWhisper.recognizer() }
}

private fun runNotesApp(llm: LlmClient, voiceEnabled: Boolean, args: Array<String>) {
    val config = AgentChatConfig(
        systemPrompt = "Ayuda al usuario a consultar, añadir y borrar notas. " +
            "Consulta kore_screen para ver el estado y los intents. " +
            "Para añadir, envía el texto que se guardará en Add. " +
            "Para borrar, pasa la nota consultada con su id y texto a ConfirmDelete. " +
            "Respeta las denegaciones y detente si el usuario rechaza una operación.",
        voiceEnabled = voiceEnabled,
        voiceLanguageTag = "es-PE",
    )
    startKore { modules(serverModule(FakeServer()), notesChatModule(llm, config)) }
    try {
        application(exitProcessOnExit = false) {
            Window(
                onCloseRequest = ::exitApplication,
                title = "Notas · Kore",
                state = rememberWindowState(width = 720.dp, height = 640.dp),
            ) {
                App {
                    when {
                        "--styled-chat" in args -> StyledNotesChat()
                        "--custom-chat" in args -> CustomNotesChat()
                        else -> NotesChat(config)
                    }
                }
            }
        }
    } finally {
        stopKoin()
    }
}
