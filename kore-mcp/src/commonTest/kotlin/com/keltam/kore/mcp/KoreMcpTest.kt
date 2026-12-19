package com.keltam.kore.mcp

import com.keltam.kore.driver.KoreDriver
import com.keltam.kore.driver.KoreDriverPolicy
import com.keltam.kore.driver.KoreOperation
import com.keltam.kore.navigation.KoreNavigation
import io.ktor.client.plugins.plugin
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KoreMcpTest {
    @Test
    fun givenSuspendedReply_whenSendTimesOut_thenSessionFailsAndPermitIsReleased() = runTest {
        val calls = Semaphore(
            1,
            acquiredPermits = 1,
        )
        val request = BridgeMessage(
            id = "1",
            name = "kore_screen",
        )
        assertFailsWith<BridgeReplyTimeout> {
            coroutineScope {
                launch {
                    replyToBridgeCall(request, calls, { _, _ -> JsonPrimitive(true) }) { awaitCancellation() }
                }
            }
        }
        assertEquals(1, calls.availablePermits)
    }

    @Test
    fun givenPendingReply_whenSessionIsCancelled_thenReleasesPermitWithoutTransportFailure() = runTest {
        val calls = Semaphore(
            1,
            acquiredPermits = 1,
        )
        val request = BridgeMessage(
            id = "1",
            name = "kore_screen",
        )
        val sending = CompletableDeferred<Unit>()
        val job = launch {
            replyToBridgeCall(request, calls, { _, _ -> JsonPrimitive(true) }) {
                sending.complete(Unit)
                awaitCancellation()
            }
        }
        sending.await()
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertEquals(1, calls.availablePermits)
    }

    @Test
    fun givenDriverErrors_whenBridged_thenOnlyStandaloneErrorsFail() = runTest {
        val request = BridgeMessage(
            id = "1",
            name = "kore_navigate",
        )
        for (code in listOf("unknown_route", "validation")) {
            val reply = handleBridgeCall(request) { _, _ ->
                bridgeJson.parseToJsonElement("""{"error":{"code":"$code","message":"detalle"}}""")
            }
            assertEquals(BridgeError(code, "detalle"), reply.error)
            assertNull(reply.result)
        }
        val partial = bridgeJson.parseToJsonElement(
            """{"state":null,"error":{"code":"execution","message":"detalle"}}""",
        )
        val reply = handleBridgeCall(request.copy(name = "kore_dispatch")) { _, _ -> partial }
        assertNull(reply.error)
        assertEquals(partial, reply.result)
    }

    @Test
    fun constructsPlatformBridgeClientWithSupportedFrameLimit() {
        val client = bridgeClient()
        try {
            val expected = when (bridgePlatform) {
                "android", "desktop" -> 16L * 1024 * 1024
                else -> Int.MAX_VALUE.toLong()
            }
            assertEquals(expected, client.plugin(WebSockets).maxFrameSize)
        } finally {
            client.close()
        }
    }

    @Test
    fun opensLoopbackBeforeTryingTheEmulatorFallback() = runTest {
        val hosts = listOf("127.0.0.1", "10.0.2.2")
        val attempts = mutableListOf<String>()
        val loopback = openBridge(hosts) { host ->
            attempts += host
            host
        }
        assertEquals("127.0.0.1", loopback)
        assertEquals(listOf("127.0.0.1"), attempts)

        attempts.clear()
        val fallback = openBridge(hosts) { host ->
            attempts += host
            if (host == "127.0.0.1") {
                error("loopback no disponible")
            }
            host
        }
        assertEquals("10.0.2.2", fallback)
        assertEquals(hosts, attempts)
    }

    @Test
    fun versionedHelloAndNavigationRoundTrip() {
        val hello = BridgeMessage(
            type = "hello",
            protocol = BRIDGE_PROTOCOL,
            nonce = "ab".repeat(32),
            project = "0123456789abcdef0123456789abcdef",
            name = "demo",
            platform = "desktop",
            version = "1",
        )
        val encoded = bridgeJson.encodeToString(hello)
        assertTrue("\"protocol\":3" in encoded)
        assertFalse("\"token\"" in encoded)
        assertEquals(hello, bridgeJson.decodeFromString<BridgeMessage>(encoded))

        val event = bridgeJson.decodeFromString<BridgeMessage>(
            """{"type":"navigation","event":{"host":"main","from":null,"to":{"type":"Note","arguments":{}}}}""",
        )
        assertTrue(event.event is JsonObject)
        assertEquals(event, bridgeJson.decodeFromString<BridgeMessage>(bridgeJson.encodeToString(event)))
    }

    @Test
    fun mutualHandshakeRejectsInvalidAndReplayedCliProofs() = runTest {
        val project = "0123456789abcdef0123456789abcdef"
        val key = "70865f3cef00e07c7a82c5f27b578b1ec8d4c9089391ab077c2bb2e1d270c229".hexToByteArray()
        val nonceCli = "01".repeat(32)
        val challenge = BridgeMessage(
            type = "challenge",
            protocol = BRIDGE_PROTOCOL,
            nonce = nonceCli,
        )
        val hello = BridgeMessage(
            type = "hello",
            protocol = BRIDGE_PROTOCOL,
            project = project,
        )
        assertEquals(
            "99b4c10830480c018a3b2f73b85f198a5d573fc8f7d3e68cba0d592fcdf5d541",
            bridgeProof(key, "app|$nonceCli|${"02".repeat(32)}"),
        )

        var previousReply: BridgeMessage? = null
        var lastNonce = ""

        suspend fun handshake(response: suspend (String) -> BridgeMessage) {
            var sent: BridgeMessage? = null
            authenticateBridge(
                key,
                hello,
                receive = {
                    val outgoing = sent
                    if (outgoing == null) challenge else response(checkNotNull(outgoing.nonce))
                },
                send = { outgoing ->
                    val nonce = checkNotNull(outgoing.nonce)
                    assertNotEquals(lastNonce, nonce)
                    lastNonce = nonce
                    assertEquals(bridgeProof(key, "app|$nonceCli|$nonce"), outgoing.proof)
                    assertEquals(project, outgoing.project)
                    assertFalse(key.toHexString() in bridgeJson.encodeToString(outgoing))
                    sent = outgoing
                },
            )
        }

        handshake { nonce ->
            BridgeMessage(
                type = "hello_ok",
                protocol = BRIDGE_PROTOCOL,
                id = "app-1",
                proof = bridgeProof(key, "cli|$nonce|$nonceCli"),
            ).also { previousReply = it }
        }
        val rejected = assertFailsWith<IllegalStateException> {
            handshake {
                BridgeMessage(
                    type = "hello_error",
                    protocol = BRIDGE_PROTOCOL,
                    error = BridgeError("wrong_project", "la app pertenece a otro proyecto"),
                )
            }
        }
        assertEquals("la CLI está conectada a otro proyecto", bridgeFailureReason(rejected))
        assertFailsWith<IllegalStateException> {
            handshake { checkNotNull(previousReply).copy(proof = "00".repeat(32)) }
        }
        assertFailsWith<IllegalStateException> {
            // La CLI repite el challenge y su respuesta anterior, pero la app genera otro nonce.
            handshake { checkNotNull(previousReply) }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun deniedHistoryAndSpecLeaveScreenAvailable() = runTest {
        val driver = KoreDriver(
            KoreNavigation(),
            """{"schemaVersion":4,"modules":[{"screens":[{"route":{"type":"Note"}}]}]}""",
            KoreDriverPolicy { it != KoreOperation.History && it != KoreOperation.Spec },
        )
        assertNull(driver.historyJson())
        val catalog = driver.bridgeCatalog()
        assertNull(catalog.spec)
        assertEquals("forbidden", catalog.error?.code)
        val tools = checkNotNull(catalog.tools).map { it.name }
        assertTrue("kore_screen" in tools)
        assertFalse("kore_history" in tools)
        assertFalse("kore_spec" in tools)
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val reply = handleBridgeCall(
                BridgeMessage(
                    id = "1",
                    name = "kore_screen",
                ),
                driver::call,
            )
            assertNull(reply.error)
            assertEquals("""{"screens":[]}""", reply.result.toString())
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun correlationAndToolErrors() = runTest {
        val request = BridgeMessage(
            id = "7",
            name = "kore_screen",
            arguments = JsonObject(emptyMap()),
        )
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

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun logsRepeatedFailuresSparinglyAndReportsChangesImmediately() = runTest {
        val reported = mutableListOf<Triple<String, String, Int>>()
        var stage = "apertura"
        var attempts = 0
        val job = launch {
            retryBridge(
                onFailure = { reason, count -> reported += Triple(stage, reason, count) },
                stage = { stage },
            ) { connected ->
                attempts++
                if (attempts <= 11) {
                    connected()
                    error("mensaje que no debe aparecer en el log")
                }
                stage = "autenticación"
                when (attempts) {
                    12 -> error("cambió la etapa")
                    13 -> throw IllegalArgumentException("cambió el error")
                    else -> awaitCancellation()
                }
            }
        }
        advanceTimeBy(5_000)
        job.cancelAndJoin()
        assertEquals(
            listOf(
                Triple("apertura", "IllegalStateException", 1),
                Triple("apertura", "IllegalStateException", 10),
                Triple("autenticación", "IllegalStateException", 1),
                Triple("autenticación", "IllegalArgumentException", 1),
            ),
            reported,
        )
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
