package com.example.util

import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.ceil

/**
 * حالات دورة حياة الرسالة / الإشعار داخل السجل المركزي.
 */
enum class MessageDeliveryStatus {
    PENDING,
    SENT,
    FAILED,
    SKIPPED_DUPLICATE,
    BLOCKED_INVALID_RECIPIENT,
    BLOCKED_CHANNEL_MISMATCH,
    DEFERRED_PENDING_APPROVAL
}

/**
 * سجل حالة إرسال رسالة (خالٍ تمامًا من رموز OTP أو الأسرار).
 */
data class MessageLogEntry(
    val eventKey: String,
    val templateId: MessageTemplateId,
    val channel: MessageChannel,
    val status: MessageDeliveryStatus,
    val failureReason: String = "",
    val timestampMs: Long = System.currentTimeMillis(),
    val templateKey: String = templateId.name,
    val templateSource: TemplateSource = MessageTemplateCatalog.currentSource()
)

/**
 * واجهة تخزين قابلة للتخصيص لمنع التكرار (SharedPreferences في التطبيق / ذاكرة في الاختبارات).
 */
interface MessageDeduplicationStore {
    fun hasSentEvent(eventKey: String): Boolean
    fun markSentEvent(eventKey: String, timestampMs: Long)
    fun removeEvent(eventKey: String)
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
    fun getLong(key: String): Long
    fun putLong(key: String, value: Long)
    fun removeKey(key: String)
}

/**
 * تنفيذ بالذاكرة مناسب للاختبارات أو التشغيل السريع بدون Android Context.
 */
class InMemoryMessageDeduplicationStore : MessageDeduplicationStore {
    private val sentEvents = linkedMapOf<String, Long>()
    private val strings = linkedMapOf<String, String>()
    private val longs = linkedMapOf<String, Long>()

    @Synchronized
    override fun hasSentEvent(eventKey: String): Boolean = sentEvents.containsKey(eventKey)

    @Synchronized
    override fun markSentEvent(eventKey: String, timestampMs: Long) {
        sentEvents[eventKey] = timestampMs
    }

    @Synchronized
    override fun removeEvent(eventKey: String) {
        sentEvents.remove(eventKey)
    }

    @Synchronized
    override fun getString(key: String): String? = strings[key]

    @Synchronized
    override fun putString(key: String, value: String?) {
        if (value == null) strings.remove(key) else strings[key] = value
    }

    @Synchronized
    override fun getLong(key: String): Long = longs[key] ?: 0L

    @Synchronized
    override fun putLong(key: String, value: Long) {
        longs[key] = value
    }

    @Synchronized
    override fun removeKey(key: String) {
        strings.remove(key)
        longs.remove(key)
    }
}

/**
 * نتيجة محاولة إرسال رسالة موحدة.
 */
sealed class MessageDispatchOutcome {
    data class Dispatched(val message: RenderedMessage, val eventKey: String) : MessageDispatchOutcome()
    data class SkippedDuplicate(val eventKey: String) : MessageDispatchOutcome()
    data class Deferred(val templateId: MessageTemplateId, val reason: String) : MessageDispatchOutcome()
    data class Blocked(val templateId: MessageTemplateId, val reason: String) : MessageDispatchOutcome()
    data class Failed(val templateId: MessageTemplateId, val reason: String) : MessageDispatchOutcome()
}

/**
 * منسق مركزي لمنع التكرار وتسجيل حالات الإرسال والتحقق من قواعد المكافآت والاشتراكات.
 */
