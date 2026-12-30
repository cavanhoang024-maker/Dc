package com.example.ui.master

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLink
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.core.CloudRelayConfig
import com.example.core.DiscoveredNode
import com.example.core.ProtocolConstants
import com.example.ui.theme.DeepOceanBg
import com.example.ui.theme.EmeraldOnline
import com.example.ui.theme.GlassPillBadge
import com.example.ui.theme.LiquidCyan
import com.example.ui.theme.MidnightSlate
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.liquidGlass

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddDeviceSheet(
    discoveredNodes: List<DiscoveredNode>,
    isScanning: Boolean,
    onDismiss: () -> Unit,
    onScanLan: () -> Unit,
    onAddDevice: (name: String, host: String, port: Int, pin: String, groupTag: String) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current

    var useCloudRelay by remember { mutableStateOf(true) }
    var name by remember { mutableStateOf("") }
    var cloudRoomCode by remember { mutableStateOf("") }
    var host by remember { mutableStateOf("") }
    var port by remember { mutableStateOf(ProtocolConstants.DEFAULT_PORT.toString()) }
    var pin by remember { mutableStateOf("") }
    var groupTag by remember { mutableStateOf("Cloud Phone") }

    val groups = listOf("Cloud Phone", "Máy thật", "Farm A", "Khác")

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MidnightSlate,
        contentColor = TextPrimary,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Thêm thiết bị B", style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
                    Text(
                        if (useCloudRelay) "Kết nối Cloud TLS xuyên 4G/5G/Cloud Phone"
                        else "Kết nối IP:Port trực tiếp cùng Wi-Fi/LAN",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
                OutlinedButton(
                    onClick = {
                        val raw = clipboard.getText()?.text?.trim().orEmpty()
                        // Support both CLOUD:482910@739154 and ip:port@pin formats
                        val atSplit = raw.split("@")
                        if (atSplit.size == 2) {
                            val left = atSplit[0].trim()
                            val rightPin = atSplit[1].filter { it.isDigit() }.take(6)
                            if (CloudRelayConfig.isCloudHost(left)) {
                                useCloudRelay = true
                                cloudRoomCode = CloudRelayConfig.extractRoomCode(left)
                                pin = rightPin
                            } else {
                                useCloudRelay = false
                                val hp = left.split(":")
                                if (hp.isNotEmpty()) host = hp[0].trim()
                                if (hp.size >= 2) port = hp[1].filter { it.isDigit() }
                                pin = rightPin
                            }
                        } else if (CloudRelayConfig.isCloudHost(raw)) {
                            useCloudRelay = true
                            cloudRoomCode = CloudRelayConfig.extractRoomCode(raw)
                        } else if (raw.isNotBlank()) {
                            if (raw.all { it.isDigit() } && raw.length in 4..10) {
                                useCloudRelay = true
                                cloudRoomCode = raw
                            } else {
                                useCloudRelay = false
                                host = raw
                            }
                        }
                    },
                    modifier = Modifier.testTag("paste_pair_code_button")
                ) {
                    Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Dán mã")
                }
            }

            // Dual Transport Mode Chips (Default: Cloud Relay TLS)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = useCloudRelay,
                    onClick = { useCloudRelay = true },
                    leadingIcon = { Icon(Icons.Rounded.CloudDone, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Cloud Relay (4G / Cloud)", style = MaterialTheme.typography.labelSmall) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = EmeraldOnline.copy(alpha = 0.22f),
                        selectedLabelColor = EmeraldOnline,
                        selectedLeadingIconColor = EmeraldOnline,
                        labelColor = TextSecondary
                    ),
                    modifier = Modifier.testTag("mode_cloud_relay_chip")
                )
                FilterChip(
                    selected = !useCloudRelay,
                    onClick = { useCloudRelay = false },
                    leadingIcon = { Icon(Icons.Rounded.Wifi, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("LAN trực tiếp", style = MaterialTheme.typography.labelSmall) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = LiquidCyan.copy(alpha = 0.22f),
                        selectedLabelColor = LiquidCyan,
                        selectedLeadingIconColor = LiquidCyan,
                        labelColor = TextSecondary
                    ),
                    modifier = Modifier.testTag("mode_lan_tcp_chip")
                )
            }

            val fieldColors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = LiquidCyan,
                unfocusedBorderColor = TextMuted.copy(alpha = 0.45f),
                focusedLabelColor = LiquidCyan,
                unfocusedLabelColor = TextSecondary,
                focusedTextColor = TextPrimary,
                unfocusedTextColor = TextPrimary,
                cursorColor = LiquidCyan
            )

            if (useCloudRelay) {
                // Cloud Relay TLS info block
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlass(RoundedCornerShape(18.dp), alphaFill = 0.42f, highlighted = true)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        "Không cần IP • Không cần mở cổng • Chạy tốt qua 4G/5G & Cloud Phone",
                        style = MaterialTheme.typography.labelMedium,
                        color = EmeraldOnline,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "Mở HydroLink trên Máy B → Sao chép mã CLOUD:XXXXXX@YYYYYY rồi bấm \"Dán mã\", hoặc nhập 6 số Mã Cloud và 6 số PIN bên dưới. Toàn bộ phiên được mã hóa AES-256-GCM đầu-cuối.",
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Tên gợi nhớ (ví dụ: Cloud #01)") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("device_name_input")
                )

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = cloudRoomCode,
                        onValueChange = { cloudRoomCode = it.filter { c -> c.isDigit() }.take(8) },
                        label = { Text("Mã Máy B (6 số)") },
                        placeholder = { Text("482910") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = fieldColors,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("device_cloud_code_input")
                    )
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { pin = it.filter { c -> c.isDigit() }.take(6) },
                        label = { Text("Mã PIN (6 số)") },
                        placeholder = { Text("739154") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = fieldColors,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("device_pin_input")
                    )
                }
            } else {
                // LAN Auto-Discovery Block
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlass(RoundedCornerShape(18.dp), alphaFill = 0.45f)
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Rounded.Radar, contentDescription = null, tint = LiquidCyan, modifier = Modifier.size(20.dp))
                            Text("Quét tự động mạng LAN / VPN", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                        }
                        OutlinedButton(
                            onClick = onScanLan,
                            enabled = !isScanning,
                            modifier = Modifier.testTag("sheet_scan_lan_button")
                        ) {
                            if (isScanning) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = LiquidCyan)
                                Spacer(Modifier.width(6.dp))
                                Text("Đang quét")
                            } else {
                                Text("Quét LAN")
                            }
                        }
                    }

                    if (discoveredNodes.isEmpty()) {
                        Text(
                            if (isScanning) "Đang phát tín hiệu UDP tìm Máy B trên cổng 48911…"
                            else "Nhấn \"Quét LAN\" để tìm các máy đang mở chế độ Máy B cùng mạng.",
                            style = MaterialTheme.typography.bodySmall,
                            color = TextMuted
                        )
                    } else {
                        discoveredNodes.forEach { node ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .liquidGlass(RoundedCornerShape(14.dp), alphaFill = 0.55f, highlighted = true)
                                    .clickable {
                                        name = node.name
                                        host = node.host
                                        port = node.port.toString()
                                    }
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(Icons.Rounded.Devices, contentDescription = null, tint = EmeraldOnline, modifier = Modifier.size(20.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(node.name, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
                                    Text("${node.host}:${node.port} • ${node.model}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                                }
                                GlassPillBadge("Chọn", accent = LiquidCyan)
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Tên gợi nhớ (ví dụ: Wi-Fi #01)") },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("device_name_input")
                )

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = host,
                        onValueChange = { host = it },
                        label = { Text("Địa chỉ IP / Host") },
                        placeholder = { Text("192.168.1.50") },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier
                            .weight(1.6f)
                            .testTag("device_host_input")
                    )
                    OutlinedTextField(
                        value = port,
                        onValueChange = { port = it.filter { c -> c.isDigit() }.take(5) },
                        label = { Text("Cổng") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        colors = fieldColors,
                        modifier = Modifier
                            .weight(0.9f)
                            .testTag("device_port_input")
                    )
                }

                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it.filter { c -> c.isDigit() }.take(6) },
                    label = { Text("Mã PIN ghép nối (6 chữ số trên Máy B)") },
                    placeholder = { Text("123456") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = fieldColors,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("device_pin_input")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                groups.forEach { tag ->
                    FilterChip(
                        selected = groupTag == tag,
                        onClick = { groupTag = tag },
                        label = { Text(tag, style = MaterialTheme.typography.labelSmall) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = LiquidCyan.copy(alpha = 0.22f),
                            selectedLabelColor = LiquidCyan,
                            labelColor = TextSecondary
                        )
                    )
                }
            }

            val canSubmit = if (useCloudRelay) {
                cloudRoomCode.length in 4..12 && pin.length == 6
            } else {
                host.isNotBlank() && pin.length == 6
            }
            Button(
                onClick = {
                    val targetHost = if (useCloudRelay) {
                        CloudRelayConfig.makeCloudHost(cloudRoomCode)
                    } else {
                        host.trim()
                    }
                    val targetPort = if (useCloudRelay) 8883 else (port.toIntOrNull() ?: ProtocolConstants.DEFAULT_PORT)
                    onAddDevice(name, targetHost, targetPort, pin, groupTag)
                    onDismiss()
                },
                enabled = canSubmit,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (useCloudRelay) EmeraldOnline else LiquidCyan,
                    contentColor = DeepOceanBg
                ),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("save_device_button")
            ) {
                Icon(Icons.Rounded.AddLink, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    if (useCloudRelay) "Kết nối Cloud TLS ngay" else "Lưu & Kết nối LAN ngay",
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(Modifier.height(10.dp))
        }
    }
}
