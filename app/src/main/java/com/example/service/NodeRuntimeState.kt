package com.example.service

import com.example.core.DeviceTelemetry
import com.example.core.PointerEventPacket
import com.example.core.ProtocolConstants
import com.example.core.StreamQualityConfig
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class EncodedFrame(
    val width: Int,
    val height: Int,
    val jpegBytes: ByteArray,
    val timestampMs: Long
)

data class NodeStatusSnapshot(
    val serviceRunning: Boolean = false,
    val listenPort: Int = ProtocolConstants.DEFAULT_PORT,
    val localIp: String = "0.0.0.0",
    val nodeName: String = "",
    val pairingPin: String = "",
    val connectedMasters: Int = 0,
    val activeMasterIps: List<String> = emptyList(),
    val screenSharingActive: Boolean = false,
    val keepScreenOn: Boolean = true,
    val uptimeSeconds: Long = 0L,
    val qualityConfig: StreamQualityConfig = StreamQualityConfig(),
    val actualFps: Int = 0,
    val encodedKbps: Int = 0,
    val lastCommandNote: String = "Sẵn sàng nhận kết nối từ Máy A",
    val lastPointerNote: String = "",
    val lastTelemetry: DeviceTelemetry = DeviceTelemetry(),
    val remoteUnlockedSignal: Long = 0L,
    val pendingUpdate: com.example.core.RemoteUpdateInfo? = null,
    val updateInProgress: Boolean = false,
    val updateProgressPercent: Int = 0,
    val updateStageNote: String = ""
)

/**
 * Thread-safe process bridge for Node B's 24/7 keep-alive service, screen capture engine,
 * and minimal locked UI. Uses DROP_OLDEST backpressure so frames never queue up or lag.
 */
object NodeRuntimeState {
    private val _status = MutableStateFlow(NodeStatusSnapshot())
    val status: StateFlow<NodeStatusSnapshot> = _status.asStateFlow()

    private val _frames = MutableSharedFlow<EncodedFrame>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val frames: SharedFlow<EncodedFrame> = _frames.asSharedFlow()

    private val _pointerEvents = MutableSharedFlow<PointerEventPacket>(
        replay = 0,
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val pointerEvents: SharedFlow<PointerEventPacket> = _pointerEvents.asSharedFlow()

    private val _stopStreamRequests = MutableSharedFlow<Unit>(
        replay = 0,
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val stopStreamRequests: SharedFlow<Unit> = _stopStreamRequests.asSharedFlow()

    fun updateStatus(transform: (NodeStatusSnapshot) -> NodeStatusSnapshot) {
        _status.update(transform)
    }

    fun emitFrame(frame: EncodedFrame) {
        _frames.tryEmit(frame)
    }

    fun emitPointer(event: PointerEventPacket) {
        _pointerEvents.tryEmit(event)
    }

    fun requestStopScreenStream() {
        _stopStreamRequests.tryEmit(Unit)
    }

    fun markRemoteUnlocked() {
        _status.update {
            it.copy(
                remoteUnlockedSignal = System.currentTimeMillis(),
                lastCommandNote = "Máy A đã mở khóa và tắt chế độ Máy B"
            )
        }
    }
}
