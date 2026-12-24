package com.example.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class DashboardMoneyFormattingTest {

    @Test
    fun integralAmountsUseGroupedWholeNumbers() {
        assertEquals("0", formatDashboardMoney(0.0))
        assertEquals("1,234", formatDashboardMoney(1234.0))
        assertEquals("-1,234", formatDashboardMoney(-1234.0))
    }

    @Test
    fun fractionalAmountsAreRoundedToTwoDecimalPlacesWithoutTruncation() {
        assertEquals("12.75", formatDashboardMoney(12.75))
        assertEquals("12.35", formatDashboardMoney(12.345))
        assertEquals("12.34", formatDashboardMoney(12.344))
        assertEquals("1,234.50", formatDashboardMoney(1234.5))
        assertEquals("-0.25", formatDashboardMoney(-0.25))
    }

    @Test
    fun nonFiniteValuesAreSafelyNormalized() {
        assertEquals("0", formatDashboardMoney(Double.NaN))
        assertEquals("0", formatDashboardMoney(Double.POSITIVE_INFINITY))
    }
}
