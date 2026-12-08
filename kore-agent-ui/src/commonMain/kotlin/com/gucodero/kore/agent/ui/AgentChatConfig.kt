package com.gucodero.kore.agent.ui

import com.gucodero.kore.KoreModule
import com.gucodero.kore.agent.KoreAgentToolCall
import kotlin.time.Duration

/** Decide qué llamadas deben esperar la confirmación del usuario antes de llegar al driver. */
public fun interface AgentChatApprovalPolicy {
    public fun requiresApproval(call: KoreAgentToolCall): Boolean

    public companion object {
        /** Permite las lecturas del driver y pide confirmación para las demás herramientas. */
        public val Default: AgentChatApprovalPolicy = AgentChatApprovalPolicy { call ->
            call.name !in setOf("kore_screen", "kore_history", "kore_spec")
        }
    }
}

/**
 * Configuración opcional que la app puede registrar en Koin junto con su cliente del modelo.
 *
 * @property voiceFinalTimeout Plazo de parada y espera del resultado final en dictado y modo voz.
 * Si es nulo, se usa el plazo del motor según su cadencia de parciales.
 */
public data class AgentChatConfig(
    val systemPrompt: String = "Ayuda al usuario a operar la app con las herramientas disponibles. " +
        "Consulta la pantalla activa antes de despachar un intent y respeta las denegaciones.",
    val maxSteps: Int = 10,
    val approvalPolicy: AgentChatApprovalPolicy = AgentChatApprovalPolicy.Default,
    val voiceEnabled: Boolean = true,
    val voiceLanguageTag: String = "es",
    val voiceFinalTimeout: Duration? = null,
)

/**
 * Permite cargar el módulo del chat con `modules(AgentChatKore().koinModule)` en un arranque propio de Koin.
 * Si también cargas los módulos descubiertos por Kore, excluye la pista
 * `com.gucodero.kore.agent.ui.AgentChatKore` para que el arranque manual cargue el chat una sola vez.
 */
@KoreModule
public class AgentChatKore
