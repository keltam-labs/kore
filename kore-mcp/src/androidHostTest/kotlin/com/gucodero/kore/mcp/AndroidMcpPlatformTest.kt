package com.gucodero.kore.mcp

import kotlin.test.Test
import kotlin.test.assertEquals

class AndroidMcpPlatformTest {
    @Test
    fun onlyEmulatorsHaveASecondHost() {
        assertEquals(listOf("127.0.0.1", "10.0.2.2"), androidBridgeHosts(emulator = true))
        assertEquals(listOf("127.0.0.1"), androidBridgeHosts(emulator = false))
    }
}
