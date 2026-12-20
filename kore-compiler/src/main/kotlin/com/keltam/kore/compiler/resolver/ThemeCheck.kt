package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.Visibility
import com.keltam.kore.compiler.KoreNames

/** Checks that the CLI can invoke the theme from another module with a single trailing lambda. */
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
                    message = "Only one @KoreTheme is allowed per module",
                    symbol = theme,
                )
            }
            if (theme.findAnnotation(fqn = COMPOSABLE) == null) {
                logger.error(
                    message = "@KoreTheme requires a @Composable function",
                    symbol = theme,
                )
            }
            if (theme.parentDeclaration != null) {
                logger.error(
                    message = "@KoreTheme requires a top-level function",
                    symbol = theme,
                )
            }
            if (theme.getVisibility() != Visibility.PUBLIC) {
                logger.error(
                    message = "@KoreTheme requires a public function",
                    symbol = theme,
                )
            }
            if (theme.extensionReceiver != null) {
                logger.error(
                    message = "@KoreTheme does not allow a receiver",
                    symbol = theme,
                )
            }
            if (theme.typeParameters.isNotEmpty()) {
                logger.error(
                    message = "@KoreTheme does not allow type parameters",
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
                    message = "@KoreTheme requires content: @Composable () -> Unit as the last parameter",
                    symbol = theme,
                )
            }
            for (parameter in theme.parameters.dropLast(n = 1)) {
                if (!parameter.hasDefault) {
                    logger.error(
                        message = "@KoreTheme requires default values before content",
                        symbol = parameter,
                    )
                }
            }
        }
    }
}
