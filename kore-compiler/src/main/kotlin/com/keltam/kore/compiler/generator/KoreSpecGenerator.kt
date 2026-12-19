package com.keltam.kore.compiler.generator

import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.keltam.kore.compiler.model.ModuleHint
import com.squareup.kotlinpoet.ANY
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.LIST
import com.squareup.kotlinpoet.LambdaTypeName
import com.squareup.kotlinpoet.MAP
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.STRING
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.ksp.toClassName
import kotlinx.serialization.json.JsonObject

/** Escribe el JSON del módulo y las referencias a los fragmentos transitivos. */
internal object KoreSpecGenerator {
    private const val PREFIX = "{\"schemaVersion\":4,\"modules\":["
    private const val SUFFIX = "]}"

    fun generate(
        hint: ModuleHint,
        local: JsonObject,
        included: List<ModuleHint>,
        graphs: List<KSClassDeclaration>,
        navigationKeys: List<KSClassDeclaration>,
        hasLocalDestinations: Boolean,
        noShellRoutes: List<String>,
    ): FileSpec {
        val dependencies = included.filter { it.hasSpec }
        val type = TypeSpec
            .objectBuilder(className = hint.specType)
            .addProperty(
                propertySpec = PropertySpec
                    .builder(
                        name = "localJson",
                        type = STRING,
                    ).addModifiers(KModifier.PRIVATE)
                    .delegate(
                        codeBlock = CodeBlock
                            .builder()
                            .beginControlFlow(controlFlow = "lazy")
                            .apply {
                                val raw = jsonLiteral(json = local.toString())
                                if (graphs.isEmpty()) {
                                    addStatement(
                                        format = "%L",
                                        raw,
                                    )
                                } else {
                                    add(
                                        format = "%M(%L, mapOf(\n",
                                        MemberName(
                                            packageName = "com.keltam.kore.navigation",
                                            simpleName = "koreGraphSpec",
                                        ),
                                        raw,
                                    )
                                    indent()
                                    graphs.map { it.toClassName() }.distinct().sortedBy { it.canonicalName }.forEach {
                                        addStatement(
                                            format = "%S to %T,",
                                            it.canonicalName,
                                            it,
                                        )
                                    }
                                    unindent().add(format = "), mapOf(\n")
                                    indent()
                                    navigationKeys
                                        .map { it.toClassName() }
                                        .distinct()
                                        .sortedBy { it.canonicalName }
                                        .forEach {
                                            addStatement(
                                                format = "%T::class to %S,",
                                                it,
                                                it.canonicalName,
                                            )
                                        }
                                    unindent().add(format = "), setOf(\n")
                                    indent()
                                    noShellRoutes.sorted().forEach {
                                        addStatement(
                                            format = "%S,",
                                            it,
                                        )
                                    }
                                    unindent().add(format = "))\n")
                                }
                            }.endControlFlow()
                            .build(),
                    ).build(),
            ).addProperty(
                propertySpec = PropertySpec
                    .builder(
                        name = "json",
                        type = STRING,
                    ).addKdoc(format = "Kore spec de este módulo en JSON, con su versión de esquema.")
                    .getter(
                        getter = FunSpec
                            .getterBuilder()
                            .addStatement(
                                format = "return %S + localJson + %S",
                                PREFIX,
                                SUFFIX,
                            ).build(),
                    ).build(),
            ).addProperty(
                propertySpec = PropertySpec
                    .builder(
                        name = "moduleSpecs",
                        type = MAP.parameterizedBy(STRING, STRING),
                    ).addKdoc(
                        format = "Specs JSON con versión por id de módulo, " +
                            "incluidos los de las dependencias transitivas.",
                    ).delegate(
                        codeBlock = CodeBlock
                            .builder()
                            .beginControlFlow(controlFlow = "lazy")
                            .beginControlFlow(controlFlow = "buildMap")
                            .apply {
                                dependencies.forEach {
                                    addStatement(
                                        format = "putAll(%T.moduleSpecs)",
                                        it.specType,
                                    )
                                }
                            }.addStatement(
                                format = "put(%S, json)",
                                hint.id,
                            ).endControlFlow()
                            .endControlFlow()
                            .build(),
                    ).build(),
            ).apply {
                if (hint.hasDestinations) {
                    addProperty(
                        propertySpec = destinationProviders(
                            hint = hint,
                            included = included,
                            hasLocalDestinations = hasLocalDestinations,
                        ),
                    )
                }
            }.build()
        return FileSpec
            .builder(className = hint.specType)
            .addFileComment(format = GENERATED_FILE_COMMENT)
            .apply {
                if (graphs.isNotEmpty()) {
                    addAnnotation(annotationSpec = internalApiOptIn)
                }
            }.addType(typeSpec = type)
            .build()
    }

    private fun destinationProviders(
        hint: ModuleHint,
        included: List<ModuleHint>,
        hasLocalDestinations: Boolean,
    ): PropertySpec = PropertySpec
        .builder(
            name = "moduleDestinationProviders",
            type = MAP.parameterizedBy(STRING, LambdaTypeName.get(returnType = LIST.parameterizedBy(ANY))),
        ).addKdoc(format = "Proveedores por módulo, transitivos incluso en capas sin kore-navigation.")
        .delegate(
            codeBlock = CodeBlock
                .builder()
                .beginControlFlow(controlFlow = "lazy")
                .beginControlFlow(controlFlow = "buildMap")
                .apply {
                    included.filter { it.hasDestinations }.forEach {
                        addStatement(
                            format = "putAll(%T.moduleDestinationProviders)",
                            it.specType,
                        )
                    }
                    if (hasLocalDestinations) {
                        addStatement(
                            format = "put(%S) { %T.destinations + %T.bindings }",
                            hint.id,
                            hint.destinationType,
                            hint.destinationType,
                        )
                    }
                }.endControlFlow()
                .endControlFlow()
                .build(),
        ).build()

    fun appJson(
        hint: ModuleHint,
        navigationAvailable: Boolean,
    ): CodeBlock = if (navigationAvailable) {
        CodeBlock.of(
            format = "%M(%T.moduleSpecs)",
            MemberName(
                packageName = "com.keltam.kore.navigation",
                simpleName = "koreAppSpec",
            ),
            hint.specType,
        )
    } else {
        CodeBlock.of(
            format = "%M(%T.moduleSpecs)",
            MemberName(
                packageName = "com.keltam.kore",
                simpleName = "assembleKoreSpec",
            ),
            hint.specType,
        )
    }

    /** Los literales de la JVM se limitan a 64 KiB en UTF-8 modificado. Cada fragmento ocupa a lo sumo 24 KiB. */
    private fun jsonLiteral(json: String): CodeBlock {
        if (json.length <= 8000) {
            return CodeBlock.of(
                format = "%S",
                json,
            )
        }
        return CodeBlock
            .builder()
            .beginControlFlow(controlFlow = "buildString")
            .apply {
                var start = 0
                while (start < json.length) {
                    var end = minOf(
                        a = start + 8000,
                        b = json.length,
                    )
                    if (end < json.length && json[end - 1].isHighSurrogate()) {
                        end--
                    }
                    add(
                        format = "append(%S)\n",
                        json.substring(
                            startIndex = start,
                            endIndex = end,
                        ),
                    )
                    start = end
                }
            }.endControlFlow()
            .build()
    }
}
