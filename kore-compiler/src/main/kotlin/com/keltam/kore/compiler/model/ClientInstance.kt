package com.keltam.kore.compiler.model

import com.squareup.kotlinpoet.MemberName

/** Creates the default client if [name] is null or the named client otherwise. Koin supplies [params]. */
internal data class ClientInstanceSpec(
    val function: MemberName,
    val name: String?,
    val params: List<InjectedParamSpec>,
)

/** A client name (null for the default) and its declaring function or feature module's `@KoreModule`. */
internal data class ProvidedInstance(
    val name: String?,
    val origin: String,
)

/** Duplicate instance names and their origins, default registration first. */
internal fun duplicateInstances(instances: List<ProvidedInstance>): List<Pair<String?, List<String>>> = instances
    .groupBy(
        keySelector = { it.name },
        valueTransform = { it.origin },
    ).filterValues { it.size > 1 }
    .toList()
    .sortedBy { (name, _) -> name.orEmpty() }
