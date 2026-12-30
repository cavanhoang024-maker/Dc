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

    fun writePacket(
        out: DataOutputStream,
        type: Byte,
        payload: ByteArray,
        crypto: SessionCrypto? = null
    ) {
        synchronized(out) {
            val wirePayload = if (crypto != null && payload.isNotEmpty()) crypto.encrypt(payload) else payload
            out.writeInt(ProtocolConstants.MAGIC)
            out.writeByte(type.toInt())
            out.writeInt(wirePayload.size)
            if (wirePayload.isNotEmpty()) {
                out.write(wirePayload)
            }
            out.flush()
        }
    }

    fun writeJson(
        out: DataOutputStream,
        type: Byte,
        json: JSONObject,
        crypto: SessionCrypto? = null
    ) {
        writePacket(out, type, json.toString().toByteArray(Charsets.UTF_8), crypto)
    }

    fun readPacket(input: DataInputStream, crypto: SessionCrypto? = null): WirePacket {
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
        val plain = if (crypto != null && payload.isNotEmpty()) crypto.decrypt(payload) else payload
        return WirePacket(type, plain)
    }

    /**
     * Zero-reflection ultra-compact binary multi-touch payload:
     * [1B count] [8B timestamp] [count * (1B pointerId, 1B action, 4B float x, 4B float y)]
     */
    fun encodeMultiTouch(frame: MultiTouchFrame): ByteArray {
        val count = frame.points.size.coerceIn(0, 10)
        val bb = java.nio.ByteBuffer.allocate(9 + count * 10)
        bb.put(count.toByte())
        bb.putLong(frame.clientTimestampMs)
        for (i in 0 until count) {
            val pt = frame.points[i]
            bb.put(pt.pointerId.coerceIn(0, 127).toByte())
            bb.put(pt.action.coerceIn(0, 3).toByte())
            bb.putFloat(pt.normX.coerceIn(0f, 1f))
            bb.putFloat(pt.normY.coerceIn(0f, 1f))
        }
        return bb.array()
    }

    fun decodeMultiTouch(payload: ByteArray): MultiTouchFrame? {
        if (payload.size < 9) return null
        val bb = java.nio.ByteBuffer.wrap(payload)
        val count = (bb.get().toInt() and 0xFF).coerceAtMost(10)
        val ts = bb.long
        if (payload.size < 9 + count * 10) return null
        val list = ArrayList<TouchPoint>(count)
        repeat(count) {
            val id = bb.get().toInt() and 0xFF
            val action = bb.get().toInt() and 0xFF
            val x = bb.float.coerceIn(0f, 1f)
            val y = bb.float.coerceIn(0f, 1f)
            list.add(TouchPoint(id, action, x, y))
        }
        return MultiTouchFrame(list, ts)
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
