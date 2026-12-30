package com.example.core

import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

data class WirePacket(
    val type: Byte,
    val payload: ByteArray
)

/**
 * Zero-reflection, ultra-lightweight binary wire codec over TCP_NODELAY sockets.
 * Frame header: 4-byte MAGIC | 1-byte type | 4-byte payload length | payload bytes.
 */
object BinaryWireCodec {

    fun writePacket(out: DataOutputStream, type: Byte, payload: ByteArray) {
        synchronized(out) {
            out.writeInt(ProtocolConstants.MAGIC)
            out.writeByte(type.toInt())
            out.writeInt(payload.size)
            if (payload.isNotEmpty()) {
                out.write(payload)
            }
            out.flush()
        }
    }

    fun writeJson(out: DataOutputStream, type: Byte, json: JSONObject) {
        writePacket(out, type, json.toString().toByteArray(Charsets.UTF_8))
    }

    fun readPacket(input: DataInputStream): WirePacket {
        val magic = input.readInt()
        if (magic != ProtocolConstants.MAGIC) {
            throw IOException("Invalid frame magic: 0x${magic.toString(16)}")
        }
        val type = input.readByte()
        val length = input.readInt()
        if (length < 0 || length > ProtocolConstants.MAX_PACKET_BYTES) {
            throw IOException("Invalid payload length: $length")
        }
        val payload = ByteArray(length)
        if (length > 0) {
            input.readFully(payload)
        }
        return WirePacket(type, payload)
    }

    fun telemetryToJson(t: DeviceTelemetry): JSONObject = JSONObject().apply {
        put("deviceName", t.deviceName)
        put("modelName", t.modelName)
        put("androidVersion", t.androidVersion)
        put("batteryPercent", t.batteryPercent)
        put("isCharging", t.isCharging)
        put("ramFreeMb", t.ramFreeMb)
        put("ramTotalMb", t.ramTotalMb)
        put("storageFreeGb", t.storageFreeGb.toDouble())
        put("wifiRssiDbm", t.wifiRssiDbm)
        put("uptimeSeconds", t.uptimeSeconds)
        put("screenSharingActive", t.screenSharingActive)
        put("screenWidth", t.screenWidth)
        put("screenHeight", t.screenHeight)
        put("actualFps", t.actualFps)
        put("encodedKbps", t.encodedKbps)
        put("keepScreenOn", t.keepScreenOn)
        put("volumePercent", t.volumePercent)
        put("localIp", t.localIp)
        put("activeMasters", t.activeMasters)
        put("lastPointerNote", t.lastPointerNote)
        put("timestampMs", t.timestampMs)
    }

    fun telemetryFromJson(j: JSONObject): DeviceTelemetry = DeviceTelemetry(
        deviceName = j.optString("deviceName", ""),
        modelName = j.optString("modelName", ""),
        androidVersion = j.optString("androidVersion", ""),
        batteryPercent = j.optInt("batteryPercent", -1),
        isCharging = j.optBoolean("isCharging", false),
        ramFreeMb = j.optInt("ramFreeMb", 0),
        ramTotalMb = j.optInt("ramTotalMb", 0),
        storageFreeGb = j.optDouble("storageFreeGb", 0.0).toFloat(),
        wifiRssiDbm = j.optInt("wifiRssiDbm", 0),
        uptimeSeconds = j.optLong("uptimeSeconds", 0L),
        screenSharingActive = j.optBoolean("screenSharingActive", false),
        screenWidth = j.optInt("screenWidth", 0),
        screenHeight = j.optInt("screenHeight", 0),
        actualFps = j.optInt("actualFps", 0),
        encodedKbps = j.optInt("encodedKbps", 0),
        keepScreenOn = j.optBoolean("keepScreenOn", true),
        volumePercent = j.optInt("volumePercent", 50),
        localIp = j.optString("localIp", "0.0.0.0"),
        activeMasters = j.optInt("activeMasters", 0),
        lastPointerNote = j.optString("lastPointerNote", ""),
        timestampMs = j.optLong("timestampMs", System.currentTimeMillis())
    )

    fun qualityToJson(c: StreamQualityConfig): JSONObject = JSONObject().apply {
        put("preset", c.preset.id)
        put("maxLongEdge", c.maxLongEdge)
        put("targetFps", c.targetFps)
        put("jpegQuality", c.jpegQuality)
        put("maxMbps", c.maxMbps.toDouble())
        put("sharpenHd", c.sharpenHd)
        put("adaptiveEnabled", c.adaptiveEnabled)
    }

    fun qualityFromJson(j: JSONObject): StreamQualityConfig = StreamQualityConfig(
        preset = QualityPreset.fromId(j.optString("preset")),
        maxLongEdge = j.optInt("maxLongEdge", 1920).coerceIn(480, 2560),
        targetFps = j.optInt("targetFps", 30).coerceIn(10, 60),
        jpegQuality = j.optInt("jpegQuality", 85).coerceIn(40, 96),
        maxMbps = j.optDouble("maxMbps", 12.0).toFloat().coerceIn(0.5f, 30f),
        sharpenHd = j.optBoolean("sharpenHd", true),
        adaptiveEnabled = j.optBoolean("adaptiveEnabled", false)
    )
}
