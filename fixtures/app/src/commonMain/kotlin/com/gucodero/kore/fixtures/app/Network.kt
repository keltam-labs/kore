package com.gucodero.kore.fixtures.app

import com.gucodero.kore.fixtures.notes.STATUS_CLIENT
import com.gucodero.kore.networking.HttpClientInstance
import io.ktor.client.HttpClient

/** El cliente por defecto de la app. En las pruebas, Koin recibe un cliente simulado. */
@HttpClientInstance
internal fun notesHttpClient(config: NotesClientConfig): HttpClient = config.client

internal class NotesClientConfig(val client: HttpClient)

internal class StatusClientConfig(val client: HttpClient)

@HttpClientInstance(STATUS_CLIENT)
internal fun statusHttpClient(config: StatusClientConfig): HttpClient = config.client
