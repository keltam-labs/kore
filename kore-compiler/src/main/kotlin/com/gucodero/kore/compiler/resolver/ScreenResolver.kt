package com.gucodero.kore.compiler.resolver

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.gucodero.kore.compiler.KoreNames

internal data class ResolvedScreen(
    val function: KSFunctionDeclaration,
    val parameter: String,
    val viewModel: KSType,
    val route: KSClassDeclaration,
    val graph: KSClassDeclaration,
    val kind: String,
    val description: String,
    val payload: IntentPayload,
    val deepLink: String?,
    val shell: KSClassDeclaration?,
    val noShell: Boolean,
    val transition: KSClassDeclaration?,
    val guards: List<KSClassDeclaration>,
    val driver: Boolean,
)

/** Comprueba que el registro generado pueda resolver el ViewModel e invocar la pantalla. */
internal object ScreenResolver {
    const val ANNOTATION = "com.gucodero.kore.KoreScreen"
    const val MAIN_GRAPH = "com.gucodero.kore.navigation.Main"

    fun resolve(
        symbol: KSAnnotated,
        resolver: Resolver,
        constraints: IntentConstraints,
        logger: TrackingLogger,
    ): ResolvedScreen? {
        val function = symbol as? KSFunctionDeclaration
        if (function == null || function.findAnnotation("androidx.compose.runtime.Composable") == null) {
            logger.error("@KoreScreen requiere una función @Composable", symbol)
            return null
        }
        if (function.parentDeclaration != null || function.extensionReceiver != null ||
            function.typeParameters.isNotEmpty() || !function.isVisibleInModule()
        ) {
            logger.error("@KoreScreen requiere un composable de nivel superior accesible, sin receptor ni parámetros de tipo", function)
            return null
        }
        val viewModels = function.parameters.map { it to it.type.resolve() }.filter { (_, type) ->
            (type.declaration.expandedDeclaration() as? KSClassDeclaration)?.isOrExtends(KoreNames.KORE_VIEW_MODEL) == true
        }
        val (parameter, viewModel) = viewModels.singleOrNull() ?: run {
            logger.error("@KoreScreen requiere exactamente un parámetro KoreViewModel. Se encontraron ${viewModels.size}", function)
            return null
        }
        val model = viewModel.declaration.expandedDeclaration() as KSClassDeclaration
        if (viewModel.isMarkedNullable || parameter.isVararg || !accessible(model)) {
            logger.error("El parámetro KoreViewModel de @KoreScreen debe ser accesible y no anulable", parameter)
            return null
        }
        if (!model.isConcreteClass() || model.findAnnotation(KoreNames.KORE_MODEL) == null) {
            logger.error("El parámetro KoreViewModel de @KoreScreen debe ser una clase concreta con @KoreModel", parameter)
            return null
        }
        function.parameters.filter { it != parameter && !it.hasDefault }.forEach {
            logger.error("El parámetro ${it.name?.asString()} de @KoreScreen necesita un valor por defecto", it)
        }
        val annotation = checkNotNull(function.findAnnotation(ANNOTATION))
        val route = annotation.classArgument("route")
        if (route == null || !accessible(route)) {
            logger.error("La ruta de @KoreScreen debe ser accesible desde el registro generado", function)
            return null
        }
        if (route.findAnnotation("kotlinx.serialization.Serializable") == null) {
            logger.error("La ruta ${route.displayName()} de @KoreScreen debe ser @Serializable", function)
            return null
        }
        if ((route.classKind != ClassKind.OBJECT && !route.isConcreteClass()) || route.isGenericOrInner()) {
            logger.error("La ruta ${route.displayName()} de @KoreScreen debe ser una clase concreta sin genéricos o un objeto", function)
            return null
        }
        val graph = annotation.classArgument("graph")
            ?: resolver.getClassDeclarationByName(resolver.getKSNameFromString(MAIN_GRAPH))
        if (graph == null || graph.classKind != ClassKind.OBJECT || !accessible(graph)) {
            logger.error("El grafo de @KoreScreen debe ser un objeto KoreGraph accesible", function)
            return null
        }
        val kind = when (val value = annotation.argument("kind")) {
            is KSType -> value.declaration.simpleName.asString()
            is KSDeclaration -> value.simpleName.asString()
            else -> value?.toString()?.substringAfterLast('.') ?: "Screen"
        }
        val payload = IntentPayloadResolver(constraints).resolve(route)
        val declaredLink = (annotation.argument("deepLink") as? String).orEmpty()
        val deepLink = declaredLink.takeUnless { it.isEmpty() || it == "!no-link" }
        if (deepLink != null) {
            validateDeepLink(deepLink, payload, function, logger)
        } else if (kind == "Screen" && declaredLink.isEmpty()) {
            val name = route.simpleName.asString().removeSuffix("Route").ifEmpty { "screen" }.pathName()
            val feature = route.packageName.asString().substringAfterLast('.').pathName()
            val suggested = (listOfNotNull(feature.takeIf { it.isNotEmpty() }, name) +
                payload.root.fields.filter { it.required && linkField.matches(it.name) }.map { "{${it.name}}" })
                .joinToString("/")
            logger.error("Falta deepLink en @KoreScreen. Usa deepLink = \"$suggested\" o KoreScreen.NO_LINK", function)
        }
        val shell = navigationKey(function, "InShell", logger)
        if (kind != "Screen" && function.findAnnotation("$NAVIGATION_PACKAGE.WithTransition") != null) {
            logger.error("@WithTransition solo se admite en destinos de tipo Screen", function)
            return null
        }
        val transition = navigationKey(function, "WithTransition", logger)
        val noShell = function.findAnnotation("$NAVIGATION_PACKAGE.NoShell") != null
        if (noShell && function.findAnnotation("$NAVIGATION_PACKAGE.InShell") != null) {
            logger.error("@InShell y @NoShell no se pueden usar en la misma pantalla", function)
        }
        val guards = function.annotations.filter {
            it.annotationType.resolve().declaration.qualifiedName?.asString() == "$NAVIGATION_PACKAGE.Guarded"
        }.mapNotNull { guarded ->
            val key = guarded.navigationKey()
            if (key == null || !key.isAccessibleNavigationKey()) {
                logger.error("@Guarded necesita una clave de guard accesible declarada como objeto", function)
                null
            } else key
        }.toList()
        guards.groupBy { it.qualifiedName?.asString() }.filterValues { it.size > 1 }.keys.forEach {
            logger.error("@Guarded repite la clave $it en la misma pantalla", function)
        }
        return ResolvedScreen(
            function, checkNotNull(parameter.name).asString(), viewModel, route, graph, kind,
            (annotation.argument("description") as? String).orEmpty(), payload, deepLink,
            shell, noShell, transition, guards, annotation.argument("driver") != false,
        )
    }

