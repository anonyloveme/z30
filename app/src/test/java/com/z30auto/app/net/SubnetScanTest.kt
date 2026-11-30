package com.z30auto.app.net

import java.net.InetAddress
import java.net.ServerSocket
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Quét cổng thật trên loopback — không cần Android. */
class SubnetScanTest {

    @Test
    fun `scan chỉ trả về địa chỉ có cổng mở và giữ thứ tự ưu tiên`() = runBlocking {
        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { server ->
            val port = server.localPort
            val found = SubnetScan.scan(listOf("127.0.0.1", "127.0.0.2"), port, timeoutMs = 500)
            assertEquals(listOf("127.0.0.1"), found)
        }
    }

    @Test
    fun `scan trả về rỗng khi không ai mở cổng`() = runBlocking {
        val found = SubnetScan.scan(listOf("127.0.0.1"), 1, timeoutMs = 300)
        assertTrue(found.isEmpty())
    }

    @Test
    fun `localAddresses không chứa loopback`() {
        val locals = SubnetScan.localAddresses()
        assertTrue(locals.none { it.address.startsWith("127.") })
        assertTrue(locals.all { DiscoveryPlan.isIpv4(it.address) })
    }
}