class MessageEventDispatcher(
    private val store: MessageDeduplicationStore = InMemoryMessageDeduplicationStore()
) {
    private val _logs = CopyOnWriteArrayList<MessageLogEntry>()
    val logs: List<MessageLogEntry> get() = _logs.toList()

    /**
     * يُمنع إرسال إشعار/SMS نجاح مكافأة قبل اعتماد المنح فعليًا.
     */
    fun canDispatchRewardGranted(referralOrGrantStatus: String, alreadyGranted: Boolean): Boolean {
        if (alreadyGranted) return false
        return referralOrGrantStatus.trim().equals(InviteReferralHelper.ReferralStatus.GRANTED, ignoreCase = true)
    }

    /**
     * يُمنع إرسال إشعار تفعيل/تجديد الاشتراك عند مجرد تقديم طلب دفع أو انتظار المراجعة.
     */
    fun canDispatchSubscriptionActive(verifiedDbStatus: String, isPaymentSubmissionOnly: Boolean): Boolean {
        if (isPaymentSubmissionOnly) return false
        return verifiedDbStatus.trim().equals("ACTIVE", ignoreCase = true)
    }

    fun isChannelAllowed(
        templateChannel: MessageChannel,
        targetChannel: MessageChannel,
        allowOptionalSms: Boolean = false
    ): Boolean = when (targetChannel) {
        MessageChannel.SMS -> when (templateChannel) {
            MessageChannel.SMS, MessageChannel.IN_APP_AND_SMS -> true
            MessageChannel.IN_APP_AND_OPTIONAL_SMS -> allowOptionalSms
            MessageChannel.IN_APP, MessageChannel.EXTERNAL_SHARE -> false
        }
        MessageChannel.IN_APP -> templateChannel.allowsInApp
        MessageChannel.EXTERNAL_SHARE -> templateChannel.allowsExternalShare
        MessageChannel.IN_APP_AND_SMS -> templateChannel == MessageChannel.IN_APP_AND_SMS
        MessageChannel.IN_APP_AND_OPTIONAL_SMS -> templateChannel == MessageChannel.IN_APP_AND_OPTIONAL_SMS
    }

    /**
     * يرسل رسالة (أو ينفذ دالة التسليم الممرَّرة) مرة واحدة فقط لكل eventKey مع تسجيل الحالة والسبب.
     */
    fun dispatchOnce(
        eventKey: String,
        templateId: MessageTemplateId,
        vars: Map<String, String>,
        recipientPhoneForSms: String? = null,
        isApprovedEvent: Boolean = true,
        nowMs: Long = System.currentTimeMillis(),
        targetChannel: MessageChannel? = null,
        allowOptionalSms: Boolean = false,
        requireCentralTemplate: Boolean = false,
        deliver: (RenderedMessage) -> Result<Unit>
    ): MessageDispatchOutcome {
        val cleanEventKey = eventKey.trim()
        val effectiveChannel = MessageTemplateCatalog.channelFor(templateId)

        if (cleanEventKey.isBlank()) {
            val reason = "معرّف الحدث فارغ؛ لا يمكن منع التكرار."
            record(cleanEventKey, templateId, effectiveChannel, MessageDeliveryStatus.FAILED, reason, nowMs)
            return MessageDispatchOutcome.Failed(templateId, reason)
        }

        if (!isApprovedEvent) {
            val reason = "الحدث ما زال قيد الانتظار أو غير معتمد بعد."
            record(cleanEventKey, templateId, effectiveChannel, MessageDeliveryStatus.DEFERRED_PENDING_APPROVAL, reason, nowMs)
            return MessageDispatchOutcome.Deferred(templateId, reason)
        }

        if (store.hasSentEvent(cleanEventKey)) {
            val reason = "تم إرسال هذا الحدث مسبقًا."
            record(cleanEventKey, templateId, effectiveChannel, MessageDeliveryStatus.SKIPPED_DUPLICATE, reason, nowMs)
            return MessageDispatchOutcome.SkippedDuplicate(cleanEventKey)
        }

        // احترام قنوات الإرسال المحددة في قاعدة البيانات ومنع تسرب IN_APP / EXTERNAL_SHARE إلى بوابة SMS
        if (targetChannel != null && !isChannelAllowed(effectiveChannel, targetChannel, allowOptionalSms)) {
            val reason = "تم إيقاف الإرسال: قناة القالب (${effectiveChannel.name}) لا تسمح بالإرسال عبر (${targetChannel.name})."
            record(cleanEventKey, templateId, effectiveChannel, MessageDeliveryStatus.BLOCKED_CHANNEL_MISMATCH, reason, nowMs)
            return MessageDispatchOutcome.Blocked(templateId, reason)
        }

        // فحص صارم لرقم الهاتف إذا كان الطلب يتضمن قناة SMS (ويمنع تحويل البريد لهاتف)
        val isSmsDelivery = targetChannel == MessageChannel.SMS || effectiveChannel == MessageChannel.SMS
        if (isSmsDelivery && !MessageTemplateCatalog.validatePhoneForSms(recipientPhoneForSms)) {
            val reason = "رقم الهاتف غير صالح أو يحتوي على بريد إلكتروني — تم إيقاف إرسال SMS."
            record(cleanEventKey, templateId, effectiveChannel, MessageDeliveryStatus.BLOCKED_INVALID_RECIPIENT, reason, nowMs)
            return MessageDispatchOutcome.Blocked(templateId, reason)
        }

        val renderResult = if (templateId.isSmsSensitive && isSmsDelivery) {
            MessageTemplateCatalog.renderOtpStrict(
                templateId = templateId,
                otpCode = vars["OTP_CODE"].orEmpty(),
                expiryMinutes = vars["EXPIRY_MINUTES"].orEmpty()
            )
        } else {
            MessageTemplateCatalog.render(templateId, vars, requireCentral = requireCentralTemplate)
        }

        val rendered = when (renderResult) {
            is MessageRenderResult.Success -> renderResult.message
            is MessageRenderResult.MissingVariables -> {
                val reason = MessageTemplateCatalog.sanitizeForLog(renderResult.errorMessage, maskNumericCodes = templateId.isSmsSensitive)
                record(cleanEventKey, templateId, effectiveChannel, MessageDeliveryStatus.FAILED, reason, nowMs)
                return MessageDispatchOutcome.Failed(templateId, reason)
            }
            is MessageRenderResult.ValidationError -> {
                val reason = MessageTemplateCatalog.sanitizeForLog(renderResult.reason, maskNumericCodes = templateId.isSmsSensitive)
                record(cleanEventKey, templateId, effectiveChannel, MessageDeliveryStatus.FAILED, reason, nowMs)
                return MessageDispatchOutcome.Failed(templateId, reason)
            }
            is MessageRenderResult.TemplateUnavailable -> {
                val reason = MessageTemplateCatalog.sanitizeForLog(renderResult.reason, maskNumericCodes = templateId.isSmsSensitive)
                record(cleanEventKey, templateId, effectiveChannel, MessageDeliveryStatus.FAILED, reason, nowMs)
                return MessageDispatchOutcome.Failed(templateId, reason)
            }
        }

        val deliveryResult = try {
            deliver(rendered)
        } catch (t: Throwable) {
            Result.failure(t)
        }

        return if (deliveryResult.isSuccess) {
            store.markSentEvent(cleanEventKey, nowMs)
            record(cleanEventKey, templateId, rendered.channel, MessageDeliveryStatus.SENT, "", nowMs, rendered.templateKey, rendered.templateSource)
            MessageDispatchOutcome.Dispatched(rendered, cleanEventKey)
        } else {
            val err = MessageTemplateCatalog.sanitizeForLog(
                deliveryResult.exceptionOrNull()?.message.orEmpty().ifBlank { "فشل تسليم الرسالة" },
                maskNumericCodes = templateId.isSmsSensitive
            )
            record(cleanEventKey, templateId, rendered.channel, MessageDeliveryStatus.FAILED, err, nowMs, rendered.templateKey, rendered.templateSource)
            MessageDispatchOutcome.Failed(templateId, err)
        }
    }

    private fun record(
        eventKey: String,
        templateId: MessageTemplateId,
        channel: MessageChannel,
        status: MessageDeliveryStatus,
        reason: String,
        timestampMs: Long,
        templateKey: String = templateId.name,
        templateSource: TemplateSource = MessageTemplateCatalog.currentSource()
    ) {
        _logs.add(
            MessageLogEntry(
                eventKey = eventKey,
                templateId = templateId,
                channel = channel,
                status = status,
                failureReason = MessageTemplateCatalog.sanitizeForLog(reason, maskNumericCodes = templateId.isSmsSensitive),
                timestampMs = timestampMs,
                templateKey = templateKey,
                templateSource = templateSource
            )
        )
    }
}

