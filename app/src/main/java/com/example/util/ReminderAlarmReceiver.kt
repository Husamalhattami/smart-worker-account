package com.example.util

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.RingtoneManager
import android.os.Build
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.AppDatabase
import com.example.data.SalarySettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

class ReminderAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = resolveActiveWorkerDatabase(context)
                val settings = db.salaryDao().getSalarySettingsDirect() ?: SalarySettings()

                if (settings.dailyReminderEnabled) {
                    showNotification(context, settings)

                    ReminderHelper.scheduleDailyReminder(
                        context,
                        settings.dailyReminderHour,
                        settings.dailyReminderMinute
                    )

                    if (AppPreferencesStore.isVoiceEnabled(context)) {
                        speakReminder(context, settings)
                    }
                }
            } catch (e: Exception) {
                Log.e("ReminderAlarmReceiver", "Error processing alarm", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    internal fun resolveActiveWorkerDatabase(context: Context): AppDatabase {
        val prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE)
        val activeUser = prefs.getString("active_user", null)?.trim()?.takeIf { it.isNotBlank() }
        return AppDatabase.getDatabaseForUser(context, activeUser)
    }

    internal fun showNotification(context: Context, settings: SalarySettings) {
        val notificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val channelId = "daily_salary_reminder_channel"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "تنبيهات حساب العامل الذكي اليومية",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "قناة لتذكيرك اليومي بتسجيل بياناتك لتفادي النسيان"
                enableLights(true)
                enableVibration(true)
            }
            notificationManager.createNotificationChannel(channel)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w("ReminderAlarmReceiver", "POST_NOTIFICATIONS permission not granted; skipping reminder notification.")
            return
        }

        val mainIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            putExtra("FROM_REMINDER", true)
        }

        val pendingIntent = PendingIntent.getActivity(
            context,
            1002,
            mainIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val nameToCall = resolveDisplayName(settings)

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.app_logo_monochrome)
            .setColor(0xFF10B981.toInt())
            .setContentTitle("تذكير حساب العامل الذكي")
            .setContentText("يا $nameToCall، يرجى تسجيل بيانات يومك (شغل، غياب، أو صرفة)")
            .setStyle(
                NotificationCompat.BigTextStyle()
                    .bigText("يا $nameToCall، يرجى تسجيل بيانات يومك (شغل، غياب، أو صرفة) لضمان عدم نسيان التسجيل لحساب راتبك الصافي بدقة.")
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setSound(soundUri)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        try {
            notificationManager.notify(1001, notification)
        } catch (se: SecurityException) {
            Log.w("ReminderAlarmReceiver", "SecurityException posting reminder notification: ${se.message}")
        }
    }

    private suspend fun speakReminder(context: Context, settings: SalarySettings) {
        if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
            return
        }
        val nameToCall = resolveDisplayName(settings)
        val completion = CompletableDeferred<Unit>()
        var tts: TextToSpeech? = null
        try {
            withTimeoutOrNull(8000L) {
                withContext(Dispatchers.Main) {
                    val appContext = context.applicationContext ?: context
                    tts = TextToSpeech(appContext) { status ->
                        if (status == TextToSpeech.SUCCESS) {
                            val engine = tts
                            if (engine != null) {
                                try {
                                    engine.language = Locale("ar")
                                    engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                                        override fun onStart(utteranceId: String?) {}
                                        override fun onDone(utteranceId: String?) {
                                            completion.complete(Unit)
                                        }
                                        @Deprecated("Deprecated in Java")
                                        override fun onError(utteranceId: String?) {
                                            completion.complete(Unit)
                                        }
                                        override fun onError(utteranceId: String?, errorCode: Int) {
                                            completion.complete(Unit)
                                        }
                                    })
                                    val reminderText = "يا $nameToCall، لا تنسى تسجيل بيانات يومك من شغل أو غياب أو صرفة"
                                    val result = engine.speak(reminderText, TextToSpeech.QUEUE_FLUSH, null, "AlarmReminderSpeechId")
                                    if (result == TextToSpeech.ERROR) {
                                        completion.complete(Unit)
                                    }
                                } catch (e: Exception) {
                                    Log.w("ReminderAlarmReceiver", "Error speaking reminder", e)
                                    completion.complete(Unit)
                                }
                            } else {
                                completion.complete(Unit)
                            }
                        } else {
                            completion.complete(Unit)
                        }
                    }
                }
                completion.await()
            }
        } catch (e: Exception) {
            Log.w("ReminderAlarmReceiver", "Error in speakReminder", e)
        } finally {
            withContext(Dispatchers.Main) {
                try {
                    tts?.stop()
                    tts?.shutdown()
                } catch (e: Exception) {
                    Log.w("ReminderAlarmReceiver", "Error shutting down TTS", e)
                }
            }
        }
    }

    private fun resolveDisplayName(settings: SalarySettings): String {
        val trimmed = settings.employeeName.trim()
        if (trimmed.isBlank()) return "العامل"
        return trimmed.split(" ").firstOrNull()?.takeIf { it.isNotBlank() } ?: "العامل"
    }
}
