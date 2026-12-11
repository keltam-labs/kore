package com.gucodero.kore.compiler.resolver

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeAlias
import com.google.devtools.ksp.symbol.KSTypeParameter
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Variance
import com.gucodero.kore.compiler.KoreNames
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ParameterizedTypeName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.STAR
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.WildcardTypeName
import com.squareup.kotlinpoet.ksp.toClassName

internal data class ResolvedDtoMapper(
    val declaration: KSFunctionDeclaration,
    val receiver: TypeName,
    val result: TypeName,
) {
    val member = MemberName(declaration.packageName.asString(), declaration.simpleName.asString())
    val signature: String get() = "${member.canonicalName} ($receiver): $result"
}

internal object DtoMapperResolver {
    fun resolve(resolver: Resolver, logger: TrackingLogger): List<ResolvedDtoMapper> {
        val mappers = resolver.getSymbolsWithAnnotation(KoreNames.DTO_MAPPER, inDepth = true)
            .filterIsInstance<KSFunctionDeclaration>().filter { it.containingFile != null }.toList()
            .preferActualDeclarations().mapNotNull { resolve(it, logger) }
        reportDuplicateResults(mappers, logger)
        return mappers
    }

    private fun resolve(function: KSFunctionDeclaration, logger: TrackingLogger): ResolvedDtoMapper? {
        val label = "@DtoMapper ${function.displayName()}"
        if (function.parentDeclaration != null || function.qualifiedName == null || !function.isVisibleInModule() ||
            function.extensionReceiver == null || function.parameters.isNotEmpty() ||
            function.typeParameters.isNotEmpty() || function.contextParameters.isNotEmpty() ||
            Modifier.SUSPEND in function.modifiers
        ) {
            logger.error("$label debe ser una extensión de primer nivel pública o internal, sin parámetros, genéricos ni suspend", function)
            return null
        }
        val receiver = function.extensionReceiver?.resolve()?.expandedType()
        val result = function.returnType?.resolve()?.expandedType()
        val resultClass = result?.rawClass()
        if (receiver == null || result == null || resultClass == null) {
            logger.error("$label requiere tipos de receptor y retorno resueltos", function)
            return null
        }
        val expectedName = "to${resultClass.simpleName}"
        if (function.simpleName.asString() != expectedName) {
            logger.error("$label debe llamarse $expectedName", function)
            return null
        }
        return ResolvedDtoMapper(function, receiver, result)
    }

    private fun reportDuplicateResults(mappers: List<ResolvedDtoMapper>, logger: TrackingLogger) {
        mappers.groupBy { it.result }.filterValues { it.size > 1 }.forEach { (type, matches) ->
            val candidates = matches.joinToString { it.signature }
            matches.forEach { logger.error("@DtoMapper ambiguo para el retorno $type: $candidates", it.declaration) }
        }
    }
}

internal fun TypeName.rawClass(): ClassName? = when (this) {
    is ClassName -> copy(nullable = false) as ClassName
    is ParameterizedTypeName -> rawType
    else -> null
}

/** Expande los alias con sus argumentos antes de comparar firmas completas. */
internal fun KSType.expandedType(substitutions: Map<KSTypeParameter, TypeName> = emptyMap()): TypeName? {
    if (isError) return null
    val type = when (val classifier = declaration) {
        is KSTypeParameter -> substitutions[classifier]
        is KSTypeAlias -> {
            val arguments = arguments.map { it.type?.resolve()?.expandedType(substitutions) ?: return null }
            classifier.type.resolve().expandedType(substitutions + classifier.typeParameters.zip(arguments))
        }
        is KSClassDeclaration -> {
            val raw = classifier.toClassName()
            val types = arguments.map { argument ->
                if (argument.variance == Variance.STAR) {
                    STAR
                } else {
                    val resolved = argument.type?.resolve()?.expandedType(substitutions) ?: return null
                    when (argument.variance) {
                        Variance.COVARIANT -> WildcardTypeName.producerOf(resolved)
                        Variance.CONTRAVARIANT -> WildcardTypeName.consumerOf(resolved)
                        else -> resolved
                    }
                }
            }
            if (types.isEmpty()) raw else raw.parameterizedBy(types)
        }
        else -> null
    }
    return type?.copy(nullable = type.isNullable || isMarkedNullable)
}
