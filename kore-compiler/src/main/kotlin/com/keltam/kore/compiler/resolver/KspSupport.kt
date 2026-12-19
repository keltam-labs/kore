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

/** La anotación [fqn] de este símbolo, o null. Compara por nombre calificado, no solo por nombre corto. */
internal fun KSAnnotated.findAnnotation(fqn: String): KSAnnotation? = annotations.firstOrNull {
    it.annotationType
        .resolve()
        .declaration
        .expandedDeclaration()
        .qualifiedName
        ?.asString() ==
        fqn
}

internal fun KSDeclaration.displayName(): String = qualifiedName?.asString() ?: simpleName.asString()

/** Si ambos símbolos están presentes, conserva el actual para cada par expect/actual de KSP. */
internal fun <T : KSAnnotated> List<T>.preferActualDeclarations(): List<T> = withoutPairedExpects { symbol ->
    (symbol as? KSDeclaration)?.takeIf { it.isActual }?.findExpects().orEmpty()
}

internal fun <T : Any> List<T>.withoutPairedExpects(expectsOf: (T) -> Sequence<Any>): List<T> {
    val pairedExpects = flatMap { expectsOf(it).asIterable() }.toSet()
    return distinct().filterNot { it in pairedExpects }
}

/** La llamada generada omite los argumentos con valor por defecto y usa el nombre de la función. */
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
            message = "$label tiene sobrecargas: Kore la llama por su nombre " +
                "y no puede elegir la anotada. Cámbiale el nombre",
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

/** Las clases del módulo, incluidas las anidadas. Sus anotaciones pueden venir del classpath. */
internal fun Resolver.sourceClasses(): Sequence<KSClassDeclaration> =
    getAllFiles().flatMap { it.declarations.filterIsInstance<KSClassDeclaration>() }.flatMap { it.withNested() }

private fun KSClassDeclaration.withNested(): Sequence<KSClassDeclaration> =
    sequenceOf(element = this) + declarations.filterIsInstance<KSClassDeclaration>().flatMap { it.withNested() }

/** El clasificador de un tipo, siguiendo los alias hasta su declaración. */
internal tailrec fun KSDeclaration.expandedDeclaration(): KSDeclaration =
    if (this is KSTypeAlias) type.resolve().declaration.expandedDeclaration() else this

internal fun KSAnnotation.argument(name: String): Any? = arguments.firstOrNull { it.name?.asString() == name }?.value

/**
 * Un [KSPLogger] que recuerda si se reportó algún error. Los resolutores reportan todos los errores de una vez, contra
 * el símbolo exacto, y el procesador no genera nada si hubo alguno.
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

/** El código generado debe poder acceder tanto a la declaración como a sus contenedores. */
internal fun KSDeclaration.isAccessibleInModule(): Boolean =
    generateSequence(seed = this) { it.parentDeclaration }.all { it.isVisibleInModule() }

/** Las llamadas generadas no proporcionan parámetros de contexto. */
internal fun KSFunctionDeclaration.reportContextParameters(
    label: String,
    logger: TrackingLogger,
): Boolean {
    if (contextParameters.isEmpty()) {
        return false
    }
    logger.error(
        message = "$label no admite parámetros de contexto",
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
