package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.symbol.KSDeclaration

/** Koin identifica cada registro por su clase (sin argumentos de tipo) y su qualifier. */
internal data class RegistrationKey(
    val type: String,
    val name: String? = null,
)

internal fun reportRegistrationDuplicates(
    registrations: List<Pair<RegistrationKey, KSDeclaration>>,
    clientRegistrations: List<Pair<RegistrationKey, KSDeclaration>>,
    logger: TrackingLogger,
) {
    // La validación de clientes ya reporta los grupos formados solo por sus instancias.
    val generalKeys = registrations.map { it.first }.toSet()
    (registrations + clientRegistrations.filter { it.first in generalKeys })
        .groupBy(
            keySelector = { it.first },
            valueTransform = { it.second },
        ).forEach {
            (key, declarations) ->
            val distinct = declarations.distinct()
            if (distinct.size < 2) {
                return@forEach
            }

            val qualifier = key.name?.let { "con name = \"$it\"" } ?: "sin name"
            distinct.forEach { declaration ->
                val others = distinct.filterNot { it == declaration }.joinToString { it.displayName() }
                logger.error(
                    message = "${declaration.displayName()} y $others registran ${key.type} ($qualifier) " +
                        "en Koin: quedaría solo una",
                    symbol = declaration,
                )
            }
        }
}
