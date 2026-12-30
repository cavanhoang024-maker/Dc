package com.example.data

import kotlinx.coroutines.flow.Flow

class DeviceRepository(private val dao: DeviceDao) {
    val devices: Flow<List<DeviceEntity>> = dao.observeAllDevices()
    val logs: Flow<List<EventLogEntity>> = dao.observeRecentLogs()

    suspend fun getAllSnapshot(): List<DeviceEntity> = dao.getAllDevicesSnapshot()

    suspend fun getById(id: Long): DeviceEntity? = dao.getDeviceById(id)

    suspend fun addDevice(device: DeviceEntity): Long = dao.insertDevice(device)

    suspend fun updateDevice(device: DeviceEntity) = dao.updateDevice(device)

    suspend fun deleteById(id: Long) = dao.deleteDeviceById(id)

    suspend fun touchLastSeen(id: Long, timestampMs: Long) = dao.touchLastSeen(id, timestampMs)

    suspend fun updatePreset(id: Long, presetId: String) = dao.updateQualityPreset(id, presetId)

    suspend fun log(
        deviceName: String,
        category: String,
        message: String,
        isWarning: Boolean = false
    ) {
        dao.insertLog(
            EventLogEntity(
                deviceName = deviceName,
                category = category,
                message = message,
                isWarning = isWarning
            )
        )
        dao.pruneOldLogs()
    }

    suspend fun clearLogs() = dao.clearLogs()
}
