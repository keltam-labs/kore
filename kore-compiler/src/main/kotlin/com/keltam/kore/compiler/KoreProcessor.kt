package com.keltam.kore.compiler

import com.google.devtools.ksp.buildApiFeatures
import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessor
import com.google.devtools.ksp.symbol.KSAnnotated
import com.keltam.kore.compiler.resolver.DesignCheck
import com.keltam.kore.compiler.resolver.EntryPointResolver
import com.keltam.kore.compiler.resolver.KoreSpecResolver
import com.keltam.kore.compiler.resolver.ThemeCheck
import com.keltam.kore.compiler.resolver.TrackingLogger

/** Valida los registros locales y las dependencias, y genera el despacho, el módulo de Koin y sus exportaciones. */
internal class KoreProcessor(
    private val codeGenerator: CodeGenerator,
    logger: KSPLogger,
    private val options: Map<String, String>,
) : SymbolProcessor {
    private val logger = TrackingLogger(delegate = logger)
    private var processed = false

    override val apiFeatures = buildApiFeatures { enableContextParameters = true }

    override fun process(resolver: Resolver): List<KSAnnotated> {
        if (processed) {
            return emptyList()
        }
        processed = true

        val designOnly = options["kore.designOnly"] == "true"
        val entryPoint = if (designOnly) {
            null
        } else {
            EntryPointResolver.resolve(
                resolver = resolver,
                logger = logger,
            )
        }
        val entryPointInvalid = logger.hasErrors
        ThemeCheck.validate(
            resolver = resolver,
            logger = logger,
        )
        DesignCheck.validate(
            resolver = resolver,
            logger = logger,
            options = options,
        )
        if (designOnly) {
            return emptyList()
        }

        val round = ProcessorRound(
            resolver = resolver,
            logger = logger,
            options = options,
        )
        val local = round.resolveLocalDeclarations()
        val config = round.resolveProcessorOptions(
            entryPoint = entryPoint,
            entryPointInvalid = entryPointInvalid,
            local = local,
        )
        val id = config.id
        if (logger.hasErrors || id == null) {
            return emptyList()
        }

        val dependencies =
            round.resolveModuleDependencies(
                id = id,
                config = config,
                local = local,
            ) ?: return emptyList()
        if (logger.hasErrors) {
            return emptyList()
        }

        val graph =
            round.validateModuleGraph(
                id = id,
                config = config,
                local = local,
                dependencies = dependencies,
            )
                ?: return emptyList()
        val payloads = local.viewModels.associateWith {
            KoreSpecResolver.payloads(
                model = it,
                constraints = config.constraints,
            )
        }
        if (logger.hasErrors) {
            return emptyList()
        }

        round.generateFiles(
            codeGenerator = codeGenerator,
            config = config,
            declarations = local,
            modules = dependencies,
            graph = graph,
            payloads = payloads,
        )
        return emptyList()
    }
}

/** Servicios de KSP compartidos por las etapas de una ronda. */
internal class ProcessorRound(
    val resolver: Resolver,
    val logger: TrackingLogger,
    val options: Map<String, String>,
)
