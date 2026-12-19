package com.keltam.kore.compiler

import com.keltam.kore.compiler.generator.DispatchGenerator
import com.keltam.kore.compiler.generator.KoinModuleGenerator
import com.keltam.kore.compiler.generator.ManifestGenerator
import com.keltam.kore.compiler.model.ActionSpec
import com.keltam.kore.compiler.model.ClientInstanceSpec
import com.keltam.kore.compiler.model.DefinitionSpec
import com.keltam.kore.compiler.model.EntryPointSpec
import com.keltam.kore.compiler.model.InjectedParamSpec
import com.keltam.kore.compiler.model.KoreManifestSpec
import com.keltam.kore.compiler.model.ModuleHint
import com.keltam.kore.compiler.model.RemoteClientRequirement
import com.keltam.kore.compiler.model.ViewModelSpec
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.MemberName
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GeneratorsTest {
    private fun hint(id: String) = ModuleHint(
        id = id,
        type = ModuleHint.typeOf(id = id),
        includes = emptyList(),
    )

    private val feature = EntryPointSpec.Feature(
        entry = ClassName(
            packageName = "app.sessions",
            "SessionsKore",
        ),
    )
    private val featureHint = hint(id = feature.entry.canonicalName)

    private val intent = ClassName(
        packageName = "app.sessions",
        "SessionUiIntent",
    )
    private val viewModel = ViewModelSpec(
        viewModel = ClassName(
            packageName = "app.sessions",
            "SessionViewModel",
        ),
        intent = intent,
        actions = listOf(
            ActionSpec(
                intent = intent.nestedClass(name = "Load"),
                functionName = "load",
                takesIntent = false,
            ),
            ActionSpec(
                intent = intent.nestedClass(name = "Delete"),
                functionName = "delete",
                takesIntent = true,
            ),
        ),
        constructorParams = listOf(
            InjectedParamSpec(
                name = "savedStateHandle",
                qualifier = null,
                nullable = false,
            ),
            InjectedParamSpec(
                name = "baseUrl",
                qualifier = "baseUrl",
                nullable = false,
            ),
            InjectedParamSpec(
                name = "analytics",
                qualifier = null,
                nullable = true,
            ),
        ),
    )

    @Test
    fun givenViewModel_whenDispatchGenerated_thenEachIntentCallsItsAction() {
        val code = DispatchGenerator.generate(spec = viewModel).toString()

        assertContains(
            charSequence = code,
            other = "internal suspend fun dispatchSessionViewModelIntent(viewModel: SessionViewModel, " +
                "intent: SessionUiIntent)",
        )
        assertContains(
            charSequence = code,
            other = "is SessionUiIntent.Load -> viewModel.load()",
        )
        assertContains(
            charSequence = code,
            other = "is SessionUiIntent.Delete -> viewModel.delete(intent)",
        )
    }

    @Test
    fun givenIntentWithoutSubtypes_whenDispatchGenerated_thenHasNoWhen() {
        val code = DispatchGenerator.generate(spec = viewModel.copy(actions = emptyList())).toString()

        assertFalse(
            actual = "when" in code,
            message = code,
        )
    }

    @Test
    fun givenNestedViewModel_whenDispatchGenerated_thenNameJoinsItsSimpleNames() {
        val nested = viewModel.copy(
            viewModel = ClassName(
                packageName = "app.sessions",
                "Sessions",
                "ListViewModel",
            ),
        )

        assertEquals(
            expected = "dispatchSessionsListViewModelIntent",
            actual = nested.dispatchFunctionName,
        )
    }

    @Test
    fun givenFeature_whenKoinModuleGenerated_thenExportsKoinModuleAndBindsIntents() {
        val code = KoinModuleGenerator
            .generate(
                hint = featureHint,
                viewModels = listOf(element = viewModel),
            ).toString()

        assertContains(
            charSequence = code,
            other = "@file:OptIn(KoreInternalApi::class)",
        )
        val exported = KoinModuleGenerator
            .export(
                entryPoint = feature,
                appPackage = null,
                hint = featureHint,
                included = emptyList(),
            ).toString()
        assertContains(
            charSequence = exported,
            other = "public val SessionsKore.koinModule: Module",
        )
        assertContains(
            charSequence = exported,
            other = "KoreModule_app_x002esessions_x002eSessionsKore.module",
        )
        assertContains(
            charSequence = code,
            other = "savedStateHandle = get(),",
        )
        assertContains(
            charSequence = code,
            other = "baseUrl = get(named(\"baseUrl\")),",
        )
        assertContains(
            charSequence = code,
            other = "analytics = getOrNull(),",
        )
        assertContains(
            charSequence = code,
            other = "viewModel.bindKoreIntents(null,",
        )
    }

    @Test
    fun givenInternalApp_whenKoinModuleGenerated_thenListsItsModuleAndEachFeatureOne() {
        val app = EntryPointSpec.App(
            entry = ClassName(
                packageName = "app",
                "AppKore",
            ),
            isPublic = false,
            subModules = listOf(
                ClassName(
                    packageName = "app.sessions",
                    "SessionsKore",
                ),
                ClassName(
                    packageName = "app.settings",
                    "SettingsKore",
                ),
            ),
        )

        val code = KoinModuleGenerator
            .export(
                entryPoint = app,
                appPackage = null,
                hint = hint(id = "app.AppKore"),
                included = emptyList(),
            ).toString()

        assertContains(
            charSequence = code,
            other = "internal val AppKore.koinModules: List<Module>",
        )
        assertContains(
            charSequence = code,
            other = "KoreModule_app_x002eAppKore.module,",
        )
        // Las dos `koinModule` se llaman igual: KotlinPoet las importa con un alias cada una.
        assertContains(
            charSequence = code,
            other = "import app.sessions.koinModule as sessionsKoinModule",
        )
        assertContains(
            charSequence = code,
            other = "SessionsKore().sessionsKoinModule,",
        )
        assertContains(
            charSequence = code,
            other = "SettingsKore().settingsKoinModule,",
        )
    }

    @Test
    fun givenMoreDefinitionsThanFitInOneModule_whenKoinModuleGenerated_thenSplitsThemInParts() {
        val many = (1..KoinModuleGenerator.DEFINITIONS_PER_MODULE + 1).map {
            viewModel.copy(
                viewModel = ClassName(
                    packageName = "app.sessions",
                    "Screen${it}ViewModel",
                ),
            )
        }

        val code = KoinModuleGenerator
            .generate(
                hint = featureHint,
                viewModels = many,
            ).toString()

        assertContains(
            charSequence = code,
            other = "private val localModulePart1: Module",
        )
        assertContains(
            charSequence = code,
            other = "private val localModulePart2: Module",
        )
        assertContains(
            charSequence = code,
            other = "includes(localModulePart1, localModulePart2)",
        )
    }

    @Test
    fun givenFeature_whenManifestGenerated_thenAnnotatedClassNextToEntry() {
        val code = ManifestGenerator
            .generate(
                manifest = KoreManifestSpec(
                    module = ClassName(
                        packageName = "app.sessions",
                        "SessionsKore",
                    ),
                ),
            ).toString()

        assertContains(
            charSequence = code,
            other = "package app.sessions",
        )
        assertContains(
            charSequence = code,
            other = "@KoreManifest",
        )
        assertTrue(
            actual = "public class SessionsKoreManifest" in code,
            message = code,
        )
    }

    @Test
    fun givenHttpClients_whenKoinModuleGenerated_thenRegistersThemBeforeViewModels() {
        val code = KoinModuleGenerator
            .generate(
                hint = featureHint,
                viewModels = listOf(element = viewModel),
                httpClients = listOf(
                    ClientInstanceSpec(
                        function = MemberName(
                            packageName = "app.net",
                            simpleName = "authClient",
                        ),
                        name = "auth",
                        params = emptyList(),
                    ),
                    ClientInstanceSpec(
                        function = MemberName(
                            packageName = "app.net",
                            simpleName = "apiClient",
                        ),
                        name = null,
                        params = listOf(
                            element = InjectedParamSpec(
                                name = "httpClient",
                                qualifier = null,
                                nullable = false,
                            ),
                        ),
                    ),
                ),
            ).toString()

        assertContains(
            charSequence = code,
            other = "single<HttpClient> { apiClient(\n",
        )
        assertContains(
            charSequence = code,
            other = "httpClient = get(),",
        )
        assertContains(
            charSequence = code,
            other = "single<HttpClient>(named(\"auth\")) { authClient() }",
        )
        assertTrue(
            actual = code.indexOf(string = "single<HttpClient>") < code.indexOf(string = "viewModel {"),
            message = code,
        )
    }

    @Test
    fun givenSingleExtraBinding_whenGenerated_thenUsesInfixBind() {
        val clock = ClassName(
            packageName = "app.sessions",
            "SystemClock",
        )
        val code = KoinModuleGenerator
            .generate(
                hint = featureHint,
                viewModels = emptyList(),
                generalDefinitions = listOf(
                    element = DefinitionSpec(
                        kind = DefinitionSpec.Kind.SINGLE,
                        type = clock,
                        creation = DefinitionSpec.Creation.Constructor(type = clock),
                        binds = listOf(
                            element = ClassName(
                                packageName = "app.sessions",
                                "Clock",
                            ),
                        ),
                    ),
                ),
            ).toString()

        assertContains(
            charSequence = code,
            other = "single { SystemClock() } bind Clock::class",
        )
    }

    @Test
    fun givenLayerDefinitions_whenGenerated_thenKeepsGroupOrderAndRegistrationTypes() {
        val store = ClassName(
            packageName = "app.sessions",
            "SessionStore",
        )
        val remote = ClassName(
            packageName = "app.sessions",
            "SessionRemoteDS",
        )
        val repository = ClassName(
            packageName = "app.sessions",
            "SessionRepository",
        )
        val implementation = ClassName(
            packageName = "app.sessions",
            "SessionRepositoryImpl",
        )
        val useCase = ClassName(
            packageName = "app.sessions",
            "LoadSessionUC",
        )
        val http = ClassName(
            packageName = "app.net",
            "Transport",
        )
        val code = KoinModuleGenerator
            .generate(
                hint = featureHint,
                viewModels = listOf(element = viewModel),
                httpClients = listOf(
                    element = ClientInstanceSpec(
                        function = MemberName(
                            packageName = "app.net",
                            simpleName = "apiClient",
                        ),
                        name = null,
                        params = emptyList(),
                    ),
                ),
                generalDefinitions = listOf(
                    DefinitionSpec(
                        kind = DefinitionSpec.Kind.SINGLE,
                        type = store,
                        creation = DefinitionSpec.Creation.Constructor(type = store),
                        binds = listOf(
                            ClassName(
                                packageName = "app.sessions",
                                "Store",
                            ),
                            ClassName(
                                packageName = "app.sessions",
                                "Cache",
                            ),
                        ),
                        name = "session",
                    ),
                    DefinitionSpec(
                        kind = DefinitionSpec.Kind.FACTORY,
                        type = http,
                        creation = DefinitionSpec.Creation.Function(
                            member = MemberName(
                                packageName = "app.net",
                                simpleName = "httpClient",
                            ),
                        ),
                        params = listOf(
                            element = InjectedParamSpec(
                                name = "engine",
                                qualifier = null,
                                nullable = false,
                            ),
                        ),
                    ),
                ),
                dataSources = listOf(
                    element = DefinitionSpec(
                        kind = DefinitionSpec.Kind.FACTORY,
                        type = remote,
                        creation = DefinitionSpec.Creation.Constructor(type = remote),
                    ),
                ),
                repositories = listOf(
                    element = DefinitionSpec(
                        kind = DefinitionSpec.Kind.FACTORY,
                        type = repository,
                        creation = DefinitionSpec.Creation.Constructor(type = implementation),
                        params = listOf(
                            element = InjectedParamSpec(
                                name = "remote",
                                qualifier = null,
                                nullable = false,
                            ),
                        ),
                    ),
                ),
                useCases = listOf(
                    element = DefinitionSpec(
                        kind = DefinitionSpec.Kind.FACTORY,
                        type = useCase,
                        creation = DefinitionSpec.Creation.Constructor(type = useCase),
                    ),
                ),
            ).toString()

        val ordered = listOf(
            "single<HttpClient> { apiClient() }",
            "factory<Transport> { httpClient(\n",
            "single(named(\"session\")) { SessionStore() }.also { it bind Store::class } bind Cache::class",
            "factory { SessionRemoteDS() }",
            "factory<SessionRepository> { SessionRepositoryImpl(\n",
            "factory { LoadSessionUC() }",
            "viewModel {",
        )
        ordered.forEach {
            assertContains(
                charSequence = code,
                other = it,
            )
        }
        val positions = ordered.map { code.indexOf(string = it) }
        assertEquals(
            expected = positions.sorted(),
            actual = positions,
            message = code,
        )
        assertContains(
            charSequence = code,
            other = "engine = get(),",
        )
        assertContains(
            charSequence = code,
            other = "remote = get(),",
        )
        assertContains(
            charSequence = code,
            other = "import org.koin.dsl.bind",
        )
    }

    @Test
    fun givenFeatureUsingNetworking_whenManifestGenerated_thenAddsHttpClientManifest() {
        val manifest = KoreManifestSpec(
            module = ClassName(
                packageName = "app.sessions",
                "SessionsKore",
            ),
            httpClients = listOf(null, "auth"),
            remoteClients = listOf(
                element = RemoteClientRequirement(
                    client = "maps",
                    contract = "app.sessions.NotesRemoteDS",
                    module = ":feature:sessions",
                ),
            ),
        )

        val code = ManifestGenerator.generate(manifest = manifest).toString()

        assertContains(
            charSequence = code,
            other = "@KoreManifest",
        )
        assertContains(
            charSequence = code,
            other = "@HttpClientManifest",
        )
        assertContains(
            charSequence = code,
            other = "provided = [\"\", \"auth\"]",
        )
        assertContains(
            charSequence = code,
            other = "requiredBy = [\"app.sessions.NotesRemoteDS\"]",
        )
        assertContains(
            charSequence = code,
            other = "required = [\"maps\"]",
        )
        assertContains(
            charSequence = code,
            other = "requiredIn = [\":feature:sessions\"]",
        )
    }

    @Test
    fun givenFeatureWithoutNetworking_whenManifestGenerated_thenHasNoHttpClientManifest() {
        val code = ManifestGenerator
            .generate(
                manifest = KoreManifestSpec(
                    module = ClassName(
                        packageName = "app.sessions",
                        "SessionsKore",
                    ),
                ),
            ).toString()

        assertContains(
            charSequence = code,
            other = "@file:OptIn(KoreInternalApi::class)",
        )
        assertFalse(
            actual = "HttpClientManifest" in code,
            message = code,
        )
    }
}
