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
    private val addCommand = Regex(
        pattern = """Añade(?:\s*:\s*|\s+)([\s\S]+)""",
        option = RegexOption.IGNORE_CASE,
    )

    override suspend fun complete(request: LlmRequest): LlmResponse {
        val messages = request.messages
        val start = messages.indexOfLast { message ->
            message.role == LlmRole.User && message.content.any { it is LlmBlock.Text }
        }
        val turn = messages.drop(n = start.coerceAtLeast(minimumValue = 0)).flatMap { it.content }
        val prompt = turn
            .filterIsInstance<LlmBlock.Text>()
            .first()
            .text
            .trim()
        val command = prompt.trimEnd { it.isWhitespace() || it in ".!?…;:," }
        val add = addCommand
            .matchEntire(input = command)
            ?.groupValues
            ?.get(index = 1)
            ?.trim()
            ?.takeIf { it.length in 1..500 }
        val clear = command.equals(
            other = "Limpia las notas",
            ignoreCase = true,
        )
        val query = command.equals(
            other = "Consulta las notas",
            ignoreCase = true,
        )
        if (!query && !clear && add == null) {
            return answer(text = "Prueba «Consulta las notas», «Añade: Compras» o «Limpia las notas».")
        }

        val results = turn.dropWhile { it !is LlmBlock.Text }.filterIsInstance<LlmBlock.ToolResult>()
        if (results.isEmpty()) {
            return tools(
                LlmBlock.ToolUse(
                    id = "screen",
                    name = "kore_screen",
                    input = JsonObject(content = emptyMap()),
                ),
            )
        }
        if (results.first().isError ||
            (!clear && results.any { it.isError })
        ) {
            return answer(text = "Una operación quedó sin completar.")
        }

        val screen = Json
            .parseToJsonElement(string = results.first().content)
            .jsonObject
            .getValue(key = "screens")
            .jsonArray
            .map { it.jsonObject }
            .firstOrNull { candidate ->
                candidate["intents"]?.jsonArray?.any {
                    it.jsonObject["type"]?.jsonPrimitive?.content == "update-draft"
                } == true
            } ?: return answer(text = "Abre la pantalla de Notas.")
        val resource = screen["state"] as? JsonObject
        val notes =
            resource?.get(key = "notes") as? JsonObject
                ?: return answer(text = "El estado de Notas aún no está disponible.")
        if (notes.getValue(key = "variant").jsonPrimitive.content == "error") {
            return answer(text = "Error de carga: ${notes.getValue(key = "message").jsonPrimitive.content}")
        }
        val data = notes["data"] as? JsonArray ?: return answer(text = "Espera a que se carguen las notas.")

        return when {
            query -> answer(
                text = if (data.isEmpty()) {
                    "No hay notas."
                } else {
                    data.joinToString(
                        separator = "\n",
                        prefix = "${data.size} notas\n\n",
                    ) {
                        "- ${it.jsonObject.getValue(key = "text").jsonPrimitive.content}"
                    }
                },
            )
            clear && data.isEmpty() -> answer(text = "No hay notas.")
            clear && results.size == 1 -> tools(
                *data
                    .mapIndexed { index, note ->
                        dispatch(
                            id = "delete-$index",
                            intent = "ConfirmDelete",
                            screen = screen,
                            args = buildJsonObject {
                                put(
                                    key = "note",
                                    element = note,
                                )
                            },
                        )
                    }.toTypedArray(),
            )
            clear -> answer(
                text = deleteSummary(
                    notes = data,
                    results = results.drop(n = 1),
                ),
            )
            results.size == 1 -> tools(
                dispatch(
                    id = "add",
                    intent = "Add",
                    screen = screen,
                    args = buildJsonObject {
                        put(
                            key = "text",
                            value = add,
                        )
                    },
                ),
            )
            else -> {
                val state = Json.parseToJsonElement(string = results.last().content).jsonObject["state"] as? JsonObject
                val saved = (state?.get(key = "notes") as? JsonObject)?.get(key = "data") as? JsonArray
                val previousIds = data.map { it.jsonObject.getValue(key = "id") }.toSet()
                val added = saved.orEmpty().any {
                    val note = it.jsonObject
                    note.getValue(key = "id") !in previousIds && note["text"] == JsonPrimitive(value = add)
                }
                if (added) {
                    answer(text = "Nota añadida: $add")
                } else {
                    answer(text = "La nota no se añadió. Revisa el aviso de Notas.")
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
                "$status: ${note.jsonObject.getValue(key = "text").jsonPrimitive.content}"
            }.joinToString(separator = "\n\n")
    }

    private fun dispatch(
        id: String,
        intent: String,
        screen: JsonObject,
        args: JsonObject,
    ) = LlmBlock.ToolUse(
        id = id,
        name = "kore_dispatch",
        input = buildJsonObject {
            put(
                key = "host",
                element = screen.getValue(key = "host"),
            )
            put(
                key = "screen",
                element = screen.getValue(key = "screen"),
            )
            put(
                key = "type",
                value = "com.keltam.kore.sample.notes.NotesUiIntent.$intent",
            )
            put(
                key = "json",
                element = args,
            )
        },
    )

    private fun answer(text: String) = LlmResponse(
        content = listOf(element = LlmBlock.Text(text = text)),
        stopReason = LlmStopReason.EndTurn,
    )

    private fun tools(vararg calls: LlmBlock.ToolUse) = LlmResponse(
        content = calls.toList(),
        stopReason = LlmStopReason.ToolUse,
    )
}
