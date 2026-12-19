package com.keltam.kore.compiler

import com.google.devtools.ksp.buildApiFeatures
import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessor
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.Visibility
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSFile
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSNode
import com.keltam.kore.compiler.generator.DestinationGenerator
import com.keltam.kore.compiler.generator.DispatchGenerator
import com.keltam.kore.compiler.generator.KoinModuleGenerator
import com.keltam.kore.compiler.generator.KoreSpecGenerator
import com.keltam.kore.compiler.generator.ManifestGenerator
import com.keltam.kore.compiler.generator.QueuedRepositoryGenerator
import com.keltam.kore.compiler.generator.RemoteDataSourceGenerator
import com.keltam.kore.compiler.model.DestinationHint
import com.keltam.kore.compiler.model.EntryPointSpec
import com.keltam.kore.compiler.model.KoreManifestSpec
import com.keltam.kore.compiler.model.ModuleHint
import com.keltam.kore.compiler.model.ProvidedInstance
import com.keltam.kore.compiler.model.RemoteClientRequirement
import com.keltam.kore.compiler.resolver.DataSourceResolver
import com.keltam.kore.compiler.model.duplicateInstances
import com.keltam.kore.compiler.resolver.ClientInstanceResolver
import com.keltam.kore.compiler.resolver.DesignCheck
import com.keltam.kore.compiler.resolver.DefinitionResolver
import com.keltam.kore.compiler.resolver.DtoMapperResolver
import com.keltam.kore.compiler.resolver.EntryPointResolver
import com.keltam.kore.compiler.resolver.IntentConstraints
import com.keltam.kore.compiler.resolver.KoreSpecResolver
import com.keltam.kore.compiler.resolver.ManifestLookup
import com.keltam.kore.compiler.resolver.ManifestResolver
import com.keltam.kore.compiler.resolver.ModuleHintResolver
import com.keltam.kore.compiler.resolver.NavigationBindings
import com.keltam.kore.compiler.resolver.RegistrationKey
import com.keltam.kore.compiler.resolver.RemoteDataSourceResolver
import com.keltam.kore.compiler.resolver.ResolvedDefinition
import com.keltam.kore.compiler.resolver.RepositoryResolver
import com.keltam.kore.compiler.resolver.RepositoryQueueResolver
import com.keltam.kore.compiler.resolver.ResolvedClientInstance
import com.keltam.kore.compiler.resolver.ResolvedEntryPoint
import com.keltam.kore.compiler.resolver.ScreenResolver
import com.keltam.kore.compiler.resolver.TrackingLogger
import com.keltam.kore.compiler.resolver.UseCaseResolver
import com.keltam.kore.compiler.resolver.ViewModelResolver
import com.keltam.kore.compiler.resolver.argument
import com.keltam.kore.compiler.resolver.expandedDeclaration
import com.keltam.kore.compiler.resolver.findAnnotation
import com.keltam.kore.compiler.resolver.hasKoinViewModel
import com.keltam.kore.compiler.resolver.preferActualDeclarations
import com.keltam.kore.compiler.resolver.registrationAnnotations
import com.keltam.kore.compiler.resolver.reportRegistrationConflicts
import com.keltam.kore.compiler.resolver.reportRegistrationDuplicates
import com.keltam.kore.compiler.resolver.sourceClasses
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.ksp.writeTo