    private val literalSegment = Regex("[a-zA-Z0-9_~-][a-zA-Z0-9._~-]*")
    private val linkField = Regex("[a-zA-Z0-9_][a-zA-Z0-9_.~-]*")

    private fun String.pathName(): String =
        replace(Regex("([A-Z])([A-Z][a-z])"), "$1-$2")
            .replace(Regex("([a-z0-9])([A-Z])"), "$1-$2").lowercase()
            .replace(Regex("[^a-z0-9]+"), "-").trim('-')

    private fun validateDeepLink(
        pattern: String,
        payload: IntentPayload,
        function: KSFunctionDeclaration,
        logger: TrackingLogger,
    ) {
        val fields = mutableSetOf<String>()
        for (segment in pattern.split('/')) {
            if (literalSegment.matches(segment)) continue
            val field = segment.removeSurrounding("{", "}")
            if (field == segment || !linkField.matches(field) || !fields.add(field)) {
                logger.error("Patrón deepLink inválido: '$pattern'", function)
                return
            }
            if (payload.root.fields.none { it.name == field }) {
                logger.error("El campo '$field' de deepLink no existe en la ruta", function)
            }
        }
        val missing = payload.root.fields.filter { it.required && it.name !in fields }.map { it.name }
        val usable = missing.filter(linkField::matches)
        if (usable.size != missing.size) {
            logger.error("El campo obligatorio de deepLink necesita un nombre serial válido como marcador", function)
        }
        if (usable.isNotEmpty()) {
            val suggested = (listOf(pattern) + usable.map { "{$it}" }).joinToString("/")
            logger.error(
                "Faltan campos obligatorios en el camino de deepLink: ${usable.joinToString()}. Usa deepLink = \"$suggested\"",
                function,
            )
        }
    }

    private fun navigationKey(function: KSFunctionDeclaration, name: String, logger: TrackingLogger): KSClassDeclaration? {
        val annotation = function.findAnnotation("$NAVIGATION_PACKAGE.$name") ?: return null
        val key = annotation.navigationKey()
        if (key == null || !key.isAccessibleNavigationKey()) {
            logger.error("@$name necesita una clave de navegación accesible declarada como objeto", function)
            return null
        }
        return key
    }

    private fun accessible(declaration: KSDeclaration): Boolean =
        generateSequence(declaration) { it.parentDeclaration }.all { it.isVisibleInModule() }

    private fun KSAnnotation.classArgument(name: String): KSClassDeclaration? =
        (argument(name) as? KSType)?.declaration?.expandedDeclaration() as? KSClassDeclaration
}
