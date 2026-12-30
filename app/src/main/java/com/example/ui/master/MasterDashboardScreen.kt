package com.example.ui.master

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.core.AutoUpdateEngine
import com.example.core.AutoUpdateStage
import com.example.core.ConnectionState
import com.example.core.DiscoveredNode
import com.example.core.NetworkUtils
import com.example.core.QualityPreset
import com.example.core.RemoteCommands
import com.example.core.RemoteUpdateInfo
import com.example.core.RemoteUpdateManager
import com.example.core.StreamQualityConfig
import com.example.core.UpdateCheckResult
import com.example.data.DeviceEntity
import com.example.data.EventLogEntity
import com.example.data.UserPrefs
import com.example.network.DeviceRuntimeState
import com.example.ui.theme.AmberReconnect
import com.example.ui.theme.AquaGlow
import com.example.ui.theme.CoralOffline
import com.example.ui.theme.DeepOceanBg
import com.example.ui.theme.EmeraldOnline
import com.example.ui.theme.GlassPillBadge
import com.example.ui.theme.GlassStatusDot
import com.example.ui.theme.LiquidCyan
import com.example.ui.theme.LiquidGlassBackdrop
import com.example.ui.theme.MidnightSlate
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.liquidGlass
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class MasterTab(val label: String, val icon: ImageVector) {
    FLEET("Thiết bị", Icons.Rounded.Devices),
    SYNC("Đồng bộ", Icons.Rounded.Hub),
    NETWORK("Mạng & Update", Icons.Rounded.NetworkCheck)
}

