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
    private val listOfFunction = MemberName(
        packageName = "kotlin.collections",
        simpleName = "listOf",
    )

    fun generate(spec: QueuedRepositorySpec): FileSpec {
        val names = NameAllocator()
        spec.memberNames.forEach { names.newName(suggestion = it) }
        val impl = names.newName(suggestion = "impl")
        val queues = names.newName(suggestion = "queues")
        val optInMarkers = (
            listOf(
                element = KoreNames.KORE_INTERNAL_API,
            ) + spec.functions.flatMap { it.optInMarkers }
        ).distinct()
        val wrapper = TypeSpec
            .classBuilder(className = spec.type)
            .addModifiers(KModifier.INTERNAL)
            .addAnnotation(
                annotationSpec = AnnotationSpec
                    .builder(type = KoreNames.OPT_IN)
                    .apply {
                        optInMarkers.forEach {
                            addMember(
                                format = "%T::class",
                                it,
                            )
                        }
                    }.build(),
            ).primaryConstructor(
                primaryConstructor = FunSpec
                    .constructorBuilder()
                    .addParameter(
                        name = impl,
                        type = spec.contract,
                    ).addParameter(
                        name = queues,
                        type = KoreNames.CALL_QUEUES,
                    ).build(),
            ).addProperty(
                propertySpec = PropertySpec
                    .builder(
                        name = impl,
                        type = spec.contract,
                        KModifier.PRIVATE,
                    ).initializer(
                        format = "%N",
                        impl,
                    ).build(),
            ).addProperty(
                propertySpec = PropertySpec
                    .builder(
                        name = queues,
                        type = KoreNames.CALL_QUEUES,
                        KModifier.PRIVATE,
                    ).initializer(
                        format = "%N",
                        queues,
                    ).build(),
            ).addSuperinterface(
                superinterface = spec.contract,
                delegate = CodeBlock.of(
                    format = "%N",
                    impl,
                ),
            )
        spec.functions
            .flatMap { function -> function.parameters.map { it.name } }
            .distinct()
            .forEach { names.newName(suggestion = it) }
        val listOfName = names.newName(suggestion = listOfFunction.simpleName)
        val constants = TypeSpec.companionObjectBuilder().addModifiers(KModifier.PRIVATE)
        val keys = spec.functions.map { it.baseKey }.distinct().withIndex().associate { (index, key) ->
            val constant = names.newName(suggestion = "KEY_${index + 1}")
            constants.addProperty(
                propertySpec = PropertySpec
                    .builder(
                        name = constant,
                        type = STRING,
                        KModifier.CONST,
                    ).initializer(
                        format = "%S",
                        key,
                    ).build(),
            )
            key to constant
        }
        spec.functions.forEach { function ->
            val constant = keys.getValue(key = function.baseKey)
            val key = if (function.keyParameters.isEmpty()) {
                CodeBlock.of(
                    format = "%N",
                    constant,
                )
            } else {
                CodeBlock
                    .builder()
                    .add(
                        format = "%M(%N",
                        listOfFunction,
                        constant,
                    ).apply {
                        function.keyParameters.forEach {
                            add(
                                format = ", %N",
                                it,
                            )
                        }
                    }.add(format = ")")
                    .build()
            }
            val call = CodeBlock.builder().add(
                format = "this.%N.%N",
                impl,
                function.name,
            )
            if (function.typeVariables.isNotEmpty()) {
                call
                    .add(
                        format = "<",
                    ).add(
                        codeBlock = function.typeVariables
                            .map {
                                CodeBlock.of(
                                    format = "%N",
                                    it.name,
                                )
                            }.joinCode(),
                    ).add(format = ">")
            }
            val varargIndex = function.parameters.indexOfFirst { KModifier.VARARG in it.modifiers }
            call
                .add(format = "(")
                .add(
                    codeBlock = function.parameters
                        .mapIndexed { index, parameter ->
                            when {
                                index == varargIndex -> CodeBlock.of(
                                    format = "*%N",
                                    parameter,
                                )
                                varargIndex >= 0 && index > varargIndex -> CodeBlock.of(
                                    format = "%N = %N",
                                    parameter,
                                    parameter,
                                )
                                else -> CodeBlock.of(
                                    format = "%N",
                                    parameter,
                                )
                            }
                        }.joinCode(),
                ).add(format = ")")
            wrapper.addFunction(
                funSpec = FunSpec
                    .builder(name = function.name)
                    .addModifiers(KModifier.OVERRIDE, KModifier.SUSPEND)
                    .addModifiers(modifiers = function.modifiers)
                    .addParameters(parameterSpecs = function.parameters)
                    .addTypeVariables(typeVariables = function.typeVariables)
                    .returns(returnType = function.result)
                    .addStatement(
                        format = "return this.%N.run(%L) { %L }",
                        queues,
                        key,
                        call.build(),
                    ).build(),
            )
        }
        return FileSpec
            .builder(className = spec.type)
            .addFileComment(format = GENERATED_FILE_COMMENT)
            .addAnnotation(
                annotationSpec = AnnotationSpec
                    .builder(type = Suppress::class)
                    .useSiteTarget(useSiteTarget = AnnotationSpec.UseSiteTarget.FILE)
                    .addMember(
                        format = "%S, %S, %S",
                        "DEPRECATION",
                        "DEPRECATION_ERROR",
                        "OVERRIDE_DEPRECATION",
                    ).build(),
            ).apply {
                if (listOfName != listOfFunction.simpleName && spec.functions.any { it.keyParameters.isNotEmpty() }) {
                    addAliasedImport(
                        memberName = listOfFunction,
                        `as` = listOfName,
                    )
                }
            }.addType(typeSpec = wrapper.addType(typeSpec = constants.build()).build())
            .build()
    }

    private fun List<CodeBlock>.joinCode(): CodeBlock = CodeBlock.of(
        format = joinToString { "%L" },
        *toTypedArray(),
    )
}
