package com.keltam.kore.networking

import com.keltam.kore.KoreInternalApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement

/** Convierte un escalar incorporado al árbol JSON que procesa ContentNegotiation. */
@KoreInternalApi
public inline fun <reified T> encodeNetworkScalar(value: T): JsonElement = Json.encodeToJsonElement(value = value)

/** Lee un escalar incorporado del árbol JSON que decodifica ContentNegotiation. */
@KoreInternalApi
public inline fun <reified T> decodeNetworkScalar(value: JsonElement): T = Json.decodeFromJsonElement(json = value)
