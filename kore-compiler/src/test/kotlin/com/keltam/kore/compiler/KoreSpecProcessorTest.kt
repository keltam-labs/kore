package com.keltam.kore.compiler

import com.keltam.kore.UseCase
import com.tschuchort.compiletesting.KotlinCompilation.ExitCode
import com.tschuchort.compiletesting.SourceFile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.koin.core.module.Module
import java.io.File
import java.net.URLClassLoader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalCompilerApi::class)
class KoreSpecProcessorTest {
    @Test
    fun givenDescribedFeature_whenCompiled_thenItsJsonDescribesTheContract() {
        val feature = compile(
            featureSource(
                "notes",
                description = "Guarda la nota",
            ),
            SourceFile.kotlin(
                "Layers.kt",
                """
                package notes
                import com.keltam.kore.*
                import com.keltam.kore.networking.Get
                import com.keltam.kore.networking.NetworkOutput

                data class ReadParams(val key: String)
                data class ReadResult(val title: String)
                @UseCase class ReadUC { operator fun invoke(params: ReadParams): ReadResult = ReadResult(params.key) }
                interface NoteRepository
                @Repository class NoteRepositoryImpl : NoteRepository
                @LocalDS class MemoryLocalDS

                @RemoteDS
                interface DefaultRemoteDS {
                    @Get("default") suspend fun read(): NetworkOutput<String>
                }

                @RemoteDS(client = "notes")
                interface NotesRemoteDS {
                    @Get("notes") suspend fun list(@com.keltam.kore.networking.Query limit: Int?): NetworkOutput<List<String>>
                }

                object Check {
                    fun run(): String = com.keltam.kore.generated.KoreSpec_notes.json
                }
                """.trimIndent(),
            ),
            options = mapOf("kore.moduleId" to "notes"),
        )
        assertEquals(ExitCode.OK, feature.exitCode, feature.messages)
        val module = modules(feature.run("notes.Check")).single()
        val vm = module.objects("viewModels").single()
        assertEquals("notes.NotesViewModel", vm.string("name"))
        assertEquals(JsonPrimitive(false), vm.getValue("dispatchable"))
        assertFalse(feature.generatedFiles().values.any { "KoreIntentDecoder" in it })
        assertEquals("", vm.string("description"))
        val stateField = vm
            .getValue("uiState")
            .jsonObject
            .objects("fields")
            .single()
        assertEquals("title", stateField.string("name"))
        assertEquals("kotlin.String", stateField.string("type"))
        val intent = vm.objects("intents").single { it.string("name").endsWith(".Save") }
        assertEquals(
            listOf("title" to "kotlin.String", "tags" to "kotlin.collections.List<kotlin.String?>"),
            intent.objects("fields").map { it.string("name") to it.string("type") },
        )
        assertEquals("notes.Intent.Save", intent.string("type"))
        val action = intent.getValue("action").jsonObject
        assertEquals("save", action.string("name"))
        assertEquals("Guarda la nota", intent.string("description"))
        assertEquals(intent["description"], intent.getValue("inputSchema").jsonObject["description"])
        assertFalse("description" in action)
        assertEquals("notes.Intent.Edit", action.string("handles"))
        assertEquals("notes.Effect.Saved", vm.objects("effects").single().string("name"))
        assertEquals("notes.NotesViewModel.Confirm", module.objects("substates").single().string("name"))
        assertEquals(
            "notes.ReadParams",
            module
                .objects("useCases")
                .single()
                .objects("params")
                .single()
                .string("type"),
        )
        assertEquals("notes.ReadResult", module.objects("useCases").single().string("result"))
        assertEquals("notes.NoteRepositoryImpl", module.objects("repositories").single().string("name"))
        assertEquals(
            listOf("notes.DefaultRemoteDS", "notes.MemoryLocalDS", "notes.NotesRemoteDS"),
            module.objects("dataSources").map { it.string("name") },
        )
        val apis = module.objects("apis")
        assertFalse("client" in apis.single { it.string("name") == "notes.DefaultRemoteDS" })
        val api = apis.single { it.string("name") == "notes.NotesRemoteDS" }
        assertEquals("notes", api.string("client"))
        val endpoint = api.objects("endpoints").single()
        assertEquals("GET", endpoint.string("method"))
        assertEquals("notes", endpoint.string("path"))
        assertEquals("kotlin.Int?", endpoint.objects("params").single().string("type"))
        assertEquals(
            "com.keltam.kore.networking.NetworkOutput<kotlin.collections.List<kotlin.String>>",
            endpoint.string("result"),
        )
    }

    @Test
    fun givenLongLocalSpec_whenCompiled_thenReadsItsEntireDescription() {
        val description = "Nota de prueba ".repeat(600)
        val feature = compile(
            featureSource(
                "notes",
                description = description,
            ),
            SourceFile.kotlin(
                "Check.kt",
                """
                package notes
                object Check {
                    fun run(): String = com.keltam.kore.generated.KoreSpec_notes.json
                }
                """.trimIndent(),
            ),
            options = mapOf("kore.moduleId" to "notes"),
        )

        assertEquals(ExitCode.OK, feature.exitCode, feature.messages)
        val intent = modules(feature.run("notes.Check"))
            .single()
            .objects("viewModels")
            .single()
            .objects("intents")
            .single()
        assertEquals(description, intent.string("description"))
    }

