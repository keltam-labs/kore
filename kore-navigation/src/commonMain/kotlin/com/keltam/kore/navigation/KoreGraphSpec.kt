package com.keltam.kore.navigation

import com.keltam.kore.KoreInternalApi
import com.keltam.kore.normalizedKoreSpec
import com.keltam.kore.spec.GraphSpec
import com.keltam.kore.spec.KoreSpecJson
import com.keltam.kore.spec.ModuleSpec
import com.keltam.kore.spec.ScreenKind
import com.keltam.kore.spec.ScreenShell
import com.keltam.kore.spec.encodeKoreSpec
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
    val module = KoreSpecJson.decodeFromString<ModuleSpec>(string = moduleJson)
    val resolved = module.graphs.orEmpty().map { declaration ->
        val graph = graphs.getValue(key = declaration.name)
        GraphSpec(
            name = declaration.name,
            host = nameOf(type = graph.host::class),
            compactHost = graph.compactHost?.let { nameOf(type = it::class) },
            transition = graph.transition?.let { nameOf(type = it::class) },
            shell = graph.shell?.let { nameOf(type = it::class) },
            guards = graph.guards.map { nameOf(type = it::class) },
        )
    }
    val byName = resolved.associateBy { it.name }
    val screens = module.screens?.map { screen ->
        val graph = byName.getValue(key = screen.graph)
        val shell = when {
            screen.route.name in noShellRoutes && graph.shell != null -> ScreenShell.Override(key = null)
            graph.shell != null && screen.shell == ScreenShell.Override(key = graph.shell) -> ScreenShell.Inherit
            else -> screen.shell
        }
        screen.copy(
            shell = shell,
            transition = screen.transition?.takeIf { screen.kind == ScreenKind.Screen && it != graph.transition },
            guards = (graph.guards.orEmpty() + screen.guards.orEmpty()).distinct(),
        )
    }
    return KoreSpecJson.encodeToString(
        value = module.copy(
            screens = screens,
            graphs = resolved,
        ),
    )
}

/** Assembles the app spec and applies screen descriptions to ViewModels from any module. */
@KoreInternalApi
public fun koreAppSpec(moduleSpecs: Map<String, String>): String {
    val spec = normalizedKoreSpec(moduleSpecs = moduleSpecs)
    val descriptions = spec.modules
        .flatMap { it.screens.orEmpty() }
        .filter { it.description.isNotEmpty() }
        .sortedBy { it.route.name }
        .distinctBy { it.viewModel }
        .associate { it.viewModel to it.description }
    val modules = spec.modules.map { module ->
        module.copy(
            viewModels = module.viewModels.map { model ->
                descriptions[model.name]?.let { model.copy(description = it) } ?: model
            },
        )
    }
    return encodeKoreSpec(spec = spec.copy(modules = modules))
}
