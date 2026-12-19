package com.keltam.kore.compiler

import com.tschuchort.compiletesting.KotlinCompilation.ExitCode
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlinx.serialization.compiler.extensions.SerializationComponentRegistrar
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalCompilerApi::class)
class IntentConstraintsProcessorTest {
    @Test
    fun givenConstrainedPayload_whenCompiledAndDispatched_thenSchemaAndValidationAgree() {
        val feature =
            compile(
                constrainedSource(),
                constraintDispatchCheck(),
                options = mapOf(pair = "kore.moduleId" to "limits"),
            ) {
                compilerPluginRegistrars = listOf(element = SerializationComponentRegistrar())
            }
        assertEquals(
            expected = ExitCode.OK,
            actual = feature.exitCode,
            message = feature.messages,
        )
        val vm = modules(json = feature.run(className = "limits.Check")).single().objects(key = "viewModels").single()
        assertEquals(
            expected = "Acciones recibidas",
            actual = vm
                .getValue(key = "uiState")
                .jsonObject
                .objects(key = "fields")
                .single()
                .string(key = "description"),
        )
        val intent = vm.objects(key = "intents").single()
        assertEquals(
            expected = "Guarda el formulario",
            actual = intent.string(key = "description"),
        )
        val schema = intent.getValue(key = "inputSchema").jsonObject
        assertEquals(
            expected = "https://json-schema.org/draft/2020-12/schema",
            actual = schema.string(key = "\$schema"),
        )
        assertEquals(
            expected = JsonPrimitive(value = false),
            actual = schema.getValue(key = "additionalProperties"),
        )
        assertEquals(
            expected = listOf("id", "rating", "title", "labels", "parts", "lookup", "mode", "enabled", "odd"),
            actual = schema.getValue(key = "required").jsonArray.map { it.jsonPrimitive.content },
        )
        val properties = schema.getValue(key = "properties").jsonObject
        assertFalse(actual = "ignored" in properties)
        assertFalse(actual = "legacyTitle" in properties)

        fun property(name: String) = properties.getValue(key = name).jsonObject
        assertEquals(
            expected = JsonPrimitive(value = 9_007_199_254_740_993L),
            actual = property(name = "id").getValue(key = "minimum"),
        )
        assertEquals(
            expected = JsonPrimitive(value = 9_007_199_254_740_994L),
            actual = property(name = "id").getValue(key = "maximum"),
        )
        assertEquals(
            expected = JsonPrimitive(value = -1.5),
            actual = property(name = "rating").getValue(key = "minimum"),
        )
        assertEquals(
            expected = JsonPrimitive(value = 2.5),
            actual = property(name = "rating").getValue(key = "maximum"),
        )
        assertEquals(
            expected = "Título visible",
            actual = property(name = "title").string(key = "description"),
        )
        assertEquals(
            expected = JsonPrimitive(value = 1),
            actual = property(name = "title").getValue(key = "minLength"),
        )
        assertEquals(
            expected = JsonPrimitive(value = 3),
            actual = property(name = "title").getValue(key = "maxLength"),
        )
        assertEquals(
            expected = "X",
            actual = property(name = "title").objects(key = "allOf").first().string(key = "pattern"),
        )
        assertEquals(
            expected = JsonPrimitive(value = 1),
            actual = property(name = "labels").getValue(key = "minItems"),
        )
        assertEquals(
            expected = JsonPrimitive(value = 2),
            actual = property(name = "labels").getValue(key = "maxItems"),
        )
        assertEquals(
            expected = "string",
            actual = property(name = "labels").getValue(key = "items").jsonObject.string(key = "type"),
        )
        assertEquals(
            expected = listOf("number", "null"),
            actual = property(name = "ratio").getValue(key = "type").jsonArray.map { it.jsonPrimitive.content },
        )
        assertEquals(
            expected = listOf("quick", "SLOW"),
            actual = property(name = "mode").getValue(key = "enum").jsonArray.map { it.jsonPrimitive.content },
        )
        assertEquals(
            expected = "boolean",
            actual = property(name = "enabled").string(key = "type"),
        )
        assertContains(
            charSequence = property(name = "odd").string(key = "description"),
            other = "limits.Odd",
        )
        assertFalse(actual = "type" in property(name = "odd"))
        val itemTypes = property(name = "parts").getValue(key = "items").jsonObject.objects(key = "anyOf")
        assertEquals(
            expected = "#/\$defs/limits.Part",
            actual = itemTypes.first().string(key = "\$ref"),
        )
        assertEquals(
            expected = "null",
            actual = itemTypes.last().string(key = "type"),
        )
        assertEquals(
            expected = "#/\$defs/limits.Part",
            actual = property(name = "lookup").getValue(key = "additionalProperties").jsonObject.string(key = "\$ref"),
        )
        val part = schema
            .getValue(key = "\$defs")
            .jsonObject
            .getValue(key = "limits.Part")
            .jsonObject
        assertEquals(
            expected = "Parte del formulario",
            actual = part.string(key = "description"),
        )
        assertEquals(
            expected = JsonPrimitive(value = 3),
            actual = part
                .getValue(key = "properties")
                .jsonObject
                .getValue(key = "part~/name")
                .jsonObject
                .getValue(key = "minLength"),
        )
        val variants = property(name = "details").objects(key = "oneOf")
        assertEquals(
            expected = 3,
            actual = variants.size,
        )
        val textVariant = variants.single {
            it["prefixItems"]
                ?.jsonArray
                ?.first()
                ?.jsonObject
                ?.get(key = "const") == JsonPrimitive(value = "text")
        }
        assertEquals(
            expected = "array",
            actual = textVariant.string(key = "type"),
        )
        assertEquals(
            expected = JsonPrimitive(value = 2),
            actual = textVariant.getValue(key = "minItems"),
        )
        assertEquals(
            expected = JsonPrimitive(value = 2),
            actual = textVariant.getValue(key = "maxItems"),
        )
        assertEquals(
            expected = "#/\$defs/limits.Details.Text",
            actual = textVariant.objects(key = "prefixItems")[1].string(key = "\$ref"),
        )
        val emptyVariant = variants.single {
            it["prefixItems"]
                ?.jsonArray
                ?.first()
                ?.jsonObject
                ?.get(key = "const") ==
                JsonPrimitive(value = "limits.Details.Options.Empty")
        }
        assertEquals(
            expected = "#/\$defs/limits.Details.Options.Empty",
            actual = emptyVariant.objects(key = "prefixItems")[1].string(key = "\$ref"),
        )
        assertEquals(
            expected = "null",
            actual = variants.last().string(key = "type"),
        )
        val textFields = schema
            .getValue(key = "\$defs")
            .jsonObject
            .getValue(key = "limits.Details.Text")
            .jsonObject
            .getValue(key = "properties")
            .jsonObject
        val whitespace = Regex(pattern = textFields.getValue(key = "space").jsonObject.string(key = "pattern"))
        val notBlank = Regex(pattern = property(name = "title").objects(key = "allOf").last().string(key = "pattern"))
        for (char in Char.MIN_VALUE..Char.MAX_VALUE) {
            assertEquals(
                expected = char.isWhitespace(),
                actual = whitespace.containsMatchIn(input = char.toString()),
            )
            assertEquals(
                expected = !char.isWhitespace(),
                actual = notBlank.containsMatchIn(input = char.toString()),
            )
        }
        assertFalse(actual = "oneOf" in property(name = "extension"))
        assertContains(
            charSequence = feature.messages,
            other = "[Kore] El polimorfismo abierto de limits.Extension no valida las restricciones",
        )
        val generated = feature.generatedFilesByName().getValue(key = "FormViewModelDispatch.kt")
        assertEquals(
            expected = 1,
            actual = Regex(pattern = """= Regex\("X"\)""").findAll(input = generated).count(),
        )
        assertEquals(
            expected = "ok",
            actual = feature.run(className = "limits.DispatchCheck"),
        )
    }

