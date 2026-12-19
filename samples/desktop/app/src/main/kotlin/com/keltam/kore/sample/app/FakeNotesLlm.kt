package com.keltam.kore.sample.app

import com.keltam.kore.agent.LlmBlock
import com.keltam.kore.agent.LlmClient
import com.keltam.kore.agent.LlmRequest
import com.keltam.kore.agent.LlmResponse
import com.keltam.kore.agent.LlmRole
import com.keltam.kore.agent.LlmStopReason
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Simula los turnos sin red a partir del historial y las respuestas del driver. */
internal class FakeNotesLlm : LlmClient {
    private val addCommand = Regex("""Añade(?:\s*:\s*|\s+)([\s\S]+)""", RegexOption.IGNORE_CASE)

    override suspend fun complete(request: LlmRequest): LlmResponse {
        val messages = request.messages
        val start = messages.indexOfLast { message ->
            message.role == LlmRole.User && message.content.any { it is LlmBlock.Text }
        }
        val turn = messages.drop(start.coerceAtLeast(0)).flatMap { it.content }
        val prompt = turn
            .filterIsInstance<LlmBlock.Text>()
            .first()
            .text
            .trim()
        val command = prompt.trimEnd { it.isWhitespace() || it in ".!?…;:," }
        val add = addCommand
            .matchEntire(command)
            ?.groupValues
            ?.get(1)
            ?.trim()
            ?.takeIf { it.length in 1..500 }
        val clear = command.equals(
            "Limpia las notas",
            ignoreCase = true,
        )
        val query = command.equals(
            "Consulta las notas",
            ignoreCase = true,
        )
        if (!query && !clear && add == null) {
            return answer("Prueba «Consulta las notas», «Añade: Compras» o «Limpia las notas».")
        }

        val results = turn.dropWhile { it !is LlmBlock.Text }.filterIsInstance<LlmBlock.ToolResult>()
        if (results.isEmpty()) {
            return tools(LlmBlock.ToolUse("screen", "kore_screen", JsonObject(emptyMap())))
        }
        if (results.first().isError ||
            (!clear && results.any { it.isError })
        ) {
            return answer("Una operación quedó sin completar.")
        }

        val screen = Json
            .parseToJsonElement(results.first().content)
            .jsonObject
            .getValue("screens")
            .jsonArray
            .map { it.jsonObject }
            .firstOrNull { candidate ->
                candidate["intents"]?.jsonArray?.any {
                    it.jsonObject["type"]?.jsonPrimitive?.content == "update-draft"
                } == true
            } ?: return answer("Abre la pantalla de Notas.")
        val resource = screen["state"] as? JsonObject
        val notes = resource?.get("notes") as? JsonObject ?: return answer("El estado de Notas aún no está disponible.")
        if (notes.getValue("variant").jsonPrimitive.content == "error") {
            return answer("Error de carga: ${notes.getValue("message").jsonPrimitive.content}")
        }
        val data = notes["data"] as? JsonArray ?: return answer("Espera a que se carguen las notas.")

        return when {
            query -> answer(
                if (data.isEmpty()) {
                    "No hay notas."
                } else {
                    data.joinToString(
                        "\n",
                        prefix = "${data.size} notas\n\n",
                    ) {
                        "- ${it.jsonObject.getValue("text").jsonPrimitive.content}"
                    }
                },
            )
            clear && data.isEmpty() -> answer("No hay notas.")
            clear && results.size == 1 -> tools(
                *data
                    .mapIndexed { index, note ->
                        dispatch("delete-$index", "ConfirmDelete", screen, buildJsonObject { put("note", note) })
                    }.toTypedArray(),
            )
            clear -> answer(deleteSummary(data, results.drop(1)))
            results.size == 1 -> tools(dispatch("add", "Add", screen, buildJsonObject { put("text", add) }))
            else -> {
                val state = Json.parseToJsonElement(results.last().content).jsonObject["state"] as? JsonObject
                val saved = (state?.get("notes") as? JsonObject)?.get("data") as? JsonArray
                val previousIds = data.map { it.jsonObject.getValue("id") }.toSet()
                val added = saved.orEmpty().any {
                    val note = it.jsonObject
                    note.getValue("id") !in previousIds && note["text"] == JsonPrimitive(add)
                }
                if (added) {
                    answer("Nota añadida: $add")
                } else {
                    answer("La nota no se añadió. Revisa el aviso de Notas.")
                }
            }
        }
    }

    private fun deleteSummary(
        notes: JsonArray,
        results: List<LlmBlock.ToolResult>,
    ): String {
        val byId = results.associateBy { it.toolUseId }
        return notes
            .mapIndexed { index, note ->
                val result = byId["delete-$index"]
                val status = when {
                    result == null -> "Sin resultado"
                    !result.isError -> "Borrada"
                    result.content == "El usuario no permitió la herramienta" -> "Borrado rechazado"
                    else -> "Borrado fallido"
                }
                "$status: ${note.jsonObject.getValue("text").jsonPrimitive.content}"
            }.joinToString("\n\n")
    }

    private fun dispatch(
        id: String,
        intent: String,
        screen: JsonObject,
        args: JsonObject,
    ) = LlmBlock.ToolUse(
        id,
        "kore_dispatch",
        buildJsonObject {
            put("host", screen.getValue("host"))
            put("screen", screen.getValue("screen"))
            put("type", "com.keltam.kore.sample.notes.NotesUiIntent.$intent")
            put("json", args)
        },
    )

    private fun answer(text: String) = LlmResponse(listOf(LlmBlock.Text(text)), LlmStopReason.EndTurn)

    private fun tools(vararg calls: LlmBlock.ToolUse) = LlmResponse(calls.toList(), LlmStopReason.ToolUse)
}
