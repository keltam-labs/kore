package com.keltam.kore.compiler

import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSNode
import com.google.devtools.ksp.symbol.Visibility
import com.keltam.kore.compiler.model.DestinationHint
import com.keltam.kore.compiler.model.EntryPointSpec
import com.keltam.kore.compiler.model.ModuleHint
import com.keltam.kore.compiler.model.ProvidedInstance
import com.keltam.kore.compiler.model.duplicateInstances
import com.keltam.kore.compiler.resolver.NavigationBindings
import com.keltam.kore.compiler.resolver.ResolvedClientInstance
import com.keltam.kore.compiler.resolver.preferActualDeclarations

internal class ModuleGraph(
    val hint: ModuleHint,
    val dependenciesWithSpec: List<ModuleHint>,
    val hasLocalDestinations: Boolean,
    val localKeys: List<KSClassDeclaration>,
    val bindingKeys: List<KSClassDeclaration>,
    val dependencyKeys: List<String>,
)

/** Validates clients, destinations and keys in order before building the module hint. */
internal fun ProcessorRound.validateModuleGraph(
    id: String,
    config: ProcessorOptions,
    local: LocalDeclarations,
    dependencies: ModuleDependencies,
): ModuleGraph? {
    val node = config.entryPoint?.declaration
    val entry = config.entryPoint?.spec
    val isApp = config.isApp
    val providedHttp = config.providedHttp
    val screens = config.screens
    val navigationBindings = local.navigationBindings
    val included = dependencies.included
    val localDestinations = dependencies.localDestinations
    val dependenciesWithSpec = included + dependencies.explicitHints
    val dependencyClients = (dependenciesWithSpec.flatMap { it.httpClients } + dependencies.manifestHttpClients)
        .distinct()
    val remoteClients = (
        dependencies.localRemoteClients + dependenciesWithSpec.flatMap { it.remoteClients } +
            dependencies.manifestRemoteClients
    ).distinct()
    if (isApp) {
        val availableClients = providedHttp + dependencyClients
        reportHttpClientDuplicates(
            provided = availableClients,
            entryPoint = node,
            instances = local.httpClients,
        )
        val names = availableClients.map { it.name }.toSet()
        val declarations = local.remoteSources.associate { it.spec.contract.canonicalName to it.declaration }
        remoteClients.filterNot { it.client in names }.forEach { requirement ->
            val client = requirement.client?.let { "HttpClient named \"$it\"" } ?: "default HttpClient"
            logger.error(
                message = "@RemoteDS ${requirement.contract} requests the $client (from ${requirement.module}), " +
                    "but neither the app nor its features declare it with @HttpClientInstance",
                symbol = declarations[requirement.contract] ?: node,
            )
        }
    }
    if (logger.hasErrors) {
        return null
    }
    val destinations = localDestinations + dependenciesWithSpec.flatMap { it.destinations }.distinct()
    reportDestinationDuplicates(
        destinations = if (isApp) destinations else localDestinations,
        node = node,
    )
    if (logger.hasErrors) {
        return null
    }

    val localBindings = navigationBindings.map { it.hint(module = id) }
    val allBindings = localBindings + dependenciesWithSpec.flatMap { it.navigationBindings }.distinct()
    val requiredKeys = (
        screens
            .flatMap { listOfNotNull(it.shell, it.transition) + it.guards }
            .map { it.qualifiedName!!.asString() } + dependenciesWithSpec.flatMap { it.requiredNavigationKeys }
    ).distinct()
    NavigationBindings.validate(
        bindings = if (isApp) allBindings else localBindings,
        required = if (isApp) requiredKeys else emptyList(),
        logger = logger,
        node = node,
    )
    if (logger.hasErrors) {
        return null
    }

    val hasLocalDestinations = config.navigationAvailable && (screens.isNotEmpty() || navigationBindings.isNotEmpty())
    val localKeys = local.localClasses.preferActualDeclarations().filter(predicate = NavigationBindings::isKey)
    val bindingKeys = navigationBindings.map { it.key }
    val exportedKeys = localKeys
        .filter { declaration ->
            generateSequence<KSDeclaration>(seed = declaration) { it.parentDeclaration }.all {
                it.getVisibility() == Visibility.PUBLIC
            }
        }.map { it.qualifiedName!!.asString() }
    val dependencyKeys = dependencies.visibleHints.flatMap { it.navigationKeys }.distinct()
    val hint = ModuleHint(
        id = id,
        type = dependencies.type,
        hasSpec = true,
        navigationBindings = allBindings,
        requiredNavigationKeys = requiredKeys,
        navigationKeys = (exportedKeys + dependencyKeys).distinct().sorted(),
        hasDestinations = hasLocalDestinations || dependenciesWithSpec.any { it.hasDestinations },
        destinations = destinations.distinct(),
        featureEntry = (entry as? EntryPointSpec.Feature)?.entry?.canonicalName,
        httpClients = providedHttp.map { it.copy(origin = id) } + dependencyClients,
        remoteClients = remoteClients,
        includes = included.flatMap { listOf(element = it.id) + it.includes }.distinct().sorted(),
    )
    return ModuleGraph(
        hint = hint,
        dependenciesWithSpec = dependenciesWithSpec,
        hasLocalDestinations = hasLocalDestinations,
        localKeys = localKeys,
        bindingKeys = bindingKeys,
        dependencyKeys = dependencyKeys,
    )
}

private fun ProcessorRound.reportDestinationDuplicates(
    destinations: List<DestinationHint>,
    node: KSNode?,
) {
    val routes = destinations.groupBy { it.route }
    routes.filterValues { it.size > 1 }.forEach { (route, matches) ->
        logger.error(
            message = "Route $route is registered more than once: ${matches.joinToString { it.module }}",
            symbol = node,
        )
    }
    destinations
        .groupBy { it.serialName }
        .filterValues { matches -> matches.distinctBy { it.route }.size > 1 }
        .forEach { (type, matches) ->
            logger.error(
                message = "Route serial name '$type' is ambiguous: ${matches.joinToString { it.route }}",
                symbol = node,
            )
        }
}

internal fun ProcessorRound.reportHttpClientDuplicates(
    provided: List<ProvidedInstance>,
    entryPoint: KSNode?,
    instances: List<ResolvedClientInstance>,
) {
    duplicateInstances(instances = provided).forEach { (qualifier, origins) ->
        val name = qualifier?.let { "HttpClient named \"$it\"" } ?: "default HttpClient"
        val message = "The $name is declared more than once: ${origins.joinToString()}"
        nodesOf(
            origins = origins,
            instances = instances,
            entryPoint = entryPoint,
        ).forEach {
            logger.error(
                message = message,
                symbol = it,
            )
        }
    }
}

/** Local client factories in [origins], or the entry point if all factories belong to feature modules. */
private fun nodesOf(
    origins: List<String>,
    instances: List<ResolvedClientInstance>,
    entryPoint: KSNode?,
): List<KSNode?> = instances
    .filter { it.spec.function.canonicalName in origins }
    .map { it.declaration }
    .ifEmpty { listOf(element = entryPoint) }
