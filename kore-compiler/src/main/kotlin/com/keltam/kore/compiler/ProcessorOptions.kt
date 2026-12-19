package com.keltam.kore.compiler

import com.keltam.kore.compiler.generator.DestinationGenerator
import com.keltam.kore.compiler.model.EntryPointSpec
import com.keltam.kore.compiler.model.ProvidedInstance
import com.keltam.kore.compiler.resolver.IntentConstraints
import com.keltam.kore.compiler.resolver.ResolvedEntryPoint
import com.keltam.kore.compiler.resolver.ResolvedScreen
import com.keltam.kore.compiler.resolver.ScreenResolver

internal class ProcessorOptions(
    val entryPoint: ResolvedEntryPoint?,
    val id: String?,
    val isApp: Boolean,
    val explicitApp: EntryPointSpec.App?,
    val appPackage: String?,
    val appOption: String?,
    val startOption: String?,
    val providedHttp: List<ProvidedInstance>,
    val constraints: IntentConstraints,
    val navigationAvailable: Boolean,
    val driverAvailable: Boolean,
    val screens: List<ResolvedScreen>,
)

/** Valida el punto de entrada y resuelve las pantallas con las capacidades disponibles en el módulo. */
internal fun ProcessorRound.resolveProcessorOptions(
    entryPoint: ResolvedEntryPoint?,
    entryPointInvalid: Boolean,
    local: LocalDeclarations,
): ProcessorOptions {
    val entry = entryPoint?.spec
    val koreDeclaration = local.koreDeclaration
    val startOption = options["kore.start"]
    if (startOption != null && startOption != "true" && startOption != "false") {
        logger.error("kore.start solo acepta true o false", entryPoint?.declaration)
    }
    val appOption = options["kore.app"]
    if (appOption != null && appOption != "true" && appOption != "false") {
        logger.error("kore.app solo acepta true o false", entryPoint?.declaration)
    }
    if (appOption == "false" && entry is EntryPointSpec.App) {
        logger.error("kore.app=false no admite un punto de entrada @Kore", entryPoint.declaration)
    }
    val isApp = entry is EntryPointSpec.App || appOption == "true"
    if (isApp && entry is EntryPointSpec.Feature) {
        logger.error("kore.app=true no admite un punto de entrada @KoreModule", entryPoint.declaration)
    }
    val appPackage = options["kore.package"]?.takeIf { it.isNotBlank() }
    if (!entryPointInvalid && isApp && entry == null && appPackage == null) {
        logger.error("Una app sin @Kore necesita kore.package para generar koreModules", null)
    }
    val id = options["kore.moduleId"] ?: entry?.entry?.canonicalName ?: appPackage?.takeIf { isApp }
    if (id == null && !entryPointInvalid && !isApp && koreDeclaration != null) {
        logger.error(
            "Este módulo Gradle usa Kore pero no tiene punto de entrada: pasa kore.moduleId " +
                "(lo hace el plugin com.keltam.kore) o declara @KoreModule",
            koreDeclaration,
        )
    } else if (id?.isBlank() == true) {
        logger.error("kore.moduleId no puede estar vacío", entryPoint?.declaration)
    }

    val explicitApp = (entry as? EntryPointSpec.App)?.takeIf { it.subModules.isNotEmpty() }
    if (explicitApp != null) {
        logger.warn(
            "[Kore] modules y @KoreModule están obsoletos: quítalos para descubrir las features",
            entryPoint.declaration,
        )
    } else if (entry is EntryPointSpec.Feature) {
        logger.warn("[Kore] @KoreModule está obsoleto: con kore.moduleId basta con quitarlo", entryPoint.declaration)
    }

    val httpClients = local.httpClients
    val screenDeclarations = local.screenDeclarations
    val navigationBindings = local.navigationBindings
    val providedHttp = httpClients.map { ProvidedInstance(it.spec.name, it.spec.function.canonicalName) }
    val node = entryPoint?.declaration
    if (!isApp) {
        reportHttpClientDuplicates(providedHttp, node, httpClients)
    }
    val constraints = IntentConstraints(logger, resolver).also { it.validateLocal(resolver) }
    val navigationAvailable = resolver.getClassDeclarationByName(
        resolver.getKSNameFromString(DestinationGenerator.registry.canonicalName),
    ) != null
    if (!navigationAvailable && screenDeclarations.isNotEmpty()) {
        logger.warn(
            "[Kore] Falta kore-navigation: @KoreScreen se publica en el spec sin generar destinos.",
            screenDeclarations.first(),
        )
    }
    if (!navigationAvailable && navigationBindings.isNotEmpty()) {
        logger.error(
            "Falta kore-navigation para generar el registro de Shells, transiciones y guards",
            navigationBindings.first().implementation,
        )
    }
    val driverAvailable = resolver.getClassDeclarationByName(
        resolver.getKSNameFromString(KoreNames.KORE_DRIVER.canonicalName),
    ) != null
    val screens = screenDeclarations.mapNotNull { ScreenResolver.resolve(it, resolver, constraints, logger) }
    return ProcessorOptions(
        entryPoint = entryPoint,
        id = id,
        isApp = isApp,
        explicitApp = explicitApp,
        appPackage = appPackage,
        appOption = appOption,
        startOption = startOption,
        providedHttp = providedHttp,
        constraints = constraints,
        navigationAvailable = navigationAvailable,
        driverAvailable = driverAvailable,
        screens = screens,
    )
}
