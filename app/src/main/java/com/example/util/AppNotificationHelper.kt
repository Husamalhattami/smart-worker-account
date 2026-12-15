package com.example.util

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

object AppNotificationHelper {
    private const val TAG = "AppNotificationHelper"
    const val CHANNEL_ID = "smart_worker_subscription_alerts"
    private const val CHANNEL_NAME = "تنبيهات الاشتراكات والإدارة"
    private const val CHANNEL_DESC = "إشعارات تفعيل الاشتراكات وطلبات الدفع الجديدة"

    private const val NOTIF_ID_SUBSCRIBER_ACTIVATED = 4201
    private const val NOTIF_ID_ADMIN_NEW_PAYMENT = 4101

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
                if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                    val channel = NotificationChannel(
                        CHANNEL_ID,
                        CHANNEL_NAME,
                        NotificationManager.IMPORTANCE_HIGH
                    ).apply {
                        description = CHANNEL_DESC
                        enableVibration(true)
                    }
                    nm.createNotificationChannel(channel)
                }
            } catch (t: Throwable) {
                Log.w(TAG, "ensureChannel failed: ${t.message}")
            }
        }
    }

    private fun canPostNotifications(context: Context): Boolean {
        if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            NotificationManagerCompat.from(context).areNotificationsEnabled()
        }
    }

    private fun buildLaunchIntent(context: Context, actionExtra: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("notification_action", actionExtra)
        }
        return PendingIntent.getActivity(
            context,
            actionExtra.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun notifyAdminNewSubscriptionRequest(
        context: Context,
        pendingCount: Int,
        latestApplicant: String,
        planLabel: String
    ) {
        val appCtx = context.applicationContext
        ensureChannel(appCtx)
        if (!canPostNotifications(appCtx)) return
        try {
            val title = if (pendingCount > 1) {
                "🔔 لديك $pendingCount طلبات اشتراك بانتظار المراجعة"
            } else {
                "🔔 طلب اشتراك جديد من $latestApplicant"
            }
            val body = "العميل: $latestApplicant • الباقة: $planLabel. اضغط لفتح لوحة الإدارة ومراجعة الطلب."
            val builder = NotificationCompat.Builder(appCtx, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(buildLaunchIntent(appCtx, "open_admin_payments"))

            NotificationManagerCompat.from(appCtx).notify(NOTIF_ID_ADMIN_NEW_PAYMENT, builder.build())
        } catch (t: Throwable) {
            Log.w(TAG, "notifyAdminNewSubscriptionRequest failed: ${t.message}")
        }
    }

    fun notifySubscriberActivated(
        context: Context,
        planName: String,
        expiryDateLabel: String
    ) {
        val appCtx = context.applicationContext
        ensureChannel(appCtx)
        if (!canPostNotifications(appCtx)) return
        try {
            val title = "🎉 تم تفعيل اشتراكك بنجاح!"
            val body = buildString {
                append("تمت الموافقة وتفعيل اشتراكك من قِبل الإدارة")
                if (planName.isNotBlank()) append(" ($planName)")
                if (expiryDateLabel.isNotBlank()) append(" • صالح حتى $expiryDateLabel")
                append(".")
            }
            val builder = NotificationCompat.Builder(appCtx, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setAutoCancel(true)
                .setContentIntent(buildLaunchIntent(appCtx, "open_account_status"))

            NotificationManagerCompat.from(appCtx).notify(NOTIF_ID_SUBSCRIBER_ACTIVATED, builder.build())
        } catch (t: Throwable) {
            Log.w(TAG, "notifySubscriberActivated failed: ${t.message}")
        }
    }
}
