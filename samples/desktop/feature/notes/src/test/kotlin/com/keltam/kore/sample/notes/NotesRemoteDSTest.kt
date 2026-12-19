package com.keltam.kore.sample.notes

import com.keltam.kore.output.Output
import com.keltam.kore.sample.notes.data.NotesRemoteDS
import com.keltam.kore.sample.notes.data.NotesRemoteDSImpl
import com.keltam.kore.sample.notes.domain.Note
import com.keltam.kore.test.fakeHttpClient
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class NotesRemoteDSTest {
    @Test
    fun givenJsonResponse_whenReadingNotes_thenMapsDtosToDomain() = runTest {
        val client = fakeHttpClient { request ->
            assertEquals(
                expected = "/notes",
                actual = request.url.encodedPath,
            )
            respond(
                content = """[{"id":1,"text":"Comprar pan"}]""",
                headers = headersOf(
                    name = HttpHeaders.ContentType,
                    value = "application/json",
                ),
            )
        }
        try {
            val remote: NotesRemoteDS = NotesRemoteDSImpl(
                client = client,
                errorMapper = null,
            )
            assertEquals(
                expected = Output.Success(
                    data = listOf(
                        element = Note(
                            id = 1,
                            text = "Comprar pan",
                        ),
                    ),
                ),
                actual = remote.notes(),
            )
        } finally {
            client.close()
        }
    }
}
