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
import com.google.devtools.ksp.symbol.KSNode
import com.gucodero.kore.compiler.generator.DispatchGenerator
import com.gucodero.kore.compiler.generator.KoinModuleGenerator
import com.gucodero.kore.compiler.generator.ManifestGenerator
import com.gucodero.kore.compiler.model.EntryPointSpec
import com.gucodero.kore.compiler.model.KoreManifestSpec
import com.gucodero.kore.compiler.model.KtorfitManifestSpec
import com.gucodero.kore.compiler.model.KtorfitWiring
import com.gucodero.kore.compiler.model.ProvidedInstance
import com.gucodero.kore.compiler.resolver.EntryPointResolver
import com.gucodero.kore.compiler.resolver.KtorfitResolver
import com.gucodero.kore.compiler.resolver.ManifestLookup
import com.gucodero.kore.compiler.resolver.ManifestResolver
import com.gucodero.kore.compiler.resolver.ResolvedApi
import com.gucodero.kore.compiler.resolver.ResolvedEntryPoint
import com.gucodero.kore.compiler.resolver.ResolvedKtorfitInstance
import com.gucodero.kore.compiler.resolver.TrackingLogger
import com.gucodero.kore.compiler.resolver.ViewModelResolver
import com.gucodero.kore.compiler.resolver.findAnnotation
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.ksp.writeTo

