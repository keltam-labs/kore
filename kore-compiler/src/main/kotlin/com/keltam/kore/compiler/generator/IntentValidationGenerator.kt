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
    val needed = root.fields.any { it.value.needsValidation(objects = validated) }
    val needsLength = (objects.values + root).any { shape -> shape.fields.any { it.value.needsLength() } }

    val patterns = (objects.values + root).flatMap { shape ->
        shape.fields.flatMap { field -> field.value.rules.mapNotNull { it.runtimePattern } }
    }

    fun functions(regexNames: Map<String, String>): List<FunSpec> = listOf(
        FunSpec
            .builder(name = functionName)
            .addModifiers(KModifier.PRIVATE)
            .addParameter(
                name = "payload",
                type = jsonElement,
            ).returns(returnType = LIST.parameterizedBy(violation))
            .addCode(format = "return buildList {\n")
            .addCode(
                codeBlock = CodeBlock.of(
                    format = "⇥%N(payload, %S, this)\n⇤",
                    rootFunction,
                    "",
                ),
            ).addCode(format = "}\n")
            .build(),
        objectFunction(
            name = rootFunction,
            shape = root,
            regexNames = regexNames,
        ),
    ) +
        objects.map {
            (name, shape) ->
            objectFunction(
                name = names.getValue(key = name),
                shape = shape,
                regexNames = regexNames,
            )
        }

    private val rootFunction get() = "${functionName}Root"

    private fun objectFunction(
        name: String,
        shape: PayloadObject,
        regexNames: Map<String, String>,
    ): FunSpec = FunSpec
        .builder(name = name)
        .addModifiers(KModifier.PRIVATE)
        .addParameter(
            name = "payload",
            type = jsonElement,
        ).addParameter(
            name = "path",
            type = STRING,
        ).addParameter(
            name = "violations",
            type = MUTABLE_LIST.parameterizedBy(violation),
        ).addCode(
            codeBlock = CodeBlock
                .builder()
                .apply {
                    addStatement(
                        format = "val fields = (payload as? %T) ?: return",
                        jsonObject,
                    )
                    shape.fields.filter { it.value.needsValidation(objects = validated) }.forEach { field ->
                        add(
                            format = "fields[%S]?.let { value0 ->\n",
                            field.name,
                        ).indent()
                        addStatement(
                            format = "val path0 = path + %S",
                            "/" + escapePointer(key = field.name),
                        )
                        validate(
                            shape = field.value,
                            depth = 0,
                            regexNames = regexNames,
                        )
                        unindent().add(format = "}\n")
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
                "integer" -> addStatement(
                    format = "val actual = (%N as? %T)?.content?.toLongOrNull()",
                    value,
                    jsonPrimitive,
                )
                "number" -> addStatement(
                    format = "val actual = (%N as? %T)?.content?.toDoubleOrNull()",
                    value,
                    jsonPrimitive,
                )
                "string" -> addStatement(
                    format = "val actual = (%N as? %T)?.%M",
                    value,
                    jsonPrimitive,
                    contentOrNull,
                )
                "array" -> addStatement(
                    format = "val actual = (%N as? %T)?.size",
                    value,
                    jsonArray,
                )
                else -> error(message = "Tipo sin soporte para restricciones: ${shape.type}")
            }
            beginControlFlow(controlFlow = "if (actual != null)")
            if (shape.rules.any { it.keyword.endsWith(suffix = "Length") }) {
                addStatement(
                    format = "val length = %N(actual)",
                    lengthFunction.name,
                )
            }
            val (patterns, checks) = shape.rules.partition { it.keyword == "pattern" }
            val guardPattern = patterns.isNotEmpty() && checks.isNotEmpty()
            if (guardPattern) {
                addStatement(format = "val previousViolations = violations.size")
            }
            (checks + patterns).forEach { rule ->
                val bound = when (shape.type) {
                    "integer" -> if (rule.value.long == Long.MIN_VALUE) {
                        CodeBlock.of(
                            format = "%T.MIN_VALUE",
                            Long::class,
                        )
                    } else {
                        CodeBlock.of(
                            format = "%L",
                            "${rule.value.long}L",
                        )
                    }
                    "number" -> CodeBlock.of(
                        format = "%L",
                        rule.value.double,
                    )
                    "array" -> CodeBlock.of(
                        format = "%L",
                        rule.value.int,
                    )
                    else -> if (rule.keyword.endsWith(suffix = "Length")) {
                        CodeBlock.of(
                            format = "%L",
                            rule.value.int,
                        )
                    } else {
                        CodeBlock.of(
                            format = "%N",
                            regexNames.getValue(key = requireNotNull(value = rule.runtimePattern)),
                        )
                    }
                }
                val fails = when (rule.keyword) {
                    "minimum" -> CodeBlock.of(
                        format = "!(actual >= %L)",
                        bound,
                    )
                    "maximum" -> CodeBlock.of(
                        format = "!(actual <= %L)",
                        bound,
                    )
                    "minLength" -> CodeBlock.of(
                        format = "length < %L",
                        bound,
                    )
                    "maxLength" -> CodeBlock.of(
                        format = "length > %L",
                        bound,
                    )
                    "minItems" -> CodeBlock.of(
                        format = "actual < %L",
                        bound,
                    )
                    "maxItems" -> CodeBlock.of(
                        format = "actual > %L",
                        bound,
                    )
                    "pattern", "notBlank" -> CodeBlock.of(
                        format = "!%L.containsMatchIn(actual)",
                        bound,
                    )
                    else -> error(message = "Restricción desconocida: ${rule.keyword}")
                }
                if (rule.keyword == "pattern" && guardPattern) {
                    beginControlFlow(
                        controlFlow = "if (violations.size == previousViolations && %L)",
                        fails,
                    )
                } else {
                    beginControlFlow(
                        controlFlow = "if (%L)",
                        fails,
                    )
                }
                addStatement(
                    format = "violations += %T(%N, %S, %S)",
                    violation,
                    path,
                    rule.keyword,
                    rule.message,
                )
                endControlFlow()
            }
            endControlFlow()
        }
        shape.ref?.let { names[it] }?.let {
            addStatement(
                format = "%N(%N, %N, violations)",
                it,
                value,
                path,
            )
        }
        val next = depth + 1
        val variants = shape.variants.orEmpty().filterValues { it.needsValidation(objects = validated) }
        if (variants.isNotEmpty()) {
            add(
                format = "(%N as? %T)?.let { tuple%L ->\n",
                value,
                jsonArray,
                next,
            ).indent()
            addStatement(
                format = "val value%L = tuple%L[1]",
                next,
                next,
            )
            addStatement(
                format = "val path%L = %N + %S",
                next,
                path,
                "/1",
            )
            beginControlFlow(
                controlFlow = "when ((tuple%L[0] as? %T)?.%M)",
                next,
                jsonPrimitive,
                contentOrNull,
            )
            variants.forEach { (serialName, variant) ->
                beginControlFlow(
                    controlFlow = "%S ->",
                    serialName,
                )
                validate(
                    shape = variant,
                    depth = next,
                    regexNames = regexNames,
                )
                endControlFlow()
            }
            addStatement(format = "else -> Unit")
            endControlFlow()
            unindent().add(format = "}\n")
        }
        shape.items?.takeIf { it.needsValidation(objects = validated) }?.let { item ->
            add(
                format = "(%N as? %T)?.forEachIndexed { index%L, value%L ->\n",
                value,
                jsonArray,
                next,
                next,
            ).indent()
            addStatement(
                format = "val path%L = %N + %S + index%L",
                next,
                path,
                "/",
                next,
            )
            validate(
                shape = item,
                depth = next,
                regexNames = regexNames,
            )
            unindent().add(format = "}\n")
        }
        shape.mapValue?.takeIf { it.needsValidation(objects = validated) }?.let { entry ->
            add(
                format = "(%N as? %T)?.forEach { (key%L, value%L) ->\n",
                value,
                jsonObject,
                next,
                next,
            ).indent()
            addStatement(
                format = "val path%L = %N + %S + key%L.replace(%S, %S).replace(%S, %S)",
                next,
                path,
                "/",
                next,
                "~",
                "~0",
                "/",
                "~1",
            )
            validate(
                shape = entry,
                depth = next,
                regexNames = regexNames,
            )
            unindent().add(format = "}\n")
        }
    }

    companion object {
        private val jsonElement = ClassName(
            packageName = "kotlinx.serialization.json",
            "JsonElement",
        )
        private val jsonObject = ClassName(
            packageName = "kotlinx.serialization.json",
            "JsonObject",
        )
        private val jsonArray = ClassName(
            packageName = "kotlinx.serialization.json",
            "JsonArray",
        )
        private val jsonPrimitive = ClassName(
            packageName = "kotlinx.serialization.json",
            "JsonPrimitive",
        )
        private val contentOrNull = MemberName(
            packageName = "kotlinx.serialization.json",
            simpleName = "contentOrNull",
        )
        private val violation = ClassName(
            packageName = "com.keltam.kore",
            "KoreIntentViolation",
        )

        private fun escapePointer(key: String) = key
            .replace(
                oldValue = "~",
                newValue = "~0",
            ).replace(
                oldValue = "/",
                newValue = "~1",
            )

        // JSON Schema mide puntos de código, mientras que String.length cuenta unidades UTF-16.
        val lengthFunction: FunSpec = FunSpec
            .builder(name = "intentCodePointCount")
            .addModifiers(KModifier.PRIVATE)
            .addParameter(
                name = "text",
                type = STRING,
            ).returns(returnType = Int::class)
            .addStatement(format = "var count = text.length")
            .beginControlFlow(controlFlow = "for (index in 1 until text.length)")
            .beginControlFlow(
                controlFlow = "if (text[index - 1] in '\\uD800'..'\\uDBFF' && text[index] in '\\uDC00'..'\\uDFFF')",
            ).addStatement(format = "count--")
            .endControlFlow()
            .endControlFlow()
            .addStatement(format = "return count")
            .build()
    }
}
