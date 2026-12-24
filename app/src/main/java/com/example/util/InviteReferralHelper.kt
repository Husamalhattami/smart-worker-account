package com.example.util

import java.util.Locale

object InviteReferralHelper {
    private val REF_TAG_REGEX = Regex("""\s*\[ref:([A-Za-z0-9_-]{3,24})]""")

    const val OFFICIAL_APP_LINK_DEFAULT = ""
    const val MISSING_REFERRAL_CODE_MESSAGE =
        "لا يتوفر رمز دعوة حقيقي مرتبط بحسابك الحالي بعد. يُرجى تسجيل الدخول أو المزامنة لتفعيل رمز الدعوة الخاص بك."

    fun codeForUser(localUserId: String?): String {
        val cleaned = localUserId
            .orEmpty()
            .replace("-", "")
            .filter { it.isLetterOrDigit() }
            .uppercase(Locale.US)
        if (cleaned.length < 4) return ""
        return "SW-" + cleaned.take(6).padEnd(6, '0')
    }

    fun isOwnValidInviteCode(rawCode: String?, currentLocalUserId: String?): Boolean {
        val expected = codeForUser(currentLocalUserId)
        if (expected.isBlank()) return false
        val actual = normalizeCode(rawCode)
        return actual.isNotBlank() && actual == expected
    }

    fun buildInvitationMessage(
        referralCode: String?,
        appLink: String = OFFICIAL_APP_LINK_DEFAULT
    ): MessageRenderResult {
        val normalized = normalizeCode(referralCode)
        if (normalized.isBlank() || !isValidCodeFormat(normalized)) {
            return MessageRenderResult.ValidationError(
                templateId = MessageTemplateId.REFERRAL_INVITATION,
                reason = MISSING_REFERRAL_CODE_MESSAGE
            )
        }
        val cleanLink = appLink.trim()
        val vars = buildMap {
            put("REFERRAL_CODE", normalized)
            if (cleanLink.isNotBlank()) put("APP_LINK", cleanLink)
        }
        return MessageTemplateCatalog.render(MessageTemplateId.REFERRAL_INVITATION, vars)
    }

