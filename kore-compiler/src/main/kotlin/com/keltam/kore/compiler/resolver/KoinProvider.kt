package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.Modifier

/** Validates Koin's provider call independently of its return type. */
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
            message = "$label must be a top-level function",
            symbol = this,
        )
        valid = false
    }
    if (!isVisibleInModule()) {
        logger.error(
            message = "$label must be public or internal because the generated Koin module calls it",
            symbol = this,
        )
        valid = false
    }
    if (extensionReceiver != null || typeParameters.isNotEmpty()) {
        logger.error(
            message = "$label cannot be an extension or generic",
            symbol = this,
        )
        valid = false
    }
    if (Modifier.SUSPEND in modifiers) {
        logger.error(
            message = "$label cannot be suspend because Koin calls it from a non-suspending block",
            symbol = this,
        )
        valid = false
    }
    return valid
}
