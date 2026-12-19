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
    private val request = MemberName(
        packageName = "io.ktor.client.request",
        simpleName = "request",
    )
    private val httpMethod = ClassName(
        packageName = "io.ktor.http",
        "HttpMethod",
    )
    private val contentType = ClassName(
        packageName = "io.ktor.http",
        "ContentType",
    )
    private val setContentType = MemberName(
        packageName = "io.ktor.http",
        simpleName = "contentType",
    )
    private val setBody = MemberName(
        packageName = "io.ktor.client.request",
        simpleName = "setBody",
    )
    private val readBody = MemberName(
        packageName = "io.ktor.client.call",
        simpleName = "body",
    )

    // Codifica también un % que parezca un escape y un : en el primer segmento.
    private val encodePath = MemberName(
        packageName = "io.ktor.http",
        simpleName = "encodeURLParameter",
    )

    fun generate(spec: RemoteDataSourceSpec): FileSpec {
        val names = NameAllocator()
        spec.functions
            .flatMap { function -> listOf(element = function.name) + function.parameters.map { it.parameter.name } }
            .distinct()
            .forEach { names.newName(suggestion = it) }
        val client = names.newName(suggestion = "httpClient")
        val errorMapper = names.newName(suggestion = "networkErrorMapper")
        val imports = spec.functions
            .flatMap { listOfNotNull(it.bodyMapper, it.response?.mapper) }
            .distinct()
            .associateWith { names.newName(suggestion = "map${it.simpleName.removePrefix(prefix = "to")}") }
        val implementation = TypeSpec
            .classBuilder(className = spec.implementation)
            .addModifiers(KModifier.INTERNAL)
            .addSuperinterface(superinterface = spec.contract)
            .primaryConstructor(
                primaryConstructor = FunSpec
                    .constructorBuilder()
                    .addParameter(
                        name = "client",
                        type = KoreNames.HTTP_CLIENT,
                    ).addParameter(
                        name = "errorMapper",
                        type = KoreNames.NETWORK_ERROR_MAPPER.copy(nullable = true),
                    ).build(),
            ).addProperty(
                propertySpec = PropertySpec
                    .builder(
                        name = client,
                        type = KoreNames.HTTP_CLIENT,
                        KModifier.PRIVATE,
                    ).initializer(format = "client")
                    .build(),
            ).addProperty(
                propertySpec = PropertySpec
                    .builder(
                        name = errorMapper,
                        type = KoreNames.NETWORK_ERROR_MAPPER.copy(
                            nullable = true,
                        ),
                        KModifier.PRIVATE,
                    ).initializer(format = "errorMapper")
                    .build(),
            ).addFunctions(
                funSpecs = spec.functions.map {
                    function(
                        spec = it,
                        client = client,
                        errorMapper = errorMapper,
                        imports = imports,
                        names = names.copy(),
                    )
                },
            )
        return FileSpec
            .builder(className = spec.implementation)
            .addFileComment(format = GENERATED_FILE_COMMENT)
            .apply {
                imports.forEach { (member, alias) ->
                    addAliasedImport(
                        memberName = member,
                        `as` = alias,
                    )
                }
                if (imports.isNotEmpty() || spec.functions.any {
                        it.bodyWireType.usesJsonTree() || it.response?.wireType.usesJsonTree()
                    }
                ) {
                    addAnnotation(
                        annotationSpec = AnnotationSpec
                            .builder(type = KoreNames.OPT_IN)
                            .useSiteTarget(useSiteTarget = AnnotationSpec.UseSiteTarget.FILE)
                            .addMember(
                                format = "%T::class",
                                KoreNames.KORE_INTERNAL_API,
                            ).build(),
                    )
                }
            }.addType(typeSpec = implementation.build())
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
        val reply = names.newName(suggestion = "response")
        val wire = names.newName(suggestion = "decoded")
        val element = names.newName(suggestion = "element")
        val mappedBody = spec.bodyMapper?.let { names.newName(suggestion = "encoded") }
        val code = CodeBlock
            .builder()
            .beginControlFlow(
                controlFlow = "return %M(%N)",
                KoreNames.SAFE_API_CALL,
                errorMapper,
            )
        if (mappedBody != null) {
            val mapper = imports.getValue(key = requireNotNull(value = spec.bodyMapper))
            val body = spec.parameters.single { it.kind == Kind.BODY }
            code.addStatement(
                format = "val %N = %M { %L }",
                mappedBody,
                KoreNames.MAP_NETWORK_DTO,
                mapping(
                    value = body.parameter.name,
                    element = element,
                    mapper = mapper,
                    nullable = body.nullable,
                ),
            )
        }
        if (response != null) {
            code.add(
                format = "val %N = ",
                reply,
            )
        }
        code
            .beginControlFlow(
                controlFlow = "%N.%M(%L)",
                client,
                request,
                url(spec = spec),
            ).addStatement(
                format = "this.method = %T.%L",
                httpMethod,
                spec.method,
            )
        spec.headers.forEach { (name, value) ->
            code.addStatement(
                format = "this.headers.append(%S, %S)",
                name,
                value,
            )
        }
        spec.parameters.forEach { (parameter, kind, name, repeated, nullable) ->
            when (kind) {
                Kind.QUERY -> {
                    if (repeated) {
                        val access = if (nullable) "?." else "."
                        code
                            .add(
                                format = "%N%LfilterNotNull()%LforEach { %N ->\n",
                                parameter,
                                access,
                                access,
                                element,
                            ).indent()
                            .addStatement(
                                format = "this.url.parameters.append(%S, %N.toString())",
                                name,
                                element,
                            ).endControlFlow()
                    } else {
                        if (nullable) {
                            code.beginControlFlow(
                                controlFlow = "if (%N != null)",
                                parameter,
                            )
                        }
                        code.addStatement(
                            format = "this.url.parameters.append(%S, %N.toString())",
                            name,
                            parameter,
                        )
                        if (nullable) {
                            code.endControlFlow()
                        }
                    }
                }
                Kind.HEADER -> {
                    if (nullable) {
                        code.beginControlFlow(
                            controlFlow = "if (%N != null)",
                            parameter,
                        )
                    }
                    code.addStatement(
                        format = "this.headers.append(%S, %N.toString())",
                        name,
                        parameter,
                    )
                    if (nullable) {
                        code.endControlFlow()
                    }
                }
                Kind.BODY -> {
                    code.addStatement(
                        format = "this.%M(%T.Application.Json)",
                        setContentType,
                        contentType,
                    )
                    val value = mappedBody ?: parameter.name
                    val type = requireNotNull(value = spec.bodyWireType)
                    when {
                        type.usesJsonTree() -> code.addStatement(
                            format = "this.%M(%M<%T>(%N))",
                            setBody,
                            KoreNames.ENCODE_NETWORK_SCALAR,
                            type,
                            value,
                        )
                        type.isNullable ->
                            code
                                .beginControlFlow(
                                    controlFlow = "if (%N == null)",
                                    value,
                                ).addStatement(
                                    format = "this.%M<%T>(%T)",
                                    setBody,
                                    KoreNames.JSON_ELEMENT,
                                    KoreNames.JSON_NULL,
                                ).nextControlFlow(controlFlow = "else")
                                .addStatement(
                                    format = "this.%M(%N)",
                                    setBody,
                                    value,
                                ).endControlFlow()
                        else -> code.addStatement(
                            format = "this.%M(%N)",
                            setBody,
                            value,
                        )
                    }
                }
                Kind.PATH, Kind.URL -> Unit
            }
        }
        code.unindent().add(
            format = "}.%M()\n",
            KoreNames.REQUIRE_SUCCESS,
        )
        if (response == null) {
            code.addStatement(format = "Unit")
        } else {
            val decoded = if (response.wireType.usesJsonTree()) {
                CodeBlock.of(
                    format = "%M<%T>(%N.%M<%T>())",
                    KoreNames.DECODE_NETWORK_SCALAR,
                    response.wireType,
                    reply,
                    readBody,
                    KoreNames.JSON_ELEMENT,
                )
            } else {
                CodeBlock.of(
                    format = "%N.%M<%T>()",
                    reply,
                    readBody,
                    response.wireType,
                )
            }
            if (response.mapper == null) {
                code.addStatement(
                    format = "%L",
                    decoded,
                )
            } else {
                code.addStatement(
                    format = "val %N = %L",
                    wire,
                    decoded,
                )
                val mapper = imports.getValue(key = response.mapper)
                if (response.mapElements) {
                    val call =
                        mapping(
                            value = element,
                            element = names.newName(suggestion = "item"),
                            mapper = mapper,
                            nullable = response.nullableElements,
                        )
                    code.addStatement(
                        format = "%M { %N%L.map { %N -> %L } }",
                        KoreNames.MAP_NETWORK_DTO,
                        wire,
                        if (response.nullablePayload) "?" else "",
                        element,
                        call,
                    )
                } else {
                    code.addStatement(
                        format = "%M { %L }",
                        KoreNames.MAP_NETWORK_DTO,
                        mapping(
                            value = wire,
                            element = element,
                            mapper = mapper,
                            nullable = response.nullablePayload,
                        ),
                    )
                }
            }
        }
        return FunSpec
            .builder(name = spec.name)
            .addModifiers(KModifier.OVERRIDE, KModifier.SUSPEND)
            .addParameters(parameterSpecs = spec.parameters.map { it.parameter })
            .returns(returnType = spec.returnType)
            .addCode(codeBlock = code.endControlFlow().build())
            .build()
    }

    private fun mapping(
        value: String,
        element: String,
        mapper: String,
        nullable: Boolean,
    ): CodeBlock = if (nullable) {
        CodeBlock.of(
            format = "%N?.let { %N -> %N.%N() }",
            value,
            element,
            element,
            mapper,
        )
    } else {
        CodeBlock.of(
            format = "%N.%N()",
            value,
            mapper,
        )
    }

    private fun TypeName?.usesJsonTree(): Boolean =
        this?.rawClass()?.canonicalName in setOf("kotlin.String", "kotlin.ByteArray")

    private fun url(spec: RemoteFunctionSpec): CodeBlock {
        val dynamic = spec.parameters.singleOrNull { it.kind == Kind.URL }
        if (dynamic != null) {
            return CodeBlock.of(
                format = "%N",
                dynamic.parameter,
            )
        }

        val paths = spec.parameters.filter { it.kind == Kind.PATH }.associateBy { it.name }
        val parts = mutableListOf<CodeBlock>()
        var start = 0
        remotePlaceholder.findAll(input = spec.path).forEach { placeholder ->
            if (start <
                placeholder.range.first
            ) {
                parts +=
                    CodeBlock.of(
                        format = "%S",
                        spec.path.substring(
                            startIndex = start,
                            endIndex = placeholder.range.first,
                        ),
                    )
            }
            val parameter = paths.getValue(key = placeholder.groupValues[1]).parameter
            parts += CodeBlock.of(
                format = "%N.toString().%M()",
                parameter,
                encodePath,
            )
            start = placeholder.range.last + 1
        }
        if (start < spec.path.length) {
            parts += CodeBlock.of(
                format = "%S",
                spec.path.substring(startIndex = start),
            )
        }
        return parts.joinToCode(separator = " + ")
    }
}
