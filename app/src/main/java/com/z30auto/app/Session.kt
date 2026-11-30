package com.z30auto.app

import android.content.Context
import com.z30auto.app.net.CameraFinder
import com.z30auto.app.net.WifiJoiner
import com.z30auto.app.ptp.PtpIpClient
import com.z30auto.app.store.FileLedger
import com.z30auto.app.store.MediaStoreSink
import com.z30auto.app.store.ObjectSink
import com.z30auto.app.sync.PullEngine
import com.z30auto.app.sync.SyncFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/**
 * Trạng thái + kết nối dùng chung cho UI và AutoPullService.
 */
object Session {

    data class Ui(
        val status: String = "Chưa kết nối",
        val device: List<String> = emptyList(),
        val log: List<String> = emptyList(),
        val busy: Boolean = false,
        val connected: Boolean = false,
        val serviceRunning: Boolean = false,
        val saved: Int = 0,
        val skipped: Int = 0,
        val failed: Int = 0,
        val currentFile: String? = null,
        val currentDone: Long = 0L,
        val currentTotal: Long = 0L,
        val chunkSize: Int = PullEngine.DEFAULT_CHUNK,
        val filter: SyncFilter = SyncFilter(),
        val filtered: Int = 0,
        val discovering: Boolean = false,
        val host: String = "",
        val autoDiscover: Boolean = true,
        val autoWifi: Boolean = false,
        val autoBoot: Boolean = false,
        val ssidPrefix: String = "NIKON",
        val wifiPass: String = "",
    ) {
        val progress: Float
            get() = if (currentTotal <= 0L) 0f else (currentDone.toFloat() / currentTotal.toFloat()).coerceIn(0f, 1f)
    }

    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui

    @Volatile
    private var client: PtpIpClient? = null
    private val connectLock = Any()

    val isConnected: Boolean get() = client?.isConnected == true

    fun currentClient(): PtpIpClient? = client

    fun log(line: String) {
        // Ghi cả Logcat để debug trên máy thật:  adb logcat -s Z30Auto
        android.util.Log.i("Z30Auto", line)
        _ui.update { it.copy(log = (it.log + line).takeLast(400)) }
    }

    fun setStatus(s: String) = _ui.update { it.copy(status = s) }

    fun setServiceRunning(on: Boolean) = _ui.update { it.copy(serviceRunning = on) }

    fun setSkipped(n: Int) = _ui.update { it.copy(skipped = n) }

    fun addFiltered(n: Int) = _ui.update { it.copy(filtered = it.filtered + n) }

    fun addStats(saved: Int = 0, skipped: Int = 0, failed: Int = 0) = _ui.update {
        it.copy(saved = it.saved + saved, skipped = it.skipped + skipped, failed = it.failed + failed)
    }

    fun setProgress(name: String?, done: Long, total: Long) = _ui.update {
        it.copy(currentFile = name, currentDone = done, currentTotal = total)
    }

    fun resetCounters() = _ui.update { it.copy(saved = 0, skipped = 0, failed = 0) }

    // ------------------------------------------------------------ storage

    fun ledger(context: Context) = FileLedger(File(context.filesDir, "z30auto"))

    fun sink(context: Context): ObjectSink = MediaStoreSink(context)

    fun savedHost(context: Context): String = prefs(context).getString(KEY_HOST, "192.168.1.1") ?: "192.168.1.1"

    fun saveHost(context: Context, host: String) {
        prefs(context).edit().putString(KEY_HOST, host).apply()
    }

    fun chunkSize(context: Context): Int = prefs(context).getInt(KEY_CHUNK, PullEngine.DEFAULT_CHUNK)

