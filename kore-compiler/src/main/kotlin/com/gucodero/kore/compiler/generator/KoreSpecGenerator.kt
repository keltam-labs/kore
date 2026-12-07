package com.gucodero.kore.compiler.generator

import com.gucodero.kore.compiler.model.ModuleHint
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.MAP
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.STRING
import com.squareup.kotlinpoet.TypeSpec
import kotlinx.serialization.json.JsonObject

/** Escribe el JSON del módulo y las referencias transitivas, sin serialización en el código generado. */
internal object KoreSpecGenerator {
    private const val PREFIX = "{\"schemaVersion\":2,\"modules\":["
    private const val SUFFIX = "]}"

    fun generate(hint: ModuleHint, local: JsonObject, included: List<ModuleHint>): FileSpec {
        val dependencies = included.filter { it.hasSpec }
        val type = TypeSpec.objectBuilder(hint.specType)
            .addProperty(PropertySpec.builder("localJson", STRING)
                .addModifiers(KModifier.PRIVATE)
                .initializer(jsonLiteral(local.toString()))
                .build())
            .addProperty(PropertySpec.builder("json", STRING)
                .addKdoc("Kore spec de este módulo en JSON, con su versión de esquema.")
                .getter(FunSpec.getterBuilder()
                    .addStatement("return %S + localJson + %S", PREFIX, SUFFIX)
                    .build())
                .build())
            .addProperty(PropertySpec.builder("moduleSpecs", MAP.parameterizedBy(STRING, STRING))
                .addKdoc("Fragmentos JSON por id de módulo, incluidos los de las dependencias transitivas.")
                .delegate(CodeBlock.builder()
                    .beginControlFlow("lazy")
                    .beginControlFlow("buildMap")
                    .apply { dependencies.forEach { addStatement("putAll(%T.moduleSpecs)", it.specType) } }
                    .addStatement("put(%S, localJson)", hint.id)
                    .endControlFlow()
                    .endControlFlow()
                    .build())
                .build())
            .build()
        return FileSpec.builder(hint.specType)
            .addFileComment(GENERATED_FILE_COMMENT)
            .addType(type)
            .build()
    }

    fun appJson(hint: ModuleHint): CodeBlock = CodeBlock.of(
        "%T.moduleSpecs.entries.sortedBy { it.key }.joinToString(prefix = %S, postfix = %S) { it.value }",
        hint.specType, PREFIX, SUFFIX,
    )

    /** Los literales de la JVM se limitan a 64 KiB en UTF-8 modificado. Cada fragmento ocupa a lo sumo 24 KiB. */
    private fun jsonLiteral(json: String): CodeBlock {
        if (json.length <= 8000) return CodeBlock.of("%S", json)
        return CodeBlock.builder().beginControlFlow("buildString")
            .apply {
                var start = 0
                while (start < json.length) {
                    var end = minOf(start + 8000, json.length)
                    if (end < json.length && json[end - 1].isHighSurrogate()) end--
                    addStatement("append(%S)", json.substring(start, end))
                    start = end
                }
            }.endControlFlow().build()
    }
}
