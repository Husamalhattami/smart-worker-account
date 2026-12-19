package com.example.util

import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.Color
import com.example.R

data class PhoneCountryOption(
    val isoCode: String,
    val nameAr: String,
    val nameEn: String,
    val dialCode: String,
    val flagEmoji: String,
    val isEnabled: Boolean
)

enum class YemenTelecomCarrier(
    val prefixes: List<String>,
    val nameAr: String,
    val nameEn: String,
    val brandColor: Color,
    val onBrandColor: Color,
    @DrawableRes val logoResId: Int
) {
    YEMEN_MOBILE(
        prefixes = listOf("77", "78"),
        nameAr = "يمن موبايل",
        nameEn = "Yemen Mobile",
        brandColor = Color(0xFFC62828),
        onBrandColor = Color.White,
        logoResId = R.drawable.ic_carrier_yemen_mobile
    ),
    SABAFON(
        prefixes = listOf("71"),
        nameAr = "سبأفون",
        nameEn = "Sabafon",
        brandColor = Color(0xFF0052A5),
        onBrandColor = Color.White,
        logoResId = R.drawable.ic_carrier_sabafon
    ),
    YOU(
        prefixes = listOf("73"),
        nameAr = "شركة YOU",
        nameEn = "YOU",
        brandColor = Color(0xFFFFC400),
        onBrandColor = Color(0xFF1A1A1A),
        logoResId = R.drawable.ic_carrier_you
    ),
    Y_TELECOM(
        prefixes = listOf("70"),
        nameAr = "شركة Y",
        nameEn = "Y",
        brandColor = Color(0xFF6A1B9A),
        onBrandColor = Color.White,
        logoResId = R.drawable.ic_carrier_y
    )
}

object PhoneCountryAndCarrierHelper {
    const val UNSUPPORTED_COUNTRY_MESSAGE = "التسجيل عبر رقم الهاتف غير مفعل حالياً لهذه الدولة"
    const val YEMEN_DIAL_CODE = "+967"
    const val YEMEN_LOCAL_LENGTH = 9

    val SUPPORTED_COUNTRIES: List<PhoneCountryOption> = listOf(
        PhoneCountryOption("YE", "اليمن", "Yemen", "+967", "🇾🇪", isEnabled = true),
        PhoneCountryOption("SA", "السعودية", "Saudi Arabia", "+966", "🇸🇦", isEnabled = false),
        PhoneCountryOption("AE", "الإمارات", "UAE", "+971", "🇦🇪", isEnabled = false),
        PhoneCountryOption("EG", "مصر", "Egypt", "+20", "🇪🇬", isEnabled = false),
        PhoneCountryOption("OM", "عُمان", "Oman", "+968", "🇴🇲", isEnabled = false),
        PhoneCountryOption("KW", "الكويت", "Kuwait", "+965", "🇰🇼", isEnabled = false),
        PhoneCountryOption("QA", "قطر", "Qatar", "+974", "🇶🇦", isEnabled = false),
        PhoneCountryOption("BH", "البحرين", "Bahrain", "+973", "🇧🇭", isEnabled = false),
        PhoneCountryOption("JO", "الأردن", "Jordan", "+962", "🇯🇴", isEnabled = false),
        PhoneCountryOption("IQ", "العراق", "Iraq", "+964", "🇮🇶", isEnabled = false)
    )

    val DEFAULT_COUNTRY: PhoneCountryOption = SUPPORTED_COUNTRIES.first()

    fun stripBidiControls(input: String): String =
        input.replace(Regex("[\\u200E\\u200F\\u202A-\\u202E\\u2066-\\u2069\\uFEFF]"), "")

