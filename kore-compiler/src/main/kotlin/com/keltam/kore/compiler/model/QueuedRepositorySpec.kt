package com.keltam.kore.compiler.model

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterSpec
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.TypeVariableName

/** The delegated interface and the functions that wait in the queue. */
internal data class QueuedRepositorySpec(
    val type: ClassName,
    val contract: TypeName,
    val functions: List<QueuedFunctionSpec>,
    val memberNames: Set<String>,
)

internal data class QueuedFunctionSpec(
    val name: String,
    val modifiers: List<KModifier>,
    val parameters: List<ParameterSpec>,
    val result: TypeName,
    val typeVariables: List<TypeVariableName>,
    val baseKey: String,
    val keyParameters: List<String>,
    val optInMarkers: Set<ClassName>,
)
