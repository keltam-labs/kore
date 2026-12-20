package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.keltam.kore.compiler.KoreNames

/** Annotations that register this declaration, including custom data sources. */
internal fun KSDeclaration.registrationAnnotations(): List<String> = annotations
    .mapNotNull { annotation ->
        val type = annotation.annotationType
            .resolve()
            .declaration
            .expandedDeclaration()
        val qualified = type.qualifiedName?.asString()
        when {
            qualified in directRegistrations -> "@${type.simpleName.asString()}"
            this is KSClassDeclaration && type.findAnnotation(
                fqn = KoreNames.DATA_SOURCE,
            ) != null -> "@${type.simpleName.asString()}"
            else -> null
        }
    }.toList()

private val directRegistrations = setOf(
    "$NAVIGATION_PACKAGE.KoreGuard",
    KoreNames.KORE_MODEL,
    KoreNames.USE_CASE,
    KoreNames.REPOSITORY,
    KoreNames.SINGLE,
    KoreNames.FACTORY,
    KoreNames.HTTP_CLIENT_INSTANCE,
)

internal fun KSDeclaration.reportRegistrationConflicts(
    registrations: List<String>,
    logger: TrackingLogger,
) {
    if (registrations.size > 1) {
        logger.error(
            message = "${displayName()} has multiple Kore " +
                "registration annotations: ${registrations.joinToString()}",
            symbol = this,
        )
    }
    if (registrations.isEmpty()) {
        return
    }

    if (findAnnotation(fqn = KoreNames.KORE_MODEL) == null && hasKoinViewModel()) {
        reportDoubleRegistration(
            registrations = registrations,
            annotation = "KoinViewModel",
            logger = logger,
        )
    }
    if (findAnnotation(fqn = KoreNames.KOIN_SINGLE) != null) {
        reportDoubleRegistration(
            registrations = registrations,
            annotation = "Single",
            logger = logger,
        )
    }
    if (findAnnotation(fqn = KoreNames.KOIN_FACTORY) != null) {
        reportDoubleRegistration(
            registrations = registrations,
            annotation = "Factory",
            logger = logger,
        )
    }
}

internal fun KSDeclaration.hasKoinViewModel(): Boolean = annotations.any { annotation ->
    val type = annotation.annotationType.resolve()
    if (type.isError) {
        annotation.shortName.asString() == "KoinViewModel"
    } else {
        val name = type.declaration
            .expandedDeclaration()
            .qualifiedName
            ?.asString()
        name == KoreNames.KOIN_VIEW_MODEL || name == KoreNames.KOIN_CORE_VIEW_MODEL
    }
}

private fun KSDeclaration.reportDoubleRegistration(
    registrations: List<String>,
    annotation: String,
    logger: TrackingLogger,
) {
    logger.error(
        message = "${displayName()} has Kore's ${registrations.joinToString()} " +
            "and Koin Annotations' @$annotation, which would register it twice in Koin",
        symbol = this,
    )
}
