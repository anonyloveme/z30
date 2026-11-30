package com.z30auto.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.z30auto.app.sync.AutoPullService

/**
 * Tự bật lại "nhận ảnh" sau khi khởi động máy (nếu người dùng đã bật tuỳ chọn).
 *
 * Android 15+ cấm khởi động foreground service kiểu `dataSync` từ BOOT_COMPLETED.
 * Khi bị chặn, ta để lại một thông báo "Mở app để bật nhận ảnh tự động" thay vì im lặng.
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in HANDLED) return
        if (!Session.autoBoot(context)) return

        Session.log("nhận ${action.substringAfterLast('.')} → bật lại tự động nhận")
        val started = runCatching {
            AutoPullService.start(context)
            true
        }.getOrElse { e ->
            Session.log("không tự bật được (${e.javaClass.simpleName}: ${e.message}) — để thông báo nhắc mở app")
            false
        }
        if (!started) AutoPullService.notifyNeedsOpen(context)
    }

    private companion object {
        val HANDLED = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
        )
    }
}
