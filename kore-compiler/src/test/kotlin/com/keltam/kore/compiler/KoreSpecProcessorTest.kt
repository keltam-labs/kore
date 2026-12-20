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
                pkg = "notes",
                description = "Save the note",
            ),
            SourceFile.kotlin(
                name = "Layers.kt",
                contents = """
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
            options = mapOf(pair = "kore.moduleId" to "notes"),
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = feature.exitCode,
            message = feature.messages,
        )
        val json = feature.run(className = "notes.Check")
        assertEquals(
            expected = specFixture(name = "notes"),
            actual = json,
        )
        val module = modules(json = json).single()
        // Pin all emitted keys, including those the schema allows producers to omit.
        assertEquals(
            expected = setOf(
                "id",
                "screens",
                "shells",
                "graphs",
                "viewModels",
                "useCases",
                "repositories",
                "dataSources",
                "apis",
                "substates",
            ),
            actual = module.keys,
        )
        val vm = module.objects(key = "viewModels").single()
        assertEquals(
            expected = setOf("name", "dispatchable", "description", "uiState", "intents", "effects", "substates"),
            actual = vm.keys,
        )
        assertEquals(
            expected = "notes.NotesViewModel",
            actual = vm.string(key = "name"),
        )
        assertEquals(
            expected = JsonPrimitive(value = false),
            actual = vm.getValue(key = "dispatchable"),
        )
        assertFalse(actual = feature.generatedFiles().values.any { "KoreIntentDecoder" in it })
        assertEquals(
            expected = "",
            actual = vm.string(key = "description"),
        )
        val stateField = vm
            .getValue(key = "uiState")
            .jsonObject
            .objects(key = "fields")
            .single()
        assertEquals(
            expected = "title",
            actual = stateField.string(key = "name"),
        )
        assertEquals(
            expected = "kotlin.String",
            actual = stateField.string(key = "type"),
        )
        val intent = vm.objects(key = "intents").single { it.string(key = "name").endsWith(suffix = ".Save") }
        assertEquals(
            expected = listOf("title" to "kotlin.String", "tags" to "kotlin.collections.List<kotlin.String?>"),
            actual = intent.objects(key = "fields").map { it.string(key = "name") to it.string(key = "type") },
        )
        assertEquals(
            expected = "notes.Intent.Save",
            actual = intent.string(key = "type"),
        )
        assertEquals(
            expected = setOf("name", "type", "description", "inputSchema", "fields", "action"),
            actual = intent.keys,
        )
        val action = intent.getValue(key = "action").jsonObject
        assertEquals(
            expected = setOf("name", "handles", "navigatesTo", "returnsResult"),
            actual = action.keys,
        )
        assertEquals(
            expected = "save",
            actual = action.string(key = "name"),
        )
        assertEquals(
            expected = "Save the note",
            actual = intent.string(key = "description"),
        )
        assertEquals(
            expected = intent["description"],
            actual = intent.getValue(key = "inputSchema").jsonObject["description"],
        )
        assertFalse(actual = "description" in action)
        assertEquals(
            expected = "notes.Intent.Edit",
            actual = action.string(key = "handles"),
        )
        assertEquals(
            expected = "notes.Effect.Saved",
            actual = vm.objects(key = "effects").single().string(key = "name"),
        )
        assertEquals(
            expected = "notes.NotesViewModel.Confirm",
            actual = module.objects(key = "substates").single().string(key = "name"),
        )
        assertEquals(
            expected = "notes.ReadParams",
            actual = module
                .objects(key = "useCases")
                .single()
                .objects(key = "params")
                .single()
                .string(key = "type"),
        )
        assertEquals(
            expected = "notes.ReadResult",
            actual = module.objects(key = "useCases").single().string(key = "result"),
        )
        assertEquals(
            expected = "notes.NoteRepositoryImpl",
            actual = module.objects(key = "repositories").single().string(key = "name"),
        )
        assertEquals(
            expected = listOf("notes.DefaultRemoteDS", "notes.MemoryLocalDS", "notes.NotesRemoteDS"),
            actual = module.objects(key = "dataSources").map { it.string(key = "name") },
        )
        val apis = module.objects(key = "apis")
        assertFalse(actual = "client" in apis.single { it.string(key = "name") == "notes.DefaultRemoteDS" })
        val api = apis.single { it.string(key = "name") == "notes.NotesRemoteDS" }
        assertEquals(
            expected = "notes",
            actual = api.string(key = "client"),
        )
        val endpoint = api.objects(key = "endpoints").single()
        assertEquals(
            expected = "GET",
            actual = endpoint.string(key = "method"),
        )
        assertEquals(
            expected = "notes",
            actual = endpoint.string(key = "path"),
        )
        assertEquals(
            expected = "kotlin.Int?",
            actual = endpoint.objects(key = "params").single().string(key = "type"),
        )
        assertEquals(
            expected = "com.keltam.kore.networking.NetworkOutput<kotlin.collections.List<kotlin.String>>",
            actual = endpoint.string(key = "result"),
        )
    }

    @Test
    fun givenLongLocalSpec_whenCompiled_thenReadsItsEntireDescription() {
        val description = "Test note text ".repeat(n = 600)
        val feature = compile(
            featureSource(
                pkg = "notes",
                description = description,
            ),
            SourceFile.kotlin(
                name = "Check.kt",
                contents = """
                package notes
                object Check {
                    fun run(): String = com.keltam.kore.generated.KoreSpec_notes.json
                }
                """.trimIndent(),
            ),
            options = mapOf(pair = "kore.moduleId" to "notes"),
        )

        assertEquals(
            expected = ExitCode.OK,
            actual = feature.exitCode,
            message = feature.messages,
        )
        val intent = modules(json = feature.run(className = "notes.Check"))
            .single()
            .objects(key = "viewModels")
            .single()
            .objects(key = "intents")
            .single()
        assertEquals(
            expected = description,
            actual = intent.string(key = "description"),
        )
    }

    @Test
    fun givenTwoFeatures_whenAppCompilesWithoutStart_thenSpecIncludesBothWithEmptyDescriptions() {
        val notes = compile(
            featureSource(pkg = "notes"),
            options = mapOf(pair = "kore.moduleId" to "notes"),
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = notes.exitCode,
            message = notes.messages,
        )
        val profile = compile(
            featureSource(pkg = "profile"),
            classpath = listOf(element = notes.outputDirectory),
            options = mapOf(pair = "kore.moduleId" to "profile"),
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = profile.exitCode,
            message = profile.messages,
        )
        val app = compile(
            SourceFile.kotlin(
                name = "App.kt",
                contents = """
                package app
                object Check {
                    fun run(): String {
                        check(koreSpec == koreSpecToJson())
                        return koreSpecToJson()
                    }
                }
                """.trimIndent(),
            ),
            classpath = listOf(element = profile.outputDirectory),
            options = mapOf("kore.app" to "true", "kore.package" to "app", "kore.start" to "false"),
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = app.exitCode,
            message = app.messages,
        )
        assertFalse(actual = app.generatedFiles().values.any { "fun startKore" in it })
        val urls = listOf(app, profile, notes).map { it.outputDirectory.toURI().toURL() }
        val json = URLClassLoader(urls.toTypedArray(), javaClass.classLoader).use { loader ->
            val check = loader.loadClass("app.Check")
            check.getMethod("run").invoke(check.getField("INSTANCE").get(null)) as String
        }
        assertEquals(
            expected = JsonPrimitive(value = 4),
            actual = Json.parseToJsonElement(string = json).jsonObject.getValue(key = "schemaVersion"),
        )
        val modules = modules(json = json)
        assertEquals(
            expected = listOf("app", "notes", "profile"),
            actual = modules.map { it.string(key = "id") },
        )
        modules.drop(n = 1).forEach { module ->
            val vm = module.objects(key = "viewModels").single()
            assertEquals(
                expected = "",
                actual = vm.string(key = "description"),
            )
            vm.objects(key = "intents").forEach {
                assertEquals(
                    expected = "",
                    actual = it.string(key = "description"),
                )
                assertFalse(actual = "description" in it.getValue(key = "action").jsonObject)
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
                name = "Domain.kt",
                contents = """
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
            options = mapOf(pair = "kore.moduleId" to "domain"),
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = domain.exitCode,
            message = domain.messages,
        )
        val module = modules(json = domain.run(className = "domain.Check")).single()
        assertEquals(
            expected = "domain.CountUC",
            actual = module.objects(key = "useCases").single().string(key = "name"),
        )
    }

    @Test
    fun givenNavigationContracts_whenGeneratingSpec_thenExportsNavigationContracts() {
        val result =
            compile(
                SourceFile.kotlin(
                    name = "Navigation.kt",
                    contents = """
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
                options = mapOf(pair = "kore.moduleId" to "nav"),
            )

        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        val json = result.run(className = "nav.Check")
        assertEquals(
            expected = JsonPrimitive(value = 4),
            actual = Json.parseToJsonElement(string = json).jsonObject.getValue(key = "schemaVersion"),
        )
        val intents = modules(json = json)
            .single()
            .objects(key = "viewModels")
            .single()
            .objects(key = "intents")
        val actions = intents.associate { it.string(key = "name") to it.getValue(key = "action").jsonObject }
        val open = actions.getValue(key = "nav.Intent.Open")
        val route = open.objects(key = "navigatesTo").single()
        assertEquals(
            expected = "nav.About",
            actual = route.string(key = "name"),
        )
        assertEquals(
            expected = "about",
            actual = route.string(key = "type"),
        )
        assertEquals(
            expected = JsonArray(content = listOf(element = JsonPrimitive(value = "kotlin.String"))),
            actual = open.getValue(key = "returnsResult"),
        )
        assertEquals(
            expected = JsonPrimitive(value = true),
            actual = open.getValue(key = "navigates"),
        )
        val other = actions.getValue(key = "nav.Intent.Other")
        assertEquals(
            expected = listOf(element = route),
            actual = other.objects(key = "navigatesTo"),
        )
        assertFalse(actual = "navigates" in other)
    }
}
