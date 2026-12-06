package com.gucodero.kore.compiler.resolver

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.gucodero.kore.compiler.KoreNames
import com.gucodero.kore.compiler.model.ApiSpec
import com.gucodero.kore.compiler.model.KtorfitInstanceSpec
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ksp.toClassName

/** Una `@Api` validada y la interfaz donde se declaró. */
internal data class ResolvedApi(val spec: ApiSpec, val declaration: KSClassDeclaration)

/** Una `@KtorfitInstance` validada y la función donde se declaró. */
internal data class ResolvedKtorfitInstance(val spec: KtorfitInstanceSpec, val declaration: KSFunctionDeclaration)

/** Las `@Api` y las `@KtorfitInstance` del módulo Gradle, validadas. Lo que no valida se reporta y se omite. */
internal object KtorfitResolver {

    /**
     * Las clases anotadas con `@Api` o con un alias: una anotación propia que lleva `@Api`. El alias puede venir de
     * otro módulo Gradle, así que se reconoce leyendo, en cada anotación de cada clase, si su declaración lleva `@Api`
     * (que tiene retención binaria). Las clases de anotación con `@Api` son la definición de un alias, no una `@Api`.
     */
    fun apis(symbols: List<KSAnnotated>, logger: TrackingLogger): List<ResolvedApi> =
        symbols.filterIsInstance<KSClassDeclaration>()
            .filter { it.classKind != ClassKind.ANNOTATION_CLASS }
            .mapNotNull { declaration -> api(declaration, logger) }
            .toList()

    fun instances(symbols: List<KSAnnotated>, resolver: Resolver, logger: TrackingLogger): List<ResolvedKtorfitInstance> =
        symbols.filter { it.findAnnotation(KoreNames.KTORFIT_INSTANCE) != null }
            .mapNotNull { symbol ->
                if (symbol is KSFunctionDeclaration) {
                    instance(symbol, resolver, logger)
                } else {
                    logger.error("@KtorfitInstance va sobre una función que devuelve Ktorfit", symbol)
                    null
                }
            }
            .toList()

    /** Las `@Api` y `@KtorfitInstance` del módulo, sin validar: para reportar que falta el punto de entrada. */
    fun annotatedSymbols(resolver: Resolver): List<KSAnnotated> =
        resolver.sourceClasses()
            .filter { declaration -> declaration.classKind != ClassKind.ANNOTATION_CLASS && declaration.apiAnnotations().any() }
            .toList() + resolver.getSymbolsWithAnnotation(KoreNames.KTORFIT_INSTANCE).toList()

    private fun api(declaration: KSClassDeclaration, logger: TrackingLogger): ResolvedApi? {
        val annotations = declaration.apiAnnotations().toList()
        if (annotations.isEmpty()) return null
        val name = declaration.qualifiedName?.asString()
        if (annotations.size > 1) {
            logger.error("$name lleva ${annotations.size} anotaciones de @Api (@Api o un alias): una interfaz lleva una sola", declaration)
            return null
        }
        if (declaration.classKind != ClassKind.INTERFACE) {
            logger.error("@Api $name debe ser una interfaz de Ktorfit", declaration)
            return null
        }
        if (declaration.parentDeclaration != null) {
            logger.error(
                "@Api $name debe ser de primer nivel: Ktorfit la crea con create${declaration.simpleName.asString()}() en su paquete",
                declaration,
            )
            return null
        }
        if (!declaration.isVisibleInModule()) {
            logger.error("@Api $name debe ser pública o internal: la usa el módulo de Koin generado", declaration)
            return null
        }
        val ktorfit = annotations.single().argument("ktorfit") as? String
        return ResolvedApi(ApiSpec(api = declaration.toClassName(), ktorfit = ktorfit?.takeIf { it.isNotBlank() }), declaration)
    }

    private fun instance(
        function: KSFunctionDeclaration,
        resolver: Resolver,
        logger: TrackingLogger,
    ): ResolvedKtorfitInstance? {
        val name = function.qualifiedName?.asString() ?: function.simpleName.asString()
        var valid = true
        if (function.parentDeclaration != null) {
            logger.error("@KtorfitInstance $name debe ser una función de primer nivel", function)
            valid = false
        }
        if (!function.isVisibleInModule()) {
            logger.error("@KtorfitInstance $name debe ser pública o internal: la llama el módulo de Koin generado", function)
            valid = false
        }
        if (function.extensionReceiver != null || function.typeParameters.isNotEmpty()) {
            logger.error("@KtorfitInstance $name no puede ser de extensión ni genérica", function)
            valid = false
        }
        val returnType = function.returnType?.resolve()
        if (returnType == null || returnType.isMarkedNullable ||
            returnType.declaration.qualifiedName?.asString() != KoreNames.KTORFIT.canonicalName
        ) {
            logger.error("@KtorfitInstance $name debe devolver Ktorfit", function)
            valid = false
        }
        if (!valid || function.reportOverloads("@KtorfitInstance $name", resolver, logger)) return null

        val instanceName = function.findAnnotation(KoreNames.KTORFIT_INSTANCE)?.argument("name") as? String
        val spec = KtorfitInstanceSpec(
            function = MemberName(function.packageName.asString(), function.simpleName.asString()),
            name = instanceName?.takeIf { it.isNotBlank() },
            params = function.parameters.filterNot { it.hasDefault }.map(::injectedParamOf),
        )
        return ResolvedKtorfitInstance(spec, function)
    }

    /** Las anotaciones de esta clase que aportan una `@Api`: la misma `@Api`, o la que lleva un alias. */
    private fun KSClassDeclaration.apiAnnotations(): Sequence<KSAnnotation> =
        annotations.mapNotNull { annotation ->
            val type = annotation.annotationType.resolve().declaration.expandedDeclaration() as? KSClassDeclaration ?: return@mapNotNull null
            if (type.qualifiedName?.asString() == KoreNames.API) annotation else type.findAnnotation(KoreNames.API)
        }
}
