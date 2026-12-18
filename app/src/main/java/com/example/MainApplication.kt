package com.example

import android.app.Application
import android.util.Log
import com.example.sync.SyncManager
import com.example.sync.SyncScheduler
import com.example.util.AdMobManager
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

        appScope.launch {
            purgeStaleWebViewVariationsSeed()
            try {
                val account = SyncManager.ensureInitializedOffline(this@MainApplication)
                val adFree = SyncManager.isAdFreeAccount(this@MainApplication, account)
                AdMobManager.setAdsDisabled(adFree)
                if (!adFree) {
                    withContext(Dispatchers.Main) {
                        try {
                            AdMobManager.init(this@MainApplication)
                            Log.d("MainApplication", "✅ AdMob SDK initialized asynchronously from MainApplication.")
                        } catch (e: Exception) {
                            Log.w("MainApplication", "Notice initializing AdMob SDK: ${e.message}")
                        }
                    }
                }
                SyncScheduler.scheduleOneTimeSync(this@MainApplication)
                SyncScheduler.schedulePeriodicSync(this@MainApplication)
            } catch (e: Exception) {
                Log.e("MainApplication", "❌ Error initializing offline account/sync", e)
            }
        }
    }

    /**
     * Cleans any corrupted or unsigned cached Chromium variations seed files from the app's
     * local WebView directory before AdMob / WebView loads on emulator images.
     */
    private fun purgeStaleWebViewVariationsSeed() {
        try {
            val webViewDir = File(applicationInfo.dataDir, "app_webview")
            if (!webViewDir.exists() || !webViewDir.isDirectory) return
            listOf("variations_seed", "variations_seed_new", "variations_stamp").forEach { name ->
                val f = File(webViewDir, name)
                if (f.exists() && f.isFile) {
                    f.delete()
                }
            }
        } catch (_: Throwable) {
        }
    }
}
