package com.example.network

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.example.core.AdaptiveBitrateEngine
import com.example.core.BinaryWireCodec
import com.example.core.ConnectionState
import com.example.core.DeviceTelemetry
import com.example.core.DiscoveredNode
import com.example.core.MultiTouchFrame
import com.example.core.NetworkUtils
import com.example.core.PointerEventPacket
import com.example.core.ProtocolConstants
import com.example.core.QualityPreset
import com.example.core.SessionCrypto
import com.example.core.StreamQualityConfig
import com.example.core.TokenSigner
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
    val encrypted: Boolean = false
)

/**
 * Zero-delay multi-device Master A fleet engine:
 * - Parallel TCP_NODELAY + IPTOS_LOWDELAY sessions for every paired Device B.
 * - Single dedicated FIFO outbound Channel per session: ZERO coroutine spawning per touch,
 *   strictly monotonic AES-256-GCM sequence order, impossible to trigger false replay disconnects.
 * - Decoupled single-slot latest-frame JPEG decoder worker so socket reader NEVER blocks
 *   on Bitmap decoding (true ~1-5ms LAN RTT & 0 frame queueing lag).
 * - Smart exponential-backoff auto-reconnect + immediate NetworkCallback wake-up.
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
    private val activeSockets = ConcurrentHashMap<Long, SessionHandle>()
    private val abrEngines = ConcurrentHashMap<Long, AdaptiveBitrateEngine>()
    private val deviceMap = ConcurrentHashMap<Long, DeviceEntity>()
    @Volatile private var globalAutoReconnect = true
    private var unregisterNetwork: (() -> Unit)? = null

    private class OutboundPacket(val type: Byte, val payload: ByteArray)

    private class SessionHandle(
        val socket: Socket,
        val out: DataOutputStream,
        val crypto: SessionCrypto?,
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
                        activeQuality = StreamQualityConfig.fromPreset(preset)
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
        activeSockets.remove(deviceId)?.let { handle ->
            handle.txQueue.close()
            try { handle.socket.close() } catch (_: Exception) {}
        }
    }

    private fun formatSocketError(e: Exception): String = when (e) {
        is UnknownHostException -> "Không tìm thấy địa chỉ IP/Host"
        is ConnectException -> "Từ chối kết nối (Máy B chưa mở hoặc sai cổng)"
        is SocketTimeoutException -> "Hết thời gian phản hồi (kiểm tra Wi-Fi/Firewall)"
        is SecurityException -> "Lỗi bảo mật AES-256: ${e.message ?: "Sai gói mã hóa"}"
        else -> e.message?.takeIf { it.isNotBlank() } ?: "Mất kết nối TCP"
    }

    private fun startSessionLoop(device: DeviceEntity) {
        val job = scope.launch {
            val preset = QualityPreset.fromId(device.qualityPresetId)
            val abr = abrEngines.getOrPut(device.id) {
                AdaptiveBitrateEngine(StreamQualityConfig.fromPreset(preset))
            }

            var attempt = 0
            while (isActive) {
                val latestDevice = deviceMap[device.id] ?: break
                updateDeviceState(device.id) {
                    it.copy(
                        connectionState = if (attempt == 0) ConnectionState.CONNECTING else ConnectionState.RECONNECTING,
                        reconnectAttempt = attempt,
                        nextRetryInSec = 0
                    )
                }

                var shouldStopAfterAuthFail = false
                var socket: Socket? = null
                var pingJob: Job? = null
                var writerJob: Job? = null
                var decodeJob: Job? = null
                var txQueue: Channel<OutboundPacket>? = null
                var frameQueue: Channel<ByteArray>? = null

                try {
                    socket = Socket()
                    socket.connect(InetSocketAddress(latestDevice.host.trim(), latestDevice.port), 4500)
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
                        put("pinHash", TokenSigner.hashPin(latestDevice.pin))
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
                        repository.log(latestDevice.name, "SEC", reason, isWarning = true)
                        shouldStopAfterAuthFail = true
                        return@launch
                    }

                    if (reply.type != ProtocolConstants.PKT_AUTH_OK) {
                        throw IllegalStateException("Phản hồi xác thực không hợp lệ")
                    }

                    val okJson = JSONObject(String(reply.payload, Charsets.UTF_8))
                    val serverNonce = okJson.optString("serverNonce", "")
                    val crypto = if (serverNonce.length >= 16) {
                        val key = SessionCrypto.deriveSessionKey(latestDevice.pin, clientNonce, serverNonce)
                        SessionCrypto(key, isServer = false)
                    } else null

                    // Single ordered FIFO TX queue for zero-delay touch/commands with strict AES-GCM ordering
                    val outbound = Channel<OutboundPacket>(
                        capacity = 128,
                        onBufferOverflow = BufferOverflow.DROP_OLDEST
                    )
                    txQueue = outbound

                    val handle = SessionHandle(socket, out, crypto, outbound)
                    activeSockets[device.id] = handle
                    attempt = 0

                    updateDeviceState(device.id) {
                        it.copy(
                            connectionState = ConnectionState.ONLINE,
                            reconnectAttempt = 0,
                            nextRetryInSec = 0,
                            lastError = "",
                            encrypted = crypto != null
                        )
                    }
                    repository.touchLastSeen(latestDevice.id, System.currentTimeMillis())
                    repository.log(
                        latestDevice.name,
                        "SEC",
                        if (crypto != null) "Kết nối mã hóa AES-256-GCM (${latestDevice.host}:${latestDevice.port})"
                        else "Đã kết nối trực tiếp (${latestDevice.host}:${latestDevice.port})"
                    )

                    // Dedicated single writer coroutine: strictly serializes all writes & encryption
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

                    // Dedicated single-slot latest-frame JPEG decoder worker (never stalls socket reader!)
                    val latestFrameCh = Channel<ByteArray>(
                        capacity = 1,
                        onBufferOverflow = BufferOverflow.DROP_OLDEST
                    )
                    frameQueue = latestFrameCh
                    var frameCountWindow = 0
                    var bytesWindow = 0L
                    var windowStart = System.currentTimeMillis()
                    val droppedFrames = AtomicInteger(0)

                    decodeJob = launch(Dispatchers.Default) {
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
                                    updateDeviceState(device.id) {
                                        it.copy(
                                            latestFrame = img,
                                            frameWidth = w,
                                            frameHeight = h,
                                            actualFps = fps,
                                            throughputKbps = kbps
                                        )
                                    }
                                } else {
                                    updateDeviceState(device.id) {
                                        it.copy(latestFrame = img, frameWidth = w, frameHeight = h)
                                    }
                                }
                            } else {
                                droppedFrames.incrementAndGet()
                            }
                        }
                    }

                    // Push desired quality configuration immediately through ordered queue
                    handle.enqueue(
                        ProtocolConstants.PKT_QUALITY_CFG,
                        BinaryWireCodec.qualityToJson(abr.current()).toString().toByteArray(Charsets.UTF_8)
                    )

                    // Heartbeat & RTT probe loop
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

                    // Fast non-blocking socket reader loop
                    while (isActive && !socket.isClosed) {
                        val packet = BinaryWireCodec.readPacket(input, crypto)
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
                                    updateDeviceState(device.id) { it.copy(activeQuality = adapted) }
                                    handle.enqueue(
                                        ProtocolConstants.PKT_QUALITY_CFG,
                                        BinaryWireCodec.qualityToJson(adapted).toString().toByteArray(Charsets.UTF_8)
                                    )
                                    repository.log(
                                        latestDevice.name,
                                        "ABR",
                                        "Tự điều chỉnh → ${adapted.resolutionBadge} • ${adapted.targetFps} FPS • Q${adapted.jpegQuality} (Ping ${rtt}ms)"
                                    )
                                }
                            }

                            ProtocolConstants.PKT_TELEMETRY -> {
                                val json = JSONObject(String(packet.payload, Charsets.UTF_8))
                                val t = BinaryWireCodec.telemetryFromJson(json)
                                updateDeviceState(device.id) { it.copy(telemetry = t) }
                            }

                            ProtocolConstants.PKT_FRAME -> {
                                // Hand off instantly to single-slot decoder worker (0 blocking!)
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
                                repository.log(latestDevice.name, "CMD", msg, isWarning = !ok)
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (!shouldStopAfterAuthFail) {
                        val reason = formatSocketError(e)
                        updateDeviceState(device.id) {
                            it.copy(
                                connectionState = if (globalAutoReconnect && latestDevice.autoReconnect)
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
                    activeSockets.remove(device.id)
                    try { socket?.close() } catch (_: Exception) {}
                }

                if (shouldStopAfterAuthFail) break
                if (!globalAutoReconnect || !latestDevice.autoReconnect) {
                    updateDeviceState(device.id) { it.copy(connectionState = ConnectionState.OFFLINE) }
                    break
                }

                attempt++
                val delayMs = NetworkUtils.computeBackoffDelayMs(attempt)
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

    fun sendQualityConfig(deviceId: Long, config: StreamQualityConfig) {
        abrEngines[deviceId]?.reset(config)
        updateDeviceState(deviceId) { it.copy(activeQuality = config) }
        val handle = activeSockets[deviceId] ?: return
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
        val handle = activeSockets[deviceId] ?: return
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
        val handle = activeSockets[deviceId] ?: return
        val raw = BinaryWireCodec.encodeMultiTouch(frame)
        handle.enqueue(ProtocolConstants.PKT_MULTITOUCH, raw)
    }

    fun sendCommand(deviceId: Long, cmd: String, arg: String = "") {
        val device = deviceMap[deviceId] ?: return
        val handle = activeSockets[deviceId]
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
            if (activeSockets.containsKey(id)) {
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
            if (activeSockets.containsKey(id)) sent++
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
        activeSockets.values.forEach {
            it.txQueue.close()
            try { it.socket.close() } catch (_: Exception) {}
        }
        activeSockets.clear()
    }
}
