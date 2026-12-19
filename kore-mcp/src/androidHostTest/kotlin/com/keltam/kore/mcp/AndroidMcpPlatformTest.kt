package com.keltam.kore.mcp

import kotlin.test.Test
import kotlin.test.assertEquals

class AndroidMcpPlatformTest {
    @Test
    fun onlyEmulatorsHaveASecondHost() {
        assertEquals(
            expected = listOf("127.0.0.1", "10.0.2.2"),
            actual = androidBridgeHosts(emulator = true),
        )
        assertEquals(
            expected = listOf(element = "127.0.0.1"),
            actual = androidBridgeHosts(emulator = false),
        )
    }
}
