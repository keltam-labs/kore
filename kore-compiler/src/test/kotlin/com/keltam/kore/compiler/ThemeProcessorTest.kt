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
        name = "Theme.kt",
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
            fun Theme(dark: Boolean = false, content: @Composable () -> Unit) { content() }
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
            expected = "@KoreTheme requires a @Composable function",
            source(declaration = "@KoreTheme fun Theme(content: @Composable () -> Unit) {}"),
        )
    }

    @Test
    fun givenMember_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme requires a top-level function",
            source(
                declaration = "object Brand { @KoreTheme @Composable fun Theme(content: @Composable () -> Unit) {} }",
            ),
        )
    }

    @Test
    fun givenInternalTheme_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme requires a public function",
            source(declaration = "@KoreTheme @Composable internal fun Theme(content: @Composable () -> Unit) {}"),
        )
    }

    @Test
    fun givenThemeWithUnannotatedOverload_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme is overloaded",
            source(
                declaration = """
                @KoreTheme @Composable fun Brand(dark: Boolean = false, content: @Composable () -> Unit) {}
                @Composable fun Brand(color: Int = 0, content: @Composable () -> Unit) {}
            """,
            ),
        )
    }

    @Test
    fun givenExtension_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme does not allow a receiver",
            source(declaration = "@KoreTheme @Composable fun String.Theme(content: @Composable () -> Unit) {}"),
        )
    }

    @Test
    fun givenGenericTheme_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme does not allow type parameters",
            source(declaration = "@KoreTheme @Composable fun <T> Theme(content: @Composable () -> Unit) {}"),
        )
    }

    @Test
    fun givenInvalidTheme_whenDesignCheckIsOff_thenStillRejectsSignature() {
        val result = compile(
            source(declaration = "@KoreTheme @Composable fun Theme() {}"),
            options = mapOf("kore.design" to "true", "kore.layer" to "design", "kore.designCheck" to "off"),
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "[Kore] @KoreTheme requires content: @Composable () -> Unit as the last parameter",
        )
    }

    @Test
    fun givenContextParameter_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme does not support context parameters",
            source(
                declaration = "context(label: String) @KoreTheme @Composable " +
                    "fun Theme(content: @Composable () -> Unit) {}",
            ),
        )
    }

    @Test
    fun givenMissingContent_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme requires content: @Composable () -> Unit as the last parameter",
            source(declaration = "@KoreTheme @Composable fun Theme() {}"),
        )
    }

    @Test
    fun givenRequiredArgument_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme requires default values before content",
            source(declaration = "@KoreTheme @Composable fun Theme(dark: Boolean, content: @Composable () -> Unit) {}"),
        )
    }

    @Test
    fun givenPlainLambda_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme requires content: @Composable () -> Unit as the last parameter",
            source(declaration = "@KoreTheme @Composable fun Theme(content: () -> Unit) {}"),
        )
    }

    @Test
    fun givenWrongName_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme requires content: @Composable () -> Unit as the last parameter",
            source(declaration = "@KoreTheme @Composable fun Theme(body: @Composable () -> Unit) {}"),
        )
    }

    @Test
    fun givenMisplacedContent_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme requires content: @Composable () -> Unit as the last parameter",
            source(
                declaration = "@KoreTheme @Composable " +
                    "fun Theme(content: @Composable () -> Unit, dark: Boolean = false) {}",
            ),
        )
    }

    @Test
    fun givenWrongReturn_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme requires content: @Composable () -> Unit as the last parameter",
            source(declaration = "@KoreTheme @Composable fun Theme(content: @Composable () -> String) {}"),
        )
    }

    @Test
    fun givenLambdaArgument_whenCompiled_thenRejectsTheme() {
        assertError(
            expected = "@KoreTheme requires content: @Composable () -> Unit as the last parameter",
            source(declaration = "@KoreTheme @Composable fun Theme(content: @Composable (Int) -> Unit) {}"),
        )
    }

    @Test
    fun givenTwoThemes_whenCompiledInDesignOnlyMode_thenRejectsDuplicates() {
        val result = compile(
            source(
                declaration = """
                @KoreTheme @Composable fun One(content: @Composable () -> Unit) {}
                @KoreTheme @Composable fun Two(content: @Composable () -> Unit) {}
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
            other = "[Kore] Only one @KoreTheme is allowed per module",
        )
    }
}