    fun normalizeAsciiDigits(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                in '٠'..'٩' -> sb.append(('0'.code + (ch.code - '٠'.code)).toChar())
                in '۰'..'۹' -> sb.append(('0'.code + (ch.code - '۰'.code)).toChar())
                in '0'..'9' -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /**
     * Extracts up to 9 local Yemeni mobile digits (stripping +967 / 00967 / 967 / leading 0 if pasted).
     */
    fun sanitizeYemeniLocalInput(raw: String): String {
        val cleaned = stripBidiControls(raw).trim()
        if (cleaned.contains('@')) return ""
        var digits = normalizeAsciiDigits(cleaned)
        if (digits.startsWith("00967") && digits.length > 5) {
            digits = digits.drop(5)
        } else if (digits.startsWith("967") && digits.length > 9) {
            digits = digits.drop(3)
        }
        if (digits.startsWith("07") && digits.length == 10) {
            digits = digits.drop(1)
        }
        return digits.take(YEMEN_LOCAL_LENGTH)
    }

    fun detectYemenCarrier(localDigitsRaw: String): YemenTelecomCarrier? {
        val cleaned = stripBidiControls(localDigitsRaw).trim()
        if (cleaned.isEmpty() || cleaned.contains('@')) return null
        if (cleaned.startsWith("+") && !cleaned.startsWith("+967")) return null
        val rawDigitsOnly = normalizeAsciiDigits(cleaned)
        if (rawDigitsOnly.startsWith("00") && !rawDigitsOnly.startsWith("00967")) return null

        val digits = sanitizeYemeniLocalInput(cleaned)
        if (digits.length < 2) return null
        val prefix = digits.take(2)
        return YemenTelecomCarrier.entries.firstOrNull { carrier ->
            carrier.prefixes.contains(prefix)
        }
    }

    /**
     * Strictly detects a Yemeni carrier from any stored/displayed phone string (+967..., 00967..., 07..., 7...).
     * Rejects emails, letters, foreign dial codes, < 2 digits, > 9 local digits, and non-Yemen prefixes.
     */
    fun detectYemenCarrierFromAnyPhone(rawPhone: String): YemenTelecomCarrier? {
        val cleaned = stripBidiControls(rawPhone).trim()
        if (cleaned.isEmpty() || cleaned.contains('@')) return null
        if (cleaned.any { it.isLetter() }) return null
        val compact = cleaned.replace(Regex("[\\s\\-().]"), "")
        if (compact.startsWith("+") && !compact.startsWith("+967")) return null
        var digits = normalizeAsciiDigits(compact)
        if (digits.isEmpty()) return null
        if (digits.startsWith("00")) {
            if (!digits.startsWith("00967")) return null
            digits = digits.drop(5)
        } else if (compact.startsWith("+967")) {
            digits = digits.drop(3)
        } else if (digits.startsWith("967") && digits.length >= 11) {
            digits = digits.drop(3)
        }
        if (digits.startsWith("07") && digits.length >= 9) {
            digits = digits.drop(1)
        }
        if (digits.length < 2 || digits.length > YEMEN_LOCAL_LENGTH) return null
        val prefix = digits.take(2)
        return YemenTelecomCarrier.entries.firstOrNull { carrier ->
            carrier.prefixes.contains(prefix)
        }
    }

    fun isValidYemenLocalNumber(localDigitsRaw: String): Boolean {
        val digits = sanitizeYemeniLocalInput(localDigitsRaw)
        return digits.length == YEMEN_LOCAL_LENGTH && detectYemenCarrier(digits) != null
    }

    fun toE164YemenPhone(localDigitsRaw: String): String {
        val digits = sanitizeYemeniLocalInput(localDigitsRaw)
        return "$YEMEN_DIAL_CODE$digits"
    }

    fun validateCountryAndYemenPhone(
        country: PhoneCountryOption,
        localDigitsRaw: String
    ): String? {
        if (!country.isEnabled || country.dialCode != YEMEN_DIAL_CODE) {
            return AppErrorFormatter.withCode(UNSUPPORTED_COUNTRY_MESSAGE, "PHONE-COUNTRY-DISABLED")
        }
        val digits = normalizeAsciiDigits(localDigitsRaw)
        if (digits.length != YEMEN_LOCAL_LENGTH) {
            return AppErrorFormatter.withCode(
                "يرجى إدخال رقم هاتف يمني مكون من 9 أرقام فقط",
                "PHONE-LEN-9"
            )
        }
        if (detectYemenCarrier(digits) == null) {
            return AppErrorFormatter.withCode(
                "الرقم يجب أن يبدأ بأحد نطاقات الشبكات اليمنية (77، 78، 71، 73، 70)",
                "PHONE-CARRIER-UNKNOWN"
            )
        }
        return null
    }
}
