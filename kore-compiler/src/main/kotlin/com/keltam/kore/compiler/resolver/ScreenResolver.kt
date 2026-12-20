package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.Modifier
import com.keltam.kore.compiler.KoreNames

internal data class ResolvedScreen(
    val function: KSFunctionDeclaration,
    val viewModel: KSClassDeclaration,
    val route: KSClassDeclaration,
    val graph: KSClassDeclaration,
    val kind: String,
    val payload: IntentPayload,
    val deepLink: String?,
    val shell: KSClassDeclaration?,
    val noShell: Boolean,
    val transition: KSClassDeclaration?,
    val guards: List<KSClassDeclaration>,
    val driver: Boolean,
) {
    val description: String get() = payload.root.description
}

/** Checks that the generated registry can resolve the ViewModel and invoke the screen. */
internal object ScreenResolver {
    const val ANNOTATION = "com.keltam.kore.KoreScreen"
    const val MAIN_GRAPH = "com.keltam.kore.navigation.Main"

    fun resolve(
        symbol: KSAnnotated,
        resolver: Resolver,
        constraints: IntentConstraints,
        logger: TrackingLogger,
    ): ResolvedScreen? {
        val function = symbol as? KSFunctionDeclaration
        if (function == null || function.findAnnotation(fqn = "androidx.compose.runtime.Composable") == null) {
            logger.error(
                message = "@KoreScreen requires a @Composable function",
                symbol = symbol,
            )
            return null
        }
        if (function.reportContextParameters(
                label = "@KoreScreen",
                logger = logger,
            )
        ) {
            return null
        }
        if (function.parentDeclaration != null || function.extensionReceiver != null ||
            function.typeParameters.isNotEmpty() || !function.isVisibleInModule()
        ) {
            logger.error(
                message = "@KoreScreen requires an accessible top-level composable " +
                    "without a receiver or type parameters",
                symbol = function,
            )
            return null
        }
        if (function.reportOverloads(
                label = "@KoreScreen",
                resolver = resolver,
                logger = logger,
            )
        ) {
            return null
        }
        val name = function.simpleName.asString()
        val base = name.removeSuffix(suffix = "Screen")
        if (base == name || base.isEmpty()) {
            logger.error(
                message = "@KoreScreen requires a name of the form <X>Screen with a nonempty base",
                symbol = function,
            )
            return null
        }
        val hasModelParameter = function.parameters.any {
            val type = it.type
                .resolve()
                .declaration
                .expandedDeclaration()
            (type as? KSClassDeclaration)?.isOrExtends(qualifiedName = KoreNames.KORE_VIEW_MODEL) == true
        }
        if (hasModelParameter) {
            logger.error(
                message = "@KoreScreen does not accept KoreViewModel parameters. Kore resolves the ViewModel by name",
                symbol = function,
            )
            return null
        }
        val packageName = function.packageName.asString()
        val modelName = if (packageName.isEmpty()) "${base}ViewModel" else "$packageName.${base}ViewModel"
        val model = resolver.getClassDeclarationByName(name = resolver.getKSNameFromString(name = modelName))
        if (model == null) {
            logger.error(
                message = "Could not find $modelName. Declare the ViewModel in the same package as $name",
                symbol = function,
            )
            return null
        }
        if (!model.isAccessibleInModule() || (model.containingFile == null && Modifier.INTERNAL in model.modifiers)) {
            logger.error(
                message = "ViewModel $modelName must be accessible from the generated registry",
                symbol = function,
            )
            return null
        }
        if (!model.isConcreteClass() || model.isGenericOrInner() ||
            !model.isOrExtends(qualifiedName = KoreNames.KORE_VIEW_MODEL)
        ) {
            logger.error(
                message = "$modelName must be a concrete, non-generic class extending KoreViewModel",
                symbol = function,
            )
            return null
        }
        if (model.findAnnotation(fqn = KoreNames.KORE_MODEL) == null) {
            logger.error(
                message = "Missing @KoreModel on $modelName",
                symbol = function,
            )
            return null
        }
        function.parameters.filterNot { it.hasDefault }.forEach {
            logger.error(
                message = "@KoreScreen parameter ${it.name?.asString()} needs a default value",
                symbol = it,
            )
        }
        val annotation = checkNotNull(value = function.findAnnotation(fqn = ANNOTATION))
        val route = annotation.classArgument(name = "route")
        if (route == null || !route.isAccessibleInModule()) {
            logger.error(
                message = "The @KoreScreen route must be accessible from the generated registry",
                symbol = function,
            )
            return null
        }
        if (route.findAnnotation(fqn = KoreNames.SERIALIZABLE) == null) {
            logger.error(
                message = "@KoreScreen route ${route.displayName()} must be @Serializable",
                symbol = function,
            )
            return null
        }
        if ((route.classKind != ClassKind.OBJECT && !route.isConcreteClass()) || route.isGenericOrInner()) {
            logger.error(
                message = "@KoreScreen route ${route.displayName()} " +
                    "must be a concrete, non-generic class or an object",
                symbol = function,
            )
            return null
        }
        val graph = annotation.classArgument(name = "graph")
            ?: resolver.getClassDeclarationByName(name = resolver.getKSNameFromString(name = MAIN_GRAPH))
        if (graph == null || graph.classKind != ClassKind.OBJECT || !graph.isAccessibleInModule()) {
            logger.error(
                message = "The @KoreScreen graph must be an accessible KoreGraph object",
                symbol = function,
            )
            return null
        }
        val kind = when (val value = annotation.argument(name = "kind")) {
            is KSType -> value.declaration.simpleName.asString()
            is KSDeclaration -> value.simpleName.asString()
            else -> value?.toString()?.substringAfterLast(delimiter = '.') ?: "Screen"
        }
        val payload = IntentPayloadResolver(constraints = constraints).resolve(declaration = route)
        val declaredLink = (annotation.argument(name = "deepLink") as? String).orEmpty()
        val deepLink = declaredLink.takeUnless { it.isEmpty() || it == "!no-link" }
        if (deepLink != null) {
            validateDeepLink(
                pattern = deepLink,
                payload = payload,
                function = function,
                logger = logger,
            )
        } else if (kind == "Screen" && declaredLink.isEmpty()) {
            val name = route.simpleName
                .asString()
                .removeSuffix(suffix = "Route")
                .ifEmpty { "screen" }
                .pathName()
            val feature = route.packageName
                .asString()
                .substringAfterLast(delimiter = '.')
                .pathName()
            val suggested = (
                listOfNotNull(feature.takeIf { it.isNotEmpty() }, name) +
                    payload.root.fields
                        .filter { it.required && linkField.matches(input = it.name) }
                        .map { "{${it.name}}" }
            ).joinToString(separator = "/")
            logger.error(
                message = "Missing deepLink on @KoreScreen. Use deepLink = \"$suggested\" or KoreScreen.NO_LINK",
                symbol = function,
            )
        }
        val shell = navigationKey(
            function = function,
            name = "InShell",
            logger = logger,
        )
        if (kind != "Screen" && function.findAnnotation(fqn = "$NAVIGATION_PACKAGE.WithTransition") != null) {
            logger.error(
                message = "@WithTransition is only allowed on Screen destinations",
                symbol = function,
            )
            return null
        }
        val transition = navigationKey(
            function = function,
            name = "WithTransition",
            logger = logger,
        )
        val noShell = function.findAnnotation(fqn = "$NAVIGATION_PACKAGE.NoShell") != null
        if (noShell && function.findAnnotation(fqn = "$NAVIGATION_PACKAGE.InShell") != null) {
            logger.error(
                message = "@InShell and @NoShell cannot be used on the same screen",
                symbol = function,
            )
        }
        val guards = function.annotations
            .filter {
                it.annotationType
                    .resolve()
                    .declaration.qualifiedName
                    ?.asString() == "$NAVIGATION_PACKAGE.Guarded"
            }.mapNotNull { guarded ->
                val key = guarded.navigationKey()
                if (key == null || !key.isAccessibleNavigationKey()) {
                    logger.error(
                        message = "@Guarded needs an accessible guard key declared as an object",
                        symbol = function,
                    )
                    null
                } else {
                    key
                }
            }.toList()
        guards.groupBy { it.qualifiedName?.asString() }.filterValues { it.size > 1 }.keys.forEach {
            logger.error(
                message = "@Guarded repeats key $it on the same screen",
                symbol = function,
            )
        }
        return ResolvedScreen(
            function = function,
            viewModel = model,
            route = route,
            graph = graph,
            kind = kind,
            payload = payload,
            deepLink = deepLink,
            shell = shell,
            noShell = noShell,
            transition = transition,
            guards = guards,
            driver = annotation.argument(name = "driver") != false,
        )
    }

