@file:OptIn(ExperimentalCompilerApi::class)

package com.keltam.kore.style

import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.KotlinCompilation.ExitCode
import com.tschuchort.compiletesting.PluginOption
import com.tschuchort.compiletesting.SourceFile
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class NamedArgumentsTest {
    // Gradle's temporary directory may be under build/, which E3 ignores.
    private val root = Files
        .createTempDirectory(
            File(".gradle").apply { mkdirs() }.toPath(),
            "e3",
        ).toFile()
        .absoluteFile

    @AfterTest
    fun clean() {
        root.deleteRecursively()
    }

    private fun compile(
        code: String,
        fix: File? = null,
        directory: String = "work",
        common: String? = null,
    ) = KotlinCompilation()
        .apply {
            workingDir = root.resolve(directory)
            sources = listOf(
                SourceFile.kotlin("Example.kt", code),
                SourceFile.java(
                    "JavaApi.java",
                    "public class JavaApi { public JavaApi(int x) {} public void set(int x) {} }",
                ),
            )
            if (common != null) {
                val file = workingDir.resolve("sources/Common.kt")
                sources = sources + SourceFile.kotlin("Common.kt", common)
                multiplatform = true
                kotlincArguments = listOf("-Xcommon-sources=${file.absolutePath}")
            }
            messageOutputStream = OutputStream.nullOutputStream()
            compilerPluginRegistrars = listOf(NamedArgumentsCompilerPluginRegistrar())
            val processor = NamedArgumentsCommandLineProcessor()
            commandLineProcessors = listOf(processor)
            if (fix != null) {
                pluginOptions = listOf(PluginOption(processor.pluginId, "fixOutput", fix.absolutePath))
            }
        }.compile()

    private fun assertReports(
        code: String,
        vararg expected: String,
        directory: String = "work",
    ) {
        val result = compile(
            code,
            directory = directory,
        )
        assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        val names = Regex("""\[Kore] E3: name the argument: `(\w+) = …`""")
            .findAll(result.messages)
            .map { it.groupValues[1] }
            .toList()
        assertEquals(expected.sorted(), names.sorted(), result.messages)
    }

    private fun assertAccepted(
        code: String,
        directory: String = "work",
    ) {
        val result = compile(
            code,
            directory = directory,
        )
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
    }

    @Test
    fun givenExpectDeclarations_whenCheckingCommonAndPlatform_thenOnlyPlatformRequiresNames() {
        val common = """
            expect class Api(value: Int) { fun send(item: Int) }
            expect fun runApi(number: Int)
            fun shared() { Api(1).send(2); runApi(3) }
        """.trimIndent()
        val platform = """
            actual class Api actual constructor(value: Int) { actual fun send(item: Int) {} }
            actual fun runApi(number: Int) {}
        """.trimIndent()
        val result = compile(
            platform,
            common = common,
        )
        assertEquals(ExitCode.OK, result.exitCode, result.messages)

        val fix = root.resolve("reports/e3.tsv")
        val code = platform + "\nfun local() { Api(1).send(2); runApi(3) }"
        val fixed = compile(
            code,
            fix,
            common = common,
        )
        assertEquals(ExitCode.OK, fixed.exitCode, fixed.messages)
        assertEquals(
            listOf("item = ", "number = ", "value = "),
            fix.readLines().map { it.substringAfterLast('\t') }.sorted(),
        )
    }

    @Test
    fun givenCommonCode_whenFixRuns_thenKeepsOrdinaryCallsAndIgnoresPlatformAliases() {
        val fix = root.resolve("reports/e3.tsv")
        val result = compile(
            code = "fun local() = require(true)",
            fix = fix,
            common = """
                package kotlinx.io
                class IOException(val message: String)
                fun shared() { IOException("io"); require(true) }
            """.trimIndent(),
        )
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        assertEquals(listOf("value = ", "value = "), fix.readLines().map { it.substringAfterLast('\t') })
    }

    @Test
    fun givenCommonCode_whenOkioExceptionIsPositional_thenIgnoresIt() {
        val fix = root.resolve("reports/e3.tsv")
        val result = compile(
            code = "fun local() = require(true)",
            fix = fix,
            common = """
                package okio
                class IOException(val message: String)
                fun shared() { IOException("io") }
            """.trimIndent(),
        )
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        assertEquals(listOf("value = "), fix.readLines().map { it.substringAfterLast('\t') })
    }

    @Test
    fun givenFunction_whenArgumentsArePositional_thenReportsBoth() {
        assertReports(
            """
            fun f(first: Int, second: Int) {}
            fun test() = f(1, 2)
            """.trimIndent(),
            "first",
            "second",
        )
    }

    @Test
    fun givenConstructor_whenArgumentIsPositional_thenReportsParameter() {
        assertReports(
            """
            class Base(val base: Int)
            fun test() = Base(1)
            """.trimIndent(),
            "base",
        )
    }

    @Test
    fun givenAnnotation_whenArgumentIsPositional_thenReportsValue() {
        assertReports(
            """
            annotation class Label(val value: String)
            @Label("name") class Example
            """.trimIndent(),
            "value",
        )
    }

    @Test
    fun givenSupertype_whenArgumentIsPositional_thenReportsBaseParameter() {
        assertReports(
            """
            open class Base(val base: Int)
            class Derived : Base(1)
            """.trimIndent(),
            "base",
        )
    }

    @Test
    fun givenThisDelegation_whenArgumentIsPositional_thenReportsParameter() {
        assertReports(
            "class Example(val other: Int) { constructor() : this(2) }",
            "other",
        )
    }

    @Test
    fun givenSuperDelegation_whenArgumentIsPositional_thenReportsBaseParameter() {
        assertReports(
            """
            open class Base(val base: Int)
            class Derived : Base { constructor() : super(2) }
            """.trimIndent(),
            "base",
        )
    }

    @Test
    fun givenEnumEntry_whenArgumentIsPositional_thenReportsParameter() {
        assertReports(
            "enum class State(val id: Int) { START(3) }",
            "id",
        )
    }

    @Test
    fun givenLambda_whenOutsideParentheses_thenAcceptsCall() {
        assertAccepted(
            """
            fun test() = require(value = true) { "ok" }
            """.trimIndent(),
        )
    }

    @Test
    fun givenLambda_whenInsideParentheses_thenReportsParameter() {
        assertReports(
            """
            fun f(block: () -> Unit) {}
            fun test() = f({})
            """.trimIndent(),
            "block",
        )
    }

    @Test
    fun givenVararg_whenSeveralValues_thenAcceptsCall() {
        assertAccepted(
            "fun test() = listOf(1, 2)",
        )
    }

    @Test
    fun givenVararg_whenSpread_thenAcceptsCall() {
        assertAccepted(
            "fun test() = listOf(*arrayOf(1, 2))",
        )
    }

    @Test
    fun givenVararg_whenPrefixIsPositional_thenReportsOnlyPrefix() {
        assertReports(
            """
            fun mixed(prefix: String, vararg values: Int, end: Boolean) {}
            fun test() = mixed("a", 7, 8, end = true)
            """.trimIndent(),
            "prefix",
        )
    }

    @Test
    fun givenOverload_whenSingleElement_thenReportsOrdinaryParameter() {
        assertReports(
            "fun test() = listOf(1)",
            "element",
        )
    }

    @Test
    fun givenJavaConstructor_whenPositional_thenAcceptsCall() {
        assertAccepted(
            "fun test() = JavaApi(1)",
        )
    }

    @Test
    fun givenJavaMethod_whenPositional_thenAcceptsCall() {
        assertAccepted(
            "fun test(api: JavaApi) = api.set(2)",
        )
    }

    @Test
    fun givenFunctionValue_whenCalled_thenAcceptsCall() {
        assertAccepted(
            "fun test(cb: (Int) -> Unit) = cb(3)",
        )
    }

    @Test
    fun givenFunctionValue_whenInvokeIsExplicit_thenAcceptsCall() {
        assertAccepted(
            "fun test(cb: (Int) -> Unit) = cb.invoke(4)",
        )
    }

    @Test
    fun givenImplicitInvoke_whenParameterIsStable_thenReportsParameter() {
        assertReports(
            """
            class Op { operator fun invoke(item: Int) {} }
            fun test(op: Op) = op(9)
            """.trimIndent(),
            "item",
        )
    }

    @Test
    fun givenImplicitInvoke_whenParameterIsNamed_thenAcceptsCall() {
        assertAccepted(
            """
            class Op { operator fun invoke(item: Int) {} }
            fun test(op: Op) = op(item = 9)
            """.trimIndent(),
        )
    }

    @Test
    fun givenSuppression_whenAppliedToCall_thenIgnoresOnlyThatCall() {
        assertReports(
            """
            fun test() {
                @Suppress("KORE_POSITIONAL_ARGUMENT")
                require(true)
                error("message")
            }
            """.trimIndent(),
            "message",
        )
    }

    @Test
    fun givenGeneratedSource_whenUnderBuild_thenSkipsFile() {
        assertAccepted(
            "fun test() = require(true)",
            directory = "build/generated/ksp",
        )
    }

    @Test
    fun givenBuildPackage_whenUnderSrc_thenReportsParameter() {
        assertReports(
            """
            package com.x.build
            fun test() = require(true)
            """.trimIndent(),
            "value",
            directory = "src/main/kotlin/com/x/build",
        )
    }

    @Test
    fun givenBuildGeneratedPackage_whenUnderSrc_thenReportsParameter() {
        assertReports(
            """
            package com.x.build.generated
            fun test() = require(true)
            """.trimIndent(),
            "value",
            directory = "src/commonMain/kotlin/com/x/build/generated",
        )
    }

    @Test
    fun givenSourceDestination_whenFixRuns_thenRejectsItBeforeWriting() {
        for (extension in listOf("kt", "kts", "java", "txt")) {
            val file = root.resolve("Example.$extension")
            file.writeText("")
            assertFailsWith<IllegalArgumentException> {
                val fixes = Fixes(file)
                fixes.add("Example.kt", 2, "item")
                fixes.flush()
            }
            assertEquals("", file.readText())
        }
    }

    @Test
    fun givenInvalidReport_whenFixRuns_thenLeavesItIntact() {
        val file = root.resolve("e3.tsv")
        for (row in listOf("fun test() {}", "A.kt\t-1\tx = ", "A.kt\t1\tx", "A.kt\t1\t\tx = ", "A.java\t1\tx = ")) {
            val original = "A.kt\t2\titem = \n$row\n"
            file.writeText(original)
            assertFailsWith<IllegalArgumentException> {
                val fixes = Fixes(file)
                fixes.add("B.kt", 2, "item")
                fixes.flush()
            }
            assertEquals(original, file.readText())
        }
    }

    @Test
    fun givenReportWithoutFinalNewline_whenFixRuns_thenSeparatesRows() {
        val file = root.resolve("e3.tsv")
        file.writeText("A.kt\t2\t`when` = ")
        val fixes = Fixes(file)
        fixes.add("B.kt", 2, "item")
        fixes.flush()
        assertEquals("A.kt\t2\t`when` = \nB.kt\t2\titem = \n", file.readText())
    }

    @Test
    fun givenSuppressedCall_whenFixRuns_thenSkipsInsertion() {
        val fix = root.resolve("reports/e3.tsv")
        val code = """fun test() { @Suppress("KORE_POSITIONAL_ARGUMENT") require(true) }"""
        val result = compile(code, fix)
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        assertEquals(emptyList(), fix.readLines())
    }

    @Test
    fun givenEscapedParameter_whenFixRunsTwice_thenWritesOneUtf16Insertion() {
        val fix = root.resolve("reports/e3.tsv")
        val code = """fun f(`when`: Int) {} ; fun test() { /* 😀 */ f((1 + 2)); f(`when` = 3) }"""
        repeat(2) {
            val result = compile(code, fix)
            assertEquals(ExitCode.OK, result.exitCode, result.messages)
        }
        val file = root.walkTopDown().single { it.name == "Example.kt" }
        assertEquals(listOf("$file\t${code.indexOf("(1")}\t`when` = "), fix.readLines())
    }
}
