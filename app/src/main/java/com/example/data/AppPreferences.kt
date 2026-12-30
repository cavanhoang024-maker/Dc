package com.example.data

import android.content.Context
import android.os.Build
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.core.DeviceRole
import com.example.core.ProtocolConstants
import com.example.core.QualityPreset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlin.random.Random

private val Context.appDataStore by preferencesDataStore(name = "hydrolink_prefs")

data class UserPrefs(
    val role: DeviceRole = DeviceRole.UNSELECTED,
    val nodeName: String = "",
    val nodePin: String = "",
    val nodePort: Int = ProtocolConstants.DEFAULT_PORT,
    val cloudRoomCode: String = "",
    val defaultQualityPresetId: String = QualityPreset.AUTO_ABR.id,
    val autoReconnectEnabled: Boolean = true,
    val keepScreenOnNodeB: Boolean = true,
    val updateManifestUrl: String = "",
    val autoCheckUpdates: Boolean = true,
    val lastUpdateCheckMs: Long = 0L
)

class AppPreferences(private val context: Context) {

    private object Keys {
        val ROLE = stringPreferencesKey("role")
        val NODE_NAME = stringPreferencesKey("node_name")
        val NODE_PIN = stringPreferencesKey("node_pin")
        val NODE_PORT = intPreferencesKey("node_port")
        val CLOUD_ROOM_CODE = stringPreferencesKey("cloud_room_code")
        val DEFAULT_PRESET = stringPreferencesKey("default_preset")
        val AUTO_RECONNECT = booleanPreferencesKey("auto_reconnect")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val UPDATE_MANIFEST_URL = stringPreferencesKey("update_manifest_url")
        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        val LAST_UPDATE_CHECK_MS = androidx.datastore.preferences.core.longPreferencesKey("last_update_check_ms")
    }

    val prefsFlow: Flow<UserPrefs> = context.appDataStore.data.map { p ->
        val defaultName = "${Build.MODEL.take(16)}"
        UserPrefs(
            role = DeviceRole.fromKey(p[Keys.ROLE]),
            nodeName = p[Keys.NODE_NAME] ?: defaultName,
            nodePin = p[Keys.NODE_PIN] ?: "",
            nodePort = p[Keys.NODE_PORT] ?: ProtocolConstants.DEFAULT_PORT,
            cloudRoomCode = p[Keys.CLOUD_ROOM_CODE] ?: "",
            defaultQualityPresetId = p[Keys.DEFAULT_PRESET] ?: QualityPreset.AUTO_ABR.id,
            autoReconnectEnabled = p[Keys.AUTO_RECONNECT] ?: true,
            keepScreenOnNodeB = p[Keys.KEEP_SCREEN_ON] ?: true,
            updateManifestUrl = p[Keys.UPDATE_MANIFEST_URL] ?: "",
            autoCheckUpdates = p[Keys.AUTO_CHECK_UPDATES] ?: true,
            lastUpdateCheckMs = p[Keys.LAST_UPDATE_CHECK_MS] ?: 0L
        )
    }

    suspend fun ensureNodeIdentity(): UserPrefs {
        val current = prefsFlow.first()
        if (current.nodePin.length == 6 && current.nodeName.isNotBlank() && current.cloudRoomCode.length == 6) {
            return current
        }
        val newPin = if (current.nodePin.length == 6) current.nodePin else "%06d".format(Random.nextInt(100_000, 999_999))
        val newRoom = if (current.cloudRoomCode.length == 6) current.cloudRoomCode else "%06d".format(Random.nextInt(100_000, 999_999))
        val newName = current.nodeName.ifBlank { Build.MODEL.take(18) }
        context.appDataStore.edit { p ->
            p[Keys.NODE_PIN] = newPin
            p[Keys.CLOUD_ROOM_CODE] = newRoom
            p[Keys.NODE_NAME] = newName
            if (p[Keys.NODE_PORT] == null) {
                p[Keys.NODE_PORT] = ProtocolConstants.DEFAULT_PORT
            }
        }
        return prefsFlow.first()
    }

    suspend fun setRole(role: DeviceRole) {
        context.appDataStore.edit { p ->
            p[Keys.ROLE] = role.key
        }
    }

    suspend fun updateNodeSettings(name: String, port: Int, pin: String) {
        context.appDataStore.edit { p ->
            p[Keys.NODE_NAME] = name.trim().ifBlank { Build.MODEL.take(18) }
            p[Keys.NODE_PORT] = port.coerceIn(1024, 65535)
            p[Keys.NODE_PIN] = pin.filter { it.isDigit() }.take(6).padStart(6, '0')
        }
    }

    suspend fun setDefaultQualityPreset(presetId: String) {
        context.appDataStore.edit { p ->
            p[Keys.DEFAULT_PRESET] = presetId
        }
    }

    suspend fun setAutoReconnect(enabled: Boolean) {
        context.appDataStore.edit { p ->
            p[Keys.AUTO_RECONNECT] = enabled
        }
    }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        context.appDataStore.edit { p ->
            p[Keys.KEEP_SCREEN_ON] = enabled
        }
    }

    suspend fun setUpdateManifestUrl(url: String) {
        context.appDataStore.edit { p ->
            p[Keys.UPDATE_MANIFEST_URL] = url.trim()
        }
    }

    suspend fun setAutoCheckUpdates(enabled: Boolean) {
        context.appDataStore.edit { p ->
            p[Keys.AUTO_CHECK_UPDATES] = enabled
        }
    }

    suspend fun touchLastUpdateCheck(timestampMs: Long = System.currentTimeMillis()) {
        context.appDataStore.edit { p ->
            p[Keys.LAST_UPDATE_CHECK_MS] = timestampMs
        }
    }

    suspend fun snapshot(): UserPrefs = prefsFlow.first()
}
