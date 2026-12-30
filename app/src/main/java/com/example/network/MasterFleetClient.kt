package com.example.network

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.example.core.AdaptiveBitrateEngine
import com.example.core.BinaryWireCodec
import com.example.core.CloudRelayConfig
import com.example.core.ConnectionState
import com.example.core.DeviceTelemetry
import com.example.core.DiscoveredNode
import com.example.core.MqttRelayClient
import com.example.core.MultiTouchFrame
import com.example.core.NetworkUtils
import com.example.core.PointerEventPacket
import com.example.core.ProtocolConstants
import com.example.core.QualityPreset
import com.example.core.SessionCrypto
import com.example.core.StreamQualityConfig
import com.example.core.TokenSigner
import com.example.core.WirePacket
import com.example.data.DeviceEntity
import com.example.data.DeviceRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

data class DeviceRuntimeState(
    val deviceId: Long,
    val connectionState: ConnectionState = ConnectionState.OFFLINE,
    val rttMs: Int = 0,
    val rttHistory: List<Int> = emptyList(),
    val reconnectAttempt: Int = 0,
    val nextRetryInSec: Int = 0,
    val actualFps: Int = 0,
    val throughputKbps: Int = 0,
    val frameWidth: Int = 0,
    val frameHeight: Int = 0,
    val latestFrame: ImageBitmap? = null,
    val telemetry: DeviceTelemetry = DeviceTelemetry(),
    val activeQuality: StreamQualityConfig = StreamQualityConfig(),
    val lastAckMessage: String = "",
    val lastError: String = "",
    val lastClipboardFromNode: String = "",
    val encrypted: Boolean = false,
    val transportLabel: String = "LAN TCP"
)

/**
 * Dual-mode zero-delay multi-device Master A fleet engine:
 * 1) Cloud Relay TLS (MQTT 3.1.1 over TLS port 8883, pure JDK SSLSocket):
 *    - Works across 4G/5G, CGNAT, Cloud Phones, Wi-Fi firewalls with ZERO IP/port config.
 *    - End-to-end AES-256-GCM encrypted using (PIN, clientNonce, serverNonce).
 *    - Automatic failover across EMQX TLS → HiveMQ TLS → Mosquitto TLS.
 * 2) Direct LAN TCP (TCP_NODELAY + IPTOS_LOWDELAY):
 *    - Ultra-fast local Wi-Fi/VPN direct stream when paired by IP:Port.
 * Both modes share a single ordered FIFO TX Channel and decoupled single-slot frame decoder.
 */
