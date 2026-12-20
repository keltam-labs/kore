package com.keltam.kore.networking

import com.keltam.kore.KoreInternalApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement

/** Converts a built-in scalar to the JSON tree processed by ContentNegotiation. */
@KoreInternalApi
public inline fun <reified T> encodeNetworkScalar(value: T): JsonElement = Json.encodeToJsonElement(value = value)

/** Reads a built-in scalar from the JSON tree decoded by ContentNegotiation. */
@KoreInternalApi
public inline fun <reified T> decodeNetworkScalar(value: JsonElement): T = Json.decodeFromJsonElement(json = value)
