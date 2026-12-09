package com.example.sync

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

object MoneyUtils {
    const val DEFAULT_CURRENCY_CODE: String = "YER"

    val APPROVED_PLAN_CURRENCIES: List<String> = listOf(
        "YER",
        "SAR",
        "USD",
        "AED",
        "EGP",
        "OMR",
        "KWD",
        "QAR",
        "BHD",
        "JOD",
        "IQD",
        "EUR"
    )

    private val CURRENCY_ALIASES: Map<String, String> = mapOf(
        "YER" to "YER",
        "ريال يمني" to "YER",
        "ر.ي" to "YER",
        "ريال" to "YER",
        "SAR" to "SAR",
        "ريال سعودي" to "SAR",
        "ر.س" to "SAR",
        "USD" to "USD",
        "دولار" to "USD",
        "دولار أمريكي" to "USD",
        "AED" to "AED",
        "درهم إماراتي" to "AED",
        "EGP" to "EGP",
        "جنيه مصري" to "EGP",
        "OMR" to "OMR",
        "ريال عماني" to "OMR",
        "KWD" to "KWD",
        "دينار كويتي" to "KWD",
        "QAR" to "QAR",
        "ريال قطري" to "QAR",
        "BHD" to "BHD",
        "دينار بحريني" to "BHD",
        "JOD" to "JOD",
        "دينار أردني" to "JOD",
        "IQD" to "IQD",
        "دينار عراقي" to "IQD",
        "EUR" to "EUR",
        "يورو" to "EUR"
    )

    fun normalizePlanCurrency(raw: String?, fallback: String = DEFAULT_CURRENCY_CODE): String {
        val cleaned = raw?.trim().orEmpty()
        if (cleaned.isEmpty()) return fallback
        val directUpper = cleaned.uppercase(Locale.US)
        if (directUpper in APPROVED_PLAN_CURRENCIES) {
            return directUpper
        }
        return CURRENCY_ALIASES[cleaned]
            ?: CURRENCY_ALIASES[directUpper]
            ?: fallback
    }

    fun isApprovedPlanCurrency(raw: String?): Boolean {
        val cleaned = raw?.trim()?.uppercase(Locale.US).orEmpty()
        return cleaned in APPROVED_PLAN_CURRENCIES
    }

    data class CurrencyMetadata(
        val code: String,
        val name: String,
        val symbol: String,
        val flag: String
    )

    val CURRENCY_CATALOG: Map<String, CurrencyMetadata> = linkedMapOf(
        "YER" to CurrencyMetadata("YER", "ريال يمني", "ر.ي", "🇾🇪"),
        "SAR" to CurrencyMetadata("SAR", "ريال سعودي", "ر.س", "🇸🇦"),
        "USD" to CurrencyMetadata("USD", "دولار أمريكي", "$", "💵"),
        "AED" to CurrencyMetadata("AED", "درهم إماراتي", "د.إ", "🇦🇪"),
        "EGP" to CurrencyMetadata("EGP", "جنيه مصري", "ج.م", "🇪🇬"),
        "OMR" to CurrencyMetadata("OMR", "ريال عماني", "ر.ع", "🇴🇲"),
        "KWD" to CurrencyMetadata("KWD", "دينار كويتي", "د.ك", "🇰🇼"),
        "QAR" to CurrencyMetadata("QAR", "ريال قطري", "ر.ق", "🇶🇦"),
        "BHD" to CurrencyMetadata("BHD", "دينار بحريني", "د.ب", "🇧🇭"),
        "JOD" to CurrencyMetadata("JOD", "دينار أردني", "د.أ", "🇯🇴"),
        "IQD" to CurrencyMetadata("IQD", "دينار عراقي", "د.ع", "🇮🇶"),
        "EUR" to CurrencyMetadata("EUR", "يورو", "€", "🇪🇺")
    )

    fun getCurrencyMetadata(
        currency: String?,
        explicitName: String? = null,
        explicitSymbol: String? = null
    ): CurrencyMetadata {
        val code = normalizePlanCurrency(currency)
        val base = CURRENCY_CATALOG[code] ?: CurrencyMetadata(code, code, code, "💱")
        val resolvedName = explicitName?.trim().takeIf { !it.isNullOrBlank() } ?: base.name
        val resolvedSymbol = explicitSymbol?.trim().takeIf { !it.isNullOrBlank() } ?: base.symbol
        return base.copy(name = resolvedName, symbol = resolvedSymbol)
    }

    fun formatPlanDisplayPrice(
        amount: Double,
        currency: String = DEFAULT_CURRENCY_CODE,
        currencyName: String = "",
        currencySymbol: String = ""
    ): String {
        val meta = getCurrencyMetadata(currency, currencyName, currencySymbol)
        val num = formatNumber2(amount)
        return "$num ${meta.symbol} (${meta.name})"
    }

    fun roundMoney2(value: Double): Double {
        if (!value.isFinite()) return 0.0
        return BigDecimal.valueOf(value)
            .setScale(2, RoundingMode.HALF_UP)
            .toDouble()
    }

    fun formatMoney2(amount: Double, currency: String = DEFAULT_CURRENCY_CODE): String {
        val safeAmount = roundMoney2(amount)
        val formatted = String.format(Locale.US, "%.2f", safeAmount)
        val rawCode = currency.trim().ifBlank { DEFAULT_CURRENCY_CODE }
        val code = if (rawCode.matches(Regex("^[A-Za-z]{2,5}$"))) rawCode.uppercase(Locale.US) else rawCode
        return "$formatted $code"
    }

    fun formatNumber2(amount: Double): String {
        return String.format(Locale.US, "%.2f", roundMoney2(amount))
    }

    fun computeDiscountedPrice(price: Double, discountPercent: Double): Double {
        val safePrice = price.coerceAtLeast(0.0)
        val safeDiscount = discountPercent.coerceIn(0.0, 100.0)
        val multiplier = (100.0 - safeDiscount) / 100.0
        return roundMoney2(safePrice * multiplier)
    }
}
