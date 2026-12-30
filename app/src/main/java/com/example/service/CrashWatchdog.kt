package com.example.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import com.example.core.DeviceRole
import com.example.data.AppPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Multi-layer 24/7 persistence watchdog (NO root, NO Shizuku):
 * - Schedules an inexact/idle-safe AlarmManager pulse every 5 minutes.
 * - Installs UncaughtExceptionHandler so sudden crashes automatically schedule restart in 1.5s.
 */
object CrashWatchdog {

    private const val REQ_CODE_WATCHDOG = 24701
    private const val REQ_CODE_CRASH_RESTART = 24702

    fun installUncaughtHandler(context: Context) {
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                scheduleImmediateRestart(appContext, delayMs = 1500L)
            } catch (_: Exception) {
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun schedulePeriodicWatchdog(context: Context, intervalMs: Long = 5 * 60_000L) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, WatchdogReceiver::class.java).apply {
            action = WatchdogReceiver.ACTION_WATCHDOG_PULSE
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pending = PendingIntent.getBroadcast(context, REQ_CODE_WATCHDOG, intent, flags)
        val triggerAt = SystemClock.elapsedRealtime() + intervalMs
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
            } else {
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
            }
        } catch (_: Exception) {
        }
    }

    fun scheduleImmediateRestart(context: Context, delayMs: Long = 1500L) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, WatchdogReceiver::class.java).apply {
            action = WatchdogReceiver.ACTION_CRASH_RESTART
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val pending = PendingIntent.getBroadcast(context, REQ_CODE_CRASH_RESTART, intent, flags)
        val triggerAt = SystemClock.elapsedRealtime() + delayMs
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
            } else {
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pending)
            }
        } catch (_: Exception) {
        }
    }

    fun cancelWatchdog(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, WatchdogReceiver::class.java).apply {
            action = WatchdogReceiver.ACTION_WATCHDOG_PULSE
        }
        val pending = PendingIntent.getBroadcast(
            context, REQ_CODE_WATCHDOG, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            am.cancel(pending)
        } catch (_: Exception) {
        }
    }
}

class WatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val prefs = AppPreferences(appContext).snapshot()
                if (prefs.role == DeviceRole.NODE_B) {
                    if (!NodeRuntimeState.status.value.serviceRunning) {
                        NodeKeepAliveService.start(
                            context = appContext,
                            name = prefs.nodeName,
                            port = prefs.nodePort,
                            pin = prefs.nodePin
                        )
                    }
                    CrashWatchdog.schedulePeriodicWatchdog(appContext)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_WATCHDOG_PULSE = "com.example.hydrolink.WATCHDOG_PULSE"
        const val ACTION_CRASH_RESTART = "com.example.hydrolink.CRASH_RESTART"
    }
}
