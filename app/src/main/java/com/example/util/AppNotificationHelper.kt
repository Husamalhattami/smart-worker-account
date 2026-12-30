package com.example.util

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R

/**
 * مخزن دائم لمنع تكرار الإشعارات والاحتفاظ بآخر حالة اشتراك متتبَّعة عبر SharedPreferences.
 */
class SharedPreferencesMessageDeduplicationStore(
    private val prefs: SharedPreferences
) : MessageDeduplicationStore {
    companion object {
        private const val EVENT_PREFIX = "msg_evt_sent_"
    }

    override fun hasSentEvent(eventKey: String): Boolean =
        prefs.getLong("$EVENT_PREFIX$eventKey", 0L) > 0L

    override fun markSentEvent(eventKey: String, timestampMs: Long) {
        prefs.edit().putLong("$EVENT_PREFIX$eventKey", timestampMs).apply()
    }

    override fun removeEvent(eventKey: String) {
        prefs.edit().remove("$EVENT_PREFIX$eventKey").apply()
    }

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String?) {
        prefs.edit().apply {
            if (value == null) remove(key) else putString(key, value)
        }.apply()
    }

    override fun getLong(key: String): Long = prefs.getLong(key, 0L)

    override fun putLong(key: String, value: Long) {
        prefs.edit().putLong(key, value).apply()
    }

    override fun removeKey(key: String) {
        prefs.edit().remove(key).apply()
    }
}

object AppNotificationHelper {
    private const val TAG = "AppNotificationHelper"
    private const val PREFS_NAME = "smart_worker_message_ledger"
    const val CHANNEL_ID = "smart_worker_subscription_alerts"
    private const val CHANNEL_NAME = "تنبيهات الاشتراكات والإدارة"
    private const val CHANNEL_DESC = "إشعارات تفعيل وتجديد وانتهاء الاشتراكات والتنبيهات المهمة"

    private const val NOTIF_ID_ADMIN_NEW_PAYMENT = 4101
    private const val NOTIF_ID_SUBSCRIBER_ACTIVATED = 4201
    private const val NOTIF_ID_SUBSCRIPTION_EXPIRING = 4202
    private const val NOTIF_ID_SUBSCRIPTION_EXPIRED = 4203
    private const val NOTIF_ID_WELCOME = 4204
    private const val NOTIF_ID_PAYMENT_FAILED = 4205
    private const val NOTIF_ID_REFERRAL = 4206

    fun createStore(context: Context): MessageDeduplicationStore {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return SharedPreferencesMessageDeduplicationStore(prefs)
    }

    fun createDispatcher(context: Context): MessageEventDispatcher =
        MessageEventDispatcher(createStore(context))

    fun createExpiryCoordinator(context: Context): SubscriptionExpiryReminderCoordinator =
        SubscriptionExpiryReminderCoordinator(createStore(context))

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

    private fun postSystemNotification(
        context: Context,
        notificationId: Int,
        title: String,
        body: String,
        actionExtra: String
    ): Result<Unit> {
        val appCtx = context.applicationContext
        ensureChannel(appCtx)
        if (!canPostNotifications(appCtx)) {
            return Result.success(Unit)
        }
        val cleanTitle = title.trim()
        val cleanBody = if (cleanTitle.startsWith("✅") && body.trimStart().startsWith("✅")) {
            body.trimStart().removePrefix("✅").trimStart()
        } else if (cleanTitle.startsWith("❌") && body.trimStart().startsWith("❌")) {
            body.trimStart().removePrefix("❌").trimStart()
        } else if (cleanTitle.startsWith("⚠️") && body.trimStart().startsWith("⚠️")) {
            body.trimStart().removePrefix("⚠️").trimStart()
        } else {
            body
        }
        return try {
            val builder = NotificationCompat.Builder(appCtx, CHANNEL_ID)
                .setSmallIcon(R.drawable.app_logo_monochrome)
                .setColor(0xFF10B981.toInt())
                .setContentTitle(cleanTitle)
                .setContentText(cleanBody)
                .setStyle(NotificationCompat.BigTextStyle().bigText(cleanBody))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .setContentIntent(buildLaunchIntent(appCtx, actionExtra))
            NotificationManagerCompat.from(appCtx).notify(notificationId, builder.build())
            Result.success(Unit)
        } catch (t: Throwable) {
            Log.w(TAG, "postSystemNotification($notificationId) failed: ${t.message}")
            Result.failure(t)
        }
    }

    fun notifyFromTemplate(
        context: Context,
        notificationId: Int,
        eventKey: String,
        templateId: MessageTemplateId,
        vars: Map<String, String>,
        actionExtra: String = "open_account_status"
    ): MessageDispatchOutcome {
        val dispatcher = createDispatcher(context)
        return dispatcher.dispatchOnce(
            eventKey = eventKey,
            templateId = templateId,
            vars = vars,
            targetChannel = MessageChannel.IN_APP,
            deliver = { rendered ->
                postSystemNotification(
                    context = context,
                    notificationId = notificationId,
                    title = rendered.title,
                    body = rendered.body,
                    actionExtra = actionExtra
                )
            }
        )
    }

