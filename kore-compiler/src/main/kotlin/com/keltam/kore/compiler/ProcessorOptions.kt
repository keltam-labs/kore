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

/** Validates the entry point and resolves screens using the module's available capabilities. */
internal fun ProcessorRound.resolveProcessorOptions(
    entryPoint: ResolvedEntryPoint?,
    entryPointInvalid: Boolean,
    local: LocalDeclarations,
): ProcessorOptions {
    val entry = entryPoint?.spec
    val koreDeclaration = local.koreDeclaration
    val startOption = options["kore.start"]
    if (startOption != null && startOption != "true" && startOption != "false") {
        logger.error(
            message = "kore.start only accepts true or false",
            symbol = entryPoint?.declaration,
        )
    }
    val appOption = options["kore.app"]
    if (appOption != null && appOption != "true" && appOption != "false") {
        logger.error(
            message = "kore.app only accepts true or false",
            symbol = entryPoint?.declaration,
        )
    }
    if (appOption == "false" && entry is EntryPointSpec.App) {
        logger.error(
            message = "kore.app=false does not allow an @Kore entry point",
            symbol = entryPoint.declaration,
        )
    }
    val isApp = entry is EntryPointSpec.App || appOption == "true"
    if (isApp && entry is EntryPointSpec.Feature) {
        logger.error(
            message = "kore.app=true does not allow an @KoreModule entry point",
            symbol = entryPoint.declaration,
        )
    }
    val appPackage = options["kore.package"]?.takeIf { it.isNotBlank() }
    if (!entryPointInvalid && isApp && entry == null && appPackage == null) {
        logger.error(
            message = "An app without @Kore needs kore.package to generate koreModules",
            symbol = null,
        )
    }
    val id = options["kore.moduleId"] ?: entry?.entry?.canonicalName ?: appPackage?.takeIf { isApp }
    if (id == null && !entryPointInvalid && !isApp && koreDeclaration != null) {
        logger.error(
            message = "This Gradle module uses Kore but has no entry point. Pass kore.moduleId " +
                "(the com.keltam.kore plugin does this) or declare @KoreModule",
            symbol = koreDeclaration,
        )
    } else if (id?.isBlank() == true) {
        logger.error(
            message = "kore.moduleId cannot be empty",
            symbol = entryPoint?.declaration,
        )
    }

    val explicitApp = (entry as? EntryPointSpec.App)?.takeIf { it.subModules.isNotEmpty() }
    if (explicitApp != null) {
        logger.warn(
            message = "[Kore] modules and @KoreModule are deprecated. Remove them to discover feature modules",
            symbol = entryPoint.declaration,
        )
    } else if (entry is EntryPointSpec.Feature) {
        logger.warn(
            message = "[Kore] @KoreModule is deprecated. If you use kore.moduleId, just remove the annotation",
            symbol = entryPoint.declaration,
        )
    }

    val httpClients = local.httpClients
    val screenDeclarations = local.screenDeclarations
    val navigationBindings = local.navigationBindings
    val providedHttp = httpClients.map {
        ProvidedInstance(
            name = it.spec.name,
            origin = it.spec.function.canonicalName,
        )
    }
    val node = entryPoint?.declaration
    if (!isApp) {
        reportHttpClientDuplicates(
            provided = providedHttp,
            entryPoint = node,
            instances = httpClients,
        )
    }
    val constraints = IntentConstraints(
        logger = logger,
        resolver = resolver,
    ).also { it.validateLocal(resolver = resolver) }
    val navigationAvailable = resolver.getClassDeclarationByName(
        name = resolver.getKSNameFromString(name = DestinationGenerator.registry.canonicalName),
    ) != null
    if (!navigationAvailable && screenDeclarations.isNotEmpty()) {
        logger.warn(
            message = "[Kore] Missing kore-navigation. @KoreScreen appears in the spec without generated destinations.",
            symbol = screenDeclarations.first(),
        )
    }
    if (!navigationAvailable && navigationBindings.isNotEmpty()) {
        logger.error(
            message = "Generating the shell, transition and guard registry requires kore-navigation",
            symbol = navigationBindings.first().implementation,
        )
    }
    val driverAvailable = resolver.getClassDeclarationByName(
        name = resolver.getKSNameFromString(name = KoreNames.KORE_DRIVER.canonicalName),
    ) != null
    val screens = screenDeclarations.mapNotNull {
        ScreenResolver.resolve(
            symbol = it,
            resolver = resolver,
            constraints = constraints,
            logger = logger,
        )
    }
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
