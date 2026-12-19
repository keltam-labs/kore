package com.keltam.kore.navigation

import com.keltam.kore.KoreInternalApi
import com.keltam.kore.normalizeKoreSpecModule
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.reflect.KClass

/** Incorpora al fragmento del spec las claves declaradas en los objetos de grafo. */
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
        val name = checkNotNull(keyNames[type] ?: builtins[type] ?: type.simpleName) {
            "Falta el nombre de la clave de navegación $type"
        }
        val previous = typesByName.getOrPut(name) { type }
        check(previous == type) { "Hay claves de navegación distintas con el mismo nombre: $name" }
        return name
    }
    val module = Json.parseToJsonElement(moduleJson).jsonObject
    val graphList = module["graphs"] as JsonArray
    return buildJsonObject {
        module.forEach { (key, value) -> put(key, value) }
        putJsonArray("graphs") {
            graphList.forEach { element ->
                val name = element.jsonObject
                    .getValue("name")
                    .jsonPrimitive.content
                val graph = graphs.getValue(name)
                add(
                    buildJsonObject {
                        put("name", name)
                        put("host", nameOf(graph.host::class))
                        graph.compactHost?.let { nameOf(it::class) }?.let { put("compactHost", it) }
                        graph.transition?.let { nameOf(it::class) }?.let { put("transition", it) }
                        graph.shell?.let { nameOf(it::class) }?.let { put("shell", it) }
                        putJsonArray("guards") { graph.guards.map { nameOf(it::class) }.forEach { add(it) } }
                    },
                )
            }
        }
        (module["screens"] as? JsonArray)?.let { screens ->
            putJsonArray("screens") {
                screens.forEach { element ->
                    val screen = element.jsonObject
                    val graph = graphs.getValue(screen.getValue("graph").jsonPrimitive.content)
                    val route = screen
                        .getValue("route")
                        .jsonObject
                        .getValue("name")
                        .jsonPrimitive.content
                    val graphShell = graph.shell?.let { nameOf(it::class) }
                    val graphTransition = graph.transition?.let { nameOf(it::class) }
                    val isScreen = screen.getValue("kind").jsonPrimitive.content == "Screen"
                    add(
                        buildJsonObject {
                            screen.forEach { (key, value) ->
                                val inherited = when (key) {
                                    "shell" -> value.jsonPrimitive.content == graphShell
                                    "transition" -> !isScreen || value.jsonPrimitive.content == graphTransition
                                    else -> false
                                }
                                if (!inherited && key != "guards") {
                                    put(key, value)
                                }
                            }
                            putJsonArray("guards") {
                                val inherited = graph.guards.map { nameOf(it::class) }
                                val declared = (screen["guards"] as? JsonArray)
                                    .orEmpty()
                                    .map { it.jsonPrimitive.content }
                                (inherited + declared).distinct().forEach { add(it) }
                            }
                            if (route in noShellRoutes && graphShell != null) {
                                put("shell", JsonNull)
                            }
                        },
                    )
                }
            }
        }
    }.toString()
}

/** Arma el spec de la app y aplica las descripciones de pantalla a ViewModels de cualquier módulo. */
@KoreInternalApi
public fun koreAppSpec(moduleSpecs: Map<String, String>): String {
    val modules = moduleSpecs.entries.sortedBy { it.key }.map { normalizeKoreSpecModule(it.value) }
    val descriptions = buildMap {
        modules
            .flatMap { (it["screens"] as? JsonArray).orEmpty() }
            .map { it.jsonObject }
            .sortedBy {
                it
                    .getValue("route")
                    .jsonObject
                    .getValue("name")
                    .jsonPrimitive.content
            }.forEach { screen ->
                val model = screen.getValue("viewModel").jsonPrimitive.content
                val description = screen.getValue("description")
                if (model !in this && description.jsonPrimitive.content.isNotEmpty()) {
                    put(model, description)
                }
            }
    }
    return buildJsonObject {
        put("schemaVersion", 4)
        putJsonArray("modules") {
            modules.forEach { module ->
                add(
                    buildJsonObject {
                        module.forEach { (key, value) -> put(key, value) }
                        putJsonArray("viewModels") {
                            (module.getValue("viewModels") as JsonArray).forEach { item ->
                                val model = item.jsonObject
                                val description = descriptions[model.getValue("name").jsonPrimitive.content]
                                if (description == null) {
                                    add(model)
                                } else {
                                    add(
                                        buildJsonObject {
                                            model.forEach { (key, value) -> put(key, value) }
                                            put("description", description)
                                        },
                                    )
                                }
                            }
                        }
                    },
                )
            }
        }
    }.toString()
}
