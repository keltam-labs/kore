package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.Modifier

/** Valida la llamada que Koin hace a una función proveedora, independientemente de su retorno. */
internal fun KSFunctionDeclaration.isValidKoinProvider(
    label: String,
    logger: TrackingLogger,
): Boolean {
    var valid = !reportContextParameters(
        label = label,
        logger = logger,
    )
    if (parentDeclaration != null || qualifiedName == null) {
        logger.error(
            message = "$label debe ser una función de primer nivel",
            symbol = this,
        )
        valid = false
    }
    if (!isVisibleInModule()) {
        logger.error(
            message = "$label debe ser pública o internal: la llama el módulo de Koin generado",
            symbol = this,
        )
        valid = false
    }
    if (extensionReceiver != null || typeParameters.isNotEmpty()) {
        logger.error(
            message = "$label no puede ser de extensión ni genérica",
            symbol = this,
        )
        valid = false
    }
    if (Modifier.SUSPEND in modifiers) {
        logger.error(
            message = "$label no puede ser suspend: Koin la llama desde un bloque sin suspensión",
            symbol = this,
        )
        valid = false
    }
    return valid
}
