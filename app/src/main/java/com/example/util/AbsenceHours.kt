package com.example.util

/**
 * Normalizes legacy absence-hour values before they affect financial calculations.
 * A zero or negative value is not a full-day absence; full-day absence is stored as 12 hours.
 */
object AbsenceHours {
    fun normalize(hours: Double): Double {
        if (!hours.isFinite()) return 0.0
        return hours.coerceIn(0.0, 12.0)
    }
}
