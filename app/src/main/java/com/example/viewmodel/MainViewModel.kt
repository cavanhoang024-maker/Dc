package com.example.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.HydroLinkApp
import com.example.core.DeviceRole
import com.example.core.DiscoveredNode
import com.example.core.MultiTouchFrame
import com.example.core.PointerEventPacket
import com.example.core.ProtocolConstants
import com.example.core.QualityPreset
import com.example.core.RemoteCommands
import com.example.core.AutoUpdateEngine
import com.example.core.AutoUpdateStage
import com.example.core.RemoteUpdateInfo
import com.example.core.RemoteUpdateManager
import com.example.core.StreamQualityConfig
import com.example.core.UpdateCheckResult
import com.example.data.DeviceEntity
import com.example.data.EventLogEntity
import com.example.data.UserPrefs
import com.example.network.DeviceRuntimeState
import com.example.service.NodeKeepAliveService
import com.example.service.NodeRuntimeState
import com.example.service.NodeStatusSnapshot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as HydroLinkApp
    private val prefs = app.preferences
    private val repo = app.repository
    private val fleet = app.fleetClient

    val userPrefs: StateFlow<UserPrefs> = prefs.prefsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = UserPrefs()
    )

    val devices: StateFlow<List<DeviceEntity>> = repo.devices.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = emptyList()
    )

    val logs: StateFlow<List<EventLogEntity>> = repo.logs.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val runtimeStates: StateFlow<Map<Long, DeviceRuntimeState>> = fleet.states
    val discoveredNodes: StateFlow<List<DiscoveredNode>> = fleet.discovered
    val isScanningLan: StateFlow<Boolean> = fleet.isScanningLan
    val nodeStatus: StateFlow<NodeStatusSnapshot> = NodeRuntimeState.status
    val nodePointerEvents = NodeRuntimeState.pointerEvents
    val nodeMultiTouchEvents = NodeRuntimeState.multiTouchEvents

    private val _selectedControlDeviceId = MutableStateFlow<Long?>(null)
    val selectedControlDeviceId: StateFlow<Long?> = _selectedControlDeviceId.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _updateCheckState = MutableStateFlow<UpdateCheckResult?>(null)
    val updateCheckState: StateFlow<UpdateCheckResult?> = _updateCheckState.asStateFlow()

    private val _isCheckingUpdate = MutableStateFlow(false)
    val isCheckingUpdate: StateFlow<Boolean> = _isCheckingUpdate.asStateFlow()

    private val _availableUpdate = MutableStateFlow<RemoteUpdateInfo?>(null)
    val availableUpdate: StateFlow<RemoteUpdateInfo?> = _availableUpdate.asStateFlow()

    private val _autoUpdateStage = MutableStateFlow<AutoUpdateStage?>(null)
    val autoUpdateStage: StateFlow<AutoUpdateStage?> = _autoUpdateStage.asStateFlow()

    init {
        viewModelScope.launch {
            val initialized = prefs.ensureNodeIdentity()
            if (initialized.role == DeviceRole.NODE_B) {
                NodeKeepAliveService.start(
                    context = app,
                    name = initialized.nodeName,
                    port = initialized.nodePort,
                    pin = initialized.nodePin
                )
            }
            if (initialized.autoCheckUpdates && initialized.updateManifestUrl.isNotBlank()) {
                checkRemoteUpdate(initialized.updateManifestUrl, silent = true)
            }
        }
        viewModelScope.launch {
            devices.collect { list ->
                if (userPrefs.value.role == DeviceRole.MASTER_A) {
                    fleet.syncDevices(list)
                }
            }
        }
        viewModelScope.launch {
            userPrefs.collect { p ->
                fleet.setGlobalAutoReconnect(p.autoReconnectEnabled)
                if (p.role == DeviceRole.MASTER_A) {
                    fleet.syncDevices(devices.value)
                }
            }
        }
    }

    fun selectRoleMasterA() {
        viewModelScope.launch {
            prefs.setRole(DeviceRole.MASTER_A)
            repo.log("Hệ thống", "NODE", "Đã kích hoạt chế độ Máy chính A (Điều khiển & Quản lý)")
            fleet.syncDevices(devices.value)
        }
    }

    fun selectRoleNodeB() {
        viewModelScope.launch {
            val identity = prefs.ensureNodeIdentity()
            prefs.setRole(DeviceRole.NODE_B)
            NodeKeepAliveService.start(
                context = app,
                name = identity.nodeName,
                port = identity.nodePort,
                pin = identity.nodePin
            )
            repo.log(identity.nodeName, "SEC", "Đã khóa thiết bị ở chế độ Máy B (Chỉ Máy A có quyền tắt)")
        }
    }

    fun resetRoleFromMasterA() {
        viewModelScope.launch {
            _selectedControlDeviceId.value = null
            prefs.setRole(DeviceRole.UNSELECTED)
        }
    }

    fun openDeviceControl(deviceId: Long) {
        _selectedControlDeviceId.value = deviceId
        fleet.sendCommand(deviceId, RemoteCommands.REQUEST_KEYFRAME)
    }

    fun closeDeviceControl() {
        _selectedControlDeviceId.value = null
    }

    fun addDevice(
        name: String,
        host: String,
        port: Int,
        pin: String,
        groupTag: String
    ) {
        val cleanHost = host.trim()
        val cleanPin = pin.filter { it.isDigit() }.take(6)
        if (cleanHost.isBlank() || cleanPin.length != 6) {
            showBanner("Vui lòng nhập Mã Cloud / IP hợp lệ và mã PIN gồm 6 chữ số")
            return
        }
        val displayAddr = com.example.core.CloudRelayConfig.displayAddress(cleanHost, port.coerceIn(1024, 65535))
        viewModelScope.launch {
            val entity = DeviceEntity(
                name = name.trim().ifBlank { displayAddr },
                host = cleanHost,
                port = port.coerceIn(1024, 65535),
                pin = cleanPin,
                groupTag = groupTag.trim().ifBlank { "Cloud Phone" },
                qualityPresetId = userPrefs.value.defaultQualityPresetId
            )
            repo.addDevice(entity)
            repo.log(entity.name, "NET", "Đã thêm thiết bị B ($displayAddr)")
            showBanner("Đã thêm ${entity.name} — đang kết nối…")
        }
    }

    fun addSelfLoopbackDiagnostic() {
        viewModelScope.launch {
            val identity = prefs.ensureNodeIdentity()
            NodeKeepAliveService.start(
                context = app,
                name = "Loopback • ${identity.nodeName.take(12)}",
                port = identity.nodePort,
                pin = identity.nodePin
            )
            val existing = repo.getAllSnapshot().firstOrNull {
                it.host == "127.0.0.1" && it.port == identity.nodePort
            }
            if (existing == null) {
                val id = repo.addDevice(
                    DeviceEntity(
                        name = "Kiểm tra cục bộ (127.0.0.1)",
                        host = "127.0.0.1",
                        port = identity.nodePort,
                        pin = identity.nodePin,
                        groupTag = "Chẩn đoán",
                        qualityPresetId = QualityPreset.AUTO_ABR.id,
                        pinned = true
                    )
                )
                showBanner("Đã tạo kết nối Loopback thực (TCP 127.0.0.1:${identity.nodePort})")
                _selectedControlDeviceId.value = null
                repo.log("Loopback", "NET", "Mở ServerSocket thật #${id} tại 127.0.0.1:${identity.nodePort}")
            } else {
                fleet.forceReconnect(existing.id)
                showBanner("Đang kết nối lại Loopback cục bộ…")
            }
        }
    }

    fun deleteDevice(deviceId: Long) {
        viewModelScope.launch {
            fleet.disconnectDevice(deviceId)
            repo.deleteById(deviceId)
            if (_selectedControlDeviceId.value == deviceId) {
                _selectedControlDeviceId.value = null
            }
            showBanner("Đã xóa thiết bị khỏi danh sách")
        }
    }

    fun togglePin(device: DeviceEntity) {
        viewModelScope.launch {
            repo.updateDevice(device.copy(pinned = !device.pinned))
        }
    }

    fun forceReconnect(deviceId: Long) {
        fleet.forceReconnect(deviceId)
        showBanner("Đang kết nối lại…")
    }

    fun reconnectAll() {
        fleet.reconnectAllDisconnected()
        showBanner("Đang kích hoạt kết nối lại toàn dàn máy B")
    }

    fun scanLan() {
        fleet.scanLan()
    }

    fun sendQuality(deviceId: Long, config: StreamQualityConfig) {
        fleet.sendQualityConfig(deviceId, config)
    }

    fun sendPointer(deviceId: Long, event: PointerEventPacket) {
        fleet.sendPointer(deviceId, event)
    }

    fun sendMultiTouch(deviceId: Long, frame: MultiTouchFrame) {
        fleet.sendMultiTouch(deviceId, frame)
    }

    fun sendCommand(deviceId: Long, cmd: String, arg: String = "") {
        fleet.sendCommand(deviceId, cmd, arg)
    }

    fun sendBatchCommand(deviceIds: Collection<Long>, cmd: String, arg: String = "") {
        if (deviceIds.isEmpty()) {
            showBanner("Hãy chọn ít nhất 1 thiết bị B")
            return
        }
        val count = fleet.sendBatchCommand(deviceIds, cmd, arg)
        viewModelScope.launch {
            repo.log("Đồng bộ đa B", "CMD", "Đã phát lệnh $cmd tới $count/${deviceIds.size} thiết bị trực tuyến")
        }
        showBanner("Đã gửi lệnh tới $count thiết bị trực tuyến")
    }

    fun sendBatchQuality(deviceIds: Collection<Long>, config: StreamQualityConfig) {
        if (deviceIds.isEmpty()) {
            showBanner("Hãy chọn ít nhất 1 thiết bị B")
            return
        }
        val count = fleet.sendBatchQuality(deviceIds, config)
        showBanner("Đã đồng bộ ${config.resolutionBadge} • ${config.targetFps} FPS tới $count thiết bị")
    }

    fun setGlobalAutoReconnect(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setAutoReconnect(enabled)
            fleet.setGlobalAutoReconnect(enabled)
            repo.log("Hệ thống", "NET", if (enabled) "Đã bật tự động kết nối lại" else "Đã tắt tự động kết nối lại")
        }
    }

    fun setDefaultQualityPreset(preset: QualityPreset) {
        viewModelScope.launch {
            prefs.setDefaultQualityPreset(preset.id)
        }
    }

    fun saveUpdateManifestUrl(url: String) {
        viewModelScope.launch {
            prefs.setUpdateManifestUrl(url)
            showBanner("Đã lưu URL nguồn cập nhật từ xa")
        }
    }

    fun setAutoCheckUpdates(enabled: Boolean) {
        viewModelScope.launch {
            prefs.setAutoCheckUpdates(enabled)
        }
    }

    fun checkRemoteUpdate(overrideUrl: String? = null, silent: Boolean = false) {
        if (_isCheckingUpdate.value) return
        viewModelScope.launch {
            val targetUrl = (overrideUrl ?: userPrefs.value.updateManifestUrl).trim()
            if (targetUrl.isNotBlank()) {
                prefs.setUpdateManifestUrl(targetUrl)
            }
            _isCheckingUpdate.value = true
            val result = RemoteUpdateManager.checkForUpdate(targetUrl)
            _updateCheckState.value = result
            prefs.touchLastUpdateCheck()
            when (result) {
                is UpdateCheckResult.UpdateAvailable -> {
                    _availableUpdate.value = result.info
                    if (userPrefs.value.role == DeviceRole.NODE_B) {
                        NodeRuntimeState.updateStatus { it.copy(pendingUpdate = result.info) }
                    }
                    repo.log("Cập nhật", "NODE", "Phát hiện bản mới v${result.info.latestVersionName} (code ${result.info.latestVersionCode})")
                    if (userPrefs.value.autoCheckUpdates && result.info.downloadUrl.startsWith("https://")) {
                        startAutoInstall(result.info)
                    } else {
                        showBanner("Đã có bản cập nhật mới v${result.info.latestVersionName}")
                    }
                }
                is UpdateCheckResult.UpToDate -> {
                    _availableUpdate.value = null
                    _autoUpdateStage.value = null
                    if (!silent) showBanner("Bạn đang dùng bản mới nhất (${result.currentVersionName})")
                }
                is UpdateCheckResult.NotConfigured -> {
                    if (!silent) showBanner(result.hint)
                }
                is UpdateCheckResult.Failed -> {
                    if (!silent) showBanner(result.error)
                    repo.log("Cập nhật", "NET", result.error, isWarning = true)
                }
            }
            _isCheckingUpdate.value = false
        }
    }

    fun startAutoInstall(info: RemoteUpdateInfo) {
        viewModelScope.launch {
            showBanner("Đang tự động tải & cài đặt v${info.latestVersionName}…")
            AutoUpdateEngine.downloadVerifyAndInstall(
                context = app,
                info = info
            ) { stage ->
                _autoUpdateStage.value = stage
                NodeRuntimeState.updateStatus { st ->
                    when (stage) {
                        is AutoUpdateStage.Downloading -> st.copy(
                            updateInProgress = true,
                            updateProgressPercent = stage.percent,
                            updateStageNote = "Đang tải APK: ${stage.percent}%"
                        )
                        is AutoUpdateStage.Verifying -> st.copy(
                            updateInProgress = true,
                            updateProgressPercent = 100,
                            updateStageNote = "Đang xác minh toàn vẹn SHA-256…"
                        )
                        is AutoUpdateStage.Installing -> st.copy(
                            updateInProgress = true,
                            updateProgressPercent = 100,
                            updateStageNote = "Đang cài đặt tự động…"
                        )
                        is AutoUpdateStage.NeedsInstallPermission -> st.copy(
                            updateInProgress = false,
                            updateStageNote = "Cần cấp quyền cài đặt tự động 1 lần"
                        )
                        is AutoUpdateStage.ReadyToConfirm -> st.copy(
                            updateInProgress = false,
                            updateProgressPercent = 100,
                            updateStageNote = stage.message
                        )
                        is AutoUpdateStage.Error -> st.copy(
                            updateInProgress = false,
                            updateStageNote = stage.reason
                        )
                    }
                }
            }
        }
    }

    fun pushUpdateToAllNodes() {
        val allIds = devices.value.map { it.id }
        if (allIds.isEmpty()) {
            showBanner("Chưa có Máy B nào để gửi thông báo cập nhật")
            return
        }
        val info = _availableUpdate.value
        val manifestUrl = userPrefs.value.updateManifestUrl.trim()
        val count = when {
            info != null -> fleet.sendBatchCommand(allIds, RemoteCommands.PUSH_UPDATE_URL, RemoteUpdateManager.serializeInfo(info))
            manifestUrl.isNotBlank() -> fleet.sendBatchCommand(allIds, RemoteCommands.CHECK_UPDATE, manifestUrl)
            else -> {
                showBanner("Hãy nhập URL version.json trước khi đẩy cập nhật")
                return
            }
        }
        showBanner("Đã gửi lệnh cập nhật từ xa tới $count/${allIds.size} Máy B trực tuyến")
    }

    fun clearLogs() {
        viewModelScope.launch {
            repo.clearLogs()
        }
    }

    fun showBanner(msg: String) {
        _statusBanner.value = msg
    }

    fun consumeBanner() {
        _statusBanner.value = null
    }

    override fun onCleared() {
        viewModelScope.launch {
            fleet.clear()
        }
        super.onCleared()
    }
}
