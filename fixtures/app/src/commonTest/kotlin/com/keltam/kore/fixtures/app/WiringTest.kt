package com.keltam.kore.fixtures.app

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.fixtures.notes.Note
import com.keltam.kore.fixtures.notes.NotesReader
import com.keltam.kore.fixtures.notes.NotesReads
import com.keltam.kore.fixtures.notes.NotesRemoteDS
import com.keltam.kore.fixtures.notes.NotesUiEffect
import com.keltam.kore.fixtures.notes.NotesUiIntent
import com.keltam.kore.fixtures.notes.NotesViewModel
import com.keltam.kore.fixtures.notes.StatusRemoteDS
import com.keltam.kore.fixtures.notes.data.NotesMemoryDS
import com.keltam.kore.fixtures.notes.data.NotesRepositoryImpl
import com.keltam.kore.fixtures.notes.domain.NotesRepository
import com.keltam.kore.fixtures.notes.domain.ReadNotesParams
import com.keltam.kore.fixtures.notes.domain.ReadNotesResult
import com.keltam.kore.fixtures.notes.domain.ReadNotesUC
import com.keltam.kore.output.Output
import com.keltam.kore.test.awaitIdle
import com.keltam.kore.test.collectUiEffects
import com.keltam.kore.test.fakeHttpClient
import com.keltam.kore.test.runKoreTest
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.koin.core.Koin
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame

/**
 * On each target, Koin uses the generated registrations to create app and feature ViewModels with their dependencies.
 * Each intent reaches its `@Action`, and the generated code connects each data source to its HTTP client.
 */
class WiringTest {
    private fun koin(): Koin = koinApplication {
        // The screen supplies a SavedStateHandle when creating the ViewModel. Use an empty one here.
        modules(modules = AppKore().koinModules + appModule + module { factory { SavedStateHandle() } })
    }.koin

    @Test
    fun givenAppKoinModules_whenAppViewModelReceivesIntent_thenItsActionRuns() = runKoreTest {
        val viewModel = koin().get<HomeViewModel>()

        viewModel.execUiIntent(intent = HomeUiIntent.Visit)
        viewModel.execUiIntent(intent = HomeUiIntent.Visit)
        awaitIdle(owner = viewModel)

        assertEquals(
            expected = 2,
            actual = viewModel.uiState.visits,
        )
    }

    @Test
    fun givenAppKoinModules_whenFeatureViewModelReceivesIntents_thenEachReachesItsActionWithItsDependencies() =
        runKoreTest {
            val viewModel = koin().get<NotesViewModel>()
            val effects = collectUiEffects(handler = viewModel)

            viewModel.execUiIntent(intent = NotesUiIntent.Add(text = " first "))
            viewModel.execUiIntent(intent = NotesUiIntent.Add(text = "second"))
            awaitIdle(owner = viewModel)
            assertEquals(
                expected = listOf("FIRST", "SECOND"),
                actual = viewModel.uiState.notes,
            )

            viewModel.execUiIntent(intent = NotesUiIntent.Clear)
            awaitIdle(owner = viewModel)
            assertEquals(
                expected = emptyList(),
                actual = viewModel.uiState.notes,
            )
            assertEquals(
                expected = listOf(
                    NotesUiEffect.Added(text = "FIRST"),
                    NotesUiEffect.Added(text = "SECOND"),
                    NotesUiEffect.Cleared,
                ),
                actual = effects,
            )
        }

    @Test
    fun givenAppKoinModules_whenResolvingLayers_thenUsesTheDefaultHttpClientAndRegistersCustomSources() = runTest {
        val response = "Remote notes"
        val client = fakeHttpClient { request ->
            assertEquals(
                expected = HttpMethod.Get,
                actual = request.method,
            )
            assertEquals(
                expected = "/notes",
                actual = request.url.encodedPath,
            )
            respond(
                content = """{"text":"$response"}""",
                headers = headersOf(
                    name = HttpHeaders.ContentType,
                    value = "application/json",
                ),
            )
        }
        val application = koinApplication {
            modules(modules = AppKore().koinModules + module { single { NotesClientConfig(client = client) } })
        }
        val koin = application.koin
        try {
            assertEquals(
                expected = Output.Success(data = Note(text = response)),
                actual = koin.get<NotesRemoteDS>().notes(),
            )
            val repository = koin.get<NotesRepository>()
            assertEquals(
                expected = response,
                actual = repository.notes(),
            )
            assertEquals(
                expected = "Notes",
                actual = repository.cachedNotes(),
            )
            assertNotSame(
                illegal = repository,
                actual = koin.get<NotesRepository>(),
            )
            assertNull(actual = koin.getOrNull<NotesRepositoryImpl>())
            assertEquals(
                expected = ReadNotesResult(text = "Notes: $response"),
                actual = koin.get<ReadNotesUC>()(params = ReadNotesParams(prefix = "Notes: ")),
            )
            assertNotSame(
                illegal = koin.get<NotesMemoryDS>(),
                actual = koin.get<NotesMemoryDS>(),
            )
            assertNotSame(
                illegal = koin.get<AppMemoryDS>(),
                actual = koin.get<AppMemoryDS>(),
            )

            val reads = koin.get<NotesReads>()
            reads.refresh()
            assertSame(
                expected = reads,
                actual = koin.get<NotesReads>(),
            )

            val reader = koin.get<NotesReader>()
            assertNotSame(
                illegal = reader,
                actual = koin.get<NotesReader>(),
            )
            assertSame(
                expected = reads,
                actual = reader.reads,
            )
            assertEquals(
                expected = response,
                actual = reader.reads.lastRead,
            )
        } finally {
            application.close()
            client.close()
        }
    }

    @Test
    fun givenGeneratedRemoteContract_whenTheAppCallsIt_thenUsesTheNamedClient() = runTest {
        val client = fakeHttpClient { request ->
            assertEquals(
                expected = HttpMethod.Get,
                actual = request.method,
            )
            assertEquals(
                expected = "https://api.example/status",
                actual = request.url.toString(),
            )
            respond(
                content = "\"available\"",
                headers = headersOf(
                    name = HttpHeaders.ContentType,
                    value = "application/json",
                ),
            )
        }
        val application = koinApplication {
            modules(modules = AppKore().koinModules + module { single { StatusClientConfig(client = client) } })
        }
        try {
            val remote = application.koin.get<StatusRemoteDS>()
            assertEquals(
                expected = Output.Success(data = "available"),
                actual = remote.status(endpoint = "https://api.example/status"),
            )
        } finally {
            application.close()
            client.close()
        }
    }
}