    fun setChunkSize(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_CHUNK, value).apply()
        _ui.update { it.copy(chunkSize = value) }
    }

    fun filter(context: Context): SyncFilter =
        SyncFilter.decode(prefs(context).getString(KEY_FILTER, null))

    fun setFilter(context: Context, filter: SyncFilter) {
        prefs(context).edit().putString(KEY_FILTER, SyncFilter.encode(filter)).apply()
        _ui.update { it.copy(filter = filter) }
    }

    fun loadSettings(context: Context) {
        _ui.update {
            it.copy(
                chunkSize = chunkSize(context),
                filter = filter(context),
                autoDiscover = autoDiscover(context),
                autoWifi = autoWifi(context),
                autoBoot = autoBoot(context),
                ssidPrefix = ssidPrefix(context),
                wifiPass = wifiPass(context),
            )
        }
    }

    /** GUID ổn định cho thiết bị này — Nikon Z đời mới pairing theo GUID. */
    fun stableGuid(context: Context): ByteArray {
        val existing = prefs(context).getString(KEY_GUID, null)
        if (existing != null) return existing.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

        val uuid = UUID.randomUUID()
        val bytes = ByteArray(16)
        for (i in 0 until 8) bytes[i] = ((uuid.mostSignificantBits shr (56 - 8 * i)) and 0xFF).toByte()
        for (i in 0 until 8) bytes[8 + i] = ((uuid.leastSignificantBits shr (56 - 8 * i)) and 0xFF).toByte()
        prefs(context).edit().putString(KEY_GUID, bytes.joinToString("") { "%02x".format(it) }).apply()
        return bytes
    }

    // ------------------------------------------------------------ connect

    /** Kết nối nếu chưa có (dùng chung cho UI + service). Trả về client đang mở. */
    suspend fun ensureConnected(context: Context, host: String): PtpIpClient = withContext(Dispatchers.IO) {
        synchronized(connectLock) {
            client?.takeIf { it.isConnected }?.let { return@synchronized it }

            _ui.update { it.copy(busy = true) }
            setStatus("Đang kết nối $host …")
            val c = PtpIpClient(
                host = host,
                log = { log(it) },
                debugLog = { android.util.Log.d("Z30AutoPtp", it) },
            )
            try {
                c.connect(stableGuid(context))
                c.openSession(1)
                val info = c.readDeviceInfo()
                _ui.update {
                    it.copy(
                        device = listOf(
                            "Model: ${info.model}",
                            "Serial: ${info.serialNumber}",
                            "Firmware: ${info.deviceVersion}",
                            "Hãng: ${info.manufacturer}",
                            "Op hỗ trợ: ${info.operationsSupported.size} · Event: ${info.eventsSupported.size}",
                        ),
                        connected = true,
                        status = "Đã kết nối ${info.model}",
                    )
                }
                client = c
                c
            } catch (e: Exception) {
                log("lỗi kết nối: ${e.javaClass.simpleName}: ${e.message}")
                setStatus("Kết nối thất bại: ${e.message}")
                runCatching { c.close() }
                client = null
                throw e
            } finally {
                _ui.update { it.copy(busy = false) }
            }
        }
    }

    suspend fun connect(context: Context, host: String) {
        saveHost(context, host)
        runCatching { ensureConnected(context, host) }
            .onFailure { addStats(failed = 1) }
    }

    fun disconnect() {
        runCatching { client?.close() }
        client = null
        _ui.update { it.copy(connected = false, device = emptyList(), status = "Đã ngắt kết nối", currentFile = null) }
    }

    /** Service gọi khi mất kết nối để buộc lần sau kết nối lại. */
    fun dropConnection() {
        runCatching { client?.close() }
        client = null
        _ui.update { it.copy(connected = false, status = "Mất kết nối, đang thử lại…") }
    }

    // ------------------------------------------------------- tự động hoá

    fun autoDiscover(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO_DISCOVER, true)

    fun setAutoDiscover(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_DISCOVER, on).apply()
        _ui.update { it.copy(autoDiscover = on) }
    }

    fun autoWifi(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO_WIFI, false)

    fun setAutoWifi(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_WIFI, on).apply()
        _ui.update { it.copy(autoWifi = on) }
    }

    fun autoBoot(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO_BOOT, false)

    fun setAutoBoot(context: Context, on: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_BOOT, on).apply()
        _ui.update { it.copy(autoBoot = on) }
    }

    fun ssidPrefix(context: Context): String = prefs(context).getString(KEY_SSID, "NIKON") ?: "NIKON"

    fun setSsidPrefix(context: Context, value: String) {
        prefs(context).edit().putString(KEY_SSID, value).apply()
        _ui.update { it.copy(ssidPrefix = value) }
    }

    fun wifiPass(context: Context): String = prefs(context).getString(KEY_WIFI_PASS, "") ?: ""

    fun setWifiPass(context: Context, value: String) {
        prefs(context).edit().putString(KEY_WIFI_PASS, value).apply()
        _ui.update { it.copy(wifiPass = value) }
    }

    /** Dò máy ảnh trong LAN (mDNS + quét 15740) và lưu IP tìm được. Trả về IP hoặc null. */
    suspend fun discover(context: Context): String? = withContext(Dispatchers.IO) {
        _ui.update { it.copy(discovering = true) }
        setStatus("Đang tìm máy ảnh trong mạng…")
        try {
            val found = CameraFinder.find(context, stableGuid(context), log = { log(it) })
            if (found != null) {
                saveHost(context, found.host)
                _ui.update { it.copy(host = found.host, discovering = false) }
                setStatus("Tìm thấy ${found.model} · ${found.host} (${found.via})")
                found.host
            } else {
                _ui.update { it.copy(discovering = false) }
                setStatus("Không tìm thấy máy ảnh — kiểm tra Wi-Fi rồi thử lại")
                null
            }
        } catch (e: Exception) {
            _ui.update { it.copy(discovering = false) }
            log("dò lỗi: ${e.javaClass.simpleName}: ${e.message}")
            setStatus("Dò thất bại: ${e.message}")
            null
        }
    }

    /** Tự nối Wi-Fi máy ảnh (nếu đã bật + có mật khẩu). Trả về true nếu đang dùng mạng máy ảnh. */
    suspend fun joinCameraWifi(context: Context): Boolean {
        if (!autoWifi(context)) return false
        val ssid = ssidPrefix(context)
        val pass = wifiPass(context)
        if (pass.isBlank()) {
            log("chưa có mật khẩu Wi-Fi máy ảnh — bỏ qua tự nối")
            return false
        }
        val joined = WifiJoiner.join(context, ssid, pass) { log(it) } ?: return false
        joined.gateway?.takeIf { it.isNotBlank() }?.let { gw ->
            saveHost(context, gw)
            _ui.update { it.copy(host = gw) }
        }
        return true
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private const val PREFS = "z30auto"
    private const val KEY_HOST = "host"
    private const val KEY_GUID = "guid"
    private const val KEY_CHUNK = "chunk"
    private const val KEY_FILTER = "filter"
    private const val KEY_AUTO_DISCOVER = "auto_discover"
    private const val KEY_AUTO_WIFI = "auto_wifi"
    private const val KEY_AUTO_BOOT = "auto_boot"
    private const val KEY_SSID = "ssid_prefix"
    private const val KEY_WIFI_PASS = "wifi_pass"
}
