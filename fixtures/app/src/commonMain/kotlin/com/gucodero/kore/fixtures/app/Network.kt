package com.gucodero.kore.fixtures.app

import com.gucodero.kore.ktorfit.KtorfitInstance
import de.jensklingenberg.ktorfit.Ktorfit
import io.ktor.client.HttpClient

/** La instancia de Ktorfit por defecto, que usa la `NotesRemote` de la feature. Su `HttpClient` se pide a Koin. */
@KtorfitInstance
internal fun apiKtorfit(httpClient: HttpClient): Ktorfit =
    Ktorfit.Builder().baseUrl("https://api.example/").httpClient(httpClient).build()
