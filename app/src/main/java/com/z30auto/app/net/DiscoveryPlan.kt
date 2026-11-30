package com.z30auto.app.net

import kotlin.math.abs

/**
 * Logic thuần (không phụ thuộc Android) để quyết định "quét IP nào, theo thứ tự nào"
 * khi tìm máy ảnh trong mạng LAN. Có unit test: DiscoveryPlanTest.
 */
object DiscoveryPlan {

    /** Địa chỉ IPv4 kèm prefix dài (vd 192.168.1.57/24). */
    data class Cidr(val address: String, val prefix: Int = 24)

    /** Gateway hay gặp của máy ảnh / hotspot điện thoại / emulator. */
    val COMMON_HOSTS: List<String> = listOf(
        "192.168.1.1",   // Z30 ở chế độ phát Wi-Fi riêng
        "192.168.0.1",
        "192.168.10.1",
        "192.168.4.1",
        "172.20.10.1",   // hotspot iPhone
        "10.0.0.1",
        "10.0.2.2",      // emulator → máy tính chạy camera giả
    )

    fun parse(cidr: String): Cidr? {
        val parts = cidr.split('/')
        val ip = parts.firstOrNull()?.trim().orEmpty()
        if (!isIpv4(ip)) return null
        val prefix = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 24
        if (prefix !in 1..32) return null
        return Cidr(ip, prefix)
    }

    fun isIpv4(value: String): Boolean {
        val parts = value.split('.')
        if (parts.size != 4) return false
        return parts.all { p -> p.isNotEmpty() && p.length <= 3 && p.all { it.isDigit() } && p.toInt() in 0..255 }
    }

    fun toLong(ip: String): Long =
        ip.split('.').fold(0L) { acc, p -> (acc shl 8) or (p.toLongOrNull() ?: 0L) }

    fun toIp(value: Long): String =
        "${(value shr 24) and 0xFF}.${(value shr 16) and 0xFF}.${(value shr 8) and 0xFF}.${value and 0xFF}"

    /**
     * Danh sách host cần thử: gateway quen thuộc trước, rồi 254 host trong /24 của máy,
     * sắp theo khoảng cách tới IP của chính máy (gần trước) → thường gặp máy ảnh rất sớm.
     * Bỏ IP của chính máy, không vượt quá [limit] địa chỉ.
     */
    fun hosts(locals: List<Cidr>, extra: List<String> = COMMON_HOSTS, limit: Int = 600): List<String> {
        val out = LinkedHashSet<String>()
        val own = locals.map { it.address }.toSet()

        extra.filter { isIpv4(it) }.forEach { out.add(it) }

        locals.forEach { local ->
            val base = toLong(local.address)
            val network = base and 0xFFFFFF00L
            (1L until 255L)
                .map { network or it }
                .sortedBy { abs(it - base) }
                .forEach { h ->
                    val ip = toIp(h)
                    if (ip !in own) out.add(ip)
                }
        }
        return out.take(limit)
    }

    /** SSID máy ảnh Nikon thường bắt đầu bằng "NIKON" (vd NIKON Z30_0123456789). */
    fun ssidMatches(pattern: String, ssid: String?): Boolean {
        if (ssid.isNullOrBlank()) return false
        val p = pattern.trim().uppercase()
        if (p.isEmpty()) return false
        return ssid.uppercase().startsWith(p)
    }
}