    @Test
    fun givenInvalidConstraints_whenCompiled_thenKspReportsEachInvalidAnnotation() {
        val feature = compile(
            constrainedSource(invalid = true),
            options = mapOf(pair = "kore.moduleId" to "limits"),
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = feature.exitCode,
            message = feature.messages,
        )
        listOf(
            "[Kore] id: @Length requiere un String",
            "[Kore] id: @Min debe ser menor o igual que @Max",
            "[Kore] rating: @DecimalMax requiere un límite finito",
            "[Kore] title: @Pattern contiene una regex inválida",
            "[Kore] labels: @Size requiere límites no negativos",
            "[Kore] name: @Pattern contiene una regex inválida",
        ).forEach {
            assertContains(
                charSequence = feature.messages,
                other = it,
            )
        }
    }

    @Test
    fun givenRiskyPatterns_whenCompiled_thenKspRejectsEachPattern() {
        val result =
            compile(
                patternSource(
                    fields = """
            @Length(max = 100) @Pattern("(a+)+") val nested: String,
            @Length(max = 100) @Pattern("(\\w*)*") val escapedClass: String,
            @Length(max = 100) @Pattern("(a|aa)+") val overlapping: String,
            @Length(max = 100) @Pattern("(?:(a{2})){2,}") val nestedBounded: String,
            @Length(max = 100) @Pattern("((ab|ab.)c)+") val nestedAlternatives: String,
            @Length(max = 100) @Pattern("([ab]|a)+") val ambiguousClass: String,
                    """.trimIndent(),
                ),
            )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        listOf("nested", "escapedClass", "overlapping", "nestedBounded", "nestedAlternatives", "ambiguousClass")
            .forEach {
                assertContains(
                    charSequence = result.messages,
                    other = "[Kore] $it: @Pattern contiene una regex con riesgo de backtracking catastrófico",
                )
            }
    }