    fun notifyAdminNewSubscriptionRequest(
        context: Context,
        pendingCount: Int,
        latestApplicant: String,
        planLabel: String
    ) {
        val title = if (pendingCount > 1) {
            "🔔 لديك $pendingCount طلبات اشتراك بانتظار المراجعة"
        } else {
            "🔔 طلب اشتراك جديد من $latestApplicant"
        }
        val body = "العميل: $latestApplicant • الباقة: $planLabel. اضغط لفتح لوحة الإدارة ومراجعة الطلب.\n\n${MessageTemplateCatalog.SIGNATURE}"
        postSystemNotification(
            context = context,
            notificationId = NOTIF_ID_ADMIN_NEW_PAYMENT,
            title = title,
            body = body,
            actionExtra = "open_admin_payments"
        )
    }

    fun notifySubscriberActivated(
        context: Context,
        planName: String,
        expiryDateLabel: String,
        isRenewal: Boolean = false,
        eventKey: String = ""
    ) {
        val templateId = if (isRenewal) {
            MessageTemplateId.SUBSCRIPTION_RENEWED
        } else {
            MessageTemplateId.SUBSCRIPTION_ACTIVATED
        }
        val vars = buildMap {
            put("PLAN_NAME", planName.ifBlank { "الاشتراك المميز" })
            if (expiryDateLabel.isNotBlank()) put("EXPIRY_DATE", expiryDateLabel)
            put("DATE", MessageTemplateCatalog.formatDateArabic(System.currentTimeMillis()))
        }
        if (eventKey.isNotBlank()) {
            notifyFromTemplate(context, NOTIF_ID_SUBSCRIBER_ACTIVATED, eventKey, templateId, vars, "open_account_status")
        } else {
            val res = MessageTemplateCatalog.render(templateId, vars)
            if (res is MessageRenderResult.Success && res.message.channel.allowsInApp) {
                postSystemNotification(
                    context = context,
                    notificationId = NOTIF_ID_SUBSCRIBER_ACTIVATED,
                    title = res.message.title,
                    body = res.message.body,
                    actionExtra = "open_account_status"
                )
            }
        }
    }

    fun notifySubscriptionExpiringSoon(
        context: Context,
        eventKey: String,
        daysLeft: Int,
        expiryDateLabel: String,
        planName: String = ""
    ): MessageDispatchOutcome {
        val vars = buildMap {
            put("DAYS_LEFT", daysLeft.coerceIn(1, 3).toString())
            put("EXPIRY_DATE", expiryDateLabel)
            if (planName.isNotBlank()) put("PLAN_NAME", planName)
        }
        return notifyFromTemplate(
            context = context,
            notificationId = NOTIF_ID_SUBSCRIPTION_EXPIRING,
            eventKey = eventKey,
            templateId = MessageTemplateId.SUBSCRIPTION_EXPIRING_3_DAYS,
            vars = vars,
            actionExtra = "open_plans"
        )
    }

    fun notifySubscriptionExpired(
        context: Context,
        eventKey: String,
        expiryDateLabel: String,
        planName: String = ""
    ): MessageDispatchOutcome {
        val vars = buildMap {
            put("EXPIRY_DATE", expiryDateLabel)
            if (planName.isNotBlank()) put("PLAN_NAME", planName)
        }
        return notifyFromTemplate(
            context = context,
            notificationId = NOTIF_ID_SUBSCRIPTION_EXPIRED,
            eventKey = eventKey,
            templateId = MessageTemplateId.SUBSCRIPTION_EXPIRED,
            vars = vars,
            actionExtra = "open_plans"
        )
    }

    fun cancelSubscriptionExpiryNotification(context: Context) {
        try {
            NotificationManagerCompat.from(context.applicationContext).cancel(NOTIF_ID_SUBSCRIPTION_EXPIRING)
        } catch (t: Throwable) {
            Log.w(TAG, "cancelSubscriptionExpiryNotification failed: ${t.message}")
        }
    }

    fun notifyWelcome(context: Context, accountId: String, userName: String): MessageDispatchOutcome {
        val vars = buildMap {
            if (userName.isNotBlank()) put("USER_NAME", userName)
        }
        return notifyFromTemplate(
            context = context,
            notificationId = NOTIF_ID_WELCOME,
            eventKey = "WELCOME:$accountId",
            templateId = MessageTemplateId.WELCOME,
            vars = vars,
            actionExtra = "open_account_status"
        )
    }

    fun notifyPaymentFailed(
        context: Context,
        eventKey: String,
        reason: String,
        planName: String = ""
    ): MessageDispatchOutcome {
        val vars = buildMap {
            put("REASON", reason.ifBlank { "لم تكتمل عملية التحويل" })
            if (planName.isNotBlank()) put("PLAN_NAME", planName)
            put("DATE", MessageTemplateCatalog.formatDateArabic(System.currentTimeMillis()))
        }
        return notifyFromTemplate(
            context = context,
            notificationId = NOTIF_ID_PAYMENT_FAILED,
            eventKey = eventKey,
            templateId = MessageTemplateId.PAYMENT_FAILED,
            vars = vars,
            actionExtra = "open_plans"
        )
    }

    fun notifyReferralRegistered(
        context: Context,
        eventKey: String,
        invitedName: String,
        referralCode: String = ""
    ): MessageDispatchOutcome {
        val vars = buildMap {
            put("INVITED_NAME", invitedName.ifBlank { "مستخدم جديد" })
            if (referralCode.isNotBlank()) put("REFERRAL_CODE", referralCode)
            put("DATE", MessageTemplateCatalog.formatDateArabic(System.currentTimeMillis()))
        }
        return notifyFromTemplate(
            context = context,
            notificationId = NOTIF_ID_REFERRAL,
            eventKey = eventKey,
            templateId = MessageTemplateId.REFERRAL_REGISTERED,
            vars = vars,
            actionExtra = "open_account_status"
        )
    }
}
