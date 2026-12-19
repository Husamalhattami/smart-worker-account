package com.example.util

import java.util.Locale

object InviteReferralHelper {
    private val REF_TAG_REGEX = Regex("""\s*\[ref:([A-Za-z0-9_-]{3,24})]""")

    fun codeForUser(localUserId: String?): String {
        val cleaned = localUserId
            .orEmpty()
            .replace("-", "")
            .filter { it.isLetterOrDigit() }
            .uppercase(Locale.US)
        if (cleaned.isBlank()) return "SW-000001"
        return "SW-" + cleaned.take(6).padEnd(6, '0')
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

    const val DEFAULT_REWARD_DAYS = 30
    const val REWARD_TARGET_LABEL = "يُمنح للداعي (صاحب الرمز) عند تأكيد الاشتراك أو موافقة الإدارة"
    const val REWARD_VALUE_LABEL = "+$DEFAULT_REWARD_DAYS يوم اشتراك مجاني"
    const val REWARD_CONDITION_LABEL = "تُحتسب الدعوة مرة واحدة لكل حساب جديد حقيقي، وتُمنع دعوة النفس أو تكرار المكافأة لنفس الحساب."

    object ReferralStatus {
        const val PENDING = "PENDING"
        const val ELIGIBLE = "ELIGIBLE"
        const val GRANTED = "GRANTED"
        const val REJECTED = "REJECTED"
    }

    fun statusArabic(status: String): String = when (status.uppercase(Locale.US)) {
        ReferralStatus.GRANTED -> "تم منح المكافأة"
        ReferralStatus.ELIGIBLE -> "مستحقة للمنح"
        ReferralStatus.REJECTED -> "مرفوضة"
        else -> "معلقة بانتظار المراجعة"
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