@Composable
fun MasterDashboardScreen(
    prefs: UserPrefs,
    devices: List<DeviceEntity>,
    runtimeStates: Map<Long, DeviceRuntimeState>,
    logs: List<EventLogEntity>,
    discoveredNodes: List<DiscoveredNode>,
    isScanningLan: Boolean,
    bannerMessage: String?,
    availableUpdate: RemoteUpdateInfo?,
    updateCheckState: UpdateCheckResult?,
    autoUpdateStage: AutoUpdateStage?,
    isCheckingUpdate: Boolean,
    onConsumeBanner: () -> Unit,
    onOpenControl: (Long) -> Unit,
    onAddDevice: (String, String, Int, String, String) -> Unit,
    onDeleteDevice: (Long) -> Unit,
    onTogglePin: (DeviceEntity) -> Unit,
    onForceReconnect: (Long) -> Unit,
    onReconnectAll: () -> Unit,
    onScanLan: () -> Unit,
    onAddSelfLoopback: () -> Unit,
    onBatchCommand: (Collection<Long>, String, String) -> Unit,
    onBatchQuality: (Collection<Long>, StreamQualityConfig) -> Unit,
    onToggleAutoReconnect: (Boolean) -> Unit,
    onSetDefaultPreset: (QualityPreset) -> Unit,
    onSaveUpdateManifestUrl: (String) -> Unit,
    onToggleAutoCheckUpdates: (Boolean) -> Unit,
    onCheckRemoteUpdate: (String?) -> Unit,
    onStartAutoInstall: (RemoteUpdateInfo) -> Unit,
    onPushUpdateToAllNodes: () -> Unit,
    onClearLogs: () -> Unit,
    onSwitchRole: () -> Unit
) {
    var currentTab by remember { mutableIntStateOf(0) }
    var showAddSheet by remember { mutableStateOf(false) }
    var showRoleSwitchDialog by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(setOf<Long>()) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(bannerMessage) {
        if (!bannerMessage.isNullOrBlank()) {
            snackbarHostState.showSnackbar(bannerMessage)
            onConsumeBanner()
        }
    }

    val onlineCount = devices.count { runtimeStates[it.id]?.connectionState == ConnectionState.ONLINE }
    val reconnectingCount = devices.count {
        val s = runtimeStates[it.id]?.connectionState
        s == ConnectionState.RECONNECTING || s == ConnectionState.CONNECTING
    }
    val avgRtt = runtimeStates.values
        .filter { it.connectionState == ConnectionState.ONLINE && it.rttMs > 0 }
        .map { it.rttMs }
        .takeIf { it.isNotEmpty() }
        ?.average()?.toInt() ?: 0

    LiquidGlassBackdrop(intensity = 0.72f) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 720.dp

            Row(modifier = Modifier.fillMaxSize()) {
                if (useRail) {
                    NavigationRail(
                        containerColor = DeepOceanBg.copy(alpha = 0.72f),
                        contentColor = TextPrimary,
                        modifier = Modifier
                            .fillMaxHeight()
                            .statusBarsPadding()
                            .navigationBarsPadding()
                    ) {
                        Spacer(Modifier.height(16.dp))
                        MasterTab.entries.forEachIndexed { idx, tab ->
                            NavigationRailItem(
                                selected = currentTab == idx,
                                onClick = { currentTab = idx },
                                icon = { Icon(tab.icon, contentDescription = tab.label) },
                                label = { Text(tab.label, style = MaterialTheme.typography.labelSmall) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = LiquidCyan,
                                    selectedTextColor = LiquidCyan,
                                    indicatorColor = LiquidCyan.copy(alpha = 0.16f),
                                    unselectedIconColor = TextMuted,
                                    unselectedTextColor = TextMuted
                                ),
                                modifier = Modifier.testTag("nav_tab_${idx}")
                            )
                        }
                    }
                }

                Scaffold(
                    containerColor = Color.Transparent,
                    snackbarHost = { SnackbarHost(snackbarHostState) },
                    floatingActionButton = {
                        if (currentTab == 0) {
                            FloatingActionButton(
                                onClick = { showAddSheet = true },
                                containerColor = LiquidCyan,
                                contentColor = DeepOceanBg,
                                shape = RoundedCornerShape(18.dp),
                                modifier = Modifier
                                    .navigationBarsPadding()
                                    .testTag("fab_add_device")
                            ) {
                                Icon(Icons.Rounded.Add, contentDescription = "Thêm máy B")
                            }
                        }
                    },
                        bottomBar = {
                            if (!useRail) {
                                NavigationBar(
                                    containerColor = Color(0x52061321),
                                    tonalElevation = 0.dp,
                                    modifier = Modifier
                                        .border(0.8.dp, IceBorder(), RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                                        .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                                ) {
                                MasterTab.entries.forEachIndexed { idx, tab ->
                                    NavigationBarItem(
                                        selected = currentTab == idx,
                                        onClick = { currentTab = idx },
                                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                                        label = { Text(tab.label) },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = LiquidCyan,
                                            selectedTextColor = LiquidCyan,
                                            indicatorColor = LiquidCyan.copy(alpha = 0.18f),
                                            unselectedIconColor = TextMuted,
                                            unselectedTextColor = TextMuted
                                        ),
                                        modifier = Modifier.testTag("nav_tab_${idx}")
                                    )
                                }
                            }
                        }
                    }
                ) { innerPadding ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(innerPadding)
                            .padding(horizontal = 16.dp)
                    ) {
                        // Top liquid glass header
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "HydroLink A",
                                        style = MaterialTheme.typography.headlineMedium,
                                        color = TextPrimary
                                    )
                                    GlassPillBadge(
                                        text = if (prefs.autoReconnectEnabled) "24/7" else "MANUAL",
                                        accent = if (prefs.autoReconnectEnabled) EmeraldOnline else AmberReconnect
                                    )
                                    if (availableUpdate != null) {
                                        GlassPillBadge(
                                            text = "v${availableUpdate.latestVersionName}",
                                            accent = AmberReconnect,
                                            modifier = Modifier.clickable { currentTab = 2 }
                                        )
                                    }
                                }
                                Text(
                                    text = "$onlineCount/${devices.size} trực tuyến" +
                                        if (avgRtt > 0) " • Ping TB ${avgRtt}ms" else " • Chờ thiết bị B",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = TextSecondary
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                IconButton(
                                    onClick = onReconnectAll,
                                    modifier = Modifier.testTag("reconnect_all_button")
                                ) {
                                    Icon(Icons.Rounded.Refresh, contentDescription = "Kết nối lại tất cả", tint = LiquidCyan)
                                }
                                IconButton(
                                    onClick = { showRoleSwitchDialog = true },
                                    modifier = Modifier.testTag("switch_role_button")
                                ) {
                                    Icon(Icons.Rounded.SwapHoriz, contentDescription = "Đổi vai trò", tint = TextSecondary)
                                }
                            }
                        }

                        when (currentTab) {
                            0 -> FleetTabContent(
                                devices = devices,
                                runtimeStates = runtimeStates,
                                onlineCount = onlineCount,
                                reconnectingCount = reconnectingCount,
                                avgRtt = avgRtt,
                                onOpenControl = onOpenControl,
                                onDelete = onDeleteDevice,
                                onTogglePin = onTogglePin,
                                onForceReconnect = onForceReconnect,
                                onAddClick = { showAddSheet = true },
                                onScanLan = {
                                    onScanLan()
                                    showAddSheet = true
                                },
                                onAddSelfLoopback = onAddSelfLoopback
                            )

                            1 -> BatchSyncTabContent(
                                devices = devices,
                                runtimeStates = runtimeStates,
                                selectedIds = selectedIds,
                                onUpdateSelection = { selectedIds = it },
                                onBatchCommand = onBatchCommand,
                                onBatchQuality = onBatchQuality
                            )

                            2 -> NetworkHealthTabContent(
                                prefs = prefs,
                                runtimeStates = runtimeStates,
                                logs = logs,
                                availableUpdate = availableUpdate,
                                updateCheckState = updateCheckState,
                                autoUpdateStage = autoUpdateStage,
                                isCheckingUpdate = isCheckingUpdate,
                                onToggleAutoReconnect = onToggleAutoReconnect,
                                onSetDefaultPreset = onSetDefaultPreset,
                                onSaveUpdateManifestUrl = onSaveUpdateManifestUrl,
                                onToggleAutoCheckUpdates = onToggleAutoCheckUpdates,
                                onCheckRemoteUpdate = onCheckRemoteUpdate,
                                onStartAutoInstall = onStartAutoInstall,
                                onPushUpdateToAllNodes = onPushUpdateToAllNodes,
                                onAddSelfLoopback = onAddSelfLoopback,
                                onClearLogs = onClearLogs
                            )
                        }
                    }
                }
            }
        }
    }

    if (showAddSheet) {
        AddDeviceSheet(
            discoveredNodes = discoveredNodes,
            isScanning = isScanningLan,
            onDismiss = { showAddSheet = false },
            onScanLan = onScanLan,
            onAddDevice = onAddDevice
        )
    }

    if (showRoleSwitchDialog) {
        AlertDialog(
            onDismissRequest = { showRoleSwitchDialog = false },
            containerColor = MidnightSlate,
            title = { Text("Đổi vai trò thiết bị?", color = TextPrimary) },
            text = {
                Text(
                    "Quay về màn hình chọn vai trò (Máy chính A hoặc Máy B bị điều khiển)? Danh sách máy B đã lưu vẫn được giữ an toàn.",
                    color = TextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRoleSwitchDialog = false
                        onSwitchRole()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = LiquidCyan, contentColor = DeepOceanBg)
                ) { Text("Xác nhận") }
            },
            dismissButton = {
                TextButton(onClick = { showRoleSwitchDialog = false }) { Text("Đóng", color = TextSecondary) }
            }
        )
    }
}

