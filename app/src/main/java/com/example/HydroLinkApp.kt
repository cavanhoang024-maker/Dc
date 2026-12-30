package com.example

import android.app.Application
import com.example.data.AppDatabase
import com.example.data.AppPreferences
import com.example.data.DeviceRepository
import com.example.network.MasterFleetClient

class HydroLinkApp : Application() {
    lateinit var preferences: AppPreferences
        private set
    lateinit var repository: DeviceRepository
        private set
    lateinit var fleetClient: MasterFleetClient
        private set

    override fun onCreate() {
        super.onCreate()
        com.example.service.CrashWatchdog.installUncaughtHandler(this)
        preferences = AppPreferences(this)
        val db = AppDatabase.getInstance(this)
        repository = DeviceRepository(db.deviceDao())
        fleetClient = MasterFleetClient(this, repository)
    }
}
