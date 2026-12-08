package com.gucodero.kore.mcp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KoreMcpTest {
    @Test
    fun versionedHelloAndNavigationRoundTrip() {
        val hello = BridgeMessage("hello", BridgeProtocol, "test-token", "demo", "desktop", "1")
        val encoded = bridgeJson.encodeToString(hello)
        assertTrue("\"protocol\":1" in encoded)
        assertFalse("test-token" in hello.toString())
        assertEquals(hello, bridgeJson.decodeFromString<BridgeMessage>(encoded))

        val event = bridgeJson.decodeFromString<BridgeMessage>(
            """{"type":"navigation","event":{"host":"main","from":null,"to":{"type":"Note","arguments":{}}}}""",
        )
        assertTrue(event.event is JsonObject)
        assertEquals(event, bridgeJson.decodeFromString<BridgeMessage>(bridgeJson.encodeToString(event)))
    }

    @Test
    fun correlationAndToolErrors() = runTest {
        val request = BridgeMessage(id = "7", name = "kore_screen", arguments = JsonObject(emptyMap()))
        val reply = handleBridgeCall(request) { name, arguments ->
            assertEquals("kore_screen", name)
            assertEquals(JsonObject(emptyMap()), arguments)
            JsonObject(mapOf("screens" to bridgeJson.parseToJsonElement("[]")))
        }
        assertEquals("7", reply.id)
        assertEquals("""{"screens":[]}""", reply.result.toString())
        val denied = handleBridgeCall(request) { _, _ ->
            bridgeJson.parseToJsonElement("""{"error":{"code":"denied","message":"sin permiso"}}""")
        }
        assertEquals(BridgeError("denied", "sin permiso"), denied.error)
        val failed = handleBridgeCall(request) { _, _ -> error("error interno") }
        assertEquals("tool_failed", failed.error?.code)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun reconnectsWithBackoffAndResetsAfterHandshake() = runTest {
        val attempts = mutableListOf<Long>()
        val job = launch {
            retryBridge { connected ->
                attempts += currentTime
                when (attempts.size) {
                    1 -> error("servidor apagado")
                    2 -> throw CancellationException("sesión cancelada por el motor")
                    3 -> connected()
                    else -> awaitCancellation()
                }
            }
        }
        advanceTimeBy(1_100)
        job.cancelAndJoin()
        assertEquals(listOf(0L, 250L, 750L, 1_000L), attempts)
    }

    @Test
    fun historySkipsPreviouslySentEvents() {
        val first = JsonPrimitive(1)
        val second = JsonPrimitive(2)
        val third = JsonPrimitive(3)
        assertEquals(listOf(third), newHistory(listOf(first, second), listOf(second, third)))
        assertEquals(emptyList(), newHistory(listOf(second, third), listOf(second, third)))
    }
}
