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
            .objectBuilder(hint.specType)
            .addProperty(
                PropertySpec
                    .builder("localJson", STRING)
                    .addModifiers(KModifier.PRIVATE)
                    .delegate(
                        CodeBlock
                            .builder()
                            .beginControlFlow("lazy")
                            .apply {
                                val raw = jsonLiteral(local.toString())
                                if (graphs.isEmpty()) {
                                    addStatement("%L", raw)
                                } else {
                                    add(
                                        "%M(%L, mapOf(\n",
                                        MemberName("com.keltam.kore.navigation", "koreGraphSpec"),
                                        raw,
                                    )
                                    indent()
                                    graphs.map { it.toClassName() }.distinct().sortedBy { it.canonicalName }.forEach {
                                        addStatement("%S to %T,", it.canonicalName, it)
                                    }
                                    unindent().add("), mapOf(\n")
                                    indent()
                                    navigationKeys
                                        .map { it.toClassName() }
                                        .distinct()
                                        .sortedBy { it.canonicalName }
                                        .forEach {
                                            addStatement("%T::class to %S,", it, it.canonicalName)
                                        }
                                    unindent().add("), setOf(\n")
                                    indent()
                                    noShellRoutes.sorted().forEach { addStatement("%S,", it) }
                                    unindent().add("))\n")
                                }
                            }.endControlFlow()
                            .build(),
                    ).build(),
            ).addProperty(
                PropertySpec
                    .builder("json", STRING)
                    .addKdoc("Kore spec de este módulo en JSON, con su versión de esquema.")
                    .getter(
                        FunSpec
                            .getterBuilder()
                            .addStatement("return %S + localJson + %S", PREFIX, SUFFIX)
                            .build(),
                    ).build(),
            ).addProperty(
                PropertySpec
                    .builder("moduleSpecs", MAP.parameterizedBy(STRING, STRING))
                    .addKdoc("Specs JSON con versión por id de módulo, incluidos los de las dependencias transitivas.")
                    .delegate(
                        CodeBlock
                            .builder()
                            .beginControlFlow("lazy")
                            .beginControlFlow("buildMap")
                            .apply { dependencies.forEach { addStatement("putAll(%T.moduleSpecs)", it.specType) } }
                            .addStatement("put(%S, json)", hint.id)
                            .endControlFlow()
                            .endControlFlow()
                            .build(),
                    ).build(),
            ).apply {
                if (hint.hasDestinations) {
                    addProperty(destinationProviders(hint, included, hasLocalDestinations))
                }
            }.build()
        return FileSpec
            .builder(hint.specType)
            .addFileComment(GENERATED_FILE_COMMENT)
            .apply {
                if (graphs.isNotEmpty()) {
                    addAnnotation(internalApiOptIn)
                }
            }.addType(type)
            .build()
    }

    private fun destinationProviders(
        hint: ModuleHint,
        included: List<ModuleHint>,
        hasLocalDestinations: Boolean,
    ): PropertySpec = PropertySpec
        .builder(
            "moduleDestinationProviders",
            MAP.parameterizedBy(STRING, LambdaTypeName.get(returnType = LIST.parameterizedBy(ANY))),
        ).addKdoc("Proveedores por módulo, transitivos incluso en capas sin kore-navigation.")
        .delegate(
            CodeBlock
                .builder()
                .beginControlFlow("lazy")
                .beginControlFlow("buildMap")
                .apply {
                    included.filter { it.hasDestinations }.forEach {
                        addStatement("putAll(%T.moduleDestinationProviders)", it.specType)
                    }
                    if (hasLocalDestinations) {
                        addStatement(
                            "put(%S) { %T.destinations + %T.bindings }",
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
            "%M(%T.moduleSpecs)",
            MemberName("com.keltam.kore.navigation", "koreAppSpec"),
            hint.specType,
        )
    } else {
        CodeBlock.of(
            "%M(%T.moduleSpecs)",
            MemberName("com.keltam.kore", "assembleKoreSpec"),
            hint.specType,
        )
    }

    /** Los literales de la JVM se limitan a 64 KiB en UTF-8 modificado. Cada fragmento ocupa a lo sumo 24 KiB. */
    private fun jsonLiteral(json: String): CodeBlock {
        if (json.length <= 8000) {
            return CodeBlock.of("%S", json)
        }
        return CodeBlock
            .builder()
            .beginControlFlow("buildString")
            .apply {
                var start = 0
                while (start < json.length) {
                    var end = minOf(start + 8000, json.length)
                    if (end < json.length && json[end - 1].isHighSurrogate()) {
                        end--
                    }
                    add("append(%S)\n", json.substring(start, end))
                    start = end
                }
            }.endControlFlow()
            .build()
    }
}
