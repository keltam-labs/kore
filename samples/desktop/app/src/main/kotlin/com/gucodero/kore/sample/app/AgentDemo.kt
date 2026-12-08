package com.gucodero.kore.sample.app

import androidx.compose.runtime.LaunchedEffect
import com.gucodero.kore.agent.ClaudeClient
import com.gucodero.kore.agent.KoreAgent
import com.gucodero.kore.driver.KoreDriver
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** Entrada de la prueba manual del agente con el host de Notas montado. */
internal object AgentDemo {
    @JvmStatic
    fun main(args: Array<String>) {
        val apiKey = System.getenv("ANTHROPIC_API_KEY")?.takeIf { it.isNotBlank() }
        if (apiKey == null) {
            println("Configura ANTHROPIC_API_KEY en el entorno para probar el agente.")
            return
        }

        ClaudeClient(apiKey = apiKey).use { llm ->
            runNotesApp(title = "Notas · Agente de Kore") { koin ->
                LaunchedEffect(koin) {
                    val driver = koin.get<KoreDriver>()
                    val ready = withTimeoutOrNull(5_000) {
                        while (!driver.hasActiveIntents()) delay(50)
                        true
                    }
                    if (ready == true) {
                        val agent = KoreAgent(
                            driver = driver,
                            llm = llm,
                            system = "Eres el asistente de Notas. Consulta la pantalla activa y usa sus intents para crear la nota.",
                            beforeCall = { it.name == "kore_screen" || it.name == "kore_dispatch" },
                        )
                        agent.send("Crea una nota llamada Compras")
                        agent.messages.value.forEach { println(it.toString().replace(apiKey, "[oculta]")) }
                    } else {
                        println("El host de Notas no quedó listo para el agente.")
                    }
                }
            }
        }
    }
}

private suspend fun KoreDriver.hasActiveIntents(): Boolean =
    screens().getValue("screens").jsonArray.any { screen ->
        screen.jsonObject["intents"]?.jsonArray?.isNotEmpty() == true
    }
