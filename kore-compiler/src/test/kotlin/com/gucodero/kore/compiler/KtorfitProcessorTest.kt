package com.gucodero.kore.compiler

import com.tschuchort.compiletesting.KotlinCompilation.ExitCode
import com.tschuchort.compiletesting.SourceFile
import java.io.File
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/**
 * `@Api` y `@KtorfitInstance` compilados de verdad con KSP, contra `kore-ktorfit`: el registro en Koin, los alias (del
 * mismo módulo y de otro), el `@KtorfitManifest` de una feature, la validación de la app con sus features y cada error.
 *
 * Sin el procesador de Ktorfit, cada test escribe a mano la función `create<Interfaz>()` que Ktorfit generaría: devuelve
 * un objeto que recuerda el `baseUrl` del `Ktorfit` con que se creó, para comprobar que cada `@Api` usó su instancia.
 */
@OptIn(ExperimentalCompilerApi::class)
class KtorfitProcessorTest {

    @Test
    fun givenFeatureWithInstancesAndApis_whenKoinCreatesThem_thenEachApiUsesItsInstance() {
        val result = compile(
            notesFeature(
                body = """
                const val AUTH = "auth"

                @Api(ktorfit = AUTH)
                annotation class AuthApi

                @KtorfitInstance
                fun apiKtorfit(): Ktorfit = ktorfitAt("https://api.example/")

                @KtorfitInstance(name = AUTH)
                internal fun authKtorfit(config: Config): Ktorfit = ktorfitAt(config.authUrl)

                class Config(val authUrl: String)

                @Api
                interface NotesApi : Remote

                @AuthApi
                internal interface SessionApi : Remote

                ${createFunction("NotesApi")}
                ${createFunction("SessionApi", visibility = "internal")}

                object Check {
                    fun run(): String {
                        val koin = koinApplication {
                            modules(NotesKore().koinModule, module { single { Config("https://auth.example/") } })
                        }.koin
                        return koin.get<NotesApi>().baseUrl + " " + koin.get<SessionApi>().baseUrl
                    }
                }
                """,
            ),
        )

        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        val koin = result.generatedFiles().getValue("KoreModule_app_x002enotes_x002eNotesKore.kt")
        assertContains(koin, "single<Ktorfit> { apiKtorfit() }")
        assertContains(koin, "single<Ktorfit>(named(\"auth\")) { authKtorfit(")
        assertContains(koin, "single<SessionApi> { get<Ktorfit>(named(\"auth\")).createSessionApi() }")
        val manifest = result.generatedFiles().getValue("NotesKoreManifest.kt")
        assertContains(manifest, "provided = [\"\", \"auth\"]")
        assertContains(manifest, "requiredBy = []")
        assertEquals("https://api.example/ https://auth.example/", result.run("app.notes.Check"))
    }

    @Test
    fun givenFeatureApiWithoutInstance_whenAppDeclaresIt_thenAppKoinCreatesTheApi() {
        val feature = compile(notesFeature(body = "@Api interface NotesApi : Remote\n${createFunction("NotesApi")}"))
        assertEquals(ExitCode.OK, feature.exitCode, feature.messages)
        val manifest = feature.generatedFiles().getValue("NotesKoreManifest.kt")
        assertContains(manifest, "requiredBy = [\"app.notes.NotesApi\"]")
        assertContains(manifest, "required = [\"\"]")

        val app = compile(
            app(
                """
                @KtorfitInstance
                fun apiKtorfit(): Ktorfit = app.notes.ktorfitAt("https://api.example/")

                object AppCheck {
                    fun run(): String = koinApplication { modules(AppKore().koinModules) }.koin.get<app.notes.NotesApi>().baseUrl
                }
                """,
            ),
            classpath = listOf(feature.outputDirectory),
        )

        assertEquals(ExitCode.OK, app.exitCode, app.messages)
        assertEquals("https://api.example/", app.run("app.AppCheck"))
    }

    @Test
    fun givenAliasFromAnotherModule_whenFeatureUsesIt_thenApiUsesTheAliasInstance() {
        val library = compile(
            SourceFile.kotlin(
                "Auth.kt",
                """
                package lib

                import com.gucodero.kore.ktorfit.Api

                @Api(ktorfit = "auth")
                annotation class AuthApi
                """,
            ),
            options = mapOf("kore.moduleId" to ":auth-annotations"),
        )
        assertEquals(ExitCode.OK, library.exitCode, library.messages)

        val feature = compile(
            notesFeature(body = "@lib.AuthApi interface SessionApi : Remote\n${createFunction("SessionApi")}"),
            classpath = listOf(library.outputDirectory),
        )

        assertEquals(ExitCode.OK, feature.exitCode, feature.messages)
        assertContains(feature.generatedFiles().getValue("KoreModule_app_x002enotes_x002eNotesKore.kt"), "get<Ktorfit>(named(\"auth\")).createSessionApi()")
        assertContains(feature.generatedFiles().getValue("NotesKoreManifest.kt"), "required = [\"auth\"]")
    }

