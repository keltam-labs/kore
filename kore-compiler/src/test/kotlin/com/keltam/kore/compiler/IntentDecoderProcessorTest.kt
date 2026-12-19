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
            options = mapOf(pair = "kore.moduleId" to "serial"),
        ) {
            compilerPluginRegistrars = listOf(element = SerializationComponentRegistrar())
        }
        assertEquals(
            expected = ExitCode.OK,
            actual = feature.exitCode,
            message = feature.messages,
        )
        val vm = modules(json = feature.run(className = "serial.Check")).single().objects(key = "viewModels").single()

        assertEquals(
            expected = JsonPrimitive(value = true),
            actual = vm.getValue(key = "dispatchable"),
        )
        val intents = vm.objects(key = "intents").associateBy { it.string(key = "type") }
        assertEquals(
            expected = setOf("serial.Intent.Ping", "save-note"),
            actual = intents.keys,
        )
        assertEquals(
            expected = emptyList(),
            actual = intents.getValue(key = "serial.Intent.Ping").objects(key = "fields"),
        )
        intents.values.forEach {
            assertEquals(
                expected = "serial.Intent.Edit",
                actual = it.getValue(key = "action").jsonObject.string(key = "handles"),
            )
        }
        assertEquals(
            expected = mapOf("note_title" to JsonPrimitive(value = true), "category" to JsonPrimitive(value = false)),
            actual = intents.getValue(key = "save-note").objects(key = "fields").associate {
                it.string(key = "name") to
                    it.getValue(key = "required")
            },
        )
        assertEquals(
            expected = "ping,Nota:general",
            actual = feature.run(className = "serial.DispatchCheck"),
        )
        val dispatch = feature.generatedFilesByName().getValue(key = "SerialViewModelDispatch.kt")
        assertContains(
            charSequence = dispatch,
            other = "@file:OptIn(KoreInternalApi::class)",
        )
        assertContains(
            charSequence = dispatch,
            other = "serializer<Intent>()",
        )
        assertTrue(
            actual = feature.generatedFiles().values.any { "bindKoreIntents(decodeSerialViewModelIntent," in it },
        )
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
            options = mapOf(pair = "kore.moduleId" to "serial"),
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = feature.exitCode,
            message = feature.messages,
        )
        assertContains(
            charSequence = feature.messages,
            other = "Falta kotlinx-serialization-json",
        )
        assertFalse(actual = feature.generatedFiles().values.any { "KoreIntentDecoder" in it })
        val vm = modules(json = feature.run(className = "serial.Check")).single().objects(key = "viewModels").single()
        assertEquals(
            expected = JsonPrimitive(value = false),
            actual = vm.getValue(key = "dispatchable"),
        )
    }

    @Test
    fun givenJsonWithoutSerializationPlugin_whenKoinCreatesViewModel_thenOnlySerializedDispatchFails() {
        val feature = compile(
            serializableSource(),
            SourceFile.kotlin(
                name = "MissingPluginCheck.kt",
                contents = """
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
            options = mapOf(pair = "kore.moduleId" to "serial"),
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = feature.exitCode,
            message = feature.messages,
        )
        assertEquals(
            expected = "ping",
            actual = feature.run(className = "serial.MissingPluginCheck"),
        )
    }

    @Test
    fun givenViewModelWithExecUiIntentOverride_whenCompiled_thenTheOverrideIsRejected() {
        val feature =
            compile(
                SourceFile.kotlin(
                    name = "Override.kt",
                    contents = """
            import androidx.lifecycle.SavedStateHandle
            import com.keltam.kore.*

            object State : UiState

            class OverrideViewModel : KoreViewModel<State, UiIntent, UiEffect>(SavedStateHandle(), { State }) {
                override fun execUiIntent(intent: UiIntent) = Unit
            }
                    """.trimIndent(),
                ),
            )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = feature.exitCode,
            message = feature.messages,
        )
        assertContains(
            charSequence = feature.messages,
            other = "cannot be overridden",
        )
    }

    @Test
    fun givenIntentWithTwoSealedParents_whenSpecIsGenerated_thenItListsTheActionThatRuns() {
        val feature = compile(
            SourceFile.kotlin(
                name = "Diamond.kt",
                contents = """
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
            options = mapOf(pair = "kore.moduleId" to "diamond"),
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = feature.exitCode,
            message = feature.messages,
        )
        val intent = modules(
            json = feature.run(className = "diamond.Check"),
        ).single().objects(key = "viewModels").single().objects(key = "intents").single()
        assertEquals(
            expected = "diamond.Intent.Shared",
            actual = intent.string(key = "name"),
        )
        val action = intent.getValue(key = "action").jsonObject
        val executed = feature.run(className = "diamond.DispatchCheck")
        assertEquals(
            expected = executed,
            actual = action.string(key = "name"),
        )
        val parent = if (executed == "first") "First" else "Second"
        assertEquals(
            expected = "diamond.Intent.$parent",
            actual = action.string(key = "handles"),
        )
    }

    @Test
    fun givenPartiallySerializableHierarchy_whenCompiled_thenWarnsAndOmitsDecoder() {
        val feature = compile(
            serializableSource(saveAnnotation = ""),
            options = mapOf(pair = "kore.moduleId" to "serial"),
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = feature.exitCode,
            message = feature.messages,
        )
        assertContains(
            charSequence = feature.messages,
            other = "Falta @Serializable en serial.Intent.Save",
        )
        assertFalse(actual = feature.generatedFiles().values.any { "KoreIntentDecoder" in it })
        val vm = modules(json = feature.run(className = "serial.Check")).single().objects(key = "viewModels").single()
        assertEquals(
            expected = JsonPrimitive(value = false),
            actual = vm.getValue(key = "dispatchable"),
        )
    }
}
