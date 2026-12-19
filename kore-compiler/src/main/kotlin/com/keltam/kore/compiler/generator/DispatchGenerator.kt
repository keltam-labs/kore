package com.keltam.kore.compiler.generator

import com.keltam.kore.compiler.model.ViewModelSpec
import com.keltam.kore.compiler.resolver.IntentPayload
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.PropertySpec

/**
 * Genera, en el paquete del ViewModel, la función que despacha sus intents:
 *
 * ```kotlin
 * internal suspend fun dispatchSessionViewModelIntent(viewModel: SessionViewModel, intent: SessionUiIntent) {
 *     when (intent) {
 *         is SessionUiIntent.Initialization -> viewModel.load()
 *         is SessionUiIntent.Delete -> viewModel.delete(intent)
 *     }
 * }
 * ```
 *
 * Es `suspend` porque `KoreViewModel` atiende cada intent en su propia corrutina: una `@Action` puede ser `suspend` o
 * no y se llama igual. Es `internal`: la usan el módulo de Koin generado y los tests del mismo módulo Gradle.
 */
internal object DispatchGenerator {
    fun generate(
        spec: ViewModelSpec,
        payloads: Collection<IntentPayload> = emptyList(),
    ): FileSpec {
        val validators = if (spec.dispatchable) {
            payloads
                .mapIndexed {
                    index,
                    payload,
                    ->
                    IntentValidationGenerator(
                        payload = payload,
                        index = index,
                    )
                }.filter { it.needed }
        } else {
            emptyList()
        }
        val regexNames = validators
            .flatMap { it.patterns }
            .distinct()
            .withIndex()
            .associate { (index, pattern) -> pattern to "intentRegex$index" }
        val function = FunSpec
            .builder(name = spec.dispatchFunctionName)
            .addModifiers(KModifier.INTERNAL, KModifier.SUSPEND)
            .addKdoc(
                format = "Generado por Kore: despacha cada intent de [%T] a su `@Action`.",
                spec.viewModel,
            ).addParameter(
                name = "viewModel",
                type = spec.viewModel,
            ).addParameter(
                name = "intent",
                type = spec.intent,
            ).apply {
                // Un intent sin subtipos no tiene nada que despachar, y un `when` vacío sobre un sealed no sería
                // exhaustivo.
                if (spec.actions.isEmpty()) {
                    addComment(
                        format = "%T no tiene subtipos: no hay intents que despachar.",
                        spec.intent,
                    )
                    return@apply
                }
                beginControlFlow(controlFlow = "when (intent)")
                spec.actions.forEach { action ->
                    val arguments = buildList {
                        if (action.takesIntent) {
                            add(element = CodeBlock.of(format = "intent"))
                        }
                        if (action.takesNavigator) {
                            add(
                                element = CodeBlock.of(
                                    format = "viewModel.navigatorForAction(%S, %S, %L, %L, %M)",
                                    spec.viewModel.canonicalName,
                                    action.functionName,
                                    classSet(types = action.navigatesTo.map { it.type }),
                                    classSet(types = action.returnsResult),
                                    MemberName(
                                        packageName = "kotlin.coroutines",
                                        simpleName = "coroutineContext",
                                    ),
                                ),
                            )
                        }
                    }
                    addStatement(
                        format = "is %T -> viewModel.%N(%L)",
                        action.intent,
                        action.functionName,
                        joinArguments(arguments = arguments),
                    )
                }
                endControlFlow()
            }.build()

        return FileSpec
            .builder(
                packageName = spec.viewModel.packageName,
                fileName = spec.dispatchFileName,
            ).addFileComment(format = GENERATED_FILE_COMMENT)
            .apply {
                if (spec.dispatchable || spec.actions.any { it.takesNavigator }) {
                    addAnnotation(annotationSpec = internalApiOptIn)
                }
            }.addFunction(funSpec = function)
            .apply {
                if (spec.dispatchable) {
                    addProperty(
                        propertySpec = decoder(
                            spec = spec,
                            validators = validators,
                        ),
                    )
                }
                if (validators.any { it.needsLength }) {
                    addFunction(funSpec = IntentValidationGenerator.lengthFunction)
                }
                regexNames.forEach { (pattern, name) ->
                    addProperty(
                        propertySpec = PropertySpec
                            .builder(
                                name = name,
                                type = Regex::class,
                                KModifier.PRIVATE,
                            ).initializer(
                                format = "%T(%S)",
                                Regex::class,
                                pattern,
                            ).build(),
                    )
                }
                validators.flatMap { it.functions(regexNames = regexNames) }.forEach { addFunction(funSpec = it) }
            }.build()
    }

