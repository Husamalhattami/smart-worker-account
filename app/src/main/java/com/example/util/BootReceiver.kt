package com.example.util

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.data.AppDatabase
import com.example.data.SalarySettings
import com.example.sync.SyncManager
import com.example.sync.SyncScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            Log.d("BootReceiver", "Device rebooted, rescheduling daily reminder and offline sync.")
            val pendingResult = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
                    val activeUser = prefs.getString("active_user", null)?.trim()?.takeIf { it.isNotBlank() }
                    val db = AppDatabase.getDatabaseForUser(context, activeUser)
                    val settings = db.salaryDao().getSalarySettingsDirect() ?: SalarySettings()
                    if (settings.dailyReminderEnabled) {
                        ReminderHelper.scheduleDailyReminder(
                            context,
                            settings.dailyReminderHour,
                            settings.dailyReminderMinute
                        )
                        Log.d("BootReceiver", "Rescheduled daily reminder for ${settings.dailyReminderHour}:${settings.dailyReminderMinute}")
                    }
                    SyncManager.ensureInitializedOffline(context)
                    SyncScheduler.scheduleOneTimeSync(context)
                    SyncScheduler.schedulePeriodicSync(context)
                } catch (e: Exception) {
                    Log.e("BootReceiver", "Failed to reschedule alarm/sync on boot", e)
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }
}
