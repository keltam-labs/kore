package com.keltam.kore.compiler.generator

import com.keltam.kore.compiler.resolver.IntentPayload
import com.keltam.kore.compiler.resolver.PayloadObject
import com.keltam.kore.compiler.resolver.PayloadValue
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.LIST
import com.squareup.kotlinpoet.MUTABLE_LIST
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.STRING
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.long

internal class IntentValidationGenerator(
    payload: IntentPayload,
    index: Int,
) {
    private val validated = payload.validatedObjects()
    private val root = payload.root
    private val objects = payload.definitions.filterKeys { it in validated }
    private val names = objects.keys.withIndex().associate { (id, key) -> key to "validateIntent${index}Object$id" }
    val functionName = "validateIntent$index"
    val serialName = payload.serialName
    val needed = root.fields.any { it.value.needsValidation(validated) }
    val needsLength = (objects.values + root).any { shape -> shape.fields.any { it.value.needsLength() } }

    val patterns = (objects.values + root).flatMap { shape ->
        shape.fields.flatMap { field -> field.value.rules.mapNotNull { it.runtimePattern } }
    }

    fun functions(regexNames: Map<String, String>): List<FunSpec> = listOf(
        FunSpec
            .builder(functionName)
            .addModifiers(KModifier.PRIVATE)
            .addParameter("payload", jsonElement)
            .returns(LIST.parameterizedBy(violation))
            .addCode("return buildList {\n")
            .addCode(CodeBlock.of("⇥%N(payload, %S, this)\n⇤", rootFunction, ""))
            .addCode("}\n")
            .build(),
        objectFunction(rootFunction, root, regexNames),
    ) + objects.map { (name, shape) -> objectFunction(names.getValue(name), shape, regexNames) }

    private val rootFunction get() = "${functionName}Root"

    private fun objectFunction(
        name: String,
        shape: PayloadObject,
        regexNames: Map<String, String>,
    ): FunSpec = FunSpec
        .builder(name)
        .addModifiers(KModifier.PRIVATE)
        .addParameter("payload", jsonElement)
        .addParameter("path", STRING)
        .addParameter("violations", MUTABLE_LIST.parameterizedBy(violation))
        .addCode(
            CodeBlock
                .builder()
                .apply {
                    addStatement("val fields = (payload as? %T) ?: return", jsonObject)
                    shape.fields.filter { it.value.needsValidation(validated) }.forEach { field ->
                        add("fields[%S]?.let { value0 ->\n", field.name).indent()
                        addStatement("val path0 = path + %S", "/" + escapePointer(field.name))
                        validate(field.value, 0, regexNames)
                        unindent().add("}\n")
                    }
                }.build(),
        ).build()

    private fun CodeBlock.Builder.validate(
        shape: PayloadValue,
        depth: Int,
        regexNames: Map<String, String>,
    ) {
        val value = "value$depth"
        val path = "path$depth"
        if (shape.rules.isNotEmpty()) {
            when (shape.type) {
                "integer" -> addStatement("val actual = (%N as? %T)?.content?.toLongOrNull()", value, jsonPrimitive)
                "number" -> addStatement("val actual = (%N as? %T)?.content?.toDoubleOrNull()", value, jsonPrimitive)
                "string" -> addStatement("val actual = (%N as? %T)?.%M", value, jsonPrimitive, contentOrNull)
                "array" -> addStatement("val actual = (%N as? %T)?.size", value, jsonArray)
                else -> error("Tipo sin soporte para restricciones: ${shape.type}")
            }
            beginControlFlow("if (actual != null)")
            if (shape.rules.any { it.keyword.endsWith("Length") }) {
                addStatement("val length = %N(actual)", lengthFunction.name)
            }
            val (patterns, checks) = shape.rules.partition { it.keyword == "pattern" }
            val guardPattern = patterns.isNotEmpty() && checks.isNotEmpty()
            if (guardPattern) {
                addStatement("val previousViolations = violations.size")
            }
            (checks + patterns).forEach { rule ->
                val bound = when (shape.type) {
                    "integer" -> if (rule.value.long == Long.MIN_VALUE) {
                        CodeBlock.of("%T.MIN_VALUE", Long::class)
                    } else {
                        CodeBlock.of("%L", "${rule.value.long}L")
                    }
                    "number" -> CodeBlock.of("%L", rule.value.double)
                    "array" -> CodeBlock.of("%L", rule.value.int)
                    else -> if (rule.keyword.endsWith("Length")) {
                        CodeBlock.of("%L", rule.value.int)
                    } else {
                        CodeBlock.of("%N", regexNames.getValue(requireNotNull(rule.runtimePattern)))
                    }
                }
                val fails = when (rule.keyword) {
                    "minimum" -> CodeBlock.of("!(actual >= %L)", bound)
                    "maximum" -> CodeBlock.of("!(actual <= %L)", bound)
                    "minLength" -> CodeBlock.of("length < %L", bound)
                    "maxLength" -> CodeBlock.of("length > %L", bound)
                    "minItems" -> CodeBlock.of("actual < %L", bound)
                    "maxItems" -> CodeBlock.of("actual > %L", bound)
                    "pattern", "notBlank" -> CodeBlock.of("!%L.containsMatchIn(actual)", bound)
                    else -> error("Restricción desconocida: ${rule.keyword}")
                }
                if (rule.keyword == "pattern" && guardPattern) {
                    beginControlFlow("if (violations.size == previousViolations && %L)", fails)
                } else {
                    beginControlFlow("if (%L)", fails)
                }
                addStatement("violations += %T(%N, %S, %S)", violation, path, rule.keyword, rule.message)
                endControlFlow()
            }
            endControlFlow()
        }
        shape.ref?.let { names[it] }?.let { addStatement("%N(%N, %N, violations)", it, value, path) }
        val next = depth + 1
        val variants = shape.variants.orEmpty().filterValues { it.needsValidation(validated) }
        if (variants.isNotEmpty()) {
            add("(%N as? %T)?.let { tuple%L ->\n", value, jsonArray, next).indent()
            addStatement("val value%L = tuple%L[1]", next, next)
            addStatement("val path%L = %N + %S", next, path, "/1")
            beginControlFlow("when ((tuple%L[0] as? %T)?.%M)", next, jsonPrimitive, contentOrNull)
            variants.forEach { (serialName, variant) ->
                beginControlFlow("%S ->", serialName)
                validate(variant, next, regexNames)
                endControlFlow()
            }
            addStatement("else -> Unit")
            endControlFlow()
            unindent().add("}\n")
        }
        shape.items?.takeIf { it.needsValidation(validated) }?.let { item ->
            add("(%N as? %T)?.forEachIndexed { index%L, value%L ->\n", value, jsonArray, next, next).indent()
            addStatement("val path%L = %N + %S + index%L", next, path, "/", next)
            validate(item, next, regexNames)
            unindent().add("}\n")
        }
        shape.mapValue?.takeIf { it.needsValidation(validated) }?.let { entry ->
            add("(%N as? %T)?.forEach { (key%L, value%L) ->\n", value, jsonObject, next, next).indent()
            addStatement(
                "val path%L = %N + %S + key%L.replace(%S, %S).replace(%S, %S)",
                next,
                path,
                "/",
                next,
                "~",
                "~0",
                "/",
                "~1",
            )
            validate(entry, next, regexNames)
            unindent().add("}\n")
        }
    }

    companion object {
        private val jsonElement = ClassName("kotlinx.serialization.json", "JsonElement")
        private val jsonObject = ClassName("kotlinx.serialization.json", "JsonObject")
        private val jsonArray = ClassName("kotlinx.serialization.json", "JsonArray")
        private val jsonPrimitive = ClassName("kotlinx.serialization.json", "JsonPrimitive")
        private val contentOrNull = MemberName("kotlinx.serialization.json", "contentOrNull")
        private val violation = ClassName("com.keltam.kore", "KoreIntentViolation")

        private fun escapePointer(key: String) = key.replace("~", "~0").replace("/", "~1")

        // JSON Schema mide puntos de código, mientras que String.length cuenta unidades UTF-16.
        val lengthFunction: FunSpec = FunSpec
            .builder("intentCodePointCount")
            .addModifiers(KModifier.PRIVATE)
            .addParameter("text", STRING)
            .returns(Int::class)
            .addStatement("var count = text.length")
            .beginControlFlow("for (index in 1 until text.length)")
            .beginControlFlow("if (text[index - 1] in '\\uD800'..'\\uDBFF' && text[index] in '\\uDC00'..'\\uDFFF')")
            .addStatement("count--")
            .endControlFlow()
            .endControlFlow()
            .addStatement("return count")
            .build()
    }
}
