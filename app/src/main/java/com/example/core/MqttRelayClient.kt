package com.example.core

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.security.SecureRandom
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class RelayBrokerEndpoint(
    val host: String,
    val port: Int = 8883,
    val label: String
)

object CloudRelayConfig {
    const val HOST_PREFIX = "cloud:"
    const val MAX_RELAY_FRAME_BYTES = 240_000

    val DEFAULT_BROKERS = listOf(
        RelayBrokerEndpoint("broker.emqx.io", 8883, "EMQX TLS"),
        RelayBrokerEndpoint("broker.hivemq.com", 8883, "HiveMQ TLS"),
        RelayBrokerEndpoint("test.mosquitto.org", 8883, "Mosquitto TLS")
    )

    fun isCloudHost(host: String): Boolean =
        host.trim().startsWith(HOST_PREFIX, ignoreCase = true)

    fun extractRoomCode(host: String): String =
        host.trim().let { h ->
            if (h.startsWith(HOST_PREFIX, ignoreCase = true)) h.substring(HOST_PREFIX.length) else h
        }.filter { it.isDigit() }.take(12)

    fun makeCloudHost(roomCode: String): String =
        "$HOST_PREFIX${roomCode.filter { it.isDigit() }.take(12)}"

    fun formatPairCode(roomCode: String, pin: String): String =
        "CLOUD:${roomCode.filter { it.isDigit() }}@${pin.filter { it.isDigit() }}"

    fun displayAddress(host: String, port: Int): String =
        if (isCloudHost(host)) "Cloud • ${extractRoomCode(host)}" else "$host:$port"

    fun deriveTopicHash(roomCode: String, pin: String): String {
        val cleanRoom = roomCode.filter { it.isDigit() }
        val cleanPin = pin.filter { it.isDigit() }
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = digest.digest("hydrolink-cloud-v3:$cleanRoom:$cleanPin".toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }.take(24)
    }

    fun topicA2B(roomCode: String, pin: String): String =
        "hlk3/${deriveTopicHash(roomCode, pin)}/a2b"

    fun topicB2A(roomCode: String, pin: String): String =
        "hlk3/${deriveTopicHash(roomCode, pin)}/b2a"

    fun wrapWirePacket(type: Byte, payload: ByteArray, crypto: SessionCrypto? = null): ByteArray {
        val wirePayload = if (crypto != null && payload.isNotEmpty()) crypto.encrypt(payload) else payload
        val out = ByteArray(5 + wirePayload.size)
        out[0] = type
        val len = wirePayload.size
        out[1] = (len ushr 24).toByte()
        out[2] = (len ushr 16).toByte()
        out[3] = (len ushr 8).toByte()
        out[4] = len.toByte()
        if (wirePayload.isNotEmpty()) {
            System.arraycopy(wirePayload, 0, out, 5, wirePayload.size)
        }
        return out
    }

    fun unwrapWirePacket(raw: ByteArray, crypto: SessionCrypto? = null): WirePacket {
        if (raw.size < 5) throw IOException("Gói Cloud Relay bị ngắn (${raw.size}B)")
        val type = raw[0]
        val len = ((raw[1].toInt() and 0xFF) shl 24) or
            ((raw[2].toInt() and 0xFF) shl 16) or
            ((raw[3].toInt() and 0xFF) shl 8) or
            (raw[4].toInt() and 0xFF)
        if (len < 0 || len > raw.size - 5) {
            throw IOException("Độ dài gói Cloud Relay không hợp lệ: $len")
        }
        val payload = if (len > 0) raw.copyOfRange(5, 5 + len) else ByteArray(0)
        val plain = if (crypto != null && payload.isNotEmpty()) crypto.decrypt(payload) else payload
        return WirePacket(type, plain)
    }
}

data class MqttMessage(val topic: String, val payload: ByteArray)

/**
 * Zero-dependency, pure-JDK MQTT 3.1.1 over TLS (port 8883) relay client.
 * - Outbound-only: punches cleanly through 4G/5G, CGNAT, Cloud Phones, Wi-Fi firewalls.
 * - No port forwarding, no public IP, no root, no Shizuku, no login required.
 * - QoS 0 fire-and-forget + TCP_NODELAY + IPTOS_LOWDELAY for minimal latency.
 * - Supports plain Socket mode for fast local unit testing.
 */