    @Test
    fun givenPortablePatternsWithoutRiskyGroups_whenCompiled_thenKspAcceptsThem() {
        val result =
            compile(
                patternSource(
                    fields = """
            @Length(max = 100) @Pattern("^\\d+(\\.\\d{1,2})?$") val decimal: String,
            @Length(max = 100) @Pattern("(\\d{3}-)?\\d{4}") val phone: String,
            @Length(max = 100) @Pattern("(a+){0,1}") val optional: String,
            @Length(max = 100) @Pattern("(a+){2}") val fixed: String,
            @Length(max = 100) @Pattern("(a|aa){2,4}") val bounded: String,
            @Length(max = 100) @Pattern("(?:ab|ac)+") val disjoint: String,
            @Length(max = 100) @Pattern("(a+|b+)") val unquantified: String,
            @Length(max = 100) @Pattern("([+*?()|]|x)") val literalClass: String,
            @Length(max = 100) @Pattern("([+*?()|]){2}") val repeatedClass: String,
            @Length(max = 100) @Pattern("(a\\+)+?") val escapedQuantifier: String,
                    """.trimIndent(),
                ),
            )
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
    }

    @Test
    fun givenPatternWithoutMaximumLength_whenCompiled_thenKspRequiresMaximum() {
        val result =
            compile(
                patternSource(
                    fields = """
            @Pattern("a+") val missing: String,
            @Length(min = 1) @Pattern("a+") val unbounded: String,
                    """.trimIndent(),
                ),
            )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        listOf("missing", "unbounded").forEach {
            assertContains(
                charSequence = result.messages,
                other = "[Kore] $it: @Pattern requiere @Length(max = …)",
            )
        }
    }

    @Test
    fun givenUnresolvedConstrainedType_whenCompiled_thenKspReportsTheField() {
        val result = compile(patternSource(fields = "@Length(max = 3) val unresolved: Missing"))
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "[Kore] unresolved: no se puede resolver el tipo del campo con restricciones",
        )
    }
}
