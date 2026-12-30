package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.core.DeviceRole
import com.example.data.AppPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Automatically resumes Device B's 24/7 NodeKeepAliveService after device reboot or app update
 * when locked in Role B.
 */
class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val prefs = AppPreferences(context.applicationContext).snapshot()
                if (prefs.role == DeviceRole.NODE_B) {
                    NodeKeepAliveService.start(
                        context = context.applicationContext,
                        name = prefs.nodeName,
                        port = prefs.nodePort,
                        pin = prefs.nodePin
                    )
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
