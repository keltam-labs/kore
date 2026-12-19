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
                KoreNames.KORE_THEME,
                inDepth = true,
            ).filterIsInstance<KSFunctionDeclaration>()
            .toList()
        for (theme in themes) {
            if (themes.size > 1) {
                logger.error("Solo se admite un @KoreTheme por módulo", theme)
            }
            if (theme.findAnnotation(COMPOSABLE) == null) {
                logger.error("@KoreTheme requiere una función @Composable", theme)
            }
            if (theme.parentDeclaration != null) {
                logger.error("@KoreTheme requiere una función de nivel superior", theme)
            }
            if (theme.getVisibility() != Visibility.PUBLIC) {
                logger.error("@KoreTheme requiere una función pública", theme)
            }
            if (theme.extensionReceiver != null) {
                logger.error("@KoreTheme no admite receptor", theme)
            }
            if (theme.typeParameters.isNotEmpty()) {
                logger.error("@KoreTheme no admite parámetros de tipo", theme)
            }
            theme.reportOverloads("@KoreTheme", resolver, logger)
            theme.reportContextParameters("@KoreTheme", logger)
            val content = theme.parameters.lastOrNull()
            if (content == null || content.name?.asString() != "content" || !content.isComposableContent()) {
                logger.error("@KoreTheme requiere content: @Composable () -> Unit como último parámetro", theme)
            }
            for (parameter in theme.parameters.dropLast(1)) {
                if (!parameter.hasDefault) {
                    logger.error("@KoreTheme requiere valores por defecto antes de content", parameter)
                }
            }
        }
    }
}
