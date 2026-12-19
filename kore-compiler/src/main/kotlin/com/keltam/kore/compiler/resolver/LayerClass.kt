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
    val valid = validateClassShape(annotation, logger)
    return primaryConstructorParams(annotation, logger)?.takeIf { valid }
}

/** Valida la forma de una clase que Koin crea llamando a su constructor primario. */
internal fun KSClassDeclaration.validateClassShape(
    annotation: String,
    logger: TrackingLogger,
): Boolean {
    val label = "$annotation ${displayName()}"
    var valid = true
    if (!isConcreteClass()) {
        logger.error("$label debe ser una clase concreta", this)
        valid = false
    }
    if (isGenericOrInner()) {
        logger.error("$label no puede ser genérica ni inner: Koin la crea con su constructor", this)
        valid = false
    }
    if (!isAccessibleInModule()) {
        logger.error("$label debe ser pública o internal: la crea el módulo de Koin generado", this)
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
            logger.error("$label necesita un constructor primario: con él lo crea Koin", this)
        }
        return null
    }
    if (!constructor.isVisibleInModule()) {
        logger.error(
            "El constructor de $label debe ser público o internal: lo llama el módulo de Koin generado",
            constructor,
        )
        return null
    }
    return constructor.parameters.injectedParams(logger)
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
            creation = DefinitionSpec.Creation.Constructor(implementation),
            params = params,
        ),
        declaration = this,
        registeredTypes = setOf(
            registeredType?.declaration?.expandedDeclaration()?.displayName() ?: implementation.canonicalName,
        ),
    )
}
