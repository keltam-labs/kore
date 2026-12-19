package com.keltam.kore.fixtures.app

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.fixtures.notes.Note
import com.keltam.kore.fixtures.notes.NotesReader
import com.keltam.kore.fixtures.notes.NotesReads
import com.keltam.kore.fixtures.notes.NotesRemoteDS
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
 * El registro que genera Kore, en cada target: Koin crea los ViewModels de la app y de la feature con sus
 * dependencias. Cada intent llega a su `@Action` y el registro generado conecta cada fuente con su cliente HTTP.
 */
class WiringTest {
    private fun koin(): Koin = koinApplication {
        // En la app, el SavedStateHandle lo da la pantalla al crear el ViewModel; aquí, uno vacío.
        modules(AppKore().koinModules + appModule + module { factory { SavedStateHandle() } })
    }.koin

    @Test
    fun givenAppKoinModules_whenAppViewModelReceivesIntent_thenItsActionRuns() = runKoreTest {
        val viewModel = koin().get<HomeViewModel>()

        viewModel.execUiIntent(HomeUiIntent.Visit)
        viewModel.execUiIntent(HomeUiIntent.Visit)
        awaitIdle(viewModel)

        assertEquals(2, viewModel.uiState.visits)
    }

    @Test
    fun givenAppKoinModules_whenFeatureViewModelReceivesIntents_thenEachReachesItsActionWithItsDependencies() =
        runKoreTest {
            val viewModel = koin().get<NotesViewModel>()

            viewModel.execUiIntent(NotesUiIntent.Add(" first "))
            viewModel.execUiIntent(NotesUiIntent.Add("second"))
            awaitIdle(viewModel)
            assertEquals(listOf("FIRST", "SECOND"), viewModel.uiState.notes)

            viewModel.execUiIntent(NotesUiIntent.Clear)
            awaitIdle(viewModel)
            assertEquals(emptyList(), viewModel.uiState.notes)
        }

    @Test
    fun givenAppKoinModules_whenResolvingLayers_thenUsesTheDefaultHttpClientAndRegistersCustomSources() = runTest {
        val response = "Notas remotas"
        val client = fakeHttpClient { request ->
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("/notes", request.url.encodedPath)
            respond(
                """{"text":"$response"}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val application = koinApplication {
            modules(AppKore().koinModules + module { single { NotesClientConfig(client) } })
        }
        val koin = application.koin
        try {
            assertEquals(Output.Success(Note(response)), koin.get<NotesRemoteDS>().notes())
            val repository = koin.get<NotesRepository>()
            assertEquals(response, repository.notes())
            assertEquals("Notas", repository.cachedNotes())
            assertNotSame(repository, koin.get<NotesRepository>())
            assertNull(koin.getOrNull<NotesRepositoryImpl>())
            assertEquals(ReadNotesResult("Notas: $response"), koin.get<ReadNotesUC>()(ReadNotesParams("Notas: ")))
            assertNotSame(koin.get<NotesMemoryDS>(), koin.get<NotesMemoryDS>())
            assertNotSame(koin.get<AppMemoryDS>(), koin.get<AppMemoryDS>())

            val reads = koin.get<NotesReads>()
            reads.refresh()
            assertSame(reads, koin.get<NotesReads>())

            val reader = koin.get<NotesReader>()
            assertNotSame(reader, koin.get<NotesReader>())
            assertSame(reads, reader.reads)
            assertEquals(response, reader.reads.lastRead)
        } finally {
            application.close()
            client.close()
        }
    }

    @Test
    fun givenGeneratedRemoteContract_whenTheAppCallsIt_thenUsesTheNamedClient() = runTest {
        val client = fakeHttpClient { request ->
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("https://api.example/status", request.url.toString())
            respond(
                "\"disponible\"",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val application = koinApplication {
            modules(AppKore().koinModules + module { single { StatusClientConfig(client) } })
        }
        try {
            val remote = application.koin.get<StatusRemoteDS>()
            assertEquals(Output.Success("disponible"), remote.status("https://api.example/status"))
        } finally {
            application.close()
            client.close()
        }
    }
}
