package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.keltam.kore.compiler.model.DefinitionSpec
import com.keltam.kore.compiler.model.InjectedParamSpec
import com.squareup.kotlinpoet.ksp.toClassName
import com.squareup.kotlinpoet.ksp.toTypeName

/** Checks the class and constructor before registering the definition in Koin. */
internal fun KSClassDeclaration.constructorParams(
    annotation: String,
    logger: TrackingLogger,
): List<InjectedParamSpec>? {
    val valid = validateClassShape(
        annotation = annotation,
        logger = logger,
    )
    return primaryConstructorParams(
        annotation = annotation,
        logger = logger,
    )?.takeIf { valid }
}

/** Validates the shape of a class that Koin creates through its primary constructor. */
internal fun KSClassDeclaration.validateClassShape(
    annotation: String,
    logger: TrackingLogger,
): Boolean {
    val label = "$annotation ${displayName()}"
    var valid = true
    if (!isConcreteClass()) {
        logger.error(
            message = "$label must be a concrete class",
            symbol = this,
        )
        valid = false
    }
    if (isGenericOrInner()) {
        logger.error(
            message = "$label cannot be generic or inner because Koin calls its constructor",
            symbol = this,
        )
        valid = false
    }
    if (!isAccessibleInModule()) {
        logger.error(
            message = "$label must be public or internal because the generated Koin module instantiates it",
            symbol = this,
        )
        valid = false
    }

    return valid
}

/** Resolves parameters that Koin injects into the primary constructor. */
internal fun KSClassDeclaration.primaryConstructorParams(
    annotation: String,
    logger: TrackingLogger,
): List<InjectedParamSpec>? {
    val label = "$annotation ${displayName()}"
    val constructor = primaryConstructor
    if (constructor == null) {
        if (isConcreteClass()) {
            logger.error(
                message = "$label needs a primary constructor for Koin to instantiate it",
                symbol = this,
            )
        }
        return null
    }
    if (!constructor.isVisibleInModule()) {
        logger.error(
            message = "The constructor of $label must be public or internal because the generated Koin module calls it",
            symbol = constructor,
        )
        return null
    }
    return constructor.parameters.injectedParams(logger = logger)
}

/** Koin creates a fresh layer instance for each request. */
internal fun KSClassDeclaration.factoryDefinition(
    params: List<InjectedParamSpec>,
    registeredType: KSType? = null,
): ResolvedDefinition {
    val implementation = toClassName()
    return ResolvedDefinition(
        spec = DefinitionSpec(
            kind = DefinitionSpec.Kind.FACTORY,
            type = registeredType?.toTypeName() ?: implementation,
            creation = DefinitionSpec.Creation.Constructor(type = implementation),
            params = params,
        ),
        declaration = this,
        registeredTypes = setOf(
            element = registeredType?.declaration?.expandedDeclaration()?.displayName() ?: implementation.canonicalName,
        ),
    )
}
