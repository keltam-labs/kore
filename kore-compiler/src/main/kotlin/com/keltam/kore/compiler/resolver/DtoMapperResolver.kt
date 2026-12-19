package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeAlias
import com.google.devtools.ksp.symbol.KSTypeParameter
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Variance
import com.keltam.kore.compiler.KoreNames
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
    val member =
        MemberName(
            packageName = declaration.packageName.asString(),
            simpleName = declaration.simpleName.asString(),
        )
    val signature: String get() = "${member.canonicalName} ($receiver): $result"
}

internal object DtoMapperResolver {
    fun resolve(
        resolver: Resolver,
        logger: TrackingLogger,
    ): List<ResolvedDtoMapper> = resolver
        .getSymbolsWithAnnotation(
            annotationName = KoreNames.DTO_MAPPER,
            inDepth = true,
        ).filterIsInstance<KSFunctionDeclaration>()
        .filter { it.containingFile != null }
        .toList()
        .preferActualDeclarations()
        .mapNotNull {
            resolve(
                function = it,
                logger = logger,
            )
        }

    private fun resolve(
        function: KSFunctionDeclaration,
        logger: TrackingLogger,
    ): ResolvedDtoMapper? {
        val label = "@DtoMapper ${function.displayName()}"
        if (function.parentDeclaration != null || function.qualifiedName == null || !function.isVisibleInModule() ||
            function.extensionReceiver == null || function.parameters.isNotEmpty() ||
            function.typeParameters.isNotEmpty() || function.contextParameters.isNotEmpty() ||
            Modifier.SUSPEND in function.modifiers
        ) {
            logger.error(
                message = "$label debe ser una extensión de primer nivel pública o internal, " +
                    "sin parámetros, genéricos ni suspend",
                symbol = function,
            )
            return null
        }
        val receiver = function.extensionReceiver?.resolve()?.expandedType()
        val result = function.returnType?.resolve()?.expandedType()
        val resultClass = result?.rawClass()
        if (receiver == null || result == null || resultClass == null) {
            logger.error(
                message = "$label requiere tipos de receptor y retorno resueltos",
                symbol = function,
            )
            return null
        }
        val expectedName = "to${resultClass.simpleName}"
        if (function.simpleName.asString() != expectedName) {
            logger.error(
                message = "$label debe llamarse $expectedName",
                symbol = function,
            )
            return null
        }
        return ResolvedDtoMapper(
            declaration = function,
            receiver = receiver,
            result = result,
        )
    }
}

internal fun TypeName.rawClass(): ClassName? = when (this) {
    is ClassName -> copy(nullable = false) as ClassName
    is ParameterizedTypeName -> rawType
    else -> null
}

/** Expande los alias con sus argumentos antes de comparar firmas completas. */
internal fun KSType.expandedType(substitutions: Map<KSTypeParameter, TypeName> = emptyMap()): TypeName? {
    if (isError) {
        return null
    }
    val type = when (val classifier = declaration) {
        is KSTypeParameter -> substitutions[classifier]
        is KSTypeAlias -> {
            val arguments = arguments.map {
                it.type?.resolve()?.expandedType(substitutions = substitutions)
                    ?: return null
            }
            classifier.type.resolve().expandedType(
                substitutions =
                    substitutions + classifier.typeParameters.zip(other = arguments),
            )
        }
        is KSClassDeclaration -> {
            val raw = classifier.toClassName()
            val types = arguments.map { argument ->
                if (argument.variance == Variance.STAR) {
                    STAR
                } else {
                    val resolved = argument.type?.resolve()?.expandedType(substitutions = substitutions) ?: return null
                    when (argument.variance) {
                        Variance.COVARIANT -> WildcardTypeName.producerOf(outType = resolved)
                        Variance.CONTRAVARIANT -> WildcardTypeName.consumerOf(inType = resolved)
                        else -> resolved
                    }
                }
            }
            if (types.isEmpty()) raw else raw.parameterizedBy(typeArguments = types)
        }
        else -> null
    }
    return type?.copy(nullable = type.isNullable || isMarkedNullable)
}