private fun IceBorder() = Color(0x44C8F7FF)

@Composable
private fun FleetTabContent(
    devices: List<DeviceEntity>,
    runtimeStates: Map<Long, DeviceRuntimeState>,
    onlineCount: Int,
    reconnectingCount: Int,
    avgRtt: Int,
    onOpenControl: (Long) -> Unit,
    onDelete: (Long) -> Unit,
    onTogglePin: (DeviceEntity) -> Unit,
    onForceReconnect: (Long) -> Unit,
    onAddClick: () -> Unit,
    onScanLan: () -> Unit,
    onAddSelfLoopback: () -> Unit
) {
    var activeFilter by remember { mutableStateOf("Tất cả") }
    val groupTags = remember(devices) {
        listOf("Tất cả", "Trực tuyến") + devices.map { it.groupTag }.distinct()
    }
    val filtered = remember(devices, runtimeStates, activeFilter) {
        when (activeFilter) {
            "Tất cả" -> devices
            "Trực tuyến" -> devices.filter { runtimeStates[it.id]?.connectionState == ConnectionState.ONLINE }
            else -> devices.filter { it.groupTag == activeFilter }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 96.dp)
    ) {
        // KPI Summary Glass Strip
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(RoundedCornerShape(20.dp), alphaFill = 0.28f, highlighted = true)
                    .padding(vertical = 14.dp, horizontal = 12.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                KpiMetric("Trực tuyến", "$onlineCount", EmeraldOnline)
                KpiMetric("Kết nối lại", "$reconnectingCount", AmberReconnect)
                KpiMetric("Ping TB", if (avgRtt > 0) "${avgRtt}ms" else "--", LiquidCyan)
                KpiMetric("Tổng máy B", "${devices.size}", TextPrimary)
            }
        }

        if (devices.isNotEmpty()) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    groupTags.forEach { tag ->
                        FilterChip(
                            selected = activeFilter == tag,
                            onClick = { activeFilter = tag },
                            label = { Text(tag, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = LiquidCyan.copy(alpha = 0.22f),
                                selectedLabelColor = LiquidCyan,
                                labelColor = TextSecondary
                            )
                        )
                    }
                }
            }
        }

        if (devices.isEmpty()) {
            item {
                EmptyFleetCard(
                    onAddClick = onAddClick,
                    onScanLan = onScanLan,
                    onAddSelfLoopback = onAddSelfLoopback
                )
            }
        } else {
            items(filtered, key = { it.id }) { device ->
                val state = runtimeStates[device.id] ?: DeviceRuntimeState(device.id)
                DeviceFleetCard(
                    device = device,
                    state = state,
                    onOpenControl = { onOpenControl(device.id) },
                    onForceReconnect = { onForceReconnect(device.id) },
                    onTogglePin = { onTogglePin(device) },
                    onDelete = { onDelete(device.id) }
                )
            }
        }
    }
}

@Composable
private fun KpiMetric(label: String, value: String, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleMedium, color = color, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
    }
}

