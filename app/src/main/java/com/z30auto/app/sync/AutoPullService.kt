package com.z30auto.app.sync

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.z30auto.app.MainActivity
import com.z30auto.app.Session
import com.z30auto.app.net.WifiJoiner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Foreground service: giữ kết nối PTP/IP và quét thẻ nhớ định kỳ để tự động kéo ảnh mới.
 */
class AutoPullService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var active = false
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSync()
                return START_NOT_STICKY
            }

            else -> startSync()
        }
        return START_STICKY
    }

    private fun startSync() {
        if (active) return
        active = true
        createChannel(this)
        startForeground(NOTIF_ID, buildNotification("Đang chuẩn bị…", showProgress = false), fgsType())
        Session.setServiceRunning(true)
        Session.log("bật tự động nhận")

        job = scope.launch {
            var backoff = 2_000L
            var firstPass = true
            var lastEventScan = 0L
            var lastDiscoverAttempt = 0L

            if (Session.autoWifi(applicationContext)) {
                Session.joinCameraWifi(applicationContext)
            }

            while (active) {
                try {
                    val ctx = applicationContext
                    val host = Session.savedHost(ctx)
                    val client = try {
                        Session.ensureConnected(ctx, host)
                    } catch (e: Exception) {
                        // Không nối được IP đã lưu → tự dò lại trong LAN (nếu bật), tránh dò liên tục.
                        val now = System.currentTimeMillis()
                        val canDiscover = Session.autoDiscover(ctx) && now - lastDiscoverAttempt > DISCOVER_COOLDOWN_MS
                        if (!canDiscover) throw e
                        lastDiscoverAttempt = now
                        Session.log("không kết nối được $host — dò máy ảnh trong mạng")
                        Session.dropConnection()
                        val found = Session.discover(ctx) ?: throw e
                        Session.ensureConnected(ctx, found)
                    }

                    // Ưu tiên hỏi event của Nikon (0x90C7) để bắt ảnh mới nhanh; poll 4s làm lưới an toàn.
                    val events = runCatching { client.nikonGetEvents() }.getOrDefault(emptyList())
                    if (events.isNotEmpty()) {
                        Session.log("camera báo event: " + events.joinToString { "0x%04X".format(it.first) })
                        lastEventScan = 0L
                    }
                    val due = System.currentTimeMillis() - lastEventScan >= POLL_INTERVAL_MS
                    if (events.isEmpty() && !due) {
                        delay(EVENT_POLL_MS)
                        continue
                    }
                    val engine = PullEngine(
                        client = client,
                        sink = Session.sink(ctx),
                        ledger = Session.ledger(ctx),
                        chunkSize = Session.chunkSize(ctx),
                        filter = Session.filter(ctx),
                        partDir = java.io.File(cacheDir, "pull"),
                        log = { Session.log(it) },
                        onProgress = { name, done, total ->
                            Session.setProgress(name, done, total)
                            notifyProgress(name, done, total)
                        },
                        onSaved = { info -> Session.log("đã lưu ${info.filename} (${info.size / 1024} KB)") },
                    )
                    val stats = engine.syncOnce { !active }
                    Session.addStats(saved = stats.saved, failed = stats.failed)
                    Session.addFiltered(stats.filtered)
                    if (firstPass) {
                        Session.setSkipped(stats.skipped)
                        firstPass = false
                    }
                    Session.setProgress(null, 0, 0)
                    backoff = 2_000L
                    updateIdleNotification(statsSaved = stats.saved)
                    lastEventScan = System.currentTimeMillis()
                    delay(POLL_INTERVAL_MS)
                } catch (ce: CancellationException) {
                    break
                } catch (e: Exception) {
                    Session.log("vòng quét lỗi: ${e.javaClass.simpleName}: ${e.message}")
                    Session.dropConnection()
                    runCatching { notifyProgress("mất kết nối, thử lại…", 0, 0) }
                    delay(backoff)
                    backoff = (backoff * 2).coerceAtMost(15_000L)
                }
            }
        }
    }

    private fun stopSync() {
        active = false
        runCatching { WifiJoiner.release(this) }
        job?.cancel()
        job = null
        Session.setServiceRunning(false)
        Session.log("tắt tự động nhận")
        runCatching { Session.disconnect() }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        active = false
        job?.cancel()
        Session.setServiceRunning(false)
        super.onDestroy()
    }

    // ------------------------------------------------------- notification

    private fun fgsType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0

    private fun updateIdleNotification(statsSaved: Int) {
        val text = if (statsSaved > 0) "Đã lưu $statsSaved file mới" else "Đang chờ ảnh mới…"
        manager().notify(NOTIF_ID, buildNotification(text, showProgress = false))
    }

    private fun notifyProgress(name: String, done: Long, total: Long) {
        val text = if (total > 0) {
            "%s · %d%%".format(name, (done * 100 / total).toInt())
        } else {
            name
        }
        manager().notify(NOTIF_ID, buildNotification(text, showProgress = total > 0, done = done, total = total))
    }

    private fun buildNotification(text: String, showProgress: Boolean, done: Long = 0, total: Long = 0): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, AutoPullService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Z30 Auto")
            .setContentText(text)
            .setContentIntent(open)
            .addAction(0, "Dừng", stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (showProgress && total > 0) {
            builder.setProgress(1000, ((done * 1000) / total).toInt().coerceIn(0, 1000), false)
        }
        return builder.build()
    }

    private fun manager() = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    companion object {
        const val ACTION_START = "com.z30auto.app.action.START"
        const val ACTION_STOP = "com.z30auto.app.action.STOP"
        private const val CHANNEL_ID = "sync"
        private const val NOTIF_ID = 1001
        private const val NOTIF_ID_BOOT = 1002
        private const val POLL_INTERVAL_MS = 4_000L
        private const val EVENT_POLL_MS = 1_000L
        private const val DISCOVER_COOLDOWN_MS = 30_000L

        /** Android 15+ chặn bật foreground service từ lúc khởi động máy → nhắc người dùng mở app. */
        fun notifyNeedsOpen(context: Context) {
            runCatching {
                createChannel(context)
                val open = PendingIntent.getActivity(
                    context, 0,
                    Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
                val n = NotificationCompat.Builder(context, CHANNEL_ID)
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("Z30 Auto")
                    .setContentText("Mở app để bật nhận ảnh tự động")
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .build()
                (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIF_ID_BOOT, n)
            }
        }

        fun createChannel(context: Context) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Tự động nhận ảnh", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "Trạng thái đồng bộ ảnh từ Nikon Z30"
                        setShowBadge(false)
                    },
                )
            }
        }

        fun start(context: Context) {
            val intent = Intent(context, AutoPullService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent) else context.startService(intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, AutoPullService::class.java).setAction(ACTION_STOP))
        }
    }
}
