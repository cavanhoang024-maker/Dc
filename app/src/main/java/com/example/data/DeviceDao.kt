package com.example.data

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface DeviceDao {
    @Query("SELECT * FROM devices ORDER BY pinned DESC, createdAt ASC")
    fun observeAllDevices(): Flow<List<DeviceEntity>>

    @Query("SELECT * FROM devices ORDER BY pinned DESC, createdAt ASC")
    suspend fun getAllDevicesSnapshot(): List<DeviceEntity>

    @Query("SELECT * FROM devices WHERE id = :id LIMIT 1")
    suspend fun getDeviceById(id: Long): DeviceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertDevice(device: DeviceEntity): Long

    @Update
    suspend fun updateDevice(device: DeviceEntity)

    @Delete
    suspend fun deleteDevice(device: DeviceEntity)

    @Query("DELETE FROM devices WHERE id = :id")
    suspend fun deleteDeviceById(id: Long)

    @Query("UPDATE devices SET lastSeenAt = :timestampMs WHERE id = :id")
    suspend fun touchLastSeen(id: Long, timestampMs: Long)

    @Query("UPDATE devices SET qualityPresetId = :presetId WHERE id = :id")
    suspend fun updateQualityPreset(id: Long, presetId: String)

    @Query("SELECT * FROM event_logs ORDER BY timestampMs DESC LIMIT 120")
    fun observeRecentLogs(): Flow<List<EventLogEntity>>

    @Insert
    suspend fun insertLog(log: EventLogEntity)

    @Query("DELETE FROM event_logs")
    suspend fun clearLogs()

    @Query("DELETE FROM event_logs WHERE id NOT IN (SELECT id FROM event_logs ORDER BY timestampMs DESC LIMIT 150)")
    suspend fun pruneOldLogs()
}
