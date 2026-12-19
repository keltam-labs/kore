package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.Modifier

/** Valida la llamada que Koin hace a una función proveedora, independientemente de su retorno. */
internal fun KSFunctionDeclaration.isValidKoinProvider(
    label: String,
    logger: TrackingLogger,
): Boolean {
    var valid = !reportContextParameters(label, logger)
    if (parentDeclaration != null || qualifiedName == null) {
        logger.error("$label debe ser una función de primer nivel", this)
        valid = false
    }
    if (!isVisibleInModule()) {
        logger.error("$label debe ser pública o internal: la llama el módulo de Koin generado", this)
        valid = false
    }
    if (extensionReceiver != null || typeParameters.isNotEmpty()) {
        logger.error("$label no puede ser de extensión ni genérica", this)
        valid = false
    }
    if (Modifier.SUSPEND in modifiers) {
        logger.error("$label no puede ser suspend: Koin la llama desde un bloque sin suspensión", this)
        valid = false
    }
    return valid
}
