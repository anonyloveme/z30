package com.z30auto.app.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.PatternMatcher
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Tự nối vào Wi-Fi của máy ảnh (Z30 phát AP riêng) — chỉ cần SSID + mật khẩu hiện trên màn hình máy ảnh.
 *
 * Dùng `WifiNetworkSpecifier` (Android 10+): hệ thống tự bật Wi-Fi, nối đúng SSID, và trả về `Network`
 * để app gửi traffic PTP/IP qua đó. Khi xong phải gọi [release] để trả lại mạng mặc định (4G/Wi-Fi nhà).
 *
 * Lưu ý: Android 13+ cần quyền `NEARBY_WIFI_DEVICES`; Android 10–12 cần `ACCESS_FINE_LOCATION`.
 */
object WifiJoiner {

    data class Joined(val gateway: String?)

    private var callback: ConnectivityManager.NetworkCallback? = null

    @Volatile
    private var bound: Network? = null

    val isBound: Boolean get() = bound != null

    fun supported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    /**
     * Nối vào AP có SSID bắt đầu bằng [ssidPrefix]. Trả về gateway (thường 192.168.1.1 = IP máy ảnh)
     * hoặc null nếu không nối được trong [timeoutMs].
     */
    suspend fun join(
        context: Context,
        ssidPrefix: String,
        passphrase: String,
        timeoutMs: Long = 25_000,
        log: (String) -> Unit = {},
    ): Joined? {
        if (!supported()) {
            log("máy này không hỗ trợ tự nối Wi-Fi (cần Android 10+)")
            return null
        }
        if (ssidPrefix.isBlank()) {
            log("chưa đặt tiền tố SSID máy ảnh")
            return null
        }

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

        val spec = WifiNetworkSpecifier.Builder()
            .setSsidPattern(PatternMatcher(ssidPrefix.trim(), PatternMatcher.PATTERN_PREFIX))
            .apply {
                if (passphrase.isNotBlank()) {
                    // Z30 dùng WPA2-PSK; WPA3 nếu mật khẩu rỗng thì để hệ thống tự xử lý
                    runCatching { setWpa2Passphrase(passphrase) }
                }
            }
            .build()

        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .setNetworkSpecifier(spec)
            .build()

        release(context)
        log("đang nối Wi-Fi \"$ssidPrefix*\" …")

        val joined = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<Network?> { cont ->
                val cb = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        // Buộc mọi socket của tiến trình đi qua mạng của máy ảnh (không qua 4G)
                        runCatching { cm.bindProcessToNetwork(network) }
                        bound = network
                        if (cont.isActive) cont.resume(network)
                    }

                    override fun onUnavailable() {
                        if (cont.isActive) cont.resume(null)
                    }

                    override fun onLost(network: Network) {
                        if (bound == network) {
                            runCatching { cm.bindProcessToNetwork(null) }
                            bound = null
                        }
                    }
                }
                callback = cb
                runCatching { cm.requestNetwork(request, cb, 20_000) }
                    .onFailure {
                        log("yêu cầu nối Wi-Fi bị từ chối: ${it.message} (thiếu quyền NEARBY_WIFI_DEVICES/ACCESS_FINE_LOCATION?)")
                        if (cont.isActive) cont.resume(null)
                    }
                cont.invokeOnCancellation {
                    runCatching { cm.unregisterNetworkCallback(cb) }
                    if (callback === cb) callback = null
                }
            }
        }

        if (joined == null) {
            log("không nối được Wi-Fi \"$ssidPrefix*\" (sai mật khẩu, máy ảnh chưa bật Wi-Fi, hoặc thiếu quyền)")
            return null
        }

        val gateway = runCatching {
            cm.getLinkProperties(joined)?.dhcpServerAddress?.hostAddress
                ?: cm.getLinkProperties(joined)?.routes?.firstOrNull { it.isDefaultRoute }?.gateway?.hostAddress
        }.getOrNull()?.substringBefore('%')

        log("đã nối Wi-Fi máy ảnh" + (gateway?.let { " · gateway $it" } ?: ""))
        return Joined(gateway)
    }

    /** Trả traffic về mạng mặc định (4G/Wi-Fi nhà) và bỏ yêu cầu mạng. */
    fun release(context: Context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        runCatching { cm?.bindProcessToNetwork(null) }
        bound = null
        callback?.let { cb -> runCatching { cm?.unregisterNetworkCallback(cb) } }
        callback = null
    }
}
