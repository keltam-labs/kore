package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.Nullability
import com.keltam.kore.compiler.KoreNames
import com.keltam.kore.compiler.model.ClientInstanceSpec
import com.squareup.kotlinpoet.MemberName

/** Una función validada que crea un cliente para Koin. */
internal data class ResolvedClientInstance(
    val spec: ClientInstanceSpec,
    val declaration: KSFunctionDeclaration,
)

internal object ClientInstanceResolver {
    fun resolve(
        symbols: List<KSAnnotated>,
        resolver: Resolver,
        logger: TrackingLogger,
    ): List<ResolvedClientInstance> =
        symbols.filter { it.findAnnotation(fqn = KoreNames.HTTP_CLIENT_INSTANCE) != null }.mapNotNull { symbol ->
            if (symbol is KSFunctionDeclaration) {
                instance(
                    function = symbol,
                    resolver = resolver,
                    logger = logger,
                )
            } else {
                logger.error(
                    message = "@HttpClientInstance va sobre una función que devuelve HttpClient",
                    symbol = symbol,
                )
                null
            }
        }

    private fun instance(
        function: KSFunctionDeclaration,
        resolver: Resolver,
        logger: TrackingLogger,
    ): ResolvedClientInstance? {
        val name = function.qualifiedName?.asString() ?: function.simpleName.asString()
        val label = "@HttpClientInstance $name"
        var valid = function.isValidKoinProvider(
            label = label,
            logger = logger,
        )
        val returnType = function.returnType?.resolve()
        if (returnType == null || returnType.nullability != Nullability.NOT_NULL ||
            returnType.declaration
                .expandedDeclaration()
                .qualifiedName
                ?.asString() !=
            KoreNames.HTTP_CLIENT.canonicalName
        ) {
            logger.error(
                message = "$label debe devolver HttpClient",
                symbol = function,
            )
            valid = false
        }
        if (!valid || function.reportOverloads(
                label = label,
                resolver = resolver,
                logger = logger,
            )
        ) {
            return null
        }

        val instanceName = function
            .findAnnotation(
                fqn = KoreNames.HTTP_CLIENT_INSTANCE,
            )?.argument(name = "name") as? String
        if (instanceName.reportBlankQualifier(
                label = "@HttpClientInstance",
                symbol = function,
                logger = logger,
            )
        ) {
            return null
        }
        val spec = ClientInstanceSpec(
            function = MemberName(
                packageName = function.packageName.asString(),
                simpleName = function.simpleName.asString(),
            ),
            name = instanceName?.takeIf { it.isNotEmpty() },
            params = function.parameters.injectedParams(logger = logger) ?: return null,
        )
        return ResolvedClientInstance(
            spec = spec,
            declaration = function,
        )
    }
}
