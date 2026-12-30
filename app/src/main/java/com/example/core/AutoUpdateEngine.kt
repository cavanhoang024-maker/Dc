package com.example.core

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.example.service.UpdateInstallReceiver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

sealed class AutoUpdateStage {
    data class Downloading(val percent: Int) : AutoUpdateStage()
    data object Verifying : AutoUpdateStage()
    data object Installing : AutoUpdateStage()
    data object NeedsInstallPermission : AutoUpdateStage()
    data class ReadyToConfirm(val message: String) : AutoUpdateStage()
    data class Error(val reason: String) : AutoUpdateStage()
}

/**
 * Automatic APK download, optional SHA-256 verification, and Android PackageInstaller commit engine.
 * - Uses USER_ACTION_NOT_REQUIRED on Android 12+ so managed/Device-Owner cloud phones install silently with zero taps.
 * - On standard devices, automatically downloads, verifies integrity, and triggers the OS update commit directly
 *   (no browser, no file manager, no manual download needed).
 */
object AutoUpdateEngine {

    fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openInstallUnknownAppsSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(intent)
            } catch (_: Exception) {
            }
        }
    }

    suspend fun downloadVerifyAndInstall(
        context: Context,
        info: RemoteUpdateInfo,
        onStage: (AutoUpdateStage) -> Unit
    ): AutoUpdateStage = withContext(Dispatchers.IO) {
        val url = info.downloadUrl.trim()
        if (!url.startsWith("https://")) {
            val err = AutoUpdateStage.Error("Chỉ hỗ trợ tải APK tự động qua HTTPS an toàn.")
            onStage(err)
            return@withContext err
        }

        if (!canRequestPackageInstalls(context)) {
            onStage(AutoUpdateStage.NeedsInstallPermission)
            return@withContext AutoUpdateStage.NeedsInstallPermission
        }

        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val apkFile = File(updatesDir, "hydrolink_v${info.latestVersionCode}.apk")

        var conn: HttpURLConnection? = null
        try {
            onStage(AutoUpdateStage.Downloading(0))
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 10_000
                readTimeout = 25_000
                requestMethod = "GET"
                useCaches = false
                setRequestProperty("Cache-Control", "no-cache")
            }

            val code = conn.responseCode
            if (code !in 200..299) {
                val err = AutoUpdateStage.Error("Không tải được APK (HTTP $code)")
                onStage(err)
                return@withContext err
            }

            val totalBytes = conn.contentLengthLong.coerceAtLeast(0L)
            var downloaded = 0L
            var lastReportedPct = -1

            conn.inputStream.use { input ->
                FileOutputStream(apkFile).use { output ->
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        downloaded += read
                        if (totalBytes > 0L) {
                            val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 99)
                            if (pct != lastReportedPct && (pct % 5 == 0 || pct == 99)) {
                                lastReportedPct = pct
                                onStage(AutoUpdateStage.Downloading(pct))
                            }
                        }
                    }
                    output.flush()
                }
            }

            if (!apkFile.exists() || apkFile.length() < 1024L) {
                val err = AutoUpdateStage.Error("Tệp APK tải về không hợp lệ hoặc bị rỗng.")
                onStage(err)
                return@withContext err
            }

            // Optional SHA-256 verification for tamper protection
            val expectedSha = info.sha256.trim().lowercase()
            if (expectedSha.isNotBlank()) {
                onStage(AutoUpdateStage.Verifying)
                val actualSha = computeSha256(apkFile).lowercase()
                if (actualSha != expectedSha) {
                    apkFile.delete()
                    val err = AutoUpdateStage.Error("Sai mã kiểm tra SHA-256 — đã hủy cài đặt để bảo vệ máy.")
                    onStage(err)
                    return@withContext err
                }
            }

            onStage(AutoUpdateStage.Installing)
            val committed = commitPackageInstallerSession(context, apkFile, info.latestVersionCode)
            if (committed) {
                val ready = AutoUpdateStage.ReadyToConfirm(
                    "Đang áp dụng bản cập nhật v${info.latestVersionName}…"
                )
                onStage(ready)
                ready
            } else {
                val err = AutoUpdateStage.Error("Không thể khởi tạo phiên cài đặt PackageInstaller.")
                onStage(err)
                err
            }
        } catch (e: Exception) {
            val err = AutoUpdateStage.Error("Lỗi tự cập nhật: ${e.message ?: "Không xác định"}")
            onStage(err)
            err
        } finally {
            conn?.disconnect()
        }
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { fis ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun commitPackageInstallerSession(
        context: Context,
        apkFile: File,
        versionCode: Int
    ): Boolean {
        return try {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    setRequestUpdateOwnership(true)
                }
            }
            val sessionId = installer.createSession(params)
            val session = installer.openSession(sessionId)
            session.use { s ->
                s.openWrite("hydrolink_$versionCode.apk", 0, apkFile.length()).use { out ->
                    FileInputStream(apkFile).use { input ->
                        input.copyTo(out, bufferSize = 32 * 1024)
                    }
                    s.fsync(out)
                }

                val receiverIntent = Intent(context, UpdateInstallReceiver::class.java)
                val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                } else {
                    PendingIntent.FLAG_UPDATE_CURRENT
                }
                val pendingIntent = PendingIntent.getBroadcast(
                    context,
                    sessionId,
                    receiverIntent,
                    flags
                )
                s.commit(pendingIntent.intentSender)
            }
            true
        } catch (_: Exception) {
            false
        }
    }
}
