package com.example.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat

data class DeviceSimSlot(
    val subscriptionId: Int,
    val slotIndex: Int,
    val displayLabel: String,
    val carrierName: String,
    val phoneNumber: String,
    val isFromSystem: Boolean
)

/**
 * Reads active SIM information from Android's SubscriptionManager when available and permitted.
 * Falls back cleanly to generic Arabic labels ("الشريحة 1" / "الشريحة 2") without inventing
 * fake carrier logos or brand names.
 */
object SimSubscriptionHelper {
    private const val PREFS_NAME = "sim_selection_prefs"
    private const val KEY_SELECTED_SUB_ID = "selected_sim_subscription_id"

    val GENERIC_FALLBACK_SLOTS: List<DeviceSimSlot> = listOf(
        DeviceSimSlot(
            subscriptionId = -1,
            slotIndex = 0,
            displayLabel = "الشريحة 1",
            carrierName = "",
            phoneNumber = "",
            isFromSystem = false
        ),
        DeviceSimSlot(
            subscriptionId = -2,
            slotIndex = 1,
            displayLabel = "الشريحة 2",
            carrierName = "",
            phoneNumber = "",
            isFromSystem = false
        )
    )

    fun hasReadPhoneStatePermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun getAvailableSimSlots(context: Context): List<DeviceSimSlot> {
        if (!hasReadPhoneStatePermission(context)) {
            return GENERIC_FALLBACK_SLOTS
        }
        return try {
            val manager = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as? SubscriptionManager
                ?: return GENERIC_FALLBACK_SLOTS
            @Suppress("MissingPermission")
            val activeList = manager.activeSubscriptionInfoList.orEmpty()
            if (activeList.isEmpty()) {
                return GENERIC_FALLBACK_SLOTS
            }
            activeList
                .sortedBy { it.simSlotIndex }
                .map { info ->
                    val slotNumber = (info.simSlotIndex.coerceAtLeast(0)) + 1
                    val rawDisplay = info.displayName?.toString()?.trim().orEmpty()
                    val rawCarrier = info.carrierName?.toString()?.trim().orEmpty()
                    val resolvedNumber = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        try {
                            @Suppress("MissingPermission")
                            manager.getPhoneNumber(info.subscriptionId).trim()
                        } catch (_: Exception) {
                            ""
                        }
                    } else {
                        @Suppress("DEPRECATION")
                        info.number?.trim().orEmpty()
                    }
                    val label = when {
                        rawDisplay.isNotBlank() && rawCarrier.isNotBlank() &&
                            !rawDisplay.equals(rawCarrier, ignoreCase = true) ->
                            "الشريحة $slotNumber • $rawDisplay ($rawCarrier)"
                        rawDisplay.isNotBlank() -> "الشريحة $slotNumber • $rawDisplay"
                        rawCarrier.isNotBlank() -> "الشريحة $slotNumber • $rawCarrier"
                        else -> "الشريحة $slotNumber"
                    }
                    DeviceSimSlot(
                        subscriptionId = info.subscriptionId,
                        slotIndex = info.simSlotIndex,
                        displayLabel = label,
                        carrierName = rawCarrier,
                        phoneNumber = resolvedNumber,
                        isFromSystem = true
                    )
                }
        } catch (_: SecurityException) {
            GENERIC_FALLBACK_SLOTS
        } catch (_: Exception) {
            GENERIC_FALLBACK_SLOTS
        }
    }

    fun getSelectedSubscriptionId(context: Context): Int {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_SELECTED_SUB_ID, GENERIC_FALLBACK_SLOTS.first().subscriptionId)
    }

    fun setSelectedSubscriptionId(context: Context, subscriptionId: Int) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putInt(KEY_SELECTED_SUB_ID, subscriptionId).apply()
    }
}
