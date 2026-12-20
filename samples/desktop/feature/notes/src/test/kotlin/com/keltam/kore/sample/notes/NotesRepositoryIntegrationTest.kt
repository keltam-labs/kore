package com.keltam.kore.sample.notes

import com.keltam.kore.output.Output
import com.keltam.kore.sample.notes.data.NotesRemoteDSImpl
import com.keltam.kore.sample.notes.data.NotesRepositoryImpl
import com.keltam.kore.sample.notes.domain.error.NotesError
import com.keltam.kore.test.fakeHttpClient
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class NotesRepositoryIntegrationTest {
    @Test
    fun givenNoteText_whenSubmitted_thenReturnsServerModel() = runTest {
        val client = fakeHttpClient { request ->
            assertEquals(
                expected = HttpMethod.Post,
                actual = request.method,
            )
            assertEquals(
                expected = "/notes",
                actual = request.url.encodedPath,
            )
            assertEquals(
                expected = """{"text":"bread"}""",
                actual = request.body.toByteArray().decodeToString(),
            )
            respond(
                content = """{"id":1,"text":"Bread"}""",
                headers = headersOf(
                    name = HttpHeaders.ContentType,
                    value = "application/json",
                ),
            )
        }
        try {
            val remote = NotesRemoteDSImpl(
                client = client,
                errorMapper = null,
            )
            val repository = NotesRepositoryImpl(remote = remote)

            val result = repository.add(text = "bread")

            assertEquals(
                expected = Output.Success(data = buildNote(text = "Bread")),
                actual = result,
            )
        } finally {
            client.close()
        }
    }

    @Test
    fun givenHttpRejection_whenSaving_thenReturnsDomainError() = runTest {
        val client = fakeHttpClient {
            respond(
                content = "",
                status = HttpStatusCode.BadRequest,
            )
        }
        try {
            val remote = NotesRemoteDSImpl(
                client = client,
                errorMapper = null,
            )
            val repository = NotesRepositoryImpl(remote = remote)

            val result = repository.add(text = "bread")

            assertEquals(
                expected = Output.Failure(error = NotesError()),
                actual = result,
            )
        } finally {
            client.close()
        }
    }
}
