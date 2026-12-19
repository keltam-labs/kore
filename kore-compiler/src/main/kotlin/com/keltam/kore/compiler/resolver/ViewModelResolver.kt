package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.getAllSuperTypes
import com.google.devtools.ksp.getDeclaredFunctions
import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFile
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Visibility
import com.keltam.kore.compiler.KoreNames
import com.keltam.kore.compiler.model.ActionSpec
import com.keltam.kore.compiler.model.IntentCoverage
import com.keltam.kore.compiler.model.IntentNode
import com.keltam.kore.compiler.model.NavigationRouteSpec
import com.keltam.kore.compiler.model.ViewModelSpec
import com.squareup.kotlinpoet.ksp.toClassName

/** Un `@KoreModel` validado y los archivos de los que sale su código: el del ViewModel y los de su intent. */
internal data class ResolvedViewModel(
    val spec: ViewModelSpec,
    val declaration: KSClassDeclaration,
    val files: List<KSFile>,
    val mviTypes: List<KSType?>,
    val serializableState: Boolean,
)

/**
 * Valida un `@KoreModel` y lo lleva a [ViewModelSpec]. Reporta cada problema contra su símbolo y devuelve null si hubo
 * alguno, para que quien lo escribe vea todos en una compilación.
 */
internal object ViewModelResolver {
    private fun KSClassDeclaration.koreViewModelType(): KSType? =
        getAllSuperTypes().firstOrNull { it.declaration.qualifiedName?.asString() == KoreNames.KORE_VIEW_MODEL }

    private fun KSType?.isSerializableState(): Boolean =
        this?.declaration?.expandedDeclaration()?.findAnnotation(fqn = KoreNames.SERIALIZABLE) != null

    fun hasSerializableState(declaration: KSClassDeclaration): Boolean = declaration
        .koreViewModelType()
        ?.arguments
        ?.firstOrNull()
        ?.type
        ?.resolve()
        .isSerializableState()

    fun reportKoinViewModel(
        declaration: KSClassDeclaration,
        logger: TrackingLogger,
    ) {
        logger.error(
            message = "${declaration.displayName()} tiene @KoreModel y @KoinViewModel: " +
                "quedaría registrado dos veces en Koin. Quita @KoinViewModel",
            symbol = declaration,
        )
    }

    fun resolve(
        declaration: KSClassDeclaration,
        resolver: Resolver,
        logger: TrackingLogger,
    ): ResolvedViewModel? {
        val name = declaration.qualifiedName?.asString() ?: declaration.simpleName.asString()
        val validShape = declaration.validateClassShape(
            annotation = "@KoreModel",
            logger = logger,
        )
        val params = declaration.primaryConstructorParams(
            annotation = "@KoreModel",
            logger = logger,
        )
        if (!validShape) {
            return null
        }

        // Un constructor inválido no impide comprobar las acciones y la cobertura de intents.
        val koreViewModel = declaration.koreViewModelType()
        if (koreViewModel == null) {
            logger.error(
                message = "@KoreModel $name debe extender KoreViewModel",
                symbol = declaration,
            )
            return null
        }
        val intentDeclaration = koreViewModel.arguments
            .getOrNull(
                index = 1,
            )?.type
            ?.resolve()
            ?.declaration as? KSClassDeclaration
        if (intentDeclaration == null) {
            logger.error(
                message = "No se pudo leer el intent (el segundo tipo de KoreViewModel) de $name",
                symbol = declaration,
            )
            return null
        }
        if (Modifier.SEALED !in intentDeclaration.modifiers) {
            logger.error(
                message = "El intent ${intentDeclaration.qualifiedName?.asString()} de $name debe ser sealed",
                symbol = declaration,
            )
            return null
        }

        var valid = true
        val intentFiles = mutableListOf<KSFile>()
        val intentDeclarations = mutableListOf<KSClassDeclaration>()
        val intentTree =
            intentNode(
                declaration = intentDeclaration,
                files = intentFiles,
                declarations = intentDeclarations,
            )

        val actionFunctions = declaration
            .getDeclaredFunctions()
            .filter { it.findAnnotation(fqn = KoreNames.ACTION) != null }
            .toList()
        val navigationFiles = mutableListOf<KSFile>()
        val resolvedActions = actionFunctions.map {
            function ->
            resolveAction(
                function = function,
                intentDeclaration = intentDeclaration,
                navigationFiles = navigationFiles,
                logger = logger,
            )
        }
        if (resolvedActions.any { it == null }) {
            valid = false
        }
        val actions = resolvedActions.filterNotNull().flatten()

        actions.groupBy { it.first.intent }.filterValues { it.size > 1 }.forEach { (intent, duplicates) ->
            duplicates.forEach { (_, function) ->
                logger.error(
                    message = "El intent ${intent.canonicalName} tiene más de una @Action en $name",
                    symbol = function,
                )
            }
            valid = false
        }

        // Cuenta el intent de toda @Action, aunque la función tenga otro error: si no, a ese error se le sumaría un
        // «falta la @Action» del mismo intent.
        val annotatedIntents = actionFunctions
            .flatMap { it.actionIntents() }
            .map { it.toClassName().canonicalName }
            .toSet()
        val coverage = IntentCoverage.of(
            root = intentTree,
            handled = annotatedIntents,
        )
        coverage.uncovered.forEach { intent ->
            logger.error(
                message = "Falta la @Action del intent $intent en $name",
                symbol = declaration,
            )
            valid = false
        }
        coverage.redundant.forEach { intent ->
            val function = actions.firstOrNull { it.first.intent.canonicalName == intent }?.second
            logger.error(
                message = "La @Action de $intent nunca se llamaría: " +
                    "ya la atiende la @Action de un sealed que lo contiene",
                symbol = function ?: declaration,
            )
            valid = false
        }
        if (!valid || params == null) {
            return null
        }

        val order = intentTree.preOrder()
        val mviTypes = koreViewModel.arguments.map { it.type?.resolve() }
        return ResolvedViewModel(
            spec = ViewModelSpec(
                viewModel = declaration.toClassName(),
                intent = intentDeclaration.toClassName(),
                actions = actions.map { it.first }.sortedBy { order.indexOf(element = it.intent.canonicalName) },
                dispatchable = serializableIntents(
                    root = intentDeclaration,
                    declarations = intentDeclarations,
                    resolver = resolver,
                    logger = logger,
                ),
                constructorParams = params,
            ),
            declaration = declaration,
            mviTypes = mviTypes,
            serializableState = mviTypes.firstOrNull().isSerializableState(),
            files = (listOfNotNull(element = declaration.containingFile) + intentFiles + navigationFiles).distinct(),
        )
    }

