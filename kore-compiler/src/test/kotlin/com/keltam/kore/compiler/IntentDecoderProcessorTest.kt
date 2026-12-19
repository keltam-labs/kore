package com.keltam.kore.compiler

import com.tschuchort.compiletesting.KotlinCompilation.ExitCode
import com.tschuchort.compiletesting.SourceFile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlinx.serialization.compiler.extensions.SerializationComponentRegistrar
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCompilerApi::class)
class IntentDecoderProcessorTest {
    @Test
    fun givenUnannotatedIntermediateSealedIntent_whenDispatchedFromSpec_thenEveryLeafReachesItsAction() {
        val feature = compile(
            serializableSource(),
            dispatchCheck(),
            options = mapOf("kore.moduleId" to "serial"),
        ) {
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
        val jsonJar = File(
            Json::class.java.protectionDomain.codeSource.location
                .toURI(),
        ).canonicalFile
        val classpath = System
            .getProperty("java.class.path")
            .split(File.pathSeparator)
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
            SourceFile.kotlin(
                "MissingPluginCheck.kt",
                """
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
                """.trimIndent(),
            ),
            options = mapOf("kore.moduleId" to "serial"),
        )
        assertEquals(ExitCode.OK, feature.exitCode, feature.messages)
        assertEquals("ping", feature.run("serial.MissingPluginCheck"))
    }

    @Test
    fun givenViewModelWithExecUiIntentOverride_whenCompiled_thenTheOverrideIsRejected() {
        val feature =
            compile(
                SourceFile.kotlin(
                    "Override.kt",
                    """
            import androidx.lifecycle.SavedStateHandle
            import com.keltam.kore.*

            object State : UiState

            class OverrideViewModel : KoreViewModel<State, UiIntent, UiEffect>(SavedStateHandle(), { State }) {
                override fun execUiIntent(intent: UiIntent) = Unit
            }
                    """.trimIndent(),
                ),
            )
        assertEquals(ExitCode.COMPILATION_ERROR, feature.exitCode, feature.messages)
        assertContains(feature.messages, "cannot be overridden")
    }

    @Test
    fun givenIntentWithTwoSealedParents_whenSpecIsGenerated_thenItListsTheActionThatRuns() {
        val feature = compile(
            SourceFile.kotlin(
                "Diamond.kt",
                """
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
                """.trimIndent(),
            ),
            options = mapOf("kore.moduleId" to "diamond"),
        )
        assertEquals(ExitCode.OK, feature.exitCode, feature.messages)
        val intent = modules(
            feature.run("diamond.Check"),
        ).single().objects("viewModels").single().objects("intents").single()
        assertEquals("diamond.Intent.Shared", intent.string("name"))
        val action = intent.getValue("action").jsonObject
        val executed = feature.run("diamond.DispatchCheck")
        assertEquals(executed, action.string("name"))
        val parent = if (executed == "first") "First" else "Second"
        assertEquals("diamond.Intent.$parent", action.string("handles"))
    }

    @Test
    fun givenPartiallySerializableHierarchy_whenCompiled_thenWarnsAndOmitsDecoder() {
        val feature = compile(
            serializableSource(saveAnnotation = ""),
            options = mapOf("kore.moduleId" to "serial"),
        )
        assertEquals(ExitCode.OK, feature.exitCode, feature.messages)
        assertContains(feature.messages, "Falta @Serializable en serial.Intent.Save")
        assertFalse(feature.generatedFiles().values.any { "KoreIntentDecoder" in it })
        val vm = modules(feature.run("serial.Check")).single().objects("viewModels").single()
        assertEquals(JsonPrimitive(false), vm.getValue("dispatchable"))
    }
}
