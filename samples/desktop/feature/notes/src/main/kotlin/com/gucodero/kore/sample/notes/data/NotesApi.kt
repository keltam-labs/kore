package com.gucodero.kore.sample.notes.data

import com.gucodero.kore.ktorfit.Api
import de.jensklingenberg.ktorfit.http.Body
import de.jensklingenberg.ktorfit.http.DELETE
import de.jensklingenberg.ktorfit.http.GET
import de.jensklingenberg.ktorfit.http.POST
import de.jensklingenberg.ktorfit.http.Path

/**
 * El servidor de notas. Usa la instancia de Ktorfit por defecto, que aporta `core:network`. Kore comprueba al
 * compilar la app que exista. Las respuestas de consulta y alta codifican las notas como JSON.
 */
@Api
interface NotesApi {
    @GET("notes")
    suspend fun notes(): String

    /** Agrega una nota y devuelve la creada. */
    @POST("notes")
    suspend fun add(@Body text: String): String

    @DELETE("notes/{id}")
    suspend fun delete(@Path("id") id: Int): String
}
