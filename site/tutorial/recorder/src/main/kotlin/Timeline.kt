package tutorial.recorder

import java.io.File

internal typealias Snapshot = Map<String, Any?>

/** Captura puntos explícitos. El reloj y el orden de ejecución pertenecen al test. */
internal class Timeline(private val step: String) {
    private val scenarios = linkedMapOf<String, Snapshot>()

    fun scenario(id: String, label: String, events: List<Snapshot>) {
        check(id !in scenarios) { "$step: escenario repetido $id" }
        scenarios[id] = mapOf("id" to id, "label" to label, "events" to events)
    }

    fun write() {
        val output = System.getProperty("tutorial.recording") ?: return
        File(output).apply {
            parentFile.mkdirs()
            writeText(json(mapOf("version" to 1, "step" to step, "scenarios" to scenarios.values.toList())) + "\n")
        }
    }
}

internal class Observer<I, E>(
    private val viewModel: String,
    private val state: () -> Snapshot,
    private val effects: List<E>,
    private val effectJson: (E) -> Snapshot,
    private val substates: () -> Snapshot = { emptyMap() },
    private val actions: Map<String, String>,
    private val intentName: (I) -> String,
) {
    private var before = state()
    private var slots = substates()
    private var effectCount = 0
    @Volatile
    private var dispatch: Snapshot? = null
    private var failure = false
    val events = mutableListOf<Snapshot>()

    val lastIntent: String? get() = dispatch?.get("type") as String?
    fun effectsSeen(): List<E> = effects.toList()

    suspend fun dispatch(intent: I, generated: suspend (I) -> Unit) {
        val name = intentName(intent)
        dispatch = mapOf("type" to name, "action" to actions.getValue(name))
        try {
            generated(intent)
        } catch (error: Throwable) {
            failure = true
            throw error
        }
    }

    fun capture(
        id: String,
        origin: String,
        callback: String? = null,
        parameters: Snapshot = emptyMap(),
        related: String? = null,
    ) {
        val after = state()
        val nextSlots = substates()
        val currentDispatch = dispatch
        val intent = currentDispatch?.get("type")?.let { mapOf("type" to it, "parameters" to parameters) }
        events += mapOf(
            "id" to id,
            "origin" to origin,
            "related" to related,
            "callback" to callback,
            "viewModel" to viewModel,
            "intent" to intent,
            "action" to currentDispatch?.get("action"),
            "dispatchFailed" to failure,
            "before" to before,
            "after" to after,
            "diff" to changes(before, after, "added", "removed", "changed"),
            "effects" to effects.drop(effectCount).map(effectJson),
            "substates" to changes(slots, nextSlots, "opened", "closed", "replaced"),
        )
        before = after
        slots = nextSlots
        effectCount = effects.size
        dispatch = null
        failure = false
    }
}

private fun changes(before: Snapshot, after: Snapshot, added: String, removed: String, changed: String) =
    (before.keys + after.keys).sorted().mapNotNull { key ->
        val kind = when {
            key !in before -> added
            key !in after -> removed
            before[key] != after[key] -> changed
            else -> return@mapNotNull null
        }
        mapOf("key" to key, "kind" to kind, "before" to before[key], "after" to after[key])
    }

private fun json(value: Any?, depth: Int = 0): String {
    val indent = "  ".repeat(depth)
    val child = "$indent  "
    return when (value) {
        null -> "null"
        is Boolean, is Int, is Long -> value.toString()
        is String -> buildString {
            append('"')
            value.forEach { char ->
                append(when (char) {
                    '"' -> "\\\""
                    '\\' -> "\\\\"
                    in '\u0000'..'\u001f' -> "\\u" + char.code.toString(16).padStart(4, '0')
                    else -> char.toString()
                })
            }
            append('"')
        }
        is Map<*, *> -> if (value.isEmpty()) "{}" else value.entries.sortedBy { it.key as String }
            .joinToString(",\n", "{\n", "\n$indent}") { (key, item) ->
                "$child${json(key)}: ${json(item, depth + 1)}"
            }
        is List<*> -> if (value.isEmpty()) "[]" else value.joinToString(",\n", "[\n", "\n$indent]") {
            "$child${json(it, depth + 1)}"
        }
        else -> error("Valor sin proyección JSON: ${value::class.simpleName}")
    }
}
