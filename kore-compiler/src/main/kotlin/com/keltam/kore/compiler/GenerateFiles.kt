package com.keltam.kore.compiler

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFile
import com.keltam.kore.compiler.generator.DestinationGenerator
import com.keltam.kore.compiler.generator.DispatchGenerator
import com.keltam.kore.compiler.generator.KoinModuleGenerator
import com.keltam.kore.compiler.generator.KoreSpecGenerator
import com.keltam.kore.compiler.generator.ManifestGenerator
import com.keltam.kore.compiler.generator.QueuedRepositoryGenerator
import com.keltam.kore.compiler.generator.RemoteDataSourceGenerator
import com.keltam.kore.compiler.model.EntryPointSpec
import com.keltam.kore.compiler.resolver.IntentPayload
import com.keltam.kore.compiler.resolver.KoreSpecResolver
import com.keltam.kore.compiler.resolver.NavigationBindings
import com.keltam.kore.compiler.resolver.ResolvedViewModel
import com.keltam.kore.compiler.resolver.ViewModelResolver
import com.squareup.kotlinpoet.ksp.writeTo

/** Escribe las salidas solo después de validar el grafo y los payloads, con sus dependencias incrementales. */
internal fun ProcessorRound.generateFiles(
    codeGenerator: CodeGenerator,
    config: ProcessorOptions,
    declarations: LocalDeclarations,
    modules: ModuleDependencies,
    graph: ModuleGraph,
    payloads: Map<ResolvedViewModel, Map<KSClassDeclaration, IntentPayload>>,
): Unit = with(declarations) {
    val entryPoint = config.entryPoint
    val entry = entryPoint?.spec
    val isApp = config.isApp
    val appPackage = config.appPackage
    val navigationAvailable = config.navigationAvailable
    val driverAvailable = config.driverAvailable
    val screens = config.screens
    val included = modules.included
    val hint = graph.hint
    val hasLocalDestinations = graph.hasLocalDestinations

    viewModels.forEach { resolved ->
        val intents = payloads.getValue(resolved).values
        val files = (resolved.files + intents.flatMap { it.files }).distinct().toTypedArray()
        DispatchGenerator
            .generate(resolved.spec, intents)
            .writeTo(
                codeGenerator,
                Dependencies(
                    aggregating = false,
                    *files,
                ),
            )
    }

    val stateEncoders = if (driverAvailable) {
        val modelsByName = viewModels.associateBy { it.spec.viewModel.canonicalName }
        screens.filter { it.driver }.forEach { screen ->
            val model = screen.viewModel
            val local = modelsByName[model.qualifiedName?.asString()]
            if (local == null && model.containingFile == null) {
                logger.warn(
                    "[Kore] El ViewModel de la pantalla está en otro módulo. Ese módulo necesita kore-driver para publicar el estado.",
                    screen.function,
                )
            }
            if (!(local?.serializableState ?: ViewModelResolver.hasSerializableState(model))) {
                logger.warn(
                    "[Kore] El UiState de la pantalla no es @Serializable: el driver solo publica su forma.",
                    screen.function,
                )
            }
        }
        viewModels.filter { it.serializableState }.map { it.spec.viewModel }.toSet()
    } else {
        emptySet()
    }
    val substates = KoreSpecResolver.substates(localClasses)
    val sources: List<KSFile> = (
        listOfNotNull(entryPoint?.declaration?.containingFile) +
            viewModels.flatMap { it.files } +
            screens.mapNotNull { it.function.containingFile } +
            navigationBindings.mapNotNull { it.implementation.containingFile } +
            httpClients.mapNotNull { it.declaration.containingFile } +
            layerDeclarations.mapNotNull { it.containingFile }
    ).distinct()
    val dependencies = Dependencies(
        aggregating = true,
        *sources.toTypedArray(),
    )
    repositories.mapNotNull { it.spec.queued }.forEach { queued ->
        QueuedRepositoryGenerator.generate(queued).writeTo(codeGenerator, dependencies)
    }
    remoteSources.forEach { source ->
        // También depende de la incorporación de un mapper que antes no existía.
        RemoteDataSourceGenerator
            .generate(source.spec)
            .writeTo(
                codeGenerator,
                Dependencies(
                    aggregating = true,
                    *source.files.toTypedArray(),
                ),
            )
    }
    KoinModuleGenerator
        .generate(
            hint = hint,
            registerDestinations = isApp && navigationAvailable,
            stateEncoders = stateEncoders,
            registerDriver = isApp && navigationAvailable && driverAvailable,
            included = included,
            viewModels = viewModels.map { it.spec },
            httpClients = httpClients.map { it.spec },
            generalDefinitions = definitions.map { it.spec } + navigationBindings.mapNotNull { it.guard },
            dataSources = sourcesOfData.map { it.spec },
            repositories = repositories.map { it.spec },
            useCases = useCases.map { it.spec },
        ).writeTo(codeGenerator, dependencies)
    KoreSpecGenerator
        .generate(
            hint,
            KoreSpecResolver.module(
                hint.id,
                viewModels,
                useCases,
                repositories,
                sourcesOfData,
                remoteSources,
                substates,
                payloads,
                screens,
                navigationBindings,
            ),
            graph.dependenciesWithSpec,
            if (hasLocalDestinations) screens.map { it.graph }.distinct() else emptyList(),
            graph.localKeys + graph.bindingKeys + if (screens.isNotEmpty() && navigationAvailable) {
                NavigationBindings.publicKeysInGraphPackages(resolver, screens) +
                    screens.flatMap { listOfNotNull(it.shell, it.transition) + it.guards } +
                    graph.dependencyKeys.mapNotNull {
                        resolver.getClassDeclarationByName(
                            resolver.getKSNameFromString(it),
                        )
                    }
            } else {
                emptyList()
            },
            hasLocalDestinations,
            screens.filter { it.noShell }.map { it.route.qualifiedName!!.asString() },
        ).writeTo(codeGenerator, Dependencies.ALL_FILES)
    if (hasLocalDestinations) {
        DestinationGenerator
            .generate(hint, screens, navigationBindings)
            .writeTo(codeGenerator, Dependencies.ALL_FILES)
    }
    if (entry != null || isApp) {
        KoinModuleGenerator
            .export(
                entry,
                appPackage,
                hint,
                included,
                generateStart = config.startOption != "false",
                navigationAvailable = navigationAvailable,
                driverAvailable = navigationAvailable && driverAvailable,
            ).writeTo(codeGenerator, dependencies)
    }
    if (entry is EntryPointSpec.App && config.appOption == "true" && config.startOption == "false" &&
        appPackage != null
    ) {
        // La entrada anotada conserva su extensión y comparte la lista con el arranque del plugin.
        KoinModuleGenerator
            .export(
                null,
                appPackage,
                hint,
                included,
                generateStart = false,
                navigationAvailable = navigationAvailable,
                legacyApp = entry,
                driverAvailable = navigationAvailable && driverAvailable,
            ).writeTo(codeGenerator, dependencies)
    }
    modules.manifest?.let {
        val manifestSources = listOfNotNull(entryPoint?.declaration?.containingFile) +
            httpClients.mapNotNull { it.declaration.containingFile } +
            remoteSources.mapNotNull { it.declaration.containingFile }
        ManifestGenerator
            .generate(it)
            .writeTo(
                codeGenerator,
                Dependencies(
                    aggregating = true,
                    *manifestSources.distinct().toTypedArray(),
                ),
            )
    }
}