@Composable
private fun EmptyFleetCard(
    onAddClick: () -> Unit,
    onScanLan: () -> Unit,
    onAddSelfLoopback: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .liquidGlass(RoundedCornerShape(22.dp), alphaFill = 0.26f, highlighted = false)
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Image(
            painter = painterResource(R.drawable.img_empty_fleet),
            contentDescription = "Chưa có thiết bị B",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(18.dp))
        )
        Text(
            "Chưa có máy B nào được ghép nối",
            style = MaterialTheme.typography.headlineSmall,
            color = TextPrimary
        )
        Text(
            "Mở ứng dụng này trên Cloud Phone hoặc máy phụ, chọn \"Máy bị điều khiển (B)\", sau đó quét LAN hoặc nhập IP:Port và mã PIN 6 số.",
            style = MaterialTheme.typography.bodyMedium,
            color = TextSecondary
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onAddClick,
                colors = ButtonDefaults.buttonColors(containerColor = LiquidCyan, contentColor = DeepOceanBg),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("empty_add_device_button")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Thêm máy B", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(
                onClick = onScanLan,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("empty_scan_lan_button")
            ) {
                Icon(Icons.Rounded.Radar, contentDescription = null, modifier = Modifier.size(18.dp), tint = LiquidCyan)
                Spacer(Modifier.width(6.dp))
                Text("Quét LAN", color = LiquidCyan)
            }
        }
        TextButton(
            onClick = onAddSelfLoopback,
            modifier = Modifier.testTag("self_loopback_button")
        ) {
            Icon(Icons.Rounded.Speed, contentDescription = null, modifier = Modifier.size(16.dp), tint = AquaGlow)
            Spacer(Modifier.width(6.dp))
            Text("Chạy kiểm tra TCP Loopback ngay trên máy (127.0.0.1)", color = AquaGlow, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun DeviceFleetCard(
    device: DeviceEntity,
    state: DeviceRuntimeState,
    onOpenControl: () -> Unit,
    onForceReconnect: () -> Unit,
    onTogglePin: () -> Unit,
    onDelete: () -> Unit
) {
    val statusColor = when (state.connectionState) {
        ConnectionState.ONLINE -> EmeraldOnline
        ConnectionState.CONNECTING, ConnectionState.RECONNECTING -> AmberReconnect
        ConnectionState.AUTH_FAILED, ConnectionState.OFFLINE -> CoralOffline
    }
    val shape = RoundedCornerShape(22.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .liquidGlass(shape = shape, alphaFill = 0.28f, highlighted = state.connectionState == ConnectionState.ONLINE)
            .clickable(onClick = onOpenControl)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            GlassStatusDot(
                color = statusColor,
                pulsing = state.connectionState == ConnectionState.ONLINE || state.connectionState == ConnectionState.RECONNECTING,
                modifier = Modifier.size(14.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = device.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (device.pinned) {
                        Icon(Icons.Rounded.PushPin, contentDescription = "Đã ghim", tint = LiquidCyan, modifier = Modifier.size(14.dp))
                    }
                }
                Text(
                    text = "${com.example.core.CloudRelayConfig.displayAddress(device.host, device.port)} • ${device.groupTag}",
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary
                )
            }
            GlassPillBadge(
                text = when (state.connectionState) {
                    ConnectionState.RECONNECTING -> if (state.nextRetryInSec > 0) "Thử lại ${state.nextRetryInSec}s" else "Đang nối lại"
                    else -> state.connectionState.labelVi
                },
                accent = statusColor
            )
        }

        // Real Live Metrics Row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            MetricChip(
                text = if (state.rttMs > 0) "${state.rttMs} ms" else "-- ms",
                accent = if (state.rttMs in 1..60) EmeraldOnline else if (state.rttMs > 120) AmberReconnect else TextMuted
            )
            MetricChip(
                text = "${state.activeQuality.resolutionBadge} • ${if (state.actualFps > 0) state.actualFps else state.activeQuality.targetFps}fps",
                accent = LiquidCyan
            )
            MetricChip(
                text = if (com.example.core.CloudRelayConfig.isCloudHost(device.host)) "Cloud TLS" else "LAN TCP",
                accent = if (com.example.core.CloudRelayConfig.isCloudHost(device.host)) EmeraldOnline else LiquidCyan
            )
            if (state.encrypted) {
                MetricChip(
                    text = "AES-256",
                    accent = EmeraldOnline
                )
            }
            if (state.telemetry.batteryPercent >= 0) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier
                        .background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 7.dp, vertical = 4.dp)
                ) {
                    Icon(
                        if (state.telemetry.isCharging) Icons.Rounded.BatteryChargingFull else Icons.Rounded.BatteryStd,
                        contentDescription = "Pin",
                        tint = if (state.telemetry.batteryPercent <= 20) CoralOffline else EmeraldOnline,
                        modifier = Modifier.size(13.dp)
                    )
                    Text("${state.telemetry.batteryPercent}%", style = MaterialTheme.typography.labelSmall, color = TextPrimary)
                }
            }
            if (state.telemetry.uptimeSeconds > 0) {
                Text(
                    NetworkUtils.formatUptime(state.telemetry.uptimeSeconds),
                    style = MaterialTheme.typography.labelSmall,
                    color = TextMuted
                )
            }
        }

        if (state.lastError.isNotBlank() && state.connectionState != ConnectionState.ONLINE) {
            Text(
                text = state.lastError,
                style = MaterialTheme.typography.bodySmall,
                color = AmberReconnect,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        // Action row with >= 48.dp touch targets
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Button(
                onClick = onOpenControl,
                colors = ButtonDefaults.buttonColors(
                    containerColor = LiquidCyan.copy(alpha = 0.22f),
                    contentColor = LiquidCyan
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .height(48.dp)
                    .testTag("control_device_${device.id}")
            ) {
                Icon(Icons.Rounded.HighQuality, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Điều khiển HD")
            }

            Row {
                IconButton(onClick = onForceReconnect) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Kết nối lại", tint = TextSecondary)
                }
                IconButton(onClick = onTogglePin) {
                    Icon(Icons.Rounded.PushPin, contentDescription = "Ghim", tint = if (device.pinned) LiquidCyan else TextMuted)
                }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "Xóa", tint = CoralOffline)
                }
            }
        }
    }
}

