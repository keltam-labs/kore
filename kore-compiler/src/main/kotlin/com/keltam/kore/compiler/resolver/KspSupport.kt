package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.getAllSuperTypes
import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSNode
import com.google.devtools.ksp.symbol.KSTypeAlias
import com.google.devtools.ksp.symbol.KSValueParameter
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Visibility

/** The annotation matching [fqn] on this symbol, or null. Compares fully qualified names. */
internal fun KSAnnotated.findAnnotation(fqn: String): KSAnnotation? = annotations.firstOrNull {
    it.annotationType
        .resolve()
        .declaration
        .expandedDeclaration()
        .qualifiedName
        ?.asString() == fqn
}

internal fun KSDeclaration.displayName(): String = qualifiedName?.asString() ?: simpleName.asString()

/** Keeps the actual symbol of each KSP expect/actual pair when both are present. */
internal fun <T : KSAnnotated> List<T>.preferActualDeclarations(): List<T> = withoutPairedExpects { symbol ->
    (symbol as? KSDeclaration)?.takeIf { it.isActual }?.findExpects().orEmpty()
}

internal fun <T : Any> List<T>.withoutPairedExpects(expectsOf: (T) -> Sequence<Any>): List<T> {
    val pairedExpects = flatMap { expectsOf(it).asIterable() }.toSet()
    return distinct().filterNot { it in pairedExpects }
}

/** The generated call omits default arguments and uses the function name. */
internal fun KSFunctionDeclaration.reportOverloads(
    label: String,
    resolver: Resolver,
    logger: TrackingLogger,
): Boolean {
    val name = qualifiedName ?: return false
    val declarations = resolver
        .getFunctionDeclarationsByName(
            name = name,
            includeTopLevel = true,
        ).filter { it.parentDeclaration == null }
        .toList()
    val hasOverloads = (declarations + this).preferActualDeclarations().size > 1
    if (hasOverloads) {
        logger.error(
            message = "$label is overloaded. Kore calls it by name " +
                "and cannot select the annotated overload. Rename it",
            symbol = this,
        )
    }
    return hasOverloads
}

internal fun KSDeclaration.isVisibleInModule(): Boolean =
    getVisibility().let { it == Visibility.PUBLIC || it == Visibility.INTERNAL }

internal fun KSClassDeclaration.isConcreteClass(): Boolean =
    classKind == ClassKind.CLASS && Modifier.ABSTRACT !in modifiers && Modifier.SEALED !in modifiers

internal fun KSClassDeclaration.isGenericOrInner(): Boolean = typeParameters.isNotEmpty() || Modifier.INNER in modifiers

/** Module classes, including nested classes. Their annotations may come from the classpath. */
internal fun Resolver.sourceClasses(): Sequence<KSClassDeclaration> =
    getAllFiles().flatMap { it.declarations.filterIsInstance<KSClassDeclaration>() }.flatMap { it.withNested() }

private fun KSClassDeclaration.withNested(): Sequence<KSClassDeclaration> =
    sequenceOf(element = this) + declarations.filterIsInstance<KSClassDeclaration>().flatMap { it.withNested() }

/** The classifier of a type after following aliases to its declaration. */
internal tailrec fun KSDeclaration.expandedDeclaration(): KSDeclaration =
    if (this is KSTypeAlias) type.resolve().declaration.expandedDeclaration() else this

internal fun KSAnnotation.argument(name: String): Any? = arguments.firstOrNull { it.name?.asString() == name }?.value

/**
 * A [KSPLogger] that tracks errors. Resolvers report all errors against their exact symbols in one round. Any error
 * prevents code generation.
 */
internal class TrackingLogger(
    private val delegate: KSPLogger,
) : KSPLogger by delegate {
    var hasErrors: Boolean = false
        private set

    override fun error(
        message: String,
        symbol: KSNode?,
    ) {
        hasErrors = true
        delegate.error(
            message = "[Kore] $message",
            symbol = symbol,
        )
    }
}

internal fun KSClassDeclaration.isOrExtends(qualifiedName: String?): Boolean =
    this.qualifiedName?.asString() == qualifiedName ||
        getAllSuperTypes().any {
            it.declaration
                .expandedDeclaration()
                .qualifiedName
                ?.asString() == qualifiedName
        }

/** Generated code needs access to both the declaration and its containers. */
internal fun KSDeclaration.isAccessibleInModule(): Boolean =
    generateSequence(seed = this) { it.parentDeclaration }.all { it.isVisibleInModule() }

/** Generated calls supply no context parameters. */
internal fun KSFunctionDeclaration.reportContextParameters(
    label: String,
    logger: TrackingLogger,
): Boolean {
    if (contextParameters.isEmpty()) {
        return false
    }
    logger.error(
        message = "$label does not support context parameters",
        symbol = this,
    )
    return true
}

internal const val COMPOSABLE = "androidx.compose.runtime.Composable"

internal fun KSValueParameter.isComposableContent(): Boolean {
    val resolved = type.resolve()
    val result = resolved.arguments
        .singleOrNull()
        ?.type
        ?.resolve()
    val composable = (type.annotations + resolved.annotations).any {
        it.annotationType
            .resolve()
            .declaration.qualifiedName
            ?.asString() == COMPOSABLE
    }
    return !isVararg && !resolved.isMarkedNullable && composable &&
        resolved.declaration
            .expandedDeclaration()
            .qualifiedName
            ?.asString() == "kotlin.Function0" &&
        result?.declaration?.qualifiedName?.asString() == "kotlin.Unit" && !result.isMarkedNullable
}