    /** Los intents que nombra la `@Action` de [this]: uno o varios (`vararg`). */
    private fun KSFunctionDeclaration.actionIntents(): List<KSClassDeclaration> =
        findAnnotation(fqn = KoreNames.ACTION)?.classArguments(name = "intents").orEmpty()

    private fun KSAnnotation.classArguments(name: String): List<KSClassDeclaration> {
        val value = argument(name = name)
        val types = (value as? List<*>) ?: listOfNotNull(element = value)
        return types.mapNotNull { (it as? KSType)?.declaration?.expandedDeclaration() as? KSClassDeclaration }
    }

    /** Una `@Action` da una [ActionSpec] por cada intent que nombra. */
    private fun resolveAction(
        function: KSFunctionDeclaration,
        intentDeclaration: KSClassDeclaration,
        navigationFiles: MutableList<KSFile>,
        logger: TrackingLogger,
    ): List<Pair<ActionSpec, KSFunctionDeclaration>>? {
        val name = function.simpleName.asString()
        var valid = true
        if (function.getVisibility() != Visibility.PUBLIC) {
            logger.error(
                message = "La @Action $name debe ser pública (ni internal ni private): la llama el código generado",
                symbol = function,
            )
            valid = false
        }
        if (function.extensionReceiver != null || function.typeParameters.isNotEmpty()) {
            logger.error(
                message = "La @Action $name no puede ser de extensión ni genérica",
                symbol = function,
            )
            valid = false
        }

        if (function.reportContextParameters(
                label = "La @Action $name",
                logger = logger,
            )
        ) {
            valid = false
        }

        val actionIntents = function.actionIntents()
        if (actionIntents.isEmpty()) {
            logger.error(
                message = "La @Action $name no nombra ningún intent",
                symbol = function,
            )
            return null
        }
        val rootName = intentDeclaration.qualifiedName?.asString()
        actionIntents.forEach { actionIntent ->
            if (!actionIntent.isOrExtends(qualifiedName = rootName)) {
                logger.error(
                    message = "${actionIntent.qualifiedName?.asString()} en la @Action $name " +
                        "no es un intent de $rootName",
                    symbol = function,
                )
                valid = false
            }
        }

        val parameters = function.parameters
        val navigatorParameters = parameters.filter {
            it.type
                .resolve()
                .declaration
                .expandedDeclaration()
                .displayName() == "com.keltam.kore.navigation.Navigator"
        }
        val intentParameters = parameters - navigatorParameters.toSet()
        if (navigatorParameters.size > 1) {
            logger.error(
                message = "La @Action $name admite un solo Navigator",
                symbol = function,
            )
            valid = false
        }
        navigatorParameters.singleOrNull()?.let { parameter ->
            if (parameter.type.resolve().isMarkedNullable) {
                logger.error(
                    message = "El Navigator de la @Action $name no puede ser anulable",
                    symbol = parameter,
                )
                valid = false
            }
            if (parameter.isVararg) {
                logger.error(
                    message = "El Navigator de la @Action $name no puede ser vararg",
                    symbol = parameter,
                )
                valid = false
            }
            if (parameters.last() != parameter) {
                logger.error(
                    message = "El Navigator de la @Action $name debe ir después del intent",
                    symbol = parameter,
                )
                valid = false
            }
        }
        if (intentParameters.size > 1) {
            logger.error(
                message = "La @Action $name recibe el intent o nada, con un Navigator opcional al final",
                symbol = function,
            )
            valid = false
        }
        intentParameters.singleOrNull()?.let { parameter ->
            val type = parameter.type.resolve()
            val typeName = type.declaration.qualifiedName?.asString()
            // El código generado pasa el intent con el tipo de la rama del `when`: el parámetro tiene que ser ese
            // tipo, o un supertipo común si la @Action nombra varios.
            if (type.isMarkedNullable || !actionIntents.all { it.isOrExtends(qualifiedName = typeName) }) {
                val expected = actionIntents.singleOrNull()?.qualifiedName?.asString()
                    ?: "un supertipo común de ${actionIntents.joinToString { it.simpleName.asString() }}"
                logger.error(
                    message = "El parámetro de la @Action $name debe ser $expected",
                    symbol = function,
                )
                valid = false
            }
        }

        val annotation = checkNotNull(value = function.findAnnotation(fqn = KoreNames.ACTION))
        val routes = annotation.classArguments(name = "navigatesTo")
        val results = annotation.classArguments(name = "returnsResult")
        for ((argument, classes) in listOf("navigatesTo" to routes, "returnsResult" to results)) {
            for (type in classes) {
                if (!type.isAccessibleInModule()) {
                    logger.error(
                        message = "El tipo ${type.displayName()} de $argument en la @Action $name " +
                            "debe ser accesible desde el despacho generado",
                        symbol = annotation,
                    )
                    valid = false
                }
                type.containingFile?.let { navigationFiles += it }
            }
        }
        routes.forEach { route ->
            if (route.findAnnotation(fqn = KoreNames.SERIALIZABLE) == null) {
                logger.error(
                    message = "La ruta ${route.displayName()} de navigatesTo en la @Action $name " +
                        "debe ser @Serializable",
                    symbol = function,
                )
                valid = false
            }
        }
        if (!valid) {
            return null
        }
        val navigatesTo = routes.map {
            NavigationRouteSpec(
                type = it.toClassName(),
                serialName =
                    it.serialName() ?: it.displayName(),
            )
        }
        val returnsResult = results.map { it.toClassName() }
        return actionIntents.map { actionIntent ->
            ActionSpec(
                intent = actionIntent.toClassName(),
                functionName = name,
                takesIntent = intentParameters.isNotEmpty(),
                takesNavigator = navigatorParameters.isNotEmpty(),
                navigatesTo = navigatesTo,
                returnsResult = returnsResult,
                driver = annotation.argument(name = "driver") != false,
            ) to function
        }
    }

