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
