package com.gucodero.kore.compiler.resolver

import com.google.devtools.ksp.getAllSuperTypes
import com.google.devtools.ksp.getDeclaredFunctions
import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSFile
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Visibility
import com.gucodero.kore.compiler.KoreNames
import com.gucodero.kore.compiler.model.ActionSpec
import com.gucodero.kore.compiler.model.IntentCoverage
import com.gucodero.kore.compiler.model.IntentNode
import com.gucodero.kore.compiler.model.NavigationRouteSpec
import com.gucodero.kore.compiler.model.ViewModelSpec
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
        this?.declaration?.expandedDeclaration()?.findAnnotation(KoreNames.SERIALIZABLE) != null

    fun hasSerializableState(declaration: KSClassDeclaration): Boolean =
        declaration.koreViewModelType()?.arguments?.firstOrNull()?.type?.resolve().isSerializableState()

    fun reportKoinViewModel(declaration: KSClassDeclaration, logger: TrackingLogger) {
        logger.error(
            "${declaration.displayName()} tiene @KoreModel y @KoinViewModel: quedaría registrado dos veces en Koin. Quita @KoinViewModel",
            declaration,
        )
    }

    fun resolve(declaration: KSClassDeclaration, resolver: Resolver, logger: TrackingLogger): ResolvedViewModel? {
        val name = declaration.qualifiedName?.asString() ?: declaration.simpleName.asString()
        if (!declaration.isConcreteClass()) {
            logger.error("@KoreModel $name debe ser una clase concreta", declaration)
            return null
        }
        if (declaration.isGenericOrInner()) {
            logger.error("@KoreModel $name no puede ser genérica ni inner: Koin la crea con su constructor", declaration)
            return null
        }
        if (!declaration.isVisibleInModule()) {
            logger.error("@KoreModel $name debe ser pública o internal: la crea el módulo de Koin generado", declaration)
            return null
        }
        val koreViewModel = declaration.koreViewModelType()
        if (koreViewModel == null) {
            logger.error("@KoreModel $name debe extender KoreViewModel", declaration)
            return null
        }
        val intentDeclaration = koreViewModel.arguments.getOrNull(1)?.type?.resolve()?.declaration as? KSClassDeclaration
        if (intentDeclaration == null) {
            logger.error("No se pudo leer el intent (el segundo tipo de KoreViewModel) de $name", declaration)
            return null
        }
        if (Modifier.SEALED !in intentDeclaration.modifiers) {
            logger.error("El intent ${intentDeclaration.qualifiedName?.asString()} de $name debe ser sealed", declaration)
            return null
        }

        val constructor = declaration.primaryConstructor
        if (constructor == null) {
            logger.error("@KoreModel $name necesita un constructor primario: con él lo crea Koin", declaration)
            return null
        }
        var valid = true
        if (!constructor.isVisibleInModule()) {
            logger.error("El constructor de @KoreModel $name debe ser público o internal: lo llama el módulo de Koin generado", constructor)
            valid = false
        }

        val intentFiles = mutableListOf<KSFile>()
        val intentDeclarations = mutableListOf<KSClassDeclaration>()
        val intentTree = intentNode(intentDeclaration, intentFiles, intentDeclarations)

        val actionFunctions = declaration.getDeclaredFunctions()
            .filter { it.findAnnotation(KoreNames.ACTION) != null }
            .toList()
        val navigationFiles = mutableListOf<KSFile>()
        val resolvedActions = actionFunctions.map { function -> resolveAction(function, intentDeclaration, navigationFiles, logger) }
        if (resolvedActions.any { it == null }) valid = false
        val actions = resolvedActions.filterNotNull().flatten()

        actions.groupBy { it.first.intent }.filterValues { it.size > 1 }.forEach { (intent, duplicates) ->
            duplicates.forEach { (_, function) ->
                logger.error("El intent ${intent.canonicalName} tiene más de una @Action en $name", function)
            }
            valid = false
        }

        // Cuenta el intent de toda @Action, aunque la función tenga otro error: si no, a ese error se le sumaría un
        // «falta la @Action» del mismo intent.
        val annotatedIntents = actionFunctions
            .flatMap { it.actionIntents() }
            .map { it.toClassName().canonicalName }
            .toSet()
        val coverage = IntentCoverage.of(intentTree, annotatedIntents)
        coverage.uncovered.forEach { intent ->
            logger.error("Falta la @Action del intent $intent en $name", declaration)
            valid = false
        }
        coverage.redundant.forEach { intent ->
            val function = actions.firstOrNull { it.first.intent.canonicalName == intent }?.second
            logger.error("La @Action de $intent nunca se llamaría: ya la atiende la @Action de un sealed que lo contiene", function ?: declaration)
            valid = false
        }
        if (!valid) return null

        val order = intentTree.preOrder()
        val mviTypes = koreViewModel.arguments.map { it.type?.resolve() }
        return ResolvedViewModel(
            spec = ViewModelSpec(
                viewModel = declaration.toClassName(),
                intent = intentDeclaration.toClassName(),
                actions = actions.map { it.first }.sortedBy { order.indexOf(it.intent.canonicalName) },
                dispatchable = serializableIntents(intentDeclaration, intentDeclarations, resolver, logger),
                constructorParams = constructor.parameters.filterNot { it.hasDefault }.map(::injectedParamOf),
            ),
            declaration = declaration,
            mviTypes = mviTypes,
            serializableState = mviTypes.firstOrNull().isSerializableState(),
            files = (listOfNotNull(declaration.containingFile) + intentFiles + navigationFiles).distinct(),
        )
    }

    /** Los intents que nombra la `@Action` de [this]: uno o varios (`vararg`). */
    private fun KSFunctionDeclaration.actionIntents(): List<KSClassDeclaration> {
        return findAnnotation(KoreNames.ACTION)?.classArguments("intents").orEmpty()
    }

    private fun KSAnnotation.classArguments(name: String): List<KSClassDeclaration> {
        val value = argument(name)
        val types = (value as? List<*>) ?: listOfNotNull(value)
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
            logger.error("La @Action $name debe ser pública (ni internal ni private): la llama el código generado", function)
            valid = false
        }
        if (function.extensionReceiver != null || function.typeParameters.isNotEmpty()) {
            logger.error("La @Action $name no puede ser de extensión ni genérica", function)
            valid = false
        }

        val actionIntents = function.actionIntents()
        if (actionIntents.isEmpty()) {
            logger.error("La @Action $name no nombra ningún intent", function)
            return null
        }
        val rootName = intentDeclaration.qualifiedName?.asString()
        actionIntents.forEach { actionIntent ->
            if (!actionIntent.isOrExtends(rootName)) {
                logger.error("${actionIntent.qualifiedName?.asString()} en la @Action $name no es un intent de $rootName", function)
                valid = false
            }
        }

        val parameters = function.parameters
        val navigatorParameters = parameters.filter {
            it.type.resolve().declaration.expandedDeclaration().displayName() == "com.gucodero.kore.navigation.Navigator"
        }
        val intentParameters = parameters - navigatorParameters.toSet()
        if (navigatorParameters.size > 1) {
            logger.error("La @Action $name admite un solo Navigator", function)
            valid = false
        }
        navigatorParameters.singleOrNull()?.let { parameter ->
            if (parameter.type.resolve().isMarkedNullable) {
                logger.error("El Navigator de la @Action $name no puede ser anulable", parameter)
                valid = false
            }
            if (parameter.isVararg) {
                logger.error("El Navigator de la @Action $name no puede ser vararg", parameter)
                valid = false
            }
            if (parameters.last() != parameter) {
                logger.error("El Navigator de la @Action $name debe ir después del intent", parameter)
                valid = false
            }
        }
        if (intentParameters.size > 1) {
            logger.error("La @Action $name recibe el intent o nada, con un Navigator opcional al final", function)
            valid = false
        }
        intentParameters.singleOrNull()?.let { parameter ->
            val type = parameter.type.resolve()
            val typeName = type.declaration.qualifiedName?.asString()
            // El código generado pasa el intent con el tipo de la rama del `when`: el parámetro tiene que ser ese
            // tipo, o un supertipo común si la @Action nombra varios.
            if (type.isMarkedNullable || !actionIntents.all { it.isOrExtends(typeName) }) {
                val expected = actionIntents.singleOrNull()?.qualifiedName?.asString()
                    ?: "un supertipo común de ${actionIntents.joinToString { it.simpleName.asString() }}"
                logger.error("El parámetro de la @Action $name debe ser $expected", function)
                valid = false
            }
        }

        val annotation = checkNotNull(function.findAnnotation(KoreNames.ACTION))
        val routes = annotation.classArguments("navigatesTo")
        val results = annotation.classArguments("returnsResult")
        for ((argument, classes) in listOf("navigatesTo" to routes, "returnsResult" to results)) {
            for (type in classes) {
                if (generateSequence<KSDeclaration>(type) { it.parentDeclaration }.any { !it.isVisibleInModule() }) {
                    logger.error(
                        "El tipo ${type.displayName()} de $argument en la @Action $name debe ser accesible desde el despacho generado",
                        annotation,
                    )
                    valid = false
                }
                type.containingFile?.let { navigationFiles += it }
            }
        }
        routes.forEach { route ->
            if (route.findAnnotation("kotlinx.serialization.Serializable") == null) {
                logger.error("La ruta ${route.displayName()} de navigatesTo en la @Action $name debe ser @Serializable", function)
                valid = false
            }
        }
        if (!valid) return null
        val description = (annotation.argument("description") as? String).orEmpty()
        val navigatesTo = routes.map { NavigationRouteSpec(it.toClassName(), it.serialName() ?: it.displayName()) }
        val returnsResult = results.map { it.toClassName() }
        return actionIntents.map { actionIntent ->
            ActionSpec(
                intent = actionIntent.toClassName(),
                functionName = name,
                takesIntent = intentParameters.isNotEmpty(),
                description = description,
                takesNavigator = navigatorParameters.isNotEmpty(),
                navigatesTo = navigatesTo,
                returnsResult = returnsResult,
                driver = annotation.argument("driver") != false,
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
        declaration.containingFile?.let { if (it !in files) files += it }
        val children = if (Modifier.SEALED in declaration.modifiers) {
            declaration.getSealedSubclasses().map { intentNode(it, files, declarations) }.toList()
        } else {
            emptyList()
        }
        return IntentNode(name = declaration.toClassName().canonicalName, children = children)
    }

    private fun serializableIntents(
        root: KSClassDeclaration,
        declarations: List<KSClassDeclaration>,
        resolver: Resolver,
        logger: TrackingLogger,
    ): Boolean {
        val required = (listOf(root) + declarations.filter {
            Modifier.SEALED !in it.modifiers && Modifier.ABSTRACT !in it.modifiers && it.classKind != ClassKind.INTERFACE
        }).distinctBy { it.displayName() }
        val missing = required.filter { it.findAnnotation("kotlinx.serialization.Serializable") == null }
        if (missing.isEmpty()) {
            val json = resolver.getKSNameFromString("kotlinx.serialization.json.Json")
            if (resolver.getClassDeclarationByName(json) != null) return true
            logger.warn(
                "[Kore] Falta kotlinx-serialization-json en el módulo de ${root.displayName()}. " +
                    "El despacho por type y JSON queda deshabilitado.",
                root,
            )
        } else if (missing.size < required.size) {
            logger.warn(
                "[Kore] La jerarquía de intents ${root.displayName()} es parcialmente serializable. " +
                    "Falta @Serializable en ${missing.joinToString { it.displayName() }}. " +
                    "El despacho por type y JSON queda deshabilitado.",
                root,
            )
        }
        return false
    }
}