/**
 * قرار تنبيه انتهاء الاشتراك قبل 3 أيام / الانتهاء / الإلغاء / إعادة الجدولة.
 */
sealed class SubscriptionExpiryAction {
    data object None : SubscriptionExpiryAction()
    data class CancelPrevious(val previousExpiryMs: Long) : SubscriptionExpiryAction()
    data class Reschedule(val newTriggerAtMs: Long, val newExpiryMs: Long) : SubscriptionExpiryAction()
    data class SendExpiringIn3Days(
        val eventKey: String,
        val daysLeft: Int,
        val expiryMs: Long,
        val expiryLabel: String
    ) : SubscriptionExpiryAction()
    data class SendExpired(
        val eventKey: String,
        val expiryMs: Long,
        val expiryLabel: String
    ) : SubscriptionExpiryAction()
}

/**
 * يحرص على إرسال تنبيه (قبل 3 أيام من انتهاء الاشتراك) مرة واحدة فقط لكل دورة اشتراك،
 * وإلغائه أو إعادة جدولته تلقائيًا إذا تجدد الاشتراك أو تغير تاريخ الانتهاء.
 */
class SubscriptionExpiryReminderCoordinator(
    private val store: MessageDeduplicationStore
) {
    companion object {
        const val DAY_MS = 24L * 60L * 60L * 1000L
        const val THREE_DAYS_MS = 3L * DAY_MS
        private fun trackedExpiryKey(accountKey: String) = "sub_expiry_tracked_$accountKey"
        private fun sent3DayEventKey(accountKey: String, expiryMs: Long) = "SUB_EXPIRING_3D:$accountKey:$expiryMs"
        private fun sentExpiredEventKey(accountKey: String, expiryMs: Long) = "SUB_EXPIRED:$accountKey:$expiryMs"
    }

    fun evaluate(
        accountId: String,
        accountStatus: String,
        accessUntilMs: Long,
        nowMs: Long
    ): SubscriptionExpiryAction {
        val accountKey = accountId.trim().ifBlank { "default" }
        val normalizedStatus = accountStatus.trim().uppercase()
        val trackedExpiry = store.getLong(trackedExpiryKey(accountKey))

        // عند تغير تاريخ الانتهاء (مثلاً بعد تجديد أو تعديل إداري): ألغِ التنبيه السابق فورًا
        if (trackedExpiry > 0L && trackedExpiry != accessUntilMs) {
            store.removeEvent(sent3DayEventKey(accountKey, trackedExpiry))
            store.removeEvent(sentExpiredEventKey(accountKey, trackedExpiry))
            store.removeKey(trackedExpiryKey(accountKey))
        }

        // الحساب غير نشط ولا منتهي: ألغِ أي تنبيه مجدول
        if (normalizedStatus != "ACTIVE" && normalizedStatus != "EXPIRED") {
            return if (trackedExpiry > 0L) {
                SubscriptionExpiryAction.CancelPrevious(trackedExpiry)
            } else {
                SubscriptionExpiryAction.None
            }
        }

        if (accessUntilMs <= 0L) {
            return if (trackedExpiry > 0L) {
                SubscriptionExpiryAction.CancelPrevious(trackedExpiry)
            } else {
                SubscriptionExpiryAction.None
            }
        }

        val remainingMs = accessUntilMs - nowMs
        val expiryLabel = MessageTemplateCatalog.formatDateArabic(accessUntilMs)

        // انتهت الصلاحية
        if (normalizedStatus == "EXPIRED" || remainingMs <= 0L) {
            store.putLong(trackedExpiryKey(accountKey), accessUntilMs)
            val key = sentExpiredEventKey(accountKey, accessUntilMs)
            return if (store.hasSentEvent(key)) {
                SubscriptionExpiryAction.None
            } else {
                SubscriptionExpiryAction.SendExpired(
                    eventKey = key,
                    expiryMs = accessUntilMs,
                    expiryLabel = expiryLabel
                )
            }
        }

        // الاشتراك نشط وتبقى أكثر من 3 أيام: أعد الجدولة وألغِ التنبيه القديم إن وجد
        if (remainingMs > THREE_DAYS_MS) {
            store.putLong(trackedExpiryKey(accountKey), accessUntilMs)
            return if (trackedExpiry != accessUntilMs) {
                SubscriptionExpiryAction.Reschedule(
                    newTriggerAtMs = accessUntilMs - THREE_DAYS_MS,
                    newExpiryMs = accessUntilMs
                )
            } else {
                SubscriptionExpiryAction.None
            }
        }

        // الاشتراك نشط وتبقى 3 أيام أو أقل: أرسل مرة واحدة فقط لهذه الدورة
        store.putLong(trackedExpiryKey(accountKey), accessUntilMs)
        val key = sent3DayEventKey(accountKey, accessUntilMs)
        if (store.hasSentEvent(key)) {
            return SubscriptionExpiryAction.None
        }
        val daysLeft = ceil(remainingMs.toDouble() / DAY_MS.toDouble()).toInt().coerceIn(1, 3)
        return SubscriptionExpiryAction.SendExpiringIn3Days(
            eventKey = key,
            daysLeft = daysLeft,
            expiryMs = accessUntilMs,
            expiryLabel = expiryLabel
        )
    }

    fun markSent(eventKey: String, nowMs: Long = System.currentTimeMillis()) {
        store.markSentEvent(eventKey, nowMs)
    }

    fun cancelForAccount(accountId: String) {
        val accountKey = accountId.trim().ifBlank { "default" }
        val trackedExpiry = store.getLong(trackedExpiryKey(accountKey))
        if (trackedExpiry > 0L) {
            store.removeEvent(sent3DayEventKey(accountKey, trackedExpiry))
            store.removeEvent(sentExpiredEventKey(accountKey, trackedExpiry))
            store.removeKey(trackedExpiryKey(accountKey))
        }
    }
}
