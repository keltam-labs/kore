package com.gucodero.kore.compiler.resolver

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
import com.gucodero.kore.compiler.model.NavigationBindingHint
import com.gucodero.kore.compiler.model.DefinitionSpec
import com.squareup.kotlinpoet.ksp.toClassName

internal const val NAVIGATION_PACKAGE = "com.gucodero.kore.navigation"

internal fun KSAnnotation.navigationKey(): KSClassDeclaration? =
    (argument("key") as? KSType)?.declaration?.expandedDeclaration() as? KSClassDeclaration

internal fun KSClassDeclaration.isAccessibleNavigationKey(): Boolean =
    classKind == ClassKind.OBJECT && qualifiedName != null &&
        generateSequence<KSDeclaration>(this) { it.parentDeclaration }.all { it.isVisibleInModule() }

internal data class ResolvedNavigationBinding(val key: KSClassDeclaration, val implementation: KSDeclaration, val guard: DefinitionSpec? = null) {
    fun hint(module: String) = NavigationBindingHint(key.displayName(), implementation.displayName(), module)
}

internal object NavigationBindings {
    private const val COMPOSABLE = "androidx.compose.runtime.Composable"
    private val builtins = listOf("Fade", "SlideHorizontal", "SlideVertical", "None").map { "$NAVIGATION_PACKAGE.$it" }

    fun resolve(resolver: Resolver, logger: TrackingLogger): List<ResolvedNavigationBinding> =
        listOf("KoreShell", "KoreTransition", "KoreGuard").flatMap { annotation ->
            val name = "$NAVIGATION_PACKAGE.$annotation"
            resolver.getSymbolsWithAnnotation(name).toList().preferActualDeclarations().mapNotNull { symbol ->
                val declaration = symbol as? KSDeclaration ?: return@mapNotNull null
                val key = declaration.findAnnotation(name)?.navigationKey()
                if (key == null || !key.isAccessibleNavigationKey()) {
                    logger.error("@$annotation necesita una clave de navegación accesible declarada como objeto", symbol)
                    return@mapNotNull null
                }
                if (annotation == "KoreGuard") {
                    val guard = declaration as? KSClassDeclaration
                    if (guard == null || !guard.isOrExtends("$NAVIGATION_PACKAGE.Guard")) {
                        logger.error("@KoreGuard requiere una clase que implemente Guard", symbol)
                        return@mapNotNull null
                    }
                    val params = guard.constructorParams("@KoreGuard", logger) ?: return@mapNotNull null
                    val type = guard.toClassName()
                    val definition = DefinitionSpec(DefinitionSpec.Kind.SINGLE, type, DefinitionSpec.Creation.Constructor(type), params)
                    return@mapNotNull ResolvedNavigationBinding(key, guard, definition)
                }
                val valid = if (annotation == "KoreShell") {
                    val function = declaration as? KSFunctionDeclaration
                    function != null && validShell(function)
                } else {
                    declaration is KSClassDeclaration && declaration.classKind == ClassKind.OBJECT &&
                        declaration.isOrExtends("$NAVIGATION_PACKAGE.NavTransition") &&
                        generateSequence(declaration as KSDeclaration) { it.parentDeclaration }
                            .all { it.isVisibleInModule() }
                }
                if (!valid) {
                    val signature = if (annotation == "KoreShell") {
                        "una función @Composable de nivel superior con content: @Composable () -> Unit y valores por defecto en los otros parámetros"
                    } else "un objeto accesible que implemente NavTransition"
                    logger.error("@$annotation requiere $signature", symbol)
                    return@mapNotNull null
                }
                ResolvedNavigationBinding(key, declaration)
            }
        }

    fun isKey(declaration: KSClassDeclaration): Boolean =
        declaration.isAccessibleNavigationKey() &&
            listOf("KoreGuardKey", "KoreShellKey", "KoreHostKey", "KoreTransitionKey").any {
                declaration.isOrExtends("$NAVIGATION_PACKAGE.$it")
            }

    /** Las claves de un módulo de rutas pueden existir sin que ese módulo ejecute KSP. */
    @OptIn(KspExperimental::class)
    fun publicKeysInGraphPackages(resolver: Resolver, screens: List<ResolvedScreen>): List<KSClassDeclaration> =
        screens.map { it.graph.packageName.asString() }.distinct().flatMap { packageName ->
            resolver.getDeclarationsFromPackage(packageName).filterIsInstance<KSClassDeclaration>()
                .flatMap(::publicClasses).filter(::isKey).toList()
        }

    // KSP no resuelve la visibilidad de entradas enum compiladas. Las claves se declaran como objetos.
    private fun publicClasses(declaration: KSClassDeclaration): Sequence<KSClassDeclaration> =
        if (declaration.classKind == ClassKind.ENUM_ENTRY || declaration.getVisibility() != Visibility.PUBLIC) emptySequence()
        else sequenceOf(declaration) + declaration.declarations.filterIsInstance<KSClassDeclaration>().flatMap(::publicClasses)

    private fun validShell(function: KSFunctionDeclaration): Boolean {
        if (!function.isVisibleInModule() || function.parentDeclaration != null || function.extensionReceiver != null ||
            function.typeParameters.isNotEmpty() || Modifier.SUSPEND in function.modifiers ||
            function.findAnnotation(COMPOSABLE) == null ||
            function.returnType?.resolve()?.declaration?.qualifiedName?.asString() != "kotlin.Unit"
        ) return false
        val content = function.parameters.singleOrNull { it.name?.asString() == "content" } ?: return false
        val type = content.type.resolve()
        val result = type.arguments.singleOrNull()?.type?.resolve()
        val composable = (content.type.annotations + type.annotations).any {
            it.annotationType.resolve().declaration.qualifiedName?.asString() == COMPOSABLE
        }
        return !content.isVararg && !type.isMarkedNullable && composable &&
            type.declaration.expandedDeclaration().qualifiedName?.asString() == "kotlin.Function0" &&
            result?.declaration?.qualifiedName?.asString() == "kotlin.Unit" && !result.isMarkedNullable &&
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
            logger.error("La clave de navegación $key tiene más de una implementación: " +
                entries.joinToString { "${it.implementation} (${it.module})" }, node)
        }
        required.distinct().filter { it !in byKey && it !in builtins }.forEach {
            logger.error("Falta la implementación de la clave de navegación $it", node)
        }
    }
}
