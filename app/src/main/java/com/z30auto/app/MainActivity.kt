package com.z30auto.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.lifecycleScope
import com.z30auto.app.sync.AutoPullService
import kotlinx.coroutines.launch

/**
 * Z30 Auto — ảnh chụp từ Nikon Z30 tự động về điện thoại.
 * Lộ trình P0..P6 + ghi chú giao thức: handoff.md ở gốc project.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Cho phép automation/test:
        //   --es host 10.0.2.2        đặt sẵn IP
        //   --ez autostart true       bật ngay "Tự động nhận"
        //   --ez autodiscover true    dò máy ảnh trong LAN rồi lưu IP
        //   --ez autoboot true        bật tuỳ chọn "tự chạy lại khi khởi động" 
        val extraHost = intent?.getStringExtra("host")?.takeIf { it.isNotBlank() }
        if (extraHost != null) Session.saveHost(this, extraHost)
        val autoStart = intent?.getBooleanExtra("autostart", false) == true
        val autoDiscover = intent?.getBooleanExtra("autodiscover", false) == true
        if (intent?.getBooleanExtra("autoboot", false) == true) {
            Session.setAutoBoot(this, true)
            Session.log("test: đã bật tự chạy khi khởi động")
        }

        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFF2B705))) {
                Scaffold(modifier = Modifier.fillMaxSize()) { padding ->
                    MainScreen(Modifier.padding(padding))
                }
            }
        }

        if (autoDiscover) lifecycleScope.launch { Session.discover(applicationContext) }
        if (autoStart) runCatching { AutoPullService.start(this) }
    }

    override fun onDestroy() {
        super.onDestroy()
        // Chỉ ngắt khi KHÔNG có service chạy nền, nếu không sẽ cắt ngang lúc đang tải ảnh.
        if (!Session.ui.value.serviceRunning) Session.disconnect()
    }
}
