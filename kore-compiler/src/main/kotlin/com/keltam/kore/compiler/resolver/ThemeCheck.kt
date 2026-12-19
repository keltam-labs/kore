package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.Visibility
import com.keltam.kore.compiler.KoreNames

/** Comprueba que la CLI puede invocar el tema desde otro módulo con una sola lambda final. */
internal object ThemeCheck {
    fun validate(
        resolver: Resolver,
        logger: TrackingLogger,
    ) {
        val themes = resolver
            .getSymbolsWithAnnotation(
                annotationName = KoreNames.KORE_THEME,
                inDepth = true,
            ).filterIsInstance<KSFunctionDeclaration>()
            .toList()
        for (theme in themes) {
            if (themes.size > 1) {
                logger.error(
                    message = "Solo se admite un @KoreTheme por módulo",
                    symbol = theme,
                )
            }
            if (theme.findAnnotation(fqn = COMPOSABLE) == null) {
                logger.error(
                    message = "@KoreTheme requiere una función @Composable",
                    symbol = theme,
                )
            }
            if (theme.parentDeclaration != null) {
                logger.error(
                    message = "@KoreTheme requiere una función de nivel superior",
                    symbol = theme,
                )
            }
            if (theme.getVisibility() != Visibility.PUBLIC) {
                logger.error(
                    message = "@KoreTheme requiere una función pública",
                    symbol = theme,
                )
            }
            if (theme.extensionReceiver != null) {
                logger.error(
                    message = "@KoreTheme no admite receptor",
                    symbol = theme,
                )
            }
            if (theme.typeParameters.isNotEmpty()) {
                logger.error(
                    message = "@KoreTheme no admite parámetros de tipo",
                    symbol = theme,
                )
            }
            theme.reportOverloads(
                label = "@KoreTheme",
                resolver = resolver,
                logger = logger,
            )
            theme.reportContextParameters(
                label = "@KoreTheme",
                logger = logger,
            )
            val content = theme.parameters.lastOrNull()
            if (content == null || content.name?.asString() != "content" || !content.isComposableContent()) {
                logger.error(
                    message = "@KoreTheme requiere content: @Composable () -> Unit como último parámetro",
                    symbol = theme,
                )
            }
            for (parameter in theme.parameters.dropLast(n = 1)) {
                if (!parameter.hasDefault) {
                    logger.error(
                        message = "@KoreTheme requiere valores por defecto antes de content",
                        symbol = parameter,
                    )
                }
            }
        }
    }
}
