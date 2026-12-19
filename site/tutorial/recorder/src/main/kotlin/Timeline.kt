package tutorial.recorder

import com.keltam.kore.UiEffect
import com.keltam.kore.handler.UiEffectHandler
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal typealias Snapshot = Map<String, Any?>

/** Captura puntos explícitos. El reloj y el orden de ejecución pertenecen al test. */
internal class Timeline(
    private val step: String,
) {
    private val scenarios = linkedMapOf<String, Snapshot>()

    fun scenario(
        id: String,
        label: String,
        events: List<Snapshot>,
    ) {
        check(value = id !in scenarios) { "$step: escenario repetido $id" }
        scenarios[id] = mapOf("id" to id, "label" to label, "events" to events)
    }

    fun write() {
        val output = System.getProperty("tutorial.recording") ?: return
        File(output).apply {
            parentFile.mkdirs()
            writeText(
                text =
                    json(
                        value = mapOf("version" to 1, "step" to step, "scenarios" to scenarios.values.toList()),
                    ) + "\n",
            )
        }
    }
}

internal class Observer<I, E>(
    private val viewModel: String,
    private val state: () -> Snapshot,
    private val effects: CopyOnWriteArrayList<E>,
    private val effectJson: (E) -> Snapshot,
    private val substates: () -> Snapshot = { emptyMap() },
    private val actions: Map<String, String>,
    private val intentName: (I) -> String,
    private val intentParameters: (I) -> Snapshot = { emptyMap() },
) {
    private var before = state()
    private var slots = substates()
    private var effectCount = 0

    private class Dispatch(
        val name: String,
        val action: String,
        val parameters: Snapshot,
    ) {
        val failed = AtomicBoolean()
    }

    private val dispatch = AtomicReference<Dispatch?>()
    val events = mutableListOf<Snapshot>()

    val lastIntent: String? get() = dispatch.get()?.name

    fun effectsSeen(): List<E> = effects.iterator().asSequence().toList()

    suspend fun dispatch(
        intent: I,
        generated: suspend (I) -> Unit,
    ) {
        val name = intentName(intent)
        val current =
            Dispatch(
                name = name,
                action = actions.getValue(key = name),
                parameters = intentParameters(intent),
            )
        dispatch.set(current)
        try {
            generated(intent)
        } catch (error: Throwable) {
            current.failed.set(true)
            throw error
        }
    }

    fun capture(
        id: String,
        origin: String,
        callback: String? = null,
        related: String? = null,
    ) {
        val after = state()
        val nextSlots = substates()
        val currentDispatch = dispatch.getAndSet(null)
        val intent = currentDispatch?.let { mapOf("type" to it.name, "parameters" to it.parameters) }
        val currentEffects = effectsSeen()
        events += mapOf(
            "id" to id,
            "origin" to origin,
            "related" to related,
            "callback" to callback,
            "viewModel" to viewModel,
            "intent" to intent,
            "action" to currentDispatch?.action,
            "dispatchFailed" to (currentDispatch?.failed?.get() ?: false),
            "before" to before,
            "after" to after,
            "diff" to changes(
                before = before,
                after = after,
                added = "added",
                removed = "removed",
                changed = "changed",
            ),
            "effects" to currentEffects.drop(n = effectCount).map(transform = effectJson),
            "substates" to
                changes(
                    before = slots,
                    after = nextSlots,
                    added = "opened",
                    removed = "closed",
                    changed = "replaced",
                ),
        )
        before = after
        slots = nextSlots
        effectCount = currentEffects.size
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
internal fun <E : UiEffect> TestScope.recordEffects(handler: UiEffectHandler<E>): CopyOnWriteArrayList<E> {
    val effects = CopyOnWriteArrayList<E>()
    backgroundScope.launch(context = UnconfinedTestDispatcher(scheduler = testScheduler)) {
        handler.collectUiEffects { effects.add(it) }
    }
    return effects
}

private fun changes(
    before: Snapshot,
    after: Snapshot,
    added: String,
    removed: String,
    changed: String,
) = (before.keys + after.keys).sorted().mapNotNull { key ->
    val kind = when {
        key !in before -> added
        key !in after -> removed
        before[key] != after[key] -> changed
        else -> return@mapNotNull null
    }
    mapOf("key" to key, "kind" to kind, "before" to before[key], "after" to after[key])
}

private fun json(
    value: Any?,
    depth: Int = 0,
): String {
    val indent = "  ".repeat(n = depth)
    val child = "$indent  "
    return when (value) {
        null -> "null"
        is Boolean, is Int, is Long -> value.toString()
        is String -> buildString {
            append('"')
            value.forEach { char ->
                append(
                    when (char) {
                        '"' -> "\\\""
                        '\\' -> "\\\\"
                        in '\u0000'..'\u001f' ->
                            "\\u" +
                                char.code.toString(radix = 16).padStart(
                                    length = 4,
                                    padChar = '0',
                                )
                        else -> char.toString()
                    },
                )
            }
            append('"')
        }
        is Map<*, *> -> if (value.isEmpty()) {
            "{}"
        } else {
            value.entries
                .sortedBy { it.key as String }
                .joinToString(
                    separator = ",\n",
                    prefix = "{\n",
                    postfix = "\n$indent}",
                ) { (key, item) ->
                    "$child${json(value = key)}: ${json(
                        value = item,
                        depth = depth + 1,
                    )}"
                }
        }
        is List<*> -> if (value.isEmpty()) {
            "[]"
        } else {
            value.joinToString(
                separator = ",\n",
                prefix = "[\n",
                postfix = "\n$indent]",
            ) {
                "$child${json(
                    value = it,
                    depth = depth + 1,
                )}"
            }
        }
        else -> error(message = "Valor sin proyección JSON: ${value::class.simpleName}")
    }
}
