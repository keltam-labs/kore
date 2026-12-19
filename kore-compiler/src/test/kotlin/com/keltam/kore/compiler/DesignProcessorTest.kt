package com.keltam.kore.compiler

import com.keltam.kore.OutsideTheme
import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.KotlinCompilation.ExitCode
import com.tschuchort.compiletesting.SourceFile
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalCompilerApi::class)
class DesignProcessorTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun givenConcreteValues_whenCheckingUi_thenReportsFileAndLine() {
        val cases = listOf(
            "Theme.colorScheme" to "La lectura directa de MaterialTheme.colorScheme usa el tema de Material.",
            "materialType" to "La lectura directa de MaterialTheme.typography usa el tema de Material.",
            "MaterialTheme.shapes" to "La lectura directa de MaterialTheme.shapes usa el tema de Material.",
            "androidx.compose.material3.MaterialTheme.colorScheme" to
                "La lectura directa de MaterialTheme.colorScheme usa el tema de Material.",
            "(MaterialTheme).colorScheme" to "La lectura directa de MaterialTheme.colorScheme",
            "with(MaterialTheme) { colorScheme }" to "La lectura directa de MaterialTheme.colorScheme",
            "with((Theme)) { typography }" to "La lectura directa de MaterialTheme.typography",
            "Tint(0xFF123456)" to "Color(...) fija un color",
            "Color(red = 0.1f, green = 0.2f, blue = 0.3f)" to "Color(...) fija un color",
            "Color(123, 45, 67, 255)" to "Color(...) fija un color",
            "Color.White" to "Color.White fija un color",
            "WhiteInk" to "Color.White fija un color",
            "Color.Black" to "Color.Black fija un color",
            "Color.Black.copy(alpha = (-.5f))" to "copy(alpha = …) fija una transparencia",
            "isDark()" to "isSystemInDarkTheme() consulta el sistema",
            "Color.Unspecified.copy(alpha = 1e-2f)" to "copy(alpha = …) fija una transparencia",
            "Text(fontSize = 14)" to "fontSize fija una propiedad tipográfica",
            "TextField(fontFamily = Font)" to "fontFamily fija una propiedad tipográfica",
            "TextStyle(lineHeight = 16)" to "lineHeight fija una propiedad tipográfica",
            "TextStyle().copy(fontFamily = Font)" to "fontFamily fija una propiedad tipográfica",
            "SpanStyle(letterSpacing = 1)" to "letterSpacing fija una propiedad tipográfica",
            "ParagraphStyle(lineHeight = 16)" to "lineHeight fija una propiedad tipográfica",
            "TextStyle(letterSpacing = 1)" to "letterSpacing fija una propiedad tipográfica",
            "Round(topStart = 4.dp)" to "RoundedCornerShape(...) fija una medida",
            "CutCornerShape(10)" to "CutCornerShape(...) fija una medida",
        )
        val body = cases.joinToString(separator = "\n") { (expression, _) -> "    $expression" }
        val text = "$imports\nfun broken() {\n$body\n}"
        val result = compileUi(
            text = text,
            mode = "strict",
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        cases.forEachIndexed { index, (_, diagnostic) ->
            assertContains(
                charSequence = result.messages,
                other = "Screen.kt:${imports.lines().size + 2 + index} $diagnostic",
            )
        }
    }

