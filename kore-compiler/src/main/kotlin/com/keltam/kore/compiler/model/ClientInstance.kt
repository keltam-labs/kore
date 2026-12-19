package com.keltam.kore.compiler.model

import com.squareup.kotlinpoet.MemberName

/** Una función que crea un cliente: la instancia por defecto si [name] es nulo, o la de ese nombre. Sus [params] se piden a Koin. */
internal data class ClientInstanceSpec(
    val function: MemberName,
    val name: String?,
    val params: List<InjectedParamSpec>,
)

/** Una instancia declarada: su nombre (`null`, la por defecto) y dónde, una función o el `@KoreModule` de una feature. */
internal data class ProvidedInstance(
    val name: String?,
    val origin: String,
)

/** Los nombres de instancia repetidos, con sus orígenes y el registro por defecto primero. */
internal fun duplicateInstances(instances: List<ProvidedInstance>): List<Pair<String?, List<String>>> = instances
    .groupBy(
        keySelector = { it.name },
        valueTransform = { it.origin },
    ).filterValues { it.size > 1 }
    .toList()
    .sortedBy { (name, _) -> name.orEmpty() }
