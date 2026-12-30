package com.example.core

import java.security.MessageDigest

enum class DeviceRole(val key: String) {
    UNSELECTED("unselected"),
    MASTER_A("master_a"),
    NODE_B("node_b");

    companion object {
        fun fromKey(value: String?): DeviceRole = entries.firstOrNull { it.key == value } ?: UNSELECTED
    }
}

enum class ConnectionState(val labelVi: String) {
    OFFLINE("Ngoại tuyến"),
    CONNECTING("Đang kết nối…"),
    RECONNECTING("Tự kết nối lại…"),
    ONLINE("Trực tuyến"),
    AUTH_FAILED("Sai mã PIN")
}

enum class QualityPreset(
    val id: String,
    val labelVi: String,
    val shortBadge: String,
    val maxLongEdge: Int,
    val targetFps: Int,
    val quality: Int,
    val maxMbps: Float,
    val sharpenHd: Boolean,
    val isAdaptive: Boolean
) {
    AUTO_ABR(
        id = "auto_abr",
        labelVi = "Tự động (ABR)",
        shortBadge = "ABR",
        maxLongEdge = 1920,
        targetFps = 45,
        quality = 86,
        maxMbps = 18f,
        sharpenHd = true,
        isAdaptive = true
    ),
    FHD_PLUS(
        id = "fhd_plus",
        labelVi = "Full HD+ Nâng cao",
        shortBadge = "1080p+",
        maxLongEdge = 2400,
        targetFps = 60,
        quality = 94,
        maxMbps = 25f,
        sharpenHd = true,
        isAdaptive = false
    ),
    FHD(
        id = "fhd",
        labelVi = "Full HD",
        shortBadge = "1080p",
        maxLongEdge = 1920,
        targetFps = 30,
        quality = 88,
        maxMbps = 12f,
        sharpenHd = true,
        isAdaptive = false
    ),
    HD(
        id = "hd",
        labelVi = "HD Ổn định",
        shortBadge = "720p",
        maxLongEdge = 1280,
        targetFps = 30,
        quality = 80,
        maxMbps = 6f,
        sharpenHd = false,
        isAdaptive = false
    ),
    SAVER(
        id = "saver",
        labelVi = "Tiết kiệm mạng",
        shortBadge = "480p",
        maxLongEdge = 854,
        targetFps = 18,
        quality = 62,
        maxMbps = 2.2f,
        sharpenHd = false,
        isAdaptive = false
    ),
    CUSTOM(
        id = "custom",
        labelVi = "Tùy chỉnh",
        shortBadge = "Custom",
        maxLongEdge = 1920,
        targetFps = 30,
        quality = 85,
        maxMbps = 12f,
        sharpenHd = true,
        isAdaptive = false
    );

    companion object {
        fun fromId(id: String?): QualityPreset = entries.firstOrNull { it.id == id } ?: AUTO_ABR
    }
}

data class StreamQualityConfig(
    val preset: QualityPreset = QualityPreset.AUTO_ABR,
    val maxLongEdge: Int = preset.maxLongEdge,
    val targetFps: Int = preset.targetFps,
    val jpegQuality: Int = preset.quality,
    val maxMbps: Float = preset.maxMbps,
    val sharpenHd: Boolean = preset.sharpenHd,
    val adaptiveEnabled: Boolean = preset.isAdaptive
) {
    val resolutionBadge: String
        get() = when {
            maxLongEdge >= 2200 -> "1080p+"
            maxLongEdge >= 1800 -> "1080p"
            maxLongEdge >= 1150 -> "720p"
            else -> "480p"
        }

    companion object {
        fun fromPreset(preset: QualityPreset): StreamQualityConfig = StreamQualityConfig(
            preset = preset,
            maxLongEdge = preset.maxLongEdge,
            targetFps = preset.targetFps,
            jpegQuality = preset.quality,
            maxMbps = preset.maxMbps,
            sharpenHd = preset.sharpenHd,
            adaptiveEnabled = preset.isAdaptive
        )
    }
}

