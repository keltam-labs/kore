package com.gucodero.kore.networking

import com.gucodero.kore.KoreInternalApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement

/** Convierte un escalar incorporado al árbol JSON que procesa ContentNegotiation. */
@KoreInternalApi
public inline fun <reified T> encodeNetworkScalar(value: T): JsonElement = Json.encodeToJsonElement(value)

/** Lee un escalar incorporado del árbol JSON que decodifica ContentNegotiation. */
@KoreInternalApi
public inline fun <reified T> decodeNetworkScalar(value: JsonElement): T = Json.decodeFromJsonElement(value)