    @Test
    fun givenFeatureWithoutKtorfit_whenProcessed_thenManifestHasNoKtorfitManifest() {
        val result = compile(notesFeature(body = ""))

        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        assertFalse("KtorfitManifest" in result.generatedFiles().getValue("NotesKoreManifest.kt"))
    }

    @Test
    fun givenFeatureNeedingInstanceNobodyDeclares_whenAppProcessed_thenReportsIt() {
        val feature = compile(notesFeature(body = "@Api interface NotesApi : Remote\n${createFunction("NotesApi")}"))

        assertError(
            "@Api app.notes.NotesApi (de app.notes.NotesKore) pide la instancia de Ktorfit por defecto, pero ni la app ni sus features la declaran con @KtorfitInstance",
            app(""),
            classpath = listOf(feature.outputDirectory),
        )
    }

    @Test
    fun givenAppAndFeatureDeclaringSameName_whenAppProcessed_thenReportsItRepeated() {
        val feature = compile(notesFeature(body = "@KtorfitInstance(name = \"auth\") fun authKtorfit(): Ktorfit = ktorfitAt(\"https://a.example/\")"))

        assertError(
            "La instancia de Ktorfit \"auth\" se declara más de una vez: app.appAuth, app.notes.NotesKore",
            app("@KtorfitInstance(name = \"auth\") fun appAuth(): Ktorfit = app.notes.ktorfitAt(\"https://b.example/\")"),
            classpath = listOf(feature.outputDirectory),
        )
    }

    @Test
    fun givenFeatureWithOnlyLegacyManifest_whenAppLacksKoreKtorfit_thenAsksToAddIt() {
        val feature = compile(
            SourceFile.kotlin(
                "Legacy.kt",
                """
                package app.notes

                import com.gucodero.kore.KoreManifest
                import com.gucodero.kore.ktorfit.KtorfitManifest
                import org.koin.dsl.module

                class NotesKore
                val NotesKore.koinModule get() = module {}

                @KoreManifest
                @KtorfitManifest(requiredBy = ["app.notes.NotesApi"], required = [""])
                class NotesKoreManifest
                """,
            ),
        )
        assertEquals(ExitCode.OK, feature.exitCode, feature.messages)
        val withoutKtorfit = System.getProperty("java.class.path").split(File.pathSeparator)
            .filterNot { "ktorfit" in it.substringAfterLast(File.separator) || "kore-ktorfit" in it }
            .map(::File)

        assertError(
            "@Api app.notes.NotesApi (de app.notes.NotesKore) pide la instancia de Ktorfit por defecto",
            app(""),
            classpath = listOf(feature.outputDirectory),
        )

        val app = compile(app("", imports = ""), classpath = withoutKtorfit + feature.outputDirectory, inheritClassPath = false)

        assertEquals(ExitCode.COMPILATION_ERROR, app.exitCode, app.messages)
        assertContains(app.messages, "[Kore] app.notes.NotesKore usa kore-ktorfit: la app también tiene que depender de kore-ktorfit")
    }

    @Test
    fun givenAppApiWithoutDefaultInstance_whenProcessed_thenReportsItOnTheApi() =
        assertError(
            "@Api app.AppApi (de app.AppKore) pide la instancia de Ktorfit por defecto, pero ni la app ni sus features la declaran con @KtorfitInstance",
            app("@Api interface AppApi\nfun Ktorfit.createAppApi(): AppApi = object : AppApi {}", modules = ""),
        )

    @Test
    fun givenKtorfitInstanceWithUnannotatedOverload_thenRejectsIt() =
        assertError(
            "@KtorfitInstance app.notes.apiKtorfit tiene sobrecargas: Kore la llama por su nombre y no puede elegir la anotada. Cámbiale el nombre",
            notesFeature(
                body = """
                @KtorfitInstance fun apiKtorfit(url: String = "https://a.example/"): Ktorfit = ktorfitAt(url)
                fun apiKtorfit(): Ktorfit = ktorfitAt("https://b.example/")
                """,
            ),
        )

    @Test
    fun givenKtorfitInstanceAndSingleWithSameKey_thenReportsGeneralDuplicate() =
        assertError(
            "app.notes.apiKtorfit y app.notes.otherKtorfit registran de.jensklingenberg.ktorfit.Ktorfit (sin name) en Koin",
            notesFeature(
                body = """
                @KtorfitInstance fun apiKtorfit(): Ktorfit = ktorfitAt("https://a.example/")
                @com.gucodero.kore.Single fun otherKtorfit(): Ktorfit = ktorfitAt("https://b.example/")
                """,
            ),
        )

