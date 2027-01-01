package com.example.util

object ArabicNumbersToWords {
    private val ones = arrayOf("", "واحد", "اثنان", "ثلاثة", "أربعة", "خمسة", "ستة", "سبعة", "ثمانية", "تسعة", "عشرة", "أحد عشر", "اثنا عشر", "ثلاثة عشر", "أربعة عشر", "خمسة عشر", "ستة عشر", "سبعة عشر", "ثمانية عشر", "تسعة عشر")
    private val tens = arrayOf("", "عشرة", "عشرون", "ثلاثون", "أربعون", "خمسون", "ستون", "سبعون", "ثمانون", "تسعون")
    private val hundreds = arrayOf("", "مائة", "مائتان", "ثلاثمائة", "أربعمائة", "خمسمائة", "ستمائة", "سبعمائة", "ثمانمائة", "تسعمائة")

    fun convert(number: Int): String = convert(number.toLong())

    fun convert(number: Long): String {
        if (number == 0L) return "صفر"
        if (number == Long.MIN_VALUE) return "عدد سالب كبير جداً"
        if (number < 0L) return "ناقص " + convert(-number)

        var result = ""

        // Billions
        if (number >= 1_000_000_000L) {
            val billionPart = number / 1_000_000_000L
            val remaining = number % 1_000_000_000L
            val billionStr = when (billionPart) {
                1L -> "مليار"
                2L -> "ملياران"
                in 3L..10L -> "${convert(billionPart)} مليارات"
                else -> "${convert(billionPart)} مليار"
            }
            result += billionStr
            if (remaining > 0L) {
                result += " و " + convert(remaining)
            }
            return result
        }

        // Millions
        if (number >= 1_000_000L) {
            val millionPart = number / 1_000_000L
            val remaining = number % 1_000_000L
            val millionStr = when (millionPart) {
                1L -> "مليون"
                2L -> "مليونان"
                in 3L..10L -> "${convert(millionPart)} ملايين"
                else -> "${convert(millionPart)} مليون"
            }
            result += millionStr
            if (remaining > 0L) {
                result += " و " + convert(remaining)
            }
            return result
        }

        // Thousands
        if (number >= 1_000L) {
            val thousandPart = number / 1_000L
            val remaining = number % 1_000L
            val thousandStr = when (thousandPart) {
                1L -> "ألف"
                2L -> "ألفين"
                in 3L..10L -> "${ones[thousandPart.toInt()]} آلاف"
                else -> "${convert(thousandPart)} ألف"
            }
            result += thousandStr
            if (remaining > 0L) {
                result += " و " + convert(remaining)
            }
            return result
        }

        // Hundreds
        if (number >= 100L) {
            val hundredPart = (number / 100L).toInt()
            val remaining = number % 100L
            result += hundreds[hundredPart]
            if (remaining > 0L) {
                result += " و " + convert(remaining)
            }
            return result
        }

        // Tens & Ones
        if (number >= 20L) {
            val tenPart = (number / 10L).toInt()
            val onePart = (number % 10L).toInt()
            if (onePart > 0) {
                result += ones[onePart] + " و " + tens[tenPart]
            } else {
                result += tens[tenPart]
            }
            return result
        }

        // Below 20
        result += ones[number.toInt()]
        return result
    }
}
