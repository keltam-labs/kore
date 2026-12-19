package com.keltam.kore.compiler.generator

import com.keltam.kore.compiler.KoreNames
import com.keltam.kore.compiler.model.QueuedRepositorySpec
import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.NameAllocator
import com.squareup.kotlinpoet.PropertySpec
import com.squareup.kotlinpoet.STRING
import com.squareup.kotlinpoet.TypeSpec

internal object QueuedRepositoryGenerator {
    private val listOfFunction = MemberName("kotlin.collections", "listOf")

    fun generate(spec: QueuedRepositorySpec): FileSpec {
        val names = NameAllocator()
        spec.memberNames.forEach { names.newName(it) }
        val impl = names.newName("impl")
        val queues = names.newName("queues")
        val optInMarkers = (listOf(KoreNames.KORE_INTERNAL_API) + spec.functions.flatMap { it.optInMarkers }).distinct()
        val wrapper = TypeSpec
            .classBuilder(spec.type)
            .addModifiers(KModifier.INTERNAL)
            .addAnnotation(
                AnnotationSpec
                    .builder(KoreNames.OPT_IN)
                    .apply { optInMarkers.forEach { addMember("%T::class", it) } }
                    .build(),
            ).primaryConstructor(
                FunSpec
                    .constructorBuilder()
                    .addParameter(impl, spec.contract)
                    .addParameter(queues, KoreNames.CALL_QUEUES)
                    .build(),
            ).addProperty(
                PropertySpec
                    .builder(impl, spec.contract, KModifier.PRIVATE)
                    .initializer("%N", impl)
                    .build(),
            ).addProperty(
                PropertySpec
                    .builder(queues, KoreNames.CALL_QUEUES, KModifier.PRIVATE)
                    .initializer("%N", queues)
                    .build(),
            ).addSuperinterface(spec.contract, CodeBlock.of("%N", impl))
        spec.functions
            .flatMap { function -> function.parameters.map { it.name } }
            .distinct()
            .forEach { names.newName(it) }
        val listOfName = names.newName(listOfFunction.simpleName)
        val constants = TypeSpec.companionObjectBuilder().addModifiers(KModifier.PRIVATE)
        val keys = spec.functions.map { it.baseKey }.distinct().withIndex().associate { (index, key) ->
            val constant = names.newName("KEY_${index + 1}")
            constants.addProperty(
                PropertySpec
                    .builder(constant, STRING, KModifier.CONST)
                    .initializer("%S", key)
                    .build(),
            )
            key to constant
        }
        spec.functions.forEach { function ->
            val constant = keys.getValue(function.baseKey)
            val key = if (function.keyParameters.isEmpty()) {
                CodeBlock.of("%N", constant)
            } else {
                CodeBlock
                    .builder()
                    .add("%M(%N", listOfFunction, constant)
                    .apply { function.keyParameters.forEach { add(", %N", it) } }
                    .add(")")
                    .build()
            }
            val call = CodeBlock.builder().add("this.%N.%N", impl, function.name)
            if (function.typeVariables.isNotEmpty()) {
                call.add("<").add(function.typeVariables.map { CodeBlock.of("%N", it.name) }.joinCode()).add(">")
            }
            val varargIndex = function.parameters.indexOfFirst { KModifier.VARARG in it.modifiers }
            call
                .add("(")
                .add(
                    function.parameters
                        .mapIndexed { index, parameter ->
                            when {
                                index == varargIndex -> CodeBlock.of("*%N", parameter)
                                varargIndex >= 0 && index > varargIndex -> CodeBlock.of("%N = %N", parameter, parameter)
                                else -> CodeBlock.of("%N", parameter)
                            }
                        }.joinCode(),
                ).add(")")
            wrapper.addFunction(
                FunSpec
                    .builder(function.name)
                    .addModifiers(KModifier.OVERRIDE, KModifier.SUSPEND)
                    .addModifiers(function.modifiers)
                    .addParameters(function.parameters)
                    .addTypeVariables(function.typeVariables)
                    .returns(function.result)
                    .addStatement("return this.%N.run(%L) { %L }", queues, key, call.build())
                    .build(),
            )
        }
        return FileSpec
            .builder(spec.type)
            .addFileComment(GENERATED_FILE_COMMENT)
            .addAnnotation(
                AnnotationSpec
                    .builder(Suppress::class)
                    .useSiteTarget(AnnotationSpec.UseSiteTarget.FILE)
                    .addMember("%S, %S, %S", "DEPRECATION", "DEPRECATION_ERROR", "OVERRIDE_DEPRECATION")
                    .build(),
            ).apply {
                if (listOfName != listOfFunction.simpleName && spec.functions.any { it.keyParameters.isNotEmpty() }) {
                    addAliasedImport(listOfFunction, listOfName)
                }
            }.addType(wrapper.addType(constants.build()).build())
            .build()
    }

    private fun List<CodeBlock>.joinCode(): CodeBlock = CodeBlock.of(joinToString { "%L" }, *toTypedArray())
}
