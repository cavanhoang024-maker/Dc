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
import com.example.core.NetworkUtils
import com.example.core.PointerEventPacket
import com.example.core.ProtocolConstants
import com.example.core.QualityPreset
import com.example.core.StreamQualityConfig
import com.example.core.TokenSigner
import com.example.data.DeviceEntity
import com.example.data.DeviceRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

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
 * Multi-device Master A fleet engine:
 * - Parallel TCP_NODELAY sessions for every paired Device B.
 * - Smart auto-reconnect with exponential backoff + jitter + immediate NetworkCallback wake-up.
 * - Per-device Adaptive Bitrate (ABR) engine prioritizing sharp Full HD clarity.
 * - Zero-lag latest-frame decoding (never queues stale frames).
 * - Real UDP LAN broadcast discovery.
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
    private var globalAutoReconnect = true
    private var unregisterNetwork: (() -> Unit)? = null

    private class SessionHandle(
        val socket: Socket,
        val out: DataOutputStream,
        val crypto: com.example.core.SessionCrypto?
    )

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
        // Remove sessions for deleted devices
        val toRemove = deviceMap.keys.filter { it !in currentIds }
        toRemove.forEach { id ->
            disconnectDevice(id)
            deviceMap.remove(id)
            abrEngines.remove(id)
            _states.update { it - id }
        }

        // Start/update sessions for active devices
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
            val endpointChanged = prev != null && (prev.host != device.host || prev.port != device.port || prev.pin != device.pin)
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
            try { handle.socket.close() } catch (_: Exception) {}
        }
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

                try {
                    socket = Socket()
                    socket.connect(InetSocketAddress(latestDevice.host.trim(), latestDevice.port), 4500)
                    socket.tcpNoDelay = true
                    socket.keepAlive = true
                    socket.soTimeout = 18_000

                    val input = DataInputStream(BufferedInputStream(socket.getInputStream(), 32 * 1024))
                    val out = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), 16 * 1024))

                    // Authenticate with SHA-256 PIN token + ephemeral clientNonce for AES-256-GCM
                    val clientNonce = com.example.core.SessionCrypto.generateNonceHex()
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
                    val crypto = if (serverNonce.isNotBlank()) {
                        val key = com.example.core.SessionCrypto.deriveSessionKey(latestDevice.pin, clientNonce, serverNonce)
                        com.example.core.SessionCrypto(key, isServer = false)
                    } else null

                    val handle = SessionHandle(socket, out, crypto)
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

                    // Push desired quality configuration immediately (encrypted)
                    BinaryWireCodec.writeJson(out, ProtocolConstants.PKT_QUALITY_CFG, BinaryWireCodec.qualityToJson(abr.current()), crypto)

                    // Ping heartbeat & RTT probe loop
                    var pendingPingSentAt = 0L
                    pingJob = launch {
                        while (isActive && !socket.isClosed) {
                            val now = System.currentTimeMillis()
                            pendingPingSentAt = now
                            val tsBytes = ByteBuffer.allocate(8).putLong(now).array()
                            try {
                                BinaryWireCodec.writePacket(out, ProtocolConstants.PKT_PING, tsBytes, crypto)
                            } catch (_: Exception) {
                                break
                            }
                            delay(1500L)
                        }
                    }

                    var frameCountWindow = 0
                    var bytesWindow = 0L
                    var windowStart = System.currentTimeMillis()
                    var droppedFrames = 0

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
                                // Smart ABR tick
                                val kbps = st?.throughputKbps ?: 0
                                val adapted = abr.onMetric(rtt, kbps, droppedFrames)
                                droppedFrames = 0
                                if (adapted != null) {
                                    updateDeviceState(device.id) { it.copy(activeQuality = adapted) }
                                    BinaryWireCodec.writeJson(
                                        out,
                                        ProtocolConstants.PKT_QUALITY_CFG,
                                        BinaryWireCodec.qualityToJson(adapted),
                                        crypto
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
                                if (packet.payload.size > 16) {
                                    val bb = ByteBuffer.wrap(packet.payload)
                                    val w = bb.int
                                    val h = bb.int
                                    bb.long // frame timestamp
                                    val jpegOffset = 16
                                    val jpegLen = packet.payload.size - jpegOffset
                                    val opts = BitmapFactory.Options().apply {
                                        inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
                                    }
                                    val bmp = BitmapFactory.decodeByteArray(packet.payload, jpegOffset, jpegLen, opts)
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
                                        droppedFrames++
                                    }
                                }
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
                        val reason = e.message ?: "Mất kết nối"
                        updateDeviceState(device.id) {
                            it.copy(
                                connectionState = if (globalAutoReconnect && latestDevice.autoReconnect)
                                    ConnectionState.RECONNECTING else ConnectionState.OFFLINE,
                                lastError = reason
                            )
                        }
                    }
                } finally {
                    pingJob?.cancel()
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
        scope.launch {
            val handle = activeSockets[deviceId] ?: return@launch
            try {
                BinaryWireCodec.writeJson(
                    handle.out,
                    ProtocolConstants.PKT_QUALITY_CFG,
                    BinaryWireCodec.qualityToJson(config),
                    handle.crypto
                )
                deviceMap[deviceId]?.let {
                    repository.updatePreset(deviceId, config.preset.id)
                    repository.log(it.name, "ABR", "Áp dụng ${config.resolutionBadge} • ${config.targetFps} FPS • Q${config.jpegQuality}")
                }
            } catch (_: Exception) {
            }
        }
    }

    fun sendPointer(deviceId: Long, event: PointerEventPacket) {
        scope.launch {
            val handle = activeSockets[deviceId] ?: return@launch
            try {
                val j = JSONObject().apply {
                    put("action", event.action)
                    put("x", event.normX.toDouble())
                    put("y", event.normY.toDouble())
                }
                BinaryWireCodec.writeJson(handle.out, ProtocolConstants.PKT_POINTER, j, handle.crypto)
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Zero-reflection ultra-low-latency binary multi-touch sender (up to 10 simultaneous fingers).
     */
    fun sendMultiTouch(deviceId: Long, frame: com.example.core.MultiTouchFrame) {
        scope.launch(Dispatchers.IO) {
            val handle = activeSockets[deviceId] ?: return@launch
            try {
                val raw = BinaryWireCodec.encodeMultiTouch(frame)
                BinaryWireCodec.writePacket(handle.out, ProtocolConstants.PKT_MULTITOUCH, raw, handle.crypto)
            } catch (_: Exception) {
            }
        }
    }

    fun sendCommand(deviceId: Long, cmd: String, arg: String = "") {
        scope.launch {
            val device = deviceMap[deviceId] ?: return@launch
            val handle = activeSockets[deviceId]
            if (handle == null) {
                repository.log(device.name, "CMD", "Không gửi được $cmd: thiết bị đang ngoại tuyến", isWarning = true)
                return@launch
            }
            try {
                val j = JSONObject().apply {
                    put("cmd", cmd)
                    put("arg", arg)
                    put("pinHash", TokenSigner.hashPin(device.pin))
                }
                BinaryWireCodec.writeJson(handle.out, ProtocolConstants.PKT_COMMAND, j, handle.crypto)
            } catch (e: Exception) {
                repository.log(device.name, "CMD", "Lỗi gửi lệnh $cmd: ${e.message}", isWarning = true)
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
        activeSockets.values.forEach { try { it.socket.close() } catch (_: Exception) {} }
        activeSockets.clear()
    }
}
