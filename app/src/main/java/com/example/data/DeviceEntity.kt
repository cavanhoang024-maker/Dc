package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "devices")
data class DeviceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val host: String,
    val port: Int,
    val pin: String,
    val groupTag: String = "Cloud Phone",
    val qualityPresetId: String = "auto_abr",
    val autoReconnect: Boolean = true,
    val pinned: Boolean = false,
    val lastSeenAt: Long = 0L,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "event_logs")
data class EventLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val deviceName: String,
    val category: String, // "NET", "CMD", "ABR", "SEC", "NODE"
    val message: String,
    val isWarning: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis()
)