/**
 * El procesador de Kore. En cada módulo Gradle:
 *
 * 1. Busca su punto de entrada: `@Kore` (la app) o `@KoreModule` (una feature).
 * 2. Valida cada `@KoreModel` y sus `@Action`, y genera la función que despacha sus intents
 *    (`dispatch<ViewModel>Intent`).
 * 3. Valida las `@KtorfitInstance` y las `@Api` de `kore-ktorfit`, si el módulo las usa.
 * 4. Genera el módulo de Koin con las instancias de Ktorfit, las `@Api` y un `viewModel { }` por cada `@KoreModel`:
 *    `<Entrada>.koinModule` en una feature y `<Entrada>.koinModules` en la app, con el de cada `@KoreModule` que lista.
 * 5. En una feature genera su manifiesto (`<Entrada>Manifest`), con sus instancias de Ktorfit si las usa. En la app
 *    comprueba que cada `@KoreModule` listado tenga el suyo, es decir, que su módulo Gradle sea una dependencia y corra
 *    Kore, y valida las instancias de Ktorfit de todos juntos.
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
                (viewModelDeclarations + KtorfitResolver.annotatedSymbols(resolver)).forEach {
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
        val instances = KtorfitResolver.instances(resolver, logger)
        val apis = KtorfitResolver.apis(resolver, logger)
        val provided = instances.map { ProvidedInstance(it.spec.name, it.spec.function.canonicalName) }

        val manifest = when (val spec = entryPoint.spec) {
            is EntryPointSpec.App -> {
                val manifests = spec.subModules.mapNotNull { module -> featureManifest(resolver, module, entryPoint) }
                if (!logger.hasErrors) {
                    report(KtorfitWiring.checkApp(provided, apis.map { it.spec }, manifests), entryPoint, instances, apis)
                }
                null
            }
            is EntryPointSpec.Feature -> {
                report(KtorfitWiring.checkFeature(provided), entryPoint, instances, apis)
                val ktorfit = if (instances.isEmpty() && apis.isEmpty()) {
                    null
                } else {
                    KtorfitManifestSpec(
                        provided = instances.map { it.spec.name },
                        required = KtorfitWiring.requirementsOf(provided, apis.map { it.spec }),
                    )
                }
                KoreManifestSpec(module = spec.entry, ktorfit = ktorfit)
            }
        }

        if (logger.hasErrors) return emptyList()

        viewModels.forEach { resolved ->
            DispatchGenerator.generate(resolved.spec)
                .writeTo(codeGenerator, Dependencies(aggregating = false, *resolved.files.distinct().toTypedArray()))
        }

        val sources: List<KSFile> = (
            listOfNotNull(entryPoint.declaration.containingFile) +
                viewModels.flatMap { it.files } +
                instances.mapNotNull { it.declaration.containingFile } +
                apis.mapNotNull { it.declaration.containingFile }
            ).distinct()
        KoinModuleGenerator.generate(
            entryPoint = entryPoint.spec,
            viewModels = viewModels.map { it.spec },
            ktorfitInstances = instances.map { it.spec },
            apis = apis.map { it.spec },
        ).writeTo(codeGenerator, Dependencies(aggregating = true, *sources.toTypedArray()))
        manifest?.let {
            val manifestSources = listOfNotNull(entryPoint.declaration.containingFile) +
                instances.mapNotNull { it.declaration.containingFile } +
                apis.mapNotNull { it.declaration.containingFile }
            ManifestGenerator.generate(it)
                .writeTo(codeGenerator, Dependencies(aggregating = true, *manifestSources.distinct().toTypedArray()))
        }

        return emptyList()
    }

    /** El manifiesto de una feature que lista la app, o null (y el error) si no se puede leer. */
    private fun featureManifest(resolver: Resolver, module: ClassName, entryPoint: ResolvedEntryPoint): KoreManifestSpec? =
        when (val lookup = ManifestResolver.resolve(resolver, module)) {
            is ManifestLookup.Found -> lookup.manifest
            ManifestLookup.Missing -> {
                logger.error(
                    "@Kore lista ${module.canonicalName}, pero no se encuentra su manifiesto " +
                        "(${KoreManifestSpec.manifestClassOf(module).canonicalName}): su módulo Gradle tiene que " +
                        "ser una dependencia de la app y correr el procesador de Kore",
                    entryPoint.declaration,
                )
                null
            }
            ManifestLookup.KtorfitUnreadable -> {
                logger.error(
                    "${module.canonicalName} usa kore-ktorfit: la app también tiene que depender de kore-ktorfit para " +
                        "validar sus instancias de Ktorfit",
                    entryPoint.declaration,
                )
                null
            }
        }

    /**
     * Reporta los problemas de Ktorfit sobre el símbolo que los causa: la `@KtorfitInstance` o la `@Api` de este módulo,
     * o el punto de entrada si vienen de una feature.
     */
    private fun report(
        problems: List<KtorfitWiring.Problem>,
        entryPoint: ResolvedEntryPoint,
        instances: List<ResolvedKtorfitInstance>,
        apis: List<ResolvedApi>,
    ) {
        problems.forEach { problem ->
            when (problem) {
                is KtorfitWiring.Problem.DuplicateName -> {
                    val message = "La instancia de Ktorfit \"${problem.name}\" se declara más de una vez: ${problem.origins.joinToString()}"
                    nodesOf(problem.origins, instances, entryPoint).forEach { logger.error(message, it) }
                }
                is KtorfitWiring.Problem.MultipleDefaults -> {
                    val message = "Hay ${problem.origins.size} instancias de Ktorfit por defecto (@KtorfitInstance sin name), " +
                        "y solo puede haber una: ${problem.origins.joinToString()}"
                    nodesOf(problem.origins, instances, entryPoint).forEach { logger.error(message, it) }
                }
                is KtorfitWiring.Problem.MissingInstance -> {
                    val requirement = problem.requirement
                    val instance = requirement.name?.let { "la instancia de Ktorfit \"$it\"" } ?: "la instancia de Ktorfit por defecto"
                    val from = problem.module?.let { " (de ${it.canonicalName})" }.orEmpty()
                    val message = "@Api ${requirement.api}$from pide $instance, pero ni la app ni sus features la declaran " +
                        "con @KtorfitInstance"
                    val node = if (problem.module == null) {
                        apis.firstOrNull { it.spec.api.canonicalName == requirement.api }?.declaration
                    } else {
                        null
                    }
                    logger.error(message, node ?: entryPoint.declaration)
                }
            }
        }
    }

    /** Las `@KtorfitInstance` de este módulo entre [origins]; si todas son de features, el punto de entrada. */
    private fun nodesOf(origins: List<String>, instances: List<ResolvedKtorfitInstance>, entryPoint: ResolvedEntryPoint): List<KSNode> =
        instances.filter { it.spec.function.canonicalName in origins }.map { it.declaration }
            .ifEmpty { listOf(entryPoint.declaration) }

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
