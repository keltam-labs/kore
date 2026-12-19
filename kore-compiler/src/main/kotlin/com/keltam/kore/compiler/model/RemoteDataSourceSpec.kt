package com.keltam.kore.compiler.model

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ParameterSpec
import com.squareup.kotlinpoet.TypeName

internal data class RemoteDataSourceSpec(
    val contract: ClassName,
    val implementation: ClassName,
    val client: String?,
    val functions: List<RemoteFunctionSpec>,
) {
    fun definition(): DefinitionSpec = DefinitionSpec(
        kind = DefinitionSpec.Kind.FACTORY,
        type = contract,
        creation = DefinitionSpec.Creation.Constructor(type = implementation),
        params = listOf(
            InjectedParamSpec(
                name = "client",
                qualifier = client,
                nullable = false,
            ),
            InjectedParamSpec(
                name = "errorMapper",
                qualifier = null,
                nullable = true,
            ),
        ),
    )
}

internal data class RemoteFunctionSpec(
    val name: String,
    val returnType: TypeName,
    val method: String,
    val path: String,
    val headers: List<Pair<String, String>>,
    val parameters: List<RemoteParameterSpec>,
    val bodyMapper: MemberName?,
    val bodyWireType: TypeName?,
    val response: RemoteResponseSpec?,
)

internal data class RemoteParameterSpec(
    val parameter: ParameterSpec,
    val kind: Kind,
    val name: String,
    val repeated: Boolean = false,
    val nullable: Boolean = false,
) {
    enum class Kind { PATH, QUERY, HEADER, BODY, URL }
}

internal data class RemoteResponseSpec(
    val wireType: TypeName,
    val mapper: MemberName? = null,
    val mapElements: Boolean = false,
    val nullableElements: Boolean = false,
    val nullablePayload: Boolean = false,
)

internal val remotePlaceholder = Regex(pattern = "\\{([^{}]+)}")
