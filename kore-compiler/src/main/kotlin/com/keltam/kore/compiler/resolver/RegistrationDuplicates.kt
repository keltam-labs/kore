package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.symbol.KSDeclaration

/** Koin identifies each registration by its class without type arguments and its qualifier. */
internal data class RegistrationKey(
    val type: String,
    val name: String? = null,
)

internal fun reportRegistrationDuplicates(
    registrations: List<Pair<RegistrationKey, KSDeclaration>>,
    clientRegistrations: List<Pair<RegistrationKey, KSDeclaration>>,
    logger: TrackingLogger,
) {
    // Client validation already reports groups consisting entirely of client instances.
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

            val qualifier = key.name?.let { "with name = \"$it\"" } ?: "without a name"
            distinct.forEach { declaration ->
                val others = distinct.filterNot { it == declaration }.joinToString { it.displayName() }
                logger.error(
                    message = "${declaration.displayName()} and $others register ${key.type} ($qualifier) " +
                        "in Koin. Only one registration would remain",
                    symbol = declaration,
                )
            }
        }
}
