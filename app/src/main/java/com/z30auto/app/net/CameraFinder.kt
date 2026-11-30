package com.z30auto.app.net

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.z30auto.app.ptp.PtpIp
import com.z30auto.app.ptp.PtpIpClient
import java.net.InetAddress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Tự tìm máy ảnh trong mạng LAN — không cần người dùng nhập IP.
 *
 * 1. mDNS: hỏi dịch vụ `_ptp._tcp` (máy Nikon Z có quảng bá khi ở chế độ PTP/IP).
 * 2. Quét LAN: thử TCP 15740 trên gateway quen thuộc + 254 host của /24 hiện tại (song song).
 * 3. Kiểm chứng: mở phiên PTP/IP thật (Init_Command) — chỉ máy ảnh PTP mới trả lời đúng.
 *
 * Có thể gọi từ UI ("Tìm máy ảnh") và từ AutoPullService khi chưa biết IP.
 */
object CameraFinder {

    data class Found(val host: String, val model: String, val via: String)

    /** Thời gian chờ mDNS (ms) và độ trễ mỗi lần thử TCP khi quét. */
    private const val MDNS_MS = 2_500L
    private const val SCAN_TIMEOUT_MS = 450
    private const val MAX_VERIFY = 6

    suspend fun find(
        context: Context,
        guid: ByteArray,
        log: (String) -> Unit = {},
        mdnsMs: Long = MDNS_MS,
    ): Found? = withContext(Dispatchers.IO) {
        val locals = SubnetScan.localAddresses()
        log("dò máy ảnh · mạng hiện tại: " + (locals.joinToString { "${it.address}/${it.prefix}" }.ifEmpty { "không có IPv4" }))

        val viaMdns = mdns(context, log, mdnsMs)
        val candidates = (viaMdns + DiscoveryPlan.hosts(locals)).distinct()
        log("thử ${candidates.size} địa chỉ (mDNS: ${if (viaMdns.isEmpty()) "không thấy" else viaMdns.joinToString()})")

        // Ứng viên từ mDNS kiểm chứng trước, sau đó quét song song phần còn lại.
        val open = LinkedHashSet<String>()
        open.addAll(viaMdns)

        val remaining = candidates.filter { it !in open }
        // Quét theo lô để dừng ngay khi tìm thấy
        var index = 0
        val batch = 96
        while (open.isEmpty() && index < remaining.size) {
            val slice = remaining.subList(index, minOf(index + batch, remaining.size))
            open.addAll(SubnetScan.scan(slice, PtpIp.DEFAULT_PORT, SCAN_TIMEOUT_MS))
            index += batch
        }
        if (open.isEmpty()) {
            log("không thấy máy ảnh nào mở cổng ${PtpIp.DEFAULT_PORT}")
            return@withContext null
        }

        val ordered = (viaMdns + open.filter { it !in viaMdns }).distinct()
        log("có ${ordered.size} địa chỉ mở cổng ${PtpIp.DEFAULT_PORT}, kiểm chứng PTP/IP…")
        for (host in ordered.take(MAX_VERIFY)) {
            val model = verify(host, guid, log)
            if (model != null) {
                log("tìm thấy máy ảnh: $host ($model)")
                return@withContext Found(host, model, if (host in viaMdns) "mDNS" else "quét LAN")
            }
        }
        log("có thiết bị mở cổng 15740 nhưng không phải máy ảnh PTP/IP: ${ordered.joinToString()}")
        null
    }

    /** Mở đúng một phiên PTP/IP; thành công thì trả về tên/model máy ảnh. */
    fun verify(host: String, guid: ByteArray, log: (String) -> Unit = {}): String? {
        val c = PtpIpClient(host = host, log = { /* im lặng khi dò */ })
        return try {
            c.connect(guid)
            val name = c.cameraName.ifBlank { runCatching { c.readDeviceInfo().model }.getOrDefault("") }
            name.ifBlank { "PTP/IP" }
        } catch (e: Exception) {
            log("  $host không phải máy ảnh: ${e.javaClass.simpleName}: ${e.message}")
            null
        } finally {
            runCatching { c.close() }
        }
    }

    /** mDNS: gom IP của các dịch vụ `_ptp._tcp` (và `_ptpip._tcp`) trong [timeoutMs]. */
    private suspend fun mdns(context: Context, log: (String) -> Unit, timeoutMs: Long): List<String> {
        val found = java.util.Collections.synchronizedSet(LinkedHashSet<String>())
        val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return emptyList()

        val resolve = object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = Unit
            override fun onServiceResolved(info: NsdServiceInfo) {
                hostOf(info)?.let { found.add(it) }
            }
        }
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onServiceFound(info: NsdServiceInfo) {
                runCatching { nsd.resolveService(info, resolve) }
                    .onFailure { log("  mDNS resolve lỗi: ${it.message}") }
            }
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, code: Int) {
                log("  mDNS không chạy được (mã $code)")
            }
            override fun onStopDiscoveryFailed(type: String, code: Int) = Unit
        }

        for (type in listOf("_ptp._tcp", "_ptpip._tcp")) {
            runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }
                .onFailure { log("  không dò được $type: ${it.message}") }
        }
        delay(timeoutMs)
        runCatching { nsd.stopServiceDiscovery(listener) }
        return found.toList()
    }

    private fun hostOf(info: NsdServiceInfo): String? {
        @Suppress("DEPRECATION")
        val host: InetAddress? = info.host
        return host?.hostAddress?.substringBefore('%')?.takeIf { DiscoveryPlan.isIpv4(it) }
    }
}
