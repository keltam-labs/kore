package com.gucodero.kore.sample.notes.data

import com.gucodero.kore.ktorfit.Api
import de.jensklingenberg.ktorfit.http.Body
import de.jensklingenberg.ktorfit.http.DELETE
import de.jensklingenberg.ktorfit.http.GET
import de.jensklingenberg.ktorfit.http.POST
import de.jensklingenberg.ktorfit.http.Path

/**
 * El servidor de notas. Usa la instancia de Ktorfit por defecto, que la feature no declara: la declara la app, y Kore
 * comprueba al compilarla que exista. Cada nota viaja como una línea `id|texto`.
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