class MasterFleetClient(
    private val context: Context,
    private val repository: DeviceRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _states = MutableStateFlow<Map<Long, DeviceRuntimeState>>(emptyMap())
    val states: StateFlow<Map<Long, DeviceRuntimeState>> = _states.asStateFlow()

    private val _discovered = MutableStateFlow<List<DiscoveredNode>>(emptyList())
    val discovered: StateFlow<List<DiscoveredNode>> = _discovered.asStateFlow()

    private val _isScanningLan = MutableStateFlow(false)
    val isScanningLan: StateFlow<Boolean> = _isScanningLan.asStateFlow()

    private val sessionJobs = ConcurrentHashMap<Long, Job>()
    private val activeHandles = ConcurrentHashMap<Long, SessionHandle>()
    private val abrEngines = ConcurrentHashMap<Long, AdaptiveBitrateEngine>()
    private val deviceMap = ConcurrentHashMap<Long, DeviceEntity>()
    @Volatile private var globalAutoReconnect = true
    private var unregisterNetwork: (() -> Unit)? = null

    private class OutboundPacket(val type: Byte, val payload: ByteArray)

    private class SessionHandle(
        val transport: Closeable,
        val txQueue: Channel<OutboundPacket>
    ) {
        fun enqueue(type: Byte, payload: ByteArray): Boolean {
            return txQueue.trySend(OutboundPacket(type, payload)).isSuccess
        }
    }

    init {
        unregisterNetwork = NetworkUtils.registerNetworkCallback(
            context = context,
            onAvailable = {
                scope.launch {
                    repository.log("Hệ thống", "NET", "Mạng đã phục hồi — kích hoạt kết nối lại tức thì")
                    reconnectAllDisconnected()
                }
            },
            onLost = {
                scope.launch {
                    repository.log("Hệ thống", "NET", "Mất kết nối mạng — đang chờ tự động nối lại", isWarning = true)
                }
            }
        )
    }

    fun setGlobalAutoReconnect(enabled: Boolean) {
        globalAutoReconnect = enabled
    }

    fun syncDevices(devices: List<DeviceEntity>) {
        val currentIds = devices.map { it.id }.toSet()
        val toRemove = deviceMap.keys.filter { it !in currentIds }
        toRemove.forEach { id ->
            disconnectDevice(id)
            deviceMap.remove(id)
            abrEngines.remove(id)
            _states.update { it - id }
        }

        for (device in devices) {
            val prev = deviceMap[device.id]
            deviceMap[device.id] = device
            if (_states.value[device.id] == null) {
                val preset = QualityPreset.fromId(device.qualityPresetId)
                _states.update {
                    it + (device.id to DeviceRuntimeState(
                        deviceId = device.id,
                        activeQuality = StreamQualityConfig.fromPreset(preset),
                        transportLabel = if (CloudRelayConfig.isCloudHost(device.host)) "Cloud TLS" else "LAN TCP"
                    ))
                }
            }
            val endpointChanged = prev != null &&
                (prev.host != device.host || prev.port != device.port || prev.pin != device.pin)
            if (endpointChanged) {
                disconnectDevice(device.id)
            }
            if (sessionJobs[device.id]?.isActive != true) {
                startSessionLoop(device)
            }
        }
    }

    fun forceReconnect(deviceId: Long) {
        val device = deviceMap[deviceId] ?: return
        disconnectDevice(deviceId)
        startSessionLoop(device)
    }

    fun reconnectAllDisconnected() {
        for ((id, device) in deviceMap) {
            val st = _states.value[id]?.connectionState
            if (st != ConnectionState.ONLINE && st != ConnectionState.CONNECTING) {
                disconnectDevice(id)
                startSessionLoop(device)
            }
        }
    }

    fun disconnectDevice(deviceId: Long) {
        sessionJobs.remove(deviceId)?.cancel()
        activeHandles.remove(deviceId)?.let { handle ->
            handle.txQueue.close()
            try { handle.transport.close() } catch (_: Exception) {}
        }
    }

    private fun formatSocketError(e: Exception, isCloud: Boolean): String = when (e) {
        is UnknownHostException -> if (isCloud) "Không phân giải được máy chủ Cloud Relay" else "Không tìm thấy địa chỉ IP/Host"
        is ConnectException -> if (isCloud) "Không nối được Cloud Relay (kiểm tra 4G/Wi-Fi)" else "Từ chối kết nối (Máy B chưa mở hoặc sai cổng)"
        is SocketTimeoutException -> if (isCloud) "Máy B chưa phản hồi trên Cloud Relay" else "Hết thời gian phản hồi (kiểm tra Wi-Fi/Firewall)"
        is SecurityException -> "Lỗi bảo mật AES-256: ${e.message ?: "Sai gói mã hóa"}"
        else -> e.message?.takeIf { it.isNotBlank() } ?: if (isCloud) "Mất kết nối Cloud Relay" else "Mất kết nối TCP"
    }

    private fun startSessionLoop(device: DeviceEntity) {
        val job = scope.launch {
            val preset = QualityPreset.fromId(device.qualityPresetId)
            val abr = abrEngines.getOrPut(device.id) {
                AdaptiveBitrateEngine(StreamQualityConfig.fromPreset(preset))
            }

            var attempt = 0
            var brokerIdx = 0
            while (isActive) {
                val latestDevice = deviceMap[device.id] ?: break
                val isCloud = CloudRelayConfig.isCloudHost(latestDevice.host)
                updateDeviceState(device.id) {
                    it.copy(
                        connectionState = if (attempt == 0) ConnectionState.CONNECTING else ConnectionState.RECONNECTING,
                        reconnectAttempt = attempt,
                        nextRetryInSec = 0,
                        transportLabel = if (isCloud) "Cloud TLS" else "LAN TCP"
                    )
                }

                val shouldStopAfterAuthFail = if (isCloud) {
                    runCloudRelaySession(latestDevice, abr, brokerIdx++) { attempt = 0 }
                } else {
                    runDirectTcpSession(latestDevice, abr) { attempt = 0 }
                }

                if (shouldStopAfterAuthFail) break
                if (!globalAutoReconnect || !latestDevice.autoReconnect) {
                    updateDeviceState(device.id) { it.copy(connectionState = ConnectionState.OFFLINE) }
                    break
                }

                attempt++
                val delayMs = if (isCloud && attempt <= CloudRelayConfig.DEFAULT_BROKERS.size) {
                    1400L // fast failover across backup Cloud TLS brokers
                } else {
                    NetworkUtils.computeBackoffDelayMs(attempt)
                }
                var remainingSec = ((delayMs + 999L) / 1000L).toInt()
                while (remainingSec > 0 && isActive) {
                    updateDeviceState(device.id) {
                        it.copy(
                            connectionState = ConnectionState.RECONNECTING,
                            reconnectAttempt = attempt,
                            nextRetryInSec = remainingSec
                        )
                    }
                    delay(1000L)
                    remainingSec--
                }
            }
        }
        sessionJobs[device.id] = job
    }

    private suspend fun runCloudRelaySession(
        device: DeviceEntity,
        abr: AdaptiveBitrateEngine,
        brokerIdx: Int,
        onConnected: () -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        val roomCode = CloudRelayConfig.extractRoomCode(device.host)
        if (roomCode.length < 4 || device.pin.length != 6) {
            updateDeviceState(device.id) {
                it.copy(connectionState = ConnectionState.AUTH_FAILED, lastError = "Mã Cloud hoặc PIN 6 số không hợp lệ")
            }
            return@withContext true
        }

        val broker = CloudRelayConfig.DEFAULT_BROKERS[brokerIdx % CloudRelayConfig.DEFAULT_BROKERS.size]
        val topicOut = CloudRelayConfig.topicA2B(roomCode, device.pin)
        val topicIn = CloudRelayConfig.topicB2A(roomCode, device.pin)

        var relay: MqttRelayClient? = null
        var pingJob: Job? = null
        var mqttKeepAliveJob: Job? = null
        var writerJob: Job? = null
        var decodeJob: Job? = null
        var txQueue: Channel<OutboundPacket>? = null
        var frameQueue: Channel<ByteArray>? = null
        var shouldStopAfterAuthFail = false

        try {
            val client = MqttRelayClient(
                host = broker.host,
                port = broker.port,
                clientId = MqttRelayClient.generateClientId("hlka"),
                useTls = true,
                keepAliveSec = 20
            )
            relay = client
            client.connect(subscribeTopic = topicIn, connectTimeoutMs = 5500, readTimeoutMs = 7000)

            // Send fresh unencrypted AUTH_REQ carrying ephemeral clientNonce
            val clientNonce = SessionCrypto.generateNonceHex()
            val authJson = JSONObject().apply {
                put("pinHash", TokenSigner.hashPin(device.pin))
                put("masterName", Build.MODEL.take(18))
                put("clientNonce", clientNonce)
            }
            client.publishWire(
                topicOut,
                ProtocolConstants.PKT_AUTH_REQ,
                authJson.toString().toByteArray(Charsets.UTF_8),
                crypto = null
            )

            // Wait up to 7s for Node B's PKT_AUTH_OK / PKT_AUTH_ERR
            val authDeadline = System.currentTimeMillis() + 7000L
            var reply: WirePacket? = null
            while (isActive && client.isConnected && System.currentTimeMillis() < authDeadline) {
                val msg = client.readNextMessage() ?: break
                val raw = msg.payload
                if (raw.size < 5) continue
                val t = raw[0]
                if (t == ProtocolConstants.PKT_AUTH_OK || t == ProtocolConstants.PKT_AUTH_ERR) {
                    reply = try {
                        CloudRelayConfig.unwrapWirePacket(raw, crypto = null)
                    } catch (_: Exception) {
                        continue
                    }
                    break
                }
            }

            if (reply == null) {
                throw SocketTimeoutException("Máy B chưa phản hồi trên ${broker.label}")
            }
            if (reply.type == ProtocolConstants.PKT_AUTH_ERR) {
                val reason = JSONObject(String(reply.payload, Charsets.UTF_8)).optString("reason", "Sai mã PIN")
                updateDeviceState(device.id) {
                    it.copy(connectionState = ConnectionState.AUTH_FAILED, lastError = reason)
                }
                repository.log(device.name, "SEC", reason, isWarning = true)
                shouldStopAfterAuthFail = true
                return@withContext true
            }

            val okJson = JSONObject(String(reply.payload, Charsets.UTF_8))
            val serverNonce = okJson.optString("serverNonce", "")
            val crypto = if (serverNonce.length >= 16) {
                val key = SessionCrypto.deriveSessionKey(device.pin, clientNonce, serverNonce)
                SessionCrypto(key, isServer = false)
            } else {
                throw SecurityException("Máy B không trả về serverNonce hợp lệ")
            }

            client.setReadTimeout(26_000)

            val outbound = Channel<OutboundPacket>(capacity = 128, onBufferOverflow = BufferOverflow.DROP_OLDEST)
            txQueue = outbound
            val handle = SessionHandle(client, outbound)
            activeHandles[device.id] = handle
            onConnected()

            // Auto-tailor quality on Cloud Relay so JPEG frames stay well under 240 KB broker cap
            val initialCfg = abr.current().let { cur ->
                if (cur.maxLongEdge > 1080 || cur.jpegQuality > 68) {
                    cur.copy(maxLongEdge = 960, targetFps = 18, jpegQuality = 60, maxMbps = 1.8f, sharpenHd = false, adaptiveEnabled = true)
                } else {
                    cur
                }
            }
            abr.reset(initialCfg)

            updateDeviceState(device.id) {
                it.copy(
                    connectionState = ConnectionState.ONLINE,
                    reconnectAttempt = 0,
                    nextRetryInSec = 0,
                    lastError = "",
                    encrypted = true,
                    activeQuality = initialCfg,
                    transportLabel = "Cloud TLS • ${broker.label}"
                )
            }
            repository.touchLastSeen(device.id, System.currentTimeMillis())
            repository.log(device.name, "CLOUD", "Kết nối Cloud TLS AES-256 (${broker.label} • #$roomCode)")

            // Single ordered writer coroutine (strict AES-GCM sequence ordering)
            writerJob = launch(Dispatchers.IO) {
                for (pkt in outbound) {
                    try {
                        client.publishWire(topicOut, pkt.type, pkt.payload, crypto)
                    } catch (_: Exception) {
                        try { client.close() } catch (_: Exception) {}
                        break
                    }
                }
            }

            // MQTT keep-alive PINGREQ every 11s
            mqttKeepAliveJob = launch(Dispatchers.IO) {
                while (isActive && client.isConnected) {
                    delay(11_000L)
                    try {
                        client.ping()
                    } catch (_: Exception) {
                        try { client.close() } catch (_: Exception) {}
                        break
                    }
                }
            }

            val latestFrameCh = Channel<ByteArray>(capacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
            frameQueue = latestFrameCh
            val droppedFrames = AtomicInteger(0)
            decodeJob = launchFrameDecoder(device.id, latestFrameCh, droppedFrames)

            handle.enqueue(
                ProtocolConstants.PKT_QUALITY_CFG,
                BinaryWireCodec.qualityToJson(initialCfg).toString().toByteArray(Charsets.UTF_8)
            )

            var pendingPingSentAt = 0L
            pingJob = launch {
                while (isActive && client.isConnected) {
                    val now = System.currentTimeMillis()
                    pendingPingSentAt = now
                    val tsBytes = ByteBuffer.allocate(8).putLong(now).array()
                    if (!handle.enqueue(ProtocolConstants.PKT_PING, tsBytes)) break
                    delay(2500L)
                }
            }

            while (isActive && client.isConnected) {
                val msg = client.readNextMessage() ?: break
                val packet = try {
                    CloudRelayConfig.unwrapWirePacket(msg.payload, crypto)
                } catch (_: Exception) {
                    continue
                }
                handleIncomingPacket(device, packet, abr, handle, latestFrameCh, droppedFrames, pendingPingSentAt)
            }
        } catch (e: Exception) {
            if (!shouldStopAfterAuthFail) {
                val reason = formatSocketError(e, isCloud = true)
                updateDeviceState(device.id) {
                    it.copy(
                        connectionState = if (globalAutoReconnect && device.autoReconnect)
                            ConnectionState.RECONNECTING else ConnectionState.OFFLINE,
                        lastError = reason,
                        encrypted = false
                    )
                }
            }
        } finally {
            pingJob?.cancel()
            mqttKeepAliveJob?.cancel()
            txQueue?.close()
            writerJob?.cancel()
            frameQueue?.close()
            decodeJob?.cancel()
            activeHandles.remove(device.id)
            try { relay?.close() } catch (_: Exception) {}
        }

        shouldStopAfterAuthFail
    }

    private suspend fun runDirectTcpSession(
        device: DeviceEntity,
        abr: AdaptiveBitrateEngine,
        onConnected: () -> Unit
    ): Boolean = withContext(Dispatchers.IO) {
        var shouldStopAfterAuthFail = false
        var socket: Socket? = null
        var pingJob: Job? = null
        var writerJob: Job? = null
        var decodeJob: Job? = null
        var txQueue: Channel<OutboundPacket>? = null
        var frameQueue: Channel<ByteArray>? = null

        try {
            socket = Socket()
            socket.connect(InetSocketAddress(device.host.trim(), device.port), 4500)
            socket.tcpNoDelay = true
            socket.keepAlive = true
            socket.soTimeout = 18_000
            try {
                socket.trafficClass = 0x10 // IPTOS_LOWDELAY
                socket.sendBufferSize = 128 * 1024
                socket.receiveBufferSize = 256 * 1024
            } catch (_: Exception) {
            }

            val input = DataInputStream(BufferedInputStream(socket.getInputStream(), 32 * 1024))
            val out = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), 16 * 1024))

            // Authenticate with SHA-256 PIN token + ephemeral clientNonce for AES-256-GCM
            val clientNonce = SessionCrypto.generateNonceHex()
            val authJson = JSONObject().apply {
                put("pinHash", TokenSigner.hashPin(device.pin))
                put("masterName", Build.MODEL.take(18))
                put("clientNonce", clientNonce)
            }
            BinaryWireCodec.writeJson(out, ProtocolConstants.PKT_AUTH_REQ, authJson)

            val reply = BinaryWireCodec.readPacket(input)
            if (reply.type == ProtocolConstants.PKT_AUTH_ERR) {
                val reason = JSONObject(String(reply.payload, Charsets.UTF_8)).optString("reason", "Sai mã PIN")
                updateDeviceState(device.id) {
                    it.copy(connectionState = ConnectionState.AUTH_FAILED, lastError = reason)
                }
                repository.log(device.name, "SEC", reason, isWarning = true)
                shouldStopAfterAuthFail = true
                return@withContext true
            }

            if (reply.type != ProtocolConstants.PKT_AUTH_OK) {
                throw IllegalStateException("Phản hồi xác thực không hợp lệ")
            }

            val okJson = JSONObject(String(reply.payload, Charsets.UTF_8))
            val serverNonce = okJson.optString("serverNonce", "")
            val crypto = if (serverNonce.length >= 16) {
                val key = SessionCrypto.deriveSessionKey(device.pin, clientNonce, serverNonce)
                SessionCrypto(key, isServer = false)
            } else null

            val outbound = Channel<OutboundPacket>(capacity = 128, onBufferOverflow = BufferOverflow.DROP_OLDEST)
            txQueue = outbound

            val handle = SessionHandle(socket, outbound)
            activeHandles[device.id] = handle
            onConnected()

            updateDeviceState(device.id) {
                it.copy(
                    connectionState = ConnectionState.ONLINE,
                    reconnectAttempt = 0,
                    nextRetryInSec = 0,
                    lastError = "",
                    encrypted = crypto != null,
                    transportLabel = "LAN TCP"
                )
            }
            repository.touchLastSeen(device.id, System.currentTimeMillis())
            repository.log(
                device.name,
                "SEC",
                if (crypto != null) "Kết nối LAN AES-256-GCM (${device.host}:${device.port})"
                else "Đã kết nối trực tiếp (${device.host}:${device.port})"
            )

            writerJob = launch(Dispatchers.IO) {
                for (pkt in outbound) {
                    try {
                        BinaryWireCodec.writePacket(out, pkt.type, pkt.payload, crypto)
                    } catch (_: Exception) {
                        try { socket.close() } catch (_: Exception) {}
                        break
                    }
                }
            }

            val latestFrameCh = Channel<ByteArray>(capacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
            frameQueue = latestFrameCh
            val droppedFrames = AtomicInteger(0)
            decodeJob = launchFrameDecoder(device.id, latestFrameCh, droppedFrames)

            handle.enqueue(
                ProtocolConstants.PKT_QUALITY_CFG,
                BinaryWireCodec.qualityToJson(abr.current()).toString().toByteArray(Charsets.UTF_8)
            )

            var pendingPingSentAt = 0L
            pingJob = launch {
                while (isActive && !socket.isClosed) {
                    val now = System.currentTimeMillis()
                    pendingPingSentAt = now
                    val tsBytes = ByteBuffer.allocate(8).putLong(now).array()
                    if (!handle.enqueue(ProtocolConstants.PKT_PING, tsBytes)) break
                    delay(1500L)
                }
            }

            while (isActive && !socket.isClosed) {
                val packet = BinaryWireCodec.readPacket(input, crypto)
                handleIncomingPacket(device, packet, abr, handle, latestFrameCh, droppedFrames, pendingPingSentAt)
            }
        } catch (e: Exception) {
            if (!shouldStopAfterAuthFail) {
                val reason = formatSocketError(e, isCloud = false)
                updateDeviceState(device.id) {
                    it.copy(
                        connectionState = if (globalAutoReconnect && device.autoReconnect)
                            ConnectionState.RECONNECTING else ConnectionState.OFFLINE,
                        lastError = reason,
                        encrypted = false
                    )
                }
            }
        } finally {
            pingJob?.cancel()
            txQueue?.close()
            writerJob?.cancel()
            frameQueue?.close()
            decodeJob?.cancel()
            activeHandles.remove(device.id)
            try { socket?.close() } catch (_: Exception) {}
        }

        shouldStopAfterAuthFail
    }

    private fun CoroutineScope.launchFrameDecoder(
        deviceId: Long,
        latestFrameCh: Channel<ByteArray>,
        droppedFrames: AtomicInteger
    ): Job = launch(Dispatchers.Default) {
        var frameCountWindow = 0
        var bytesWindow = 0L
        var windowStart = System.currentTimeMillis()
        val opts = BitmapFactory.Options().apply {
            inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
        }
        for (rawFrame in latestFrameCh) {
            if (rawFrame.size <= 16) continue
            val bb = ByteBuffer.wrap(rawFrame)
            val w = bb.int
            val h = bb.int
            bb.long // timestamp
            val jpegOffset = 16
            val jpegLen = rawFrame.size - jpegOffset
            val bmp = try {
                BitmapFactory.decodeByteArray(rawFrame, jpegOffset, jpegLen, opts)
            } catch (_: Exception) {
                null
            }
            if (bmp != null) {
                val img = bmp.asImageBitmap()
                frameCountWindow++
                bytesWindow += jpegLen
                val now = System.currentTimeMillis()
                val elapsed = now - windowStart
                if (elapsed >= 1000L) {
                    val fps = ((frameCountWindow * 1000L) / elapsed).toInt()
                    val kbps = ((bytesWindow * 8L) / elapsed).toInt()
                    frameCountWindow = 0
                    bytesWindow = 0L
                    windowStart = now
                    updateDeviceState(deviceId) {
                        it.copy(
                            latestFrame = img,
                            frameWidth = w,
                            frameHeight = h,
                            actualFps = fps,
                            throughputKbps = kbps
                        )
                    }
                } else {
                    updateDeviceState(deviceId) {
                        it.copy(latestFrame = img, frameWidth = w, frameHeight = h)
                    }
                }
            } else {
                droppedFrames.incrementAndGet()
            }
        }
    }

    private suspend fun handleIncomingPacket(
        device: DeviceEntity,
        packet: WirePacket,
        abr: AdaptiveBitrateEngine,
        handle: SessionHandle,
        latestFrameCh: Channel<ByteArray>,
        droppedFrames: AtomicInteger,
        pendingPingSentAt: Long
    ) {
        when (packet.type) {
            ProtocolConstants.PKT_PONG -> {
                val sentAt = if (packet.payload.size == 8) {
                    ByteBuffer.wrap(packet.payload).long
                } else pendingPingSentAt
                val rtt = (System.currentTimeMillis() - sentAt).toInt().coerceIn(1, 5000)
                val st = _states.value[device.id]
                val updatedHist = ((st?.rttHistory.orEmpty()) + rtt).takeLast(24)
                updateDeviceState(device.id) {
                    it.copy(rttMs = rtt, rttHistory = updatedHist)
                }
                val kbps = st?.throughputKbps ?: 0
                val adapted = abr.onMetric(rtt, kbps, droppedFrames.getAndSet(0))
                if (adapted != null) {
                    val effective = if (CloudRelayConfig.isCloudHost(device.host)) {
                        adapted.copy(
                            maxLongEdge = adapted.maxLongEdge.coerceAtMost(1024),
                            jpegQuality = adapted.jpegQuality.coerceAtMost(66),
                            sharpenHd = false
                        )
                    } else adapted
                    updateDeviceState(device.id) { it.copy(activeQuality = effective) }
                    handle.enqueue(
                        ProtocolConstants.PKT_QUALITY_CFG,
                        BinaryWireCodec.qualityToJson(effective).toString().toByteArray(Charsets.UTF_8)
                    )
                    repository.log(
                        device.name,
                        "ABR",
                        "Tự điều chỉnh → ${effective.resolutionBadge} • ${effective.targetFps} FPS • Q${effective.jpegQuality} (Ping ${rtt}ms)"
                    )
                }
            }

            ProtocolConstants.PKT_TELEMETRY -> {
                val json = JSONObject(String(packet.payload, Charsets.UTF_8))
                val t = BinaryWireCodec.telemetryFromJson(json)
                updateDeviceState(device.id) { it.copy(telemetry = t) }
            }

            ProtocolConstants.PKT_FRAME -> {
                latestFrameCh.trySend(packet.payload)
            }

            ProtocolConstants.PKT_CMD_ACK -> {
                val j = JSONObject(String(packet.payload, Charsets.UTF_8))
                val msg = j.optString("message", "OK")
                val ok = j.optBoolean("ok", true)
                val clip = j.optString("clipboardText", "")
                updateDeviceState(device.id) {
                    it.copy(
                        lastAckMessage = msg,
                        lastClipboardFromNode = if (clip.isNotEmpty()) clip else it.lastClipboardFromNode
                    )
                }
                repository.log(device.name, "CMD", msg, isWarning = !ok)
            }
        }
    }

    fun sendQualityConfig(deviceId: Long, config: StreamQualityConfig) {
        abrEngines[deviceId]?.reset(config)
        updateDeviceState(deviceId) { it.copy(activeQuality = config) }
        val handle = activeHandles[deviceId] ?: return
        val bytes = BinaryWireCodec.qualityToJson(config).toString().toByteArray(Charsets.UTF_8)
        handle.enqueue(ProtocolConstants.PKT_QUALITY_CFG, bytes)
        scope.launch {
            deviceMap[deviceId]?.let {
                repository.updatePreset(deviceId, config.preset.id)
                repository.log(it.name, "ABR", "Áp dụng ${config.resolutionBadge} • ${config.targetFps} FPS • Q${config.jpegQuality}")
            }
        }
    }

    fun sendPointer(deviceId: Long, event: PointerEventPacket) {
        val handle = activeHandles[deviceId] ?: return
        val j = JSONObject().apply {
            put("action", event.action)
            put("x", event.normX.toDouble())
            put("y", event.normY.toDouble())
        }
        handle.enqueue(ProtocolConstants.PKT_POINTER, j.toString().toByteArray(Charsets.UTF_8))
    }

    /**
     * Lock-free, zero-coroutine-spawn, strictly ordered binary 10-finger multi-touch sender.
     * Enqueues directly into the session's FIFO TX channel in < 1 microsecond.
     */
    fun sendMultiTouch(deviceId: Long, frame: MultiTouchFrame) {
        val handle = activeHandles[deviceId] ?: return
        val raw = BinaryWireCodec.encodeMultiTouch(frame)
        handle.enqueue(ProtocolConstants.PKT_MULTITOUCH, raw)
    }

    fun sendCommand(deviceId: Long, cmd: String, arg: String = "") {
        val device = deviceMap[deviceId] ?: return
        val handle = activeHandles[deviceId]
        if (handle == null) {
            scope.launch {
                repository.log(device.name, "CMD", "Không gửi được $cmd: thiết bị đang ngoại tuyến", isWarning = true)
            }
            return
        }
        val j = JSONObject().apply {
            put("cmd", cmd)
            put("arg", arg)
            put("pinHash", TokenSigner.hashPin(device.pin))
        }
        val ok = handle.enqueue(ProtocolConstants.PKT_COMMAND, j.toString().toByteArray(Charsets.UTF_8))
        if (!ok) {
            scope.launch {
                repository.log(device.name, "CMD", "Hàng đợi gửi đang bận, vui lòng thử lại", isWarning = true)
            }
        }
    }

    fun sendBatchCommand(deviceIds: Collection<Long>, cmd: String, arg: String = ""): Int {
        var sent = 0
        for (id in deviceIds) {
            if (activeHandles.containsKey(id)) {
                sendCommand(id, cmd, arg)
                sent++
            }
        }
        return sent
    }

    fun sendBatchQuality(deviceIds: Collection<Long>, config: StreamQualityConfig): Int {
        var sent = 0
        for (id in deviceIds) {
            sendQualityConfig(id, config)
            if (activeHandles.containsKey(id)) sent++
        }
        return sent
    }

    fun scanLan() {
        if (_isScanningLan.value) return
        scope.launch {
            _isScanningLan.value = true
            val found = linkedMapOf<String, DiscoveredNode>()
            var ds: DatagramSocket? = null
            try {
                ds = DatagramSocket().apply {
                    broadcast = true
                    soTimeout = 450
                }
                val probe = ProtocolConstants.DISCOVERY_PROBE.toByteArray(Charsets.UTF_8)
                val targets = listOf(
                    "255.255.255.255",
                    NetworkUtils.getBroadcastAddress()
                ).distinct()

                for (target in targets) {
                    try {
                        val addr = InetAddress.getByName(target)
                        ds.send(DatagramPacket(probe, probe.size, addr, ProtocolConstants.DISCOVERY_PORT))
                    } catch (_: Exception) {
                    }
                }

                val deadline = System.currentTimeMillis() + 1800L
                val buf = ByteArray(1024)
                while (System.currentTimeMillis() < deadline) {
                    try {
                        val pkt = DatagramPacket(buf, buf.size)
                        ds.receive(pkt)
                        val str = String(pkt.data, 0, pkt.length, Charsets.UTF_8)
                        val j = JSONObject(str)
                        if (j.optString("prefix") == ProtocolConstants.DISCOVERY_REPLY_PREFIX) {
                            val host = j.optString("host").ifBlank { pkt.address?.hostAddress.orEmpty() }
                            val port = j.optInt("port", ProtocolConstants.DEFAULT_PORT)
                            val key = "$host:$port"
                            found[key] = DiscoveredNode(
                                name = j.optString("name", "Thiết bị B"),
                                host = host,
                                port = port,
                                model = j.optString("model", "Android"),
                                screenSharingActive = j.optBoolean("sharing", false)
                            )
                            _discovered.value = found.values.toList()
                        }
                    } catch (_: SocketTimeoutException) {
                    }
                }
            } catch (_: Exception) {
            } finally {
                ds?.close()
                _discovered.value = found.values.toList()
                _isScanningLan.value = false
            }
        }
    }

    private fun updateDeviceState(deviceId: Long, transform: (DeviceRuntimeState) -> DeviceRuntimeState) {
        _states.update { map ->
            val current = map[deviceId] ?: DeviceRuntimeState(deviceId = deviceId)
            map + (deviceId to transform(current))
        }
    }

    suspend fun clear() = withContext(Dispatchers.IO) {
        unregisterNetwork?.invoke()
        sessionJobs.values.forEach { it.cancel() }
        sessionJobs.clear()
        activeHandles.values.forEach {
            it.txQueue.close()
            try { it.transport.close() } catch (_: Exception) {}
        }
        activeHandles.clear()
    }
}