@Composable
private fun MetricChip(text: String, accent: Color) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = accent,
        modifier = Modifier
            .background(accent.copy(alpha = 0.12f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    )
}

@Composable
private fun BatchSyncTabContent(
    devices: List<DeviceEntity>,
    runtimeStates: Map<Long, DeviceRuntimeState>,
    selectedIds: Set<Long>,
    onUpdateSelection: (Set<Long>) -> Unit,
    onBatchCommand: (Collection<Long>, String, String) -> Unit,
    onBatchQuality: (Collection<Long>, StreamQualityConfig) -> Unit
) {
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    var urlInput by remember { mutableStateOf("https://") }
    var clipText by remember { mutableStateOf("") }
    var confirmBatchStop by remember { mutableStateOf(false) }

    val validSelected = selectedIds.filter { id -> devices.any { it.id == id } }.toSet()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Device selector card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlass(RoundedCornerShape(20.dp), alphaFill = 0.28f, highlighted = true)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Chọn thiết bị đồng bộ (${validSelected.size}/${devices.size})", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = { onUpdateSelection(devices.map { it.id }.toSet()) }) {
                        Text("Tất cả", color = LiquidCyan)
                    }
                    TextButton(onClick = {
                        onUpdateSelection(
                            devices.filter { runtimeStates[it.id]?.connectionState == ConnectionState.ONLINE }
                                .map { it.id }.toSet()
                        )
                    }) {
                        Text("Online", color = EmeraldOnline)
                    }
                }
            }

            if (devices.isEmpty()) {
                Text("Chưa có thiết bị B nào. Hãy thêm máy ở tab Thiết bị.", color = TextMuted, style = MaterialTheme.typography.bodySmall)
            } else {
                devices.forEach { d ->
                    val online = runtimeStates[d.id]?.connectionState == ConnectionState.ONLINE
                    val checked = d.id in validSelected
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (checked) LiquidCyan.copy(alpha = 0.12f) else Color.White.copy(alpha = 0.04f))
                            .clickable {
                                onUpdateSelection(if (checked) validSelected - d.id else validSelected + d.id)
                            }
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = {
                                onUpdateSelection(if (it) validSelected + d.id else validSelected - d.id)
                            },
                            colors = CheckboxDefaults.colors(checkedColor = LiquidCyan, checkmarkColor = DeepOceanBg)
                        )
                        GlassStatusDot(
                            color = if (online) EmeraldOnline else CoralOffline,
                            pulsing = online,
                            modifier = Modifier.size(10.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(d.name, style = MaterialTheme.typography.bodyLarge, color = TextPrimary)
                            Text("${com.example.core.CloudRelayConfig.displayAddress(d.host, d.port)} • ${d.groupTag}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                        }
                    }
                }
            }
        }

        // Batch Quality Switcher
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlass(RoundedCornerShape(20.dp), alphaFill = 0.26f)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Đổi độ phân giải hàng loạt", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    QualityPreset.AUTO_ABR,
                    QualityPreset.FHD_PLUS,
                    QualityPreset.FHD,
                    QualityPreset.HD,
                    QualityPreset.SAVER
                ).forEach { preset ->
                    FilterChip(
                        selected = false,
                        onClick = { onBatchQuality(validSelected, StreamQualityConfig.fromPreset(preset)) },
                        label = { Text(preset.labelVi, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = LiquidCyan.copy(alpha = 0.12f),
                            labelColor = LiquidCyan
                        )
                    )
                }
            }
        }

        // Quick Actions Grid
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlass(RoundedCornerShape(20.dp), alphaFill = 0.26f)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Lệnh điều khiển đồng thời", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BatchActionTile("Âm +", Icons.AutoMirrored.Rounded.VolumeUp, LiquidCyan, Modifier.weight(1f)) {
                    onBatchCommand(validSelected, RemoteCommands.VOLUME_UP, "")
                }
                BatchActionTile("Âm −", Icons.AutoMirrored.Rounded.VolumeDown, LiquidCyan, Modifier.weight(1f)) {
                    onBatchCommand(validSelected, RemoteCommands.VOLUME_DOWN, "")
                }
                BatchActionTile("Tắt tiếng", Icons.AutoMirrored.Rounded.VolumeOff, AmberReconnect, Modifier.weight(1f)) {
                    onBatchCommand(validSelected, RemoteCommands.VOLUME_MUTE, "")
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BatchActionTile("Giữ sáng", Icons.Rounded.WbSunny, EmeraldOnline, Modifier.weight(1f)) {
                    onBatchCommand(validSelected, RemoteCommands.KEEP_AWAKE_ON, "")
                }
                BatchActionTile("Ping đo trễ", Icons.Rounded.Bolt, LiquidCyan, Modifier.weight(1f)) {
                    onBatchCommand(validSelected, RemoteCommands.PING_CHECK, "")
                }
                BatchActionTile("Tắt Máy B", Icons.Rounded.PowerSettingsNew, CoralOffline, Modifier.weight(1f)) {
                    if (validSelected.isNotEmpty()) confirmBatchStop = true
                }
            }
        }

        // Batch Clipboard & URL Broadcast
        val fieldColors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = LiquidCyan,
            unfocusedBorderColor = TextMuted.copy(alpha = 0.45f),
            focusedTextColor = TextPrimary,
            unfocusedTextColor = TextPrimary
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .liquidGlass(RoundedCornerShape(20.dp), alphaFill = 0.26f)
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Đồng bộ Clipboard & Mở URL", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
            OutlinedTextField(
                value = clipText,
                onValueChange = { clipText = it },
                label = { Text("Văn bản gửi tới Clipboard các máy B") },
                trailingIcon = {
                    IconButton(onClick = { clipText = clipboard.getText()?.text.orEmpty() }) {
                        Icon(Icons.Rounded.ContentPaste, contentDescription = "Dán", tint = LiquidCyan)
                    }
                },
                colors = fieldColors,
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = { onBatchCommand(validSelected, RemoteCommands.CLIPBOARD_SET, clipText) },
                enabled = clipText.isNotBlank() && validSelected.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = LiquidCyan, contentColor = DeepOceanBg),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Gửi Clipboard đồng loạt", fontWeight = FontWeight.Bold)
            }

            OutlinedTextField(
                value = urlInput,
                onValueChange = { urlInput = it },
                label = { Text("Liên kết URL mở trên tất cả máy B") },
                colors = fieldColors,
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedButton(
                onClick = { onBatchCommand(validSelected, RemoteCommands.OPEN_URL, urlInput) },
                enabled = (urlInput.startsWith("http://") || urlInput.startsWith("https://")) && validSelected.isNotEmpty(),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().height(48.dp)
            ) {
                Icon(Icons.Rounded.OpenInBrowser, contentDescription = null, modifier = Modifier.size(18.dp), tint = LiquidCyan)
                Spacer(Modifier.width(8.dp))
                Text("Mở URL đồng loạt", color = LiquidCyan)
            }
        }
    }

    if (confirmBatchStop) {
        AlertDialog(
            onDismissRequest = { confirmBatchStop = false },
            containerColor = MidnightSlate,
            title = { Text("Tắt dịch vụ trên ${validSelected.size} Máy B?", color = TextPrimary) },
            text = { Text("Chỉ Máy chính A mới có quyền gửi lệnh tắt từ xa đã xác thực PIN.", color = TextSecondary) },
            confirmButton = {
                Button(
                    onClick = {
                        confirmBatchStop = false
                        onBatchCommand(validSelected, RemoteCommands.STOP_NODE_SERVICE, "")
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CoralOffline, contentColor = DeepOceanBg)
                ) { Text("Xác nhận tắt") }
            },
            dismissButton = {
                TextButton(onClick = { confirmBatchStop = false }) { Text("Hủy", color = TextSecondary) }
            }
        )
    }
}

