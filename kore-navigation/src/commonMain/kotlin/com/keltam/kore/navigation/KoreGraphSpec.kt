package com.keltam.kore.navigation

import com.keltam.kore.KoreInternalApi
import com.keltam.kore.normalizeKoreSpecModule
import com.keltam.kore.spec.GraphSpec
import com.keltam.kore.spec.KoreSpecJson
import com.keltam.kore.spec.ScreenKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.reflect.KClass

/** Adds the keys declared in graph objects to the spec fragment. */
@KoreInternalApi
public fun koreGraphSpec(
    moduleJson: String,
    graphs: Map<String, KoreGraph>,
    keyNames: Map<KClass<*>, String> = emptyMap(),
    noShellRoutes: Set<String> = emptySet(),
): String {
    val builtins = mapOf(
        MainHost::class to "com.keltam.kore.navigation.MainHost",
        Fade::class to "com.keltam.kore.navigation.Fade",
        SlideHorizontal::class to "com.keltam.kore.navigation.SlideHorizontal",
        SlideVertical::class to "com.keltam.kore.navigation.SlideVertical",
        None::class to "com.keltam.kore.navigation.None",
    )
    val typesByName = mutableMapOf<String, KClass<*>>()

    fun nameOf(type: KClass<*>): String {
        val name = checkNotNull(value = keyNames[type] ?: builtins[type] ?: type.simpleName) {
            "Missing name for navigation key $type"
        }
        val previous = typesByName.getOrPut(key = name) { type }
        check(value = previous == type) { "Distinct navigation keys share the same name: $name" }
        return name
    }
    val module = normalizeKoreSpecModule(json = moduleJson)

    fun resolve(name: String): GraphSpec {
        val graph = graphs.getValue(key = name)
        return GraphSpec(
            name = name,
            host = nameOf(type = graph.host::class),
            compactHost = graph.compactHost?.let { nameOf(type = it::class) },
            transition = graph.transition?.let { nameOf(type = it::class) },
            shell = graph.shell?.let { nameOf(type = it::class) },
            guards = graph.guards.map { nameOf(type = it::class) },
        )
    }
    // Conservar el orden y los valores explícitos del generador que produjo el fragmento.
    val resolved = (module["graphs"] as? JsonArray).orEmpty().map {
        resolve(name = checkNotNull(value = it.jsonObject.text(key = "name")))
    }
    val byName = resolved.associateBy { it.name }
    return buildJsonObject {
        module.forEach { (key, value) ->
            put(
                key = key,
                element = value,
            )
        }
        put(
            key = "graphs",
            element = KoreSpecJson.encodeToJsonElement(value = resolved),
        )
        (module["screens"] as? JsonArray)?.let { screens ->
            putJsonArray(key = "screens") {
                screens.forEach { item ->
                    val screen = item.jsonObject
                    val name = checkNotNull(value = screen.text(key = "graph"))
                    val graph = byName[name] ?: resolve(name = name)
                    val route = (screen["route"] as? JsonObject)?.text(key = "name")
                    val fields = screen.toMutableMap()
                    if (graph.shell != null && screen.text(key = "shell") == graph.shell) {
                        fields.remove(key = "shell")
                    }
                    if (screen.text(key = "kind") != ScreenKind.Screen.name ||
                        (graph.transition != null && screen.text(key = "transition") == graph.transition)
                    ) {
                        fields.remove(key = "transition")
                    }
                    val declared = (fields.remove(key = "guards") as? JsonArray).orEmpty()
                    val inherited = graph.guards.orEmpty().map { JsonPrimitive(value = it) }
                    fields["guards"] = JsonArray(content = (inherited + declared).distinct())
                    if (route in noShellRoutes && graph.shell != null) {
                        fields["shell"] = JsonNull
                    }
                    add(element = JsonObject(content = fields))
                }
            }
        }
    }.toString()
}

private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.content

/** Assembles the app spec and applies screen descriptions to ViewModels from any module. */
@KoreInternalApi
public fun koreAppSpec(moduleSpecs: Map<String, String>): String {
    val modules = moduleSpecs.entries.sortedBy { it.key }.map { normalizeKoreSpecModule(json = it.value) }
    val descriptions = modules
        .flatMap { (it["screens"] as? JsonArray).orEmpty() }
        .filterIsInstance<JsonObject>()
        .sortedBy { (it["route"] as? JsonObject)?.text(key = "name") }
        .mapNotNull { screen ->
            val name = screen.text(key = "viewModel") ?: return@mapNotNull null
            val description = screen["description"] as? JsonPrimitive ?: return@mapNotNull null
            if (description.content.isEmpty()) null else name to description
        }.distinctBy { it.first }
        .toMap()
    return buildJsonObject {
        put(
            key = "schemaVersion",
            value = 4,
        )
        putJsonArray(key = "modules") {
            modules.forEach { module ->
                val models = module["viewModels"] as? JsonArray
                if (models == null || descriptions.isEmpty()) {
                    add(element = module)
                } else {
                    val updated = models.map { item ->
                        val model = item as? JsonObject ?: return@map item
                        val description = descriptions[model.text(key = "name")] ?: return@map item
                        JsonObject(content = model + ("description" to description))
                    }
                    add(element = JsonObject(content = module + ("viewModels" to JsonArray(content = updated))))
                }
            }
        }
    }.toString()
}
