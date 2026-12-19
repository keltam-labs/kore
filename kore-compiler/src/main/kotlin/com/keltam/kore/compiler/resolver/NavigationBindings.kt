package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.KspExperimental
import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSNode
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Visibility
import com.keltam.kore.compiler.model.DefinitionSpec
import com.keltam.kore.compiler.model.NavigationBindingHint
import com.squareup.kotlinpoet.ksp.toClassName

internal const val NAVIGATION_PACKAGE = "com.keltam.kore.navigation"

internal fun KSAnnotation.navigationKey(): KSClassDeclaration? =
    (argument(name = "key") as? KSType)?.declaration?.expandedDeclaration() as? KSClassDeclaration

internal fun KSClassDeclaration.isAccessibleNavigationKey(): Boolean =
    classKind == ClassKind.OBJECT && qualifiedName != null &&
        isAccessibleInModule()

internal data class ResolvedNavigationBinding(
    val key: KSClassDeclaration,
    val implementation: KSDeclaration,
    val guard: DefinitionSpec? = null,
) {
    fun hint(module: String) = NavigationBindingHint(
        key = key.displayName(),
        implementation = implementation.displayName(),
        module = module,
    )
}

internal object NavigationBindings {
    private val builtins = listOf("Fade", "SlideHorizontal", "SlideVertical", "None").map { "$NAVIGATION_PACKAGE.$it" }

    fun resolve(
        resolver: Resolver,
        logger: TrackingLogger,
    ): List<ResolvedNavigationBinding> = listOf("KoreShell", "KoreTransition", "KoreGuard").flatMap { annotation ->
        val name = "$NAVIGATION_PACKAGE.$annotation"
        resolver.getSymbolsWithAnnotation(annotationName = name).toList().preferActualDeclarations().mapNotNull {
            symbol ->
            val declaration = symbol as? KSDeclaration ?: return@mapNotNull null
            val key = declaration.findAnnotation(fqn = name)?.navigationKey()
            if (key == null || !key.isAccessibleNavigationKey()) {
                logger.error(
                    message = "@$annotation necesita una clave de navegación accesible declarada como objeto",
                    symbol = symbol,
                )
                return@mapNotNull null
            }
            if (annotation == "KoreGuard") {
                val guard = declaration as? KSClassDeclaration
                if (guard == null || !guard.isOrExtends(qualifiedName = "$NAVIGATION_PACKAGE.Guard")) {
                    logger.error(
                        message = "@KoreGuard requiere una clase que implemente Guard",
                        symbol = symbol,
                    )
                    return@mapNotNull null
                }
                val params =
                    guard.constructorParams(
                        annotation = "@KoreGuard",
                        logger = logger,
                    ) ?: return@mapNotNull null
                val type = guard.toClassName()
                val definition =
                    DefinitionSpec(
                        kind = DefinitionSpec.Kind.SINGLE,
                        type = type,
                        creation = DefinitionSpec.Creation.Constructor(type = type),
                        params = params,
                    )
                return@mapNotNull ResolvedNavigationBinding(
                    key = key,
                    implementation = guard,
                    guard = definition,
                )
            }
            val valid = if (annotation == "KoreShell") {
                val function = declaration as? KSFunctionDeclaration
                if (function?.reportContextParameters(
                        label = "@KoreShell",
                        logger = logger,
                    ) == true
                ) {
                    return@mapNotNull null
                }
                function != null && validShell(function = function)
            } else {
                declaration is KSClassDeclaration && declaration.classKind == ClassKind.OBJECT &&
                    declaration.isOrExtends(qualifiedName = "$NAVIGATION_PACKAGE.NavTransition") &&
                    declaration.isAccessibleInModule()
            }
            if (!valid) {
                val signature = if (annotation == "KoreShell") {
                    "una función @Composable de nivel superior con content: @Composable () -> Unit y valores por defecto en los otros parámetros"
                } else {
                    "un objeto accesible que implemente NavTransition"
                }
                logger.error(
                    message = "@$annotation requiere $signature",
                    symbol = symbol,
                )
                return@mapNotNull null
            }
            ResolvedNavigationBinding(
                key = key,
                implementation = declaration,
            )
        }
    }

    fun isKey(declaration: KSClassDeclaration): Boolean = declaration.isAccessibleNavigationKey() &&
        listOf("KoreGuardKey", "KoreShellKey", "KoreHostKey", "KoreTransitionKey").any {
            declaration.isOrExtends(qualifiedName = "$NAVIGATION_PACKAGE.$it")
        }

    /** Las claves de un módulo de rutas pueden existir sin que ese módulo ejecute KSP. */
    @OptIn(KspExperimental::class)
    fun publicKeysInGraphPackages(
        resolver: Resolver,
        screens: List<ResolvedScreen>,
    ): List<KSClassDeclaration> = screens.map { it.graph.packageName.asString() }.distinct().flatMap { packageName ->
        resolver
            .getDeclarationsFromPackage(packageName = packageName)
            .filterIsInstance<KSClassDeclaration>()
            .flatMap(transform = ::publicClasses)
            .filter(predicate = ::isKey)
            .toList()
    }

    // KSP no resuelve la visibilidad de entradas enum compiladas. Las claves se declaran como objetos.
    private fun publicClasses(declaration: KSClassDeclaration): Sequence<KSClassDeclaration> =
        if (declaration.classKind == ClassKind.ENUM_ENTRY ||
            declaration.getVisibility() != Visibility.PUBLIC
        ) {
            emptySequence()
        } else {
            sequenceOf(element = declaration) +
                declaration.declarations.filterIsInstance<KSClassDeclaration>().flatMap(transform = ::publicClasses)
        }

    private fun validShell(function: KSFunctionDeclaration): Boolean {
        if (!function.isVisibleInModule() || function.parentDeclaration != null || function.extensionReceiver != null ||
            function.typeParameters.isNotEmpty() || Modifier.SUSPEND in function.modifiers ||
            function.findAnnotation(fqn = COMPOSABLE) == null ||
            function.returnType
                ?.resolve()
                ?.declaration
                ?.qualifiedName
                ?.asString() != "kotlin.Unit"
        ) {
            return false
        }
        val content = function.parameters.singleOrNull { it.name?.asString() == "content" } ?: return false
        return content.isComposableContent() &&
            function.parameters.all { it == content || it.hasDefault }
    }

    fun validate(
        bindings: List<NavigationBindingHint>,
        required: List<String>,
        logger: TrackingLogger,
        node: KSNode?,
    ) {
        val byKey = bindings.groupBy { it.key }
        byKey.filter { (key, entries) -> entries.size > 1 || key in builtins }.forEach { (key, entries) ->
            logger.error(
                message = "La clave de navegación $key tiene más de una implementación: " +
                    entries.joinToString { "${it.implementation} (${it.module})" },
                symbol = node,
            )
        }
        required.distinct().filter { it !in byKey && it !in builtins }.forEach {
            logger.error(
                message = "Falta la implementación de la clave de navegación $it",
                symbol = node,
            )
        }
    }
}
