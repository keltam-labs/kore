package com.keltam.kore.style

import com.pinterest.ktlint.cli.ruleset.core.api.RuleSetProviderV3
import com.pinterest.ktlint.rule.engine.api.Code
import com.pinterest.ktlint.rule.engine.api.EditorConfigDefaults
import com.pinterest.ktlint.rule.engine.api.EditorConfigOverride
import com.pinterest.ktlint.rule.engine.api.KtLintRuleEngine
import com.pinterest.ktlint.rule.engine.core.api.AutocorrectDecision.ALLOW_AUTOCORRECT
import com.pinterest.ktlint.rule.engine.core.api.editorconfig.MAX_LINE_LENGTH_PROPERTY
import com.pinterest.ktlint.rule.engine.core.api.propertyTypes
import java.nio.file.Files
import java.nio.file.Path
import java.util.ServiceLoader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class KoreRulesTest {
    private val rules = KoreRuleSetProvider().getRuleProviders()
    private val engine = ruleEngine(120)

    private fun ruleEngine(limit: Int) = KtLintRuleEngine(
        ruleProviders = rules,
        editorConfigOverride = EditorConfigOverride.from(MAX_LINE_LENGTH_PROPERTY to limit),
    )

    private fun checkFormat(
        input: String,
        expected: String = input,
        formatter: KtLintRuleEngine = engine,
    ) {
        val code = Code.fromSnippet(input)
        val errors = mutableListOf<String>()
        formatter.lint(code) { errors.add(it.detail) }
        assertEquals(input != expected, errors.isNotEmpty(), errors.toString())
        assertEquals(expected, formatter.format(code) { _ -> ALLOW_AUTOCORRECT })
        formatter.lint(Code.fromSnippet(expected)) { fail(it.toString()) }
    }

    @Test
    fun namedArgumentsAndAnnotations() {
        checkFormat(
            "val a = f(x, b = 2)",
            "val a = f(\n    x,\n    b = 2,\n)",
        )
        checkFormat(
            "@A(x = 1, y = 2)\nclass C",
            "@A(\n    x = 1,\n    y = 2,\n)\nclass C",
        )
        checkFormat("val a = f(\n    x = 1,\n)", "val a = f(x = 1)")
        checkFormat("@A(x = 1)\nclass C")
        checkFormat("val a = f(1, 2)")
        checkFormat("val a = f(\n    // conservar\n    x = 1,\n)")
        checkFormat(
            "val a = f(x = 1, y = 2 // conservar\n)",
            "val a = f(\n    x = 1,\n    y = 2, // conservar\n)",
        )
    }

    @Test
    fun singleArgumentAtLineLimit() {
        for (limit in listOf(60, 120)) {
            val formatter = ruleEngine(limit)
            val value = "a".repeat(limit - "val a = f(x = ).g()".length)
            checkFormat(
                "val a = f(x = $value).g()",
                formatter = formatter,
            )
            checkFormat("val a = f(x = ${value}a).g()", "val a = f(\n    x = ${value}a,\n).g()", formatter)
        }
    }

    @Test
    fun modifierChainUsesOnlyCallsOnTheReceiver() {
        checkFormat(
            "val a = Box(modifier = Modifier.a().b())",
            "val a = Box(\n    modifier = Modifier\n        .a()\n        .b(),\n)",
        )
        checkFormat("val a = Box(Modifier.a().b())", "val a = Box(\n    Modifier\n        .a()\n        .b(),\n)")
        checkFormat("val a = Modifier.a().b()", "val a = Modifier\n    .a()\n    .b()")
        checkFormat("val a = Box(modifier = Modifier.a(b()))")
        checkFormat(
            "val a = BoxWithConstraints(modifier.clip(style.shape).background(style.surface))",
            "val a = BoxWithConstraints(\n    modifier\n        .clip(style.shape)\n" +
                "        .background(style.surface),\n)",
        )
        checkFormat("val a = Box(modifier.a())")
        checkFormat("val a = Box(modifier = other.a().b())")
    }

    @Test
    fun ifStatementsAndExpressions() {
        checkFormat("fun f() { if (a) x() }", "fun f() { if (a) {\n    x()\n} }")
        checkFormat(
            "fun f() { if (a) x() else y() }",
            "fun f() { if (a) {\n    x()\n} else {\n    y()\n} }",
        )
        checkFormat("val a = if (test) x() else y()")
        checkFormat("fun f() = if (a) x() else y()")
        checkFormat("fun f() { return if (a) x() else y() }")
        checkFormat("val a = map { if (it) x() else y() }")
        checkFormat("val a = f(if (ok) x() else y())")
    }

    @Test
    fun contentAndEventLambdas() {
        val ui = "@Composable fun Screen() = "
        checkFormat("${ui}Box { Text() }", "${ui}Box {\n    Text()\n}")
        checkFormat("${ui}Box(title = { Text() })", "${ui}Box(title = {\n    Text()\n})")
        checkFormat("${ui}Box { x -> Text(x) }", "${ui}Box { x ->\n    Text(x)\n}")
        checkFormat("${ui}Box(onClick = { execUiIntent(intent) })")
        checkFormat("${ui}OnInit {\n    execUiIntent(intent)\n}")
        checkFormat("${ui}Box({ Text() })")
        checkFormat("${ui}Box { content() }", "${ui}Box {\n    content()\n}")
        checkFormat("${ui}Box { Text(); Text() }", "${ui}Box {\n    Text()\n    Text()\n}")
        checkFormat("${ui}Box {\n    Text(); content()\n}", "${ui}Box {\n    Text()\n    content()\n}")
        checkFormat("${ui}Box(onClick = { save(); close() })")
        checkFormat("fun f() = Box { content() }")
        checkFormat("fun f() = error?.let { LoadFailed(it) }")
        checkFormat("@Composable fun Screen(x: X = f(value = { X() })) = Unit")
        checkFormat("val a = setUiState {\n    copy(x)\n}")
        checkFormat("val a = { Text() }")
    }

    private val path = Path
        .of("Example.kt")
        .toAbsolutePath()

    private val root = generateSequence(path.parent) { it.parent }
        .first { Files.isRegularFile(it.resolve(".editorconfig")) }

    private fun combinedEngine(): KtLintRuleEngine {
        // ktlint comparte la caché por ruta. El motor de los tests aislados desconoce los tipos estándar.
        engine.trimMemory()
        val providers = ServiceLoader
            .load(RuleSetProviderV3::class.java)
            .flatMap { it.getRuleProviders() }
            .toSet()
        val config = root.resolve(".editorconfig")
        return KtLintRuleEngine(
            ruleProviders = providers,
            editorConfigDefaults = EditorConfigDefaults.load(config, providers.propertyTypes()),
        )
    }

    private fun checkCombined(
        source: String,
        expectedRules: Set<String> = emptySet(),
    ): String {
        val combined = combinedEngine()
        val code = Code.fromSnippetWithPath(source, path)
        val violations = mutableSetOf<String>()
        combined.lint(code) { violations.add(it.ruleId.value) }
        assertTrue(violations.containsAll(expectedRules), violations.toString())
        val result = combined.format(code) { _ -> ALLOW_AUTOCORRECT }
        val formatted = Code.fromSnippetWithPath(result, path)
        // Dos reglas pueden deshacer sus cambios y aun así devolver el mismo texto.
        combined.lint(formatted) { fail(it.toString()) }
        assertEquals(result, combined.format(formatted) { error -> fail(error.toString()) })
        return result
    }

    @Test
    fun conditionCountsTheCommentAfterTheCall() {
        val operation = "a".repeat(90)
        val source = """
            fun dispatch() {
                if (allow(
                        operation = $operation,
                    ) // conservar el comentario
                ) {
                    return
                }
            }
        """.trimIndent() + "\n"
        checkFormat(source)
        assertEquals(source, engine.format(Code.fromSnippet(source)) { fail(it.toString()) })
        val result = checkCombined(source)
        assertTrue("allow(\n" in result && ") // conservar el comentario" in result, result)
    }

    @Test
    fun contentOutsideComposableFunctionsKeepsItsBlock() {
        for (host in listOf("setContent", "ComposeViewport", "Window")) {
            val prefix = "fun main() = $host {\n"
            val input = prefix + "    App(\n        graph = AppGraph,\n    )\n}\n"
            val expected = prefix + "    App(graph = AppGraph)\n}\n"
            checkFormat(input, expected)
            assertEquals(expected, checkCombined(input))
        }
        val nested = """
            fun main() = application {
                Window {
                    App(
                        graph = AppGraph,
                    )
                }
            }
        """.trimIndent() + "\n"
        val expectedNested = nested.replace("App(\n            graph = AppGraph,\n        )", "App(graph = AppGraph)")
        assertEquals(expectedNested, checkCombined(nested))
        checkFormat(
            "fun main() = application {\n    Window(\n        title = name,\n    )\n}",
            "fun main() = application {\n    Window(title = name)\n}",
        )
        checkFormat(
            "val ui: @Composable () -> Unit = {\n    content(\n        graph = graph,\n    )\n}",
            "val ui: @Composable () -> Unit = {\n    content(graph = graph)\n}",
        )
        checkFormat(
            "val ui: @Composable () -> Unit = {\n    Box {\n        show(\n            x = x,\n        )\n    }\n}",
            "val ui: @Composable () -> Unit = {\n    Box {\n        show(x = x)\n    }\n}",
        )
        checkFormat(
            "fun main() = host {\n    content(\n        x = x,\n    )\n}",
            "fun main() = host {\n    content(x = x)\n}",
        )
    }

    @Test
    fun shortDriverExpressions() {
        val result = checkCombined(
            """
            fun dispatch() {
                if (timeout <=
                    Duration.ZERO
                ) {
                    return
                }
                val result = if (allow(
                        operation = KoreOperation.Back,
                    )
                ) {
                    back()
                } else {
                    denied()
                }
                element = if (key == "type" &&
                    routes.isNotEmpty()
                ) {
                    typeSchema(routes = routes)
                } else {
                    value
                }
            }

            private fun visible(type: String): Boolean = destinations[type]?.let {
                val driver = it["driver"]
                driver != null
            } ==
                true

            val destinations = modules
                .flatMap {
                    it.objects(
                        key = "screens",
                    )
                }.associateBy { it.obj(key = "route")?.string(key = "type") }
            """.trimIndent(),
            setOf("kore:short-expression"),
        )
        assertTrue("if (timeout <= Duration.ZERO) {" in result, result)
        assertTrue("if (allow(operation = KoreOperation.Back)) {" in result, result)
        assertTrue("element = if (key == \"type\" && routes.isNotEmpty()) {" in result, result)
        assertTrue("    driver != null\n} == true" in result, result)
        assertTrue(".flatMap { it.objects(key = \"screens\") }" in result, result)
    }

    @Test
    fun longSignatureKeepsExpressionTogether() {
        val result = checkCombined(
            """
            class Driver {
                private fun declaredIntents(route: String): List<JsonObject> = model(
                    route = route,
                )?.objects(key = "intents").orEmpty()
            }
            """.trimIndent(),
        )
        val body = "model(route = route)?.objects(key = \"intents\").orEmpty()"
        assertTrue("List<JsonObject> =\n        $body" in result, result)
    }

    @Test
    fun shortExpressionsRespectBoundaries() {
        checkFormat("@A(\n    x = 1\n)\nclass C", "@A(x = 1)\nclass C")
        checkFormat("val a = if (\n    ok\n) x else y", "val a = if (ok) x else y")
        checkFormat("val a = f(\n    x = 1, // conservar\n)")
        checkFormat("val a = f(\n    x = {\n        work()\n    },\n)")
        checkFormat("val a = f(\n    x = \"\"\"uno\ndos\"\"\",\n)")
        checkFormat("val a = a && // conservar\n    b")
        checkFormat("val a = if (\n    /* conservar */ ok\n) x else y")
        checkFormat(
            "val a = run {\n    first()\n    f(\n        x = 1,\n    )\n}",
            "val a = run {\n    first()\n    f(x = 1)\n}",
        )
        checkFormat("val a = value\n    ?: fallback", "val a = value ?: fallback")
        checkFormat(
            "@Composable fun Screen() = Box {\n    Text(\n        text = name,\n    )\n}",
            "@Composable fun Screen() = Box {\n    Text(text = name)\n}",
        )
        checkFormat("val a = Box(\n    modifier = modifier\n        .a()\n        .b(),\n)")
        checkFormat("class C(\n    val x: Int,\n)")
        val name = "a".repeat(120 - "    if ( && ok) {".length)
        val condition = "fun f() {\n    if ($name &&\n        ok\n    ) {\n        return\n    }\n}\n"
        assertEquals(condition.replace("&&\n        ok\n    )", "&& ok)"), checkCombined(condition))
        val longer = condition.replace(name, "${name}a")
        assertEquals(longer, checkCombined(longer))
    }

    @Test
    fun approvedNotesSourcesAreFixedPoints() {
        val combined = combinedEngine()
        val notes = root.resolve("samples/desktop/feature/notes/src/main/kotlin/com/keltam/kore/sample/notes")
        for (prefix in listOf("Notes", "NotesHelp")) {
            for (suffix in listOf("Screen", "ViewModel", "Contract")) {
                val file = notes.resolve("$prefix$suffix.kt")
                val original = Files.readString(file)
                val code = Code.fromSnippetWithPath(original, file)
                val result = combined.format(code) { _ -> ALLOW_AUTOCORRECT }
                assertEquals(original, result, file.toString())
                combined.lint(code) { fail("$file $it") }
            }
        }
    }

    @Test
    fun nestedContentAndChainsAfterBlocks() {
        val result = checkCombined(
            "@Composable fun Screen() = Box { Row(modifier = Modifier.offset { pos }.size(1)) { Text() } }",
        )
        assertTrue(".offset { pos }\n" in result, result)
        assertTrue(") {\n        Text()\n" in result, result)
    }

    @Test
    fun modifierParameterAndContentCallsKeepTheirBreaks() {
        val result = checkCombined(
            "@Composable fun Screen() = Box(modifier.offset { pos }.size(1)) { Text(); content() }",
        )
        assertTrue("modifier\n        .offset { pos }\n        .size(1)," in result, result)
        assertTrue(") {\n    Text()\n    content()\n}" in result, result)
    }

    @Test
    fun supertypeArgumentsAndBodyKeepOneIndentLevel() {
        val result = checkCombined(
            """
            class Example(
                x: Int,
            ) : Base(
                    x = x,
                    state = { State() },
                ) {
            fun f() {
            reload()
            }
            }
            """.trimIndent(),
        )
        assertTrue(") : Base(\n    x = x,\n    state = { State() },\n) {" in result, result)
        assertTrue("    fun f() {\n        reload()\n    }" in result, result)
    }

    @Test
    fun modifierCallsAfterMultilineArgumentsKeepTheirBreaks() {
        val result = checkCombined("val m = Modifier.padding(x = 1, y = 2).size(3)")
        assertTrue("val m = Modifier\n    .padding(\n" in result, result)
        assertTrue("    )\n    .size(3)" in result, result)
    }

    @Test
    fun serviceAndStandardRulesUseTheRootEditorConfig() {
        val result = checkCombined(
            """
            @Composable
            fun Example(a: Int, b: Int) {
                if (a > b) show()
                f(a = a, b = b)
                Box(modifier = Modifier.padding(a).size(b)) { Text(text = "ok") }
            }
            """.trimIndent(),
            setOf(
                "kore:named-argument-wrapping",
                "kore:if-statement-braces",
                "kore:modifier-chain-argument",
                "kore:composable-content-block",
            ),
        )
        assertTrue("fun Example(\n    a: Int,\n    b: Int,\n)" in result, result)
        assertTrue("if (a > b) {\n        show()\n    }" in result, result)
        assertTrue("f(\n        a = a,\n        b = b,\n    )" in result, result)
        val chain = "Box(\n        modifier = Modifier\n            .padding(a)\n            .size(b),"
        assertTrue(chain in result, result)
        assertTrue(") {\n        Text(text = \"ok\")\n    }" in result, result)
    }

    @Test
    fun longLambdaHeaderKeepsParameterOnNextLine() {
        val receiver = "a".repeat(99)
        val result = checkCombined("val x = $receiver.map { element ->\n    element + 1\n}")
        assertTrue(".map {\n    element ->\n" in result, result)
    }

    @Test
    fun multilineLambdaParametersKeepBodyAfterArrowOnNextLine() {
        val result = checkCombined("val x = run {\n    a, b, c ->\n    report(a, b, c)\n}")
        assertTrue("->\n    report(a, b, c)" in result, result)
    }
}
