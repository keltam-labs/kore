package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.symbol.KSNode
import com.google.devtools.ksp.symbol.KSValueParameter
import com.keltam.kore.compiler.KoreNames
import com.keltam.kore.compiler.model.InjectedParamSpec

/** Solo la cadena vacía representa la ausencia de calificador. */
internal fun String?.reportBlankQualifier(
    label: String,
    symbol: KSNode,
    logger: TrackingLogger,
): Boolean {
    if (isNullOrEmpty() || isNotBlank()) {
        return false
    }
    logger.error(
        message = "$label: el nombre no puede quedar en blanco. Omítelo para el registro sin nombre",
        symbol = symbol,
    )
    return true
}

/** Valida también los nombres de los parámetros que Kotlin completa con su valor por defecto. */
internal fun List<KSValueParameter>.injectedParams(logger: TrackingLogger): List<InjectedParamSpec>? {
    var valid = true
    val params = mapNotNull { parameter ->
        val named = parameter.annotations.firstOrNull { it.shortName.asString() == KoreNames.NAMED_SHORT_NAME }
        val qualifier = (named?.argument(name = "value") ?: named?.arguments?.firstOrNull()?.value) as? String
        if (qualifier.reportBlankQualifier(
                label = "@Named",
                symbol = parameter,
                logger = logger,
            )
        ) {
            valid = false
        }
        if (parameter.hasDefault) {
            return@mapNotNull null
        }
        InjectedParamSpec(
            name = parameter.name!!.asString(),
            qualifier = qualifier?.takeIf { it.isNotEmpty() },
            nullable = parameter.type.resolve().isMarkedNullable,
        )
    }
    return params.takeIf { valid }
}
