package com.gucodero.kore.fixtures.notes

import com.gucodero.kore.ktorfit.Api
import de.jensklingenberg.ktorfit.http.GET

/**
 * Una API de Ktorfit que la feature no sabe crear: pide la instancia por defecto, que declara la app. Kore la registra
 * en Koin con la función que genera Ktorfit (`createNotesRemote()`) y anota en el manifiesto lo que pide.
 */
@Api
public interface NotesRemote {
    @GET("notes")
    public suspend fun notes(): String
}
