package com.example.ui.node

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.MultiTouchFrame
import com.example.core.NetworkUtils
import com.example.core.PointerEventPacket
import com.example.service.NodeStatusSnapshot
import com.example.ui.theme.AbyssalSurface
import com.example.ui.theme.AmberReconnect
import com.example.ui.theme.DeepOceanBg
import com.example.ui.theme.EmeraldOnline
import com.example.ui.theme.GlassPillBadge
import com.example.ui.theme.GlassStatusDot
import com.example.ui.theme.LiquidCyan
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch

private data class LiveEcho(val normX: Float, val normY: Float, val pointerId: Int, val createdAt: Long)

private data class RemoteFinger(val pointerId: Int, val normX: Float, val normY: Float, val lastSeenMs: Long)

private val RemoteFingerPalette = listOf(
    Color(0xFF39E8FF),
    Color(0xFF3BF0B2),
    Color(0xFFFFC857),
    Color(0xFF7FA6FF),
    Color(0xFFFF7A90),
    Color(0xFFB388FF),
    Color(0xFF69F0AE),
    Color(0xFFFFAB40),
    Color(0xFF40C4FF),
    Color(0xFFFF80AB)
)

/**
 * Ultra-minimal, distraction-free locked interface for Device B.
 * Intentionally has ZERO Stop / Exit / Switch-Role buttons.
 * Only an authenticated Master A (verified via SHA-256 PIN challenge + AES-256-GCM) can stop or unlock B.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NodeBMinimalScreen(
    status: NodeStatusSnapshot,
    pointerEvents: SharedFlow<PointerEventPacket>,
    multiTouchEvents: SharedFlow<MultiTouchFrame>,
    onRequestScreenCapture: () -> Unit,
    onRequestScreenPinning: () -> Unit
) {
    val context = LocalContext.current
    val view = LocalView.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val echoes = remember { mutableStateListOf<LiveEcho>() }
    val remoteFingers = remember { mutableStateMapOf<Int, RemoteFinger>() }
    val fingerTextPaint = remember {
        android.graphics.Paint().apply {
            color = android.graphics.Color.WHITE
            textAlign = android.graphics.Paint.Align.CENTER
            textSize = 36f
            isFakeBoldText = true
            isAntiAlias = true
        }
    }

    // Keep screen awake whenever requested by Master A
    DisposableEffect(status.keepScreenOn) {
        val prev = view.keepScreenOn
        view.keepScreenOn = status.keepScreenOn
        onDispose { view.keepScreenOn = prev }
    }

    // Intercept Back button — Device B cannot exit itself!
    BackHandler {
        scope.launch {
            snackbar.showSnackbar("Thiết bị đang khóa ở chế độ Máy B. Chỉ Máy A mới có quyền tắt.")
        }
    }

    LaunchedEffect(pointerEvents) {
        pointerEvents.collect { evt ->
            echoes.add(LiveEcho(evt.normX, evt.normY, 0, System.currentTimeMillis()))
        }
    }

    LaunchedEffect(multiTouchEvents) {
        multiTouchEvents.collect { frame ->
            val now = System.currentTimeMillis()
            frame.points.forEach { pt ->
                if (pt.action == 0 || pt.action == 1) {
                    remoteFingers[pt.pointerId] = RemoteFinger(pt.pointerId, pt.normX, pt.normY, now)
                    if (echoes.size < 32) {
                        echoes.add(LiveEcho(pt.normX, pt.normY, pt.pointerId, now))
                    }
                } else {
                    remoteFingers.remove(pt.pointerId)
                    echoes.add(LiveEcho(pt.normX, pt.normY, pt.pointerId, now))
                }
            }
        }
    }

    var echoNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(echoes.isNotEmpty(), remoteFingers.isNotEmpty()) {
        while (echoes.isNotEmpty() || remoteFingers.isNotEmpty()) {
            withFrameMillis {
                val now = System.currentTimeMillis()
                echoNowMs = now
                echoes.removeAll { now - it.createdAt > 560L }
                val staleKeys = remoteFingers.filter { now - it.value.lastSeenMs > 2500L }.keys.toList()
                staleKeys.forEach { remoteFingers.remove(it) }
            }
        }
    }

    val isConnected = status.connectedMasters > 0
    val accent = if (isConnected) EmeraldOnline else AmberReconnect
    val cloudPairCode = com.example.core.CloudRelayConfig.formatPairCode(
        status.cloudRoomCode.ifBlank { "------" },
        status.pairingPin
    )
    val lanPairCode = "${status.localIp}:${status.listenPort}@${status.pairingPin}"

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DeepOceanBg)
    ) {
        // Real-time smooth 60/120Hz visual echo of 10-finger binary multi-touch packets sent by Master A
        Canvas(modifier = Modifier.fillMaxSize()) {
            val now = echoNowMs
            echoes.forEach { e ->
                val p = ((now - e.createdAt) / 560f).coerceIn(0f, 1f)
                val color = RemoteFingerPalette[e.pointerId.mod(RemoteFingerPalette.size)]
                val cx = e.normX * size.width
                val cy = e.normY * size.height
                drawCircle(
                    color = color.copy(alpha = (1f - p) * 0.78f),
                    radius = 16f + p * 68f,
                    center = Offset(cx, cy),
                    style = Stroke(width = 3f)
                )
            }
            remoteFingers.values.forEach { f ->
                val color = RemoteFingerPalette[f.pointerId.mod(RemoteFingerPalette.size)]
                val cx = f.normX * size.width
                val cy = f.normY * size.height
                drawCircle(
                    color = color.copy(alpha = 0.28f),
                    radius = 52f,
                    center = Offset(cx, cy)
                )
                drawCircle(
                    color = color,
                    radius = 32f,
                    center = Offset(cx, cy),
                    style = Stroke(width = 4.5f)
                )
                drawContext.canvas.nativeCanvas.drawText(
                    "${f.pointerId + 1}",
                    cx,
                    cy + 13f,
                    fingerTextPaint
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Minimal Locked Header
            Row(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Rounded.Lock, contentDescription = "Đã khóa", tint = LiquidCyan, modifier = Modifier.size(18.dp))
                    Text("HydroLink • Máy B", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                }
                GlassPillBadge(
                    text = if (status.serviceRunning) "24/7 ACTIVE" else "KHỞI ĐỘNG",
                    accent = if (status.serviceRunning) EmeraldOnline else AmberReconnect
                )
            }

            // Primary Minimal Status Card
            Column(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .background(AbyssalSurface.copy(alpha = 0.85f), RoundedCornerShape(22.dp))
                    .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    GlassStatusDot(color = accent, pulsing = true, modifier = Modifier.size(16.dp))
                    Column {
                        Text(
                            text = if (isConnected) "Đã kết nối với ${status.connectedMasters} Máy A" else "Đang chờ kết nối từ Máy A…",
                            style = MaterialTheme.typography.headlineSmall,
                            color = TextPrimary
                        )
                        Text(
                            text = status.lastCommandNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                }

                // Primary Cloud Relay TLS Pair Code Box (works over 4G/5G/Cloud Phone/Wi-Fi)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(DeepOceanBg, RoundedCornerShape(14.dp))
                        .border(1.dp, LiquidCyan.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Mã Cloud Relay (4G / Cloud Phone)", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                        GlassPillBadge(
                            text = if (status.cloudRelayConnected) {
                                "Cloud TLS • ${status.cloudRelayBroker.ifBlank { "Online" }}"
                            } else {
                                "Đang nối Cloud Relay…"
                            },
                            accent = if (status.cloudRelayConnected) EmeraldOnline else AmberReconnect
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = cloudPairCode,
                                style = MaterialTheme.typography.titleMedium,
                                color = LiquidCyan,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "LAN phụ: $lanPairCode",
                                style = MaterialTheme.typography.labelSmall,
                                color = TextMuted
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(cloudPairCode))
                                scope.launch { snackbar.showSnackbar("Đã sao chép $cloudPairCode") }
                            },
                            modifier = Modifier.testTag("copy_pair_code_button")
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp), tint = LiquidCyan)
                            Spacer(Modifier.width(4.dp))
                            Text("Sao chép", color = LiquidCyan)
                        }
                    }
                }

                // Security & Game Safe Mode Badges
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    GlassPillBadge(text = status.securitySummary, accent = EmeraldOnline)
                    if (status.gameSafeModeActive) {
                        GlassPillBadge(text = "Game Safe Mode", accent = AmberReconnect)
                    }
                    if (status.activeTouchCount > 0 || remoteFingers.isNotEmpty()) {
                        val count = maxOf(status.activeTouchCount, remoteFingers.size)
                        GlassPillBadge(text = "$count ngón", accent = LiquidCyan)
                    }
                }

                // Compact Telemetry Grid
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    MiniStat("Độ phân giải", if (status.screenSharingActive) status.qualityConfig.resolutionBadge else "Chưa bật")
                    MiniStat("FPS thực", if (status.screenSharingActive) "${status.actualFps}" else "0")
                    MiniStat("Hoạt động", NetworkUtils.formatUptime(status.uptimeSeconds))
                    MiniStat("Pin", if (status.lastTelemetry.batteryPercent >= 0) "${status.lastTelemetry.batteryPercent}%" else "--")
                }
            }

            // Permitted Actions on Device B (NO STOP OR EXIT BUTTON!)
            Column(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onRequestScreenCapture,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (status.screenSharingActive) EmeraldOnline else LiquidCyan,
                        contentColor = DeepOceanBg
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("node_b_start_capture_button")
                ) {
                    Icon(Icons.Rounded.CastConnected, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (status.screenSharingActive) "Đang chia sẻ màn hình HD (Cấp lại)"
                        else "Bật chia sẻ màn hình Full HD cho Máy A",
                        fontWeight = FontWeight.Bold
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onRequestScreenPinning,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("node_b_pin_screen_button")
                    ) {
                        Icon(Icons.Rounded.PushPin, contentDescription = null, modifier = Modifier.size(18.dp), tint = LiquidCyan)
                        Spacer(Modifier.width(6.dp))
                        Text("Ghim màn hình", color = TextPrimary, style = MaterialTheme.typography.labelLarge)
                    }
                    OutlinedButton(
                        onClick = {
                            try {
                                context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                            } catch (_: Exception) {
                                scope.launch { snackbar.showSnackbar("Không thể mở cài đặt tối ưu pin") }
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(50.dp)
                            .testTag("node_b_battery_opt_button")
                    ) {
                        Icon(Icons.Rounded.BatteryAlert, contentDescription = null, modifier = Modifier.size(18.dp), tint = AmberReconnect)
                        Spacer(Modifier.width(6.dp))
                        Text("Chống tắt 24/7", color = TextPrimary, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            // Live automatic APK update progress banner on Node B
            if (status.updateInProgress || status.pendingUpdate != null || status.updateStageNote.isNotBlank()) {
                val canInstall = com.example.core.AutoUpdateEngine.canRequestPackageInstalls(context)
                Column(
                    modifier = Modifier
                        .widthIn(max = 520.dp)
                        .fillMaxWidth()
                        .background(AmberReconnect.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
                        .border(1.dp, AmberReconnect.copy(alpha = 0.55f), RoundedCornerShape(18.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = AmberReconnect, modifier = Modifier.size(20.dp))
                        Text(
                            status.pendingUpdate?.let { "Tự cập nhật v${it.latestVersionName}" } ?: "Trạng thái cập nhật tự động",
                            style = MaterialTheme.typography.titleSmall,
                            color = AmberReconnect
                        )
                    }
                    if (status.updateStageNote.isNotBlank()) {
                        Text(status.updateStageNote, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                    }
                    if (status.updateInProgress) {
                        androidx.compose.material3.LinearProgressIndicator(
                            progress = { (status.updateProgressPercent / 100f).coerceIn(0f, 1f) },
                            color = LiquidCyan,
                            trackColor = Color.White.copy(alpha = 0.14f),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (!canInstall) {
                        Button(
                            onClick = { com.example.core.AutoUpdateEngine.openInstallUnknownAppsSettings(context) },
                            colors = ButtonDefaults.buttonColors(containerColor = AmberReconnect, contentColor = DeepOceanBg),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("node_b_grant_install_perm_button")
                        ) {
                            Text("Bật quyền tự cài APK (1 lần)", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Security Lock Notice
            Row(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .background(Color.White.copy(alpha = 0.04f), RoundedCornerShape(14.dp))
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Rounded.Shield, contentDescription = null, tint = EmeraldOnline, modifier = Modifier.size(20.dp))
                Text(
                    "Chế độ Máy B đã khóa tự tắt. Chỉ Máy chính A gửi lệnh có xác thực PIN mới có thể tắt dịch vụ hoặc mở khóa thiết bị này.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted
                )
            }
        }

        SnackbarHost(
            hostState = snackbar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
        )
    }
}

@Composable
private fun MiniStat(label: String, value: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.labelMedium, color = TextPrimary, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = TextMuted)
    }
}
