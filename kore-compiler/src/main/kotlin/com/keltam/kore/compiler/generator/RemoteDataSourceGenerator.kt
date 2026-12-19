package com.keltam.kore.compiler.generator

import com.keltam.kore.compiler.KoreNames
import com.keltam.kore.compiler.model.RemoteDataSourceSpec
import com.keltam.kore.compiler.model.RemoteFunctionSpec
import com.keltam.kore.compiler.model.RemoteParameterSpec.Kind
import com.keltam.kore.compiler.model.remotePlaceholder
import com.keltam.kore.compiler.resolver.rawClass
import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.NameAllocator
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.joinToCode

internal object RemoteDataSourceGenerator {
    private val request = MemberName("io.ktor.client.request", "request")
    private val httpMethod = ClassName("io.ktor.http", "HttpMethod")
    private val contentType = ClassName("io.ktor.http", "ContentType")
    private val setContentType = MemberName("io.ktor.http", "contentType")
    private val setBody = MemberName("io.ktor.client.request", "setBody")
    private val readBody = MemberName("io.ktor.client.call", "body")

    // Codifica también un % que parezca un escape y un : en el primer segmento.
    private val encodePath = MemberName("io.ktor.http", "encodeURLParameter")

    fun generate(spec: RemoteDataSourceSpec): FileSpec {
        val names = NameAllocator()
        spec.functions
            .flatMap { function -> listOf(function.name) + function.parameters.map { it.parameter.name } }
            .distinct()
            .forEach { names.newName(it) }
        val client = names.newName("httpClient")
        val errorMapper = names.newName("networkErrorMapper")
        val imports = spec.functions
            .flatMap { listOfNotNull(it.bodyMapper, it.response?.mapper) }
            .distinct()
            .associateWith { names.newName("map${it.simpleName.removePrefix("to")}") }
        val implementation = TypeSpec
            .classBuilder(spec.implementation)
            .addModifiers(KModifier.INTERNAL)
            .addSuperinterface(spec.contract)
            .primaryConstructor(
                FunSpec
                    .constructorBuilder()
                    .addParameter("client", KoreNames.HTTP_CLIENT)
                    .addParameter("errorMapper", KoreNames.NETWORK_ERROR_MAPPER.copy(nullable = true))
                    .build(),
            ).addProperty(
                PropertySpec.builder(client, KoreNames.HTTP_CLIENT, KModifier.PRIVATE).initializer("client").build(),
            ).addProperty(
                PropertySpec
                    .builder(
                        errorMapper,
                        KoreNames.NETWORK_ERROR_MAPPER.copy(
                            nullable = true,
                        ),
                        KModifier.PRIVATE,
                    ).initializer("errorMapper")
                    .build(),
            ).addFunctions(spec.functions.map { function(it, client, errorMapper, imports, names.copy()) })
        return FileSpec
            .builder(spec.implementation)
            .addFileComment(GENERATED_FILE_COMMENT)
            .apply {
                imports.forEach { (member, alias) -> addAliasedImport(member, alias) }
                if (imports.isNotEmpty() || spec.functions.any {
                        it.bodyWireType.usesJsonTree() || it.response?.wireType.usesJsonTree()
                    }
                ) {
                    addAnnotation(
                        AnnotationSpec
                            .builder(KoreNames.OPT_IN)
                            .useSiteTarget(AnnotationSpec.UseSiteTarget.FILE)
                            .addMember("%T::class", KoreNames.KORE_INTERNAL_API)
                            .build(),
                    )
                }
            }.addType(implementation.build())
            .build()
    }

