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
import com.keltam.kore.compiler.resolver.effectEncoderWarning
import com.keltam.kore.compiler.resolver.expandedDeclaration
import com.squareup.kotlinpoet.ksp.toClassName
import com.squareup.kotlinpoet.ksp.writeTo

/** Writes outputs with incremental dependencies only after validating the graph and payloads. */
internal fun ProcessorRound.generateFiles(
    codeGenerator: CodeGenerator,
    config: ProcessorOptions,
    declarations: LocalDeclarations,
    modules: ModuleDependencies,
    graph: ModuleGraph,
    payloads: Map<ResolvedViewModel, Map<KSClassDeclaration, IntentPayload>>,
): Unit = with(receiver = declarations) {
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
        val intents = payloads.getValue(key = resolved).values
        val files = (resolved.files + intents.flatMap { it.files }).distinct().toTypedArray()
        DispatchGenerator
            .generate(
                spec = resolved.spec,
                payloads = intents,
            ).writeTo(
                codeGenerator = codeGenerator,
                dependencies = Dependencies(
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
                    message = "[Kore] The screen's ViewModel is in another module. " +
                        "That module needs kore-driver to publish its state.",
                    symbol = screen.function,
                )
            }
            if (!(local?.serializableState ?: ViewModelResolver.hasSerializableState(declaration = model))) {
                logger.warn(
                    message = "[Kore] The screen's UiState is missing @Serializable. " +
                        "The driver only publishes its shape.",
                    symbol = screen.function,
                )
            }
        }
        viewModels.filter { it.serializableState }.map { it.spec.viewModel }.toSet()
    } else {
        emptySet()
    }
    val effectEncoders = if (driverAvailable) {
        viewModels
            .mapNotNull { model ->
                val root = model.mviTypes
                    .getOrNull(index = 2)
                    ?.declaration
                    ?.expandedDeclaration() as? KSClassDeclaration ?: return@mapNotNull null
                if (root.qualifiedName?.asString() in setOf(KoreNames.UI_EFFECT, "kotlin.Nothing")) {
                    return@mapNotNull null
                }
                val effects = KoreSpecResolver.variants(declaration = root)
                if (effects.isEmpty()) {
                    return@mapNotNull null
                }
                val warning = effectEncoderWarning(
                    root = root,
                    leaves = effects,
                )
                if (warning != null) {
                    logger.warn(
                        message = warning,
                        symbol = model.declaration,
                    )
                    return@mapNotNull null
                }
                // A concrete root needs an encoder but no subtype dispatch.
                val variants = effects
                    .filter { it != root }
                    .map { it.toClassName() }
                    .distinct()
                    .sortedBy { it.canonicalName }
                model.spec.viewModel to variants
            }.toMap()
    } else {
        emptyMap()
    }
    val substates = KoreSpecResolver.substates(declarations = localClasses)
    val sources: List<KSFile> = (
        listOfNotNull(element = entryPoint?.declaration?.containingFile) + viewModels.flatMap { it.files } +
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
        QueuedRepositoryGenerator
            .generate(spec = queued)
            .writeTo(
                codeGenerator = codeGenerator,
                dependencies = dependencies,
            )
    }
    remoteSources.forEach { source ->
        // Adding a previously absent mapper also affects this output.
        RemoteDataSourceGenerator
            .generate(spec = source.spec)
            .writeTo(
                codeGenerator = codeGenerator,
                dependencies = Dependencies(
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
            effectEncoders = effectEncoders,
            registerDriver = isApp && navigationAvailable && driverAvailable,
            included = included,
            viewModels = viewModels.map { it.spec },
            httpClients = httpClients.map { it.spec },
            generalDefinitions = definitions.map { it.spec } + navigationBindings.mapNotNull { it.guard },
            dataSources = sourcesOfData.map { it.spec },
            repositories = repositories.map { it.spec },
            useCases = useCases.map { it.spec },
        ).writeTo(
            codeGenerator = codeGenerator,
            dependencies = dependencies,
        )
    KoreSpecGenerator
        .generate(
            hint = hint,
            local = KoreSpecResolver.module(
                id = hint.id,
                viewModels = viewModels,
                useCases = useCases,
                repositories = repositories,
                dataSources = sourcesOfData,
                remoteSources = remoteSources,
                substates = substates,
                payloads = payloads,
                screens = screens,
                navigationBindings = navigationBindings,
            ),
            included = graph.dependenciesWithSpec,
            graphs = if (hasLocalDestinations) screens.map { it.graph }.distinct() else emptyList(),
            navigationKeys = graph.localKeys + graph.bindingKeys + if (screens.isNotEmpty() && navigationAvailable) {
                NavigationBindings.publicKeysInGraphPackages(
                    resolver = resolver,
                    screens = screens,
                ) + screens.flatMap { listOfNotNull(it.shell, it.transition) + it.guards } +
                    graph.dependencyKeys.mapNotNull {
                        resolver.getClassDeclarationByName(name = resolver.getKSNameFromString(name = it))
                    }
            } else {
                emptyList()
            },
            hasLocalDestinations = hasLocalDestinations,
            noShellRoutes = screens.filter { it.noShell }.map { it.route.qualifiedName!!.asString() },
        ).writeTo(
            codeGenerator = codeGenerator,
            dependencies = Dependencies.ALL_FILES,
        )
    if (hasLocalDestinations) {
        DestinationGenerator
            .generate(
                hint = hint,
                screens = screens,
                bindings = navigationBindings,
            ).writeTo(
                codeGenerator = codeGenerator,
                dependencies = Dependencies.ALL_FILES,
            )
    }
    if (entry != null || isApp) {
        KoinModuleGenerator
            .export(
                entryPoint = entry,
                appPackage = appPackage,
                hint = hint,
                included = included,
                generateStart = config.startOption != "false",
                navigationAvailable = navigationAvailable,
                driverAvailable = navigationAvailable && driverAvailable,
            ).writeTo(
                codeGenerator = codeGenerator,
                dependencies = dependencies,
            )
    }
    if (entry is EntryPointSpec.App && config.appOption == "true" && config.startOption == "false" &&
        appPackage != null
    ) {
        // The annotated entry keeps its extension and shares the list with plugin startup.
        KoinModuleGenerator
            .export(
                entryPoint = null,
                appPackage = appPackage,
                hint = hint,
                included = included,
                generateStart = false,
                navigationAvailable = navigationAvailable,
                legacyApp = entry,
                driverAvailable = navigationAvailable && driverAvailable,
            ).writeTo(
                codeGenerator = codeGenerator,
                dependencies = dependencies,
            )
    }
    modules.manifest?.let {
        val manifestSources = listOfNotNull(element = entryPoint?.declaration?.containingFile) +
            httpClients.mapNotNull { it.declaration.containingFile } +
            remoteSources.mapNotNull { it.declaration.containingFile }
        ManifestGenerator
            .generate(manifest = it)
            .writeTo(
                codeGenerator = codeGenerator,
                dependencies = Dependencies(
                    aggregating = true,
                    *manifestSources.distinct().toTypedArray(),
                ),
            )
    }
}
