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

/** A validated `@KoreModel` and the source files for its ViewModel and intent. */
internal data class ResolvedViewModel(
    val spec: ViewModelSpec,
    val declaration: KSClassDeclaration,
    val files: List<KSFile>,
    val mviTypes: List<KSType?>,
    val serializableState: Boolean,
)

/**
 * Validates a `@KoreModel` and converts it to a [ViewModelSpec]. Reports each issue against its symbol and returns
 * null on error so all issues appear in one compilation.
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
            message = "${declaration.displayName()} has both @KoreModel and @KoinViewModel, " +
                "which would register it twice in Koin. Remove @KoinViewModel",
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

        // An invalid constructor still allows action and intent coverage checks.
        val koreViewModel = declaration.koreViewModelType()
        if (koreViewModel == null) {
            logger.error(
                message = "@KoreModel $name must extend KoreViewModel",
                symbol = declaration,
            )
            return null
        }
        val intentDeclaration = koreViewModel.arguments
            .getOrNull(index = 1)
            ?.type
            ?.resolve()
            ?.declaration as? KSClassDeclaration
        if (intentDeclaration == null) {
            logger.error(
                message = "Could not read the intent (second type argument of KoreViewModel) of $name",
                symbol = declaration,
            )
            return null
        }
        if (Modifier.SEALED !in intentDeclaration.modifiers) {
            logger.error(
                message = "Intent ${intentDeclaration.qualifiedName?.asString()} of $name must be sealed",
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
                    message = "Intent ${intent.canonicalName} has multiple @Action handlers in $name",
                    symbol = function,
                )
            }
            valid = false
        }

        // Count intents even on invalid functions to avoid reporting their actions as missing.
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
                message = "Missing @Action for intent $intent in $name",
                symbol = declaration,
            )
            valid = false
        }
        coverage.redundant.forEach { intent ->
            val function = actions.firstOrNull { it.first.intent.canonicalName == intent }?.second
            logger.error(
                message = "The @Action for $intent would never be called because " +
                    "an @Action on an enclosing sealed type already handles it",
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

    /** The intents named by the `@Action` on [this], one or more via `vararg`. */
    private fun KSFunctionDeclaration.actionIntents(): List<KSClassDeclaration> =
        findAnnotation(fqn = KoreNames.ACTION)?.classArguments(name = "intents").orEmpty()

    private fun KSAnnotation.classArguments(name: String): List<KSClassDeclaration> {
        val value = argument(name = name)
        val types = (value as? List<*>) ?: listOfNotNull(element = value)
        return types.mapNotNull { (it as? KSType)?.declaration?.expandedDeclaration() as? KSClassDeclaration }
    }

    /** An `@Action` produces one [ActionSpec] per named intent. */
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
                message = "@Action $name must be public (neither internal nor private) because generated code calls it",
                symbol = function,
            )
            valid = false
        }
        if (function.extensionReceiver != null || function.typeParameters.isNotEmpty()) {
            logger.error(
                message = "@Action $name cannot be an extension or generic",
                symbol = function,
            )
            valid = false
        }

        if (function.reportContextParameters(
                label = "@Action $name",
                logger = logger,
            )
        ) {
            valid = false
        }

        val actionIntents = function.actionIntents()
        if (actionIntents.isEmpty()) {
            logger.error(
                message = "@Action $name does not specify an intent",
                symbol = function,
            )
            return null
        }
        val rootName = intentDeclaration.qualifiedName?.asString()
        actionIntents.forEach { actionIntent ->
            if (!actionIntent.isOrExtends(qualifiedName = rootName)) {
                logger.error(
                    message = "${actionIntent.qualifiedName?.asString()} in @Action $name " +
                        "is not an intent of $rootName",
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
                message = "@Action $name allows only one Navigator",
                symbol = function,
            )
            valid = false
        }
        navigatorParameters.singleOrNull()?.let { parameter ->
            if (parameter.type.resolve().isMarkedNullable) {
                logger.error(
                    message = "The Navigator of @Action $name cannot be nullable",
                    symbol = parameter,
                )
                valid = false
            }
            if (parameter.isVararg) {
                logger.error(
                    message = "The Navigator of @Action $name cannot be vararg",
                    symbol = parameter,
                )
                valid = false
            }
            if (parameters.last() != parameter) {
                logger.error(
                    message = "The Navigator of @Action $name must follow the intent",
                    symbol = parameter,
                )
                valid = false
            }
        }
        if (intentParameters.size > 1) {
            logger.error(
                message = "@Action $name takes the intent or no argument, with an optional trailing Navigator",
                symbol = function,
            )
            valid = false
        }
        intentParameters.singleOrNull()?.let { parameter ->
            val type = parameter.type.resolve()
            val typeName = type.declaration.qualifiedName?.asString()
            // Generated code passes the intent with the type of its when branch. The parameter must have that type
            // or a common supertype for actions naming multiple intents.
            if (type.isMarkedNullable || !actionIntents.all { it.isOrExtends(qualifiedName = typeName) }) {
                val expected = actionIntents.singleOrNull()?.qualifiedName?.asString()
                    ?: "a common supertype of ${actionIntents.joinToString { it.simpleName.asString() }}"
                logger.error(
                    message = "The parameter of @Action $name must be $expected",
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
                        message = "Type ${type.displayName()} for $argument in @Action $name " +
                            "must be accessible from the generated dispatch code",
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
                    message = "Route ${route.displayName()} in navigatesTo on @Action $name " + "must be @Serializable",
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

    /** The sealed intent hierarchy, tracking the files that declare each subtype. */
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
                message = "[Kore] Missing kotlinx-serialization-json in the module of ${root.displayName()}. " +
                    "Dispatch by type and JSON is disabled.",
                symbol = root,
            )
        } else if (missing.size < required.size) {
            logger.warn(
                message = "[Kore] Intent hierarchy ${root.displayName()} is partially serializable. " +
                    "Missing @Serializable on ${missing.joinToString { it.displayName() }}. " +
                    "Dispatch by type and JSON is disabled.",
                symbol = root,
            )
        }
        return false
    }
}
