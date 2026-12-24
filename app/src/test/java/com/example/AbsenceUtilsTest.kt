package com.example

import com.example.util.AbsenceUtils
import org.junit.Assert.assertEquals
import org.junit.Test

class AbsenceUtilsTest {

    @Test
    fun zeroAndNegativeAbsenceAreNeverFormattedAsFullDay() {
        assertEquals("0 ساعة", AbsenceUtils.formatAbsenceHoursDescription(0.0))
        assertEquals("0 ساعة", AbsenceUtils.formatAbsenceHoursDescription(-1.0))
        assertEquals("0", AbsenceUtils.formatAbsenceHoursForInput(0.0))
        assertEquals("0", AbsenceUtils.formatAbsenceHoursForInput(-1.0))
    }

    @Test
    fun nonFiniteValuesAreHandledSafely() {
        assertEquals("0 ساعة", AbsenceUtils.formatAbsenceHoursDescription(Double.NaN))
        assertEquals("0", AbsenceUtils.formatAbsenceHoursForInput(Double.POSITIVE_INFINITY))
    }

    @Test
    fun fullDayAndPartialDayFormattingRemainStable() {
        assertEquals("12 ساعة (يوم كامل)", AbsenceUtils.formatAbsenceHoursDescription(12.0))
        assertEquals("ساعة ونصف", AbsenceUtils.formatAbsenceHoursDescription(1.5))
        assertEquals("1.30", AbsenceUtils.formatAbsenceHoursForInput(1.5))
    }

    @Test
    fun clockInputValidatesMinutesAndArabicDigits() {
        assertEquals(0.5, AbsenceUtils.parseAbsenceHours("٠:٣٠"), 0.001)
        assertEquals(0.0, AbsenceUtils.parseAbsenceHours("1:90"), 0.001)
        assertEquals(0.0, AbsenceUtils.parseAbsenceHours("1:30:00"), 0.001)
    }
}
