package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.Nullability
import com.keltam.kore.compiler.KoreNames
import com.keltam.kore.compiler.model.DefinitionSpec
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ksp.toClassName
import com.squareup.kotlinpoet.ksp.toTypeName

/** Una definición validada y los tipos por los que Koin la encuentra. */
internal data class ResolvedDefinition(
    val spec: DefinitionSpec,
    val declaration: KSDeclaration,
    val registeredTypes: Set<String>,
)

/** Valida y resuelve las definiciones sin capa de Kore. */
internal object DefinitionResolver {
    fun resolve(
        declaration: KSDeclaration,
        annotation: KSAnnotation,
        resolver: Resolver,
        logger: TrackingLogger,
    ): ResolvedDefinition? {
        val kind = if (annotation.annotationType
                .resolve()
                .declaration
                .expandedDeclaration()
                .displayName() ==
            KoreNames.SINGLE
        ) {
            DefinitionSpec.Kind.SINGLE
        } else {
            DefinitionSpec.Kind.FACTORY
        }
        val label = "@${annotation.shortName.asString()}"
        val name = (annotation.argument(name = "name") as? String)?.takeIf { it.isNotEmpty() }
        if (name.reportBlankQualifier(
                label = label,
                symbol = declaration,
                logger = logger,
            )
        ) {
            return null
        }
        val binds = (annotation.argument(name = "binds") as? List<*>).orEmpty().filterIsInstance<KSType>()

        return when (declaration) {
            is KSClassDeclaration -> resolveClass(
                declaration = declaration,
                annotation = label,
                kind = kind,
                name = name,
                binds = binds,
                logger = logger,
            )
            is KSFunctionDeclaration -> resolveFunction(
                function = declaration,
                annotation = label,
                kind = kind,
                name = name,
                binds = binds,
                resolver = resolver,
                logger = logger,
            )
            else -> null
        }
    }

    private fun resolveClass(
        declaration: KSClassDeclaration,
        annotation: String,
        kind: DefinitionSpec.Kind,
        name: String?,
        binds: List<KSType>,
        logger: TrackingLogger,
    ): ResolvedDefinition? {
        val params = declaration.constructorParams(
            annotation = annotation,
            logger = logger,
        )
        val boundClasses = binds.map { it.declaration.expandedDeclaration() }
        val invalidBinds = boundClasses.filter { type ->
            type !is KSClassDeclaration || type == declaration ||
                !type.asStarProjectedType().isAssignableFrom(that = declaration.asStarProjectedType())
        }
        invalidBinds.forEach { type ->
            logger.error(
                message = "$annotation ${declaration.displayName()}: ${type.displayName()} " +
                    "en binds debe ser un supertipo de la clase",
                symbol = declaration,
            )
        }
        if (params == null || invalidBinds.isNotEmpty()) {
            return null
        }

        val type = declaration.toClassName()
        val sharedTypes = boundClasses.filterIsInstance<KSClassDeclaration>().map { it.toClassName() }.distinct()
        return ResolvedDefinition(
            spec = DefinitionSpec(
                kind = kind,
                type = type,
                creation = DefinitionSpec.Creation.Constructor(type = type),
                params = params,
                binds = sharedTypes,
                name = name,
            ),
            declaration = declaration,
            registeredTypes = (listOf(element = type) + sharedTypes).map { it.canonicalName }.toSet(),
        )
    }

    private fun resolveFunction(
        function: KSFunctionDeclaration,
        annotation: String,
        kind: DefinitionSpec.Kind,
        name: String?,
        binds: List<KSType>,
        resolver: Resolver,
        logger: TrackingLogger,
    ): ResolvedDefinition? {
        val label = "$annotation ${function.displayName()}"
        var valid = function.isValidKoinProvider(
            label = label,
            logger = logger,
        )
        if (binds.isNotEmpty()) {
            logger.error(
                message = "$label no admite binds en una función",
                symbol = function,
            )
            valid = false
        }
        val returnType = function.returnType?.resolve()
        val registeredType = returnType?.declaration?.expandedDeclaration()?.displayName()
        if (returnType == null || returnType.isError || returnType.nullability == Nullability.NULLABLE ||
            registeredType == "kotlin.Unit" || registeredType == "kotlin.Nothing"
        ) {
            logger.error(
                message = "$label debe devolver un tipo resuelto, no nulo y distinto de Unit y Nothing",
                symbol = function,
            )
            valid = false
        }
        if (!valid || returnType == null || registeredType == null) {
            return null
        }
        if (function.reportOverloads(
                label = label,
                resolver = resolver,
                logger = logger,
            )
        ) {
            return null
        }

        val member =
            MemberName(
                packageName = function.packageName.asString(),
                simpleName = function.simpleName.asString(),
            )
        return ResolvedDefinition(
            spec = DefinitionSpec(
                kind = kind,
                type = returnType.toTypeName(),
                creation = DefinitionSpec.Creation.Function(member = member),
                params = function.parameters.injectedParams(logger = logger) ?: return null,
                name = name,
            ),
            declaration = function,
            registeredTypes = setOf(element = registeredType),
        )
    }
}
