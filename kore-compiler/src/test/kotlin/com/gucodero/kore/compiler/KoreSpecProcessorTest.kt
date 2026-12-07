package com.gucodero.kore.compiler

import com.gucodero.kore.UseCase
import com.tschuchort.compiletesting.KotlinCompilation.ExitCode
import com.tschuchort.compiletesting.SourceFile
import java.io.File
import java.net.URLClassLoader
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlinx.serialization.compiler.extensions.SerializationComponentRegistrar
import org.koin.core.module.Module
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCompilerApi::class)
class KoreSpecProcessorTest {
    @Test
    fun givenDescribedFeature_whenCompiled_thenItsJsonDescribesTheContract() {
        val feature = compile(
            featureSource(
                "notes",
                model = """@KoreModel(description = "Edita \"notas\"\nSincrónicas")""",
                description = ", description = \"Guarda la nota\"",
            ),
            SourceFile.kotlin("Layers.kt", """
                package notes
                import com.gucodero.kore.*
                import com.gucodero.kore.ktorfit.Api
                import de.jensklingenberg.ktorfit.Ktorfit
                import de.jensklingenberg.ktorfit.http.GET

                data class ReadParams(val key: String)
                data class ReadResult(val title: String)
                @UseCase class ReadUC { operator fun invoke(params: ReadParams): ReadResult = ReadResult(params.key) }
                interface NoteRepository
                @Repository class NoteRepositoryImpl : NoteRepository
                @LocalDS class MemoryLocalDS

                @Api interface NotesApi { @GET("notes") suspend fun list(): List<String> }
                fun Ktorfit.createNotesApi(): NotesApi = error("Solo se prueba el spec")

                object Check {
                    fun run(): String = com.gucodero.kore.generated.KoreSpec_notes.json
                }
            """.trimIndent()),
            options = mapOf("kore.moduleId" to "notes"),
        )
        assertEquals(ExitCode.OK, feature.exitCode, feature.messages)
        val module = modules(feature.run("notes.Check")).single()
        val vm = module.objects("viewModels").single()
        assertEquals("notes.NotesViewModel", vm.string("name"))
        assertEquals(JsonPrimitive(false), vm.getValue("dispatchable"))
        assertFalse(feature.generatedFiles().values.any { "KoreIntentDecoder" in it })
        assertEquals("Edita \"notas\"\nSincrónicas", vm.string("description"))
        val stateField = vm.getValue("uiState").jsonObject.objects("fields").single()
        assertEquals("title", stateField.string("name"))
        assertEquals("kotlin.String", stateField.string("type"))
        val intent = vm.objects("intents").single { it.string("name").endsWith(".Save") }
        assertEquals(listOf("title" to "kotlin.String", "tags" to "kotlin.collections.List<kotlin.String?>"),
            intent.objects("fields").map { it.string("name") to it.string("type") })
        assertEquals("notes.Intent.Save", intent.string("type"))
        val action = intent.getValue("action").jsonObject
        assertEquals("save", action.string("name"))
        assertEquals("Guarda la nota", action.string("description"))
        assertEquals("notes.Intent.Edit", action.string("handles"))
        assertEquals("notes.Effect.Saved", vm.objects("effects").single().string("name"))
        assertEquals("notes.NotesViewModel.Confirm", module.objects("substates").single().string("name"))
        assertEquals("notes.ReadParams", module.objects("useCases").single().objects("params").single().string("type"))
        assertEquals("notes.ReadResult", module.objects("useCases").single().string("result"))
        assertEquals("notes.NoteRepositoryImpl", module.objects("repositories").single().string("name"))
        assertEquals("notes.MemoryLocalDS", module.objects("dataSources").single().string("name"))
        val endpoint = module.objects("apis").single().objects("endpoints").single()
        assertEquals("GET", endpoint.string("method"))
        assertEquals("notes", endpoint.string("path"))
        assertEquals("kotlin.collections.List<kotlin.String>", endpoint.string("result"))
    }