data class DeviceTelemetry(
    val deviceName: String = "",
    val modelName: String = "",
    val androidVersion: String = "",
    val batteryPercent: Int = -1,
    val isCharging: Boolean = false,
    val ramFreeMb: Int = 0,
    val ramTotalMb: Int = 0,
    val storageFreeGb: Float = 0f,
    val wifiRssiDbm: Int = 0,
    val uptimeSeconds: Long = 0L,
    val screenSharingActive: Boolean = false,
    val screenWidth: Int = 0,
    val screenHeight: Int = 0,
    val actualFps: Int = 0,
    val encodedKbps: Int = 0,
    val keepScreenOn: Boolean = true,
    val volumePercent: Int = 50,
    val localIp: String = "0.0.0.0",
    val activeMasters: Int = 0,
    val lastPointerNote: String = "",
    val timestampMs: Long = System.currentTimeMillis()
)

data class DiscoveredNode(
    val name: String,
    val host: String,
    val port: Int,
    val model: String,
    val screenSharingActive: Boolean,
    val lastSeenMs: Long = System.currentTimeMillis()
)

data class PointerEventPacket(
    val action: Int, // 0 = down, 1 = move, 2 = up, 3 = tap
    val normX: Float,
    val normY: Float,
    val timestampMs: Long = System.currentTimeMillis()
)

data class TouchPoint(
    val pointerId: Int,
    val action: Int, // 0 = DOWN, 1 = MOVE, 2 = UP, 3 = CANCEL
    val normX: Float,
    val normY: Float
)

data class MultiTouchFrame(
    val points: List<TouchPoint>,
    val clientTimestampMs: Long = System.currentTimeMillis()
)

object RemoteCommands {
    const val NAV_BACK = "NAV_BACK"
    const val NAV_HOME = "NAV_HOME"
    const val NAV_RECENTS = "NAV_RECENTS"
    const val VOLUME_UP = "VOLUME_UP"
    const val VOLUME_DOWN = "VOLUME_DOWN"
    const val VOLUME_MUTE = "VOLUME_MUTE"
    const val KEEP_AWAKE_ON = "KEEP_AWAKE_ON"
    const val KEEP_AWAKE_OFF = "KEEP_AWAKE_OFF"
    const val CLIPBOARD_SET = "CLIPBOARD_SET"
    const val CLIPBOARD_GET = "CLIPBOARD_GET"
    const val OPEN_URL = "OPEN_URL"
    const val CHECK_UPDATE = "CHECK_UPDATE"
    const val PUSH_UPDATE_URL = "PUSH_UPDATE_URL"
    const val REQUEST_KEYFRAME = "REQUEST_KEYFRAME"
    const val PING_CHECK = "PING_CHECK"
    const val STOP_STREAM = "STOP_STREAM"
    const val STOP_NODE_SERVICE = "STOP_NODE_SERVICE"
    const val UNLOCK_ROLE_TO_SELECT = "UNLOCK_ROLE_TO_SELECT"
}

object ProtocolConstants {
    const val MAGIC: Int = 0x484C4B31 // "HLK1"
    const val DEFAULT_PORT: Int = 48910
    const val DISCOVERY_PORT: Int = 48911
    const val DISCOVERY_PROBE: String = "HYDROLINK_DISCOVER_V1"
    const val DISCOVERY_REPLY_PREFIX: String = "HYDROLINK_NODE_V1"

    const val PKT_AUTH_REQ: Byte = 0x01
    const val PKT_AUTH_OK: Byte = 0x02
    const val PKT_AUTH_ERR: Byte = 0x03
    const val PKT_PING: Byte = 0x04
    const val PKT_PONG: Byte = 0x05
    const val PKT_TELEMETRY: Byte = 0x06
    const val PKT_FRAME: Byte = 0x07
    const val PKT_COMMAND: Byte = 0x08
    const val PKT_CMD_ACK: Byte = 0x09
    const val PKT_POINTER: Byte = 0x0A
    const val PKT_QUALITY_CFG: Byte = 0x0B
    const val PKT_MULTITOUCH: Byte = 0x0C

    const val MAX_PACKET_BYTES: Int = 8 * 1024 * 1024 // 8 MB safety cap
}

object TokenSigner {
    fun hashPin(pin: String, salt: String = "hydrolink_v1"): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest("$salt:${pin.trim()}".toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].code xor b[i].code)
        }
        return diff == 0
    }
}
