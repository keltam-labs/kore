package com.gucodero.kore.sample.notes

import com.gucodero.kore.output.Output
import com.gucodero.kore.sample.notes.data.NotesRemoteDS
import com.gucodero.kore.sample.notes.data.NotesRemoteDSImpl
import com.gucodero.kore.sample.notes.domain.Note
import com.gucodero.kore.test.fakeHttpClient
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
            assertEquals("/notes", request.url.encodedPath)
            respond(
                content = """[{"id":1,"text":"Comprar pan"}]""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        try {
            val remote: NotesRemoteDS = NotesRemoteDSImpl(client, null)
            assertEquals(Output.Success(listOf(Note(1, "Comprar pan"))), remote.notes())
        } finally {
            client.close()
        }
    }
}