    @Test
    fun givenTwoFeatures_whenAppCompilesWithoutStart_thenSpecIncludesBothWithEmptyDescriptions() {
        val notes = compile(featureSource("notes"), options = mapOf("kore.moduleId" to "notes"))
        assertEquals(ExitCode.OK, notes.exitCode, notes.messages)
        val profile = compile(
            featureSource("profile"),
            classpath = listOf(notes.outputDirectory),
            options = mapOf("kore.moduleId" to "profile"),
        )
        assertEquals(ExitCode.OK, profile.exitCode, profile.messages)
        val app = compile(
            SourceFile.kotlin("App.kt", """
                package app
                object Check {
                    fun run(): String {
                        check(koreSpec == koreSpecToJson())
                        return koreSpecToJson()
                    }
                }
            """.trimIndent()),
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
        val modules = modules(json)
        assertEquals(listOf("app", "notes", "profile"), modules.map { it.string("id") })
        modules.drop(1).forEach { module ->
            val vm = module.objects("viewModels").single()
            assertEquals("", vm.string("description"))
            vm.objects("intents").forEach { assertEquals("", it.getValue("action").jsonObject.string("description")) }
        }
    }

    @Test
    fun givenDomainWithoutMviRuntime_whenCompiled_thenItPublishesSpecAndHint() {
        val classpath = listOf(UseCase::class.java, Module::class.java).map {
            File(it.protectionDomain.codeSource.location.toURI())
        }
        val domain = compile(
            SourceFile.kotlin("Domain.kt", """
                package domain
                import com.gucodero.kore.UseCase

                @UseCase class CountUC { operator fun invoke(): Int = 1 }

                object Check {
                    fun run(): String = com.gucodero.kore.generated.KoreSpec_domain.json
                }
            """.trimIndent()),
            classpath = classpath,
            inheritClassPath = false,
            options = mapOf("kore.moduleId" to "domain"),
        )
        assertEquals(ExitCode.OK, domain.exitCode, domain.messages)
        val module = modules(domain.run("domain.Check")).single()
        assertEquals("domain.CountUC", module.objects("useCases").single().string("name"))
    }

    @Test
    fun givenUnannotatedIntermediateSealedIntent_whenDispatchedFromSpec_thenEveryLeafReachesItsAction() {
        val feature = compile(serializableSource(), dispatchCheck(), options = mapOf("kore.moduleId" to "serial")) {
            compilerPluginRegistrars = listOf(SerializationComponentRegistrar())
        }
        assertEquals(ExitCode.OK, feature.exitCode, feature.messages)
        val vm = modules(feature.run("serial.Check")).single().objects("viewModels").single()

        assertEquals(JsonPrimitive(true), vm.getValue("dispatchable"))
        val intents = vm.objects("intents").associateBy { it.string("type") }
        assertEquals(setOf("serial.Intent.Ping", "save-note"), intents.keys)
        assertEquals(emptyList(), intents.getValue("serial.Intent.Ping").objects("fields"))
        intents.values.forEach {
            assertEquals("serial.Intent.Edit", it.getValue("action").jsonObject.string("handles"))
        }
        assertEquals(
            mapOf("note_title" to JsonPrimitive(true), "category" to JsonPrimitive(false)),
            intents.getValue("save-note").objects("fields").associate { it.string("name") to it.getValue("required") },
        )
        assertEquals("ping,Nota:general", feature.run("serial.DispatchCheck"))
        assertContains(feature.generatedFiles().getValue("SerialViewModelDispatch.kt"), "serializer<Intent>()")
        assertTrue(feature.generatedFiles().values.any { "bindKoreIntents(decodeSerialViewModelIntent)" in it })
    }

    @Test
    fun givenSerializationCoreWithoutJson_whenCompiled_thenWarnsAndOmitsDecoder() {
        val jsonJar = File(Json::class.java.protectionDomain.codeSource.location.toURI()).canonicalFile
        val classpath = System.getProperty("java.class.path").split(File.pathSeparator)
            .map { File(it).canonicalFile }
            .filterNot { it == jsonJar }
        val feature = compile(
            serializableSource(),
            classpath = classpath,
            inheritClassPath = false,
            options = mapOf("kore.moduleId" to "serial"),
        )
        assertEquals(ExitCode.OK, feature.exitCode, feature.messages)
        assertContains(feature.messages, "Falta kotlinx-serialization-json")
        assertFalse(feature.generatedFiles().values.any { "KoreIntentDecoder" in it })
        val vm = modules(feature.run("serial.Check")).single().objects("viewModels").single()
        assertEquals(JsonPrimitive(false), vm.getValue("dispatchable"))
    }

    @Test
    fun givenJsonWithoutSerializationPlugin_whenKoinCreatesViewModel_thenOnlySerializedDispatchFails() {
        val feature = compile(
            serializableSource(),
            SourceFile.kotlin("MissingPluginCheck.kt", """
                package serial
                import androidx.lifecycle.SavedStateHandle
                import androidx.lifecycle.viewModelScope
                import com.gucodero.kore.*
                import com.gucodero.kore.generated.KoreModule_serial
                import kotlinx.coroutines.Dispatchers
                import kotlinx.coroutines.cancel
                import kotlinx.serialization.SerializationException
                import org.koin.dsl.koinApplication
                import org.koin.dsl.module

                object MissingPluginCheck {
                    fun run(): String {
                        val previous = KoreDispatchers.provider
                        KoreDispatchers.provider = object : DispatcherProvider {
                            override val main = Dispatchers.Unconfined
                        }
                        val errors = mutableListOf<Throwable>()
                        UncaughtIntentErrors.install { errors += it }
                        try {
                            val app = koinApplication {
                                modules(module { factory { SavedStateHandle() } }, KoreModule_serial.module)
                            }
                            try {
                                val viewModel = app.koin.get<SerialViewModel>()
                                try {
                                    viewModel.dispatch("serial.Intent.Ping", "{}")
                                    with(viewModel) { Intent.Ping.exec() }
                                    val error = errors.single() as KoreIntentDecodingException
                                    check(error.type == "serial.Intent.Ping")
                                    check(error.cause is SerializationException)
                                    return viewModel.uiState.handled.single()
                                } finally {
                                    viewModel.viewModelScope.cancel()
                                }
                            } finally {
                                app.close()
                            }
                        } finally {
                            UncaughtIntentErrors.uninstall()
                            KoreDispatchers.provider = previous
                        }
                    }
                }
            """.trimIndent()),
            options = mapOf("kore.moduleId" to "serial"),
        )
        assertEquals(ExitCode.OK, feature.exitCode, feature.messages)
        assertEquals("ping", feature.run("serial.MissingPluginCheck"))
    }

    @Test
    fun givenViewModelWithExecUiIntentOverride_whenCompiled_thenTheOverrideIsRejected() {
        val feature = compile(SourceFile.kotlin("Override.kt", """
            import androidx.lifecycle.SavedStateHandle
            import com.gucodero.kore.*

            object State : UiState

            class OverrideViewModel : KoreViewModel<State, UiIntent, UiEffect>(SavedStateHandle(), { State }) {
                override fun execUiIntent(intent: UiIntent) = Unit
            }
        """.trimIndent()))
        assertEquals(ExitCode.COMPILATION_ERROR, feature.exitCode, feature.messages)
        assertContains(feature.messages, "cannot be overridden")
    }

    @Test
    fun givenIntentWithTwoSealedParents_whenSpecIsGenerated_thenItListsTheActionThatRuns() {
        val feature = compile(
            SourceFile.kotlin("Diamond.kt", """
                package diamond
                import androidx.lifecycle.SavedStateHandle
                import androidx.lifecycle.viewModelScope
                import com.gucodero.kore.*
                import kotlinx.coroutines.Dispatchers
                import kotlinx.coroutines.cancel
                import kotlinx.coroutines.runBlocking

                sealed interface Intent : UiIntent {
                    sealed interface First : Intent
                    sealed interface Second : Intent
                    data object Shared : First, Second
                }

                data class State(val action: String = "") : UiState

                @KoreModel
                class DiamondViewModel : KoreViewModel<State, Intent, UiEffect>(SavedStateHandle(), { State() }) {
                    @Action(Intent.Second::class) fun second() = setUiState { copy(action = "second") }
                    @Action(Intent.First::class) fun first() = setUiState { copy(action = "first") }
                }

                object Check {
                    fun run(): String = com.gucodero.kore.generated.KoreSpec_diamond.json
                }

                object DispatchCheck {
                    fun run(): String = runBlocking {
                        val previous = KoreDispatchers.provider
                        KoreDispatchers.provider = object : DispatcherProvider {
                            override val main = Dispatchers.Unconfined
                        }
                        try {
                            val viewModel = DiamondViewModel()
                            try {
                                dispatchDiamondViewModelIntent(viewModel, Intent.Shared)
                                viewModel.uiState.action
                            } finally {
                                viewModel.viewModelScope.cancel()
                            }
                        } finally {
                            KoreDispatchers.provider = previous
                        }
                    }
                }
            """.trimIndent()),
            options = mapOf("kore.moduleId" to "diamond"),
        )
        assertEquals(ExitCode.OK, feature.exitCode, feature.messages)
        val intent = modules(feature.run("diamond.Check")).single().objects("viewModels").single().objects("intents").single()
        assertEquals("diamond.Intent.Shared", intent.string("name"))
        val action = intent.getValue("action").jsonObject
        val executed = feature.run("diamond.DispatchCheck")
        assertEquals(executed, action.string("name"))
        val parent = if (executed == "first") "First" else "Second"
        assertEquals("diamond.Intent.$parent", action.string("handles"))
    }

    @Test
    fun givenPartiallySerializableHierarchy_whenCompiled_thenWarnsAndOmitsDecoder() {
        val feature = compile(serializableSource(saveAnnotation = ""), options = mapOf("kore.moduleId" to "serial"))
        assertEquals(ExitCode.OK, feature.exitCode, feature.messages)
        assertContains(feature.messages, "Falta @Serializable en serial.Intent.Save")
        assertFalse(feature.generatedFiles().values.any { "KoreIntentDecoder" in it })
        val vm = modules(feature.run("serial.Check")).single().objects("viewModels").single()
        assertEquals(JsonPrimitive(false), vm.getValue("dispatchable"))
    }

    private fun serializableSource(saveAnnotation: String = "@Serializable") =
        SourceFile.kotlin("SerializableFeature.kt", """
            package serial
            import androidx.lifecycle.SavedStateHandle
            import com.gucodero.kore.*
            import kotlinx.serialization.Serializable
            import kotlinx.serialization.SerialName
            import kotlinx.serialization.Transient

            @Serializable
            sealed interface Intent : UiIntent {
                sealed interface Edit : Intent

                @Serializable
                data object Ping : Edit

                $saveAnnotation
                @SerialName("save-note")
                data class Save(
                    @SerialName("note_title") val title: String,
                    @Transient val cached: String = "",
                    val category: String = "general",
                ) : Edit
            }

            data class State(val handled: List<String> = emptyList()) : UiState

            @KoreModel
            class SerialViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, UiEffect>(handle, { State() }) {
                @Action(Intent.Edit::class)
                fun handle(intent: Intent.Edit) {
                    val result = when (intent) {
                        Intent.Ping -> "ping"
                        is Intent.Save -> intent.title + ":" + intent.category
                    }
                    setUiState { copy(handled = handled + result) }
                }
            }

            object Check {
                fun run(): String = com.gucodero.kore.generated.KoreSpec_serial.json
            }
        """.trimIndent())

    private fun dispatchCheck() = SourceFile.kotlin("DispatchCheck.kt", """
        package serial

        import androidx.lifecycle.SavedStateHandle
        import androidx.lifecycle.viewModelScope
        import com.gucodero.kore.DispatcherProvider
        import com.gucodero.kore.KoreDispatchers
        import com.gucodero.kore.generated.KoreModule_serial
        import kotlinx.coroutines.Dispatchers
        import kotlinx.coroutines.cancel
        import kotlinx.serialization.ExperimentalSerializationApi
        import kotlinx.serialization.json.*
        import org.koin.dsl.koinApplication
        import org.koin.dsl.module

        object DispatchCheck {
            @OptIn(ExperimentalSerializationApi::class)
            fun run(): String {
                val previous = KoreDispatchers.provider
                KoreDispatchers.provider = object : DispatcherProvider {
                    override val main = Dispatchers.Unconfined
                }
                try {
                    val app = koinApplication {
                        modules(module { factory { SavedStateHandle() } }, KoreModule_serial.module)
                    }
                    try {
                        val viewModel = app.koin.get<SerialViewModel>()
                        try {
                            val intents = Json.parseToJsonElement(Check.run()).jsonObject
                                .getValue("modules").jsonArray.single().jsonObject
                                .getValue("viewModels").jsonArray.single().jsonObject
                                .getValue("intents").jsonArray.map { it.jsonObject }
                            val descriptor = Intent.Save.serializer().descriptor
                            val expectedFields = (0 until descriptor.elementsCount).associate {
                                descriptor.getElementName(it) to !descriptor.isElementOptional(it)
                            }
                            for (intent in intents) {
                                val type = intent.getValue("type").jsonPrimitive.content
                                val fields = intent.getValue("fields").jsonArray.associate {
                                    val field = it.jsonObject
                                    field.getValue("name").jsonPrimitive.content to
                                        field.getValue("required").jsonPrimitive.boolean
                                }
                                if (type == descriptor.serialName) check(fields == expectedFields)
                                val payload = buildJsonObject {
                                    fields.filterValues { it }.keys.forEach { put(it, "Nota") }
                                }
                                viewModel.dispatch(type, payload.toString())
                            }
                            return viewModel.uiState.handled.joinToString(",")
                        } finally {
                            viewModel.viewModelScope.cancel()
                        }
                    } finally {
                        app.close()
                    }
                } finally {
                    KoreDispatchers.provider = previous
                }
            }
        }
    """.trimIndent())

    private fun featureSource(pkg: String, model: String = "@KoreModel", description: String = "") =
        SourceFile.kotlin("Feature.kt", """
            package $pkg
            import androidx.lifecycle.SavedStateHandle
            import com.gucodero.kore.*

            data class State(val title: String = "") : UiState {
                val computed get() = title
                val delegated by lazy { title }
                private val hidden = title
            }
            sealed interface Intent : UiIntent {
                sealed interface Edit : Intent
                data class Save(val title: String, val tags: List<String?>) : Edit
            }
            sealed interface Effect : UiEffect { data object Saved : Effect }

            $model
            class NotesViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, Effect>(handle, { State() }) {
                data object Confirm : UiSubstate
                @Action(Intent.Edit::class$description)
                fun save() {}
            }
        """.trimIndent())

    private fun modules(json: String): List<JsonObject> {
        val document = Json.parseToJsonElement(json).jsonObject
        val schema = Json.parseToJsonElement(File(System.getProperty("kore.spec.schema")).readText()).jsonObject
        validate(schema, schema, document, "$")
        return document.objects("modules")
    }

    /** Evalúa el subconjunto de JSON Schema que usa el contrato, y falla si aparece una regla nueva. */
    private fun validate(root: JsonObject, schema: JsonObject, value: JsonElement, path: String) {
        schema.forEach { (keyword, rule) ->
            when (keyword) {
                "\$schema", "\$defs", "title", "description" -> Unit
                "\$ref" -> {
                    val reference = rule.jsonPrimitive.content
                    assertTrue(reference.startsWith("#/\$defs/"), reference)
                    validate(root, root.getValue("\$defs").jsonObject.getValue(reference.substringAfterLast('/')).jsonObject, value, path)
                }
                "const" -> assertEquals(rule, value, path)
                "type" -> when (rule.jsonPrimitive.content) {
                    "object" -> assertTrue(value is JsonObject, path)
                    "array" -> assertTrue(value is JsonArray, path)
                    "string" -> assertTrue(value is JsonPrimitive && value.isString, path)
                    "boolean" -> assertTrue(value is JsonPrimitive && !value.isString && value.booleanOrNull != null, path)
                    else -> error("Tipo de esquema desconocido: $rule")
                }
                "items" -> value.jsonArray.forEachIndexed { index, item -> validate(root, rule.jsonObject, item, "$path[$index]") }
                "required" -> rule.jsonArray.forEach { assertTrue(it.jsonPrimitive.content in value.jsonObject, "$path: falta $it") }
                "properties" -> rule.jsonObject.forEach { (name, property) ->
                    value.jsonObject[name]?.let { validate(root, property.jsonObject, it, "$path.$name") }
                }
                "additionalProperties" -> {
                    assertEquals(JsonPrimitive(false), rule)
                    assertEquals(emptySet(), value.jsonObject.keys - schema.getValue("properties").jsonObject.keys, path)
                }
                else -> error("Regla de esquema desconocida: $keyword")
            }
        }
    }

    private fun JsonObject.objects(key: String) = getValue(key).jsonArray.map { it.jsonObject }

    private fun JsonObject.string(key: String) = getValue(key).jsonPrimitive.content
}
