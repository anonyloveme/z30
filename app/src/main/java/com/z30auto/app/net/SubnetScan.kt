package com.z30auto.app.net

import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Quét cổng PTP/IP (TCP 15740) trên LAN: thử mở socket tới từng IP, ai trả lời thì đưa vào danh sách ứng viên.
 * Kết nối song song có giới hạn để không làm nghẽn Wi-Fi của máy ảnh.
 */
object SubnetScan {

    /** IPv4 của các interface đang bật (bỏ loopback, bỏ link-local 169.254.x). */
    fun localAddresses(): List<DiscoveryPlan.Cidr> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
            .flatMap { nif ->
                nif.interfaceAddresses.mapNotNull { ia ->
                    val addr = ia.address
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress?.substringBefore('%') ?: return@mapNotNull null
                        if (ip.startsWith("169.254.") || !DiscoveryPlan.isIpv4(ip)) null
                        else DiscoveryPlan.Cidr(ip, ia.networkPrefixLength.toInt())
                    } else null
                }
            }
    }.getOrDefault(emptyList())

    /** Trả về danh sách IP có cổng [port] mở (theo đúng thứ tự ưu tiên của [hosts]). */
    suspend fun scan(
        hosts: List<String>,
        port: Int,
        timeoutMs: Int = 450,
        concurrency: Int = 48,
    ): List<String> = withContext(Dispatchers.IO) {
        if (hosts.isEmpty()) return@withContext emptyList()
        val gate = Semaphore(concurrency)
        coroutineScope {
            hosts.map { host ->
                async {
                    gate.withPermit {
                        if (isOpen(host, port, timeoutMs)) host else null
                    }
                }
            }.awaitAll().filterNotNull()
        }
    }

    fun isOpen(host: String, port: Int, timeoutMs: Int): Boolean = runCatching {
        Socket().use { s ->
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(host, port), timeoutMs)
            true
        }
    }.getOrDefault(false)
}