    /** La jerarquía sealed del intent; anota los archivos donde vive cada subtipo. */
    private fun intentNode(
        declaration: KSClassDeclaration,
        files: MutableList<KSFile>,
        declarations: MutableList<KSClassDeclaration>,
    ): IntentNode {
        declarations += declaration
        declaration.containingFile?.let {
            if (it !in files) {
                files += it
            }
        }
        val children = if (Modifier.SEALED in declaration.modifiers) {
            declaration
                .getSealedSubclasses()
                .map {
                    intentNode(
                        declaration = it,
                        files = files,
                        declarations = declarations,
                    )
                }.toList()
        } else {
            emptyList()
        }
        return IntentNode(
            name = declaration.toClassName().canonicalName,
            children = children,
        )
    }

    private fun serializableIntents(
        root: KSClassDeclaration,
        declarations: List<KSClassDeclaration>,
        resolver: Resolver,
        logger: TrackingLogger,
    ): Boolean {
        val required = (
            listOf(element = root) + declarations.filter {
                Modifier.SEALED !in it.modifiers && Modifier.ABSTRACT !in it.modifiers &&
                    it.classKind != ClassKind.INTERFACE
            }
        ).distinctBy { it.displayName() }
        val missing = required.filter { it.findAnnotation(fqn = KoreNames.SERIALIZABLE) == null }
        if (missing.isEmpty()) {
            val json = resolver.getKSNameFromString(name = "kotlinx.serialization.json.Json")
            if (resolver.getClassDeclarationByName(name = json) != null) {
                return true
            }
            logger.warn(
                message = "[Kore] Falta kotlinx-serialization-json en el módulo de ${root.displayName()}. " +
                    "El despacho por type y JSON queda deshabilitado.",
                symbol = root,
            )
        } else if (missing.size < required.size) {
            logger.warn(
                message = "[Kore] La jerarquía de intents ${root.displayName()} es parcialmente serializable. " +
                    "Falta @Serializable en ${missing.joinToString { it.displayName() }}. " +
                    "El despacho por type y JSON queda deshabilitado.",
                symbol = root,
            )
        }
        return false
    }
}