class MqttRelayClient(
    private val host: String,
    private val port: Int,
    private val clientId: String = generateClientId(),
    private val useTls: Boolean = true,
    private val keepAliveSec: Int = 20
) : Closeable {
    private var socket: java.net.Socket? = null
    private var input: DataInputStream? = null
    private var output: DataOutputStream? = null
    private val txLock = Any()
    @Volatile var isConnected: Boolean = false
        private set

    fun connect(subscribeTopic: String? = null, connectTimeoutMs: Int = 5500, readTimeoutMs: Int = 22_000) {
        val rawSocket: java.net.Socket = if (useTls) {
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val ssl = factory.createSocket() as SSLSocket
            ssl.connect(InetSocketAddress(host, port), connectTimeoutMs)
            try {
                ssl.sslParameters = SSLParameters().apply {
                    serverNames = listOf(SNIHostName(host))
                }
            } catch (_: Exception) {
            }
            ssl.soTimeout = readTimeoutMs
            ssl.tcpNoDelay = true
            ssl.keepAlive = true
            try { ssl.trafficClass = 0x10 } catch (_: Exception) {}
            ssl.startHandshake()
            ssl
        } else {
            java.net.Socket().apply {
                connect(InetSocketAddress(host, port), connectTimeoutMs)
                soTimeout = readTimeoutMs
                tcpNoDelay = true
                keepAlive = true
            }
        }

        socket = rawSocket
        val inStream = DataInputStream(BufferedInputStream(rawSocket.getInputStream(), 32 * 1024))
        val outStream = DataOutputStream(BufferedOutputStream(rawSocket.getOutputStream(), 16 * 1024))
        connectWithStreams(inStream, outStream, subscribeTopic)
    }

    internal fun connectWithStreams(
        inStream: DataInputStream,
        outStream: DataOutputStream,
        subscribeTopic: String? = null
    ) {
        input = inStream
        output = outStream

        // MQTT 3.1.1 CONNECT
        val body = ByteArrayOutputStream(64)
        writeMqttString(body, "MQTT")
        body.write(0x04) // Protocol level 4 (MQTT 3.1.1)
        body.write(0x02) // Clean Session
        body.write((keepAliveSec ushr 8) and 0xFF)
        body.write(keepAliveSec and 0xFF)
        writeMqttString(body, clientId)

        sendPacket(0x10, body.toByteArray())

        // Expect CONNACK (0x20)
        val (hdr, connAck) = readRawPacket(inStream)
        if ((hdr and 0xF0) != 0x20 || connAck.size < 2 || connAck[1].toInt() != 0) {
            val code = if (connAck.size >= 2) connAck[1].toInt() else -1
            throw IOException("Cloud Relay từ chối kết nối (CONNACK=$code)")
        }

        isConnected = true

        if (!subscribeTopic.isNullOrBlank()) {
            subscribe(subscribeTopic, waitForSubAck = true)
        }
    }

    fun setReadTimeout(readTimeoutMs: Int) {
        try {
            socket?.soTimeout = readTimeoutMs
        } catch (_: Exception) {
        }
    }

    fun subscribe(topic: String, packetId: Int = 1, waitForSubAck: Boolean = false) {
        val body = ByteArrayOutputStream(topic.length + 10)
        body.write((packetId ushr 8) and 0xFF)
        body.write(packetId and 0xFF)
        writeMqttString(body, topic)
        body.write(0x00) // QoS 0
        sendPacket(0x82, body.toByteArray())
        if (waitForSubAck) {
            val inStream = input ?: return
            val prevTimeout = try { socket?.soTimeout ?: 22_000 } catch (_: Exception) { 22_000 }
            setReadTimeout(5000)
            try {
                repeat(4) {
                    val (hdr, subAck) = readRawPacket(inStream)
                    if ((hdr and 0xF0) == 0x90) {
                        if (subAck.size >= 3 && (subAck[2].toInt() and 0xFF) == 0x80) {
                            throw IOException("Cloud Relay từ chối đăng ký kênh")
                        }
                        return
                    }
                }
            } finally {
                setReadTimeout(prevTimeout)
            }
        }
    }

    fun publish(topic: String, payload: ByteArray) {
        val topicBytes = topic.toByteArray(Charsets.UTF_8)
        val remaining = 2 + topicBytes.size + payload.size
        val out = output ?: throw IOException("Relay chưa kết nối")
        synchronized(txLock) {
            out.writeByte(0x30) // PUBLISH QoS 0
            writeRemainingLength(out, remaining)
            out.writeShort(topicBytes.size)
            out.write(topicBytes)
            if (payload.isNotEmpty()) {
                out.write(payload)
            }
            out.flush()
        }
    }

    /**
     * Atomically encrypts (if crypto != null) and publishes a HydroLink WirePacket inside txLock
     * so AES-256-GCM sequence numbers always leave in strictly ascending order!
     */
    fun publishWire(topic: String, type: Byte, payload: ByteArray, crypto: SessionCrypto? = null) {
        val out = output ?: throw IOException("Relay chưa kết nối")
        val topicBytes = topic.toByteArray(Charsets.UTF_8)
        synchronized(txLock) {
            val wire = CloudRelayConfig.wrapWirePacket(type, payload, crypto)
            val remaining = 2 + topicBytes.size + wire.size
            out.writeByte(0x30) // PUBLISH QoS 0
            writeRemainingLength(out, remaining)
            out.writeShort(topicBytes.size)
            out.write(topicBytes)
            out.write(wire)
            out.flush()
        }
    }

    fun ping() {
        val out = output ?: return
        synchronized(txLock) {
            out.writeByte(0xC0)
            out.writeByte(0x00)
            out.flush()
        }
    }

    /**
     * Reads next incoming PUBLISH message. Transparently ignores SUBACK/PINGRESP control frames.
     */
    fun readNextMessage(): MqttMessage? {
        val inStream = input ?: throw IOException("Relay chưa kết nối")
        while (isConnected) {
            val (hdr, body) = readRawPacket(inStream)
            when (hdr and 0xF0) {
                0x30 -> { // PUBLISH
                    if (body.size < 2) continue
                    val topicLen = ((body[0].toInt() and 0xFF) shl 8) or (body[1].toInt() and 0xFF)
                    var pos = 2 + topicLen
                    if (pos > body.size) continue
                    val topic = String(body, 2, topicLen, Charsets.UTF_8)
                    val qos = (hdr ushr 1) and 0x03
                    if (qos > 0) {
                        if (pos + 2 > body.size) continue
                        pos += 2 // skip packet identifier
                    }
                    val payload = body.copyOfRange(pos, body.size)
                    return MqttMessage(topic, payload)
                }
                0xD0, 0x90 -> {
                    // PINGRESP / SUBACK — ignore and keep waiting
                    continue
                }
                else -> continue
            }
        }
        return null
    }

    private fun sendPacket(header: Int, body: ByteArray) {
        val out = output ?: throw IOException("Relay chưa kết nối")
        synchronized(txLock) {
            out.writeByte(header)
            writeRemainingLength(out, body.size)
            if (body.isNotEmpty()) out.write(body)
            out.flush()
        }
    }

    private fun readRawPacket(inStream: DataInputStream): Pair<Int, ByteArray> {
        val hdr = inStream.readUnsignedByte()
        val remLen = readRemainingLength(inStream)
        if (remLen < 0 || remLen > MAX_MQTT_PACKET_BYTES) {
            throw IOException("Kích thước gói MQTT không hợp lệ: $remLen")
        }
        val body = ByteArray(remLen)
        if (remLen > 0) {
            inStream.readFully(body)
        }
        return hdr to body
    }

    override fun close() {
        isConnected = false
        try {
            output?.let { out ->
                synchronized(txLock) {
                    out.writeByte(0xE0)
                    out.writeByte(0x00)
                    out.flush()
                }
            }
        } catch (_: Exception) {
        }
        try { socket?.close() } catch (_: Exception) {}
        socket = null
    }

    companion object {
        private const val MAX_MQTT_PACKET_BYTES = 1024 * 1024 // 1 MB safety cap
        private val rng = SecureRandom()

        fun generateClientId(prefix: String = "hlk"): String {
            val bytes = ByteArray(6)
            rng.nextBytes(bytes)
            return "${prefix}_${bytes.joinToString("") { "%02x".format(it) }}"
        }

        private fun writeMqttString(out: ByteArrayOutputStream, s: String) {
            val b = s.toByteArray(Charsets.UTF_8)
            out.write((b.size ushr 8) and 0xFF)
            out.write(b.size and 0xFF)
            out.write(b)
        }

        private fun writeRemainingLength(out: DataOutputStream, length: Int) {
            var x = length
            do {
                var encodedByte = x % 128
                x /= 128
                if (x > 0) {
                    encodedByte = encodedByte or 0x80
                }
                out.writeByte(encodedByte)
            } while (x > 0)
        }

        private fun readRemainingLength(inStream: DataInputStream): Int {
            var multiplier = 1
            var value = 0
            var encodedByte: Int
            var loops = 0
            do {
                encodedByte = inStream.readUnsignedByte()
                value += (encodedByte and 127) * multiplier
                multiplier *= 128
                loops++
                if (loops > 4) throw IOException("Remaining length quá lớn")
            } while ((encodedByte and 128) != 0)
            return value
        }
    }
}
