package com.keltam.kore.compiler

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSNode
import com.keltam.kore.compiler.model.DestinationHint
import com.keltam.kore.compiler.model.EntryPointSpec
import com.keltam.kore.compiler.model.KoreManifestSpec
import com.keltam.kore.compiler.model.ModuleHint
import com.keltam.kore.compiler.model.ProvidedInstance
import com.keltam.kore.compiler.model.RemoteClientRequirement
import com.keltam.kore.compiler.resolver.ManifestLookup
import com.keltam.kore.compiler.resolver.ManifestResolver
import com.keltam.kore.compiler.resolver.ModuleHintResolver
import com.keltam.kore.compiler.resolver.ResolvedEntryPoint
import com.squareup.kotlinpoet.ClassName

internal class ModuleDependencies(
    val type: ClassName,
    val visibleHints: List<ModuleHint>,
    val included: List<ModuleHint>,
    val explicitHints: List<ModuleHint>,
    val manifestHttpClients: List<ProvidedInstance>,
    val manifestRemoteClients: List<RemoteClientRequirement>,
    val localRemoteClients: List<RemoteClientRequirement>,
    val manifest: KoreManifestSpec?,
    val localDestinations: List<DestinationHint>,
)

/** Resuelve las pistas y los manifiestos antiguos. Un conflicto de pistas impide seleccionar las dependencias. */
internal fun ProcessorRound.resolveModuleDependencies(
    id: String,
    config: ProcessorOptions,
    local: LocalDeclarations,
): ModuleDependencies? {
    val entryPoint = config.entryPoint
    val node = entryPoint?.declaration
    val entry = entryPoint?.spec
    val explicitApp = config.explicitApp
    val localRemoteClients = local.remoteSources.map { source ->
        RemoteClientRequirement(
            client = source.spec.client,
            contract = source.spec.contract.canonicalName,
            module = id,
        )
    }
    val manifest = (entry as? EntryPointSpec.Feature)?.let { feature ->
        KoreManifestSpec(
            module = feature.entry,
            httpClients = config.providedHttp.map { it.name },
            remoteClients = localRemoteClients,
        )
    }

    val localDestinations = config.screens.map {
        DestinationHint(
            module = id,
            route = it.route.qualifiedName!!.asString(),
            serialName = it.payload.serialName,
        )
    }

    val type = ModuleHint.typeOf(id = id)
    val visibleHints = ModuleHintResolver.discover(resolver = resolver)
    reportHintConflicts(
        hints = visibleHints,
        id = id,
        type = type,
        node = node,
    )
    if (logger.hasErrors) {
        return null
    }

    val included = if (explicitApp == null) {
        discover(
            hints = visibleHints,
            node = node,
        )
    } else {
        emptyList()
    }
    val explicitHints = mutableListOf<ModuleHint>()
    val manifestHttpClients = mutableListOf<ProvidedInstance>()
    val manifestRemoteClients = mutableListOf<RemoteClientRequirement>()
    if (explicitApp != null) {
        val resolvedApp = requireNotNull(value = entryPoint)
        val hintsByEntry = visibleHints.groupBy { it.featureEntry }
        val manifests = explicitApp.subModules.mapNotNull { module ->
            val matching = hintsByEntry[module.canonicalName].orEmpty()
            when (matching.size) {
                0 -> featureManifest(
                    resolver = resolver,
                    module = module,
                    entryPoint = resolvedApp,
                )
                1 -> {
                    explicitHints += matching.single()
                    null
                }
                else -> {
                    val ids = matching.joinToString { it.id }
                    logger.error(
                        message = "@Kore lista ${module.canonicalName}, pero varias pistas lo declaran: $ids",
                        symbol = node,
                    )
                    null
                }
            }
        }
        if (!logger.hasErrors) {
            manifests.flatMapTo(destination = manifestRemoteClients) { it.remoteClients }
            manifests.flatMapTo(destination = manifestHttpClients) { manifest ->
                manifest.httpClients.map {
                    ProvidedInstance(
                        name = it,
                        origin = manifest.module.canonicalName,
                    )
                }
            }
        }
    }
    return ModuleDependencies(
        type = type,
        visibleHints = visibleHints,
        included = included,
        explicitHints = explicitHints,
        manifestHttpClients = manifestHttpClients,
        manifestRemoteClients = manifestRemoteClients,
        localRemoteClients = localRemoteClients,
        manifest = manifest,
        localDestinations = localDestinations,
    )
}

private fun ProcessorRound.reportHintConflicts(
    hints: List<ModuleHint>,
    id: String,
    type: ClassName,
    node: KSNode?,
) {
    // Las pistas excluidas siguen en el classpath y también pueden chocar con otras clases generadas.
    hints.groupBy { it.id }.filterValues { it.size > 1 }.forEach { (duplicateId, matches) ->
        val types = matches.joinToString { it.type.canonicalName }
        logger.error(
            message = "Varias pistas tienen el mismo id '$duplicateId': $types",
            symbol = node,
        )
    }
    hints.groupBy { it.type }.filterValues { it.size > 1 }.forEach { (duplicateType, matches) ->
        val ids = matches.joinToString { it.id }
        logger.error(
            message = "Varias pistas tienen el mismo nombre de clase ${duplicateType.canonicalName}: $ids",
            symbol = node,
        )
    }
    hints.filter { it.id == id || it.type == type || id in it.includes }.forEach {
        val hint = "'${it.id}' (${it.type.canonicalName})"
        logger.error(
            message = "kore.moduleId '$id' entra en conflicto con la pista de $hint",
            symbol = node,
        )
    }
}

private fun ProcessorRound.discover(
    hints: List<ModuleHint>,
    node: KSNode?,
): List<ModuleHint> {
    val excluded = options["kore.exclude"]
        .orEmpty()
        .split(',')
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toSet()
    val known = hints.flatMap { listOf(element = it.id) + it.includes }.toSet()
    val included = hints.filterNot { it.id in excluded }
    excluded.sorted().forEach { id ->
        val includers = included.filter { id in it.includes }
        if (id !in known) {
            logger.error(
                message = "kore.exclude lista $id, pero no se encontró su pista",
                symbol = node,
            )
        } else if (includers.isNotEmpty()) {
            logger.error(
                message = "kore.exclude no puede quitar $id mientras se incluya ${includers.joinToString { it.id }}: " +
                    "cada una de esas pistas incluye $id",
                symbol = node,
            )
        }
    }
    return included
}

/** El manifiesto de una feature que lista la app, o null (y el error) si no se puede leer. */
private fun ProcessorRound.featureManifest(
    resolver: Resolver,
    module: ClassName,
    entryPoint: ResolvedEntryPoint,
): KoreManifestSpec? = when (
    val lookup = ManifestResolver.resolve(
        resolver = resolver,
        module = module,
    )
) {
    is ManifestLookup.Found -> lookup.manifest
    ManifestLookup.Missing -> {
        logger.error(
            message = "@Kore lista ${module.canonicalName}, pero no se encuentra su manifiesto " +
                "(${KoreManifestSpec.manifestClassOf(module = module).canonicalName}): su módulo Gradle tiene que " +
                "ser una dependencia de la app y correr el procesador de Kore",
            symbol = entryPoint.declaration,
        )
        null
    }
    ManifestLookup.HttpClientUnreadable -> {
        logger.error(
            message = "${module.canonicalName} usa kore-networking: la app también tiene que depender de " +
                "kore-networking para validar sus clientes HTTP",
            symbol = entryPoint.declaration,
        )
        null
    }
}
