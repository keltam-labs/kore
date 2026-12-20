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
    fun `Dado un texto cuando se envia entonces se obtiene el modelo del servidor`() = runTest {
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
                expected = """{"text":"pan"}""",
                actual = request.body.toByteArray().decodeToString(),
            )
            respond(
                content = """{"id":1,"text":"Pan"}""",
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

            val result = repository.add(text = "pan")

            assertEquals(
                expected = Output.Success(data = buildNote(text = "Pan")),
                actual = result,
            )
        } finally {
            client.close()
        }
    }

    @Test
    fun `Dado un rechazo HTTP cuando se guarda entonces se recibe el error de dominio`() = runTest {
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

            val result = repository.add(text = "pan")

            assertEquals(
                expected = Output.Failure(error = NotesError()),
                actual = result,
            )
        } finally {
            client.close()
        }
    }
}