@Composable
private fun BatchActionTile(
    label: String,
    icon: ImageVector,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(accent.copy(alpha = 0.14f))
            .border(0.8.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(icon, contentDescription = label, tint = accent, modifier = Modifier.size(22.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = TextPrimary, maxLines = 1)
    }
}

@Composable
private fun NetworkHealthTabContent(
    prefs: UserPrefs,
    runtimeStates: Map<Long, DeviceRuntimeState>,
    logs: List<EventLogEntity>,
    availableUpdate: RemoteUpdateInfo?,
    updateCheckState: UpdateCheckResult?,
    autoUpdateStage: AutoUpdateStage?,
    isCheckingUpdate: Boolean,
    onToggleAutoReconnect: (Boolean) -> Unit,
    onSetDefaultPreset: (QualityPreset) -> Unit,
    onSaveUpdateManifestUrl: (String) -> Unit,
    onToggleAutoCheckUpdates: (Boolean) -> Unit,
    onCheckRemoteUpdate: (String?) -> Unit,
    onStartAutoInstall: (RemoteUpdateInfo) -> Unit,
    onPushUpdateToAllNodes: () -> Unit,
    onAddSelfLoopback: () -> Unit,
    onClearLogs: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    var manifestUrlDraft by remember(prefs.updateManifestUrl) { mutableStateOf(prefs.updateManifestUrl) }

    val activeHistory = remember(runtimeStates) {
        runtimeStates.values.firstOrNull { it.rttHistory.isNotEmpty() }?.rttHistory.orEmpty()
    }
    val formatter = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 36.dp)
    ) {
        // Remote Update Center (Cloud Studio / HTTPS version.json sync)
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(RoundedCornerShape(20.dp), alphaFill = 0.30f, highlighted = availableUpdate != null)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = if (availableUpdate != null) AmberReconnect else LiquidCyan, modifier = Modifier.size(20.dp))
                        Text("Tự cập nhật từ xa", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                    }
                    GlassPillBadge(
                        text = "v${BuildConfig.VERSION_NAME} (#${BuildConfig.VERSION_CODE})",
                        accent = if (availableUpdate != null) AmberReconnect else EmeraldOnline
                    )
                }

                Text(
                    "Gắn URL tệp version.json từ bản phát hành (Cloud Studio / GitHub Releases / máy chủ HTTPS). Khi nâng versionCode, cả Máy A và mọi Máy B ở nơi khác đều tự nhận thông báo cập nhật.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary
                )

                OutlinedTextField(
                    value = manifestUrlDraft,
                    onValueChange = { manifestUrlDraft = it },
                    label = { Text("URL version.json cập nhật") },
                    placeholder = { Text("https://.../version.json") },
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = {
                            clipboard.setText(androidx.compose.ui.text.AnnotatedString(RemoteUpdateManager.EXAMPLE_MANIFEST_JSON))
                        }) {
                            Icon(Icons.Rounded.ContentPaste, contentDescription = "Sao chép mẫu JSON", tint = LiquidCyan)
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = LiquidCyan,
                        unfocusedBorderColor = TextMuted.copy(alpha = 0.45f),
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("update_manifest_url_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Tự tải & cài đặt khi có bản mới", style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
                    Switch(
                        checked = prefs.autoCheckUpdates,
                        onCheckedChange = onToggleAutoCheckUpdates,
                        colors = SwitchDefaults.colors(checkedThumbColor = DeepOceanBg, checkedTrackColor = LiquidCyan)
                    )
                }

                // Live Auto-Update Stage Progress Indicator
                when (val stage = autoUpdateStage) {
                    is AutoUpdateStage.Downloading -> {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("Đang tự tải APK: ${stage.percent}%", style = MaterialTheme.typography.labelSmall, color = LiquidCyan)
                            androidx.compose.material3.LinearProgressIndicator(
                                progress = { stage.percent / 100f },
                                color = LiquidCyan,
                                trackColor = Color.White.copy(alpha = 0.14f),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    is AutoUpdateStage.Verifying -> {
                        Text("Đang xác minh mã SHA-256…", style = MaterialTheme.typography.labelSmall, color = LiquidCyan)
                    }
                    is AutoUpdateStage.Installing -> {
                        Text("Đang chạy phiên cài đặt tự động (PackageInstaller)…", style = MaterialTheme.typography.labelSmall, color = EmeraldOnline)
                    }
                    is AutoUpdateStage.NeedsInstallPermission -> {
                        Button(
                            onClick = { AutoUpdateEngine.openInstallUnknownAppsSettings(context) },
                            colors = ButtonDefaults.buttonColors(containerColor = AmberReconnect, contentColor = DeepOceanBg),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().height(48.dp)
                        ) {
                            Text("Cấp quyền cài đặt tự động (1 lần)", fontWeight = FontWeight.Bold)
                        }
                    }
                    is AutoUpdateStage.ReadyToConfirm -> {
                        Text(stage.message, style = MaterialTheme.typography.bodySmall, color = EmeraldOnline)
                    }
                    is AutoUpdateStage.Error -> {
                        Text(stage.reason, style = MaterialTheme.typography.bodySmall, color = CoralOffline)
                    }
                    null -> {}
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            onSaveUpdateManifestUrl(manifestUrlDraft)
                            onCheckRemoteUpdate(manifestUrlDraft)
                        },
                        enabled = !isCheckingUpdate,
                        colors = ButtonDefaults.buttonColors(containerColor = LiquidCyan, contentColor = DeepOceanBg),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("check_remote_update_button")
                    ) {
                        Text(if (isCheckingUpdate) "Đang kiểm tra…" else "Kiểm tra & Tải", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onPushUpdateToAllNodes,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("push_update_to_all_b_button")
                    ) {
                        Text("Ép cập nhật B", color = LiquidCyan)
                    }
                }

                when (val st = updateCheckState) {
                    is UpdateCheckResult.UpdateAvailable -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(AmberReconnect.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
                                .border(0.8.dp, AmberReconnect.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                "Có bản mới v${st.info.latestVersionName} (#${st.info.latestVersionCode})",
                                style = MaterialTheme.typography.titleSmall,
                                color = AmberReconnect
                            )
                            Text(st.info.releaseNotes, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                            Button(
                                onClick = { onStartAutoInstall(st.info) },
                                colors = ButtonDefaults.buttonColors(containerColor = AmberReconnect, contentColor = DeepOceanBg),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("open_update_url_button")
                            ) {
                                Text("Tự tải & Cài đặt ngay", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    is UpdateCheckResult.UpToDate -> {
                        Text("Đang ở bản mới nhất (${st.currentVersionName}).", style = MaterialTheme.typography.bodySmall, color = EmeraldOnline)
                    }
                    is UpdateCheckResult.Failed -> {
                        Text(st.error, style = MaterialTheme.typography.bodySmall, color = AmberReconnect)
                    }
                    else -> {}
                }
            }
        }

        // Real Latency Sparkline
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(RoundedCornerShape(20.dp), alphaFill = 0.28f, highlighted = true)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Biểu đồ độ trễ thực (RTT ms)", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                    GlassPillBadge(
                        text = if (activeHistory.isNotEmpty()) "${activeHistory.last()} ms" else "Chưa có dữ liệu",
                        accent = LiquidCyan
                    )
                }

                if (activeHistory.size < 2) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(100.dp)
                            .background(Color.White.copy(alpha = 0.04f), RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Kết nối Máy B hoặc chạy kiểm tra Loopback để đo RTT thực", style = MaterialTheme.typography.bodySmall, color = TextMuted)
                            OutlinedButton(onClick = onAddSelfLoopback) {
                                Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(16.dp), tint = LiquidCyan)
                                Spacer(Modifier.width(6.dp))
                                Text("Mở Loopback thực", color = LiquidCyan)
                            }
                        }
                    }
                } else {
                    RttSparkline(
                        samples = activeHistory,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(110.dp)
                    )
                }
            }
        }

        // Auto-reconnect & ABR Policy Card
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(RoundedCornerShape(20.dp), alphaFill = 0.26f)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Tự động kết nối lại khi mất mạng", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                        Text(
                            "Backoff thông minh 0.5s → 15s + tự bắt lại ngay khi Wi-Fi/4G hồi phục",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                    }
                    Switch(
                        checked = prefs.autoReconnectEnabled,
                        onCheckedChange = onToggleAutoReconnect,
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = DeepOceanBg,
                            checkedTrackColor = LiquidCyan
                        )
                    )
                }

                Text("Cấu hình mặc định khi thêm Máy B mới", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        QualityPreset.AUTO_ABR,
                        QualityPreset.FHD_PLUS,
                        QualityPreset.FHD,
                        QualityPreset.HD,
                        QualityPreset.SAVER
                    ).forEach { preset ->
                        FilterChip(
                            selected = prefs.defaultQualityPresetId == preset.id,
                            onClick = { onSetDefaultPreset(preset) },
                            label = { Text(preset.labelVi, style = MaterialTheme.typography.labelSmall) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = LiquidCyan.copy(alpha = 0.22f),
                                selectedLabelColor = LiquidCyan,
                                labelColor = TextSecondary
                            )
                        )
                    }
                }
            }
        }

        // Event log header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Nhật ký mạng & lệnh (${logs.size})", style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                if (logs.isNotEmpty()) {
                    TextButton(onClick = onClearLogs) {
                        Text("Xóa nhật ký", color = TextMuted)
                    }
                }
            }
        }

        if (logs.isEmpty()) {
            item {
                Text("Chưa có sự kiện nào được ghi nhận.", color = TextMuted, style = MaterialTheme.typography.bodySmall)
            }
        } else {
            items(logs, key = { it.id }) { log ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlass(RoundedCornerShape(14.dp), alphaFill = 0.24f)
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    val accent = when {
                        log.isWarning -> AmberReconnect
                        log.category == "ABR" -> LiquidCyan
                        log.category == "SEC" -> EmeraldOnline
                        else -> AquaGlow
                    }
                    GlassPillBadge(log.category, accent = accent)
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${log.deviceName} • ${formatter.format(Date(log.timestampMs))}", style = MaterialTheme.typography.labelSmall, color = TextMuted)
                        Text(log.message, style = MaterialTheme.typography.bodySmall, color = TextPrimary)
                    }
                }
            }
        }
    }
}