    @Test
    fun givenTwoDefaultInstances_whenProcessed_thenReportsOnlyKtorfitDiagnostic() {
        val result = compile(
            notesFeature(
                body = """
                @KtorfitInstance fun a(): Ktorfit = ktorfitAt("https://a.example/")
                @KtorfitInstance fun b(): Ktorfit = ktorfitAt("https://b.example/")
                """,
            ),
        )
        assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        assertContains(
            result.messages,
            "[Kore] Hay 2 instancias de Ktorfit por defecto (@KtorfitInstance sin name), y solo puede haber una: app.notes.a, app.notes.b",
        )
        assertFalse("quedaría solo una" in result.messages, result.messages)
    }

    @Test
    fun givenApiOnClass_whenProcessed_thenReportsIt() =
        assertError("@Api app.notes.NotesApi debe ser una interfaz de Ktorfit", notesFeature(body = "@Api class NotesApi"))

    @Test
    fun givenNestedApi_whenProcessed_thenReportsIt() =
        assertError(
            "@Api app.notes.Outer.NotesApi debe ser de primer nivel: Ktorfit la crea con createNotesApi() en su paquete",
            notesFeature(body = "class Outer { @Api interface NotesApi }"),
        )

    @Test
    fun givenPrivateApi_whenProcessed_thenReportsIt() =
        assertError("@Api app.notes.NotesApi debe ser pública o internal", notesFeature(body = "@Api private interface NotesApi"))

    @Test
    fun givenApiWithAnnotationAndAlias_whenProcessed_thenReportsIt() =
        assertError(
            "app.notes.NotesApi lleva 2 anotaciones de @Api (@Api o un alias): una interfaz lleva una sola",
            notesFeature(body = "@Api(ktorfit = \"auth\") annotation class AuthApi\n@Api @AuthApi interface NotesApi"),
        )

    @Test
    fun givenInstanceInsideObject_whenProcessed_thenReportsIt() =
        assertError(
            "@KtorfitInstance app.notes.Net.api debe ser una función de primer nivel",
            notesFeature(body = "object Net { @KtorfitInstance fun api(): Ktorfit = ktorfitAt(\"https://a.example/\") }"),
        )

    @Test
    fun givenPrivateInstance_whenProcessed_thenReportsIt() =
        assertError(
            "@KtorfitInstance app.notes.api debe ser pública o internal",
            notesFeature(body = "@KtorfitInstance private fun api(): Ktorfit = ktorfitAt(\"https://a.example/\")"),
        )

    @Test
    fun givenExtensionInstance_whenProcessed_thenReportsIt() =
        assertError(
            "@KtorfitInstance app.notes.api no puede ser de extensión ni genérica",
            notesFeature(body = "@KtorfitInstance fun String.api(): Ktorfit = ktorfitAt(this)"),
        )

    @Test
    fun givenInstanceNotReturningKtorfit_whenProcessed_thenReportsIt() =
        assertError("@KtorfitInstance app.notes.api debe devolver Ktorfit", notesFeature(body = "@KtorfitInstance fun api(): String = \"\""))

    @Test
    fun givenApiWithoutEntryPoint_whenProcessed_thenReportsIt() =
        assertError(
            "Este módulo Gradle usa Kore pero no tiene punto de entrada",
            notesFeature(body = "@Api interface NotesApi : Remote\n${createFunction("NotesApi")}", entry = ""),
        )

    private companion object {
        /** La función que Ktorfit generaría para [api], en su paquete. */
        fun createFunction(api: String, visibility: String = "public"): String =
            "$visibility fun Ktorfit.create$api(): $api = object : $api { override val baseUrl = this@create$api.baseUrl }"

        /** Una feature `NotesKore` en `app.notes`, con lo que cada test declara en [body]. */
        fun notesFeature(body: String, entry: String = "@KoreModule class NotesKore"): SourceFile = SourceFile.kotlin(
            "Notes.kt",
            """
            package app.notes

            import com.gucodero.kore.KoreModule
            import com.gucodero.kore.ktorfit.Api
            import com.gucodero.kore.ktorfit.KtorfitInstance
            import de.jensklingenberg.ktorfit.Ktorfit
            import org.koin.dsl.koinApplication
            import org.koin.dsl.module

            $entry

            /** Lo común a las APIs de los tests: el `baseUrl` del `Ktorfit` que las creó. */
            interface Remote { val baseUrl: String }

            fun ktorfitAt(url: String): Ktorfit = Ktorfit.Builder().baseUrl(url).build()

            $body
            """,
        )

        /** Una app `AppKore` que lista [modules], con lo que cada test declara en [body]. */
        fun app(
            body: String,
            modules: String = "app.notes.NotesKore::class",
            imports: String = "import com.gucodero.kore.ktorfit.*\nimport de.jensklingenberg.ktorfit.Ktorfit",
        ): SourceFile = SourceFile.kotlin(
            "App.kt",
            """
            package app

            import com.gucodero.kore.Kore
            import org.koin.dsl.koinApplication
            $imports

            @Kore(modules = [$modules])
            internal class AppKore

            $body
            """,
        )
    }
}
