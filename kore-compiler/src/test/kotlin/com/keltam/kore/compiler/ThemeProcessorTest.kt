package com.keltam.kore.compiler

import com.tschuchort.compiletesting.KotlinCompilation.ExitCode
import com.tschuchort.compiletesting.SourceFile
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCompilerApi::class)
internal class ThemeProcessorTest {
    private fun source(declaration: String) = SourceFile.kotlin(
        "Tema.kt",
        """
        package demo

        import androidx.compose.runtime.Composable
        import com.keltam.kore.KoreTheme

        $declaration
    """,
    )

    @Test
    fun givenPublicThemeWithDefaults_whenCompiled_thenGeneratesNothing() {
        val result =
            compile(
                source(
                    """
            @KoreTheme @Composable
            fun Tema(dark: Boolean = false, content: @Composable () -> Unit) { content() }
        """,
                ),
            )
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        assertTrue(result.generatedFiles().isEmpty())
    }

    @Test
    fun givenNonComposable_whenCompiled_thenRejectsTheme() {
        assertError(
            "@KoreTheme requiere una función @Composable",
            source("@KoreTheme fun Tema(content: @Composable () -> Unit) {}"),
        )
    }

    @Test
    fun givenMember_whenCompiled_thenRejectsTheme() {
        assertError(
            "@KoreTheme requiere una función de nivel superior",
            source("object Marca { @KoreTheme @Composable fun Tema(content: @Composable () -> Unit) {} }"),
        )
    }

    @Test
    fun givenInternalTheme_whenCompiled_thenRejectsTheme() {
        assertError(
            "@KoreTheme requiere una función pública",
            source("@KoreTheme @Composable internal fun Tema(content: @Composable () -> Unit) {}"),
        )
    }

    @Test
    fun givenThemeWithUnannotatedOverload_whenCompiled_thenRejectsTheme() {
        assertError(
            "@KoreTheme tiene sobrecargas",
            source(
                """
                @KoreTheme @Composable fun Marca(dark: Boolean = false, content: @Composable () -> Unit) {}
                @Composable fun Marca(color: Int = 0, content: @Composable () -> Unit) {}
            """,
            ),
        )
    }

    @Test
    fun givenExtension_whenCompiled_thenRejectsTheme() {
        assertError(
            "@KoreTheme no admite receptor",
            source("@KoreTheme @Composable fun String.Tema(content: @Composable () -> Unit) {}"),
        )
    }

    @Test
    fun givenGenericTheme_whenCompiled_thenRejectsTheme() {
        assertError(
            "@KoreTheme no admite parámetros de tipo",
            source("@KoreTheme @Composable fun <T> Tema(content: @Composable () -> Unit) {}"),
        )
    }

    @Test
    fun givenInvalidTheme_whenDesignCheckIsOff_thenStillRejectsSignature() {
        val result = compile(
            source("@KoreTheme @Composable fun Tema() {}"),
            options = mapOf("kore.design" to "true", "kore.layer" to "design", "kore.designCheck" to "off"),
        )
        assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        assertContains(
            result.messages,
            "[Kore] @KoreTheme requiere content: @Composable () -> Unit como último parámetro",
        )
    }

    @Test
    fun givenContextParameter_whenCompiled_thenRejectsTheme() {
        assertError(
            "@KoreTheme no admite parámetros de contexto",
            source("context(label: String) @KoreTheme @Composable fun Tema(content: @Composable () -> Unit) {}"),
        )
    }

    @Test
    fun givenMissingContent_whenCompiled_thenRejectsTheme() {
        assertError(
            "@KoreTheme requiere content: @Composable () -> Unit como último parámetro",
            source("@KoreTheme @Composable fun Tema() {}"),
        )
    }

    @Test
    fun givenRequiredArgument_whenCompiled_thenRejectsTheme() {
        assertError(
            "@KoreTheme requiere valores por defecto antes de content",
            source("@KoreTheme @Composable fun Tema(dark: Boolean, content: @Composable () -> Unit) {}"),
        )
    }

    @Test
    fun givenPlainLambda_whenCompiled_thenRejectsTheme() {
        assertError(
            "@KoreTheme requiere content: @Composable () -> Unit como último parámetro",
            source("@KoreTheme @Composable fun Tema(content: () -> Unit) {}"),
        )
    }

    @Test
    fun givenWrongName_whenCompiled_thenRejectsTheme() {
        assertError(
            "@KoreTheme requiere content: @Composable () -> Unit como último parámetro",
            source("@KoreTheme @Composable fun Tema(body: @Composable () -> Unit) {}"),
        )
    }

    @Test
    fun givenMisplacedContent_whenCompiled_thenRejectsTheme() {
        assertError(
            "@KoreTheme requiere content: @Composable () -> Unit como último parámetro",
            source("@KoreTheme @Composable fun Tema(content: @Composable () -> Unit, dark: Boolean = false) {}"),
        )
    }

    @Test
    fun givenWrongReturn_whenCompiled_thenRejectsTheme() {
        assertError(
            "@KoreTheme requiere content: @Composable () -> Unit como último parámetro",
            source("@KoreTheme @Composable fun Tema(content: @Composable () -> String) {}"),
        )
    }

    @Test
    fun givenLambdaArgument_whenCompiled_thenRejectsTheme() {
        assertError(
            "@KoreTheme requiere content: @Composable () -> Unit como último parámetro",
            source("@KoreTheme @Composable fun Tema(content: @Composable (Int) -> Unit) {}"),
        )
    }

    @Test
    fun givenTwoThemes_whenCompiledInDesignOnlyMode_thenRejectsDuplicates() {
        val result = compile(
            source(
                """
                @KoreTheme @Composable fun Uno(content: @Composable () -> Unit) {}
                @KoreTheme @Composable fun Dos(content: @Composable () -> Unit) {}
            """,
            ),
            options = mapOf("kore.designOnly" to "true"),
        )
        assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        assertContains(result.messages, "[Kore] Solo se admite un @KoreTheme por módulo")
    }
}
