package com.gucodero.kore.compiler.resolver

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Nullability
import com.gucodero.kore.compiler.model.ClientInstanceSpec
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.MemberName

/** Una función validada que crea un cliente para Koin. */
internal data class ResolvedClientInstance(val spec: ClientInstanceSpec, val declaration: KSFunctionDeclaration)

internal object ClientInstanceResolver {
    fun resolve(
        symbols: List<KSAnnotated>,
        resolver: Resolver,
        logger: TrackingLogger,
        annotation: String,
        type: ClassName,
    ): List<ResolvedClientInstance> =
        symbols.filter { it.findAnnotation(annotation) != null }.mapNotNull { symbol ->
            if (symbol is KSFunctionDeclaration) {
                instance(symbol, resolver, logger, annotation, type)
            } else {
                logger.error("@${annotation.substringAfterLast('.')} va sobre una función que devuelve ${type.simpleName}", symbol)
                null
            }
        }

    private fun instance(
        function: KSFunctionDeclaration,
        resolver: Resolver,
        logger: TrackingLogger,
        annotation: String,
        type: ClassName,
    ): ResolvedClientInstance? {
        val name = function.qualifiedName?.asString() ?: function.simpleName.asString()
        val label = "@${annotation.substringAfterLast('.')} $name"
        var valid = true
        if (Modifier.SUSPEND in function.modifiers) {
            logger.error("$label no puede ser suspend: Koin la llama desde un bloque sin suspensión", function)
            valid = false
        }
        if (function.parentDeclaration != null) {
            logger.error("$label debe ser una función de primer nivel", function)
            valid = false
        }
        if (!function.isVisibleInModule()) {
            logger.error("$label debe ser pública o internal: la llama el módulo de Koin generado", function)
            valid = false
        }
        if (function.extensionReceiver != null || function.typeParameters.isNotEmpty()) {
            logger.error("$label no puede ser de extensión ni genérica", function)
            valid = false
        }
        val returnType = function.returnType?.resolve()
        if (returnType == null || returnType.nullability != Nullability.NOT_NULL ||
            returnType.declaration.expandedDeclaration().qualifiedName?.asString() != type.canonicalName
        ) {
            logger.error("$label debe devolver ${type.simpleName}", function)
            valid = false
        }
        if (!valid || function.reportOverloads(label, resolver, logger)) return null

        val instanceName = function.findAnnotation(annotation)?.argument("name") as? String
        val spec = ClientInstanceSpec(
            function = MemberName(function.packageName.asString(), function.simpleName.asString()),
            name = instanceName?.takeIf { it.isNotBlank() },
            params = function.parameters.filterNot { it.hasDefault }.map(::injectedParamOf),
        )
        return ResolvedClientInstance(spec, function)
    }
}