    @Test
    fun givenRolesAndExemptions_whenCheckingUi_thenAcceptsTheSource() {
        val text = """
            $imports
            import com.keltam.kore.OutsideTheme as Exempt
            import androidx.compose.ui.tooling.preview.Preview as DemoPreview
            import androidx.compose.ui.tooling.preview.PreviewParameterProvider as Provider

            object DemoTheme {
                val colors = Color.Transparent
                val typography = TextStyle()
                val shapes = ShapeRoles(4)
                val isDark = false
            }
            object Alpha { const val Disabled = 0.5f }
            const val DRAWING_REASON = "Dibujo con tinta propia"

            fun screen(red: Float) {
                @Exempt("Tinta local")
                fun localDrawing() = Color.Blue
                // Color(0xFFFFFF) y isDark()
                /* Color.White /* MaterialTheme.shapes */ TextStyle(fontFamily = Font) */
                val raw = ${"\"\"\""}Color(0xFF123456) y MaterialTheme.shapes${"\"\"\""}
                val escaped = "Color.Black y \"TextStyle(fontSize = 12)\""
                val allowed = DemoTheme.colors.copy(alpha = Alpha.Disabled)
                val unspecified = Color.Unspecified
                val rgb = Color(red, red, red)
                val circle = CircleShape
                val role = DemoTheme.typography
                val style = role.copy()
                SpanStyle(1).copy(letterSpacing = 2)
                label(fontSize = 14)
                PlainTextStyle(fontSize = 14)
                Data().copy(alpha = .5f, fontSize = 14)
                val shape = DemoTheme.shapes
                Round(DemoTheme.shapes.measure)
                val measure = DemoTheme.shapes.measure
                Round(measure)
                val dark = DemoTheme.isDark
                fun unrelated(Color: Ink) = Color.White
            }
            class Ink(val White: Int)
            @Exempt(DRAWING_REASON)
            fun drawing() = Color.Red
            @Exempt("Color de mapa")
            class MapInk { val tint = Color.Black }
            @Exempt("Tinta del código")
            val barcode = Color.Black
            @DemoPreview
            fun preview() = Color.Black
            typealias AppPreview = DemoPreview
            @AppPreview
            fun aliasedPreview() = Color.White
            abstract class PreviewBase : Provider<Color>
            class ColorsProvider : PreviewBase() { override val values = sequenceOf(Color.Black) }
        """.trimIndent().trimStart()
        val result = compileUi(
            text = text,
            additional = listOf(
                element = SourceFile.kotlin(
                    name = "Map.kt",
                    contents = """
                    @file:com.keltam.kore.OutsideTheme("Paleta geográfica")
                    package map
                    import androidx.compose.ui.graphics.Color
                    val water = Color.Blue
                    """.trimIndent(),
                ),
            ),
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        assertFalse(actual = "[Kore]" in result.messages)
    }

    @Test
    fun givenOutsideThemeProperty_whenCheckingAccessors_thenExemptsOnlyThatProperty() {
        val result = compileUi(
            text = """
            import com.keltam.kore.OutsideTheme
            import androidx.compose.ui.graphics.Color

            annotation class Ink

            @OutsideTheme("Tinta del código")
            var barcode: Color = Color.Blue
                @Ink
                get() =
                    Color.Black
                set(value) { field = if (value == field) Color.Red else value }

            @OutsideTheme("Tinta del marcador")
            val marker: Color
                get() { return Color.Red }

            val neighbor = Color.White
            """.trimIndent(),
            mode = "strict",
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "Screen.kt:17 Color.White fija un color",
        )
        for (color in listOf("Black", "Blue", "Red")) {
            assertFalse(
                actual = "Color.$color fija un color" in result.messages,
                message = result.messages,
            )
        }
    }

    @Test
    fun givenNamedColorsInWhenConditions_whenCheckingUi_thenReportsBothReferences() {
        val result = compileUi(
            text = """
            import androidx.compose.ui.graphics.Color
            import androidx.compose.ui.graphics.Color.Companion.White as WhiteInk

            fun screen(color: Color) = when (color) {
                Color.Black -> 0
                WhiteInk -> 1
                else -> 2
            }
            """.trimIndent(),
            mode = "strict",
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "Screen.kt:5 Color.Black fija un color",
        )
        assertContains(
            charSequence = result.messages,
            other = "Screen.kt:6 Color.White fija un color",
        )
    }

    @Test
    fun givenLambdaParameterNamedLikeImportedColor_whenCheckingUi_thenAcceptsParameterAndUses() {
        val result = compileUi(
            text = """
            import androidx.compose.ui.graphics.Color.Companion.White as WhiteInk

            val single: (Int) -> Int = { WhiteInk -> WhiteInk }
            val pair: (Pair<Int, Int>) -> Int = { (WhiteInk, other) -> WhiteInk + other }
            """.trimIndent(),
            mode = "strict",
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        assertFalse(
            actual = "Color.White fija un color" in result.messages,
            message = result.messages,
        )
    }

    @Test
    fun givenBlankReason_whenCheckingExemption_thenReportsAnnotationLine() {
        val result = compileUi(
            text = """
            import com.keltam.kore.OutsideTheme
            @OutsideTheme(reason = " \t")
            fun drawing() = Unit
            """.trimIndent(),
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "Screen.kt:2 @OutsideTheme requiere un motivo no vacío",
        )
    }

    @Test
    fun givenDesignModes_whenCheckingApp_thenRespectsSeverityAndActivation() {
        val text = "import androidx.compose.ui.graphics.Color\nval ink = Color.Black"
        val warning = compileUi(
            text = text,
            layer = "app",
            mode = "warn",
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = warning.exitCode,
            message = warning.messages,
        )
        assertContains(
            charSequence = warning.messages,
            other = "Screen.kt:2 Color.Black fija un color",
        )
        val off = compileUi(
            text = text,
            layer = "app",
            mode = "off",
        )
        val inactive = compileUi(
            text = text,
            layer = "app",
            design = false,
        )
        listOf(off, inactive).forEach {
            assertEquals(
                expected = ExitCode.OK,
                actual = it.exitCode,
                message = it.messages,
            )
            assertFalse(actual = "Color.Black fija un color" in it.messages)
        }
    }

    @Test
    fun givenGeneratedSource_whenCheckingUi_thenSkipsTheBuildDirectory() {
        val workingDir = temporaryFolder.newFolder()
        val generated = SourceFile.kotlin(
            name = "generated/Generated.kt",
            contents = "import androidx.compose.ui.graphics.Color\nval ink = Color.Black",
        )
        val result = compileUi(
            text = "val stable = 42",
            additional = listOf(element = generated),
            buildDir = workingDir.resolve(relative = "sources/generated"),
        ) { this.workingDir = workingDir }
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        assertFalse(actual = "Color.Black fija un color" in result.messages)
    }

    @Test
    fun givenInvalidComponentDeclarations_whenCheckingDesign_thenReportsTheirContracts() {
        val result = compile(
            runtime,
            SourceFile.kotlin(
                name = "Design.kt",
                contents = """
                import androidx.compose.runtime.*
                data class MissingImmutableColors(val color: Int)
                object MissingImmutableDefaults { fun colors() = MissingImmutableColors(1) }
                @Immutable data class MissingDefaultsColors(val color: Int)
                @Immutable data class WrongReturnColors(val color: Int)
                object WrongReturnDefaults { fun colors() = MissingDefaultsColors(1) }
                @Composable fun Other(colors: MissingDefaultsColors) = Unit
                @Composable fun MissingImmutable(colors: MissingImmutableColors) = Unit
                @Composable fun MissingDefaults(colors: MissingDefaultsColors) = Unit
                @Composable fun WrongReturn(colors: WrongReturnColors) = Unit
                """.trimIndent(),
            ),
            inheritClassPath = false,
            options = mapOf("kore.design" to "true", "kore.layer" to "design"),
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "Design.kt:2 MissingImmutableColors requiere @Immutable",
        )
        assertContains(
            charSequence = result.messages,
            other = "Design.kt:4 MissingDefaultsColors requiere object MissingDefaultsDefaults",
        )
        assertContains(
            charSequence = result.messages,
            other = "Design.kt:5 WrongReturnColors requiere object WrongReturnDefaults",
        )
        assertContains(
            charSequence = result.messages,
            other = "Design.kt:7 Other recibe MissingDefaultsColors",
        )
    }

    @Test
    fun givenThemePalette_whenCheckingDesign_thenAcceptsItAsThemeInput() {
        val result = compile(
            runtime,
            graphics,
            SourceFile.kotlin(
                name = "Theme.kt",
                contents = """
                import androidx.compose.runtime.Composable
                import androidx.compose.ui.graphics.Color

                data class DemoColors(
                    val brand: Color,
                    val onBrand: Color,
                    val background: Color,
                    val textPrimary: Color,
                )
                data class DemoTokens(val colors: DemoColors)

                object DemoTheme {
                    val colors = DemoColors(Color.Black, Color.White, Color.White, Color.Black)
                }

                @Composable
                fun DemoTheme(dark: Boolean, colors: DemoColors = DemoTheme.colors, content: () -> Unit) {
                    val tokens = DemoTokens(colors)
                    content()
                }

                @Composable
                private fun Demo(colors: DemoColors) = Unit
                """.trimIndent(),
            ),
            inheritClassPath = false,
            options = mapOf("kore.design" to "true", "kore.layer" to "design"),
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        assertFalse(
            actual = "[Kore]" in result.messages,
            message = result.messages,
        )
    }

    @Test
    fun givenDefaultsInAnotherFile_whenCheckingDesign_thenAcceptsOwnColors() {
        val result = compile(
            runtime,
            graphics,
            SourceFile.kotlin(
                name = "Colors.kt",
                contents = """
                package design
                import androidx.compose.runtime.Immutable
                import androidx.compose.ui.graphics.Color
                @Immutable data class NoticeColors(val text: Color)
                """.trimIndent(),
            ),
            SourceFile.kotlin(
                name = "Notice.kt",
                contents = """
                package design
                import androidx.compose.runtime.Composable
                import androidx.compose.ui.graphics.Color
                object NoticeDefaults { fun colors() = NoticeColors(Color(0xFF123456)) }
                @Composable fun Notice(colors: NoticeColors = NoticeDefaults.colors()) = Unit
                @Composable private fun PreviewForNotice(colors: NoticeColors) = Unit
                """.trimIndent(),
            ),
            inheritClassPath = false,
            options = mapOf("kore.design" to "true", "kore.layer" to "design"),
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        assertFalse(actual = "[Kore]" in result.messages)
    }

    @Test
    fun givenTemplates_whenCheckingUi_thenChecksExpressionsWithOriginalLines() {
        val result = compileUi(
            text = """
            import androidx.compose.ui.graphics.Color
            val `a name` = "Color.Red ${'$'}{ /* { } */ Color.Black }"
            val brace = '}'
            val raw = ${"\"\"\""}Color.Red
            ${'$'}{ "${'$'}{Color.White}" }
            ${"\"\"\""}
            """.trimIndent(),
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "Screen.kt:2 Color.Black fija un color",
        )
        assertContains(
            charSequence = result.messages,
            other = "Screen.kt:5 Color.White fija un color",
        )
        assertFalse(actual = "Color.Red fija un color" in result.messages)
    }

    @Test
    fun givenShadowingAndAliases_whenCheckingUi_thenUsesSymbolIdentity() {
        val result = compileUi(
            text = """
            package sample
            import androidx.compose.material3.*
            import androidx.compose.ui.graphics.Color
            import com.keltam.kore.OutsideTheme as KoreException
            typealias RealException = KoreException
            typealias Tint = Color

            @RealException("Tinta del mapa")
            fun map() = Color.Black
            @OutsideTheme("Anotación propia")
            fun notExempt() = Tint(0xFF123456)
            fun ownTheme() = with(MaterialTheme) { colorScheme }
            """.trimIndent(),
            additional = listOf(
                element = SourceFile.kotlin(
                    name = "Local.kt",
                    contents = """
                package sample
                annotation class OutsideTheme(val reason: String)
                object MaterialTheme { val colorScheme = 0 }
                    """.trimIndent(),
                ),
            ),
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "Screen.kt:11 Color(...) fija un color",
        )
        assertFalse(actual = "Color.Black fija un color" in result.messages)
        assertFalse(actual = "La lectura directa" in result.messages)
    }

    @Test
    fun givenOverlappingWildcardImports_whenCheckingTypography_thenWarnsAboutAmbiguity() {
        val result = compileUi(
            text = """
            import androidx.compose.material3.*
            import forms.*
            fun screen() = Text(fontSize = 16)
            """.trimIndent(),
            additional = listOf(
                element = SourceFile.kotlin(
                    name = "Form.kt",
                    contents = "package forms\nfun Text(fontSize: String) = Unit",
                ),
            ),
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "Screen.kt:3 fontSize fija una propiedad tipográfica.",
        )
        assertContains(
            charSequence = result.messages,
            other = "No se pudo determinar la identidad con certeza.",
        )
    }

    @Test
    fun givenUnknownCopyReceiver_whenCheckingInStrictMode_thenWarnsAndCompiles() {
        val result = compileUi(
            text = """
            import support.Data
            fun screen() = listOf(Data()).first().copy(alpha = 0.5f)
            """.trimIndent(),
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "No se pudo determinar la identidad con certeza.",
        )
    }

    private fun compileUi(
        text: String,
        layer: String = "ui",
        mode: String? = null,
        design: Boolean = true,
        additional: List<SourceFile> = emptyList(),
        buildDir: File? = null,
        configure: KotlinCompilation.() -> Unit = {},
    ) = compile(
        SourceFile.kotlin(
            name = "Screen.kt",
            contents = text,
        ),
        graphics,
        material,
        foundation,
        shapes,
        preview,
        textStyles,
        support,
        *additional.toTypedArray(),
        classpath = listOf(
            element = File(
                OutsideTheme::class.java.protectionDomain.codeSource.location
                    .toURI(),
            ),
        ),
        inheritClassPath = false,
        options = buildMap {
            put(
                key = "kore.layer",
                value = layer,
            )
            if (design) {
                put(
                    key = "kore.design",
                    value = "true",
                )
            }
            if (mode != null) {
                put(
                    key = "kore.designCheck",
                    value = mode,
                )
            }
            if (buildDir != null) {
                put(
                    key = "kore.buildDir",
                    value = buildDir.absolutePath,
                )
            }
        },
        configure = configure,
    )

    private val imports = """
        import androidx.compose.ui.graphics.Color
        import androidx.compose.ui.graphics.Color as Tint
        import androidx.compose.ui.graphics.Color.Companion.White as WhiteInk
        import androidx.compose.material3.MaterialTheme
        import androidx.compose.material3.MaterialTheme as Theme
        import androidx.compose.material3.MaterialTheme.typography as materialType
        import androidx.compose.foundation.isSystemInDarkTheme as isDark
        import androidx.compose.foundation.shape.*
        import androidx.compose.foundation.shape.RoundedCornerShape as Round
        import support.*
        import androidx.compose.material3.Text
        import androidx.compose.material3.TextField
        import androidx.compose.ui.text.*
    """.trimIndent()

    private val graphics = SourceFile.kotlin(
        name = "Color.kt",
        contents = """
        package androidx.compose.ui.graphics
        class Color(hex: Long) {
            constructor(red: Float, green: Float, blue: Float) : this(0L)
            constructor(red: Int, green: Int, blue: Int, alpha: Int) : this(0L)
            fun copy(alpha: Float) = this
            companion object {
                val White = Color(1L)
                val Black = Color(2L)
                val Red = Color(3L)
                val Blue = Color(4L)
                val Transparent = Color(5L)
                val Unspecified = Color(6L)
            }
        }
        """.trimIndent(),
    )
    private val material = SourceFile.kotlin(
        name = "Material.kt",
        contents = """
        package androidx.compose.material3
        fun Text(fontSize: Int) = Unit
        fun TextField(fontFamily: support.Font) = Unit
        object MaterialTheme {
            val colorScheme = 0
            val typography = 0
            val shapes = 0
        }
        """.trimIndent(),
    )
    private val foundation = SourceFile.kotlin(
        name = "Foundation.kt",
        contents = "package androidx.compose.foundation\nfun isSystemInDarkTheme() = false",
    )
    private val shapes = SourceFile.kotlin(
        name = "Shapes.kt",
        contents = """
        package androidx.compose.foundation.shape
        class RoundedCornerShape(topStart: Int)
        class CutCornerShape(size: Int)
        object CircleShape
        """.trimIndent(),
    )
    private val preview = SourceFile.kotlin(
        name = "Preview.kt",
        contents = """
        package androidx.compose.ui.tooling.preview
        annotation class Preview
        interface PreviewParameterProvider<T> { val values: Sequence<T> }
        """.trimIndent(),
    )
    private val support = SourceFile.kotlin(
        name = "Text.kt",
        contents = """
        package support
        val Int.dp get() = this
        object Font
        fun label(fontSize: Int) = Unit
        data class PlainTextStyle(val fontSize: Int)
        data class Data(val alpha: Float = 1f, val fontSize: Int = 0)
        data class ShapeRoles(val measure: Int)
        """.trimIndent(),
    )
    private val textStyles = SourceFile.kotlin(
        name = "TextStyles.kt",
        contents = """
        package androidx.compose.ui.text
        import support.Font
        data class TextStyle(val lineHeight: Int = 0, val fontFamily: Font? = null, val letterSpacing: Int = 0)
        data class SpanStyle(val letterSpacing: Int)
        data class ParagraphStyle(val lineHeight: Int)
        """.trimIndent(),
    )
    private val runtime = SourceFile.kotlin(
        name = "Runtime.kt",
        contents = """
        package androidx.compose.runtime
        annotation class Immutable
        annotation class Composable
        """.trimIndent(),
    )
}
