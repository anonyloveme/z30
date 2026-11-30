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

/**
 * Z30 Auto — ảnh chụp từ Nikon Z30 tự động về điện thoại.
 * Lộ trình P0..P6 + ghi chú giao thức: handoff.md ở gốc project.
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Cho phép automation/test: am start -n <pkg>/<act> --es host 10.0.2.2
        intent?.getStringExtra("host")?.takeIf { it.isNotBlank() }?.let { Session.saveHost(this, it) }
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFF2B705))) {
                Scaffold(modifier = Modifier.fillMaxSize()) { padding ->
                    MainScreen(Modifier.padding(padding))
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        Session.disconnect()
    }
}
