package com.gucodero.kore.compiler

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessor
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFile
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.gucodero.kore.compiler.generator.DispatchGenerator
import com.gucodero.kore.compiler.generator.KoinModuleGenerator
import com.gucodero.kore.compiler.generator.ManifestGenerator
import com.gucodero.kore.compiler.model.EntryPointSpec
import com.gucodero.kore.compiler.model.KoreManifestSpec
import com.gucodero.kore.compiler.resolver.EntryPointResolver
import com.gucodero.kore.compiler.resolver.ManifestResolver
import com.gucodero.kore.compiler.resolver.TrackingLogger
import com.gucodero.kore.compiler.resolver.ViewModelResolver
import com.gucodero.kore.compiler.resolver.findAnnotation
import com.squareup.kotlinpoet.ksp.writeTo

/**
 * El procesador de Kore. En cada módulo Gradle:
 *
 * 1. Busca su punto de entrada: `@Kore` (la app) o `@KoreModule` (una feature).
 * 2. Valida cada `@KoreModel` y sus `@Action`, y genera la función que despacha sus intents
 *    (`dispatch<ViewModel>Intent`).
 * 3. Genera el módulo de Koin con un `viewModel { }` por cada `@KoreModel`: `<Entrada>.koinModule` en una feature y
 *    `<Entrada>.koinModules` en la app, con el de cada `@KoreModule` que lista.
 * 4. En una feature genera su manifiesto (`<Entrada>Manifest`); en la app comprueba que cada `@KoreModule` listado
 *    tenga el suyo, es decir, que su módulo Gradle sea una dependencia y corra Kore.
 *
 * Si algo no valida no genera nada: los errores ya dicen qué arreglar, y código a medias solo sumaría errores de
 * compilación confusos. Corre una sola vez: el código generado no lleva anotaciones de Kore, así que las rondas
 * siguientes no tienen nada nuevo.
 */
internal class KoreProcessor(
    private val codeGenerator: CodeGenerator,
    logger: KSPLogger,
) : SymbolProcessor {

    private val logger = TrackingLogger(logger)
    private var processed = false

    override fun process(resolver: Resolver): List<KSAnnotated> {
        if (processed) return emptyList()
        processed = true

        val viewModelDeclarations = resolver.getSymbolsWithAnnotation(KoreNames.KORE_MODEL).toList()
        val actionFunctions = resolver.getSymbolsWithAnnotation(KoreNames.ACTION).filterIsInstance<KSFunctionDeclaration>().toList()
        reportOrphanActions(actionFunctions)

        val entryPoint = EntryPointResolver.resolve(resolver, logger)
        if (entryPoint == null) {
            if (!logger.hasErrors) {
                viewModelDeclarations.forEach {
                    logger.error(
                        "Este módulo Gradle usa Kore pero no tiene punto de entrada: agrega una clase con @Kore (la app) o @KoreModule (una feature)",
                        it,
                    )
                }
            }
            return emptyList()
        }

        val viewModels = viewModelDeclarations.mapNotNull { declaration ->
            if (declaration !is KSClassDeclaration) {
                logger.error("@KoreModel va sobre una clase", declaration)
                null
            } else {
                ViewModelResolver.resolve(declaration, logger)
            }
        }

        val manifest = when (val spec = entryPoint.spec) {
            is EntryPointSpec.App -> {
                spec.subModules.forEach { module ->
                    if (ManifestResolver.resolve(resolver, module) == null) {
                        logger.error(
                            "@Kore lista ${module.canonicalName}, pero no se encuentra su manifiesto " +
                                "(${KoreManifestSpec.manifestClassOf(module).canonicalName}): su módulo Gradle tiene que " +
                                "ser una dependencia de la app y correr el procesador de Kore",
                            entryPoint.declaration,
                        )
                    }
                }
                null
            }
            is EntryPointSpec.Feature -> KoreManifestSpec(module = spec.entry)
        }

        if (logger.hasErrors) return emptyList()

        viewModels.forEach { resolved ->
            DispatchGenerator.generate(resolved.spec)
                .writeTo(codeGenerator, Dependencies(aggregating = false, *resolved.files.distinct().toTypedArray()))
        }

        val sources: List<KSFile> = (listOfNotNull(entryPoint.declaration.containingFile) + viewModels.flatMap { it.files }).distinct()
        KoinModuleGenerator.generate(entryPoint = entryPoint.spec, viewModels = viewModels.map { it.spec })
            .writeTo(codeGenerator, Dependencies(aggregating = true, *sources.toTypedArray()))
        manifest?.let {
            ManifestGenerator.generate(it)
                .writeTo(codeGenerator, Dependencies(aggregating = false, *listOfNotNull(entryPoint.declaration.containingFile).toTypedArray()))
        }

        return emptyList()
    }

    /** Una `@Action` fuera de un `@KoreModel` no la llamaría nadie. */
    private fun reportOrphanActions(functions: List<KSFunctionDeclaration>) {
        functions.forEach { function ->
            val owner = function.parentDeclaration as? KSClassDeclaration
            if (owner?.findAnnotation(KoreNames.KORE_MODEL) == null) {
                logger.error(
                    "La @Action ${function.simpleName.asString()} no está en una clase con @KoreModel: nadie la llamaría",
                    function,
                )
            }
        }
    }
}
