package com.keltam.kore.compiler

import com.tschuchort.compiletesting.KotlinCompilation.ExitCode
import com.tschuchort.compiletesting.SourceFile
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals

@OptIn(ExperimentalCompilerApi::class)
class HttpClientProcessorTest {
    @Test
    fun givenContextClient_whenRegistering_thenReportsMissingContext() {
        assertError(
            expected = "@HttpClientInstance notes.client no admite parámetros de contexto",
            source(
                pkg = "notes",
                body = """
            @KoreModule class NotesKore
            context(label: String)
            @HttpClientInstance fun client(): HttpClient = error(label)
        """,
            ),
        )
    }

    @Test
    fun givenBlankClientName_whenRegistering_thenReportsInvalidQualifier() {
        assertError(
            expected = "@HttpClientInstance: el nombre no puede quedar en blanco. Omítelo para el registro sin nombre",
            source(
                pkg = "notes",
                body = """
                @KoreModule class NotesKore
                @HttpClientInstance(" ") fun client(): HttpClient = error("sin cliente")
            """,
            ),
        )
    }

    @Test
    fun givenDefaultAndNamedClients_whenLoadedInKoin_thenRegistersBothAndInjectsParameters() {
        val result = compile(
            source(
                pkg = "notes",
                body = """
                @KoreModule class NotesKore

                typealias Api = HttpClient

                class Config(val engine: MockEngine)
                @HttpClientInstance("")
                fun publicClient(): Api = HttpClient(MockEngine { respond("público") })

                @HttpClientInstance("auth")
                internal fun authClient(config: Config): HttpClient = HttpClient(config.engine)

                object Check {
                    fun run(): String = runBlocking {
                        val engine = MockEngine { respond("privado") }
                        val app = koinApplication {
                            allowOverride(false)
                            modules(NotesKore().koinModule, module { single { Config(engine) } })
                        }
                        try {
                            val public = app.koin.get<HttpClient>()
                            val auth = app.koin.get<HttpClient>(named("auth"))
                            val text = public.get("https://example.test").bodyAsText() + " " +
                                auth.get("https://example.test").bodyAsText()
                            app.close()
                            withTimeout(5_000) {
                                public.coroutineContext.job.join()
                                auth.coroutineContext.job.join()
                            }
                            text
                        } finally {
                            app.close()
                            engine.close()
                        }
                    }
                }
            """,
            ),
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        val generated = result.generatedFiles().values.joinToString(separator = "\n")
        assertContains(
            charSequence = generated,
            other = "single<HttpClient> { publicClient() }",
        )
        assertContains(
            charSequence = generated,
            other = "single<HttpClient>(named(\"auth\")) { authClient(",
        )
        assertContains(
            charSequence = generated,
            other = "httpClients = [\"\", \"auth\"]",
        )
        assertContains(
            charSequence = generated,
            other = "httpClientsBy =",
        )
        assertContains(
            charSequence = generated,
            other = "@HttpClientManifest(provided = [\"\", \"auth\"])",
        )
        assertEquals(
            expected = 2,
            actual = Regex(
                pattern = Regex.escape(literal = "onClose { it?.close() }"),
            ).findAll(input = generated).count(),
        )
        assertEquals(
            expected = "público privado",
            actual = result.run(className = "notes.Check"),
        )
    }

    @Test
    fun givenInvalidClientSignatures_whenProcessed_thenReportsEachRule() {
        val result =
            compile(
                source(
                    pkg = "notes",
                    body = """
            @KoreModule class NotesKore
            object Clients {
                @HttpClientInstance fun nested(): HttpClient = error("sin cliente")
            }
            @HttpClientInstance private fun hidden(): HttpClient = error("sin cliente")
            @HttpClientInstance fun String.extension(): HttpClient = error("sin cliente")
            @HttpClientInstance fun <T> generic(): HttpClient = error("sin cliente")
            typealias NullableApi = HttpClient?
            @HttpClientInstance fun nullable(): HttpClient? = null
            @HttpClientInstance fun nullableAlias(): NullableApi = null
            @HttpClientInstance fun wrong(): String = ""
            @HttpClientInstance suspend fun suspending(): HttpClient = error("sin cliente")
        """,
                ),
            )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        for ((name, message) in mapOf(
            "Clients.nested" to "debe ser una función de primer nivel",
            "hidden" to "debe ser pública o internal",
            "extension" to "no puede ser de extensión ni genérica",
            "generic" to "no puede ser de extensión ni genérica",
            "nullable" to "debe devolver HttpClient",
            "nullableAlias" to "debe devolver HttpClient",
            "wrong" to "debe devolver HttpClient",
            "suspending" to "no puede ser suspend",
        )) {
            assertContains(
                charSequence = result.messages,
                other = "[Kore] @HttpClientInstance notes.$name $message",
            )
        }
    }

    @Test
    fun givenTwoFeaturesWithSameClients_whenAppDiscoversThem_thenReportsBothDuplicates() {
        val features = listOf("notes", "status").map { feature ->
            compile(
                source(
                    pkg = feature,
                    body = clients(),
                ),
                options = mapOf(pair = "kore.moduleId" to ":$feature"),
            ).also {
                assertEquals(
                    expected = ExitCode.OK,
                    actual = it.exitCode,
                    message = it.messages,
                )
            }
        }
        val result = compile(
            source(
                pkg = "app",
                body = "",
            ),
            classpath = features.map { it.outputDirectory },
            options = mapOf("kore.app" to "true", "kore.package" to "app"),
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "[Kore] El HttpClient por defecto se declara más de una vez: :notes, :status",
        )
        assertContains(
            charSequence = result.messages,
            other = "[Kore] El HttpClient con nombre \"auth\" se declara más de una vez: :notes, :status",
        )
    }

    @Test
    fun givenExplicitManifestWithNamedClient_whenAppDeclaresSameName_thenReportsDuplicate() {
        val feature =
            compile(
                source(
                    pkg = "notes",
                    body = """
            class NotesKore
            val NotesKore.koinModule get() = module {}
            @OptIn(KoreInternalApi::class)
            @KoreManifest
            @HttpClientManifest(provided = ["auth"])
            class NotesKoreManifest
        """,
                ),
            )
        assertEquals(
            expected = ExitCode.OK,
            actual = feature.exitCode,
            message = feature.messages,
        )

        assertError(
            expected = "El HttpClient con nombre \"auth\" se declara más de una vez: app.authClient, notes.NotesKore",
            source(
                pkg = "app",
                body = """
                @Kore(modules = [notes.NotesKore::class]) class AppKore
                ${clients()}
            """,
            ),
            classpath = listOf(element = feature.outputDirectory),
        )
    }

    private fun clients(): String = """
        @HttpClientInstance fun publicClient(): HttpClient = error("sin cliente")
        @HttpClientInstance("auth") fun authClient(): HttpClient = error("sin cliente")
    """

    private fun source(
        pkg: String,
        body: String,
    ): SourceFile = SourceFile.kotlin(
        name = "$pkg.kt",
        contents = """
        package $pkg

        import com.keltam.kore.*
        import com.keltam.kore.networking.HttpClientInstance
        import com.keltam.kore.networking.HttpClientManifest
        import io.ktor.client.HttpClient
        import io.ktor.client.engine.mock.MockEngine
        import io.ktor.client.engine.mock.respond
        import io.ktor.client.request.get
        import io.ktor.client.statement.bodyAsText
        import kotlinx.coroutines.job
        import kotlinx.coroutines.runBlocking
        import kotlinx.coroutines.withTimeout
        import org.koin.core.qualifier.named
        import org.koin.dsl.koinApplication
        import org.koin.dsl.module

        $body
        """.trimIndent(),
    )
}