    /**
     * ينشئ Intent مشاركة محلية عبر Android Sharesheet فقط (من شريحة/تطبيقات هاتف المستخدم الشخصية).
     * لا يستخدم Smart SMS Gateway ولا يرسل أي رسالة تلقائيًا.
     */
    fun buildLocalShareIntent(messageText: String): android.content.Intent =
        android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(android.content.Intent.EXTRA_SUBJECT, "دعوة لتجربة حساب العامل الذكي")
            putExtra(android.content.Intent.EXTRA_TEXT, messageText)
        }

    fun openLocalInvitationSharesheet(
        context: android.content.Context,
        referralCode: String?,
        appLink: String = OFFICIAL_APP_LINK_DEFAULT
    ): Result<String> {
        return when (val rendered = buildInvitationMessage(referralCode, appLink)) {
            is MessageRenderResult.Success -> {
                val chooser = android.content.Intent.createChooser(
                    buildLocalShareIntent(rendered.message.body),
                    "مشاركة دعوة حساب العامل الذكي"
                )
                try {
                    context.startActivity(chooser)
                    Result.success(rendered.message.body)
                } catch (t: Throwable) {
                    Result.failure(IllegalStateException("تعذر فتح نافذة المشاركة على هذا الجهاز.", t))
                }
            }
            is MessageRenderResult.MissingVariables ->
                Result.failure(IllegalStateException(rendered.errorMessage))
            is MessageRenderResult.ValidationError ->
                Result.failure(IllegalStateException(rendered.reason))
        }
    }

    fun normalizeCode(raw: String?): String {
        val compact = raw.orEmpty()
            .trim()
            .replace(" ", "")
            .uppercase(Locale.US)
        if (compact.isBlank()) return ""
        return if (compact.startsWith("SW-")) {
            compact
        } else if (compact.startsWith("SW") && compact.length > 2) {
            "SW-" + compact.removePrefix("SW")
        } else {
            "SW-$compact"
        }
    }

    fun isValidCodeFormat(raw: String?): Boolean {
        val norm = normalizeCode(raw)
        if (norm.isBlank()) return true
        val body = norm.removePrefix("SW-")
        return body.length in 4..16 && body.all { it.isLetterOrDigit() }
    }

    fun cleanDisplayName(raw: String?): String {
        return raw.orEmpty()
            .replace(REF_TAG_REGEX, "")
            .replace(Regex("\\s{2,}"), " ")
            .trim()
    }

    fun extractReferredByCode(raw: String?): String? {
        val match = REF_TAG_REGEX.find(raw.orEmpty()) ?: return null
        val extracted = match.groupValues.getOrNull(1)?.trim().orEmpty()
        return extracted.takeIf { it.isNotBlank() }?.let(::normalizeCode)
    }

    const val REWARD_TARGET_LABEL = "يحددها مدير التطبيق يدوياً (للداعي أو المدعو)"
    const val REWARD_VALUE_LABEL = "تُحدد يدوياً من الإدارة (أيام / باقة / نقاط / مكافأة أخرى)"
    const val REWARD_CONDITION_LABEL = "تراجع الإدارة كل دعوة وتعتمد المكافأة مرة واحدة فقط لكل حساب جديد، وتُمنع دعوة النفس أو تكرار المنح."

    object ReferralStatus {
        const val PENDING = "PENDING"
        const val ELIGIBLE = "ELIGIBLE"
        const val GRANTED = "GRANTED"
        const val REJECTED = "REJECTED"
    }

    object RewardType {
        const val DAYS = "DAYS"
        const val PLAN = "PLAN"
        const val POINTS = "POINTS"
        const val OTHER = "OTHER"
    }

    object RewardTarget {
        const val REFERRER = "REFERRER"
        const val INVITED = "INVITED"
    }

    const val SOURCE_APP_SMART_WORKER = "SMART_WORKER_ACCOUNT"

    object SmsRequestStatus {
        const val PENDING = "PENDING"
        const val PROCESSING = "PROCESSING"
        const val SENDING = "SENDING"
        const val SENT = "SENT"
        const val FAILED = "FAILED"
        const val RETRY = "RETRY"
        const val REJECTED = "REJECTED"
        const val CANCELLED = "CANCELLED"
    }

    fun isValidYemeniSmsPhone(rawPhone: String?): Boolean {
        // Match the database RPC's ASCII-only normalization exactly.
        val digits = rawPhone.orEmpty().filter { it in '0'..'9' }
        return digits.matches(Regex("^(?:967)?7[0-9]{8}$"))
    }

    fun resolveSmsRetryPhone(
        storedPhone: String?,
        rewardTarget: String,
        referrerPhone: String?,
        invitedPhone: String?
    ): String {
        if (isValidYemeniSmsPhone(storedPhone)) return storedPhone.orEmpty()
        val currentBeneficiaryPhone = if (rewardTarget.trim().equals(RewardTarget.INVITED, ignoreCase = true)) {
            invitedPhone
        } else {
            referrerPhone
        }
        return currentBeneficiaryPhone.orEmpty().takeIf(::isValidYemeniSmsPhone).orEmpty()
    }

    fun canRetrySms(
        status: String,
        isAuthorized: Boolean,
        sourceApp: String,
        phone: String,
        retryCount: Int,
        maxRetries: Int
    ): Boolean {
        val normStatus = status.trim().uppercase(Locale.US)
        val normSource = sourceApp.trim().uppercase(Locale.US)
        val underLimit = maxRetries <= 0 || retryCount < maxRetries
        return normStatus == SmsRequestStatus.FAILED &&
            isAuthorized &&
            normSource == SOURCE_APP_SMART_WORKER &&
            isValidYemeniSmsPhone(phone) &&
            underLimit
    }

    fun isRewardSmsRequestQueued(status: String): Boolean =
        status.trim().uppercase(Locale.US) in setOf(
            SmsRequestStatus.PENDING,
            SmsRequestStatus.PROCESSING,
            SmsRequestStatus.SENDING,
            SmsRequestStatus.SENT,
            SmsRequestStatus.FAILED,
            SmsRequestStatus.RETRY,
            SmsRequestStatus.REJECTED,
            SmsRequestStatus.CANCELLED
        )

    fun statusArabic(status: String): String = when (status.uppercase(Locale.US)) {
        ReferralStatus.GRANTED -> "تم منح المكافأة"
        ReferralStatus.ELIGIBLE -> "مستحقة للمراجعة"
        ReferralStatus.REJECTED -> "مرفوضة"
        else -> "معلقة بانتظار المراجعة"
    }

    fun rewardTypeArabic(rewardType: String): String = when (rewardType.uppercase(Locale.US)) {
        RewardType.DAYS -> "أيام اشتراك"
        RewardType.PLAN -> "باقة اشتراك"
        RewardType.POINTS -> "نقاط"
        RewardType.OTHER -> "مكافأة أخرى"
        else -> rewardType
    }

    fun rewardTargetArabic(target: String): String = when (target.uppercase(Locale.US)) {
        RewardTarget.INVITED -> "المدعو (المستخدم الجديد)"
        else -> "الداعي (صاحب الرمز)"
    }

    fun smsStatusArabic(status: String): String = when (status.uppercase(Locale.US)) {
        SmsRequestStatus.PENDING -> "بانتظار الإرسال"
        SmsRequestStatus.PROCESSING -> "قيد المعالجة"
        SmsRequestStatus.SENDING -> "جاري الإرسال"
        SmsRequestStatus.SENT -> "تم الإرسال"
        SmsRequestStatus.FAILED -> "فشل الإرسال"
        SmsRequestStatus.RETRY -> "إعادة المحاولة"
        SmsRequestStatus.REJECTED -> "مرفوض"
        SmsRequestStatus.CANCELLED -> "ملغى"
        else -> "غير مسجل"
    }

    fun formatRewardSummary(
        rewardType: String,
        rewardValue: String = "",
        rewardDays: Int = 0,
        rewardPlanName: String = "",
        pointsGranted: Int = 0
    ): String = when (rewardType.uppercase(Locale.US)) {
        RewardType.DAYS -> if (rewardDays > 0) "$rewardDays يوم اشتراك مجاني" else rewardValue.ifBlank { "أيام اشتراك" }
        RewardType.PLAN -> {
            val planLabel = rewardPlanName.ifBlank { rewardValue.ifBlank { "باقة اشتراك" } }
            if (rewardDays > 0) "باقة $planLabel لمدة $rewardDays يوم" else "باقة $planLabel"
        }
        RewardType.POINTS -> if (pointsGranted > 0) "$pointsGranted نقطة مكافأة" else rewardValue.ifBlank { "نقاط مكافأة" }
        RewardType.OTHER -> rewardValue.ifBlank { "مكافأة خاصة" }
        else -> rewardValue.ifBlank { "مكافأة" }
    }

    fun buildRewardSmsPreview(
        summary: String,
        reason: String,
        beneficiaryName: String = "",
        rewardTypeLabel: String = "",
        durationLabel: String = "",
        expiryDateLabel: String = ""
    ): String {
        val cleanReason = reason.trim().ifBlank { "مكافأة دعوة معتمدة من الإدارة" }
        val cleanSummary = summary.trim().ifBlank { "مكافأة دعوة" }
        val vars = buildMap {
            put("REWARD_SUMMARY", cleanSummary)
            put("REASON", cleanReason)
            if (beneficiaryName.isNotBlank()) put("BENEFICIARY_NAME", beneficiaryName)
            if (rewardTypeLabel.isNotBlank()) put("REWARD_TYPE", rewardTypeLabel)
            if (durationLabel.isNotBlank()) put("DURATION_LABEL", durationLabel)
            if (expiryDateLabel.isNotBlank()) put("EXPIRY_DATE", expiryDateLabel)
        }
        return when (val res = MessageTemplateCatalog.render(MessageTemplateId.REFERRAL_REWARD_GRANTED, vars)) {
            is MessageRenderResult.Success -> res.message.body
            is MessageRenderResult.MissingVariables -> res.errorMessage
            is MessageRenderResult.ValidationError -> res.reason
        }
    }

    fun sanitizeRealEmail(rawEmail: String?): String {
        val clean = rawEmail.orEmpty().trim()
        if (clean.isBlank()) return ""
        val lower = clean.lowercase(Locale.US)
        if (lower.endsWith("@phone.smartworker.app") || lower.endsWith("@smartworker.local")) {
            return ""
        }
        return clean
    }

    fun encodeDisplayNameWithReferral(
        displayName: String,
        referredByCode: String?,
        ownInviteCode: String? = null
    ): String {
        val cleanedName = cleanDisplayName(displayName).ifBlank { "مستخدم جديد" }
        val normalizedRef = normalizeCode(referredByCode)
        val normalizedOwn = ownInviteCode?.let(::normalizeCode).orEmpty()
        if (normalizedRef.isBlank() || (normalizedOwn.isNotBlank() && normalizedRef == normalizedOwn)) {
            return cleanedName
        }
        return "$cleanedName [ref:$normalizedRef]"
    }
}