    private fun function(
        spec: RemoteFunctionSpec,
        client: String,
        errorMapper: String,
        imports: Map<MemberName, String>,
        names: NameAllocator,
    ): FunSpec {
        val response = spec.response
        val reply = names.newName("response")
        val wire = names.newName("decoded")
        val element = names.newName("element")
        val mappedBody = spec.bodyMapper?.let { names.newName("encoded") }
        val code = CodeBlock
            .builder()
            .beginControlFlow("return %M(%N)", KoreNames.SAFE_API_CALL, errorMapper)
        if (mappedBody != null) {
            val mapper = imports.getValue(requireNotNull(spec.bodyMapper))
            val body = spec.parameters.single { it.kind == Kind.BODY }
            code.addStatement(
                "val %N = %M { %L }",
                mappedBody,
                KoreNames.MAP_NETWORK_DTO,
                mapping(body.parameter.name, element, mapper, body.nullable),
            )
        }
        if (response != null) {
            code.add("val %N = ", reply)
        }
        code
            .beginControlFlow("%N.%M(%L)", client, request, url(spec))
            .addStatement("this.method = %T.%L", httpMethod, spec.method)
        spec.headers.forEach { (name, value) -> code.addStatement("this.headers.append(%S, %S)", name, value) }
        spec.parameters.forEach { (parameter, kind, name, repeated, nullable) ->
            when (kind) {
                Kind.QUERY -> {
                    if (repeated) {
                        val access = if (nullable) "?." else "."
                        code
                            .add("%N%LfilterNotNull()%LforEach { %N ->\n", parameter, access, access, element)
                            .indent()
                            .addStatement("this.url.parameters.append(%S, %N.toString())", name, element)
                            .endControlFlow()
                    } else {
                        if (nullable) {
                            code.beginControlFlow("if (%N != null)", parameter)
                        }
                        code.addStatement("this.url.parameters.append(%S, %N.toString())", name, parameter)
                        if (nullable) {
                            code.endControlFlow()
                        }
                    }
                }
                Kind.HEADER -> {
                    if (nullable) {
                        code.beginControlFlow("if (%N != null)", parameter)
                    }
                    code.addStatement("this.headers.append(%S, %N.toString())", name, parameter)
                    if (nullable) {
                        code.endControlFlow()
                    }
                }
                Kind.BODY -> {
                    code.addStatement("this.%M(%T.Application.Json)", setContentType, contentType)
                    val value = mappedBody ?: parameter.name
                    val type = requireNotNull(spec.bodyWireType)
                    when {
                        type.usesJsonTree() -> code.addStatement(
                            "this.%M(%M<%T>(%N))",
                            setBody,
                            KoreNames.ENCODE_NETWORK_SCALAR,
                            type,
                            value,
                        )
                        type.isNullable ->
                            code
                                .beginControlFlow("if (%N == null)", value)
                                .addStatement("this.%M<%T>(%T)", setBody, KoreNames.JSON_ELEMENT, KoreNames.JSON_NULL)
                                .nextControlFlow("else")
                                .addStatement("this.%M(%N)", setBody, value)
                                .endControlFlow()
                        else -> code.addStatement("this.%M(%N)", setBody, value)
                    }
                }
                Kind.PATH, Kind.URL -> Unit
            }
        }
        code.unindent().add("}.%M()\n", KoreNames.REQUIRE_SUCCESS)
        if (response == null) {
            code.addStatement("Unit")
        } else {
            val decoded = if (response.wireType.usesJsonTree()) {
                CodeBlock.of(
                    "%M<%T>(%N.%M<%T>())",
                    KoreNames.DECODE_NETWORK_SCALAR,
                    response.wireType,
                    reply,
                    readBody,
                    KoreNames.JSON_ELEMENT,
                )
            } else {
                CodeBlock.of("%N.%M<%T>()", reply, readBody, response.wireType)
            }
            if (response.mapper == null) {
                code.addStatement("%L", decoded)
            } else {
                code.addStatement("val %N = %L", wire, decoded)
                val mapper = imports.getValue(response.mapper)
                if (response.mapElements) {
                    val call = mapping(element, names.newName("item"), mapper, response.nullableElements)
                    code.addStatement(
                        "%M { %N%L.map { %N -> %L } }",
                        KoreNames.MAP_NETWORK_DTO,
                        wire,
                        if (response.nullablePayload) "?" else "",
                        element,
                        call,
                    )
                } else {
                    code.addStatement(
                        "%M { %L }",
                        KoreNames.MAP_NETWORK_DTO,
                        mapping(wire, element, mapper, response.nullablePayload),
                    )
                }
            }
        }
        return FunSpec
            .builder(spec.name)
            .addModifiers(KModifier.OVERRIDE, KModifier.SUSPEND)
            .addParameters(spec.parameters.map { it.parameter })
            .returns(spec.returnType)
            .addCode(code.endControlFlow().build())
            .build()
    }

    private fun mapping(
        value: String,
        element: String,
        mapper: String,
        nullable: Boolean,
    ): CodeBlock = if (nullable) {
        CodeBlock.of("%N?.let { %N -> %N.%N() }", value, element, element, mapper)
    } else {
        CodeBlock.of("%N.%N()", value, mapper)
    }

    private fun TypeName?.usesJsonTree(): Boolean =
        this?.rawClass()?.canonicalName in setOf("kotlin.String", "kotlin.ByteArray")

    private fun url(spec: RemoteFunctionSpec): CodeBlock {
        val dynamic = spec.parameters.singleOrNull { it.kind == Kind.URL }
        if (dynamic != null) {
            return CodeBlock.of("%N", dynamic.parameter)
        }

        val paths = spec.parameters.filter { it.kind == Kind.PATH }.associateBy { it.name }
        val parts = mutableListOf<CodeBlock>()
        var start = 0
        remotePlaceholder.findAll(spec.path).forEach { placeholder ->
            if (start <
                placeholder.range.first
            ) {
                parts +=
                    CodeBlock.of("%S", spec.path.substring(start, placeholder.range.first))
            }
            val parameter = paths.getValue(placeholder.groupValues[1]).parameter
            parts += CodeBlock.of("%N.toString().%M()", parameter, encodePath)
            start = placeholder.range.last + 1
        }
        if (start < spec.path.length) {
            parts += CodeBlock.of("%S", spec.path.substring(start))
        }
        return parts.joinToCode(" + ")
    }
}
