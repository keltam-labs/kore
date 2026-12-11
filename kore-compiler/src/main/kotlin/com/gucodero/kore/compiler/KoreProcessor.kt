package com.gucodero.kore.compiler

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
import com.gucodero.kore.compiler.generator.DestinationGenerator
import com.gucodero.kore.compiler.generator.DispatchGenerator
import com.gucodero.kore.compiler.generator.KoinModuleGenerator
import com.gucodero.kore.compiler.generator.KoreSpecGenerator
import com.gucodero.kore.compiler.generator.ManifestGenerator
import com.gucodero.kore.compiler.generator.QueuedRepositoryGenerator
import com.gucodero.kore.compiler.generator.RemoteDataSourceGenerator
import com.gucodero.kore.compiler.model.DestinationHint
import com.gucodero.kore.compiler.model.EntryPointSpec
import com.gucodero.kore.compiler.model.KoreManifestSpec
import com.gucodero.kore.compiler.model.KtorfitManifestSpec
import com.gucodero.kore.compiler.model.KtorfitWiring
import com.gucodero.kore.compiler.model.ModuleHint
import com.gucodero.kore.compiler.model.ProvidedInstance
import com.gucodero.kore.compiler.model.RequiredInstance
import com.gucodero.kore.compiler.model.RemoteClientRequirement
import com.gucodero.kore.compiler.resolver.DataSourceResolver
import com.gucodero.kore.compiler.model.duplicateInstances
import com.gucodero.kore.compiler.resolver.ClientInstanceResolver
import com.gucodero.kore.compiler.resolver.DefinitionResolver
import com.gucodero.kore.compiler.resolver.DtoMapperResolver
import com.gucodero.kore.compiler.resolver.EntryPointResolver
import com.gucodero.kore.compiler.resolver.IntentConstraints
import com.gucodero.kore.compiler.resolver.KoreSpecResolver
import com.gucodero.kore.compiler.resolver.KtorfitResolver
import com.gucodero.kore.compiler.resolver.ManifestLookup
import com.gucodero.kore.compiler.resolver.ManifestResolver
import com.gucodero.kore.compiler.resolver.ModuleHintResolver
import com.gucodero.kore.compiler.resolver.NavigationBindings
import com.gucodero.kore.compiler.resolver.RegistrationKey
import com.gucodero.kore.compiler.resolver.RemoteDataSourceResolver
import com.gucodero.kore.compiler.resolver.ResolvedDefinition
import com.gucodero.kore.compiler.resolver.RepositoryResolver
import com.gucodero.kore.compiler.resolver.RepositoryQueueResolver
import com.gucodero.kore.compiler.resolver.ResolvedApi
import com.gucodero.kore.compiler.resolver.ResolvedClientInstance
import com.gucodero.kore.compiler.resolver.ResolvedEntryPoint
import com.gucodero.kore.compiler.resolver.ScreenResolver
import com.gucodero.kore.compiler.resolver.TrackingLogger
import com.gucodero.kore.compiler.resolver.UseCaseResolver
import com.gucodero.kore.compiler.resolver.ViewModelResolver
import com.gucodero.kore.compiler.resolver.argument
import com.gucodero.kore.compiler.resolver.expandedDeclaration
import com.gucodero.kore.compiler.resolver.findAnnotation
import com.gucodero.kore.compiler.resolver.hasKoinViewModel
import com.gucodero.kore.compiler.resolver.preferActualDeclarations
import com.gucodero.kore.compiler.resolver.registrationAnnotations
import com.gucodero.kore.compiler.resolver.reportRegistrationConflicts
import com.gucodero.kore.compiler.resolver.reportRegistrationDuplicates
import com.gucodero.kore.compiler.resolver.sourceClasses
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

        val entryPoint = EntryPointResolver.resolve(resolver, logger)
        val entryPointInvalid = logger.hasErrors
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

        val annotated = (viewModelDeclarations + KtorfitResolver.annotatedSymbols(resolver) +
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
        val instances = KtorfitResolver.instances(annotated, resolver, logger)
        val httpClients = ClientInstanceResolver.resolve(
            annotated, resolver, logger, KoreNames.HTTP_CLIENT_INSTANCE, KoreNames.HTTP_CLIENT,
        )
        val apis = KtorfitResolver.apis(annotated, logger)
        val registrations = apis.map { RegistrationKey(it.spec.api.canonicalName) to it.declaration } +
            (definitions + sourcesOfData + repositories + useCases).flatMap { definition ->
                definition.registeredTypes.map { RegistrationKey(it, definition.spec.name) to definition.declaration }
            } +
            viewModels.map { RegistrationKey(it.spec.viewModel.canonicalName) to it.declaration } +
            navigationBindings.mapNotNull { binding ->
                binding.guard?.let { RegistrationKey(it.creation.qualifiedName) to binding.implementation }
            }
        val ktorfitRegistrations = instances.map {
            RegistrationKey(KoreNames.KTORFIT.canonicalName, it.spec.name) to it.declaration
        }
        val httpRegistrations = httpClients.map {
            RegistrationKey(KoreNames.HTTP_CLIENT.canonicalName, it.spec.name) to it.declaration
        }
        reportRegistrationDuplicates(registrations, ktorfitRegistrations + httpRegistrations, logger)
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
            ?: screenDeclarations.firstOrNull() ?: navigationBindings.firstOrNull()?.implementation ?: resolver.getSymbolsWithAnnotation(KoreNames.API).firstOrNull()
        if (id == null && !entryPointInvalid && !isApp && koreDeclaration != null) {
            logger.error(
                "Este módulo Gradle usa Kore pero no tiene punto de entrada: pasa kore.moduleId " +
                    "(lo hace el plugin com.gucodero.kore) o declara @KoreModule",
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

        val provided = instances.map { ProvidedInstance(it.spec.name, it.spec.function.canonicalName) }
        val providedHttp = httpClients.map { ProvidedInstance(it.spec.name, it.spec.function.canonicalName) }
        val localRemoteClients = remoteSources.map { source ->
            RemoteClientRequirement(source.spec.client, source.spec.contract.canonicalName)
        }
        val apiSpecs = apis.map { it.spec }
        val localRequired = KtorfitWiring.requirementsOf(provided, apiSpecs)
        val manifest = (entry as? EntryPointSpec.Feature)?.let { feature ->
            val ktorfit = if (instances.isEmpty() && apis.isEmpty()) null
            else KtorfitManifestSpec(provided.map { it.name }, localRequired)
            KoreManifestSpec(feature.entry, ktorfit, providedHttp.map { it.name }, localRemoteClients)
        }

        val node = entryPoint?.declaration
        if (!isApp) {
            report(KtorfitWiring.checkFeature(provided), node, instances, apis)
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
                report(KtorfitWiring.checkApp(provided, apiSpecs, manifests, explicitHints), node, instances, apis)
                manifests.flatMapTo(manifestRemoteClients) { it.remoteClients }
                manifests.flatMapTo(manifestHttpClients) { manifest ->
                    manifest.httpClients.map { ProvidedInstance(it, manifest.module.canonicalName) }
                }
            }
        } else if (isApp && !logger.hasErrors) {
            report(KtorfitWiring.checkApp(provided, apiSpecs, emptyList(), included), node, instances, apis, localId = id)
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
                    "@RemoteDS ${requirement.contract} pide el HttpClient $client, " +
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
            provided = (provided.map { it.copy(origin = id) } + included.flatMap { it.provided }).distinct(),
            required = (localRequired.map { RequiredInstance(it, id) } + included.flatMap { it.required }).distinct(),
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
                (instances + httpClients).mapNotNull { it.declaration.containingFile } +
                apis.mapNotNull { it.declaration.containingFile } +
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
            ktorfitInstances = instances.map { it.spec },
            httpClients = httpClients.map { it.spec },
            apis = apis.map { it.spec },
            generalDefinitions = definitions.map { it.spec } + navigationBindings.mapNotNull { it.guard },
            dataSources = sourcesOfData.map { it.spec },
            repositories = repositories.map { it.spec },
            useCases = useCases.map { it.spec },
        ).writeTo(codeGenerator, dependencies)
        KoreSpecGenerator.generate(
            hint,
            KoreSpecResolver.module(id, viewModels, useCases, repositories, sourcesOfData, apis, substates, payloads, screens, navigationBindings),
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
                (instances + httpClients).mapNotNull { it.declaration.containingFile } +
                apis.mapNotNull { it.declaration.containingFile } +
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
        entryPoint: KSNode?,
        instances: List<ResolvedClientInstance>,
        apis: List<ResolvedApi>,
        localId: String? = null,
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
                    val from = (problem.module ?: localId)?.let { " (de $it)" }.orEmpty()
                    val message = "@Api ${requirement.api}$from pide $instance, pero ni la app ni sus features la declaran " +
                        "con @KtorfitInstance"
                    val node = if (problem.module == null) {
                        apis.firstOrNull { it.spec.api.canonicalName == requirement.api }?.declaration
                    } else {
                        null
                    }
                    logger.error(message, node ?: entryPoint)
                }
            }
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
