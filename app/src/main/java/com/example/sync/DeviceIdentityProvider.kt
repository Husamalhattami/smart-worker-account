package com.example.sync

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import java.security.MessageDigest
import java.util.UUID

data class DeviceMetadata(
    val deviceId: String,
    val deviceModel: String,
    val osVersion: String,
    val appVersion: String,
    val versionCode: Int
)

object DeviceIdentityProvider {
    private const val PREFS_NAME = "sync_identity_prefs"
    private const val KEY_DEVICE_ID = "persistent_device_id"
    private const val KEY_LOCAL_USER_ID = "persistent_local_user_id"
    private const val GENERIC_EMULATOR_ANDROID_ID = "9774d56d682e549c"

    @SuppressLint("HardwareIds")
    internal fun computeHardwareAnchoredDeviceId(context: Context): String? {
        val androidId = try {
            Settings.Secure.getString(
                context.applicationContext.contentResolver,
                Settings.Secure.ANDROID_ID
            )?.trim()
        } catch (_: Exception) {
            null
        }
        if (androidId.isNullOrBlank() || androidId.equals(GENERIC_EMULATOR_ANDROID_ID, ignoreCase = true)) {
            return null
        }
        val fingerprintInput = listOf(
            androidId.lowercase(),
            Build.BOARD.orEmpty(),
            Build.BRAND.orEmpty(),
            Build.DEVICE.orEmpty(),
            Build.HARDWARE.orEmpty()
        ).joinToString("|")
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(fingerprintInput.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }.take(32)
        return "dev-${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20, 32)}"
    }

    @Synchronized
    fun getOrCreateDeviceId(context: Context): String {
        // Prefer hardware-anchored ANDROID_ID so uninstalling/reinstalling on the same device
        // keeps the same server device fingerprint and cannot reset the 15-day free trial.
        val hardwareId = computeHardwareAnchoredDeviceId(context)
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!hardwareId.isNullOrBlank()) {
            val saved = prefs.getString(KEY_DEVICE_ID, null)?.trim()
            if (saved != hardwareId) {
                prefs.edit().putString(KEY_DEVICE_ID, hardwareId).apply()
            }
            return hardwareId
        }

        val existing = prefs.getString(KEY_DEVICE_ID, null)?.trim()
        if (!existing.isNullOrBlank()) return existing

        val generated = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_ID, generated).apply()
        return generated
    }

    @Synchronized
    fun getOrCreateLocalUserId(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY_LOCAL_USER_ID, null)?.trim()
        if (!existing.isNullOrBlank()) return existing

        val generated = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_LOCAL_USER_ID, generated).apply()
        return generated
    }

    @Synchronized
    fun persistLocalUserId(context: Context, localUserId: String) {
        val clean = localUserId.trim()
        if (clean.isBlank()) return
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LOCAL_USER_ID, clean)
            .apply()
    }

    fun getDeviceMetadata(context: Context): DeviceMetadata {
        val deviceId = getOrCreateDeviceId(context)
        val model = listOfNotNull(
            Build.MANUFACTURER?.takeIf { it.isNotBlank() },
            Build.MODEL?.takeIf { it.isNotBlank() }
        ).joinToString(" ").ifBlank { "Android Device" }
        val osVer = "Android ${Build.VERSION.RELEASE ?: Build.VERSION.SDK_INT}"
        return DeviceMetadata(
            deviceId = deviceId,
            deviceModel = model,
            osVersion = osVer,
            appVersion = com.example.BuildConfig.VERSION_NAME,
            versionCode = com.example.BuildConfig.VERSION_CODE
        )
    }
}
