package com.example

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.DeviceRole
import com.example.service.ScreenStreamService
import com.example.ui.RoleSelectionScreen
import com.example.ui.master.DeviceControlScreen
import com.example.ui.master.MasterDashboardScreen
import com.example.ui.node.NodeBMinimalScreen
import com.example.ui.theme.HydroLinkTheme
import com.example.viewmodel.MainViewModel

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            HydroLinkTheme {
                val prefs by viewModel.userPrefs.collectAsStateWithLifecycle()
                val devices by viewModel.devices.collectAsStateWithLifecycle()
                val runtimeStates by viewModel.runtimeStates.collectAsStateWithLifecycle()
                val logs by viewModel.logs.collectAsStateWithLifecycle()
                val discovered by viewModel.discoveredNodes.collectAsStateWithLifecycle()
                val isScanning by viewModel.isScanningLan.collectAsStateWithLifecycle()
                val nodeStatus by viewModel.nodeStatus.collectAsStateWithLifecycle()
                val controlDeviceId by viewModel.selectedControlDeviceId.collectAsStateWithLifecycle()
                val banner by viewModel.statusBanner.collectAsStateWithLifecycle()
                val availableUpdate by viewModel.availableUpdate.collectAsStateWithLifecycle()
                val updateCheckState by viewModel.updateCheckState.collectAsStateWithLifecycle()
                val autoUpdateStage by viewModel.autoUpdateStage.collectAsStateWithLifecycle()
                val isCheckingUpdate by viewModel.isCheckingUpdate.collectAsStateWithLifecycle()

                val notifPermissionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.RequestPermission(),
                    onResult = { }
                )

                val mediaProjectionLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.StartActivityForResult(),
                    onResult = { result ->
                        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                            ScreenStreamService.start(
                                context = this@MainActivity,
                                resultCode = result.resultCode,
                                data = result.data!!
                            )
                        }
                    }
                )

                // Request POST_NOTIFICATIONS cleanly on Android 13+ for 24/7 foreground service status
                LaunchedEffect(prefs.role) {
                    if (prefs.role == DeviceRole.NODE_B && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        val granted = ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.POST_NOTIFICATIONS
                        ) == PackageManager.PERMISSION_GRANTED
                        if (!granted) {
                            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                }

                val controlDevice = controlDeviceId?.let { id -> devices.firstOrNull { it.id == id } }

                AnimatedContent(
                    targetState = Triple(prefs.role, controlDevice != null, controlDeviceId),
                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                    label = "rootRoleRouter"
                ) { (role, inControl, activeId) ->
                    when {
                        role == DeviceRole.UNSELECTED -> {
                            RoleSelectionScreen(
                                onChooseMasterA = viewModel::selectRoleMasterA,
                                onChooseNodeB = viewModel::selectRoleNodeB
                            )
                        }

                        role == DeviceRole.NODE_B -> {
                            NodeBMinimalScreen(
                                status = nodeStatus,
                                pointerEvents = viewModel.nodePointerEvents,
                                multiTouchEvents = viewModel.nodeMultiTouchEvents,
                                onRequestScreenCapture = {
                                    val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                    mediaProjectionLauncher.launch(mpm.createScreenCaptureIntent())
                                },
                                onRequestScreenPinning = {
                                    try {
                                        startLockTask()
                                    } catch (_: Exception) {
                                    }
                                }
                            )
                        }

                        inControl && activeId != null && devices.any { it.id == activeId } -> {
                            val dev = devices.first { it.id == activeId }
                            val st = runtimeStates[dev.id] ?: com.example.network.DeviceRuntimeState(dev.id)
                            DeviceControlScreen(
                                device = dev,
                                state = st,
                                onBack = viewModel::closeDeviceControl,
                                onReconnect = { viewModel.forceReconnect(dev.id) },
                                onQualityChange = { cfg -> viewModel.sendQuality(dev.id, cfg) },
                                onPointer = { evt -> viewModel.sendPointer(dev.id, evt) },
                                onMultiTouch = { frame -> viewModel.sendMultiTouch(dev.id, frame) },
                                onCommand = { cmd, arg -> viewModel.sendCommand(dev.id, cmd, arg) }
                            )
                        }

                        else -> {
                            MasterDashboardScreen(
                                prefs = prefs,
                                devices = devices,
                                runtimeStates = runtimeStates,
                                logs = logs,
                                discoveredNodes = discovered,
                                isScanningLan = isScanning,
                                bannerMessage = banner,
                                availableUpdate = availableUpdate,
                                updateCheckState = updateCheckState,
                                autoUpdateStage = autoUpdateStage,
                                isCheckingUpdate = isCheckingUpdate,
                                onConsumeBanner = viewModel::consumeBanner,
                                onOpenControl = viewModel::openDeviceControl,
                                onAddDevice = viewModel::addDevice,
                                onDeleteDevice = viewModel::deleteDevice,
                                onTogglePin = viewModel::togglePin,
                                onForceReconnect = viewModel::forceReconnect,
                                onReconnectAll = viewModel::reconnectAll,
                                onScanLan = viewModel::scanLan,
                                onAddSelfLoopback = viewModel::addSelfLoopbackDiagnostic,
                                onBatchCommand = viewModel::sendBatchCommand,
                                onBatchQuality = viewModel::sendBatchQuality,
                                onToggleAutoReconnect = viewModel::setGlobalAutoReconnect,
                                onSetDefaultPreset = viewModel::setDefaultQualityPreset,
                                onSaveUpdateManifestUrl = viewModel::saveUpdateManifestUrl,
                                onToggleAutoCheckUpdates = viewModel::setAutoCheckUpdates,
                                onCheckRemoteUpdate = { url -> viewModel.checkRemoteUpdate(url, silent = false) },
                                onStartAutoInstall = viewModel::startAutoInstall,
                                onPushUpdateToAllNodes = viewModel::pushUpdateToAllNodes,
                                onClearLogs = viewModel::clearLogs,
                                onSwitchRole = viewModel::resetRoleFromMasterA
                            )
                        }
                    }
                }
            }
        }
    }
}
