package com.example.util

import org.json.JSONObject
import java.util.Locale

/**
 * Formats user-visible error messages with deterministic, secret-safe error codes
 * (`[كود الخطأ: <CODE>]`) so failures can be diagnosed quickly from screenshots or logs.
 */
object AppErrorFormatter {
    private const val CODE_MARKER = "[كود الخطأ:"

    private val NUMERIC_STATUS_REGEX = Regex("""(?:\b|\[)(?:16:\s*|statusCode=)?(284\d{2}|125\d{2}|[1-9]\d{1,4})(?:\]|\b|:)""")

    private val STRIP_CODE_REGEX = Regex("""\s*\[كود الخطأ:[^\]]*\]""")

    fun containsCode(message: String): Boolean = message.contains(CODE_MARKER)

    fun stripCode(message: String): String = message.replace(STRIP_CODE_REGEX, "").trim()

    fun withCode(message: String, code: String, replaceExisting: Boolean = false): String {
        val cleanMsg = message.trim()
        val cleanCode = sanitizeCodeToken(code)
        if (cleanCode.isBlank()) return cleanMsg
        val baseMsg = if (cleanMsg.contains(CODE_MARKER)) {
            if (!replaceExisting) return cleanMsg
            stripCode(cleanMsg)
        } else {
            cleanMsg
        }
        return if (baseMsg.isBlank()) {
            "حدث خطأ $CODE_MARKER $cleanCode]"
        } else {
            "$baseMsg $CODE_MARKER $cleanCode]"
        }
    }

    fun httpCode(prefix: String, httpStatus: Int, rawBody: String? = null): String {
        val safePrefix = sanitizeCodeToken(prefix).ifBlank { "APP" }
        val detail = extractServerCode(rawBody)
        return if (detail.isNullOrBlank()) {
            "$safePrefix-HTTP-$httpStatus"
        } else {
            "$safePrefix-HTTP-$httpStatus-$detail"
        }
    }

    fun networkCode(prefix: String, detail: String? = null): String {
        val safePrefix = sanitizeCodeToken(prefix).ifBlank { "APP" }
        val lower = detail.orEmpty().lowercase(Locale.US)
        val suffix = when {
            lower.contains("timeout") || lower.contains("timed out") -> "-TIMEOUT"
            lower.contains("unknownhost") || lower.contains("dns") || lower.contains("unable to resolve host") -> "-DNS"
            lower.contains("ssl") || lower.contains("handshake") || lower.contains("cert") -> "-SSL"
            lower.contains("connect") || lower.contains("refused") -> "-CONN"
            else -> ""
        }
        return "$safePrefix-NET$suffix"
    }

    fun exceptionCode(prefix: String, throwable: Throwable?): String {
        val safePrefix = sanitizeCodeToken(prefix).ifBlank { "APP" }
        val name = throwable?.javaClass?.simpleName
            ?.takeIf { it.isNotBlank() }
            ?.let(::sanitizeCodeToken)
            ?: "EXCEPTION"
        return "$safePrefix-$name"
    }

    fun playServicesCode(prefix: String, type: String? = null, detail: String? = null): String {
        val safePrefix = sanitizeCodeToken(prefix).ifBlank { "GSI" }
        val rawDetail = detail.orEmpty()
        val numMatch = NUMERIC_STATUS_REGEX.find(rawDetail)?.groupValues?.getOrNull(1)
        val typeShort = type.orEmpty()
            .substringAfterLast('.')
            .replace("EXCEPTION", "", ignoreCase = true)
            .let(::sanitizeCodeToken)
            .take(24)
        return listOfNotNull(
            safePrefix,
            numMatch?.takeIf { it.isNotBlank() },
            typeShort.takeIf { it.isNotBlank() && it != safePrefix }
        ).joinToString("-")
    }

    fun extractServerCode(rawBody: String?): String? {
        val trimmed = rawBody?.trim().orEmpty()
        if (trimmed.isBlank()) return null
        if (trimmed.startsWith("{")) {
            try {
                val obj = JSONObject(trimmed)
                val code = obj.optString("error_code", "")
                    .ifBlank { obj.optString("code", "") }
                    .ifBlank { obj.optString("error", "") }
                    .trim()
                if (code.isNotBlank()) {
                    return sanitizeCodeToken(code).take(32)
                }
            } catch (_: Exception) {
                // Fall through to plain-text pattern matching
            }
        }
        val knownCodes = listOf(
            "EMAIL_CONFIRMATION_REQUIRED",
            "REAUTH_REQUIRED",
            "42703",
            "42P01",
            "42883",
            "42501",
            "23505",
            "22P02",
            "PGRST202",
            "PGRST204",
            "PGRST116",
            "sms_send_failed",
            "phone_provider_disabled",
            "phone_exists",
            "invalid_credentials",
            "email_not_confirmed",
            "user_already_exists",
            "over_request_rate_limit",
            "signup_disabled"
        )
        val matched = knownCodes.firstOrNull { trimmed.contains(it, ignoreCase = true) }
        return matched?.let { sanitizeCodeToken(it).take(32) }
    }

    private fun sanitizeCodeToken(raw: String): String {
        return raw.trim()
            .replace(Regex("[^A-Za-z0-9_.-]+"), "_")
            .trim('_', '-', '.')
            .uppercase(Locale.US)
    }
}
