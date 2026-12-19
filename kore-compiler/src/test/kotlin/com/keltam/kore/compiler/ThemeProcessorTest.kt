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
        name = "Tema.kt",
        contents = """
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
                    declaration = """
            @KoreTheme @Composable
            fun Tema(dark: Boolean = false, content: @Composable () -> Unit) { content() }
        """,
                ),
            )
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        assertTrue(actual = result.generatedFiles().isEmpty())
    }

    @Test
    fun givenNonComposable_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme requiere una función @Composable",
            source(declaration = "@KoreTheme fun Tema(content: @Composable () -> Unit) {}"),
        )
    }

    @Test
    fun givenMember_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme requiere una función de nivel superior",
            source(
                declaration = "object Marca { @KoreTheme @Composable fun Tema(content: @Composable () -> Unit) {} }",
            ),
        )
    }

    @Test
    fun givenInternalTheme_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme requiere una función pública",
            source(declaration = "@KoreTheme @Composable internal fun Tema(content: @Composable () -> Unit) {}"),
        )
    }

    @Test
    fun givenThemeWithUnannotatedOverload_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme tiene sobrecargas",
            source(
                declaration = """
                @KoreTheme @Composable fun Marca(dark: Boolean = false, content: @Composable () -> Unit) {}
                @Composable fun Marca(color: Int = 0, content: @Composable () -> Unit) {}
            """,
            ),
        )
    }

    @Test
    fun givenExtension_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme no admite receptor",
            source(declaration = "@KoreTheme @Composable fun String.Tema(content: @Composable () -> Unit) {}"),
        )
    }

    @Test
    fun givenGenericTheme_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme no admite parámetros de tipo",
            source(declaration = "@KoreTheme @Composable fun <T> Tema(content: @Composable () -> Unit) {}"),
        )
    }

    @Test
    fun givenInvalidTheme_whenDesignCheckIsOff_thenStillRejectsSignature() {
        val result = compile(
            source(declaration = "@KoreTheme @Composable fun Tema() {}"),
            options = mapOf("kore.design" to "true", "kore.layer" to "design", "kore.designCheck" to "off"),
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "[Kore] @KoreTheme requiere content: @Composable () -> Unit como último parámetro",
        )
    }

    @Test
    fun givenContextParameter_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme no admite parámetros de contexto",
            source(
                declaration = "context(label: String) @KoreTheme @Composable " +
                    "fun Tema(content: @Composable () -> Unit) {}",
            ),
        )
    }

    @Test
    fun givenMissingContent_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme requiere content: @Composable () -> Unit como último parámetro",
            source(declaration = "@KoreTheme @Composable fun Tema() {}"),
        )
    }

    @Test
    fun givenRequiredArgument_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme requiere valores por defecto antes de content",
            source(declaration = "@KoreTheme @Composable fun Tema(dark: Boolean, content: @Composable () -> Unit) {}"),
        )
    }

    @Test
    fun givenPlainLambda_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme requiere content: @Composable () -> Unit como último parámetro",
            source(declaration = "@KoreTheme @Composable fun Tema(content: () -> Unit) {}"),
        )
    }

    @Test
    fun givenWrongName_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme requiere content: @Composable () -> Unit como último parámetro",
            source(declaration = "@KoreTheme @Composable fun Tema(body: @Composable () -> Unit) {}"),
        )
    }

    @Test
    fun givenMisplacedContent_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme requiere content: @Composable () -> Unit como último parámetro",
            source(
                declaration = "@KoreTheme @Composable " +
                    "fun Tema(content: @Composable () -> Unit, dark: Boolean = false) {}",
            ),
        )
    }

    @Test
    fun givenWrongReturn_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme requiere content: @Composable () -> Unit como último parámetro",
            source(declaration = "@KoreTheme @Composable fun Tema(content: @Composable () -> String) {}"),
        )
    }

    @Test
    fun givenLambdaArgument_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme requiere content: @Composable () -> Unit como último parámetro",
            source(declaration = "@KoreTheme @Composable fun Tema(content: @Composable (Int) -> Unit) {}"),
        )
    }

    @Test
    fun givenTwoThemes_whenCompiledInDesignOnlyMode_thenRejectsDuplicates() {
        val result = compile(
            source(
                declaration = """
                @KoreTheme @Composable fun Uno(content: @Composable () -> Unit) {}
                @KoreTheme @Composable fun Dos(content: @Composable () -> Unit) {}
            """,
            ),
            options = mapOf(pair = "kore.designOnly" to "true"),
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "[Kore] Solo se admite un @KoreTheme por módulo",
        )
    }
}
