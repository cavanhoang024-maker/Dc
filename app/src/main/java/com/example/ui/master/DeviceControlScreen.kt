package com.example.ui.master

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.ConnectionState
import com.example.core.MultiTouchFrame
import com.example.core.NetworkUtils
import com.example.core.PointerEventPacket
import com.example.core.QualityPreset
import com.example.core.RemoteCommands
import com.example.core.StreamQualityConfig
import com.example.core.TouchPoint
import kotlin.math.abs
import com.example.data.DeviceEntity
import com.example.network.DeviceRuntimeState
import com.example.ui.theme.AmberReconnect
import com.example.ui.theme.CoralOffline
import com.example.ui.theme.DeepOceanBg
import com.example.ui.theme.EmeraldOnline
import com.example.ui.theme.GlassPillBadge
import com.example.ui.theme.GlassStatusDot
import com.example.ui.theme.LiquidCyan
import com.example.ui.theme.MidnightSlate
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.liquidGlass
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private data class RippleEcho(val normX: Float, val normY: Float, val pointerId: Int, val createdAt: Long)

private data class ActiveFinger(val slot: Int, val normX: Float, val normY: Float)

private val FingerPalette = listOf(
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceControlScreen(
    device: DeviceEntity,
    state: DeviceRuntimeState,
    onBack: () -> Unit,
    onReconnect: () -> Unit,
    onQualityChange: (StreamQualityConfig) -> Unit,
    onPointer: (PointerEventPacket) -> Unit,
    onMultiTouch: (MultiTouchFrame) -> Unit,
    onCommand: (String, String) -> Unit
) {
    BackHandler(onBack = onBack)

    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    var showQualitySheet by remember { mutableStateOf(false) }
    var showStopDialog by remember { mutableStateOf(false) }
    var showUrlDialog by remember { mutableStateOf(false) }
    var urlDraft by remember { mutableStateOf("https://") }
    var showHud by remember { mutableStateOf(true) }
    var quickToast by remember { mutableStateOf<String?>(null) }
    val ripples = remember { mutableStateListOf<RippleEcho>() }
    val activeFingers = remember { mutableStateMapOf<Long, ActiveFinger>() }
    var activeTouchCount by remember { mutableIntStateOf(0) }
    val idLabelPaint = remember {
        android.graphics.Paint().apply {
            color = android.graphics.Color.WHITE
            textAlign = android.graphics.Paint.Align.CENTER
            textSize = 34f
            isFakeBoldText = true
            isAntiAlias = true
        }
    }

    LaunchedEffect(state.lastClipboardFromNode) {
        if (state.lastClipboardFromNode.isNotBlank()) {
            clipboard.setText(androidx.compose.ui.text.AnnotatedString(state.lastClipboardFromNode))
            quickToast = "Đã nhận Clipboard từ Máy B (${state.lastClipboardFromNode.length} ký tự)"
        }
    }

    LaunchedEffect(quickToast) {
        if (quickToast != null) {
            delay(2000L)
            quickToast = null
        }
    }

    var rippleNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(ripples.isNotEmpty(), activeFingers.isNotEmpty()) {
        while (ripples.isNotEmpty() || activeFingers.isNotEmpty()) {
            withFrameMillis {
                val now = System.currentTimeMillis()
                rippleNowMs = now
                ripples.removeAll { now - it.createdAt > 560L }
            }
        }
    }

    val statusColor = when (state.connectionState) {
        ConnectionState.ONLINE -> EmeraldOnline
        ConnectionState.CONNECTING, ConnectionState.RECONNECTING -> AmberReconnect
        else -> CoralOffline
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(DeepOceanBg)
    ) {
        // Live Low-Latency Viewport with Zero-Delay 10-Finger Binary Multi-Touch (No AccessibilityService)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(device.id) {
                    val slotMap = LinkedHashMap<Long, Int>()
                    val lastPos = HashMap<Long, Pair<Float, Float>>()

                    fun allocSlot(rawId: Long): Int {
                        slotMap[rawId]?.let { return it }
                        val used = slotMap.values.toSet()
                        val slot = (0 until 10).firstOrNull { it !in used } ?: (rawId.toInt() and 0x0F)
                        slotMap[rawId] = slot
                        return slot
                    }

                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val w = size.width.coerceAtLeast(1).toFloat()
                            val h = size.height.coerceAtLeast(1).toFloat()
                            val now = System.currentTimeMillis()
                            val points = ArrayList<TouchPoint>(event.changes.size.coerceAtMost(10))

                            val pendingVisual = ArrayList<Triple<Long, Int, Triple<Int, Float, Float>>>(event.changes.size)

                            for (change in event.changes) {
                                if (points.size >= 10) break
                                if (!change.previousPressed && !change.pressed) continue
                                val rawId = change.id.value
                                val nx = (change.position.x / w).coerceIn(0f, 1f)
                                val ny = (change.position.y / h).coerceIn(0f, 1f)

                                val action = when {
                                    !change.previousPressed && change.pressed -> 0
                                    change.previousPressed && !change.pressed -> 2
                                    !change.pressed -> 3
                                    else -> 1
                                }

                                if (action == 1) {
                                    val prev = lastPos[rawId]
                                    if (prev != null && abs(prev.first - nx) < 0.0015f && abs(prev.second - ny) < 0.0015f) {
                                        continue
                                    }
                                }

                                val slot = allocSlot(rawId)
                                if (action == 0 || action == 1) {
                                    lastPos[rawId] = nx to ny
                                } else {
                                    slotMap.remove(rawId)
                                    lastPos.remove(rawId)
                                }

                                points.add(
                                    TouchPoint(
                                        pointerId = slot,
                                        action = action,
                                        normX = nx,
                                        normY = ny
                                    )
                                )
                                pendingVisual.add(Triple(rawId, slot, Triple(action, nx, ny)))
                                change.consume()
                            }

                            // Send packet BEFORE touching Compose state for true 0-delay dispatch
                            if (points.isNotEmpty()) {
                                onMultiTouch(
                                    MultiTouchFrame(
                                        points = points,
                                        clientTimestampMs = now
                                    )
                                )
                                for ((rawId, slot, info) in pendingVisual) {
                                    val (action, nx, ny) = info
                                    if (action == 0 || action == 1) {
                                        activeFingers[rawId] = ActiveFinger(slot = slot, normX = nx, normY = ny)
                                        if (action == 0 || ripples.size < 18) {
                                            ripples.add(RippleEcho(nx, ny, slot, now))
                                        }
                                    } else {
                                        activeFingers.remove(rawId)
                                        ripples.add(RippleEcho(nx, ny, slot, now))
                                    }
                                }
                                activeTouchCount = activeFingers.size
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            val frame = state.latestFrame
            if (frame != null) {
                Image(
                    bitmap = frame,
                    contentDescription = "Màn hình trực tiếp từ ${device.name}",
                    contentScale = ContentScale.Fit,
                    filterQuality = FilterQuality.High,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                // Real live telemetry standby card when B hasn't granted screen capture yet
                Column(
                    modifier = Modifier
                        .padding(24.dp)
                        .liquidGlass(RoundedCornerShape(26.dp), alphaFill = 0.65f, highlighted = state.connectionState == ConnectionState.ONLINE)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    GlassStatusDot(color = statusColor, pulsing = true, modifier = Modifier.size(18.dp))
                    Text(
                        text = when {
                            state.connectionState == ConnectionState.RECONNECTING -> "Đang tự kết nối lại (${state.nextRetryInSec}s)…"
                            state.connectionState == ConnectionState.AUTH_FAILED -> "Sai mã PIN hoặc Mã Cloud"
                            state.connectionState != ConnectionState.ONLINE -> "Đang thiết lập kênh ${state.transportLabel}…"
                            else -> "Đã kết nối • Đang chờ khung hình HD"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary
                    )
                    Text(
                        text = if (state.connectionState == ConnectionState.ONLINE) {
                            "Trên Máy B, chạm \"Bật chia sẻ màn hình HD\" để truyền hình ảnh trực tiếp qua ${state.transportLabel}. Các lệnh điều khiển, đa ngón, âm lượng, clipboard và telemetry vẫn đang hoạt động trực tuyến."
                        } else {
                            "${com.example.core.CloudRelayConfig.displayAddress(device.host, device.port)} • ${state.lastError.ifBlank { "Đang giữ watchdog kết nối lại 24/7" }}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                    if (state.connectionState == ConnectionState.ONLINE && state.telemetry.modelName.isNotBlank()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GlassPillBadge(state.telemetry.modelName, accent = LiquidCyan)
                            GlassPillBadge("RAM ${state.telemetry.ramFreeMb}MB trống", accent = EmeraldOnline)
                            GlassPillBadge(NetworkUtils.formatUptime(state.telemetry.uptimeSeconds), accent = AmberReconnect)
                        }
                    }
                    if (state.lastAckMessage.isNotBlank()) {
                        Text("Phản hồi: ${state.lastAckMessage}", style = MaterialTheme.typography.labelSmall, color = EmeraldOnline)
                    }
                }
            }

            // Multi-touch contact dots, numeric finger IDs & smooth 60/120Hz liquid ripple trails
            Canvas(modifier = Modifier.fillMaxSize()) {
                val now = rippleNowMs
                ripples.forEach { echo ->
                    val progress = ((now - echo.createdAt) / 560f).coerceIn(0f, 1f)
                    val color = FingerPalette[echo.pointerId.mod(FingerPalette.size)]
                    val cx = echo.normX * size.width
                    val cy = echo.normY * size.height
                    drawCircle(
                        color = color.copy(alpha = (1f - progress) * 0.78f),
                        radius = 12f + progress * 56f,
                        center = Offset(cx, cy),
                        style = Stroke(width = 3f)
                    )
                }
                activeFingers.values.forEach { f ->
                    val color = FingerPalette[f.slot.mod(FingerPalette.size)]
                    val cx = f.normX * size.width
                    val cy = f.normY * size.height
                    drawCircle(
                        color = color.copy(alpha = 0.28f),
                        radius = 48f,
                        center = Offset(cx, cy)
                    )
                    drawCircle(
                        color = color,
                        radius = 30f,
                        center = Offset(cx, cy),
                        style = Stroke(width = 4.5f)
                    )
                    drawContext.canvas.nativeCanvas.drawText(
                        "${f.slot + 1}",
                        cx,
                        cy + 12f,
                        idLabelPaint
                    )
                }
            }
        }

        // Translucent Floating Liquid-Glass Top HUD
        AnimatedVisibility(
            visible = showHud,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .liquidGlass(RoundedCornerShape(22.dp), alphaFill = 0.30f, highlighted = true)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("control_back_button")) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Quay lại", tint = TextPrimary)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        GlassStatusDot(color = statusColor, pulsing = state.connectionState == ConnectionState.ONLINE, modifier = Modifier.size(9.dp))
                        Text(device.name, style = MaterialTheme.typography.titleSmall, color = TextPrimary, maxLines = 1)
                        if (state.encrypted) {
                            Icon(
                                Icons.Rounded.Lock,
                                contentDescription = "Mã hóa AES-256-GCM",
                                tint = EmeraldOnline,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                    val mbps = if (state.throughputKbps > 0) "%.1f Mbps".format(state.throughputKbps / 1000f) else "0.0 Mbps"
                    val res = if (state.frameWidth > 0) "${state.frameWidth}×${state.frameHeight}" else state.activeQuality.resolutionBadge
                    val secTag = if (state.encrypted) " • AES-256" else ""
                    Text(
                        text = "$res • ${state.actualFps} FPS • ${state.rttMs}ms • $mbps$secTag",
                        style = MaterialTheme.typography.labelSmall,
                        color = LiquidCyan
                    )
                }
                if (activeTouchCount > 0) {
                    GlassPillBadge(
                        text = "$activeTouchCount ngón",
                        accent = EmeraldOnline,
                        modifier = Modifier.padding(end = 4.dp)
                    )
                }
                GlassPillBadge(
                    text = if (state.activeQuality.adaptiveEnabled) "ABR" else state.activeQuality.resolutionBadge,
                    accent = LiquidCyan,
                    modifier = Modifier
                        .clickable { showQualitySheet = true }
                        .padding(end = 2.dp)
                )
                IconButton(onClick = { showQualitySheet = true }, modifier = Modifier.testTag("open_quality_sheet_button")) {
                    Icon(Icons.Rounded.Tune, contentDescription = "Chỉnh chất lượng", tint = LiquidCyan)
                }
                IconButton(onClick = { showHud = false }, modifier = Modifier.testTag("hide_hud_button")) {
                    Icon(Icons.Rounded.VisibilityOff, contentDescription = "Ẩn thanh điều khiển khi chơi game", tint = TextSecondary)
                }
            }
        }

        // Subtle floating restore pill when HUD is hidden for uninterrupted gaming
        AnimatedVisibility(
            visible = !showHud,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .statusBarsPadding()
                .padding(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .liquidGlass(RoundedCornerShape(18.dp), alphaFill = 0.28f, highlighted = true)
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .clickable { showHud = true }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("show_hud_button")
            ) {
                Icon(Icons.Rounded.TouchApp, contentDescription = null, tint = EmeraldOnline, modifier = Modifier.size(16.dp))
                Text(
                    if (activeTouchCount > 0) "$activeTouchCount ngón" else "Hiện HUD",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextPrimary
                )
                Icon(Icons.Rounded.Visibility, contentDescription = "Hiện thanh điều khiển", tint = LiquidCyan, modifier = Modifier.size(16.dp))
            }
        }

        // Translucent Floating Liquid-Glass Bottom Dock (Compact Nav + Quick Controls)
        AnimatedVisibility(
            visible = showHud,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.BottomCenter)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 10.dp, vertical = 10.dp)
                    .liquidGlass(RoundedCornerShape(24.dp), alphaFill = 0.34f, highlighted = true)
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                quickToast?.let { note ->
                    Text(
                        text = note,
                        style = MaterialTheme.typography.labelSmall,
                        color = EmeraldOnline,
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(bottom = 2.dp)
                    )
                }

                // Row 1: Compact Android Navigation Bar (Back • Home • Recents) + Quick Volume
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CompactGlassAction(
                        icon = Icons.AutoMirrored.Rounded.ArrowBack,
                        label = "Thoát",
                        tint = TextPrimary,
                        testTag = "nav_back_b_button",
                        onClick = {
                            onCommand(RemoteCommands.NAV_BACK, "")
                            quickToast = "Đã gửi Thoát (Back)"
                        }
                    )
                    CompactGlassAction(
                        icon = Icons.Rounded.Home,
                        label = "Trang chủ",
                        tint = LiquidCyan,
                        testTag = "nav_home_b_button",
                        onClick = {
                            onCommand(RemoteCommands.NAV_HOME, "")
                            quickToast = "Đã về Trang chủ (Home)"
                        }
                    )
                    CompactGlassAction(
                        icon = Icons.Rounded.CropSquare,
                        label = "Đa nhiệm",
                        tint = TextPrimary,
                        testTag = "nav_recents_b_button",
                        onClick = {
                            onCommand(RemoteCommands.NAV_RECENTS, "")
                            quickToast = "Đã gửi Đa nhiệm (Recents)"
                        }
                    )
                    CompactGlassAction(
                        icon = Icons.AutoMirrored.Rounded.VolumeDown,
                        label = "Âm −",
                        tint = TextPrimary,
                        testTag = "vol_down_b_button",
                        onClick = {
                            onCommand(RemoteCommands.VOLUME_DOWN, "")
                            quickToast = "Giảm âm lượng"
                        }
                    )
                    CompactGlassAction(
                        icon = Icons.AutoMirrored.Rounded.VolumeUp,
                        label = "Âm +",
                        tint = TextPrimary,
                        testTag = "vol_up_b_button",
                        onClick = {
                            onCommand(RemoteCommands.VOLUME_UP, "")
                            quickToast = "Tăng âm lượng"
                        }
                    )
                }

                // Row 2: Two-way Clipboard • Keep Awake • Open URL • Reconnect • Remote Stop B
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CompactGlassAction(
                        icon = Icons.Rounded.ContentPaste,
                        label = "Gửi Clip",
                        tint = LiquidCyan,
                        testTag = "clip_send_b_button",
                        onClick = {
                            val txt = clipboard.getText()?.text.orEmpty()
                            if (txt.isNotBlank()) {
                                onCommand(RemoteCommands.CLIPBOARD_SET, txt)
                                quickToast = "Đã gửi Clipboard sang B"
                            } else {
                                quickToast = "Clipboard Máy A đang trống"
                            }
                        }
                    )
                    CompactGlassAction(
                        icon = Icons.Rounded.ContentCopy,
                        label = "Lấy Clip",
                        tint = LiquidCyan,
                        testTag = "clip_get_b_button",
                        onClick = {
                            onCommand(RemoteCommands.CLIPBOARD_GET, "")
                            quickToast = "Đang lấy Clipboard từ B…"
                        }
                    )
                    CompactGlassAction(
                        icon = Icons.Rounded.WbSunny,
                        label = "Giữ sáng",
                        tint = EmeraldOnline,
                        testTag = "keep_awake_b_button",
                        onClick = {
                            onCommand(RemoteCommands.KEEP_AWAKE_ON, "")
                            quickToast = "Đã bật giữ sáng B"
                        }
                    )
                    CompactGlassAction(
                        icon = Icons.Rounded.OpenInBrowser,
                        label = "Mở URL",
                        tint = TextPrimary,
                        testTag = "open_url_b_button",
                        onClick = { showUrlDialog = true }
                    )
                    CompactGlassAction(
                        icon = Icons.Rounded.PowerSettingsNew,
                        label = "Tắt B",
                        tint = CoralOffline,
                        testTag = "remote_stop_b_button",
                        onClick = { showStopDialog = true }
                    )
                }
            }
        }
    }

    if (showQualitySheet) {
        QualityControlSheet(
            current = state.activeQuality,
            onDismiss = { showQualitySheet = false },
            onApply = { cfg ->
                onQualityChange(cfg)
            }
        )
    }

    if (showUrlDialog) {
        AlertDialog(
            onDismissRequest = { showUrlDialog = false },
            containerColor = MidnightSlate,
            title = { Text("Mở liên kết trên Máy B", color = TextPrimary) },
            text = {
                OutlinedTextField(
                    value = urlDraft,
                    onValueChange = { urlDraft = it },
                    label = { Text("URL (https://...)") },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showUrlDialog = false
                        onCommand(RemoteCommands.OPEN_URL, urlDraft)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = LiquidCyan, contentColor = DeepOceanBg)
                ) { Text("Gửi lệnh") }
            },
            dismissButton = {
                TextButton(onClick = { showUrlDialog = false }) { Text("Hủy", color = TextSecondary) }
            }
        )
    }

    if (showStopDialog) {
        AlertDialog(
            onDismissRequest = { showStopDialog = false },
            containerColor = MidnightSlate,
            icon = { Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, tint = CoralOffline) },
            title = { Text("Quyền điều khiển Máy B (${device.name})", color = TextPrimary) },
            text = {
                Text(
                    "Máy B không thể tự tắt bằng giao diện trên máy đó. Chọn hành động được xác thực bằng mã PIN của Máy A:",
                    color = TextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showStopDialog = false
                        onCommand(RemoteCommands.STOP_NODE_SERVICE, "")
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CoralOffline, contentColor = DeepOceanBg),
                    modifier = Modifier.testTag("confirm_stop_b_service")
                ) { Text("Tắt dịch vụ 24/7") }
            },
            dismissButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            showStopDialog = false
                            onCommand(RemoteCommands.UNLOCK_ROLE_TO_SELECT, "")
                        }
                    ) {
                        Icon(Icons.Rounded.LockOpen, contentDescription = null, modifier = Modifier.size(16.dp), tint = AmberReconnect)
                        Spacer(Modifier.width(4.dp))
                        Text("Mở khóa vai trò", color = AmberReconnect)
                    }
                    TextButton(onClick = { showStopDialog = false }) {
                        Text("Hủy", color = TextSecondary)
                    }
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QualityControlSheet(
    current: StreamQualityConfig,
    onDismiss: () -> Unit,
    onApply: (StreamQualityConfig) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedPreset by remember { mutableStateOf(current.preset) }
    var longEdge by remember { mutableFloatStateOf(current.maxLongEdge.toFloat()) }
    var fps by remember { mutableFloatStateOf(current.targetFps.toFloat()) }
    var quality by remember { mutableFloatStateOf(current.jpegQuality.toFloat()) }
    var maxMbps by remember { mutableFloatStateOf(current.maxMbps) }
    var sharpenHd by remember { mutableStateOf(current.sharpenHd) }
    var adaptive by remember { mutableStateOf(current.adaptiveEnabled) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MidnightSlate,
        contentColor = TextPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.HighQuality, contentDescription = null, tint = LiquidCyan)
                Text("Độ phân giải & ABR linh hoạt", style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
            }
            Text(
                "Tự động tối ưu theo băng thông mạng mà vẫn ưu tiên giữ độ nét Full HD không mờ.",
                style = MaterialTheme.typography.bodySmall,
                color = TextSecondary
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                QualityPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = selectedPreset == preset,
                        onClick = {
                            selectedPreset = preset
                            if (preset != QualityPreset.CUSTOM) {
                                longEdge = preset.maxLongEdge.toFloat()
                                fps = preset.targetFps.toFloat()
                                quality = preset.quality.toFloat()
                                maxMbps = preset.maxMbps
                                sharpenHd = preset.sharpenHd
                                adaptive = preset.isAdaptive
                            }
                        },
                        label = { Text(preset.labelVi, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = LiquidCyan.copy(alpha = 0.24f),
                            selectedLabelColor = LiquidCyan,
                            labelColor = TextSecondary
                        )
                    )
                }
            }

            LabeledSlider(
                label = "Cạnh dài độ phân giải",
                valueText = "${longEdge.roundToInt()} px",
                value = longEdge,
                range = 640f..2400f
            ) {
                selectedPreset = QualityPreset.CUSTOM
                longEdge = it
            }

            LabeledSlider(
                label = "Tốc độ khung hình mục tiêu",
                valueText = "${fps.roundToInt()} FPS",
                value = fps,
                range = 10f..60f
            ) {
                selectedPreset = QualityPreset.CUSTOM
                fps = it
            }

            LabeledSlider(
                label = "Độ sắc nét khung hình (chống mờ)",
                valueText = "${quality.roundToInt()}%",
                value = quality,
                range = 45f..95f
            ) {
                selectedPreset = QualityPreset.CUSTOM
                quality = it
            }

            LabeledSlider(
                label = "Trần băng thông tối đa",
                valueText = "%.1f Mbps".format(maxMbps),
                value = maxMbps,
                range = 1f..25f
            ) {
                selectedPreset = QualityPreset.CUSTOM
                maxMbps = it
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Nâng nét Full HD+ (Sharpen)", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                    Text("Giữ chữ và biểu tượng sắc cạnh trên màn hình B", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
                Switch(
                    checked = sharpenHd,
                    onCheckedChange = { sharpenHd = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = DeepOceanBg, checkedTrackColor = LiquidCyan)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("ABR Thông minh theo mạng", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                    Text("Giảm FPS trước khi giảm độ phân giải khi ping tăng", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
                Switch(
                    checked = adaptive,
                    onCheckedChange = { adaptive = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = DeepOceanBg, checkedTrackColor = EmeraldOnline)
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f).height(50.dp)
                ) { Text("Đóng", color = TextSecondary) }
                Button(
                    onClick = {
                        onApply(
                            StreamQualityConfig(
                                preset = selectedPreset,
                                maxLongEdge = longEdge.roundToInt(),
                                targetFps = fps.roundToInt(),
                                jpegQuality = quality.roundToInt(),
                                maxMbps = (maxMbps * 10).roundToInt() / 10f,
                                sharpenHd = sharpenHd,
                                adaptiveEnabled = adaptive
                            )
                        )
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = LiquidCyan, contentColor = DeepOceanBg),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(1.4f)
                        .height(50.dp)
                        .testTag("apply_quality_button")
                ) { Text("Áp dụng ngay", fontWeight = FontWeight.Bold) }
            }
            Spacer(Modifier.height(10.dp))
        }
    }
}

@Composable
private fun CompactGlassAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    testTag: String,
    onClick: () -> Unit
) {
    Column(
        modifier = Modifier
            .testTag(testTag)
            .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            maxLines = 1
        )
    }
}

@Composable
private fun LabeledSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            Text(valueText, style = MaterialTheme.typography.labelMedium, color = LiquidCyan)
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = LiquidCyan,
                activeTrackColor = LiquidCyan,
                inactiveTrackColor = Color.White.copy(alpha = 0.14f)
            )
        )
    }
}
