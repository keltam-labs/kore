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

/** Simulates offline chat turns using the conversation history and driver responses. */
internal class FakeNotesLlm : LlmClient {
    private val addCommand = Regex(
        pattern = """Add(?:\s*:\s*|\s+)([\s\S]+)""",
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
            other = "Clear notes",
            ignoreCase = true,
        )
        val query = command.equals(
            other = "Show notes",
            ignoreCase = true,
        )
        if (!query && !clear && add == null) {
            return answer(text = "Try “Show notes”, “Add: Groceries” or “Clear notes”.")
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
        if (results.first().isError || (!clear && results.any { it.isError })) {
            return answer(text = "The operation was not completed.")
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
            } ?: return answer(text = "Open the Notes screen.")
        val resource = screen["state"] as? JsonObject
        val notes =
            resource?.get(key = "notes") as? JsonObject
                ?: return answer(text = "The Notes screen state is not available yet.")
        if (notes.getValue(key = "variant").jsonPrimitive.content == "error") {
            return answer(text = "Load error: ${notes.getValue(key = "message").jsonPrimitive.content}")
        }
        val data = notes["data"] as? JsonArray ?: return answer(text = "Wait for the notes to load.")

        return when {
            query -> answer(
                text = if (data.isEmpty()) {
                    "No notes."
                } else {
                    data.joinToString(
                        separator = "\n",
                        prefix = if (data.size == 1) "1 note\n\n" else "${data.size} notes\n\n",
                    ) {
                        "- ${it.jsonObject.getValue(key = "text").jsonPrimitive.content}"
                    }
                },
            )
            clear && data.isEmpty() -> answer(text = "No notes.")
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
                    answer(text = "Saved note: $add")
                } else {
                    answer(text = "Could not add the note. Check the message on the Notes screen.")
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
                    result == null -> "No result"
                    !result.isError -> "Deleted"
                    result.content == "The user denied permission to use the tool" -> "Deletion rejected"
                    else -> "Deletion failed"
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
