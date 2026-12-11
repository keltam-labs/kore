package com.gucodero.kore.fixtures.app

import com.gucodero.kore.fixtures.notes.STATUS_CLIENT
import com.gucodero.kore.ktorfit.KtorfitInstance
import com.gucodero.kore.networking.HttpClientInstance
import de.jensklingenberg.ktorfit.Ktorfit
import io.ktor.client.HttpClient

/** La instancia de Ktorfit por defecto, que usa la `NotesRemote` de la feature. Su `HttpClient` se pide a Koin. */
@KtorfitInstance
internal fun apiKtorfit(httpClient: HttpClient): Ktorfit =
    Ktorfit.Builder().baseUrl("https://api.example/").httpClient(httpClient).build()

internal class StatusClientConfig(val client: HttpClient)

@HttpClientInstance(STATUS_CLIENT)
internal fun statusHttpClient(config: StatusClientConfig): HttpClient = config.client
