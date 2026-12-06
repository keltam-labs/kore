package com.gucodero.kore.sample.app

import com.gucodero.kore.ktorfit.Api
import com.gucodero.kore.ktorfit.KtorfitInstance
import de.jensklingenberg.ktorfit.Ktorfit
import de.jensklingenberg.ktorfit.http.GET
import de.jensklingenberg.ktorfit.http.POST
import io.ktor.client.HttpClient

/** El nombre de la instancia de Ktorfit del servidor de estado. */
internal const val STATUS_KTORFIT = "status"

/** La instancia por defecto: la usa la `NotesApi` de la feature, que no declara ninguna. */
@KtorfitInstance
internal fun notesKtorfit(httpClient: HttpClient): Ktorfit =
    Ktorfit.Builder().baseUrl("https://notas.example/").httpClient(httpClient).build()

/** Otra instancia, con nombre: la usan las APIs con el alias [StatusServerApi]. */
@KtorfitInstance(name = STATUS_KTORFIT)
internal fun statusKtorfit(httpClient: HttpClient): Ktorfit =
    Ktorfit.Builder().baseUrl("https://estado.example/").httpClient(httpClient).build()

/** Un alias de `@Api`: cada interfaz que lo lleva usa la instancia [STATUS_KTORFIT] sin repetir su nombre. */
@Api(ktorfit = STATUS_KTORFIT)
internal annotation class StatusServerApi

@StatusServerApi
internal interface StatusApi {
    @GET("status")
    suspend fun status(): String

    /** Vuelve las notas del servidor a las de fábrica. */
    @POST("reset")
    suspend fun reset(): String
}