/** Valida los registros locales y las dependencias, y genera el despacho, el módulo de Koin y sus exportaciones. */
internal class KoreProcessor(
    private val codeGenerator: CodeGenerator,
    logger: KSPLogger,
    private val options: Map<String, String>,
) : SymbolProcessor {

    private val logger = TrackingLogger(logger)
    private var processed = false

    override val apiFeatures = buildApiFeatures { enableContextParameters = true }

    override fun process(resolver: Resolver): List<KSAnnotated> {
        if (processed) return emptyList()
        processed = true

        if (options["kore.designOnly"] == "true") {
            DesignCheck.validate(resolver, logger, options)
            return emptyList()
        }

        val entryPoint = EntryPointResolver.resolve(resolver, logger)
        val entryPointInvalid = logger.hasErrors
        DesignCheck.validate(resolver, logger, options)
        val entry = entryPoint?.spec
        val viewModelDeclarations = resolver.getSymbolsWithAnnotation(KoreNames.KORE_MODEL).toList()
        val screenDeclarations = resolver.getSymbolsWithAnnotation(ScreenResolver.ANNOTATION).toList().preferActualDeclarations()
        val useCaseDeclarations = resolver.getSymbolsWithAnnotation(KoreNames.USE_CASE).filterIsInstance<KSClassDeclaration>().toList()
        val repositoryDeclarations = resolver.getSymbolsWithAnnotation(KoreNames.REPOSITORY).filterIsInstance<KSClassDeclaration>().toList()
        val definitionDeclarations = (resolver.getSymbolsWithAnnotation(KoreNames.SINGLE) +
            resolver.getSymbolsWithAnnotation(KoreNames.FACTORY)).filterIsInstance<KSDeclaration>().toList()

        val navigationBindings = NavigationBindings.resolve(resolver, logger)
        val localClasses = resolver.sourceClasses().toList()
        val dataSources = localClasses.mapNotNull { declaration ->
            DataSourceResolver.validateAnnotation(declaration, logger)
            val annotations = DataSourceResolver.annotationsOf(declaration)
            if (annotations.isEmpty()) null else declaration to annotations
        }.toMap()

        val annotated = (viewModelDeclarations +
            resolver.getSymbolsWithAnnotation(KoreNames.HTTP_CLIENT_INSTANCE).toList() +
            useCaseDeclarations + repositoryDeclarations + definitionDeclarations + dataSources.keys +
            navigationBindings.filter { it.guard != null }.map { it.implementation }).preferActualDeclarations()
        val selected = annotated.toSet()
        annotated.filterIsInstance<KSDeclaration>().forEach { declaration ->
            declaration.reportRegistrationConflicts(declaration.registrationAnnotations(), logger)
        }

        val actionFunctions = resolver.getSymbolsWithAnnotation(KoreNames.ACTION).filterIsInstance<KSFunctionDeclaration>().toList().preferActualDeclarations()
        reportOrphanActions(actionFunctions)

        val useCases = useCaseDeclarations.filter { it in selected }.mapNotNull { UseCaseResolver.resolve(it, logger) }
        val queues = RepositoryQueueResolver(resolver, logger).also { it.validatePlacement() }
        val repositories = repositoryDeclarations.distinct().filter { it in selected }
            .mapNotNull { RepositoryResolver.resolve(it, queues, logger) }
        val (remoteContracts, classSources) = dataSources.filterKeys { it in selected }.entries.partition { (declaration, _) ->
            declaration.classKind == ClassKind.INTERFACE && declaration.findAnnotation(KoreNames.REMOTE_DS) != null
        }
        val remoteResolver = RemoteDataSourceResolver(resolver, logger, DtoMapperResolver.resolve(resolver, logger))
        val remoteSources = remoteContracts.mapNotNull { (declaration, annotations) ->
            if (annotations.size > 1) {
                DataSourceResolver.reportMultiple(declaration, annotations, logger)
                null
            } else {
                val client = declaration.findAnnotation(KoreNames.REMOTE_DS)?.argument("client") as? String
                remoteResolver.resolve(declaration, client.orEmpty())
            }
        }
        val sourcesOfData = classSources.mapNotNull { (declaration, annotations) ->
            DataSourceResolver.resolve(declaration, annotations, logger)
        } + remoteSources.map { ResolvedDefinition(it.spec.definition(), it.declaration, setOf(it.spec.contract.canonicalName)) }
        val definitions = definitionDeclarations.distinct().filter { it in selected }.flatMap { declaration ->
            listOfNotNull(declaration.findAnnotation(KoreNames.SINGLE), declaration.findAnnotation(KoreNames.FACTORY))
                .mapNotNull { DefinitionResolver.resolve(declaration, it, resolver, logger) }
        }

        val viewModels = viewModelDeclarations.distinct().filter { it in selected }.mapNotNull { declaration ->
            if (declaration !is KSClassDeclaration) {
                logger.error("@KoreModel va sobre una clase", declaration)
                null
            } else if (declaration.hasKoinViewModel()) {
                ViewModelResolver.reportKoinViewModel(declaration, logger)
                null
            } else {
                ViewModelResolver.resolve(declaration, resolver, logger)
            }
        }
        viewModels.groupBy { it.spec.viewModel.packageName to it.spec.dispatchFileName }
            .filterValues { it.size > 1 }.forEach { (_, models) ->
                val names = models.map { it.spec.viewModel.canonicalName }.sorted().joinToString()
                val first = models.first()
                logger.error("Los @KoreModel $names generan el mismo archivo ${first.spec.dispatchFileName}.kt", first.declaration)
            }
        val httpClients = ClientInstanceResolver.resolve(
            annotated, resolver, logger,
        )
        val registrations = (definitions + sourcesOfData + repositories + useCases).flatMap { definition ->
            definition.registeredTypes.map { RegistrationKey(it, definition.spec.name) to definition.declaration }
        } +
            viewModels.map { RegistrationKey(it.spec.viewModel.canonicalName) to it.declaration } +
            navigationBindings.mapNotNull { binding ->
                binding.guard?.let { RegistrationKey(it.creation.qualifiedName) to binding.implementation }
            }
        val httpRegistrations = httpClients.map {
            RegistrationKey(KoreNames.HTTP_CLIENT.canonicalName, it.spec.name) to it.declaration
        }
        reportRegistrationDuplicates(registrations, httpRegistrations, logger)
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
        val koreDeclaration = annotated.firstOrNull() ?: actionFunctions.firstOrNull()
            ?: screenDeclarations.firstOrNull() ?: navigationBindings.firstOrNull()?.implementation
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
            logger.warn("[Kore] modules y @KoreModule están obsoletos: quítalos para descubrir las features", entryPoint.declaration)
        } else if (entry is EntryPointSpec.Feature) {
            logger.warn("[Kore] @KoreModule está obsoleto: con kore.moduleId basta con quitarlo", entryPoint.declaration)
        }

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
            logger.warn("[Kore] Falta kore-navigation: @KoreScreen se publica en el spec sin generar destinos.", screenDeclarations.first())
        }
        if (!navigationAvailable && navigationBindings.isNotEmpty()) {
            logger.error("Falta kore-navigation para generar el registro de Shells, transiciones y guards", navigationBindings.first().implementation)
        }
        val driverAvailable = resolver.getClassDeclarationByName(
            resolver.getKSNameFromString(KoreNames.KORE_DRIVER.canonicalName),
        ) != null
        val screens = screenDeclarations.mapNotNull { ScreenResolver.resolve(it, resolver, constraints, logger) }
        if (logger.hasErrors || id == null) return emptyList()
        val localRemoteClients = remoteSources.map { source ->
            RemoteClientRequirement(source.spec.client, source.spec.contract.canonicalName, id)
        }
        val manifest = (entry as? EntryPointSpec.Feature)?.let { feature ->
            KoreManifestSpec(feature.entry, providedHttp.map { it.name }, localRemoteClients)
        }

        val localDestinations = screens.map {
            DestinationHint(id, it.route.qualifiedName!!.asString(), it.payload.serialName)
        }

        val type = ModuleHint.typeOf(id)
        val visibleHints = ModuleHintResolver.discover(resolver)
        reportHintConflicts(visibleHints, id, type, node)
        if (logger.hasErrors) return emptyList()

        val included = if (explicitApp == null) discover(visibleHints, node) else emptyList()
        val explicitHints = mutableListOf<ModuleHint>()
        val manifestHttpClients = mutableListOf<ProvidedInstance>()
        val manifestRemoteClients = mutableListOf<RemoteClientRequirement>()
        if (explicitApp != null) {
            val resolvedApp = requireNotNull(entryPoint)
            val hintsByEntry = visibleHints.groupBy { it.featureEntry }
            val manifests = explicitApp.subModules.mapNotNull { module ->
                val matching = hintsByEntry[module.canonicalName].orEmpty()
                when (matching.size) {
                    0 -> featureManifest(resolver, module, resolvedApp)
                    1 -> {
                        explicitHints += matching.single()
                        null
                    }
                    else -> {
                        val ids = matching.joinToString { it.id }
                        logger.error("@Kore lista ${module.canonicalName}, pero varias pistas lo declaran: $ids", node)
                        null
                    }
                }
            }
            if (!logger.hasErrors) {
                manifests.flatMapTo(manifestRemoteClients) { it.remoteClients }
                manifests.flatMapTo(manifestHttpClients) { manifest ->
                    manifest.httpClients.map { ProvidedInstance(it, manifest.module.canonicalName) }
                }
            }
        }

        if (logger.hasErrors) return emptyList()

        val dependenciesWithSpec = included + explicitHints
        val dependencyClients = (dependenciesWithSpec.flatMap { it.httpClients } + manifestHttpClients).distinct()
        val remoteClients = (localRemoteClients + dependenciesWithSpec.flatMap { it.remoteClients } + manifestRemoteClients).distinct()
        if (isApp) {
            val availableClients = providedHttp + dependencyClients
            reportHttpClientDuplicates(availableClients, node, httpClients)
            val names = availableClients.map { it.name }.toSet()
            val declarations = remoteSources.associate { it.spec.contract.canonicalName to it.declaration }
            remoteClients.filterNot { it.client in names }.forEach { requirement ->
                val client = requirement.client?.let { "con nombre \"$it\"" } ?: "por defecto"
                logger.error(
                    "@RemoteDS ${requirement.contract} pide el HttpClient $client (de ${requirement.module}), " +
                        "pero ni la app ni sus features lo declaran con @HttpClientInstance",
                    declarations[requirement.contract] ?: node,
                )
            }
        }
        if (logger.hasErrors) return emptyList()
        val destinations = localDestinations + dependenciesWithSpec.flatMap { it.destinations }.distinct()
        reportDestinationDuplicates(if (isApp) destinations else localDestinations, node)
        if (logger.hasErrors) return emptyList()

        val localBindings = navigationBindings.map { it.hint(id) }
        val allBindings = localBindings + dependenciesWithSpec.flatMap { it.navigationBindings }.distinct()
        val requiredKeys = (screens.flatMap { listOfNotNull(it.shell, it.transition) + it.guards }
            .map { it.qualifiedName!!.asString() } + dependenciesWithSpec.flatMap { it.requiredNavigationKeys }).distinct()
        NavigationBindings.validate(if (isApp) allBindings else localBindings, if (isApp) requiredKeys else emptyList(), logger, node)
        if (logger.hasErrors) return emptyList()

        val hasLocalDestinations = navigationAvailable && (screens.isNotEmpty() || navigationBindings.isNotEmpty())
        val localKeys = localClasses.preferActualDeclarations().filter(NavigationBindings::isKey)
        val bindingKeys = navigationBindings.map { it.key }
        val exportedKeys = localKeys.filter { declaration ->
            generateSequence<KSDeclaration>(declaration) { it.parentDeclaration }.all {
                it.getVisibility() == Visibility.PUBLIC
            }
        }.map { it.qualifiedName!!.asString() }
        val dependencyKeys = visibleHints.flatMap { it.navigationKeys }.distinct()
        val hint = ModuleHint(
            id = id,
            type = type,
            hasSpec = true,
            navigationBindings = allBindings,
            requiredNavigationKeys = requiredKeys,
            navigationKeys = (exportedKeys + dependencyKeys).distinct().sorted(),
            hasDestinations = hasLocalDestinations || dependenciesWithSpec.any { it.hasDestinations },
            destinations = destinations.distinct(),
            featureEntry = (entry as? EntryPointSpec.Feature)?.entry?.canonicalName,
            httpClients = providedHttp.map { it.copy(origin = id) } + dependencyClients,
            remoteClients = remoteClients,
            includes = included.flatMap { listOf(it.id) + it.includes }.distinct().sorted(),
        )
        val payloads = viewModels.associateWith { KoreSpecResolver.payloads(it, constraints) }
        if (logger.hasErrors) return emptyList()

        viewModels.forEach { resolved ->
            val intents = payloads.getValue(resolved).values
            val files = (resolved.files + intents.flatMap { it.files }).distinct().toTypedArray()
            DispatchGenerator.generate(resolved.spec, intents)
                .writeTo(codeGenerator, Dependencies(aggregating = false, *files))
        }

        val stateEncoders = if (driverAvailable) {
            val modelsByName = viewModels.associateBy { it.spec.viewModel.canonicalName }
            screens.filter { it.driver }.forEach { screen ->
                val model = screen.viewModel.declaration.expandedDeclaration() as? KSClassDeclaration
                    ?: return@forEach
                val local = modelsByName[model.qualifiedName?.asString()]
                if (local == null && model.containingFile == null) {
                    logger.warn(
                        "[Kore] El ViewModel de la pantalla está en otro módulo. Ese módulo necesita kore-driver para publicar el estado.",
                        screen.function,
                    )
                }
                if (!(local?.serializableState ?: ViewModelResolver.hasSerializableState(model))) {
                    logger.warn("[Kore] El UiState de la pantalla no es @Serializable: el driver solo publica su forma.", screen.function)
                }
            }
            viewModels.filter { it.serializableState }.map { it.spec.viewModel }.toSet()
        } else emptySet()
        val substates = KoreSpecResolver.substates(localClasses)
        val sources: List<KSFile> = (
            listOfNotNull(entryPoint?.declaration?.containingFile) +
                viewModels.flatMap { it.files } +
                screens.mapNotNull { it.function.containingFile } +
                navigationBindings.mapNotNull { it.implementation.containingFile } +
                httpClients.mapNotNull { it.declaration.containingFile } +
                (useCaseDeclarations + repositoryDeclarations + definitionDeclarations + dataSources.keys)
                    .mapNotNull { it.containingFile }
            ).distinct()
        val dependencies = Dependencies(aggregating = true, *sources.toTypedArray())
        repositories.mapNotNull { it.spec.queued }.forEach { queued ->
            QueuedRepositoryGenerator.generate(queued).writeTo(codeGenerator, dependencies)
        }
        remoteSources.forEach { source ->
            // También depende de la incorporación de un mapper que antes no existía.
            RemoteDataSourceGenerator.generate(source.spec)
                .writeTo(codeGenerator, Dependencies(aggregating = true, *source.files.toTypedArray()))
        }
        KoinModuleGenerator.generate(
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
        KoreSpecGenerator.generate(
            hint,
            KoreSpecResolver.module(id, viewModels, useCases, repositories, sourcesOfData, remoteSources, substates, payloads, screens, navigationBindings),
            dependenciesWithSpec,
            if (hasLocalDestinations) screens.map { it.graph }.distinct() else emptyList(),
            localKeys + bindingKeys + if (screens.isNotEmpty() && navigationAvailable) {
                NavigationBindings.publicKeysInGraphPackages(resolver, screens) +
                    screens.flatMap { listOfNotNull(it.shell, it.transition) + it.guards } +
                    dependencyKeys.mapNotNull { resolver.getClassDeclarationByName(resolver.getKSNameFromString(it)) }
            } else emptyList(),
            hasLocalDestinations,
            screens.filter { it.noShell }.map { it.route.qualifiedName!!.asString() },
        ).writeTo(codeGenerator, Dependencies.ALL_FILES)
        if (hasLocalDestinations) {
            DestinationGenerator.generate(hint, screens, navigationBindings)
                .writeTo(codeGenerator, Dependencies.ALL_FILES)
        }
        if (entry != null || isApp) {
            KoinModuleGenerator.export(
                entry, appPackage, hint, included, generateStart = startOption != "false",
                navigationAvailable = navigationAvailable, driverAvailable = navigationAvailable && driverAvailable,
            ).writeTo(codeGenerator, dependencies)
        }
        if (entry is EntryPointSpec.App && appOption == "true" && startOption == "false" && appPackage != null) {
            // La entrada anotada conserva su extensión y comparte la lista con el arranque del plugin.
            KoinModuleGenerator.export(
                null, appPackage, hint, included, generateStart = false,
                navigationAvailable = navigationAvailable, legacyApp = entry,
                driverAvailable = navigationAvailable && driverAvailable,
            ).writeTo(codeGenerator, dependencies)
        }
        manifest?.let {
            val manifestSources = listOfNotNull(entryPoint.declaration.containingFile) +
                httpClients.mapNotNull { it.declaration.containingFile } +
                remoteSources.mapNotNull { it.declaration.containingFile }
            ManifestGenerator.generate(it)
                .writeTo(codeGenerator, Dependencies(aggregating = true, *manifestSources.distinct().toTypedArray()))
        }

        return emptyList()
    }

    private fun reportDestinationDuplicates(destinations: List<DestinationHint>, node: KSNode?) {
        val routes = destinations.groupBy { it.route }
        routes.filterValues { it.size > 1 }.forEach { (route, matches) ->
            logger.error("La ruta $route se registra más de una vez: ${matches.joinToString { it.module }}", node)
        }
        destinations.groupBy { it.serialName }.filterValues { matches -> matches.distinctBy { it.route }.size > 1 }
            .forEach { (type, matches) ->
                logger.error("El nombre serial de ruta '$type' es ambiguo: ${matches.joinToString { it.route }}", node)
            }
    }

    private fun reportHintConflicts(hints: List<ModuleHint>, id: String, type: ClassName, node: KSNode?) {
        // Las pistas excluidas siguen en el classpath y también pueden chocar con otras clases generadas.
        hints.groupBy { it.id }.filterValues { it.size > 1 }.forEach { (duplicateId, matches) ->
            logger.error("Varias pistas tienen el mismo id '$duplicateId': ${matches.joinToString { it.type.canonicalName }}", node)
        }
        hints.groupBy { it.type }.filterValues { it.size > 1 }.forEach { (duplicateType, matches) ->
            logger.error("Varias pistas tienen el mismo nombre de clase ${duplicateType.canonicalName}: ${matches.joinToString { it.id }}", node)
        }
        hints.filter { it.id == id || it.type == type || id in it.includes }.forEach {
            logger.error("kore.moduleId '$id' entra en conflicto con la pista de '${it.id}' (${it.type.canonicalName})", node)
        }
    }

    private fun discover(hints: List<ModuleHint>, node: KSNode?): List<ModuleHint> {
        val excluded = options["kore.exclude"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val known = hints.flatMap { listOf(it.id) + it.includes }.toSet()
        val included = hints.filterNot { it.id in excluded }
        excluded.sorted().forEach { id ->
            val includers = included.filter { id in it.includes }
            if (id !in known) {
                logger.error("kore.exclude lista $id, pero no se encontró su pista", node)
            } else if (includers.isNotEmpty()) {
                logger.error(
                    "kore.exclude no puede quitar $id mientras se incluya ${includers.joinToString { it.id }}: " +
                        "cada una de esas pistas incluye $id",
                    node,
                )
            }
        }
        return included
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
            ManifestLookup.HttpClientUnreadable -> {
                logger.error(
                    "${module.canonicalName} usa kore-networking: la app también tiene que depender de kore-networking para " +
                        "validar sus clientes HTTP",
                    entryPoint.declaration,
                )
                null
            }
        }

    private fun reportHttpClientDuplicates(
        provided: List<ProvidedInstance>,
        entryPoint: KSNode?,
        instances: List<ResolvedClientInstance>,
    ) {
        duplicateInstances(provided).forEach { (qualifier, origins) ->
            val name = qualifier?.let { "con nombre \"$it\"" } ?: "por defecto"
            val message = "El HttpClient $name se declara más de una vez: ${origins.joinToString()}"
            nodesOf(origins, instances, entryPoint).forEach { logger.error(message, it) }
        }
    }

    /** Las funciones que crean clientes de este módulo entre [origins]; si todas son de features, el punto de entrada. */
    private fun nodesOf(
        origins: List<String>,
        instances: List<ResolvedClientInstance>,
        entryPoint: KSNode?,
    ): List<KSNode?> =
        instances.filter { it.spec.function.canonicalName in origins }
            .map { it.declaration }
            .ifEmpty { listOf(entryPoint) }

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
