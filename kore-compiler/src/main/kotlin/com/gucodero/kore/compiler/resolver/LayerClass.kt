package com.gucodero.kore.compiler.resolver

import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.gucodero.kore.compiler.model.DefinitionSpec
import com.gucodero.kore.compiler.model.InjectedParamSpec
import com.squareup.kotlinpoet.ksp.toClassName
import com.squareup.kotlinpoet.ksp.toTypeName

/** Valida la forma de una clase que Koin crea llamando a su constructor primario. */
internal fun KSClassDeclaration.constructorParams(annotation: String, logger: TrackingLogger): List<InjectedParamSpec>? {
    val label = "$annotation ${displayName()}"
    var valid = true
    val concrete = isConcreteClass()
    if (!concrete) {
        logger.error("$label debe ser una clase concreta", this)
        valid = false
    }
    if (isGenericOrInner()) {
        logger.error("$label no puede ser genérica ni inner: Koin la crea con su constructor", this)
        valid = false
    }
    if (generateSequence<KSDeclaration>(this) { it.parentDeclaration }.any { !it.isVisibleInModule() }) {
        logger.error("$label debe ser pública o internal: la crea el módulo de Koin generado", this)
        valid = false
    }

    val constructor = primaryConstructor
    if (constructor == null) {
        if (concrete) logger.error("$label necesita un constructor primario: con él lo crea Koin", this)
        return null
    }
    if (!constructor.isVisibleInModule()) {
        logger.error("El constructor de $label debe ser público o internal: lo llama el módulo de Koin generado", constructor)
        valid = false
    }
    return if (valid) constructor.parameters.filterNot { it.hasDefault }.map(::injectedParamOf) else null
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
        registeredTypes = setOf(registeredType?.declaration?.expandedDeclaration()?.displayName() ?: implementation.canonicalName),
    )
}
