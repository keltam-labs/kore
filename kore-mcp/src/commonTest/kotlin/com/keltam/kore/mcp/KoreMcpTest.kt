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
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KoreMcpTest {
    @Test
    fun givenBridgeErrorCodes_whenSerialized_thenMatchTheProtocol() {
        assertEquals(
            expected = listOf(
                "busy",
                "forbidden",
                "invalid_call",
                "invalid_hello",
                "timed_out",
                "tool_failed",
                "unauthorized",
                "unsupported_protocol",
                "wrong_project",
            ),
            actual = BridgeErrorCode.entries.map { it.wire }.sorted(),
        )
    }

    @Test
    fun givenSuspendedReply_whenSendTimesOut_thenSessionFailsAndPermitIsReleased() = runTest {
        val calls = Semaphore(
            permits = 1,
            acquiredPermits = 1,
        )
        val request = BridgeMessage(
            id = "1",
            name = "kore_screen",
        )
        assertFailsWith<BridgeReplyTimeout> {
            coroutineScope {
                launch {
                    replyToBridgeCall(
                        request = request,
                        calls = calls,
                        call = {
                            _,
                            _,
                            ->
                            JsonPrimitive(value = true)
                        },
                    ) { awaitCancellation() }
                }
            }
        }
        assertEquals(
            expected = 1,
            actual = calls.availablePermits,
        )
    }

    @Test
    fun givenPendingReply_whenSessionIsCancelled_thenReleasesPermitWithoutTransportFailure() = runTest {
        val calls = Semaphore(
            permits = 1,
            acquiredPermits = 1,
        )
        val request = BridgeMessage(
            id = "1",
            name = "kore_screen",
        )
        val sending = CompletableDeferred<Unit>()
        val job = launch {
            replyToBridgeCall(
                request = request,
                calls = calls,
                call = { _, _ -> JsonPrimitive(value = true) },
            ) {
                sending.complete(value = Unit)
                awaitCancellation()
            }
        }
        sending.await()
        job.cancelAndJoin()
        assertTrue(actual = job.isCancelled)
        assertEquals(
            expected = 1,
            actual = calls.availablePermits,
        )
    }

    @Test
    fun givenDriverErrors_whenBridged_thenOnlyStandaloneErrorsFail() = runTest {
        val request = BridgeMessage(
            id = "1",
            name = "kore_navigate",
        )
        for (code in listOf("unknown_route", "validation")) {
            val reply = handleBridgeCall(request = request) { _, _ ->
                bridgeJson.parseToJsonElement(string = """{"error":{"code":"$code","message":"detail"}}""")
            }
            assertEquals(
                expected = BridgeError(
                    code = code,
                    message = "detail",
                ),
                actual = reply.error,
            )
            assertNull(actual = reply.result)
        }
        val partial = bridgeJson.parseToJsonElement(
            string = """{"state":null,"error":{"code":"execution","message":"detail"}}""",
        )
        val reply = handleBridgeCall(request = request.copy(name = "kore_dispatch")) { _, _ -> partial }
        assertNull(actual = reply.error)
        assertEquals(
            expected = partial,
            actual = reply.result,
        )
    }

    @Test
    fun constructsPlatformBridgeClientWithSupportedFrameLimit() {
        val client = bridgeClient()
        try {
            val expected = when (bridgePlatform) {
                "android", "desktop" -> 16L * 1024 * 1024
                else -> Int.MAX_VALUE.toLong()
            }
            assertEquals(
                expected = expected,
                actual = client.plugin(plugin = WebSockets).maxFrameSize,
            )
        } finally {
            client.close()
        }
    }

    @Test
    fun opensLoopbackBeforeTryingTheEmulatorFallback() = runTest {
        val hosts = listOf("127.0.0.1", "10.0.2.2")
        val attempts = mutableListOf<String>()
        val loopback = openBridge(hosts = hosts) { host ->
            attempts += host
            host
        }
        assertEquals(
            expected = "127.0.0.1",
            actual = loopback,
        )
        assertEquals(
            expected = listOf(element = "127.0.0.1"),
            actual = attempts,
        )

        attempts.clear()
        val fallback = openBridge(hosts = hosts) { host ->
            attempts += host
            if (host == "127.0.0.1") {
                error(message = "loopback unavailable")
            }
            host
        }
        assertEquals(
            expected = "10.0.2.2",
            actual = fallback,
        )
        assertEquals(
            expected = hosts,
            actual = attempts,
        )
    }

    @Test
    fun versionedHelloAndNavigationRoundTrip() {
        val hello = BridgeMessage(
            type = "hello",
            protocol = BRIDGE_PROTOCOL,
            nonce = "ab".repeat(n = 32),
            project = "0123456789abcdef0123456789abcdef",
            name = "demo",
            platform = "desktop",
            version = "1",
        )
        val encoded = bridgeJson.encodeToString(value = hello)
        assertTrue(actual = "\"protocol\":4" in encoded)
        assertFalse(actual = "\"token\"" in encoded)
        assertEquals(
            expected = hello,
            actual = bridgeJson.decodeFromString<BridgeMessage>(string = encoded),
        )

        val event = bridgeJson.decodeFromString<BridgeMessage>(
            string = """{"type":"navigation","event":{"host":"main",""" +
                """"from":null,"to":{"type":"Note","arguments":{}}}}""",
        )
        assertTrue(actual = event.event is JsonObject)
        assertEquals(
            expected = event,
            actual = bridgeJson.decodeFromString<BridgeMessage>(string = bridgeJson.encodeToString(value = event)),
        )
    }

    @Test
    fun mutualHandshakeRejectsInvalidAndReplayedCliProofs() = runTest {
        val project = "0123456789abcdef0123456789abcdef"
        val key = "70865f3cef00e07c7a82c5f27b578b1ec8d4c9089391ab077c2bb2e1d270c229".hexToByteArray()
        val nonceCli = "01".repeat(n = 32)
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
            expected = "99b4c10830480c018a3b2f73b85f198a5d573fc8f7d3e68cba0d592fcdf5d541",
            actual = bridgeProof(
                projectKey = key,
                transcript = "app|$nonceCli|${"02".repeat(n = 32)}",
            ),
        )

        val failure = assertFailsWith<IllegalStateException> {
            authenticateBridge(
                projectKey = key,
                hello = hello,
                receive = { challenge.copy(protocol = 3) },
                send = { error(message = "Sent hello to an incompatible CLI") },
            )
        }
        assertEquals(
            expected = "incompatible challenge",
            actual = failure.message,
        )

        var previousReply: BridgeMessage? = null
        var lastNonce = ""

        suspend fun handshake(response: suspend (String) -> BridgeMessage) {
            var sent: BridgeMessage? = null
            authenticateBridge(
                projectKey = key,
                hello = hello,
                receive = {
                    val outgoing = sent
                    if (outgoing == null) challenge else response(checkNotNull(value = outgoing.nonce))
                },
                send = { outgoing ->
                    val nonce = checkNotNull(value = outgoing.nonce)
                    assertNotEquals(
                        illegal = lastNonce,
                        actual = nonce,
                    )
                    lastNonce = nonce
                    assertEquals(
                        expected = bridgeProof(
                            projectKey = key,
                            transcript = "app|$nonceCli|$nonce",
                        ),
                        actual = outgoing.proof,
                    )
                    assertEquals(
                        expected = project,
                        actual = outgoing.project,
                    )
                    assertFalse(actual = key.toHexString() in bridgeJson.encodeToString(value = outgoing))
                    sent = outgoing
                },
            )
        }

        handshake { nonce ->
            BridgeMessage(
                type = "hello_ok",
                protocol = BRIDGE_PROTOCOL,
                id = "app-1",
                proof = bridgeProof(
                    projectKey = key,
                    transcript = "cli|$nonce|$nonceCli",
                ),
            ).also { previousReply = it }
        }
        val rejected = assertFailsWith<IllegalStateException> {
            handshake {
                BridgeMessage(
                    type = "hello_error",
                    protocol = BRIDGE_PROTOCOL,
                    error = BridgeError(
                        code = "wrong_project",
                        message = "the app belongs to another project",
                    ),
                )
            }
        }
        assertEquals(
            expected = "the CLI is connected to another project",
            actual = bridgeFailureReason(error = rejected),
        )
        assertFailsWith<IllegalStateException> {
            handshake { checkNotNull(value = previousReply).copy(proof = "00".repeat(n = 32)) }
        }
        assertFailsWith<IllegalStateException> {
            // The CLI repeats the challenge and its previous response, but the app generates a new nonce.
            handshake { checkNotNull(value = previousReply) }
        }
    }

    @Test
    fun changingSpecPolicyIsReadOncePerCatalog() {
        var reads = 0
        val driver = KoreDriver(
            navigation = KoreNavigation(),
            specJson = """{"schemaVersion":4,"modules":[]}""",
        ) { it != KoreOperation.Spec || ++reads % 2 == 0 }
        val denied = driver.bridgeCatalog()
        assertNull(actual = denied.spec)
        assertFalse(actual = denied.tools.orEmpty().any { it.name == "kore_spec" })
        val allowed = driver.bridgeCatalog()
        assertTrue(actual = allowed.spec != null)
        assertTrue(actual = allowed.tools.orEmpty().any { it.name == "kore_spec" })
        assertEquals(
            expected = 2,
            actual = reads,
        )
    }

    @Test
    fun catalogCapturesFullSpecWhileToolFiltersOnEachCall() = runTest {
        val hidden = """{"route":{"type":"hidden"},"driver":false}"""
        val visible = """{"route":{"type":"note"}}"""
        val source = """{"schemaVersion":4,"modules":[{"screens":[$hidden,$visible]}]}"""
        var allowScreen = false
        val driver = KoreDriver(
            navigation = KoreNavigation(),
            specJson = source,
        ) { it !is KoreOperation.Screen || allowScreen }
        assertEquals(
            expected = source,
            actual = driver.bridgeCatalog().spec.toString(),
        )
        assertEquals(
            expected = """{"schemaVersion":4,"modules":[{"screens":[]}]}""",
            actual = driver.call(name = "kore_spec").toString(),
        )
        allowScreen = true
        assertEquals(
            expected = """{"schemaVersion":4,"modules":[{"screens":[$visible]}]}""",
            actual = driver.call(name = "kore_spec").toString(),
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun deniedHistoryAndSpecLeaveScreenAvailable() = runTest {
        val driver = KoreDriver(
            navigation = KoreNavigation(),
            specJson = """{"schemaVersion":4,"modules":[{"screens":[{"route":{"type":"Note"}}]}]}""",
            policy = KoreDriverPolicy { it != KoreOperation.History && it != KoreOperation.Spec },
        )
        assertNull(actual = driver.historyJson())
        val catalog = driver.bridgeCatalog()
        assertNull(actual = catalog.spec)
        assertEquals(
            expected = "forbidden",
            actual = catalog.error?.code,
        )
        val tools = checkNotNull(value = catalog.tools).map { it.name }
        assertTrue(actual = "kore_screen" in tools)
        assertTrue(actual = "kore_route" in tools)
        assertFalse(actual = "kore_history" in tools)
        assertFalse(actual = "kore_spec" in tools)
        Dispatchers.setMain(dispatcher = StandardTestDispatcher(scheduler = testScheduler))
        try {
            val reply = handleBridgeCall(
                request = BridgeMessage(
                    id = "1",
                    name = "kore_screen",
                ),
                call = driver::call,
            )
            assertNull(actual = reply.error)
            assertEquals(
                expected = """{"screens":[]}""",
                actual = reply.result.toString(),
            )
        } finally {
            Dispatchers.resetMain()
        }
    }

    @OptIn(ExperimentalSerializationApi::class)
    @Test
    fun givenLongInteger_whenEncodingBridgeReply_thenPreservesEveryDigit() = runTest {
        val number = "9007199254740993123456789"
        val request = BridgeMessage(
            id = "7",
            name = "kore_dispatch",
        )
        val reply = handleBridgeCall(request = request) { _, _ ->
            JsonObject(content = mapOf(pair = "state" to JsonUnquotedLiteral(value = number)))
        }
        assertEquals(
            expected = """{"id":"7","result":{"state":$number}}""",
            actual = bridgeJson.encodeToString(value = reply),
        )
    }

    @Test
    fun correlationAndToolErrors() = runTest {
        val request = BridgeMessage(
            id = "7",
            name = "kore_screen",
            arguments = JsonObject(content = emptyMap()),
        )
        val reply = handleBridgeCall(request = request) { name, arguments ->
            assertEquals(
                expected = "kore_screen",
                actual = name,
            )
            assertEquals(
                expected = JsonObject(content = emptyMap()),
                actual = arguments,
            )
            JsonObject(content = mapOf(pair = "screens" to bridgeJson.parseToJsonElement(string = "[]")))
        }
        assertEquals(
            expected = "7",
            actual = reply.id,
        )
        assertEquals(
            expected = """{"screens":[]}""",
            actual = reply.result.toString(),
        )
        val denied = handleBridgeCall(request = request) { _, _ ->
            bridgeJson.parseToJsonElement(string = """{"error":{"code":"denied","message":"permission denied"}}""")
        }
        assertEquals(
            expected = BridgeError(
                code = "denied",
                message = "permission denied",
            ),
            actual = denied.error,
        )
        val failed = handleBridgeCall(request = request) { _, _ -> error(message = "internal error") }
        assertEquals(
            expected = "tool_failed",
            actual = failed.error?.code,
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun reconnectsWithBackoffAndResetsAfterHandshake() = runTest {
        val attempts = mutableListOf<Long>()
        val job = launch {
            retryBridge { connected ->
                attempts += currentTime
                when (attempts.size) {
                    1 -> error(message = "server offline")
                    2 -> throw CancellationException("session cancelled by the engine")
                    3 -> connected()
                    else -> awaitCancellation()
                }
            }
        }
        advanceTimeBy(delayTimeMillis = 1_100)
        job.cancelAndJoin()
        assertEquals(
            expected = listOf(0L, 250L, 750L, 1_000L),
            actual = attempts,
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun logsRepeatedFailuresSparinglyAndReportsChangesImmediately() = runTest {
        val reported = mutableListOf<Triple<String, String, Int>>()
        var stage = "opening"
        var attempts = 0
        val job = launch {
            retryBridge(
                onFailure = { reason, count ->
                    reported += Triple(
                        first = stage,
                        second = reason,
                        third = count,
                    )
                },
                stage = { stage },
            ) { connected ->
                attempts++
                if (attempts <= 11) {
                    connected()
                    error(message = "message that must not appear in the log")
                }
                stage = "authentication"
                when (attempts) {
                    12 -> error(message = "stage changed")
                    13 -> throw IllegalArgumentException("error changed")
                    else -> awaitCancellation()
                }
            }
        }
        advanceTimeBy(delayTimeMillis = 5_000)
        job.cancelAndJoin()
        assertEquals(
            expected = listOf(
                Triple(
                    first = "opening",
                    second = "IllegalStateException",
                    third = 1,
                ),
                Triple(
                    first = "opening",
                    second = "IllegalStateException",
                    third = 10,
                ),
                Triple(
                    first = "authentication",
                    second = "IllegalStateException",
                    third = 1,
                ),
                Triple(
                    first = "authentication",
                    second = "IllegalArgumentException",
                    third = 1,
                ),
            ),
            actual = reported,
        )
    }

    @Test
    fun historySkipsPreviouslySentEvents() {
        val first = JsonPrimitive(value = 1)
        val second = JsonPrimitive(value = 2)
        val third = JsonPrimitive(value = 3)
        assertEquals(
            expected = listOf(element = third),
            actual = newHistory(
                previous = listOf(first, second),
                current = listOf(second, third),
            ),
        )
        assertEquals(
            expected = emptyList(),
            actual = newHistory(
                previous = listOf(second, third),
                current = listOf(second, third),
            ),
        )
    }
}
