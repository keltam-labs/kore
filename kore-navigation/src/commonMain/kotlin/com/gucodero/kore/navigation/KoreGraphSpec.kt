package com.gucodero.kore.navigation

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Incorpora al fragmento del spec las claves declaradas en los objetos de grafo. */
public fun koreGraphSpec(moduleJson: String, graphs: Map<String, KoreGraph>): String {
    val module = Json.parseToJsonElement(moduleJson).jsonObject
    val graphList = module["graphs"] as JsonArray
    return buildJsonObject {
        module.forEach { (key, value) -> put(key, value) }
        putJsonArray("graphs") {
            graphList.forEach { element ->
                val name = element.jsonObject.getValue("name").jsonPrimitive.content
                val graph = graphs.getValue(name)
                add(buildJsonObject {
                    put("name", name)
                    graph.shell?.let { put("shell", it::class.simpleName) }
                    putJsonArray("guards") { graph.guards.mapNotNull { it::class.simpleName }.forEach { add(it) } }
                })
            }
        }
    }.toString()
}

/** Arma el spec de la app y aplica las descripciones de pantalla a ViewModels de cualquier módulo. */
public fun koreAppSpec(moduleSpecs: Map<String, String>): String {
    val modules = moduleSpecs.entries.sortedBy { it.key }.map { Json.parseToJsonElement(it.value).jsonObject }
    val descriptions = buildMap {
        modules.flatMap { (it["screens"] as? JsonArray).orEmpty() }
            .map { it.jsonObject }
            .sortedBy { it.getValue("route").jsonObject.getValue("name").jsonPrimitive.content }
            .forEach { screen ->
                val model = screen.getValue("viewModel").jsonPrimitive.content
                if (model !in this) put(model, screen.getValue("description"))
            }
    }
    return buildJsonObject {
        put("schemaVersion", 2)
        putJsonArray("modules") {
            modules.forEach { module ->
                add(buildJsonObject {
                    module.forEach { (key, value) -> put(key, value) }
                    putJsonArray("viewModels") {
                        (module.getValue("viewModels") as JsonArray).forEach { item ->
                            val model = item.jsonObject
                            val description = descriptions[model.getValue("name").jsonPrimitive.content]
                            if (description == null) add(model) else add(buildJsonObject {
                                model.forEach { (key, value) -> put(key, value) }
                                put("description", description)
                            })
                        }
                    }
                })
            }
        }
    }.toString()
}
