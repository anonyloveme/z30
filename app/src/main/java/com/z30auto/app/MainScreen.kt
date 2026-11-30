package com.z30auto.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.z30auto.app.sync.AutoPullService
import com.z30auto.app.sync.FileKind
import com.z30auto.app.sync.SyncFilter
import kotlinx.coroutines.launch

@Composable
fun MainScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var host by remember { mutableStateOf(Session.savedHost(context)) }
    var showPass by remember { mutableStateOf(false) }
    val ui by Session.ui.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { Session.loadSettings(context) }

    // Khi tự dò được IP mới thì cập nhật ô nhập
    LaunchedEffect(ui.host) { if (ui.host.isNotBlank()) host = ui.host }

    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        Session.log(if (granted) "đã cấp quyền thông báo" else "chưa cấp quyền thông báo")
        if (granted) AutoPullService.start(context)
    }

    val wifiPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val ok = result.values.all { it }
        Session.log(if (ok) "đã cấp quyền Wi-Fi" else "chưa cấp quyền Wi-Fi — tự nối sẽ không chạy")
        Session.setAutoWifi(context, ok)
    }

    fun startAuto() {
        val needPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needPermission) {
            notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            Session.saveHost(context, host)
            AutoPullService.start(context)
        }
    }

    // "Tự chạy": mở app là bật lại nhận ảnh (bổ sung cho trường hợp Android chặn bật từ lúc khởi động máy)
    LaunchedEffect(ui.autoBoot, ui.serviceRunning) {
        if (ui.autoBoot && !ui.serviceRunning && ui.status != "đang khởi động") {
            Session.log("tự chạy: bật nhận ảnh khi mở app")
            startAuto()
        }
    }

    fun toggleAutoWifi(on: Boolean) {
        if (!on) {
            Session.setAutoWifi(context, false)
            return
        }
        val needed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            listOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        } else {
            listOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isEmpty()) Session.setAutoWifi(context, true) else wifiPermission.launch(missing.toTypedArray())
    }

    val listState = rememberLazyListState()
    LaunchedEffect(ui.log.size) {
        if (ui.log.isNotEmpty()) listState.animateScrollToItem(ui.log.size - 1)
    }

    Column(
        modifier = modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        // Phần trên cuộn được: đủ chỗ cho các ô nhập khi bật "Tự nối Wi-Fi"
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
        Text("Z30 Auto", style = MaterialTheme.typography.headlineSmall)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = host,
                onValueChange = { host = it.trim() },
                label = { Text("IP máy ảnh") },
                placeholder = { Text("192.168.1.1") },
                singleLine = true,
                enabled = !ui.busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(
                onClick = { scope.launch { Session.discover(context) } },
                enabled = !ui.discovering && !ui.busy,
            ) { Text(if (ui.discovering) "Đang tìm…" else "Tìm") }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { scope.launch { Session.connect(context, host) } }, enabled = !ui.busy) {
                Text("Kết nối")
            }
            OutlinedButton(onClick = { Session.disconnect() }, enabled = !ui.busy) { Text("Ngắt") }
            if (ui.serviceRunning) {
                FilledTonalButton(onClick = { AutoPullService.stop(context) }) { Text("Dừng tự động") }
            } else {
                FilledTonalButton(onClick = { startAuto() }) { Text("Tự động nhận") }
            }
            if (ui.busy || ui.discovering) CircularProgressIndicator(modifier = Modifier.height(20.dp))
        }

        Text(ui.status, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)

        if (ui.device.isNotEmpty()) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    ui.device.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SwitchRow(
                    label = "Tự dò IP máy ảnh",
                    checked = ui.autoDiscover,
                    onChange = { Session.setAutoDiscover(context, it) },
                )
                SwitchRow(
                    label = "Tự nối Wi-Fi máy ảnh",
                    checked = ui.autoWifi,
                    onChange = { toggleAutoWifi(it) },
                )
                if (ui.autoWifi) {
                    OutlinedTextField(
                        value = ui.ssidPrefix,
                        onValueChange = { Session.setSsidPrefix(context, it.trim()) },
                        label = { Text("SSID bắt đầu bằng") },
                        placeholder = { Text("NIKON") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = ui.wifiPass,
                        onValueChange = { Session.setWifiPass(context, it) },
                        label = { Text("Mật khẩu Wi-Fi máy ảnh") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = if (showPass) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            OutlinedButton(onClick = { showPass = !showPass }) {
                                Text(if (showPass) "Ẩn" else "Hiện", style = MaterialTheme.typography.labelSmall)
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                SwitchRow(
                    label = "Tự chạy lại khi khởi động máy / mở app",
                    checked = ui.autoBoot,
                    onChange = { Session.setAutoBoot(context, it) },
                )
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("Đã lưu: ${ui.saved}", style = MaterialTheme.typography.bodySmall)
                    Text("Bỏ qua: ${ui.skipped}", style = MaterialTheme.typography.bodySmall)
                    Text("Lọc bỏ: ${ui.filtered}", style = MaterialTheme.typography.bodySmall)
                    Text("Lỗi: ${ui.failed}", style = MaterialTheme.typography.bodySmall)
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    Text("Nhận:", style = MaterialTheme.typography.labelMedium)
                    FilterButton("Tất cả", ui.filter.kinds.size == FileKind.entries.size) {
                        Session.setFilter(context, SyncFilter())
                    }
                    FilterButton("JPG", ui.filter.kinds == setOf(FileKind.JPEG)) {
                        Session.setFilter(context, SyncFilter(setOf(FileKind.JPEG)))
                    }
                    FilterButton("RAW", ui.filter.kinds == setOf(FileKind.RAW)) {
                        Session.setFilter(context, SyncFilter(setOf(FileKind.RAW)))
                    }
                    FilterButton("Video", ui.filter.kinds == setOf(FileKind.VIDEO)) {
                        Session.setFilter(context, SyncFilter(setOf(FileKind.VIDEO)))
                    }
                }
                if (ui.currentFile != null) {
                    Text(
                        "Đang tải ${ui.currentFile} · ${(ui.progress * 100).toInt()}%",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    LinearProgressIndicator(progress = { ui.progress }, modifier = Modifier.fillMaxWidth())
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    Text("Chunk:", style = MaterialTheme.typography.labelMedium)
                    listOf(256 * 1024, 1024 * 1024, 4 * 1024 * 1024).forEach { size ->
                        val label = if (size < 1024 * 1024) "${size / 1024}K" else "${size / (1024 * 1024)}M"
                        if (ui.chunkSize == size) {
                            FilledTonalButton(onClick = { Session.setChunkSize(context, size) }, contentPadding = CompactPad) {
                                Text(label, style = MaterialTheme.typography.labelMedium)
                            }
                        } else {
                            OutlinedButton(onClick = { Session.setChunkSize(context, size) }, contentPadding = CompactPad) {
                                Text(label, style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }

        }

        Spacer(Modifier.height(6.dp))
        Text("Log", style = MaterialTheme.typography.labelLarge)
        Card(modifier = Modifier.fillMaxWidth().height(150.dp)) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(ui.log) { line ->
                    Text(line, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

private val CompactPad = PaddingValues(horizontal = 10.dp, vertical = 4.dp)

@Composable
private fun FilterButton(label: String, selected: Boolean, onClick: () -> Unit) {
    if (selected) {
        FilledTonalButton(onClick = onClick, contentPadding = CompactPad) {
            Text(label, style = MaterialTheme.typography.labelMedium)
        }
    } else {
        OutlinedButton(onClick = onClick, contentPadding = CompactPad) {
            Text(label, style = MaterialTheme.typography.labelMedium)
        }
    }
}
