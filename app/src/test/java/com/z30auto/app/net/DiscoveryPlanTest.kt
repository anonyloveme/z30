package com.z30auto.app.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm thử logic dò IP (không cần Android, không cần mạng thật). */
class DiscoveryPlanTest {

    @Test
    fun `parse cidr hợp lệ và không hợp lệ`() {
        assertEquals(DiscoveryPlan.Cidr("192.168.1.57", 24), DiscoveryPlan.parse("192.168.1.57/24"))
        assertEquals(DiscoveryPlan.Cidr("10.0.2.15", 24), DiscoveryPlan.parse("10.0.2.15"))
        assertNull(DiscoveryPlan.parse("999.1.1.1/24"))
        assertNull(DiscoveryPlan.parse("abc"))
        assertNull(DiscoveryPlan.parse("192.168.1.5/99"))
    }

    @Test
    fun `chuyển đổi ip qua long`() {
        val l = DiscoveryPlan.toLong("192.168.1.57")
        assertEquals("192.168.1.57", DiscoveryPlan.toIp(l))
        assertEquals("0.0.0.0", DiscoveryPlan.toIp(0))
        assertEquals("255.255.255.255", DiscoveryPlan.toIp(0xFFFFFFFFL))
    }

    @Test
    fun `danh sách host có gateway trước và bỏ ip của chính máy`() {
        val hosts = DiscoveryPlan.hosts(listOf(DiscoveryPlan.Cidr("192.168.1.57", 24)))
        assertEquals("192.168.1.1", hosts.first())              // gateway quen thuộc đứng đầu
        assertTrue(hosts.contains("192.168.1.1"))
        assertTrue(hosts.contains("192.168.1.56"))              // hàng xóm gần
        assertFalse(hosts.contains("192.168.1.57"))             // không tự gọi mình
        assertFalse(hosts.contains("192.168.1.0"))              // không phải địa chỉ host
        assertFalse(hosts.contains("192.168.1.255"))            // broadcast
        assertEquals(hosts.size, hosts.distinct().size)         // không trùng
    }

    @Test
    fun `không có ipv4 thì vẫn trả về gateway quen thuộc`() {
        val hosts = DiscoveryPlan.hosts(emptyList())
        assertTrue(hosts.contains("192.168.1.1"))
        assertTrue(hosts.contains("10.0.2.2"))
        assertEquals(DiscoveryPlan.COMMON_HOSTS.size, hosts.size)
    }

    @Test
    fun `giới hạn số địa chỉ cần quét`() {
        val hosts = DiscoveryPlan.hosts(
            listOf(DiscoveryPlan.Cidr("192.168.0.10", 24), DiscoveryPlan.Cidr("10.1.2.3", 24)),
            limit = 50,
        )
        assertEquals(50, hosts.size)
    }

    @Test
    fun `ssid máy ảnh khớp theo tiền tố, không phân biệt hoa thường`() {
        assertTrue(DiscoveryPlan.ssidMatches("NIKON", "NIKON Z30_0123456789"))
        assertTrue(DiscoveryPlan.ssidMatches("nikon z30", "NIKON Z30_ABCDEF"))
        assertTrue(DiscoveryPlan.ssidMatches(" NIKON ", "NikON Z30_x"))
        assertFalse(DiscoveryPlan.ssidMatches("NIKON Z30", "NikonCoolpix"))
        assertFalse(DiscoveryPlan.ssidMatches("NIKON", null))
        assertFalse(DiscoveryPlan.ssidMatches("NIKON", ""))
        assertFalse(DiscoveryPlan.ssidMatches("", "NIKON Z30"))
    }

    @Test
    fun `isIpv4 từ chối giá trị sai`() {
        assertTrue(DiscoveryPlan.isIpv4("10.0.2.2"))
        assertFalse(DiscoveryPlan.isIpv4("10.0.2"))
        assertFalse(DiscoveryPlan.isIpv4("10.0.2.256"))
        assertFalse(DiscoveryPlan.isIpv4("10.0.2.a"))
        assertFalse(DiscoveryPlan.isIpv4(""))
        assertNotNull(DiscoveryPlan.parse("127.0.0.1/8"))
    }
}
