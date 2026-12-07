package com.gucodero.kore.compiler.generator

import com.gucodero.kore.compiler.model.ViewModelSpec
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

    fun generate(spec: ViewModelSpec): FileSpec {
        val function = FunSpec.builder(spec.dispatchFunctionName)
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
                    val argument = if (action.takesIntent) "intent" else ""
                    addStatement("is %T -> viewModel.%N($argument)", action.intent, action.functionName)
                }
                endControlFlow()
            }
            .build()

        return FileSpec.builder(spec.viewModel.packageName, "${spec.viewModel.simpleNames.joinToString("")}Dispatch")
            .addFileComment(GENERATED_FILE_COMMENT)
            .addFunction(function)
            .apply { if (spec.dispatchable) addProperty(decoder(spec)) }
            .build()
    }

    private fun decoder(spec: ViewModelSpec): PropertySpec {
        val decoder = ClassName("com.gucodero.kore", "KoreIntentDecoder")
        val json = ClassName("kotlinx.serialization.json", "Json")
        val jsonArray = ClassName("kotlinx.serialization.json", "JsonArray")
        val jsonPrimitive = MemberName("kotlinx.serialization.json", "JsonPrimitive")
        val jsonObject = MemberName("kotlinx.serialization.json", "jsonObject")
        val serializer = MemberName("kotlinx.serialization", "serializer")
        // La representación polimórfica con array mantiene el nombre serial fuera de los campos del intent.
        return PropertySpec.builder(spec.decoderName, decoder.parameterizedBy(spec.intent), KModifier.INTERNAL)
            .initializer(
                CodeBlock.builder()
                    .add("%T { useArrayPolymorphism = true }.let { format ->\n", json).indent()
                    .add("%T { type, payload ->\n", decoder).indent()
                    .addStatement("val intentSerializer = %M<%T>()", serializer, spec.intent)
                    .addStatement("val fields = format.parseToJsonElement(payload).%M", jsonObject)
                    .addStatement(
                        "format.decodeFromJsonElement(intentSerializer, %T(listOf(%M(type), fields)))",
                        jsonArray,
                        jsonPrimitive,
                    )
                    .unindent().add("}\n")
                    .unindent().add("}")
                    .build(),
            )
            .build()
    }
}
