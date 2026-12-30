package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import com.example.MainActivity

/**
 * Receives result callbacks from Android's official PackageInstaller session commit.
 * - STATUS_PENDING_USER_ACTION: launches the OS install confirmation prompt immediately
 *   (skipped automatically by Android 12+ on Device Owner / managed cloud phones).
 * - STATUS_SUCCESS: records completion; BootCompletedReceiver (MY_PACKAGE_REPLACED) automatically
 *   restarts NodeKeepAliveService 24/7.
 */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()

        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    try {
                        context.startActivity(confirmIntent)
                        NodeRuntimeState.updateStatus {
                            it.copy(
                                updateProgressPercent = 100,
                                updateStageNote = "Đã tải xong • Chờ xác nhận cập nhật từ hệ thống"
                            )
                        }
                    } catch (e: Exception) {
                        NodeRuntimeState.updateStatus {
                            it.copy(
                                updateInProgress = false,
                                updateStageNote = "Không thể mở hộp cài đặt: ${e.message}"
                            )
                        }
                    }
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                NodeRuntimeState.updateStatus {
                    it.copy(
                        updateInProgress = false,
                        updateProgressPercent = 100,
                        pendingUpdate = null,
                        updateStageNote = "Cập nhật thành công — đang khởi động lại…"
                    )
                }
                val restartIntent = Intent(context, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                try {
                    context.startActivity(restartIntent)
                } catch (_: Exception) {
                }
            }

            else -> {
                val readable = if (message.isNotBlank()) message else "Mã lỗi $status"
                NodeRuntimeState.updateStatus {
                    it.copy(
                        updateInProgress = false,
                        updateProgressPercent = 0,
                        updateStageNote = "Cài đặt thất bại: $readable"
                    )
                }
            }
        }
    }
}
