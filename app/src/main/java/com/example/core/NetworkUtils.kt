package com.example.core

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlin.math.min
import kotlin.random.Random

object NetworkUtils {

    fun getLocalIpv4(): String {
        return try {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            var candidate = "127.0.0.1"
            for (nif in interfaces) {
                if (!nif.isUp || nif.isLoopback) continue
                val addrs = nif.inetAddresses.toList()
                for (addr in addrs) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress ?: continue
                        if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) {
                            return ip
                        }
                        candidate = ip
                    }
                }
            }
            candidate
        } catch (_: Exception) {
            "127.0.0.1"
        }
    }

    fun getBroadcastAddress(): String {
        val localIp = getLocalIpv4()
        val parts = localIp.split(".")
        return if (parts.size == 4 && localIp != "127.0.0.1") {
            "${parts[0]}.${parts[1]}.${parts[2]}.255"
        } else {
            "255.255.255.255"
        }
    }

    fun computeBackoffDelayMs(attempt: Int, baseMs: Long = 500L, maxMs: Long = 15_000L): Long {
        val exp = min(attempt, 6)
        val raw = (baseMs * (1L shl exp)).coerceAtMost(maxMs)
        val jitter = Random.nextLong(0L, (raw / 4L).coerceAtLeast(1L))
        return (raw + jitter).coerceAtMost(maxMs)
    }

    fun registerNetworkCallback(
        context: Context,
        onAvailable: () -> Unit,
        onLost: () -> Unit
    ): (() -> Unit)? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                onAvailable()
            }

            override fun onLost(network: Network) {
                onLost()
            }
        }
        return try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(request, callback)
            val unregister: () -> Unit = {
                try {
                    cm.unregisterNetworkCallback(callback)
                } catch (_: Exception) {
                }
            }
            unregister
        } catch (_: Exception) {
            null
        }
    }

    fun collectTelemetry(
        context: Context,
        nodeName: String,
        uptimeSeconds: Long,
        screenSharingActive: Boolean,
        screenWidth: Int,
        screenHeight: Int,
        actualFps: Int,
        encodedKbps: Int,
        keepScreenOn: Boolean,
        activeMasters: Int,
        lastPointerNote: String
    ): DeviceTelemetry {
        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val batteryPercent = if (level >= 0 && scale > 0) (level * 100 / scale) else -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val ramFreeMb = (memInfo.availMem / (1024L * 1024L)).toInt()
        val ramTotalMb = (memInfo.totalMem / (1024L * 1024L)).toInt()

        val storageFreeGb = try {
            val stat = StatFs(Environment.getDataDirectory().path)
            (stat.availableBytes / (1024f * 1024f * 1024f))
        } catch (_: Exception) {
            0f
        }

        val wifiRssi = try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            @Suppress("DEPRECATION")
            wm?.connectionInfo?.rssi ?: 0
        } catch (_: Exception) {
            0
        }

        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val volMax = audio?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15
        val volCur = audio?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 7
        val volPct = if (volMax > 0) (volCur * 100 / volMax) else 0

        return DeviceTelemetry(
            deviceName = nodeName,
            modelName = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}",
            androidVersion = "Android ${Build.VERSION.RELEASE}",
            batteryPercent = batteryPercent,
            isCharging = isCharging,
            ramFreeMb = ramFreeMb,
            ramTotalMb = ramTotalMb,
            storageFreeGb = storageFreeGb,
            wifiRssiDbm = wifiRssi,
            uptimeSeconds = uptimeSeconds,
            screenSharingActive = screenSharingActive,
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            actualFps = actualFps,
            encodedKbps = encodedKbps,
            keepScreenOn = keepScreenOn,
            volumePercent = volPct,
            localIp = getLocalIpv4(),
            activeMasters = activeMasters,
            lastPointerNote = lastPointerNote,
            timestampMs = System.currentTimeMillis()
        )
    }

    fun formatUptime(seconds: Long): String {
        val d = seconds / 86400
        val h = (seconds % 86400) / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return when {
            d > 0 -> "${d}n ${h}g ${m}p"
            h > 0 -> "${h}g ${m}p ${s}s"
            m > 0 -> "${m}p ${s}s"
            else -> "${s}s"
        }
    }
}