    private fun classSet(types: List<ClassName>): CodeBlock = if (types.isEmpty()) {
        CodeBlock.of(format = "emptySet()")
    } else {
        CodeBlock.of(
            format = "setOf(%L)",
            joinArguments(
                arguments = types.map {
                    CodeBlock.of(
                        format = "%T::class",
                        it,
                    )
                },
            ),
        )
    }

    private fun joinArguments(arguments: List<CodeBlock>): CodeBlock = CodeBlock
        .builder()
        .apply {
            arguments.forEachIndexed { index, argument ->
                if (index > 0) {
                    add(format = ", ")
                }
                add(codeBlock = argument)
            }
        }.build()

    private fun decoder(
        spec: ViewModelSpec,
        validators: List<IntentValidationGenerator>,
    ): PropertySpec {
        val decoder = ClassName(
            packageName = "com.keltam.kore",
            "KoreIntentDecoder",
        )
        val validationException = ClassName(
            packageName = "com.keltam.kore",
            "KoreIntentValidationException",
        )
        val json = ClassName(
            packageName = "kotlinx.serialization.json",
            "Json",
        )
        val jsonArray = ClassName(
            packageName = "kotlinx.serialization.json",
            "JsonArray",
        )
        val jsonPrimitive = MemberName(
            packageName = "kotlinx.serialization.json",
            simpleName = "JsonPrimitive",
        )
        val jsonObject = MemberName(
            packageName = "kotlinx.serialization.json",
            simpleName = "jsonObject",
        )
        val serializer = MemberName(
            packageName = "kotlinx.serialization",
            simpleName = "serializer",
        )
        // La representación polimórfica con array mantiene el nombre serial fuera de los campos del intent.
        return PropertySpec
            .builder(
                name = spec.decoderName,
                type = decoder.parameterizedBy(spec.intent),
                KModifier.INTERNAL,
            ).initializer(
                codeBlock = CodeBlock
                    .builder()
                    .add(
                        format = "%T { useArrayPolymorphism = true; useAlternativeNames = false }.let { format ->\n",
                        json,
                    ).indent()
                    .add(
                        format = "%T { type, payload ->\n",
                        decoder,
                    ).indent()
                    .addStatement(
                        format = "val intentSerializer = %M<%T>()",
                        serializer,
                        spec.intent,
                    ).addStatement(
                        format = "val fields = format.parseToJsonElement(payload).%M",
                        jsonObject,
                    ).addStatement(
                        format = "val intent = format.decodeFromJsonElement(intentSerializer, " +
                            "%T(listOf(%M(type), fields)))",
                        jsonArray,
                        jsonPrimitive,
                    ).apply {
                        if (validators.isNotEmpty()) {
                            addStatement(format = "val validate = when (type) {").indent()
                            validators.forEach {
                                addStatement(
                                    format = "%S -> ::%N",
                                    it.serialName,
                                    it.functionName,
                                )
                            }
                            addStatement(format = "else -> null")
                            unindent().addStatement(format = "}")
                            beginControlFlow(controlFlow = "if (validate != null)")
                            addStatement(format = "val violations = validate(fields)")
                            addStatement(
                                format = "if (violations.isNotEmpty()) throw %T(type, violations)",
                                validationException,
                            )
                            endControlFlow()
                        }
                    }.addStatement(format = "intent")
                    .unindent()
                    .add(format = "}\n")
                    .unindent()
                    .add(format = "}")
                    .build(),
            ).build()
    }
}
