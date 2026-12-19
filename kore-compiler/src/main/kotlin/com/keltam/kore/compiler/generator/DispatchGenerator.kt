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
            payloads.mapIndexed { index, payload -> IntentValidationGenerator(payload, index) }.filter { it.needed }
        } else {
            emptyList()
        }
        val regexNames = validators
            .flatMap { it.patterns }
            .distinct()
            .withIndex()
            .associate { (index, pattern) -> pattern to "intentRegex$index" }
        val function = FunSpec
            .builder(spec.dispatchFunctionName)
            .addModifiers(KModifier.INTERNAL, KModifier.SUSPEND)
            .addKdoc("Generado por Kore: despacha cada intent de [%T] a su `@Action`.", spec.viewModel)
            .addParameter("viewModel", spec.viewModel)
            .addParameter("intent", spec.intent)
            .apply {
                // Un intent sin subtipos no tiene nada que despachar, y un `when` vacío sobre un sealed no sería
                // exhaustivo.
                if (spec.actions.isEmpty()) {
                    addComment("%T no tiene subtipos: no hay intents que despachar.", spec.intent)
                    return@apply
                }
                beginControlFlow("when (intent)")
                spec.actions.forEach { action ->
                    val arguments = buildList {
                        if (action.takesIntent) {
                            add(CodeBlock.of("intent"))
                        }
                        if (action.takesNavigator) {
                            add(
                                CodeBlock.of(
                                    "viewModel.navigatorForAction(%S, %S, %L, %L, %M)",
                                    spec.viewModel.canonicalName,
                                    action.functionName,
                                    classSet(action.navigatesTo.map { it.type }),
                                    classSet(action.returnsResult),
                                    MemberName("kotlin.coroutines", "coroutineContext"),
                                ),
                            )
                        }
                    }
                    addStatement(
                        "is %T -> viewModel.%N(%L)",
                        action.intent,
                        action.functionName,
                        joinArguments(arguments),
                    )
                }
                endControlFlow()
            }.build()

        return FileSpec
            .builder(spec.viewModel.packageName, spec.dispatchFileName)
            .addFileComment(GENERATED_FILE_COMMENT)
            .apply {
                if (spec.dispatchable || spec.actions.any { it.takesNavigator }) {
                    addAnnotation(internalApiOptIn)
                }
            }.addFunction(function)
            .apply {
                if (spec.dispatchable) {
                    addProperty(decoder(spec, validators))
                }
                if (validators.any { it.needsLength }) {
                    addFunction(IntentValidationGenerator.lengthFunction)
                }
                regexNames.forEach { (pattern, name) ->
                    addProperty(
                        PropertySpec
                            .builder(name, Regex::class, KModifier.PRIVATE)
                            .initializer("%T(%S)", Regex::class, pattern)
                            .build(),
                    )
                }
                validators.flatMap { it.functions(regexNames) }.forEach { addFunction(it) }
            }.build()
    }

    private fun classSet(types: List<ClassName>): CodeBlock = if (types.isEmpty()) {
        CodeBlock.of("emptySet()")
    } else {
        CodeBlock.of("setOf(%L)", joinArguments(types.map { CodeBlock.of("%T::class", it) }))
    }

    private fun joinArguments(arguments: List<CodeBlock>): CodeBlock = CodeBlock
        .builder()
        .apply {
            arguments.forEachIndexed { index, argument ->
                if (index > 0) {
                    add(", ")
                }
                add(argument)
            }
        }.build()

    private fun decoder(
        spec: ViewModelSpec,
        validators: List<IntentValidationGenerator>,
    ): PropertySpec {
        val decoder = ClassName("com.keltam.kore", "KoreIntentDecoder")
        val validationException = ClassName("com.keltam.kore", "KoreIntentValidationException")
        val json = ClassName("kotlinx.serialization.json", "Json")
        val jsonArray = ClassName("kotlinx.serialization.json", "JsonArray")
        val jsonPrimitive = MemberName("kotlinx.serialization.json", "JsonPrimitive")
        val jsonObject = MemberName("kotlinx.serialization.json", "jsonObject")
        val serializer = MemberName("kotlinx.serialization", "serializer")
        // La representación polimórfica con array mantiene el nombre serial fuera de los campos del intent.
        return PropertySpec
            .builder(spec.decoderName, decoder.parameterizedBy(spec.intent), KModifier.INTERNAL)
            .initializer(
                CodeBlock
                    .builder()
                    .add(
                        "%T { useArrayPolymorphism = true; useAlternativeNames = false }.let { format ->\n",
                        json,
                    ).indent()
                    .add("%T { type, payload ->\n", decoder)
                    .indent()
                    .addStatement("val intentSerializer = %M<%T>()", serializer, spec.intent)
                    .addStatement("val fields = format.parseToJsonElement(payload).%M", jsonObject)
                    .addStatement(
                        "val intent = format.decodeFromJsonElement(intentSerializer, %T(listOf(%M(type), fields)))",
                        jsonArray,
                        jsonPrimitive,
                    ).apply {
                        if (validators.isNotEmpty()) {
                            addStatement("val validate = when (type) {").indent()
                            validators.forEach { addStatement("%S -> ::%N", it.serialName, it.functionName) }
                            addStatement("else -> null")
                            unindent().addStatement("}")
                            beginControlFlow("if (validate != null)")
                            addStatement("val violations = validate(fields)")
                            addStatement("if (violations.isNotEmpty()) throw %T(type, violations)", validationException)
                            endControlFlow()
                        }
                    }.addStatement("intent")
                    .unindent()
                    .add("}\n")
                    .unindent()
                    .add("}")
                    .build(),
            ).build()
    }
}
