package com.example.sync

import android.content.Context
import android.os.Build
import com.example.BuildConfig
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

    @Synchronized
    fun getOrCreateDeviceId(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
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
            appVersion = BuildConfig.VERSION_NAME,
            versionCode = BuildConfig.VERSION_CODE
        )
    }
}
