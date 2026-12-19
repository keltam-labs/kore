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
                options = mapOf("kore.moduleId" to "limits"),
            ) {
                compilerPluginRegistrars = listOf(SerializationComponentRegistrar())
            }
        assertEquals(ExitCode.OK, feature.exitCode, feature.messages)
        val vm = modules(feature.run("limits.Check")).single().objects("viewModels").single()
        assertEquals(
            "Acciones recibidas",
            vm
                .getValue("uiState")
                .jsonObject
                .objects("fields")
                .single()
                .string("description"),
        )
        val intent = vm.objects("intents").single()
        assertEquals("Guarda el formulario", intent.string("description"))
        val schema = intent.getValue("inputSchema").jsonObject
        assertEquals("https://json-schema.org/draft/2020-12/schema", schema.string("\$schema"))
        assertEquals(JsonPrimitive(false), schema.getValue("additionalProperties"))
        assertEquals(
            listOf("id", "rating", "title", "labels", "parts", "lookup", "mode", "enabled", "odd"),
            schema.getValue("required").jsonArray.map { it.jsonPrimitive.content },
        )
        val properties = schema.getValue("properties").jsonObject
        assertFalse("ignored" in properties)
        assertFalse("legacyTitle" in properties)

        fun property(name: String) = properties.getValue(name).jsonObject
        assertEquals(JsonPrimitive(9_007_199_254_740_993L), property("id").getValue("minimum"))
        assertEquals(JsonPrimitive(9_007_199_254_740_994L), property("id").getValue("maximum"))
        assertEquals(JsonPrimitive(-1.5), property("rating").getValue("minimum"))
        assertEquals(JsonPrimitive(2.5), property("rating").getValue("maximum"))
        assertEquals("Título visible", property("title").string("description"))
        assertEquals(JsonPrimitive(1), property("title").getValue("minLength"))
        assertEquals(JsonPrimitive(3), property("title").getValue("maxLength"))
        assertEquals("X", property("title").objects("allOf").first().string("pattern"))
        assertEquals(JsonPrimitive(1), property("labels").getValue("minItems"))
        assertEquals(JsonPrimitive(2), property("labels").getValue("maxItems"))
        assertEquals("string", property("labels").getValue("items").jsonObject.string("type"))
        assertEquals(
            listOf("number", "null"),
            property("ratio").getValue("type").jsonArray.map { it.jsonPrimitive.content },
        )
        assertEquals(
            listOf("quick", "SLOW"),
            property("mode").getValue("enum").jsonArray.map { it.jsonPrimitive.content },
        )
        assertEquals("boolean", property("enabled").string("type"))
        assertContains(property("odd").string("description"), "limits.Odd")
        assertFalse("type" in property("odd"))
        val itemTypes = property("parts").getValue("items").jsonObject.objects("anyOf")
        assertEquals("#/\$defs/limits.Part", itemTypes.first().string("\$ref"))
        assertEquals("null", itemTypes.last().string("type"))
        assertEquals(
            "#/\$defs/limits.Part",
            property("lookup").getValue("additionalProperties").jsonObject.string("\$ref"),
        )
        val part = schema
            .getValue("\$defs")
            .jsonObject
            .getValue("limits.Part")
            .jsonObject
        assertEquals("Parte del formulario", part.string("description"))
        assertEquals(
            JsonPrimitive(3),
            part
                .getValue("properties")
                .jsonObject
                .getValue("part~/name")
                .jsonObject
                .getValue("minLength"),
        )
        val variants = property("details").objects("oneOf")
        assertEquals(3, variants.size)
        val textVariant = variants.single {
            it["prefixItems"]
                ?.jsonArray
                ?.first()
                ?.jsonObject
                ?.get("const") == JsonPrimitive("text")
        }
        assertEquals("array", textVariant.string("type"))
        assertEquals(JsonPrimitive(2), textVariant.getValue("minItems"))
        assertEquals(JsonPrimitive(2), textVariant.getValue("maxItems"))
        assertEquals("#/\$defs/limits.Details.Text", textVariant.objects("prefixItems")[1].string("\$ref"))
        val emptyVariant = variants.single {
            it["prefixItems"]
                ?.jsonArray
                ?.first()
                ?.jsonObject
                ?.get("const") ==
                JsonPrimitive("limits.Details.Options.Empty")
        }
        assertEquals("#/\$defs/limits.Details.Options.Empty", emptyVariant.objects("prefixItems")[1].string("\$ref"))
        assertEquals("null", variants.last().string("type"))
        val textFields = schema
            .getValue("\$defs")
            .jsonObject
            .getValue("limits.Details.Text")
            .jsonObject
            .getValue("properties")
            .jsonObject
        val whitespace = Regex(textFields.getValue("space").jsonObject.string("pattern"))
        val notBlank = Regex(property("title").objects("allOf").last().string("pattern"))
        for (char in Char.MIN_VALUE..Char.MAX_VALUE) {
            assertEquals(char.isWhitespace(), whitespace.containsMatchIn(char.toString()))
            assertEquals(!char.isWhitespace(), notBlank.containsMatchIn(char.toString()))
        }
        assertFalse("oneOf" in property("extension"))
        assertContains(
            feature.messages,
            "[Kore] El polimorfismo abierto de limits.Extension no valida las restricciones",
        )
        val generated = feature.generatedFilesByName().getValue("FormViewModelDispatch.kt")
        assertEquals(1, Regex("""= Regex\("X"\)""").findAll(generated).count())
        assertEquals("ok", feature.run("limits.DispatchCheck"))
    }

    @Test
    fun givenInvalidConstraints_whenCompiled_thenKspReportsEachInvalidAnnotation() {
        val feature = compile(
            constrainedSource(invalid = true),
            options = mapOf("kore.moduleId" to "limits"),
        )
        assertEquals(ExitCode.COMPILATION_ERROR, feature.exitCode, feature.messages)
        listOf(
            "[Kore] id: @Length requiere un String",
            "[Kore] id: @Min debe ser menor o igual que @Max",
            "[Kore] rating: @DecimalMax requiere un límite finito",
            "[Kore] title: @Pattern contiene una regex inválida",
            "[Kore] labels: @Size requiere límites no negativos",
            "[Kore] name: @Pattern contiene una regex inválida",
        ).forEach { assertContains(feature.messages, it) }
    }

    @Test
    fun givenRiskyPatterns_whenCompiled_thenKspRejectsEachPattern() {
        val result =
            compile(
                patternSource(
                    """
            @Length(max = 100) @Pattern("(a+)+") val nested: String,
            @Length(max = 100) @Pattern("(\\w*)*") val escapedClass: String,
            @Length(max = 100) @Pattern("(a|aa)+") val overlapping: String,
            @Length(max = 100) @Pattern("(?:(a{2})){2,}") val nestedBounded: String,
            @Length(max = 100) @Pattern("((ab|ab.)c)+") val nestedAlternatives: String,
            @Length(max = 100) @Pattern("([ab]|a)+") val ambiguousClass: String,
                    """.trimIndent(),
                ),
            )
        assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        listOf("nested", "escapedClass", "overlapping", "nestedBounded", "nestedAlternatives", "ambiguousClass")
            .forEach {
                assertContains(
                    result.messages,
                    "[Kore] $it: @Pattern contiene una regex con riesgo de backtracking catastrófico",
                )
            }
    }

    @Test
    fun givenPortablePatternsWithoutRiskyGroups_whenCompiled_thenKspAcceptsThem() {
        val result =
            compile(
                patternSource(
                    """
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
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
    }

    @Test
    fun givenPatternWithoutMaximumLength_whenCompiled_thenKspRequiresMaximum() {
        val result =
            compile(
                patternSource(
                    """
            @Pattern("a+") val missing: String,
            @Length(min = 1) @Pattern("a+") val unbounded: String,
                    """.trimIndent(),
                ),
            )
        assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        listOf("missing", "unbounded").forEach {
            assertContains(result.messages, "[Kore] $it: @Pattern requiere @Length(max = …)")
        }
    }

    @Test
    fun givenUnresolvedConstrainedType_whenCompiled_thenKspReportsTheField() {
        val result = compile(patternSource("@Length(max = 3) val unresolved: Missing"))
        assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        assertContains(result.messages, "[Kore] unresolved: no se puede resolver el tipo del campo con restricciones")
    }
}
