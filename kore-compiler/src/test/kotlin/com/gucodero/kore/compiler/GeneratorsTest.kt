package com.gucodero.kore.compiler

import com.gucodero.kore.compiler.generator.DispatchGenerator
import com.gucodero.kore.compiler.generator.KoinModuleGenerator
import com.gucodero.kore.compiler.generator.ManifestGenerator
import com.gucodero.kore.compiler.model.ActionSpec
import com.gucodero.kore.compiler.model.ApiSpec
import com.gucodero.kore.compiler.model.DefinitionSpec
import com.gucodero.kore.compiler.model.EntryPointSpec
import com.gucodero.kore.compiler.model.InjectedParamSpec
import com.gucodero.kore.compiler.model.KoreManifestSpec
import com.gucodero.kore.compiler.model.KtorfitInstanceSpec
import com.gucodero.kore.compiler.model.KtorfitManifestSpec
import com.gucodero.kore.compiler.model.KtorfitRequirement
import com.gucodero.kore.compiler.model.ModuleHint
import com.gucodero.kore.compiler.model.ViewModelSpec
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.MemberName
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GeneratorsTest {

    private fun hint(id: String) = ModuleHint(id, ModuleHint.typeOf(id), emptyList(), emptyList(), emptyList())
    private val feature = EntryPointSpec.Feature(ClassName("app.sessions", "SessionsKore"))
    private val featureHint = hint(feature.entry.canonicalName)

    private val intent = ClassName("app.sessions", "SessionUiIntent")
    private val viewModel = ViewModelSpec(
        viewModel = ClassName("app.sessions", "SessionViewModel"),
        intent = intent,
        actions = listOf(
            ActionSpec(intent.nestedClass("Load"), functionName = "load", takesIntent = false),
            ActionSpec(intent.nestedClass("Delete"), functionName = "delete", takesIntent = true),
        ),
        constructorParams = listOf(
            InjectedParamSpec("savedStateHandle", qualifier = null, nullable = false),
            InjectedParamSpec("baseUrl", qualifier = "baseUrl", nullable = false),
            InjectedParamSpec("analytics", qualifier = null, nullable = true),
        ),
    )

    @Test
    fun givenViewModel_whenDispatchGenerated_thenEachIntentCallsItsAction() {
        val code = DispatchGenerator.generate(viewModel).toString()

        assertContains(code, "internal suspend fun dispatchSessionViewModelIntent(viewModel: SessionViewModel, intent: SessionUiIntent)")
        assertContains(code, "is SessionUiIntent.Load -> viewModel.load()")
        assertContains(code, "is SessionUiIntent.Delete -> viewModel.delete(intent)")
    }

    @Test
    fun givenIntentWithoutSubtypes_whenDispatchGenerated_thenHasNoWhen() {
        val code = DispatchGenerator.generate(viewModel.copy(actions = emptyList())).toString()

        assertFalse("when" in code, code)
    }

    @Test
    fun givenNestedViewModel_whenDispatchGenerated_thenNameJoinsItsSimpleNames() {
        val nested = viewModel.copy(viewModel = ClassName("app.sessions", "Sessions", "ListViewModel"))

        assertEquals("dispatchSessionsListViewModelIntent", nested.dispatchFunctionName)
    }

    @Test
    fun givenFeature_whenKoinModuleGenerated_thenExportsKoinModuleAndBindsIntents() {
        val code = KoinModuleGenerator.generate(featureHint, viewModels = listOf(viewModel)).toString()

        assertContains(code, "@file:OptIn(KoreInternalApi::class)")
        val exported = KoinModuleGenerator.export(feature, null, featureHint, emptyList()).toString()
        assertContains(exported, "public val SessionsKore.koinModule: Module")
        assertContains(exported, "KoreModule_app_x002esessions_x002eSessionsKore.module")
        assertContains(code, "savedStateHandle = get(),")
        assertContains(code, "baseUrl = get(named(\"baseUrl\")),")
        assertContains(code, "analytics = getOrNull(),")
        assertContains(code, "viewModel.bindKoreIntents { intent -> dispatchSessionViewModelIntent(viewModel, intent) }")
    }

    @Test
    fun givenInternalApp_whenKoinModuleGenerated_thenListsItsModuleAndEachFeatureOne() {
        val app = EntryPointSpec.App(
            ClassName("app", "AppKore"),
            isPublic = false,
            subModules = listOf(ClassName("app.sessions", "SessionsKore"), ClassName("app.settings", "SettingsKore")),
        )

        val code = KoinModuleGenerator.export(app, null, hint("app.AppKore"), emptyList()).toString()

        assertContains(code, "internal val AppKore.koinModules: List<Module>")
        assertContains(code, "KoreModule_app_x002eAppKore.module,")
        // Las dos `koinModule` se llaman igual: KotlinPoet las importa con un alias cada una.
        assertContains(code, "import app.sessions.koinModule as sessionsKoinModule")
        assertContains(code, "SessionsKore().sessionsKoinModule,")
        assertContains(code, "SettingsKore().settingsKoinModule,")
    }

    @Test
    fun givenMoreDefinitionsThanFitInOneModule_whenKoinModuleGenerated_thenSplitsThemInParts() {
        val many = (1..KoinModuleGenerator.DEFINITIONS_PER_MODULE + 1).map {
            viewModel.copy(viewModel = ClassName("app.sessions", "Screen${it}ViewModel"))
        }

        val code = KoinModuleGenerator.generate(featureHint, viewModels = many).toString()

        assertContains(code, "private val localModulePart1: Module")
        assertContains(code, "private val localModulePart2: Module")
        assertContains(code, "includes(localModulePart1, localModulePart2)")
    }

    @Test
    fun givenFeature_whenManifestGenerated_thenAnnotatedClassNextToEntry() {
        val code = ManifestGenerator.generate(KoreManifestSpec(ClassName("app.sessions", "SessionsKore"))).toString()

        assertContains(code, "package app.sessions")
        assertContains(code, "@KoreManifest")
        assertTrue("public class SessionsKoreManifest" in code, code)
    }

    @Test
    fun givenKtorfitInstancesAndApis_whenKoinModuleGenerated_thenRegistersThemBeforeViewModels() {
        val code = KoinModuleGenerator.generate(
            featureHint,
            viewModels = listOf(viewModel),
            ktorfitInstances = listOf(
                KtorfitInstanceSpec(MemberName("app.net", "authKtorfit"), "auth", emptyList()),
                KtorfitInstanceSpec(MemberName("app.net", "apiKtorfit"), null, listOf(InjectedParamSpec("httpClient", null, false))),
            ),
            apis = listOf(ApiSpec(ClassName("app.sessions", "SessionApi"), "auth"), ApiSpec(ClassName("app.notes", "NotesApi"), null)),
        ).toString()

        assertContains(code, "single<Ktorfit> { apiKtorfit(\n")
        assertContains(code, "httpClient = get(),")
        assertContains(code, "single<Ktorfit>(named(\"auth\")) { authKtorfit() }")
        assertContains(code, "single<NotesApi> { get<Ktorfit>().createNotesApi() }")
        assertContains(code, "single<SessionApi> { get<Ktorfit>(named(\"auth\")).createSessionApi() }")
        assertContains(code, "import app.notes.createNotesApi")
        assertTrue(code.indexOf("single<NotesApi>") < code.indexOf("viewModel {"), code)
    }

    @Test
    fun givenSingleExtraBinding_whenGenerated_thenUsesInfixBind() {
        val clock = ClassName("app.sessions", "SystemClock")
        val code = KoinModuleGenerator.generate(
            featureHint,
            viewModels = emptyList(),
            generalDefinitions = listOf(
                DefinitionSpec(
                    DefinitionSpec.Kind.SINGLE,
                    clock,
                    DefinitionSpec.Creation.Constructor(clock),
                    binds = listOf(ClassName("app.sessions", "Clock")),
                ),
            ),
        ).toString()

        assertContains(code, "single { SystemClock() } bind Clock::class")
    }

    @Test
    fun givenLayerDefinitions_whenGenerated_thenKeepsGroupOrderAndRegistrationTypes() {
        val store = ClassName("app.sessions", "SessionStore")
        val remote = ClassName("app.sessions", "SessionRemoteDS")
        val repository = ClassName("app.sessions", "SessionRepository")
        val implementation = ClassName("app.sessions", "SessionRepositoryImpl")
        val useCase = ClassName("app.sessions", "LoadSessionUC")
        val http = ClassName("app.net", "HttpClient")
        val code = KoinModuleGenerator.generate(
            featureHint,
            viewModels = listOf(viewModel),
            ktorfitInstances = listOf(KtorfitInstanceSpec(MemberName("app.net", "ktorfit"), null, emptyList())),
            apis = listOf(ApiSpec(ClassName("app.sessions", "SessionApi"), null)),
            generalDefinitions = listOf(
                DefinitionSpec(
                    DefinitionSpec.Kind.SINGLE,
                    store,
                    DefinitionSpec.Creation.Constructor(store),
                    binds = listOf(ClassName("app.sessions", "Store"), ClassName("app.sessions", "Cache")),
                    name = "session",
                ),
                DefinitionSpec(
                    DefinitionSpec.Kind.FACTORY,
                    http,
                    DefinitionSpec.Creation.Function(MemberName("app.net", "httpClient")),
                    params = listOf(InjectedParamSpec("engine", null, false)),
                ),
            ),
            dataSources = listOf(DefinitionSpec(DefinitionSpec.Kind.FACTORY, remote, DefinitionSpec.Creation.Constructor(remote))),
            repositories = listOf(
                DefinitionSpec(
                    DefinitionSpec.Kind.FACTORY,
                    repository,
                    DefinitionSpec.Creation.Constructor(implementation),
                    params = listOf(InjectedParamSpec("remote", null, false)),
                ),
            ),
            useCases = listOf(DefinitionSpec(DefinitionSpec.Kind.FACTORY, useCase, DefinitionSpec.Creation.Constructor(useCase))),
        ).toString()

        val ordered = listOf(
            "single<Ktorfit> { ktorfit() }",
            "single<SessionApi>",
            "factory<HttpClient> { httpClient(\n",
            "single(named(\"session\")) { SessionStore() }.also { it bind Store::class } bind Cache::class",
            "factory { SessionRemoteDS() }",
            "factory<SessionRepository> { SessionRepositoryImpl(\n",
            "factory { LoadSessionUC() }",
            "viewModel {",
        )
        ordered.forEach { assertContains(code, it) }
        val positions = ordered.map { code.indexOf(it) }
        assertEquals(positions.sorted(), positions, code)
        assertContains(code, "engine = get(),")
        assertContains(code, "remote = get(),")
        assertContains(code, "import org.koin.dsl.bind")
    }

    @Test
    fun givenFeatureUsingKtorfit_whenManifestGenerated_thenAddsKtorfitManifest() {
        val manifest = KoreManifestSpec(
            ClassName("app.sessions", "SessionsKore"),
            KtorfitManifestSpec(provided = listOf(null, "auth"), required = listOf(KtorfitRequirement("app.sessions.NotesApi", "maps"))),
        )

        val code = ManifestGenerator.generate(manifest).toString()

        assertContains(code, "@KoreManifest")
        assertContains(code, "provided = [\"\", \"auth\"]")
        assertContains(code, "requiredBy = [\"app.sessions.NotesApi\"]")
        assertContains(code, "required = [\"maps\"]")
    }

    @Test
    fun givenFeatureWithoutKtorfit_whenManifestGenerated_thenHasNoKtorfitManifest() {
        val code = ManifestGenerator.generate(KoreManifestSpec(ClassName("app.sessions", "SessionsKore"))).toString()

        assertFalse("KtorfitManifest" in code, code)
    }
}
