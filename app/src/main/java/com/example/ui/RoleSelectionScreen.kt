package com.example.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhonelinkLock
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.ui.theme.AmberReconnect
import com.example.ui.theme.AquaGlow
import com.example.ui.theme.DeepOceanBg
import com.example.ui.theme.EmeraldOnline
import com.example.ui.theme.LiquidCyan
import com.example.ui.theme.LiquidGlassBackdrop
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.GlassPillBadge
import com.example.ui.theme.liquidGlass

@Composable
fun RoleSelectionScreen(
    onChooseMasterA: () -> Unit,
    onChooseNodeB: () -> Unit
) {
    var showConfirmLockB by remember { mutableStateOf(false) }

    LiquidGlassBackdrop(intensity = 0.85f) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 28.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                // Brand Header
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    GlassPillBadge(text = "ULTRA-LIGHT P2P", accent = LiquidCyan)
                    GlassPillBadge(text = "24/7 STABLE", accent = EmeraldOnline)
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "HydroLink",
                        style = MaterialTheme.typography.displaySmall,
                        color = TextPrimary
                    )
                    Text(
                        text = "Chọn vai trò thiết bị. Một ứng dụng siêu nhẹ duy nhất cho cả máy điều khiển trung tâm và máy con chạy 24/7.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = TextSecondary
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                // Role A Card (Master Controller)
                RoleOptionCard(
                    title = "Máy chính (A)",
                    subtitle = "Trung tâm điều khiển & quản lý đa thiết bị B",
                    badges = listOf("Kính nước Pro", "Full HD linh hoạt", "Tự nối lại"),
                    icon = Icons.Rounded.Dashboard,
                    accent = LiquidCyan,
                    highlighted = true,
                    highlights = listOf(
                        Icons.Rounded.Speed to "Độ trễ cực thấp TCP_NODELAY & ABR thông minh",
                        Icons.Rounded.Bolt to "Điều khiển hàng loạt cloud phone và máy thật"
                    ),
                    modifier = Modifier.testTag("role_master_a_card"),
                    onClick = onChooseMasterA
                )

                // Role B Card (Locked Minimal Node)
                RoleOptionCard(
                    title = "Máy bị điều khiển (B)",
                    subtitle = "Giao diện tối giản, chạy nền ổn định 24/7",
                    badges = listOf("Khóa an toàn", "Chỉ A tắt được"),
                    icon = Icons.Rounded.PhonelinkLock,
                    accent = EmeraldOnline,
                    highlighted = false,
                    highlights = listOf(
                        Icons.Rounded.Shield to "Tự giữ WakeLock, WifiLock & tự chạy lại sau khởi động",
                        Icons.Rounded.Lock to "Ẩn nút tắt trên B — chỉ Máy A xác thực PIN mới mở khóa"
                    ),
                    modifier = Modifier.testTag("role_node_b_card"),
                    onClick = { showConfirmLockB = true }
                )

                Text(
                    text = "Lưu ý: Để truyền màn hình HD, Máy B sẽ xin quyền ghi màn hình chuẩn của Android. Kết nối trực tiếp qua IP/LAN hoặc VPN không qua máy chủ trung gian.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
    }

    if (showConfirmLockB) {
        AlertDialog(
            onDismissRequest = { showConfirmLockB = false },
            containerColor = DeepOceanBg.copy(alpha = 0.96f),
            titleContentColor = TextPrimary,
            textContentColor = TextSecondary,
            icon = {
                Icon(
                    imageVector = Icons.Rounded.Lock,
                    contentDescription = null,
                    tint = AmberReconnect
                )
            },
            title = {
                Text("Khóa thiết bị ở chế độ Máy B?", style = MaterialTheme.typography.headlineSmall)
            },
            text = {
                Text(
                    "Sau khi kích hoạt, thiết bị này sẽ chuyển sang giao diện Máy B tối giản chạy 24/7 và KHÔNG có nút tự tắt hoặc đổi vai trò. Chỉ Máy chính A (có đúng mã PIN 6 số) mới có quyền tắt hoặc mở khóa lại.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showConfirmLockB = false
                        onChooseNodeB()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = EmeraldOnline,
                        contentColor = DeepOceanBg
                    ),
                    modifier = Modifier.testTag("confirm_lock_node_b_button")
                ) {
                    Text("Kích hoạt Máy B", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmLockB = false }) {
                    Text("Hủy", color = TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun RoleOptionCard(
    title: String,
    subtitle: String,
    badges: List<String>,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accent: androidx.compose.ui.graphics.Color,
    highlighted: Boolean,
    highlights: List<Pair<androidx.compose.ui.graphics.vector.ImageVector, String>>,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .liquidGlass(shape = shape, alphaFill = 0.28f, highlighted = highlighted, borderWidth = 1.dp)
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .liquidGlass(RoundedCornerShape(16.dp), alphaFill = 0.65f, highlighted = highlighted),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = accent,
                    modifier = Modifier.size(28.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = TextSecondary)
            }
        }

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            badges.forEach { badge ->
                GlassPillBadge(text = badge, accent = accent)
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            highlights.forEach { (itemIcon, text) ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = itemIcon,
                        contentDescription = null,
                        tint = AquaGlow,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(text, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                }
            }
        }
    }
}
