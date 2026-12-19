package com.keltam.kore.compiler

import com.keltam.kore.UseCase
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
                description = ", description = \"Guarda la nota\"",
            ),
            SourceFile.kotlin("Layers.kt", """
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
            """.trimIndent()),
            options = mapOf("kore.moduleId" to "notes"),
        )
        assertEquals(ExitCode.OK, feature.exitCode, feature.messages)
        val module = modules(feature.run("notes.Check")).single()
        val vm = module.objects("viewModels").single()
        assertEquals("notes.NotesViewModel", vm.string("name"))
        assertEquals(JsonPrimitive(false), vm.getValue("dispatchable"))
        assertFalse(feature.generatedFiles().values.any { "KoreIntentDecoder" in it })
        assertEquals("", vm.string("description"))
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
        assertEquals("com.keltam.kore.networking.NetworkOutput<kotlin.collections.List<kotlin.String>>", endpoint.string("result"))
    }

    @Test
    fun givenLongLocalSpec_whenCompiled_thenReadsItsEntireDescription() {
        val description = "Nota de prueba ".repeat(600)
        val feature = compile(
            featureSource("notes", description = ", description = \"$description\""),
            SourceFile.kotlin("Check.kt", """
                package notes
                object Check {
                    fun run(): String = com.keltam.kore.generated.KoreSpec_notes.json
                }
            """.trimIndent()),
            options = mapOf("kore.moduleId" to "notes"),
        )

        assertEquals(ExitCode.OK, feature.exitCode, feature.messages)
        val intent = modules(feature.run("notes.Check")).single()
            .objects("viewModels").single().objects("intents").single()
        assertEquals(description, intent.getValue("action").jsonObject.string("description"))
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
                import com.keltam.kore.UseCase

                @UseCase class CountUC { operator fun invoke(): Int = 1 }

                object Check {
                    fun run(): String = com.keltam.kore.generated.KoreSpec_domain.json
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
        val dispatch = feature.generatedFilesByName().getValue("SerialViewModelDispatch.kt")
        assertContains(dispatch, "@file:OptIn(KoreInternalApi::class)")
        assertContains(dispatch, "serializer<Intent>()")
        assertTrue(feature.generatedFiles().values.any { "bindKoreIntents(decodeSerialViewModelIntent," in it })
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
                import com.keltam.kore.*
                import com.keltam.kore.generated.KoreModule_serial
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
            import com.keltam.kore.*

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
                import com.keltam.kore.*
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
                    fun run(): String = com.keltam.kore.generated.KoreSpec_diamond.json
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
            import com.keltam.kore.*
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
                fun run(): String = com.keltam.kore.generated.KoreSpec_serial.json
            }
        """.trimIndent())

    private fun dispatchCheck() = SourceFile.kotlin("DispatchCheck.kt", """
        package serial

        import androidx.lifecycle.SavedStateHandle
        import androidx.lifecycle.viewModelScope
        import com.keltam.kore.DispatcherProvider
        import com.keltam.kore.KoreDispatchers
        import com.keltam.kore.generated.KoreModule_serial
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

    @Test
    fun givenConstrainedPayload_whenCompiledAndDispatched_thenSchemaAndValidationAgree() {
        val feature = compile(constrainedSource(), constraintDispatchCheck(), options = mapOf("kore.moduleId" to "limits")) {
            compilerPluginRegistrars = listOf(SerializationComponentRegistrar())
        }
        assertEquals(ExitCode.OK, feature.exitCode, feature.messages)
        val vm = modules(feature.run("limits.Check")).single().objects("viewModels").single()
        assertEquals("Acciones recibidas", vm.getValue("uiState").jsonObject.objects("fields").single().string("description"))
        val intent = vm.objects("intents").single()
        assertEquals("Guarda el formulario", intent.string("description"))
        val schema = intent.getValue("inputSchema").jsonObject
        assertEquals("https://json-schema.org/draft/2020-12/schema", schema.string("\$schema"))
        assertEquals(JsonPrimitive(false), schema.getValue("additionalProperties"))
        assertEquals(listOf("id", "rating", "title", "labels", "parts", "lookup", "mode", "enabled", "odd"),
            schema.getValue("required").jsonArray.map { it.jsonPrimitive.content })
        val properties = schema.getValue("properties").jsonObject
        assertFalse("ignored" in properties)
        assertFalse("legacyTitle" in properties)
        fun property(name: String) = properties.getValue(name).jsonObject
        assertEquals(JsonPrimitive(9_007_199_254_740_993L), property("id").getValue("minimum"))
        assertEquals(JsonPrimitive(9_007_199_254_740_994L), property("id").getValue("maximum"))
        assertEquals(JsonPrimitive(-1.5), property("rating").getValue("minimum"))
        assertEquals(JsonPrimitive(2.5), property("rating").getValue("maximum"))
        assertEquals("Título visible", property("title").string("description"))
        assertEquals(JsonPrimitive(1), property("title").getValue("minLength"))
        assertEquals(JsonPrimitive(3), property("title").getValue("maxLength"))
        assertEquals("X", property("title").objects("allOf").first().string("pattern"))
        assertEquals(JsonPrimitive(1), property("labels").getValue("minItems"))
        assertEquals(JsonPrimitive(2), property("labels").getValue("maxItems"))
        assertEquals("string", property("labels").getValue("items").jsonObject.string("type"))
        assertEquals(listOf("number", "null"), property("ratio").getValue("type").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(listOf("quick", "SLOW"), property("mode").getValue("enum").jsonArray.map { it.jsonPrimitive.content })
        assertEquals("boolean", property("enabled").string("type"))
        assertContains(property("odd").string("description"), "limits.Odd")
        assertFalse("type" in property("odd"))
        val itemTypes = property("parts").getValue("items").jsonObject.objects("anyOf")
        assertEquals("#/\$defs/limits.Part", itemTypes.first().string("\$ref"))
        assertEquals("null", itemTypes.last().string("type"))
        assertEquals("#/\$defs/limits.Part", property("lookup").getValue("additionalProperties").jsonObject.string("\$ref"))
        val part = schema.getValue("\$defs").jsonObject.getValue("limits.Part").jsonObject
        assertEquals("Parte del formulario", part.string("description"))
        assertEquals(JsonPrimitive(3), part.getValue("properties").jsonObject
            .getValue("part~/name").jsonObject.getValue("minLength"))
        val variants = property("details").objects("oneOf")
        assertEquals(3, variants.size)
        val textVariant = variants.single {
            it["prefixItems"]?.jsonArray?.first()?.jsonObject?.get("const") == JsonPrimitive("text")
        }
        assertEquals("array", textVariant.string("type"))
        assertEquals(JsonPrimitive(2), textVariant.getValue("minItems"))
        assertEquals(JsonPrimitive(2), textVariant.getValue("maxItems"))
        assertEquals("#/\$defs/limits.Details.Text", textVariant.objects("prefixItems")[1].string("\$ref"))
        val emptyVariant = variants.single {
            it["prefixItems"]?.jsonArray?.first()?.jsonObject?.get("const") == JsonPrimitive("limits.Details.Options.Empty")
        }
        assertEquals("#/\$defs/limits.Details.Options.Empty", emptyVariant.objects("prefixItems")[1].string("\$ref"))
        assertEquals("null", variants.last().string("type"))
        val textFields = schema.getValue("\$defs").jsonObject.getValue("limits.Details.Text").jsonObject
            .getValue("properties").jsonObject
        val whitespace = Regex(textFields.getValue("space").jsonObject.string("pattern"))
        val notBlank = Regex(property("title").objects("allOf").last().string("pattern"))
        for (char in Char.MIN_VALUE..Char.MAX_VALUE) {
            assertEquals(char.isWhitespace(), whitespace.containsMatchIn(char.toString()))
            assertEquals(!char.isWhitespace(), notBlank.containsMatchIn(char.toString()))
        }
        assertFalse("oneOf" in property("extension"))
        assertContains(feature.messages, "[Kore] El polimorfismo abierto de limits.Extension no valida las restricciones")
        val generated = feature.generatedFilesByName().getValue("FormViewModelDispatch.kt")
        assertEquals(1, Regex("""= Regex\("X"\)""").findAll(generated).count())
        assertEquals("ok", feature.run("limits.DispatchCheck"))
    }

    @Test
    fun givenInvalidConstraints_whenCompiled_thenKspReportsEachInvalidAnnotation() {
        val feature = compile(constrainedSource(invalid = true), options = mapOf("kore.moduleId" to "limits"))
        assertEquals(ExitCode.COMPILATION_ERROR, feature.exitCode, feature.messages)
        listOf(
            "[Kore] id: @Length requiere un String",
            "[Kore] id: @Min debe ser menor o igual que @Max",
            "[Kore] rating: @DecimalMax requiere un límite finito",
            "[Kore] title: @Pattern contiene una regex inválida",
            "[Kore] labels: @Size requiere límites no negativos",
            "[Kore] name: @Pattern contiene una regex inválida",
        ).forEach { assertContains(feature.messages, it) }
    }

    @Test
    fun givenRiskyPatterns_whenCompiled_thenKspRejectsEachPattern() {
        val result = compile(patternSource("""
            @Length(max = 100) @Pattern("(a+)+") val nested: String,
            @Length(max = 100) @Pattern("(\\w*)*") val escapedClass: String,
            @Length(max = 100) @Pattern("(a|aa)+") val overlapping: String,
            @Length(max = 100) @Pattern("(?:(a{2})){2,}") val nestedBounded: String,
            @Length(max = 100) @Pattern("((ab|ab.)c)+") val nestedAlternatives: String,
            @Length(max = 100) @Pattern("([ab]|a)+") val ambiguousClass: String,
        """.trimIndent()))
        assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        listOf("nested", "escapedClass", "overlapping", "nestedBounded", "nestedAlternatives", "ambiguousClass")
            .forEach {
                assertContains(result.messages, "[Kore] $it: @Pattern contiene una regex con riesgo de backtracking catastrófico")
            }
    }

    @Test
    fun givenPortablePatternsWithoutRiskyGroups_whenCompiled_thenKspAcceptsThem() {
        val result = compile(patternSource("""
            @Length(max = 100) @Pattern("^\\d+(\\.\\d{1,2})?$") val decimal: String,
            @Length(max = 100) @Pattern("(\\d{3}-)?\\d{4}") val phone: String,
            @Length(max = 100) @Pattern("(a+){0,1}") val optional: String,
            @Length(max = 100) @Pattern("(a+){2}") val fixed: String,
            @Length(max = 100) @Pattern("(a|aa){2,4}") val bounded: String,
            @Length(max = 100) @Pattern("(?:ab|ac)+") val disjoint: String,
            @Length(max = 100) @Pattern("(a+|b+)") val unquantified: String,
            @Length(max = 100) @Pattern("([+*?()|]|x)") val literalClass: String,
            @Length(max = 100) @Pattern("([+*?()|]){2}") val repeatedClass: String,
            @Length(max = 100) @Pattern("(a\\+)+?") val escapedQuantifier: String,
        """.trimIndent()))
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
    }

    @Test
    fun givenPatternWithoutMaximumLength_whenCompiled_thenKspRequiresMaximum() {
        val result = compile(patternSource("""
            @Pattern("a+") val missing: String,
            @Length(min = 1) @Pattern("a+") val unbounded: String,
        """.trimIndent()))
        assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        listOf("missing", "unbounded").forEach {
            assertContains(result.messages, "[Kore] $it: @Pattern requiere @Length(max = …)")
        }
    }

    @Test
    fun givenUnresolvedConstrainedType_whenCompiled_thenKspReportsTheField() {
        val result = compile(patternSource("@Length(max = 3) val unresolved: Missing"))
        assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        assertContains(result.messages, "[Kore] unresolved: no se puede resolver el tipo del campo con restricciones")
    }

    private fun patternSource(fields: String) = SourceFile.kotlin("Patterns.kt", """
        package limits

        import com.keltam.kore.Length
        import com.keltam.kore.Pattern

        class Patterns(
            $fields
        )
    """.trimIndent())

    private fun constrainedSource(invalid: Boolean = false) = SourceFile.kotlin("Limits.kt", """
        package limits

        import androidx.lifecycle.SavedStateHandle
        import com.keltam.kore.*
        import kotlinx.serialization.*
        import kotlinx.serialization.json.JsonNames

        @Serializable
        enum class Mode { @SerialName("quick") FAST, SLOW }

        @Serializable
        @JvmInline
        value class Odd(val value: Int)

        @Serializable
        @Description("Parte del formulario")
        data class Part(
            @SerialName("part~/name") @Length(min = 3, max = 3) ${if (invalid) """@Pattern("(?i)bad")""" else ""}
            private val name: String = "abc",
            val child: Part? = null,
        )

        @Serializable
        sealed interface Details {
            @Serializable
            @SerialName("text")
            data class Text(
                @Length(max = 3) @Pattern("X") val value: String,
                @Length(max = 1) @Pattern("\\s") val space: String = " ",
            ) : Details

            @Serializable
            sealed interface Options : Details {
                @Serializable
                data object Empty : Options
            }
        }

        interface Extension
        class VisibleExtension(@Min(1) val count: Int) : Extension

        @Serializable
        sealed interface Intent : UiIntent {
            @Serializable
            @SerialName("save")
            @Description("Guarda el formulario")
            @OptIn(ExperimentalSerializationApi::class)
            data class Save(
                ${if (invalid) "@Length @Min(2) @Max(1)" else "@Min(9007199254740993L) @Max(9007199254740994L)"}
                val id: Long,
                @DecimalMin(-1.5) @DecimalMax(${if (invalid) "Double.POSITIVE_INFINITY" else "2.5"}) val rating: Double,
                @JsonNames("legacyTitle") @Description("Título visible") @NotBlank @Length(max = 3) @Pattern("${if (invalid) "[" else "X"}")
                val title: String,
                @Size(min = ${if (invalid) -1 else 1}, max = 2) val labels: Set<String>,
                @Size(max = 1) val parts: List<Part?>,
                val lookup: Map<String, Part>,
                val mode: Mode,
                val enabled: Boolean,
                val odd: Odd,
                @DecimalMax(1.0) val ratio: Float? = null,
                @EncodeDefault(EncodeDefault.Mode.NEVER)
                @Length(max = 20) @Pattern("^[A-Z]\\d+$") val code: String = "inválido",
                @Transient val ignored: String = "",
                val details: Details? = null,
                @Polymorphic val extension: Extension? = null,
            ) : Intent
        }

        data class State(@Description("Acciones recibidas") val handled: Int = 0) : UiState
        sealed interface Effect : UiEffect

        @KoreModel
        class FormViewModel(handle: SavedStateHandle) : KoreViewModel<State, Intent, Effect>(handle, { State() }) {
            @Action(Intent.Save::class)
            fun save() = setUiState { copy(handled = handled + 1) }
        }

        object Check {
            fun run(): String = com.keltam.kore.generated.KoreSpec_limits.json
        }
    """.trimIndent())

    private fun constraintDispatchCheck() = SourceFile.kotlin("DispatchCheck.kt", """
        package limits

        import androidx.lifecycle.SavedStateHandle
        import androidx.lifecycle.viewModelScope
        import com.keltam.kore.*
        import kotlinx.coroutines.Dispatchers
        import kotlinx.coroutines.cancel
        import org.koin.dsl.koinApplication
        import org.koin.dsl.module

        object DispatchCheck {
            fun run(): String {
                val previous = KoreDispatchers.provider
                KoreDispatchers.provider = object : DispatcherProvider {
                    override val main = Dispatchers.Unconfined
                }
                val errors = mutableListOf<Throwable>()
                UncaughtIntentErrors.install { errors += it }
                val app = koinApplication {
                    modules(module { factory { SavedStateHandle() } }, com.keltam.kore.generated.KoreModule_limits.module)
                }
                try {
                    val vm = app.koin.get<FormViewModel>()
                    try {
                        fun dispatch(
                            id: Long = 9007199254740993L, rating: Double = -1.5, title: String = "aX",
                            labels: String = "[\"a\"]", parts: String = "[{}]", lookup: String = "{}",
                            ratio: String = "null", code: String? = null, details: String = "null",
                            titleKey: String = "title",
                        ) {
                            vm.dispatch("save", "{\"id\":" + id + ",\"rating\":" + rating +
                                ",\"" + titleKey + "\":\"" + title + "\",\"labels\":" + labels + ",\"parts\":" + parts +
                                ",\"lookup\":" + lookup + ",\"mode\":\"quick\",\"enabled\":true,\"odd\":0" +
                                ",\"ratio\":" + ratio + ",\"details\":" + details + (code?.let { ",\"code\":\"" + it + "\"" } ?: "") + "}")
                        }

                        fun reject(vararg expected: Pair<String, String>) {
                            val error = errors.removeAt(0) as KoreIntentValidationException
                            check(error.type == "save")
                            check(error.violations.map { it.field to it.rule }.toSet() == expected.toSet()) {
                                error.violations.toString()
                            }
                            check(error.violations.all { it.message.startsWith("Debe") })
                            check(vm.uiState.handled == 2)
                        }

                        dispatch(title = "X", details = "[\"text\",{\"value\":\"X\",\"space\":\"\\u001c\"}]")
                        dispatch(9007199254740994L, 2.5, "🙂aX", "[\"a\",\"b\"]", ratio = "1.0",
                            details = "[\"limits.Details.Options.Empty\",{}]")
                        check(vm.uiState.handled == 2)
                        dispatch(9007199254740992L, -1.6, "", "[]")
                        reject("/id" to "minimum", "/rating" to "minimum", "/title" to "minLength",
                            "/title" to "notBlank", "/labels" to "minItems")
                        dispatch(9007199254740995L, 2.6, "abcd", "[\"a\",\"b\",\"c\"]", "[{},null]")
                        reject("/id" to "maximum", "/rating" to "maximum", "/title" to "maxLength",
                            "/labels" to "maxItems", "/parts" to "maxItems")
                        dispatch(title = "\\u001c\u00a0", parts = "[{\"child\":{\"part~/name\":\"a\"}}]",
                            lookup = "{\"~k/\":{\"part~/name\":\"abcd\"}}")
                        reject("/title" to "notBlank", "/parts/0/child/part~0~1name" to "minLength",
                            "/lookup/~0k~1/part~0~1name" to "maxLength")

                        dispatch(code = "inválido")
                        reject("/code" to "pattern")
                        dispatch(labels = "[\"a\",\"a\",\"a\"]")
                        reject("/labels" to "maxItems")

                        dispatch(ratio = "1.25", code = "A0\\n")
                        reject("/ratio" to "maximum", "/code" to "pattern")

                        dispatch(details = "[\"text\",{\"value\":\"a\",\"space\":\"\\u0085\"}]")
                        reject("/details/1/value" to "pattern", "/details/1/space" to "pattern")
                        dispatch(title = "", titleKey = "legacyTitle")
                        check(errors.removeAt(0) is KoreIntentDecodingException)
                        check(vm.uiState.handled == 2)

                        with(vm) { Intent.Save(0, 0.0, "", emptySet(), emptyList(), emptyMap(), Mode.FAST, true, Odd(0)).exec() }
                        check(vm.uiState.handled == 3)
                        check(errors.isEmpty())
                        return "ok"
                    } finally {
                        vm.viewModelScope.cancel()
                    }
                } finally {
                    app.close()
                    UncaughtIntentErrors.uninstall()
                    KoreDispatchers.provider = previous
                }
            }
        }
    """.trimIndent())

    @Test
    fun `exporta los contratos de navegación en el spec v2`() {
        val result = compile(SourceFile.kotlin("Navigation.kt", """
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
        """.trimIndent()), options = mapOf("kore.moduleId" to "nav"))

        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        val json = result.run("nav.Check")
        assertEquals(JsonPrimitive(3), Json.parseToJsonElement(json).jsonObject.getValue("schemaVersion"))
        val intents = modules(json).single().objects("viewModels").single().objects("intents")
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

    private fun featureSource(pkg: String, description: String = "") =
        SourceFile.kotlin("Feature.kt", """
            package $pkg
            import androidx.lifecycle.SavedStateHandle
            import com.keltam.kore.*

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

            @KoreModel
            class NotesViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, Effect>(handle, { State() }) {
                data object Confirm : UiSubstate
                @Action(Intent.Edit::class$description)
                fun save() {}
            }
        """.trimIndent())

    internal fun modules(json: String): List<JsonObject> {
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
                "enum" -> assertTrue(value in rule.jsonArray, path)
                "type" -> when (rule.jsonPrimitive.content) {
                    "object" -> assertTrue(value is JsonObject, path)
                    "array" -> assertTrue(value is JsonArray, path)
                    "string" -> assertTrue(value is JsonPrimitive && value.isString, path)
                    "boolean" -> assertTrue(value is JsonPrimitive && !value.isString && value.booleanOrNull != null, path)
                    else -> error("Tipo de esquema desconocido: $rule")
                }
                "uniqueItems" -> {
                    assertEquals(JsonPrimitive(true), rule)
                    assertEquals(value.jsonArray.distinct().size, value.jsonArray.size, path)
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
