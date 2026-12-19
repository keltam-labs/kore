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
        val name = checkNotNull(value = keyNames[type] ?: builtins[type] ?: type.simpleName) {
            "Falta el nombre de la clave de navegación $type"
        }
        val previous = typesByName.getOrPut(key = name) { type }
        check(value = previous == type) { "Hay claves de navegación distintas con el mismo nombre: $name" }
        return name
    }
    val module = Json.parseToJsonElement(string = moduleJson).jsonObject
    val graphList = module["graphs"] as JsonArray
    return buildJsonObject {
        module.forEach { (key, value) ->
            put(
                key = key,
                element = value,
            )
        }
        putJsonArray(key = "graphs") {
            graphList.forEach { element ->
                val name = element.jsonObject
                    .getValue(key = "name")
                    .jsonPrimitive.content
                val graph = graphs.getValue(key = name)
                add(
                    element = buildJsonObject {
                        put(
                            key = "name",
                            value = name,
                        )
                        put(
                            key = "host",
                            value = nameOf(type = graph.host::class),
                        )
                        graph.compactHost
                            ?.let {
                                nameOf(
                                    type = it::class,
                                )
                            }?.let {
                                put(
                                    key = "compactHost",
                                    value = it,
                                )
                            }
                        graph.transition?.let { nameOf(type = it::class) }?.let {
                            put(
                                key = "transition",
                                value = it,
                            )
                        }
                        graph.shell?.let { nameOf(type = it::class) }?.let {
                            put(
                                key = "shell",
                                value = it,
                            )
                        }
                        putJsonArray(
                            key = "guards",
                        ) { graph.guards.map { nameOf(type = it::class) }.forEach { add(value = it) } }
                    },
                )
            }
        }
        (module["screens"] as? JsonArray)?.let { screens ->
            putJsonArray(key = "screens") {
                screens.forEach { element ->
                    val screen = element.jsonObject
                    val graph = graphs.getValue(key = screen.getValue(key = "graph").jsonPrimitive.content)
                    val route = screen
                        .getValue(key = "route")
                        .jsonObject
                        .getValue(key = "name")
                        .jsonPrimitive.content
                    val graphShell = graph.shell?.let { nameOf(type = it::class) }
                    val graphTransition = graph.transition?.let { nameOf(type = it::class) }
                    val isScreen = screen.getValue(key = "kind").jsonPrimitive.content == "Screen"
                    add(
                        element = buildJsonObject {
                            screen.forEach { (key, value) ->
                                val inherited = when (key) {
                                    "shell" -> value.jsonPrimitive.content == graphShell
                                    "transition" -> !isScreen || value.jsonPrimitive.content == graphTransition
                                    else -> false
                                }
                                if (!inherited && key != "guards") {
                                    put(
                                        key = key,
                                        element = value,
                                    )
                                }
                            }
                            putJsonArray(key = "guards") {
                                val inherited = graph.guards.map { nameOf(type = it::class) }
                                val declared = (screen["guards"] as? JsonArray)
                                    .orEmpty()
                                    .map { it.jsonPrimitive.content }
                                (inherited + declared).distinct().forEach { add(value = it) }
                            }
                            if (route in noShellRoutes && graphShell != null) {
                                put(
                                    key = "shell",
                                    element = JsonNull,
                                )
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
    val modules = moduleSpecs.entries.sortedBy { it.key }.map { normalizeKoreSpecModule(json = it.value) }
    val descriptions = buildMap {
        modules
            .flatMap { (it["screens"] as? JsonArray).orEmpty() }
            .map { it.jsonObject }
            .sortedBy {
                it
                    .getValue(key = "route")
                    .jsonObject
                    .getValue(key = "name")
                    .jsonPrimitive.content
            }.forEach { screen ->
                val model = screen.getValue(key = "viewModel").jsonPrimitive.content
                val description = screen.getValue(key = "description")
                if (model !in this && description.jsonPrimitive.content.isNotEmpty()) {
                    put(
                        key = model,
                        value = description,
                    )
                }
            }
    }
    return buildJsonObject {
        put(
            key = "schemaVersion",
            value = 4,
        )
        putJsonArray(key = "modules") {
            modules.forEach { module ->
                add(
                    element = buildJsonObject {
                        module.forEach { (key, value) ->
                            put(
                                key = key,
                                element = value,
                            )
                        }
                        putJsonArray(key = "viewModels") {
                            (module.getValue(key = "viewModels") as JsonArray).forEach { item ->
                                val model = item.jsonObject
                                val description = descriptions[model.getValue(key = "name").jsonPrimitive.content]
                                if (description == null) {
                                    add(element = model)
                                } else {
                                    add(
                                        element = buildJsonObject {
                                            model.forEach { (key, value) ->
                                                put(
                                                    key = key,
                                                    element = value,
                                                )
                                            }
                                            put(
                                                key = "description",
                                                element = description,
                                            )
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
