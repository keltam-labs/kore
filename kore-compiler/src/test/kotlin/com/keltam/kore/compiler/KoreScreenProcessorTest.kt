package com.keltam.kore.compiler

import androidx.compose.compiler.plugins.kotlin.ComposePluginRegistrar
import androidx.compose.runtime.Composable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.KoreModuleHint
import com.keltam.kore.KoreViewModel
import com.squareup.kotlinpoet.CodeBlock
import com.tschuchort.compiletesting.JvmCompilationResult
import com.tschuchort.compiletesting.KotlinCompilation.ExitCode
import com.tschuchort.compiletesting.SourceFile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlinx.serialization.compiler.extensions.SerializationComponentRegistrar
import org.koin.core.module.Module
import org.koin.viewmodel.factory.KoinViewModelFactory
import java.io.File
import java.net.URLClassLoader
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalCompilerApi::class, KoreInternalApi::class)
class KoreScreenProcessorTest {
    @Test
    fun givenContextComposables_whenResolvingNavigation_thenRejectsScreenAndShell() {
        val result =
            module(
                id = "screens",
                source = source(
                    pkg = "demo",
                    extra = """
            object Frame : KoreShellKey
            context(label: String)
            @KoreShell(Frame::class) @Composable fun frame(content: @Composable () -> Unit) { content() }
            context(label: String)
            @KoreScreen(Route::class, deepLink = KoreScreen.NO_LINK) @Composable fun HomeScreen() {}
        """,
                ),
            )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "[Kore] @KoreScreen does not support context parameters",
        )
        assertContains(
            charSequence = result.messages,
            other = "[Kore] @KoreShell does not support context parameters",
        )
    }

    @Test
    fun givenScreens_whenCompiledWithDriver_thenRegistersDriverAndEncoderAndKeepsExclusions() {
        val fixture =
            source(
                pkg = "demo",
                extra = """
            @Serializable data class VisibleState(val count: Int = 0) : UiState
            @Serializable sealed interface VisibleIntent : UiIntent {
                @Serializable data object PrivateAction : VisibleIntent
            }
            @Serializable sealed interface VisibleEffect : UiEffect {
                @Serializable data class Saved(val id: Int = 1) : VisibleEffect
                @Serializable data object Done : VisibleEffect
            }
            sealed interface EmptyEffect : UiEffect
            @KoreModel class EmptyViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, EmptyEffect>(handle, { State })
            @Serializable data class SingleEffect(val type: String) : UiEffect
            @KoreModel class SingleViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, SingleEffect>(handle, { State })
            @Serializable sealed interface PartialEffect : UiEffect {
                @Serializable data object Ready : PartialEffect
                data object Missing : PartialEffect
            }
            @KoreModel class PartialViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, PartialEffect>(handle, { State })
            @KoreModel class SilentViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, Nothing>(handle, { State })
            data class PlainEffect(val id: Int) : UiEffect
            @KoreModel class PlainViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, PlainEffect>(handle, { State })
            @KoreModel class VisibleViewModel(handle: SavedStateHandle) :
                KoreViewModel<VisibleState, VisibleIntent, VisibleEffect>(handle, { VisibleState() }) {
                @Action(VisibleIntent.PrivateAction::class, driver = false)
                fun hiddenAction() {}
            }
            @KoreScreen(Route::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun VisibleScreen() {}
            @Serializable object StatelessRoute
            @KoreScreen(StatelessRoute::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun HomeScreen() {}
            @Serializable object PrivateRoute
            @KoreScreen(PrivateRoute::class, deepLink = KoreScreen.NO_LINK, driver = false)
            @Composable fun PrivateScreen() {}
            @KoreModel class PrivateViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, UiEffect>(handle, { State })
        """,
            )

        fun compileFixture(classpath: List<File> = emptyList()) = compile(
            fixture,
            classpath = classpath,
            options = mapOf("kore.moduleId" to "driverfixture", "kore.app" to "true", "kore.package" to "demo"),
        ) { compilerPluginRegistrars = listOf(SerializationComponentRegistrar(), ComposePluginRegistrar()) }

        val without = compileFixture()
        val with = compileFixture(classpath = listOf(element = File(System.getProperty("kore.driver.fixture"))))
        val warning = "[Kore] The screen's UiState is missing @Serializable. The driver only publishes its shape."
        assertEquals(
            expected = ExitCode.OK,
            actual = without.exitCode,
            message = without.messages,
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = with.exitCode,
            message = with.messages,
        )
        assertFalse(actual = without.messages.contains(other = warning))
        assertEquals(
            expected = 1,
            actual = with.messages.lineSequence().count { warning in it },
            message = with.messages,
        )
        val effectWarning = "[Kore] The UiEffect is missing @Serializable. The driver only publishes its type."
        assertFalse(actual = "The driver only publishes its type" in without.messages)
        assertEquals(
            expected = 2,
            actual = with.messages.lineSequence().count { effectWarning in it },
            message = with.messages,
        )
        assertFalse(actual = "[Kore] UiEffect type " in with.messages)
        val baseline = without.generatedFilesByName()
        val changed = with.generatedFilesByName().filter { (name, code) -> baseline[name] != code }
        val module = "KoreModule_driverfixture.kt"
        assertEquals(
            expected = setOf(module, "KoreModules.kt"),
            actual = changed.keys,
        )
        assertFalse(actual = "bindDriverEffect" in baseline.getValue(key = module))
        val code = changed.getValue(key = module)
        assertEquals(
            expected = 2,
            actual = Regex(pattern = "bindDriverEffect").findAll(input = code).count(),
        )
        for (variant in listOf("Saved", "Done")) {
            assertContains(
                charSequence = code,
                other = "is VisibleEffect.$variant -> stateJson.encodeToString(effect)",
            )
        }
        assertFalse(actual = "KoreNavigation" in baseline.getValue(key = module))
        assertContains(
            charSequence = changed.getValue(key = module),
            other = "single { KoreNavigation() }",
        )
        assertFalse(actual = baseline.values.any { "KoreDriver" in it || "bindDriverState" in it })
        assertContains(
            charSequence = changed.getValue(key = module),
            other = "val stateJson = Json { encodeDefaults = true }; " +
                "it.bindDriverState { state -> stateJson.encodeToString(state) }",
        )
        assertContains(
            charSequence = changed.getValue(key = module),
            other = "single { KoreDriver(get(), koreSpec, getOrNull<KoreDriverPolicy>()) }",
        )
        assertContains(
            charSequence = changed.getValue(key = "KoreModules.kt"),
            other = "KoreModule_driverfixture.module",
        )
        val spec = with.generatedFilesByName().getValue(key = "KoreSpec_driverfixture.kt")
        assertEquals(
            expected = 2,
            actual = Regex(pattern = """driver[^a-zA-Z]+false""").findAll(input = spec).count(),
        )
    }

    @Test
    fun givenClosedEffects_whenCompilingWithDriver_thenBindsConcreteSerializers() {
        val result = module(
            id = "closed",
            classpath = listOf(element = File(System.getProperty("kore.driver.fixture"))),
            source = source(
                pkg = "closed",
                extra = """
            @Serializable class FinalEffect(val id: Int) : UiEffect
            @Serializable data object Finished : UiEffect
            @Serializable object Reset : UiEffect
            @Serializable sealed interface Event : UiEffect {
                @Serializable sealed interface Change : Event {
                    @Serializable data class Added(val id: Int) : Change
                    @Serializable data class Removed(val id: Int) : Change
                }
            }
            internal class Container {
                @Serializable internal data object Ready : Event
            }
            @KoreModel class FinalViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, FinalEffect>(handle, { State })
            @KoreModel class FinishedViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, Finished>(handle, { State })
            @KoreModel class ResetViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, Reset>(handle, { State })
            @KoreModel class EventViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, Event>(handle, { State })
        """,
            ),
        )
        assertFalse(actual = "The driver only publishes its type" in result.messages)
        val code = result.generatedFilesByName().getValue(key = "KoreModule_closed.kt")
        assertEquals(
            expected = 4,
            actual = Regex(pattern = "bindDriverEffect").findAll(input = code).count(),
        )
        for (leaf in listOf("Event.Change.Added", "Event.Change.Removed", "Container.Ready")) {
            assertContains(
                charSequence = code,
                other = "is $leaf -> stateJson.encodeToString(effect)",
            )
        }
    }

    @Test
    fun givenUnsupportedEffects_whenCompilingWithDriver_thenWarnsAndOmitsEntireEncoders() {
        val effects = listOf(
            "Generic",
            "Box<Int>",
            "FilePrivate",
            "NestedPrivate",
            "HiddenContainer",
            "OpenRoot",
            "AbstractRoot",
            "OpenBranch",
            "AbstractBranch",
        )
        val models = effects
            .mapIndexed { index, effect ->
                """
            @KoreModel class Model${index}ViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, $effect>(handle, { State })
            """
            }.joinToString(separator = "\n")
        val result = module(
            id = "unsupported",
            classpath = listOf(element = File(System.getProperty("kore.driver.fixture"))),
            source = source(
                pkg = "unsupported",
                extra = """
            @Serializable sealed interface Generic : UiEffect {
                @Serializable data class Saved<T>(val value: T) : Generic
                @Serializable data object Done : Generic
            }
            @Serializable data class Box<T>(val value: T) : UiEffect
            @Serializable sealed interface FilePrivate : UiEffect
            @Serializable private data object Hidden : FilePrivate
            @Serializable sealed interface NestedPrivate : UiEffect {
                @Serializable private data object Secret : NestedPrivate
            }
            @Serializable sealed interface HiddenContainer : UiEffect
            private class Container {
                @Serializable data object Wrapped : HiddenContainer
            }
            @Serializable open class OpenRoot : UiEffect
            @Serializable class Extended(val extra: Int) : OpenRoot()
            @Serializable abstract class AbstractRoot : UiEffect
            @Serializable sealed interface OpenBranch : UiEffect
            @Serializable open class OpenLeaf : OpenBranch
            @Serializable sealed interface AbstractBranch : UiEffect
            @Serializable abstract class AbstractLeaf : AbstractBranch
            $models
        """,
            ),
        )
        val code = result.generatedFilesByName().getValue(key = "KoreModule_unsupported.kt")
        assertFalse(actual = "bindDriverEffect" in code)
        val warnings = result.messages
            .lineSequence()
            .filter { "The driver only publishes its type" in it }
            .toList()
        assertEquals(
            expected = effects.size,
            actual = warnings.size,
            message = result.messages,
        )

        fun checkReason(
            type: String,
            reason: String,
        ) {
            assertContains(
                charSequence = result.messages,
                other = "[Kore] UiEffect type unsupported.$type $reason. The driver only publishes its type.",
            )
        }
        for (type in listOf("Generic.Saved", "Box")) {
            checkReason(
                type = type,
                reason = "has type parameters",
            )
        }
        for (type in listOf("Hidden", "NestedPrivate.Secret", "Container.Wrapped")) {
            checkReason(
                type = type,
                reason = "is inaccessible from the generated module",
            )
        }
        for (type in listOf("OpenRoot", "AbstractRoot", "OpenLeaf", "AbstractLeaf")) {
            checkReason(
                type = type,
                reason = "is not a final class, object or sealed type",
            )
        }
    }

    @Test
    fun givenExternalEffects_whenCompilingWithDriver_thenOnlyBindsPublicHierarchy() {
        val library = module(
            id = "library",
            source = source(
                pkg = "library",
                extra = """
            @Serializable sealed interface PublicEvent : UiEffect
            @Serializable data class Saved(val id: Int) : PublicEvent
            @Serializable sealed interface InternalEvent : UiEffect
            @Serializable internal data object InternalLeaf : InternalEvent
            @Serializable sealed interface RestrictedEvent : UiEffect
            internal class Container {
                @Serializable data object Hidden : RestrictedEvent
            }
        """,
            ),
        )
        val result = module(
            id = "consumer",
            classpath = listOf(library.outputDirectory, File(System.getProperty("kore.driver.fixture"))),
            source = source(
                pkg = "consumer",
                extra = """
            @KoreModel class PublicViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, library.PublicEvent>(handle, { State })
            @KoreModel class InternalViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, library.InternalEvent>(handle, { State })
            @KoreModel class RestrictedViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, library.RestrictedEvent>(handle, { State })
        """,
            ),
        )
        val code = result.generatedFilesByName().getValue(key = "KoreModule_consumer.kt")
        assertEquals(
            expected = 1,
            actual = Regex(pattern = "bindDriverEffect").findAll(input = code).count(),
        )
        assertContains(
            charSequence = code,
            other = "is Saved -> stateJson.encodeToString(effect)",
        )
        for (type in listOf("InternalLeaf", "Container.Hidden")) {
            assertContains(
                charSequence = result.messages,
                other = "[Kore] UiEffect type library.$type is inaccessible from the generated module.",
            )
        }
    }

    @Test
    fun givenExternalViewModelWithoutDriver_whenCompilingScreen_thenWarnsAboutStatePublishing() {
        val models =
            module(
                id = "models",
                source = source(
                    pkg = "models",
                    extra = """
            @Serializable data class ExternalState(val count: Int = 0) : UiState
            sealed interface ExternalIntent : UiIntent
            @KoreModel class ExternalViewModel(handle: SavedStateHandle) :
                KoreViewModel<ExternalState, ExternalIntent, UiEffect>(handle, { ExternalState() })
        """,
                ),
            )
        val screens =
            module(
                id = "screens",
                source = SourceFile.kotlin(
                    name = "External.kt",
                    contents = """
            package models
            import androidx.compose.runtime.Composable
            import com.keltam.kore.KoreScreen
            @KoreScreen(Route::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun ExternalScreen() {}
        """,
                ),
                classpath = listOf(models.outputDirectory, File(System.getProperty("kore.driver.fixture"))),
            )

        assertEquals(
            expected = ExitCode.OK,
            actual = screens.exitCode,
            message = screens.messages,
        )
        assertContains(
            charSequence = screens.messages,
            other = "That module needs kore-driver to publish its state.",
        )
    }

    @Test
    fun givenRemovedModelDescription_whenCompiled_thenKotlinRejectsTheArgument() {
        val result =
            module(
                id = "screens",
                source = source(
                    pkg = "demo",
                    extra = """
            @KoreModel(description = "Previous")
            class LegacyModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, UiEffect>(handle, { State })
        """,
                ),
            )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "'description'",
        )
    }

    @Test
    fun givenDefaultAndExplicitGraphs_whenGeneratingSpec_thenUsesRouteDescription() {
        val result =
            module(
                id = "screens",
                source = source(
                    pkg = "demo",
                    routeDescription = "Screen description",
                    extra = """
            @KoreScreen(route = Route::class, deepLink = "demo/route/{id}")
            @Composable fun HomeScreen(title: String = "") {}
            @KoreScreen(ZOther::class, Secondary::class, kind = DestinationKind.Dialog)
            @Composable fun DialogScreen() {}
            @KoreModel class DialogViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, UiEffect>(handle, { State })
            @Serializable @SerialName("otra") object ZOther
            @Serializable object Sheet
            @KoreScreen(Sheet::class, Secondary::class, kind = DestinationKind.BottomSheet)
            @Composable fun SheetScreen() {}
            @KoreModel class SheetViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, UiEffect>(handle, { State })
            object Session : KoreGuardKey
            object Frame : KoreShellKey
            object Other {
                object Session : KoreGuardKey
                object Frame : KoreShellKey
            }
            @KoreGuard(Session::class)
            class MainGuard : Guard {
                override suspend fun check(route: Any): GuardResult = GuardResult.Allow
            }
            @KoreGuard(Other.Session::class)
            class OtherGuard : Guard {
                override suspend fun check(route: Any): GuardResult = GuardResult.Allow
            }
            @KoreShell(Frame::class)
            @Composable fun frame(content: @Composable () -> Unit, title: String = "") { content() }
            @KoreShell(Other.Frame::class)
            @Composable fun otherFrame(content: @Composable () -> Unit) { content() }
            object Panel : KoreHostKey
            object Spin : KoreTransitionKey
            @KoreTransition(Spin::class)
            object SpinAnimation : NavTransition
            object Secondary : KoreGraph(
                listOf(Session, Other.Session), Frame, transition = Fade, host = Panel, compactHost = MainHost,
            )
            @Serializable object Redundant
            @InShell(Frame::class)
            @WithTransition(Fade::class)
            @KoreScreen(Redundant::class, Secondary::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun RedundantScreen() {}
            @KoreModel class RedundantViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, UiEffect>(handle, { State })
            object Third : KoreGraph(shell = Other.Frame)
            @Serializable object Fallback
            @NoShell
            @WithTransition(Spin::class)
            @KoreScreen(Fallback::class, Third::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun FallbackScreen() {}

            object ProbeQuery {
                fun run(): String {
                    val fragment = com.keltam.kore.generated.KoreDestinations_screens
                    val registry = KoreDestinationRegistry(
                        fragment.destinations,
                        fragment.bindings.filterIsInstance<KoreShellEntry>(),
                        fragment.bindings.filterIsInstance<KoreTransitionEntry>(),
                        fragment.bindings.filterIsInstance<KoreGuardEntry>(),
                    )
                    check(registry.destinations.single { it.route == Fallback::class }.shell == null)
                    check(registry.resolveRoute("demo.Route", "{}") == KoreNavigationResult.Navigated(Route()))
                    val error =
                        registry.resolveRoute("demo.Route", "{\"id\":0}") as KoreNavigationResult.InvalidArguments
                    check(error.violations.single().field == "/id")
                    return com.keltam.kore.generated.KoreSpec_screens.json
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
        val literal = CodeBlock
            .of(
                format = "%S",
                specFixture(name = "raw"),
            ).toString()
        val generated = result.generatedFilesByName().getValue(key = "KoreSpec_screens.kt")
        assertEquals(
            expected = literal,
            actual = generated
                .substringAfter(delimiter = "koreGraphSpec(")
                .substringBefore(delimiter = ", mapOf("),
        )
        val json = result.run(className = "demo.ProbeQuery")
        assertEquals(
            expected = """{"schemaVersion":4,"modules":[${specFixture(name = "graph")}]}""",
            actual = json,
        )
        val spec = Json
            .parseToJsonElement(string = json)
            .jsonObject
            .getValue(key = "modules")
            .jsonArray
            .single()
            .jsonObject
        val screens = spec.getValue(key = "screens").jsonArray.map { it.jsonObject }
        val dialog = screens.single { it.getValue(key = "kind").jsonPrimitive.content == "Dialog" }
        val sheet = screens.single { it.getValue(key = "kind").jsonPrimitive.content == "BottomSheet" }
        assertFalse(actual = "deepLink" in sheet)
        val normal = screens.single {
            it.getValue(key = "graph").jsonPrimitive.content == "com.keltam.kore.navigation.Main"
        }
        assertEquals(
            expected = "demo.HomeViewModel",
            actual = normal.string(key = "viewModel"),
        )
        assertEquals(
            expected = "Screen description",
            actual = normal.string(key = "description"),
        )
        assertEquals(
            expected = normal["description"],
            actual = normal.getValue(key = "inputSchema").jsonObject["description"],
        )
        assertEquals(
            expected = "demo.DialogViewModel",
            actual = dialog.string(key = "viewModel"),
        )
        assertEquals(
            expected = "demo.SheetViewModel",
            actual = sheet.string(key = "viewModel"),
        )
        assertEquals(
            expected = "",
            actual = dialog.string(key = "description"),
        )
        assertEquals(
            expected = "demo.Secondary",
            actual = dialog.getValue(key = "graph").jsonPrimitive.content,
        )
        assertEquals(
            expected = "otra",
            actual = dialog
                .getValue(key = "route")
                .jsonObject
                .getValue(key = "type")
                .jsonPrimitive.content,
        )
        assertEquals(
            expected = "com.keltam.kore.navigation.Main",
            actual = normal.getValue(key = "graph").jsonPrimitive.content,
        )
        val models = spec
            .getValue(key = "viewModels")
            .jsonArray
            .map { it.jsonObject }
            .associate {
                it.getValue(key = "name").jsonPrimitive.content to
                    it.getValue(key = "description").jsonPrimitive.content
            }
        assertEquals(
            expected = "Screen description",
            actual = models["demo.HomeViewModel"],
        )
        assertEquals(
            expected = "",
            actual = models["demo.FallbackViewModel"],
        )
        val graphs = spec
            .getValue(key = "graphs")
            .jsonArray
            .map { it.jsonObject }
            .associateBy { it.getValue(key = "name").jsonPrimitive.content }
        val graph = graphs.getValue(key = "demo.Secondary")
        assertEquals(
            expected = "demo.Frame",
            actual = graph.getValue(key = "shell").jsonPrimitive.content,
        )
        assertEquals(
            expected = "demo.Panel",
            actual = graph.getValue(key = "host").jsonPrimitive.content,
        )
        assertEquals(
            expected = "com.keltam.kore.navigation.MainHost",
            actual = graph.getValue(key = "compactHost").jsonPrimitive.content,
        )
        assertEquals(
            expected = "com.keltam.kore.navigation.Fade",
            actual = graph.getValue(key = "transition").jsonPrimitive.content,
        )
        assertEquals(
            expected = "demo/route/{id}",
            actual = normal.getValue(key = "deepLink").jsonPrimitive.content,
        )
        assertFalse(actual = "deepLink" in dialog)
        assertFalse(actual = "shell" in dialog)
        assertFalse(actual = "transition" in dialog)
        val redundant = screens.single {
            it
                .getValue(key = "route")
                .jsonObject
                .getValue(key = "name")
                .jsonPrimitive.content == "demo.Redundant"
        }
        assertFalse(actual = "deepLink" in redundant)
        assertFalse(actual = "shell" in redundant)
        assertFalse(actual = "transition" in redundant)
        val noShell = screens.single { it.getValue(key = "graph").jsonPrimitive.content == "demo.Third" }
        assertEquals(
            expected = JsonNull,
            actual = noShell["shell"],
        )
        assertEquals(
            expected = "demo.Spin",
            actual = noShell.getValue(key = "transition").jsonPrimitive.content,
        )
        assertEquals(
            expected = listOf("demo.Session", "demo.Other.Session"),
            actual = graph.getValue(key = "guards").jsonArray.map { it.jsonPrimitive.content },
        )
        assertEquals(
            expected = "demo.Other.Frame",
            actual = graphs
                .getValue(key = "demo.Third")
                .getValue(key = "shell")
                .jsonPrimitive.content,
        )
        val shells = spec.getValue(key = "shells").jsonArray.map { it.jsonObject }.associate {
            it.getValue(key = "key").jsonPrimitive.content to it.getValue(key = "function").jsonPrimitive.content
        }
        assertEquals(
            expected = mapOf("demo.Frame" to "demo.frame", "demo.Other.Frame" to "demo.otherFrame"),
            actual = shells,
        )
        val destinations = result.generatedFilesByName().getValue(key = "KoreDestinations_screens.kt")
        assertContains(
            charSequence = destinations,
            other = "koreDestination<Route, HomeViewModel>",
        )
        assertContains(
            charSequence = destinations,
            other = "HomeScreen()",
        )
    }

    @Test
    fun givenMissingNavigation_whenCompiling_thenPublishesSpecAndWarns() {
        val result = compile(
            SourceFile.kotlin(
                name = "Screen.kt",
                contents = """
                package simple
                import androidx.compose.runtime.Composable
                import androidx.lifecycle.SavedStateHandle
                import com.keltam.kore.*
                import kotlinx.serialization.Serializable

                @Serializable object Route
                object State : UiState
                sealed interface Intent : UiIntent
                @KoreModel
                class HomeViewModel(handle: SavedStateHandle) :
                    KoreViewModel<State, Intent, UiEffect>(handle, { State })
                @KoreScreen(Route::class, deepLink = KoreScreen.NO_LINK) @Composable fun HomeScreen() {}
                """.trimIndent(),
            ),
            classpath = listOf(
                KoreModuleHint::class.java,
                Module::class.java,
                KoreViewModel::class.java,
                SavedStateHandle::class.java,
                ViewModel::class.java,
                Composable::class.java,
                Serializable::class.java,
                KoinViewModelFactory::class.java,
                Json::class.java,
                kotlinx.coroutines.flow.Flow::class.java,
            ).map {
                File(
                    it.protectionDomain.codeSource.location
                        .toURI(),
                )
            }.distinct(),
            inheritClassPath = false,
            options = mapOf(pair = "kore.moduleId" to "simple"),
        ) {
            compilerPluginRegistrars = listOf(SerializationComponentRegistrar(), ComposePluginRegistrar())
        }
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "Missing kore-navigation",
        )
        assertContains(
            charSequence = result.generatedFilesByName().getValue(key = "KoreSpec_simple.kt"),
            other = "simple.Route",
        )
        assertFalse(actual = "KoreDestinations_simple.kt" in result.generatedFilesByName())
    }

    @Test
    fun givenOverloadedScreen_whenResolvingScreen_thenRejectsAmbiguousCall() = assertScreenError(
        message = "[Kore] @KoreScreen is overloaded",
        extra = """
            @KoreScreen(Route::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun HomeScreen(title: String = "") {}
            @Composable fun HomeScreen() {}
        """,
    )

    @Test
    fun givenMissingSuffix_whenResolvingScreen_thenRequiresScreenName() = assertScreenError(
        message = "[Kore] @KoreScreen requires a name of the form <X>Screen",
        extra = """
            @KoreScreen(Route::class, deepLink = KoreScreen.NO_LINK) @Composable fun Home() {}
        """,
    )

    @Test
    fun givenEmptyBase_whenResolvingScreen_thenRequiresNonEmptyBase() = assertScreenError(
        message = "with a nonempty base",
        extra = """
            @KoreScreen(Route::class, deepLink = KoreScreen.NO_LINK) @Composable fun Screen() {}
        """,
    )

    @Test
    fun givenMissingModel_whenResolvingScreen_thenNamesExpectedClass() = assertScreenError(
        message = "[Kore] Could not find demo.MissingViewModel",
        extra = """
            @KoreScreen(Route::class, deepLink = KoreScreen.NO_LINK) @Composable fun MissingScreen() {}
        """,
    )

    @Test
    fun givenModelParameter_whenResolvingScreen_thenExplainsNameLookup() = assertScreenError(
        message = "[Kore] @KoreScreen does not accept KoreViewModel parameters. Kore resolves the ViewModel by name",
        extra = """
            @KoreScreen(Route::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun HomeScreen(model: HomeViewModel) {}
        """,
    )

    @Test
    fun givenTwoModelParameters_whenResolvingScreen_thenRejectsBoth() = assertScreenError(
        message = "[Kore] @KoreScreen does not accept KoreViewModel parameters",
        extra = """
            @KoreScreen(Route::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun HomeScreen(a: HomeViewModel, b: HomeViewModel) {}
        """,
    )

    @Test
    fun givenOptionalNullableModel_whenResolvingScreen_thenRejectsParameter() = assertScreenError(
        message = "Kore resolves the ViewModel by name",
        extra = """
            @KoreScreen(Route::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun HomeScreen(model: HomeViewModel? = null) {}
        """,
    )

    @Test
    fun givenUnannotatedModel_whenResolvingScreen_thenRequiresKoreModel() = assertScreenError(
        message = "[Kore] Missing @KoreModel on demo.UnregisteredViewModel",
        extra = """
            class UnregisteredViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, UiEffect>(handle, { State })
            @KoreScreen(Route::class, deepLink = KoreScreen.NO_LINK) @Composable fun UnregisteredScreen() {}
        """,
    )

    @Test
    fun givenAbstractModel_whenResolvingScreen_thenRequiresConcreteClass() = assertScreenError(
        message = "[Kore] demo.AbstractViewModel must be a concrete, non-generic class extending KoreViewModel",
        extra = """
            abstract class AbstractViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, UiEffect>(handle, { State })
            @KoreScreen(Route::class, deepLink = KoreScreen.NO_LINK) @Composable fun AbstractScreen() {}
        """,
    )

    @Test
    fun givenPrivateModel_whenResolvingScreen_thenRequiresAccessibleClass() = assertScreenError(
        message = "[Kore] ViewModel demo.HiddenViewModel must be accessible",
        extra = """
            private class HiddenViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, UiEffect>(handle, { State })
            @KoreScreen(Route::class, deepLink = KoreScreen.NO_LINK) @Composable fun HiddenScreen() {}
        """,
    )

    @Test
    fun givenRequiredParameter_whenResolvingScreen_thenRequiresDefault() = assertScreenError(
        message = "needs a default value",
        extra = "@KoreScreen(Route::class, deepLink = KoreScreen.NO_LINK) @Composable fun HomeScreen(b: String) {}",
    )

    @Test
    fun givenNonSerializableRoute_whenResolvingScreen_thenRequiresSerialization() = assertScreenError(
        message = "must be @Serializable",
        extra = """
        class Unserialized
        @KoreScreen(Unserialized::class, deepLink = KoreScreen.NO_LINK) @Composable fun HomeScreen() {}
    """,
    )

    @Test
    fun givenPrivateRoute_whenResolvingScreen_thenRequiresAccessibleRoute() = assertScreenError(
        message = "must be accessible",
        extra = """
        @Serializable private object HiddenRoute
        @KoreScreen(HiddenRoute::class, deepLink = KoreScreen.NO_LINK) @Composable fun HomeScreen() {}
    """,
    )

    @Test
    fun givenDirectAndIndirectDestinations_whenGeneratingSpec_thenPreservesScreenDescription() {
        val base =
            module(
                id = "base",
                source = source(
                    pkg = "base",
                    routeDescription = "Base screen",
                    extra = """
            object Session : KoreGuardKey
            @KoreGuard(Session::class)
            class SessionGuard : Guard {
                override suspend fun check(route: Any): GuardResult = GuardResult.Allow
            }
            object Frame : KoreShellKey
            @KoreShell(Frame::class) @Composable fun frame(content: @Composable () -> Unit) { content() }
            @KoreScreen(Route::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun HomeScreen() {}
        """,
                ),
                extraSource = SourceFile.kotlin(
                    name = "Models.kt",
                    contents = """
            package bridge
            import androidx.lifecycle.SavedStateHandle
            import base.State
            import base.Intent
            import com.keltam.kore.*

            @KoreModel class IndirectViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, UiEffect>(handle, { State })
            @KoreModel class VacantViewModel(handle: SavedStateHandle) :
                KoreViewModel<State, Intent, UiEffect>(handle, { State })
        """,
                ),
            )
        val bridge =
            module(
                id = "bridge",
                source = source(
                    pkg = "bridge",
                    routeDescription = "Indirect screen",
                    extra = """
            object Secondary : KoreGraph(listOf(base.Session), base.Frame)
            @InShell(base.Frame::class)
            @KoreScreen(Route::class, Secondary::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun IndirectScreen() {}
            @Serializable object Vacant
            @KoreScreen(Vacant::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun VacantScreen() {}
        """,
                ),
                classpath = listOf(element = base.outputDirectory),
            )
        val intermediary = compile(
            SourceFile.kotlin(
                name = "Intermediate.kt",
                contents = "package intermediate",
            ),
            classpath =
                listOf(element = bridge.outputDirectory) + listOf(KoreModuleHint::class.java, Module::class.java)
                    .map {
                        File(
                            it.protectionDomain.codeSource.location
                                .toURI(),
                        )
                    },
            inheritClassPath = false,
            options = mapOf(pair = "kore.moduleId" to "intermediate"),
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = intermediary.exitCode,
            message = intermediary.messages,
        )
        val app =
            module(
                id = "app",
                source = source(
                    pkg = "app",
                    routeDescription = "Direct screen",
                    extra = """
            @KoreScreen(Route::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun HomeScreen() {}

            object ProbeQuery {
                fun run(): String {
                    val names = koreDestinationRegistry.destinations.map { it.name }
                    return kotlinx.serialization.json.Json.encodeToString(names) + "\n" + koreSpec
                }
            }
        """,
                ),
                classpath = listOf(element = intermediary.outputDirectory),
                app = true,
            )
        assertEquals(
            expected = ExitCode.OK,
            actual = app.exitCode,
            message = app.messages,
        )
        val urls = listOf(app, intermediary, bridge, base).map { it.outputDirectory.toURI().toURL() }
        val (names, spec) = URLClassLoader(urls.toTypedArray(), javaClass.classLoader).use { loader ->
            val query = loader.loadClass("app.ProbeQuery")
            (query.getMethod("run").invoke(query.getField("INSTANCE").get(null)) as String).split(
                '\n',
                limit = 2,
            )
        }
        val modules = modules(json = spec)
        val screens = modules.flatMap { it.objects(key = "screens") }
        assertEquals(
            expected = listOf("app.Route", "base.Route", "bridge.Route", "bridge.Vacant"),
            actual = Json.parseToJsonElement(string = names).jsonArray.map { it.jsonPrimitive.content },
        )
        assertEquals(
            expected = Json.parseToJsonElement(string = names).jsonArray.map { it.jsonPrimitive.content },
            actual = screens.map { it.getValue(key = "route").jsonObject.string(key = "name") },
        )
        val models = modules
            .flatMap { it.objects(key = "viewModels") }
            .associate { it.string(key = "name") to it.string(key = "description") }
        assertEquals(
            expected = "Indirect screen",
            actual = models["bridge.IndirectViewModel"],
        )
        assertEquals(
            expected = "",
            actual = models["bridge.VacantViewModel"],
        )
        assertEquals(
            expected = "Direct screen",
            actual = models["app.HomeViewModel"],
        )
        val graph = modules
            .flatMap { it.objects(key = "graphs") }
            .single { it.string(key = "name") == "bridge.Secondary" }
        assertEquals(
            expected = "base.Frame",
            actual = graph.string(key = "shell"),
        )
        assertEquals(
            expected = "base.Session",
            actual = graph
                .getValue(key = "guards")
                .jsonArray
                .single()
                .jsonPrimitive.content,
        )
    }

    @Test
    fun givenDuplicateRoutes_whenAggregating_thenRejectsRegistration() {
        val base = module(
            id = "base",
            source = source(
                pkg = "base",
                extra = "",
            ),
        )
        val first =
            module(
                id = "first",
                source = source(
                    pkg = "first",
                    extra = """
            @KoreScreen(base.Route::class, deepLink = KoreScreen.NO_LINK) @Composable fun HomeScreen() {}
        """,
                ),
                classpath = listOf(element = base.outputDirectory),
            )
        val second =
            module(
                id = "second",
                source = source(
                    pkg = "second",
                    extra = """
            @KoreScreen(base.Route::class, deepLink = KoreScreen.NO_LINK) @Composable fun HomeScreen() {}
        """,
                ),
                classpath = listOf(element = base.outputDirectory),
            )
        val app = module(
            id = "app",
            source = source(
                pkg = "app",
                extra = "",
            ),
            classpath = listOf(first.outputDirectory, second.outputDirectory, base.outputDirectory),
            app = true,
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = app.exitCode,
            message = app.messages,
        )
        assertContains(
            charSequence = app.messages,
            other = "Route base.Route is registered more than once: first, second",
        )
    }

    @Test
    fun givenInvalidShellParameters_whenResolving_thenRejectsSignature() {
        assertScreenError(
            message = "@KoreShell requires",
            extra = """
            object Frame : KoreShellKey
            @KoreShell(Frame::class) @Composable fun frame(content: () -> Unit) {}
        """,
        )
        assertScreenError(
            message = "@KoreShell requires",
            extra = """
            object Frame : KoreShellKey
            @KoreShell(Frame::class) @Composable fun frame(content: @Composable () -> Unit, title: String) {}
        """,
        )
    }

    @Test
    fun givenFloatingDestination_whenUsingTransition_thenRejectsTransition() {
        listOf("Dialog", "BottomSheet").forEach { kind ->
            assertScreenError(
                message = "@WithTransition is only allowed on Screen destinations",
                extra = """
                @WithTransition(Fade::class)
                @KoreScreen(Route::class, kind = DestinationKind.$kind)
                @Composable fun HomeScreen() {}
            """,
            )
        }
    }

    @Test
    fun givenConflictingShellAnnotations_whenResolving_thenRejectsScreen() = assertScreenError(
        message = "@InShell and @NoShell",
        extra = """
        object Frame : KoreShellKey
        @InShell(Frame::class) @NoShell
        @KoreScreen(Route::class, deepLink = KoreScreen.NO_LINK) @Composable fun HomeScreen() {}
    """,
    )

    @Test
    fun givenRoutesModuleWithoutHint_whenGeneratingSpec_thenQualifiesGraphShell() {
        val routes =
            compile(
                SourceFile.kotlin(
                    name = "Routes.kt",
                    contents = """
            package routes
            import com.keltam.kore.navigation.*
            object Frame : KoreShellKey
            object Graph : KoreGraph(shell = Frame)
                    """.trimIndent(),
                ),
            )
        assertEquals(
            expected = ExitCode.OK,
            actual = routes.exitCode,
            message = routes.messages,
        )
        val feature =
            module(
                id = "feature",
                source = source(
                    pkg = "feature",
                    extra = """
            @KoreScreen(Route::class, routes.Graph::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun HomeScreen() {}
        """,
                ),
                classpath = listOf(element = routes.outputDirectory),
            )
        val app =
            module(
                id = "app",
                source = source(
                    pkg = "app",
                    extra = """
            @KoreShell(routes.Frame::class)
            @Composable fun frame(content: @Composable () -> Unit) { content() }

            object ProbeQuery {
                fun run(): String {
                    check(koreDestinationRegistry.destinations.single().shell == routes.Frame::class)
                    return koreSpec
                }
            }
        """,
                ),
                classpath = listOf(feature.outputDirectory, routes.outputDirectory),
                app = true,
            )
        assertEquals(
            expected = ExitCode.OK,
            actual = app.exitCode,
            message = app.messages,
        )
        val modules = modules(json = app.run(className = "app.ProbeQuery"))
        val fragment = modules.single { it.string(key = "id") == "feature" }
        val shell = modules
            .single { it.string(key = "id") == "app" }
            .objects(key = "shells")
            .single()
        assertEquals(
            expected = "routes.Frame",
            actual = shell.string(key = "key"),
        )
        assertEquals(
            expected = "app.frame",
            actual = shell.string(key = "function"),
        )
        val graph = fragment.objects(key = "graphs").single()
        val screen = fragment.objects(key = "screens").single()
        assertEquals(
            expected = "routes.Frame",
            actual = graph.string(key = "shell"),
        )
        assertFalse(actual = "shell" in screen)
    }

    @Test
    fun givenMissingShell_whenAggregating_thenRejectsKey() {
        val feature =
            module(
                id = "feature",
                source = source(
                    pkg = "feature",
                    extra = """
            object Frame : KoreShellKey
            @InShell(Frame::class)
            @KoreScreen(Route::class, deepLink = KoreScreen.NO_LINK) @Composable fun HomeScreen() {}
        """,
                ),
            )
        val app = module(
            id = "app",
            source = source(
                pkg = "app",
                extra = "",
            ),
            classpath = listOf(element = feature.outputDirectory),
            app = true,
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = app.exitCode,
            message = app.messages,
        )
        assertContains(
            charSequence = app.messages,
            other = "Missing implementation for navigation key feature.Frame",
        )
    }

    @Test
    fun givenDuplicateShells_whenAggregating_thenRejectsBindings() {
        val routes = module(
            id = "routes",
            source = source(
                pkg = "routes",
                extra = "object Frame : KoreShellKey",
            ),
        )
        val classpath = listOf(element = routes.outputDirectory)
        val first =
            module(
                id = "first",
                source = source(
                    pkg = "first",
                    extra = """
            @KoreShell(routes.Frame::class)
            @Composable fun frame(content: @Composable () -> Unit) { content() }
        """,
                ),
                classpath = classpath,
            )
        val second =
            module(
                id = "second",
                source = source(
                    pkg = "second",
                    extra = """
            @KoreShell(routes.Frame::class)
            @Composable fun other(content: @Composable () -> Unit) { content() }
        """,
                ),
                classpath = classpath,
            )
        val app =
            module(
                id = "app",
                source = source(
                    pkg = "app",
                    extra = "",
                ),
                classpath = listOf(first.outputDirectory, second.outputDirectory) + classpath,
                app = true,
            )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = app.exitCode,
            message = app.messages,
        )
        assertContains(
            charSequence = app.messages,
            other = "routes.Frame has multiple implementations",
        )
    }

    @Test
    fun givenMissingGuard_whenAggregating_thenRejectsKey() {
        val feature =
            module(
                id = "feature",
                source = source(
                    pkg = "feature",
                    extra = """
            object Session : KoreGuardKey
            @Guarded(Session::class)
            @KoreScreen(Route::class, deepLink = KoreScreen.NO_LINK) @Composable fun HomeScreen() {}
        """,
                ),
            )
        val app = module(
            id = "app",
            source = source(
                pkg = "app",
                extra = "",
            ),
            classpath = listOf(element = feature.outputDirectory),
            app = true,
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = app.exitCode,
            message = app.messages,
        )
        assertContains(
            charSequence = app.messages,
            other = "Missing implementation for navigation key feature.Session",
        )
    }

    @Test
    fun givenRepeatedGuard_whenResolving_thenRejectsDuplicate() = assertScreenError(
        message = "@Guarded repeats key demo.Session",
        extra = """
        object Session : KoreGuardKey
        @Guarded(Session::class)
        @Guarded(Session::class)
        @KoreScreen(Route::class, deepLink = KoreScreen.NO_LINK) @Composable fun HomeScreen() {}
    """,
    )

    @Test
    fun givenDuplicateGuards_whenAggregating_thenRejectsBindings() {
        val routes = module(
            id = "routes",
            source = source(
                pkg = "routes",
                extra = "object Session : KoreGuardKey",
            ),
        )
        val classpath = listOf(element = routes.outputDirectory)

        fun guard(id: String) = module(
            id = id,
            source = source(
                pkg = id,
                extra = """
            @KoreGuard(routes.Session::class)
            class SessionGuard : Guard {
                override suspend fun check(route: Any): GuardResult = GuardResult.Allow
            }
        """,
            ),
            classpath = classpath,
        )
        val app = module(
            id = "app",
            source = source(
                pkg = "app",
                extra = "",
            ),
            classpath = classpath + listOf(
                guard(id = "first").outputDirectory,
                guard(id = "second").outputDirectory,
            ),
            app = true,
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = app.exitCode,
            message = app.messages,
        )
        assertContains(
            charSequence = app.messages,
            other = "routes.Session has multiple implementations",
        )
    }

    @Test
    fun givenInvalidGuard_whenResolving_thenRequiresGuardInterface() = assertScreenError(
        message = "@KoreGuard requires a class that implements Guard",
        extra = """
        object Session : KoreGuardKey
        @KoreGuard(Session::class) class Invalid
    """,
    )

    @Test
    fun givenRepeatedGuards_whenGeneratingSpec_thenPreservesOrder() {
        val result =
            module(
                id = "screens",
                source = source(
                    pkg = "demo",
                    extra = """
            object First : KoreGuardKey
            object Second : KoreGuardKey
            object Third : KoreGuardKey
            object Graph : KoreGraph(guards = listOf(First))

            @KoreGuard(First::class)
            class Implementation : Guard {
                override suspend fun check(route: Any): GuardResult = GuardResult.Allow
            }

            @Guarded(Second::class)
            @Guarded(First::class)
            @Guarded(Third::class)
            @KoreScreen(route = Route::class, graph = Graph::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun HomeScreen() {}

            object Probe {
                fun run(): String = com.keltam.kore.generated.KoreSpec_screens.json
            }
        """,
                ),
            )
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        val spec = Json.parseToJsonElement(string = result.run(className = "demo.Probe")).jsonObject
        val fragment = spec
            .getValue(key = "modules")
            .jsonArray
            .single()
            .jsonObject
        val screen = fragment
            .getValue(key = "screens")
            .jsonArray
            .single()
            .jsonObject
        assertEquals(
            expected = listOf("demo.First", "demo.Second", "demo.Third"),
            actual = screen.getValue(key = "guards").jsonArray.map { it.jsonPrimitive.content },
        )
        val guard = fragment
            .getValue(key = "guards")
            .jsonArray
            .single()
            .jsonObject
        assertEquals(
            expected = "demo.Implementation",
            actual = guard.getValue(key = "implementation").jsonPrimitive.content,
        )
    }

    @Test
    fun givenScreen_whenDeepLinkIsMissing_thenSuggestsRouteAndRequiredFields() = assertScreenError(
        message = "[Kore] Missing deepLink on @KoreScreen. Use deepLink = \"my-profile/note-detail/{id}\"",
        extra = """
        @Serializable data class NoteDetailRoute(val id: Int, val title: String = "")
        @KoreScreen(NoteDetailRoute::class) @Composable fun HomeScreen() {}
        """,
        pkg = "demo.navigation.routes.my_profile",
    )

    @Test
    fun givenPattern_whenFieldDoesNotExist_thenReportsField() = assertScreenError(
        message = "[Kore] deepLink field 'other' does not exist on the route",
        extra = """@KoreScreen(Route::class, deepLink = "demo/{other}") @Composable fun HomeScreen() {}""",
    )

    @Test
    fun givenPattern_whenItIncludesAnAuthority_thenRejectsIt() = assertScreenError(
        message = "[Kore] Invalid deepLink pattern",
        extra = """@KoreScreen(Route::class, deepLink = "https://example.test/route") """ +
            """@Composable fun HomeScreen() {}""",
    )

    @Test
    fun givenRequiredField_whenItHasNoUsableName_thenReportsUncoveredField() = assertScreenError(
        message = "[Kore] The required deepLink field needs a valid serial name for a placeholder",
        extra = """
        @Serializable data class DetailRoute(@SerialName("") val id: Int)
        @KoreScreen(DetailRoute::class, deepLink = "demo/detail") @Composable fun HomeScreen() {}
        """,
    )

    @Test
    fun givenRequiredField_whenPatternOmitsIt_thenSuggestsIncludingItsSerialNameInThePath() = assertScreenError(
        message = """[Kore] Missing required fields in the deepLink path: note-id. """ +
            """Use deepLink = "demo/{section}/{note-id}"""",
        extra = """
        @Serializable data class DetailRoute(
            val section: String,
            @SerialName("note-id") val id: Int,
            val title: String = "",
        )
        @KoreScreen(DetailRoute::class, deepLink = "demo/{section}") @Composable fun HomeScreen() {}
        """,
    )

    @Test
    fun givenPatternWithRequiredFields_whenOptionalFieldIsOmitted_thenPublishesPattern() {
        val result =
            module(
                id = "screens",
                source = source(
                    pkg = "demo",
                    extra = """
            @Serializable data class DetailRoute(val id: Int, val title: String = "")
            @KoreScreen(DetailRoute::class, deepLink = "demo/detail/{id}") @Composable fun HomeScreen() {}
            object ProbeQuery {
                fun run(): String {
                    val destination = com.keltam.kore.generated.KoreDestinations_screens.destinations.single()
                    val registry = KoreDestinationRegistry(listOf(destination))
                    val json = kotlinx.serialization.json.Json { encodeDefaults = true }
                    val arguments = json.encodeToJsonElement(DetailRoute.serializer(), DetailRoute(42))
                        as kotlinx.serialization.json.JsonObject
                    val url = registry.urlFor(KoreObservedRoute(destination.serialName, arguments))
                    check(url == "/demo/detail/42") { "Unexpected URL: " + url }
                    return com.keltam.kore.generated.KoreSpec_screens.json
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
        val module = modules(json = result.run(className = "demo.ProbeQuery")).single()
        val screen = module.objects(key = "screens").single()
        assertEquals(
            expected = "demo/detail/{id}",
            actual = screen.string(key = "deepLink"),
        )
    }

    private fun assertScreenError(
        message: String,
        extra: String,
        pkg: String = "demo",
    ) {
        val result = module(
            id = "screens",
            source = source(
                pkg = pkg,
                extra = extra,
            ),
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = message,
        )
    }

    private fun module(
        id: String,
        source: SourceFile,
        classpath: List<File> = emptyList(),
        app: Boolean = false,
        extraSource: SourceFile? = null,
    ): JvmCompilationResult = compile(
        *listOfNotNull(source, extraSource).toTypedArray(),
        options = mapOf("kore.moduleId" to id, "kore.app" to app.toString(), "kore.package" to id),
        classpath = classpath,
    ) {
        compilerPluginRegistrars = listOf(SerializationComponentRegistrar(), ComposePluginRegistrar())
    }.also { result ->
        if (result.exitCode != ExitCode.OK && id != "screens" && !app) {
            error(message = result.messages)
        }
    }

    private fun source(
        pkg: String,
        extra: String,
        routeDescription: String = "",
    ) = SourceFile.kotlin(
        name = "Screen.kt",
        contents = """
        package $pkg

        import androidx.compose.runtime.Composable
        import androidx.lifecycle.SavedStateHandle
        import com.keltam.kore.*
        import com.keltam.kore.navigation.*
        import kotlinx.serialization.SerialName
        import kotlinx.serialization.Serializable

        @Description("$routeDescription")
        @Serializable data class Route(@Min(1) val id: Int = 3)
        object State : UiState
        sealed interface Intent : UiIntent
        @KoreModel
        class HomeViewModel(handle: SavedStateHandle) : KoreViewModel<State, Intent, UiEffect>(handle, { State })
        @KoreModel
        class FallbackViewModel(handle: SavedStateHandle) : KoreViewModel<State, Intent, UiEffect>(handle, { State })

        $extra
        """.trimIndent(),
    )
}