    @Test
    fun givenTwoFeatures_whenAppCompilesWithoutStart_thenSpecIncludesBothWithEmptyDescriptions() {
        val notes = compile(
            featureSource("notes"),
            options = mapOf("kore.moduleId" to "notes"),
        )
        assertEquals(ExitCode.OK, notes.exitCode, notes.messages)
        val profile = compile(
            featureSource("profile"),
            classpath = listOf(notes.outputDirectory),
            options = mapOf("kore.moduleId" to "profile"),
        )
        assertEquals(ExitCode.OK, profile.exitCode, profile.messages)
        val app = compile(
            SourceFile.kotlin(
                "App.kt",
                """
                package app
                object Check {
                    fun run(): String {
                        check(koreSpec == koreSpecToJson())
                        return koreSpecToJson()
                    }
                }
                """.trimIndent(),
            ),
            classpath = listOf(profile.outputDirectory),
            options = mapOf("kore.app" to "true", "kore.package" to "app", "kore.start" to "false"),
        )
        assertEquals(ExitCode.OK, app.exitCode, app.messages)
        assertFalse(app.generatedFiles().values.any { "fun startKore" in it })
        val urls = listOf(app, profile, notes).map { it.outputDirectory.toURI().toURL() }
        val json = URLClassLoader(urls.toTypedArray(), javaClass.classLoader).use { loader ->
            val check = loader.loadClass("app.Check")
            check.getMethod("run").invoke(check.getField("INSTANCE").get(null)) as String
        }
        assertEquals(JsonPrimitive(4), Json.parseToJsonElement(json).jsonObject.getValue("schemaVersion"))
        val modules = modules(json)
        assertEquals(listOf("app", "notes", "profile"), modules.map { it.string("id") })
        modules.drop(1).forEach { module ->
            val vm = module.objects("viewModels").single()
            assertEquals("", vm.string("description"))
            vm.objects("intents").forEach {
                assertEquals("", it.string("description"))
                assertFalse("description" in it.getValue("action").jsonObject)
            }
        }
    }

    @Test
    fun givenDomainWithoutMviRuntime_whenCompiled_thenItPublishesSpecAndHint() {
        val classpath = listOf(UseCase::class.java, Module::class.java).map {
            File(
                it.protectionDomain.codeSource.location
                    .toURI(),
            )
        }
        val domain = compile(
            SourceFile.kotlin(
                "Domain.kt",
                """
                package domain
                import com.keltam.kore.UseCase

                @UseCase class CountUC { operator fun invoke(): Int = 1 }

                object Check {
                    fun run(): String = com.keltam.kore.generated.KoreSpec_domain.json
                }
                """.trimIndent(),
            ),
            classpath = classpath,
            inheritClassPath = false,
            options = mapOf("kore.moduleId" to "domain"),
        )
        assertEquals(ExitCode.OK, domain.exitCode, domain.messages)
        val module = modules(domain.run("domain.Check")).single()
        assertEquals("domain.CountUC", module.objects("useCases").single().string("name"))
    }

    @Test
    fun givenNavigationContracts_whenGeneratingSpec_thenExportsNavigationContracts() {
        val result =
            compile(
                SourceFile.kotlin(
                    "Navigation.kt",
                    """
            package nav
            import androidx.lifecycle.SavedStateHandle
            import com.keltam.kore.*
            import com.keltam.kore.navigation.Navigator
            import kotlinx.serialization.SerialName
            import kotlinx.serialization.Serializable

            @KoreModule class NavModule
            @Serializable @SerialName("about") object About
            object State : UiState
            sealed interface Intent : UiIntent {
                object Open : Intent
                object Other : Intent
            }
            @KoreModel class Model(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, UiEffect>(handle, { State }) {
                @Action(Intent.Open::class, navigatesTo = [About::class], returnsResult = [String::class])
                fun open(nav: Navigator) { nav.navigate(About) }

                @Action(Intent.Other::class, navigatesTo = [About::class])
                fun other() {}
            }
            object Check {
                fun run(): String = com.keltam.kore.generated.KoreSpec_nav.json
            }
                    """.trimIndent(),
                ),
                options = mapOf("kore.moduleId" to "nav"),
            )

        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        val json = result.run("nav.Check")
        assertEquals(JsonPrimitive(4), Json.parseToJsonElement(json).jsonObject.getValue("schemaVersion"))
        val intents = modules(json)
            .single()
            .objects("viewModels")
            .single()
            .objects("intents")
        val actions = intents.associate { it.string("name") to it.getValue("action").jsonObject }
        val open = actions.getValue("nav.Intent.Open")
        val route = open.objects("navigatesTo").single()
        assertEquals("nav.About", route.string("name"))
        assertEquals("about", route.string("type"))
        assertEquals(JsonArray(listOf(JsonPrimitive("kotlin.String"))), open.getValue("returnsResult"))
        assertEquals(JsonPrimitive(true), open.getValue("navigates"))
        val other = actions.getValue("nav.Intent.Other")
        assertEquals(listOf(route), other.objects("navigatesTo"))
        assertFalse("navigates" in other)
    }
}
