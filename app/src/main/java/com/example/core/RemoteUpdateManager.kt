package com.example.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.example.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

data class RemoteUpdateInfo(
    val latestVersionCode: Int,
    val latestVersionName: String,
    val downloadUrl: String,
    val releaseNotes: String,
    val publishedAt: String = "",
    val mandatory: Boolean = false,
    val sha256: String = ""
) {
    val isNewerThanCurrent: Boolean
        get() = latestVersionCode > BuildConfig.VERSION_CODE
}

sealed class UpdateCheckResult {
    data class UpdateAvailable(val info: RemoteUpdateInfo) : UpdateCheckResult()
    data class UpToDate(val currentVersionName: String, val remoteVersionCode: Int) : UpdateCheckResult()
    data class NotConfigured(val hint: String) : UpdateCheckResult()
    data class Failed(val error: String) : UpdateCheckResult()
}

/**
 * Ultra-lightweight, Play-policy-compliant remote update checker using JDK HttpURLConnection.
 * Reads a standard JSON manifest hosted on your distribution URL (e.g. Cloud Studio / GitHub Releases / HTTPS host):
 * {
 *   "versionCode": 2,
 *   "versionName": "1.1.0",
 *   "downloadUrl": "https://example.com/hydrolink-release",
 *   "releaseNotes": "Tối ưu độ trễ, nâng cấp kính trong suốt",
 *   "mandatory": false,
 *   "publishedAt": "2026-12-30"
 * }
 *
 * Opens the release URL via zero-permission Intent.ACTION_VIEW (no REQUEST_INSTALL_PACKAGES or DCL).
 */
object RemoteUpdateManager {

    const val EXAMPLE_MANIFEST_JSON = """{
  "versionCode": 2,
  "versionName": "1.1.0",
  "downloadUrl": "https://your-host.example/hydrolink-v1.1.0.apk",
  "releaseNotes": "Tự động cập nhật APK mới",
  "sha256": "",
  "mandatory": true
}"""

    suspend fun checkForUpdate(manifestUrl: String): UpdateCheckResult = withContext(Dispatchers.IO) {
        val cleanUrl = manifestUrl.trim()
        if (cleanUrl.isBlank()) {
            return@withContext UpdateCheckResult.NotConfigured(
                "Chưa đặt URL manifest cập nhật (version.json)."
            )
        }
        if (!cleanUrl.startsWith("https://") && !cleanUrl.startsWith("http://")) {
            return@withContext UpdateCheckResult.Failed("URL manifest phải bắt đầu bằng https:// hoặc http://")
        }

        var conn: HttpURLConnection? = null
        try {
            val url = URL(cleanUrl)
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6000
                readTimeout = 6000
                useCaches = false
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Cache-Control", "no-cache")
            }

            val code = conn.responseCode
            if (code !in 200..299) {
                return@withContext UpdateCheckResult.Failed("Máy chủ trả mã HTTP $code")
            }

            val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
            val json = JSONObject(body)
            val remoteCode = json.optInt("versionCode", 0)
            val remoteName = json.optString("versionName", "1.0")
            val dlUrl = json.optString("downloadUrl", "").trim()
            val notes = json.optString("releaseNotes", "Đã có phiên bản mới.")
            val published = json.optString("publishedAt", "")
            val mandatory = json.optBoolean("mandatory", false)
            val sha256 = json.optString("sha256", "").trim()

            if (remoteCode <= 0 || dlUrl.isBlank()) {
                return@withContext UpdateCheckResult.Failed("Manifest thiếu versionCode hoặc downloadUrl hợp lệ")
            }

            val info = RemoteUpdateInfo(
                latestVersionCode = remoteCode,
                latestVersionName = remoteName,
                downloadUrl = dlUrl,
                releaseNotes = notes,
                publishedAt = published,
                mandatory = mandatory,
                sha256 = sha256
            )
            if (info.isNewerThanCurrent) {
                UpdateCheckResult.UpdateAvailable(info)
            } else {
                UpdateCheckResult.UpToDate(BuildConfig.VERSION_NAME, remoteCode)
            }
        } catch (e: Exception) {
            UpdateCheckResult.Failed("Không thể kiểm tra cập nhật: ${e.message ?: "Lỗi mạng"}")
        } finally {
            conn?.disconnect()
        }
    }

    fun openUpdateUrl(context: Context, url: String): Boolean {
        val safe = url.trim()
        if (!safe.startsWith("https://") && !safe.startsWith("http://")) return false
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safe)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun serializeInfo(info: RemoteUpdateInfo): String = JSONObject().apply {
        put("versionCode", info.latestVersionCode)
        put("versionName", info.latestVersionName)
        put("downloadUrl", info.downloadUrl)
        put("releaseNotes", info.releaseNotes)
        put("publishedAt", info.publishedAt)
        put("mandatory", info.mandatory)
        put("sha256", info.sha256)
    }.toString()

    fun deserializeInfo(raw: String): RemoteUpdateInfo? = try {
        val j = JSONObject(raw)
        val url = j.optString("downloadUrl", "").trim()
        val code = j.optInt("versionCode", 0)
        if (code <= 0 || url.isBlank()) null else RemoteUpdateInfo(
            latestVersionCode = code,
            latestVersionName = j.optString("versionName", "1.0"),
            downloadUrl = url,
            releaseNotes = j.optString("releaseNotes", ""),
            publishedAt = j.optString("publishedAt", ""),
            mandatory = j.optBoolean("mandatory", false),
            sha256 = j.optString("sha256", "")
        )
    } catch (_: Exception) {
        null
    }
}