@Composable
private fun RttSparkline(samples: List<Int>, modifier: Modifier = Modifier) {
    val maxVal = (samples.maxOrNull() ?: 100).coerceAtLeast(20).toFloat()
    val minVal = 0f
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val pad = 12f
        val step = (w - pad * 2) / (samples.size - 1).coerceAtLeast(1)
        val path = Path()
        val fill = Path()
        samples.forEachIndexed { idx, value ->
            val x = pad + idx * step
            val ratio = ((value - minVal) / (maxVal - minVal)).coerceIn(0f, 1f)
            val y = h - pad - ratio * (h - pad * 2)
            if (idx == 0) {
                path.moveTo(x, y)
                fill.moveTo(x, h - pad)
                fill.lineTo(x, y)
            } else {
                path.lineTo(x, y)
                fill.lineTo(x, y)
            }
            if (idx == samples.lastIndex) {
                fill.lineTo(x, h - pad)
                fill.close()
            }
        }
        drawPath(
            path = fill,
            brush = Brush.verticalGradient(
                colors = listOf(LiquidCyan.copy(alpha = 0.35f), Color.Transparent)
            )
        )
        drawPath(
            path = path,
            color = LiquidCyan,
            style = Stroke(width = 4f, cap = StrokeCap.Round)
        )
        // Draw latest point dot
        val lastRatio = ((samples.last() - minVal) / (maxVal - minVal)).coerceIn(0f, 1f)
        val lx = pad + samples.lastIndex * step
        val ly = h - pad - lastRatio * (h - pad * 2)
        drawCircle(color = LiquidCyan.copy(alpha = 0.35f), radius = 14f, center = Offset(lx, ly))
        drawCircle(color = Color.White, radius = 6f, center = Offset(lx, ly))
    }
}
