package com.keltam.kore.compiler

import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.keltam.kore.compiler.resolver.ClientInstanceResolver
import com.keltam.kore.compiler.resolver.DataSourceResolver
import com.keltam.kore.compiler.resolver.DefinitionResolver
import com.keltam.kore.compiler.resolver.DtoMapperResolver
import com.keltam.kore.compiler.resolver.NavigationBindings
import com.keltam.kore.compiler.resolver.RegistrationKey
import com.keltam.kore.compiler.resolver.RemoteDataSourceResolver
import com.keltam.kore.compiler.resolver.RepositoryQueueResolver
import com.keltam.kore.compiler.resolver.RepositoryResolver
import com.keltam.kore.compiler.resolver.ResolvedClientInstance
import com.keltam.kore.compiler.resolver.ResolvedDefinition
import com.keltam.kore.compiler.resolver.ResolvedNavigationBinding
import com.keltam.kore.compiler.resolver.ResolvedRemoteDataSource
import com.keltam.kore.compiler.resolver.ResolvedViewModel
import com.keltam.kore.compiler.resolver.ScreenResolver
import com.keltam.kore.compiler.resolver.UseCaseResolver
import com.keltam.kore.compiler.resolver.ViewModelResolver
import com.keltam.kore.compiler.resolver.argument
import com.keltam.kore.compiler.resolver.findAnnotation
import com.keltam.kore.compiler.resolver.hasKoinViewModel
import com.keltam.kore.compiler.resolver.preferActualDeclarations
import com.keltam.kore.compiler.resolver.registrationAnnotations
import com.keltam.kore.compiler.resolver.reportRegistrationConflicts
import com.keltam.kore.compiler.resolver.reportRegistrationDuplicates
import com.keltam.kore.compiler.resolver.sourceClasses

internal class LocalDeclarations(
    val koreDeclaration: KSAnnotated?,
    val localClasses: List<KSClassDeclaration>,
    val screenDeclarations: List<KSAnnotated>,
    val navigationBindings: List<ResolvedNavigationBinding>,
    val viewModels: List<ResolvedViewModel>,
    val httpClients: List<ResolvedClientInstance>,
    val definitions: List<ResolvedDefinition>,
    val sourcesOfData: List<ResolvedDefinition>,
    val remoteSources: List<ResolvedRemoteDataSource>,
    val repositories: List<ResolvedDefinition>,
    val useCases: List<ResolvedDefinition>,
    val layerDeclarations: List<KSDeclaration>,
)

/** Descubre los símbolos locales y comprueba sus registros antes de resolver las opciones. */
internal fun ProcessorRound.resolveLocalDeclarations(): LocalDeclarations {
    val viewModelDeclarations = resolver.getSymbolsWithAnnotation(KoreNames.KORE_MODEL).toList()
    val screenDeclarations = resolver
        .getSymbolsWithAnnotation(
            ScreenResolver.ANNOTATION,
        ).toList()
        .preferActualDeclarations()
    val useCaseDeclarations = resolver
        .getSymbolsWithAnnotation(
            KoreNames.USE_CASE,
        ).filterIsInstance<KSClassDeclaration>()
        .toList()
    val repositoryDeclarations = resolver
        .getSymbolsWithAnnotation(
            KoreNames.REPOSITORY,
        ).filterIsInstance<KSClassDeclaration>()
        .toList()
    val definitionDeclarations = (
        resolver.getSymbolsWithAnnotation(KoreNames.SINGLE) +
            resolver.getSymbolsWithAnnotation(KoreNames.FACTORY)
    ).filterIsInstance<KSDeclaration>().toList()

    val navigationBindings = NavigationBindings.resolve(resolver, logger)
    val localClasses = resolver.sourceClasses().toList()
    val dataSources = localClasses
        .mapNotNull { declaration ->
            DataSourceResolver.validateAnnotation(declaration, logger)
            val annotations = DataSourceResolver.annotationsOf(declaration)
            if (annotations.isEmpty()) null else declaration to annotations
        }.toMap()

    val annotated = (
        viewModelDeclarations +
            resolver.getSymbolsWithAnnotation(KoreNames.HTTP_CLIENT_INSTANCE).toList() +
            useCaseDeclarations + repositoryDeclarations + definitionDeclarations + dataSources.keys +
            navigationBindings.filter { it.guard != null }.map { it.implementation }
    ).preferActualDeclarations()
    val selected = annotated.toSet()
    annotated.filterIsInstance<KSDeclaration>().forEach { declaration ->
        declaration.reportRegistrationConflicts(declaration.registrationAnnotations(), logger)
    }

    val actionFunctions = resolver
        .getSymbolsWithAnnotation(
            KoreNames.ACTION,
        ).filterIsInstance<KSFunctionDeclaration>()
        .toList()
        .preferActualDeclarations()
    reportOrphanActions(actionFunctions)

    val useCases = useCaseDeclarations.filter { it in selected }.mapNotNull { UseCaseResolver.resolve(it, logger) }
    val queues = RepositoryQueueResolver(resolver, logger).also { it.validatePlacement() }
    val repositories = repositoryDeclarations
        .distinct()
        .filter { it in selected }
        .mapNotNull { RepositoryResolver.resolve(it, queues, logger) }
    val (remoteContracts, classSources) = dataSources.filterKeys { it in selected }.entries.partition {
        (declaration, _) ->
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
    } +
        remoteSources.map {
            ResolvedDefinition(
                it.spec.definition(),
                it.declaration,
                setOf(it.spec.contract.canonicalName),
            )
        }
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
    viewModels
        .groupBy { it.spec.viewModel.packageName to it.spec.dispatchFileName }
        .filterValues { it.size > 1 }
        .forEach { (_, models) ->
            val names = models.map { it.spec.viewModel.canonicalName }.sorted().joinToString()
            val first = models.first()
            logger.error(
                "Los @KoreModel $names generan el mismo archivo ${first.spec.dispatchFileName}.kt",
                first.declaration,
            )
        }
    val httpClients = ClientInstanceResolver.resolve(
        annotated,
        resolver,
        logger,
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
    val koreDeclaration = annotated.firstOrNull() ?: actionFunctions.firstOrNull()
        ?: screenDeclarations.firstOrNull() ?: navigationBindings.firstOrNull()?.implementation
    return LocalDeclarations(
        koreDeclaration = koreDeclaration,
        localClasses = localClasses,
        screenDeclarations = screenDeclarations,
        navigationBindings = navigationBindings,
        viewModels = viewModels,
        httpClients = httpClients,
        definitions = definitions,
        sourcesOfData = sourcesOfData,
        remoteSources = remoteSources,
        repositories = repositories,
        useCases = useCases,
        layerDeclarations = useCaseDeclarations + repositoryDeclarations + definitionDeclarations + dataSources.keys,
    )
}

/** Una `@Action` fuera de un `@KoreModel` no la llamaría nadie. */
private fun ProcessorRound.reportOrphanActions(functions: List<KSFunctionDeclaration>) {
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