    private val literalSegment = Regex(pattern = "[a-zA-Z0-9_~-][a-zA-Z0-9._~-]*")
    private val linkField = Regex(pattern = "[a-zA-Z0-9_][a-zA-Z0-9_.~-]*")

    private fun String.pathName(): String = replace(
        regex = Regex(pattern = "([A-Z])([A-Z][a-z])"),
        replacement = "$1-$2",
    ).replace(
        regex = Regex(pattern = "([a-z0-9])([A-Z])"),
        replacement = "$1-$2",
    ).lowercase()
        .replace(
            regex = Regex(pattern = "[^a-z0-9]+"),
            replacement = "-",
        ).trim('-')

    private fun validateDeepLink(
        pattern: String,
        payload: IntentPayload,
        function: KSFunctionDeclaration,
        logger: TrackingLogger,
    ) {
        val fields = mutableSetOf<String>()
        for (segment in pattern.split('/')) {
            if (literalSegment.matches(input = segment)) {
                continue
            }
            val field = segment.removeSurrounding(
                prefix = "{",
                suffix = "}",
            )
            if (field == segment || !linkField.matches(input = field) || !fields.add(element = field)) {
                logger.error(
                    message = "Invalid deepLink pattern: '$pattern'",
                    symbol = function,
                )
                return
            }
            if (payload.root.fields.none { it.name == field }) {
                logger.error(
                    message = "deepLink field '$field' does not exist on the route",
                    symbol = function,
                )
            }
        }
        val missing = payload.root.fields
            .filter { it.required && it.name !in fields }
            .map { it.name }
        val usable = missing.filter(predicate = linkField::matches)
        if (usable.size != missing.size) {
            logger.error(
                message = "The required deepLink field needs a valid serial name for a placeholder",
                symbol = function,
            )
        }
        if (usable.isNotEmpty()) {
            val suggested = (listOf(element = pattern) + usable.map { "{$it}" }).joinToString(separator = "/")
            logger.error(
                message = "Missing required fields in the deepLink path: ${usable.joinToString()}. " +
                    "Use deepLink = \"$suggested\"",
                symbol = function,
            )
        }
    }

    private fun navigationKey(
        function: KSFunctionDeclaration,
        name: String,
        logger: TrackingLogger,
    ): KSClassDeclaration? {
        val annotation = function.findAnnotation(fqn = "$NAVIGATION_PACKAGE.$name") ?: return null
        val key = annotation.navigationKey()
        if (key == null || !key.isAccessibleNavigationKey()) {
            logger.error(
                message = "@$name needs an accessible navigation key declared as an object",
                symbol = function,
            )
            return null
        }
        return key
    }

    private fun KSAnnotation.classArgument(name: String): KSClassDeclaration? =
        (argument(name = name) as? KSType)?.declaration?.expandedDeclaration() as? KSClassDeclaration
}
