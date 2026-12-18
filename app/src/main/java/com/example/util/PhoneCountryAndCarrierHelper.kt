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
    @DrawableRes val logoResId: Int
) {
    YEMEN_MOBILE(
        prefixes = listOf("77", "78"),
        nameAr = "يمن موبايل",
        nameEn = "Yemen Mobile",
        brandColor = Color(0xFFB71C1C),
        logoResId = R.drawable.ic_carrier_yemen_mobile
    ),
    SABAFON(
        prefixes = listOf("71"),
        nameAr = "سبأفون",
        nameEn = "Sabafon",
        brandColor = Color(0xFF0D47A1),
        logoResId = R.drawable.ic_carrier_sabafon
    ),
    YOU(
        prefixes = listOf("73"),
        nameAr = "شركة YOU",
        nameEn = "YOU",
        brandColor = Color(0xFFEF6C00),
        logoResId = R.drawable.ic_carrier_you
    ),
    Y_TELECOM(
        prefixes = listOf("70"),
        nameAr = "شركة Y",
        nameEn = "Y",
        brandColor = Color(0xFF6A1B9A),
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
        var digits = normalizeAsciiDigits(raw)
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
        val digits = sanitizeYemeniLocalInput(localDigitsRaw)
        if (digits.length < 2) return null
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
