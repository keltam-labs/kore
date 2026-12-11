package com.gucodero.kore.compiler.resolver

import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.gucodero.kore.compiler.KoreNames

/** Las anotaciones que registran esta declaración, incluidos los alias de API y las fuentes propias. */
internal fun KSDeclaration.registrationAnnotations(): List<String> =
    annotations.mapNotNull { annotation ->
        val type = annotation.annotationType.resolve().declaration.expandedDeclaration()
        val qualified = type.qualifiedName?.asString()
        when {
            qualified in directRegistrations -> "@${type.simpleName.asString()}"
            this is KSClassDeclaration && classKind != ClassKind.ANNOTATION_CLASS &&
                (qualified == KoreNames.API || type.findAnnotation(KoreNames.API) != null) ->
                "@${type.simpleName.asString()}"
            this is KSClassDeclaration && type.findAnnotation(KoreNames.DATA_SOURCE) != null -> "@${type.simpleName.asString()}"
            else -> null
        }
    }.toList()

private val directRegistrations = setOf(
    "$NAVIGATION_PACKAGE.KoreGuard",
    KoreNames.KORE_MODEL, KoreNames.USE_CASE, KoreNames.REPOSITORY, KoreNames.SINGLE, KoreNames.FACTORY, KoreNames.KTORFIT_INSTANCE,
    KoreNames.HTTP_CLIENT_INSTANCE,
)

internal fun KSDeclaration.reportRegistrationConflicts(registrations: List<String>, logger: TrackingLogger) {
    if (registrations.size > 1) {
        logger.error("${displayName()} lleva más de una anotación de registro de Kore: ${registrations.joinToString()}", this)
    }
    if (registrations.isEmpty()) return

    if (findAnnotation(KoreNames.KORE_MODEL) == null && hasKoinViewModel()) {
        reportDoubleRegistration(registrations, "KoinViewModel", logger)
    }
    if (findAnnotation(KoreNames.KOIN_SINGLE) != null) reportDoubleRegistration(registrations, "Single", logger)
    if (findAnnotation(KoreNames.KOIN_FACTORY) != null) reportDoubleRegistration(registrations, "Factory", logger)
}

internal fun KSDeclaration.hasKoinViewModel(): Boolean =
    annotations.any { annotation ->
        val type = annotation.annotationType.resolve()
        if (type.isError) {
            annotation.shortName.asString() == "KoinViewModel"
        } else {
            val name = type.declaration.expandedDeclaration().qualifiedName?.asString()
            name == KoreNames.KOIN_VIEW_MODEL || name == KoreNames.KOIN_CORE_VIEW_MODEL
        }
    }

private fun KSDeclaration.reportDoubleRegistration(registrations: List<String>, annotation: String, logger: TrackingLogger) {
    logger.error(
        "${displayName()} tiene ${registrations.joinToString()} de Kore y @$annotation de Koin Annotations: quedaría registrada dos veces en Koin",
        this,
    )
}
