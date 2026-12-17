package com.example

import android.app.Application
import android.util.Log
import com.example.sync.SyncManager
import com.example.sync.SyncScheduler
import com.example.util.AdMobManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class MainApplication : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        com.example.data.SalaryRepository.bindAppContext(this)
        Log.d("MainApplication", "========================================")
        Log.d("MainApplication", "🚀 Initializing Application, AdMob SDK & Offline Sync...")
        Log.d("MainApplication", "========================================")

        if (android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
            return
        }

        try {
            AdMobManager.init(this)
            Log.d("MainApplication", "✅ AdMob SDK initialized successfully from MainApplication.")
        } catch (e: Exception) {
            Log.e("MainApplication", "❌ Error initializing AdMob SDK: ${e.message}", e)
        }

        appScope.launch {
            try {
                SyncManager.ensureInitializedOffline(this@MainApplication)
                SyncScheduler.scheduleOneTimeSync(this@MainApplication)
                SyncScheduler.schedulePeriodicSync(this@MainApplication)
            } catch (e: Exception) {
                Log.e("MainApplication", "❌ Error initializing offline account/sync", e)
            }
        }
    }
}
