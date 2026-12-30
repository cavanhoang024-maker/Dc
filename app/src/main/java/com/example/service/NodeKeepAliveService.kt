package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.example.HydroLinkApp
import com.example.MainActivity
import com.example.R
import com.example.core.BinaryWireCodec
import com.example.core.DeviceRole
import com.example.core.NetworkUtils
import com.example.core.PointerEventPacket
import com.example.core.ProtocolConstants
import com.example.core.RemoteCommands
import com.example.core.TokenSigner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Ultra-lightweight 24/7 persistent TCP/UDP node agent for Device B.
 * - Authenticated with SHA-256 PIN challenge (only Master A can stop/unlock B).
 * - Holds partial WakeLock & WifiLock for zero-delay socket responsiveness.
 * - Runs watchdog loop to auto-recover ServerSocket & UDP discovery on network changes.
 */
class NodeKeepAliveService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var discoverySocket: DatagramSocket? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var startedAtMs: Long = 0L
    @Volatile private var currentPin: String = ""
    @Volatile private var currentName: String = ""
    @Volatile private var currentPort: Int = ProtocolConstants.DEFAULT_PORT
    @Volatile private var currentRoomCode: String = ""
    @Volatile private var activeRelayClient: com.example.core.MqttRelayClient? = null
    @Volatile private var relayCrypto: com.example.core.SessionCrypto? = null
    @Volatile private var relayMasterActive: Boolean = false
    @Volatile private var relayTopicB2A: String = ""
    private var unregisterNetwork: (() -> Unit)? = null

    private val activeClients = CopyOnWriteArrayList<ClientSession>()
    private var serverJob: Job? = null
    private var relayJob: Job? = null
    private var discoveryJob: Job? = null
    private var telemetryJob: Job? = null
    private var frameJob: Job? = null
    private var autoUpdateJob: Job? = null
    private var lastFrameNote: String = ""
    @Volatile private var remoteShutdownRequested = false

    private class ClientSession(
        val socket: Socket,
        val out: DataOutputStream,
        val remoteIp: String,
        val crypto: com.example.core.SessionCrypto?
    )

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startedAtMs = System.currentTimeMillis()
        createNotificationChannel()
        acquireLocks()
        unregisterNetwork = NetworkUtils.registerNetworkCallback(
            context = this,
            onAvailable = {
                NodeRuntimeState.updateStatus { it.copy(localIp = NetworkUtils.getLocalIpv4()) }
            },
            onLost = {
                NodeRuntimeState.updateStatus { it.copy(localIp = NetworkUtils.getLocalIpv4()) }
            }
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_AUTHORIZED_STOP) {
            remoteShutdownRequested = true
            stopSelfCleanly()
            return START_NOT_STICKY
        }

        val prefsApp = (application as HydroLinkApp).preferences
        serviceScope.launch {
            val prefs = prefsApp.ensureNodeIdentity()
            currentPin = intent?.getStringExtra(EXTRA_PIN) ?: prefs.nodePin
            currentName = intent?.getStringExtra(EXTRA_NAME) ?: prefs.nodeName
            currentPort = intent?.getIntExtra(EXTRA_PORT, prefs.nodePort) ?: prefs.nodePort
            currentRoomCode = prefs.cloudRoomCode

            val sec = com.example.core.SecurityGuard.inspect(this@NodeKeepAliveService)
            NodeRuntimeState.updateStatus {
                it.copy(
                    serviceRunning = true,
                    listenPort = currentPort,
                    localIp = NetworkUtils.getLocalIpv4(),
                    nodeName = currentName,
                    pairingPin = currentPin,
                    cloudRoomCode = currentRoomCode,
                    keepScreenOn = prefs.keepScreenOnNodeB,
                    securitySummary = sec.summaryVi
                )
            }

            CrashWatchdog.schedulePeriodicWatchdog(applicationContext)
            startForegroundSafely(buildNotification(connectedText = null))
            startWatchdogs()
        }

        return START_STICKY
    }

    private fun startWatchdogs() {
        if (serverJob?.isActive != true) {
            serverJob = serviceScope.launch { runTcpServerWatchdog() }
        }
        if (relayJob?.isActive != true) {
            relayJob = serviceScope.launch { runCloudRelayWatchdog() }
        }
        if (discoveryJob?.isActive != true) {
            discoveryJob = serviceScope.launch { runUdpDiscoveryResponder() }
        }
        if (telemetryJob?.isActive != true) {
            telemetryJob = serviceScope.launch { runTelemetryLoop() }
        }
        if (frameJob?.isActive != true) {
            frameJob = serviceScope.launch { runFrameBroadcastLoop() }
        }
        if (autoUpdateJob?.isActive != true) {
            autoUpdateJob = serviceScope.launch { runAutoUpdateWatchdog() }
        }
    }

    private suspend fun runCloudRelayWatchdog() {
        val brokers = com.example.core.CloudRelayConfig.DEFAULT_BROKERS
        var brokerIdx = 0
        while (serviceScope.isActive && !remoteShutdownRequested) {
            val room = currentRoomCode
            val pin = currentPin
            if (room.length < 4 || pin.length != 6) {
                delay(1500L)
                continue
            }

            val broker = brokers[brokerIdx % brokers.size]
            val topicIn = com.example.core.CloudRelayConfig.topicA2B(room, pin)
            val topicOut = com.example.core.CloudRelayConfig.topicB2A(room, pin)
            relayTopicB2A = topicOut

            val client = com.example.core.MqttRelayClient(
                host = broker.host,
                port = broker.port,
                clientId = com.example.core.MqttRelayClient.generateClientId("hlkb"),
                useTls = true,
                keepAliveSec = 20
            )
            var keepAliveJob: Job? = null
            try {
                client.connect(subscribeTopic = topicIn, connectTimeoutMs = 5500, readTimeoutMs = 26_000)
                activeRelayClient = client
                NodeRuntimeState.updateStatus {
                    it.copy(
                        cloudRelayConnected = true,
                        cloudRelayBroker = broker.label,
                        lastCommandNote = "Cloud Relay sẵn sàng (${broker.label}) • Mã: $room"
                    )
                }

                keepAliveJob = serviceScope.launch {
                    while (isActive && client.isConnected && !remoteShutdownRequested) {
                        delay(11_000L)
                        try {
                            client.ping()
                        } catch (_: Exception) {
                            break
                        }
                    }
                }

                while (serviceScope.isActive && client.isConnected && !remoteShutdownRequested) {
                    val msg = client.readNextMessage() ?: break
                    handleRelayPayload(client, topicOut, msg.payload)
                }
            } catch (e: Exception) {
                brokerIdx++
                NodeRuntimeState.updateStatus {
                    it.copy(
                        cloudRelayConnected = false,
                        cloudRelayBroker = "",
                        lastCommandNote = "Đang chuyển Cloud Relay (${e.message ?: "mạng gián đoạn"})…"
                    )
                }
            } finally {
                keepAliveJob?.cancel()
                if (activeRelayClient === client) {
                    activeRelayClient = null
                    relayMasterActive = false
                    relayCrypto = null
                }
                try { client.close() } catch (_: Exception) {}
            }

            if (!remoteShutdownRequested) {
                delay(1800L)
            }
        }
    }

    private suspend fun handleRelayPayload(
        client: com.example.core.MqttRelayClient,
        topicOut: String,
        raw: ByteArray
    ) {
        if (raw.size < 5) return
        val wireType = raw[0]

        // Always accept fresh PKT_AUTH_REQ plaintext so reconnecting Master A establishes a fresh E2EE session
        if (wireType == ProtocolConstants.PKT_AUTH_REQ) {
            val authPacket = try {
                com.example.core.CloudRelayConfig.unwrapWirePacket(raw, crypto = null)
            } catch (_: Exception) {
                return
            }
            val authJson = JSONObject(String(authPacket.payload, Charsets.UTF_8))
            val pinHash = authJson.optString("pinHash", "")
            val expectedHash = TokenSigner.hashPin(currentPin)
            if (!TokenSigner.constantTimeEquals(pinHash, expectedHash)) {
                client.publishWire(
                    topicOut,
                    ProtocolConstants.PKT_AUTH_ERR,
                    JSONObject().put("reason", "Mã PIN ghép nối không chính xác").toString().toByteArray(Charsets.UTF_8),
                    crypto = null
                )
                return
            }
            val masterName = authJson.optString("masterName", "Máy A")
            val clientNonce = authJson.optString("clientNonce", "")
            val serverNonce = com.example.core.SessionCrypto.generateNonceHex()
            val key = com.example.core.SessionCrypto.deriveSessionKey(currentPin, clientNonce, serverNonce)
            val newCrypto = com.example.core.SessionCrypto(key, isServer = true)
            relayCrypto = newCrypto
            relayMasterActive = true

            val okJson = JSONObject().apply {
                put("nodeName", currentName)
                put("port", currentPort)
                put("screenSharingActive", NodeRuntimeState.status.value.screenSharingActive)
                put("quality", BinaryWireCodec.qualityToJson(NodeRuntimeState.status.value.qualityConfig))
                put("serverNonce", serverNonce)
                put("cipher", "AES-256-GCM")
                put("transport", "cloud")
            }
            client.publishWire(
                topicOut,
                ProtocolConstants.PKT_AUTH_OK,
                okJson.toString().toByteArray(Charsets.UTF_8),
                crypto = null
            )

            // Push initial telemetry right away over encrypted Cloud Relay
            val telBytes = BinaryWireCodec.telemetryToJson(NodeRuntimeState.status.value.lastTelemetry)
                .toString().toByteArray(Charsets.UTF_8)
            client.publishWire(topicOut, ProtocolConstants.PKT_TELEMETRY, telBytes, newCrypto)
            refreshConnectedStatus("Cloud TLS AES-256 • Kết nối với $masterName")
            return
        }

        val crypto = relayCrypto ?: return
        val packet = try {
            com.example.core.CloudRelayConfig.unwrapWirePacket(raw, crypto)
        } catch (_: Exception) {
            return
        }

        when (packet.type) {
            ProtocolConstants.PKT_PING -> {
                client.publishWire(topicOut, ProtocolConstants.PKT_PONG, packet.payload, crypto)
            }

            ProtocolConstants.PKT_QUALITY_CFG -> {
                val cfg = BinaryWireCodec.qualityFromJson(JSONObject(String(packet.payload, Charsets.UTF_8)))
                NodeRuntimeState.updateStatus {
                    it.copy(
                        qualityConfig = cfg,
                        gameSafeModeActive = false,
                        lastCommandNote = "Đã áp dụng ${cfg.resolutionBadge} • ${cfg.targetFps} FPS • Q${cfg.jpegQuality}"
                    )
                }
                val ack = JSONObject()
                    .put("cmd", "QUALITY_CFG")
                    .put("ok", true)
                    .put("message", "Đã đổi cấu hình ${cfg.resolutionBadge}/${cfg.targetFps}fps")
                    .toString().toByteArray(Charsets.UTF_8)
                client.publishWire(topicOut, ProtocolConstants.PKT_CMD_ACK, ack, crypto)
            }

            ProtocolConstants.PKT_POINTER -> {
                val j = JSONObject(String(packet.payload, Charsets.UTF_8))
                val event = PointerEventPacket(
                    action = j.optInt("action", 3),
                    normX = j.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f),
                    normY = j.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f)
                )
                lastFrameNote = "${(event.normX * 100).toInt()}%, ${(event.normY * 100).toInt()}%"
                NodeRuntimeState.emitPointer(event)
                NodeRuntimeState.updateStatus { it.copy(lastPointerNote = lastFrameNote) }
            }

            ProtocolConstants.PKT_MULTITOUCH -> {
                val frame = BinaryWireCodec.decodeMultiTouch(packet.payload)
                if (frame != null) {
                    NodeRuntimeState.emitMultiTouch(frame)
                    val activeCount = frame.points.count { it.action == 0 || it.action == 1 }
                    lastFrameNote = if (activeCount > 0) "$activeCount ngón" else "0 ngón"
                    NodeRuntimeState.updateStatus {
                        it.copy(activeTouchCount = activeCount, lastPointerNote = lastFrameNote)
                    }
                }
            }

            ProtocolConstants.PKT_COMMAND -> {
                val j = JSONObject(String(packet.payload, Charsets.UTF_8))
                val cmd = j.optString("cmd", "")
                val arg = j.optString("arg", "")
                val pinVerify = j.optString("pinHash", "")
                val ack = executeAuthorizedCommand(cmd, arg, pinVerify)
                client.publishWire(topicOut, ProtocolConstants.PKT_CMD_ACK, ack.toString().toByteArray(Charsets.UTF_8), crypto)
            }
        }
    }

    private suspend fun runAutoUpdateWatchdog() {
        val prefsApp = (application as HydroLinkApp).preferences
        delay(8_000L)
        while (serviceScope.isActive && !remoteShutdownRequested) {
            val p = prefsApp.snapshot()
            if (p.autoCheckUpdates && p.updateManifestUrl.isNotBlank() && !NodeRuntimeState.status.value.updateInProgress) {
                when (val res = com.example.core.RemoteUpdateManager.checkForUpdate(p.updateManifestUrl)) {
                    is com.example.core.UpdateCheckResult.UpdateAvailable -> {
                        triggerNodeAutoInstall(res.info)
                    }
                    else -> {}
                }
            }
            delay(15 * 60_000L) // Poll every 15 minutes 24/7
        }
    }

    private fun triggerNodeAutoInstall(info: com.example.core.RemoteUpdateInfo) {
        NodeRuntimeState.updateStatus {
            it.copy(
                pendingUpdate = info,
                updateInProgress = true,
                updateProgressPercent = 0,
                updateStageNote = "Đang tự tải bản v${info.latestVersionName}…"
            )
        }
        serviceScope.launch {
            com.example.core.AutoUpdateEngine.downloadVerifyAndInstall(
                context = applicationContext,
                info = info
            ) { stage ->
                when (stage) {
                    is com.example.core.AutoUpdateStage.Downloading -> {
                        NodeRuntimeState.updateStatus {
                            it.copy(
                                updateInProgress = true,
                                updateProgressPercent = stage.percent,
                                updateStageNote = "Đang tải APK v${info.latestVersionName}: ${stage.percent}%"
                            )
                        }
                    }
                    is com.example.core.AutoUpdateStage.Verifying -> {
                        NodeRuntimeState.updateStatus {
                            it.copy(updateProgressPercent = 100, updateStageNote = "Đang xác minh SHA-256…")
                        }
                    }
                    is com.example.core.AutoUpdateStage.Installing -> {
                        NodeRuntimeState.updateStatus {
                            it.copy(updateProgressPercent = 100, updateStageNote = "Đang tự động cài đặt…")
                        }
                    }
                    is com.example.core.AutoUpdateStage.NeedsInstallPermission -> {
                        NodeRuntimeState.updateStatus {
                            it.copy(
                                updateInProgress = false,
                                updateStageNote = "Cần bật quyền \"Cài đặt ứng dụng không xác định\" 1 lần trên Máy B"
                            )
                        }
                    }
                    is com.example.core.AutoUpdateStage.ReadyToConfirm -> {
                        NodeRuntimeState.updateStatus {
                            it.copy(updateInProgress = false, updateProgressPercent = 100, updateStageNote = stage.message)
                        }
                    }
                    is com.example.core.AutoUpdateStage.Error -> {
                        NodeRuntimeState.updateStatus {
                            it.copy(updateInProgress = false, updateStageNote = stage.reason)
                        }
                    }
                }
            }
        }
    }

    private suspend fun runTcpServerWatchdog() {
        while (serviceScope.isActive && !remoteShutdownRequested) {
            try {
                serverSocket?.close()
                val ss = ServerSocket().apply {
                    reuseAddress = true
                    bind(InetSocketAddress("0.0.0.0", currentPort))
                }
                serverSocket = ss
                NodeRuntimeState.updateStatus {
                    it.copy(
                        serviceRunning = true,
                        localIp = NetworkUtils.getLocalIpv4(),
                        listenPort = currentPort
                    )
                }

                while (serviceScope.isActive && !ss.isClosed && !remoteShutdownRequested) {
                    val client = ss.accept()
                    client.tcpNoDelay = true
                    client.keepAlive = true
                    client.soTimeout = 20_000
                    try {
                        client.trafficClass = 0x10 // IPTOS_LOWDELAY
                        client.sendBufferSize = 256 * 1024
                        client.receiveBufferSize = 128 * 1024
                    } catch (_: Exception) {
                    }
                    serviceScope.launch { handleClient(client) }
                }
            } catch (e: Exception) {
                if (!remoteShutdownRequested) {
                    NodeRuntimeState.updateStatus {
                        it.copy(lastCommandNote = "Đang mở lại cổng $currentPort (${e.message ?: "Lỗi socket"})…")
                    }
                    delay(1200L)
                }
            }
        }
    }

    private suspend fun handleClient(socket: Socket) {
        val remoteIp = socket.inetAddress?.hostAddress ?: "unknown"
        var session: ClientSession? = null
        try {
            val input = DataInputStream(BufferedInputStream(socket.getInputStream(), 16 * 1024))
            val out = DataOutputStream(BufferedOutputStream(socket.getOutputStream(), 64 * 1024))

            // 1. Require authenticated handshake first
            val authPacket = BinaryWireCodec.readPacket(input)
            if (authPacket.type != ProtocolConstants.PKT_AUTH_REQ) {
                BinaryWireCodec.writeJson(
                    out,
                    ProtocolConstants.PKT_AUTH_ERR,
                    JSONObject().put("reason", "Yêu cầu xác thực trước khi điều khiển")
                )
                return
            }

            val authJson = JSONObject(String(authPacket.payload, Charsets.UTF_8))
            val pinHash = authJson.optString("pinHash", "")
            val expectedHash = TokenSigner.hashPin(currentPin)
            if (!TokenSigner.constantTimeEquals(pinHash, expectedHash)) {
                BinaryWireCodec.writeJson(
                    out,
                    ProtocolConstants.PKT_AUTH_ERR,
                    JSONObject().put("reason", "Mã PIN ghép nối không chính xác")
                )
                return
            }

            val masterName = authJson.optString("masterName", "Máy A")
            val clientNonce = authJson.optString("clientNonce", "")
            val serverNonce = if (clientNonce.isNotBlank()) com.example.core.SessionCrypto.generateNonceHex() else ""
            val crypto = if (clientNonce.isNotBlank()) {
                val key = com.example.core.SessionCrypto.deriveSessionKey(currentPin, clientNonce, serverNonce)
                com.example.core.SessionCrypto(key, isServer = true)
            } else null

            val newSession = ClientSession(socket, out, remoteIp, crypto)
            session = newSession
            activeClients.add(newSession)
            refreshConnectedStatus(
                if (crypto != null) "AES-256-GCM • Kết nối với $masterName ($remoteIp)"
                else "Đã kết nối bảo mật với $masterName ($remoteIp)"
            )

            // AUTH_OK travels plaintext so Master A receives serverNonce before switching to AES-256-GCM
            BinaryWireCodec.writeJson(
                out,
                ProtocolConstants.PKT_AUTH_OK,
                JSONObject().apply {
                    put("nodeName", currentName)
                    put("port", currentPort)
                    put("screenSharingActive", NodeRuntimeState.status.value.screenSharingActive)
                    put("quality", BinaryWireCodec.qualityToJson(NodeRuntimeState.status.value.qualityConfig))
                    if (serverNonce.isNotBlank()) {
                        put("serverNonce", serverNonce)
                        put("cipher", "AES-256-GCM")
                    }
                }
            )

            // Push initial telemetry right away (encrypted if crypto active)
            sendTelemetryTo(newSession)

            // 2. Main encrypted packet loop (strict anti-replay via monotonic GCM IV)
            while (serviceScope.isActive && !socket.isClosed && !remoteShutdownRequested) {
                val packet = BinaryWireCodec.readPacket(input, crypto)
                when (packet.type) {
                    ProtocolConstants.PKT_PING -> {
                        BinaryWireCodec.writePacket(out, ProtocolConstants.PKT_PONG, packet.payload, crypto)
                    }

                    ProtocolConstants.PKT_QUALITY_CFG -> {
                        val cfg = BinaryWireCodec.qualityFromJson(
                            JSONObject(String(packet.payload, Charsets.UTF_8))
                        )
                        NodeRuntimeState.updateStatus {
                            it.copy(
                                qualityConfig = cfg,
                                gameSafeModeActive = false,
                                lastCommandNote = "Đã áp dụng ${cfg.resolutionBadge} • ${cfg.targetFps} FPS • Q${cfg.jpegQuality}"
                            )
                        }
                        BinaryWireCodec.writeJson(
                            out,
                            ProtocolConstants.PKT_CMD_ACK,
                            JSONObject()
                                .put("cmd", "QUALITY_CFG")
                                .put("ok", true)
                                .put("message", "Đã đổi cấu hình ${cfg.resolutionBadge}/${cfg.targetFps}fps"),
                            crypto
                        )
                    }

                    ProtocolConstants.PKT_POINTER -> {
                        val j = JSONObject(String(packet.payload, Charsets.UTF_8))
                        val event = PointerEventPacket(
                            action = j.optInt("action", 3),
                            normX = j.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f),
                            normY = j.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f)
                        )
                        lastFrameNote = "${(event.normX * 100).toInt()}%, ${(event.normY * 100).toInt()}%"
                        NodeRuntimeState.emitPointer(event)
                        NodeRuntimeState.updateStatus { it.copy(lastPointerNote = lastFrameNote) }
                    }

                    ProtocolConstants.PKT_MULTITOUCH -> {
                        val frame = BinaryWireCodec.decodeMultiTouch(packet.payload)
                        if (frame != null) {
                            NodeRuntimeState.emitMultiTouch(frame)
                            val activeCount = frame.points.count { it.action == 0 || it.action == 1 }
                            lastFrameNote = if (activeCount > 0) "$activeCount ngón" else "0 ngón"
                            NodeRuntimeState.updateStatus {
                                it.copy(activeTouchCount = activeCount, lastPointerNote = lastFrameNote)
                            }
                        }
                    }

                    ProtocolConstants.PKT_COMMAND -> {
                        val j = JSONObject(String(packet.payload, Charsets.UTF_8))
                        val cmd = j.optString("cmd", "")
                        val arg = j.optString("arg", "")
                        val pinVerify = j.optString("pinHash", "")
                        val ack = executeAuthorizedCommand(cmd, arg, pinVerify)
                        BinaryWireCodec.writeJson(out, ProtocolConstants.PKT_CMD_ACK, ack, crypto)
                    }
                }
            }
        } catch (e: Exception) {
            val detail = when (e) {
                is SecurityException -> "Lỗi bảo mật/Replay: ${e.message ?: "Sai gói mã hóa"}"
                is java.io.EOFException -> "Máy A vừa đóng kết nối"
                is java.net.SocketTimeoutException -> "Hết thời gian chờ tín hiệu từ Máy A"
                else -> e.message?.takeIf { it.isNotBlank() } ?: "Gián đoạn mạng"
            }
            NodeRuntimeState.updateStatus { it.copy(lastCommandNote = "Ngắt phiên ($remoteIp): $detail") }
        } finally {
            session?.let { activeClients.remove(it) }
            try {
                socket.close()
            } catch (_: IOException) {
            }
            refreshConnectedStatus(
                if (activeClients.isEmpty()) "Đang chờ Máy A tự kết nối lại…"
                else "Còn ${activeClients.size} Máy A đang kết nối"
            )
        }
    }

    private suspend fun executeAuthorizedCommand(
        cmd: String,
        arg: String,
        pinHash: String
    ): JSONObject {
        val audio = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        var ok = true
        var message = "OK"

        when (cmd) {
            RemoteCommands.NAV_HOME -> {
                try {
                    val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                        addCategory(Intent.CATEGORY_HOME)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(homeIntent)
                    message = "Đã về Trang chủ (Home)"
                } catch (e: Exception) {
                    ok = false
                    message = "Không thể về Trang chủ: ${e.message}"
                }
            }

            RemoteCommands.NAV_BACK -> {
                message = "Đã nhận lệnh Quay lại (Back) từ Máy A"
            }

            RemoteCommands.NAV_RECENTS -> {
                message = "Đã nhận lệnh Đa nhiệm (Recents) từ Máy A"
            }

            RemoteCommands.VOLUME_UP -> {
                audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
                message = "Đã tăng âm lượng"
            }

            RemoteCommands.VOLUME_DOWN -> {
                audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
                message = "Đã giảm âm lượng"
            }

            RemoteCommands.VOLUME_MUTE -> {
                audio?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, 0)
                message = "Đã bật/tắt tiếng"
            }

            RemoteCommands.KEEP_AWAKE_ON -> {
                (application as HydroLinkApp).preferences.setKeepScreenOn(true)
                NodeRuntimeState.updateStatus { it.copy(keepScreenOn = true) }
                message = "Đã bật giữ sáng màn hình"
            }

            RemoteCommands.KEEP_AWAKE_OFF -> {
                (application as HydroLinkApp).preferences.setKeepScreenOn(false)
                NodeRuntimeState.updateStatus { it.copy(keepScreenOn = false) }
                message = "Đã tắt giữ sáng màn hình"
            }

            RemoteCommands.CLIPBOARD_SET -> {
                launchOnMain {
                    val cb = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cb?.setPrimaryClip(ClipData.newPlainText("HydroLink", arg))
                }
                message = "Đã đồng bộ Clipboard (${arg.length} ký tự)"
            }

            RemoteCommands.CLIPBOARD_GET -> {
                val clipDeferred = kotlinx.coroutines.CompletableDeferred<String>()
                launchOnMain {
                    val cb = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val text = cb?.primaryClip?.getItemAt(0)?.coerceToText(this@NodeKeepAliveService)?.toString().orEmpty()
                    clipDeferred.complete(text)
                }
                val clipText = kotlinx.coroutines.withTimeoutOrNull(1200L) { clipDeferred.await() }.orEmpty()
                message = if (clipText.isBlank()) "Clipboard Máy B đang trống" else "Đã gửi Clipboard từ Máy B (${clipText.length} ký tự)"
                NodeRuntimeState.updateStatus { it.copy(lastCommandNote = message) }
                return JSONObject()
                    .put("cmd", cmd)
                    .put("ok", true)
                    .put("message", message)
                    .put("clipboardText", clipText)
            }

            RemoteCommands.CHECK_UPDATE -> {
                val manifestUrl = arg.ifBlank { (application as HydroLinkApp).preferences.snapshot().updateManifestUrl }
                if (manifestUrl.isNotBlank()) {
                    (application as HydroLinkApp).preferences.setUpdateManifestUrl(manifestUrl)
                    when (val res = com.example.core.RemoteUpdateManager.checkForUpdate(manifestUrl)) {
                        is com.example.core.UpdateCheckResult.UpdateAvailable -> {
                            triggerNodeAutoInstall(res.info)
                            message = "Có bản mới v${res.info.latestVersionName} — đang tự động tải & cài đặt"
                        }
                        is com.example.core.UpdateCheckResult.UpToDate -> {
                            NodeRuntimeState.updateStatus { it.copy(pendingUpdate = null, updateStageNote = "") }
                            message = "Máy B đang ở bản mới nhất (${res.currentVersionName})"
                        }
                        is com.example.core.UpdateCheckResult.Failed -> {
                            ok = false
                            message = res.error
                        }
                        is com.example.core.UpdateCheckResult.NotConfigured -> {
                            ok = false
                            message = res.hint
                        }
                    }
                } else {
                    ok = false
                    message = "Chưa có URL manifest cập nhật"
                }
            }

            RemoteCommands.PUSH_UPDATE_URL -> {
                val info = com.example.core.RemoteUpdateManager.deserializeInfo(arg)
                if (info != null) {
                    triggerNodeAutoInstall(info)
                    message = "Đang tự động cập nhật Máy B lên v${info.latestVersionName}"
                } else if (arg.startsWith("https://")) {
                    val fallback = com.example.core.RemoteUpdateInfo(
                        latestVersionCode = com.example.BuildConfig.VERSION_CODE + 1,
                        latestVersionName = "Mới",
                        downloadUrl = arg.trim(),
                        releaseNotes = "Cập nhật tự động đẩy từ Máy A."
                    )
                    triggerNodeAutoInstall(fallback)
                    message = "Đang tự tải & cập nhật APK đẩy từ Máy A"
                } else {
                    ok = false
                    message = "Chỉ hỗ trợ URL APK HTTPS hợp lệ"
                }
            }

            RemoteCommands.OPEN_URL -> {
                val safeUrl = arg.trim()
                if (safeUrl.startsWith("https://") || safeUrl.startsWith("http://")) {
                    try {
                        val openIntent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        startActivity(openIntent)
                        message = "Đã mở liên kết trên Máy B"
                    } catch (e: Exception) {
                        ok = false
                        message = "Không thể mở URL: ${e.message}"
                    }
                } else {
                    ok = false
                    message = "Chỉ hỗ trợ URL http/https hợp lệ"
                }
            }

            RemoteCommands.PING_CHECK -> {
                message = "Pong • ${NetworkUtils.getLocalIpv4()}:$currentPort"
            }

            RemoteCommands.REQUEST_KEYFRAME -> {
                message = if (NodeRuntimeState.status.value.screenSharingActive) {
                    "Đang đồng bộ khung hình Full HD"
                } else {
                    "Máy B chưa cấp quyền chia sẻ màn hình"
                }
            }

            RemoteCommands.STOP_STREAM -> {
                NodeRuntimeState.requestStopScreenStream()
                message = "Đã dừng chia sẻ màn hình"
            }

            RemoteCommands.STOP_NODE_SERVICE,
            RemoteCommands.UNLOCK_ROLE_TO_SELECT -> {
                val expected = TokenSigner.hashPin(currentPin)
                if (!TokenSigner.constantTimeEquals(pinHash, expected)) {
                    ok = false
                    message = "Từ chối: Thiếu xác thực quyền Máy A"
                } else {
                    message = if (cmd == RemoteCommands.UNLOCK_ROLE_TO_SELECT) {
                        "Đã mở khóa Máy B về màn hình chọn vai trò"
                    } else {
                        "Đã tắt dịch vụ Máy B theo lệnh Máy A"
                    }
                    remoteShutdownRequested = true
                    NodeRuntimeState.requestStopScreenStream()
                    if (cmd == RemoteCommands.UNLOCK_ROLE_TO_SELECT) {
                        (application as HydroLinkApp).preferences.setRole(DeviceRole.UNSELECTED)
                    }
                    NodeRuntimeState.markRemoteUnlocked()
                    serviceScope.launch {
                        delay(450L)
                        stopSelfCleanly()
                    }
                }
            }

            else -> {
                ok = false
                message = "Lệnh không hỗ trợ: $cmd"
            }
        }

        NodeRuntimeState.updateStatus { it.copy(lastCommandNote = message) }
        return JSONObject()
            .put("cmd", cmd)
            .put("ok", ok)
            .put("message", message)
    }

    private fun launchOnMain(block: () -> Unit) {
        CoroutineScope(Dispatchers.Main.immediate).launch { block() }
    }

    private suspend fun runUdpDiscoveryResponder() {
        val buffer = ByteArray(512)
        while (serviceScope.isActive && !remoteShutdownRequested) {
            try {
                discoverySocket?.close()
                val ds = DatagramSocket(null).apply {
                    reuseAddress = true
                    bind(InetSocketAddress(ProtocolConstants.DISCOVERY_PORT))
                    broadcast = true
                }
                discoverySocket = ds

                while (serviceScope.isActive && !ds.isClosed && !remoteShutdownRequested) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    ds.receive(packet)
                    val msg = String(packet.data, 0, packet.length, Charsets.UTF_8).trim()
                    if (msg == ProtocolConstants.DISCOVERY_PROBE) {
                        val reply = JSONObject().apply {
                            put("prefix", ProtocolConstants.DISCOVERY_REPLY_PREFIX)
                            put("name", currentName)
                            put("host", NetworkUtils.getLocalIpv4())
                            put("port", currentPort)
                            put("model", Build.MODEL)
                            put("sharing", NodeRuntimeState.status.value.screenSharingActive)
                        }.toString().toByteArray(Charsets.UTF_8)
                        val resp = DatagramPacket(reply, reply.size, packet.address, packet.port)
                        ds.send(resp)
                    }
                }
            } catch (_: Exception) {
                if (!remoteShutdownRequested) {
                    delay(2000L)
                }
            }
        }
    }

    private suspend fun runTelemetryLoop() {
        while (serviceScope.isActive && !remoteShutdownRequested) {
            val uptime = (System.currentTimeMillis() - startedAtMs) / 1000L
            val state = NodeRuntimeState.status.value
            val t = NetworkUtils.collectTelemetry(
                context = this,
                nodeName = currentName,
                uptimeSeconds = uptime,
                screenSharingActive = state.screenSharingActive,
                screenWidth = state.lastTelemetry.screenWidth,
                screenHeight = state.lastTelemetry.screenHeight,
                actualFps = state.actualFps,
                encodedKbps = state.encodedKbps,
                keepScreenOn = state.keepScreenOn,
                activeMasters = activeClients.size,
                lastPointerNote = lastFrameNote
            )
            val totalMasters = activeClients.size + if (relayMasterActive) 1 else 0
            NodeRuntimeState.updateStatus {
                it.copy(
                    uptimeSeconds = uptime,
                    localIp = t.localIp,
                    connectedMasters = totalMasters,
                    activeMasterIps = activeClients.map { c -> c.remoteIp }.distinct() +
                        if (relayMasterActive) listOf("Cloud TLS") else emptyList(),
                    lastTelemetry = t.copy(activeMasters = totalMasters)
                )
            }
            if (activeClients.isNotEmpty() || (relayMasterActive && activeRelayClient != null)) {
                val json = BinaryWireCodec.telemetryToJson(t.copy(activeMasters = totalMasters)).toString().toByteArray(Charsets.UTF_8)
                for (session in activeClients) {
                    try {
                        BinaryWireCodec.writePacket(session.out, ProtocolConstants.PKT_TELEMETRY, json, session.crypto)
                    } catch (_: Exception) {
                    }
                }
                val relay = activeRelayClient
                val rCrypto = relayCrypto
                if (relayMasterActive && relay != null && rCrypto != null && relay.isConnected) {
                    try {
                        relay.publishWire(relayTopicB2A, ProtocolConstants.PKT_TELEMETRY, json, rCrypto)
                    } catch (_: Exception) {
                    }
                }
            }
            delay(1000L)
        }
    }

    private suspend fun runFrameBroadcastLoop() {
        NodeRuntimeState.frames.collectLatest { frame ->
            val relay = activeRelayClient
            val rCrypto = relayCrypto
            val hasRelay = relayMasterActive && relay?.isConnected == true && rCrypto != null
            if (activeClients.isEmpty() && !hasRelay) return@collectLatest
            val payload = ByteBuffer.allocate(16 + frame.jpegBytes.size).apply {
                putInt(frame.width)
                putInt(frame.height)
                putLong(frame.timestampMs)
                put(frame.jpegBytes)
            }.array()
            for (session in activeClients) {
                try {
                    BinaryWireCodec.writePacket(session.out, ProtocolConstants.PKT_FRAME, payload, session.crypto)
                } catch (_: Exception) {
                    // Dead socket will be cleaned up by its reader loop
                }
            }
            if (hasRelay && payload.size <= com.example.core.CloudRelayConfig.MAX_RELAY_FRAME_BYTES) {
                try {
                    relay?.publishWire(relayTopicB2A, ProtocolConstants.PKT_FRAME, payload, rCrypto)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun sendTelemetryTo(session: ClientSession) {
        try {
            val json = BinaryWireCodec.telemetryToJson(NodeRuntimeState.status.value.lastTelemetry)
            BinaryWireCodec.writeJson(session.out, ProtocolConstants.PKT_TELEMETRY, json, session.crypto)
        } catch (_: Exception) {
        }
    }

    private fun refreshConnectedStatus(note: String) {
        val total = activeClients.size + if (relayMasterActive) 1 else 0
        val ips = activeClients.map { it.remoteIp }.distinct() +
            if (relayMasterActive) listOf("Cloud TLS") else emptyList()
        NodeRuntimeState.updateStatus {
            it.copy(
                connectedMasters = total,
                activeMasterIps = ips,
                lastCommandNote = note
            )
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.notify(
            NOTIFICATION_ID,
            buildNotification(connectedText = ips.firstOrNull())
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
            }
            (getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager)
                ?.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(connectedText: String?): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pending = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val contentText = if (!connectedText.isNullOrBlank()) {
            getString(R.string.notif_node_connected_text, connectedText)
        } else {
            getString(R.string.notif_node_running_text, currentPort)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.notif_node_running_title))
            .setContentText(contentText)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pending)
            .build()
    }

    private fun startForegroundSafely(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun acquireLocks() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "HydroLink::NodeKeepAlive")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
        }
        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm?.createWifiLock(mode, "HydroLink::LowLatencyWifi")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseLocks() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
        try {
            wifiLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Game Safe Mode: protect RAM under heavy gaming load so Android keeps BOTH the game and Node B alive!
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            NodeRuntimeState.updateStatus { st ->
                val cur = st.qualityConfig
                val safeCfg = if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
                    cur.copy(maxLongEdge = 854, targetFps = 12, jpegQuality = 55, sharpenHd = false)
                } else {
                    cur.copy(maxLongEdge = cur.maxLongEdge.coerceAtMost(1280), targetFps = cur.targetFps.coerceAtMost(20))
                }
                st.copy(
                    qualityConfig = safeCfg,
                    gameSafeModeActive = true,
                    lastCommandNote = "Chế độ bảo vệ RAM khi treo game đang bật"
                )
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep running 24/7 unless Master A explicitly authorized shutdown
        if (!remoteShutdownRequested) {
            CrashWatchdog.scheduleImmediateRestart(applicationContext, delayMs = 800L)
            val restartIntent = Intent(applicationContext, NodeKeepAliveService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(restartIntent)
            } else {
                startService(restartIntent)
            }
        }
        super.onTaskRemoved(rootIntent)
    }

    private fun stopSelfCleanly() {
        CrashWatchdog.cancelWatchdog(applicationContext)
        activeClients.forEach { try { it.socket.close() } catch (_: Exception) {} }
        activeClients.clear()
        relayMasterActive = false
        try { activeRelayClient?.close() } catch (_: Exception) {}
        activeRelayClient = null
        try { serverSocket?.close() } catch (_: Exception) {}
        try { discoverySocket?.close() } catch (_: Exception) {}
        NodeRuntimeState.updateStatus {
            it.copy(
                serviceRunning = false,
                connectedMasters = 0,
                activeMasterIps = emptyList(),
                cloudRelayConnected = false
            )
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        unregisterNetwork?.invoke()
        activeClients.forEach { try { it.socket.close() } catch (_: Exception) {} }
        activeClients.clear()
        relayMasterActive = false
        try { activeRelayClient?.close() } catch (_: Exception) {}
        activeRelayClient = null
        try { serverSocket?.close() } catch (_: Exception) {}
        try { discoverySocket?.close() } catch (_: Exception) {}
        releaseLocks()
        serviceScope.cancel()
        NodeRuntimeState.updateStatus {
            it.copy(serviceRunning = false, connectedMasters = 0, activeMasterIps = emptyList(), cloudRelayConnected = false)
        }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "hydrolink_node_247"
        private const val NOTIFICATION_ID = 2407
        const val ACTION_AUTHORIZED_STOP = "com.example.hydrolink.ACTION_AUTHORIZED_STOP"
        const val EXTRA_PIN = "extra_pin"
        const val EXTRA_NAME = "extra_name"
        const val EXTRA_PORT = "extra_port"

        fun start(context: Context, name: String? = null, port: Int? = null, pin: String? = null) {
            val intent = Intent(context, NodeKeepAliveService::class.java).apply {
                name?.let { putExtra(EXTRA_NAME, it) }
                port?.let { putExtra(EXTRA_PORT, it) }
                pin?.let { putExtra(EXTRA_PIN, it) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
