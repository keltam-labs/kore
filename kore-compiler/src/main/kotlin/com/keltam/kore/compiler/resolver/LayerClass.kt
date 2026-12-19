package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.keltam.kore.compiler.model.DefinitionSpec
import com.keltam.kore.compiler.model.InjectedParamSpec
import com.squareup.kotlinpoet.ksp.toClassName
import com.squareup.kotlinpoet.ksp.toTypeName

/** Comprueba la clase y su constructor antes de registrar la definición en Koin. */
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

/** Valida la forma de una clase que Koin crea llamando a su constructor primario. */
internal fun KSClassDeclaration.validateClassShape(
    annotation: String,
    logger: TrackingLogger,
): Boolean {
    val label = "$annotation ${displayName()}"
    var valid = true
    if (!isConcreteClass()) {
        logger.error(
            message = "$label debe ser una clase concreta",
            symbol = this,
        )
        valid = false
    }
    if (isGenericOrInner()) {
        logger.error(
            message = "$label no puede ser genérica ni inner: Koin la crea con su constructor",
            symbol = this,
        )
        valid = false
    }
    if (!isAccessibleInModule()) {
        logger.error(
            message = "$label debe ser pública o internal: la crea el módulo de Koin generado",
            symbol = this,
        )
        valid = false
    }

    return valid
}

/** Resuelve los parámetros que Koin inyecta en el constructor primario. */
internal fun KSClassDeclaration.primaryConstructorParams(
    annotation: String,
    logger: TrackingLogger,
): List<InjectedParamSpec>? {
    val label = "$annotation ${displayName()}"
    val constructor = primaryConstructor
    if (constructor == null) {
        if (isConcreteClass()) {
            logger.error(
                message = "$label necesita un constructor primario: con él lo crea Koin",
                symbol = this,
            )
        }
        return null
    }
    if (!constructor.isVisibleInModule()) {
        logger.error(
            message = "El constructor de $label debe ser público o internal: lo llama el módulo de Koin generado",
            symbol = constructor,
        )
        return null
    }
    return constructor.parameters.injectedParams(logger = logger)
}

/** Una clase de capa se crea cada vez que alguien la pide. */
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
