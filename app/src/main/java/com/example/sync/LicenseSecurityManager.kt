package com.example.sync

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import com.example.util.SecurePrefsHelper
import org.json.JSONObject
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/**
 * Cryptographic license seal & monotonic clock integrity guard.
 *
 * Uses Android Keystore HMAC-SHA256 (with JVM fallback for Robolectric unit tests)
 * to seal license fields in encrypted preferences and detect SQLite / clock tampering.
 */
object LicenseSecurityManager {
    private const val TAG = "LicenseSecurity"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val HMAC_KEY_ALIAS = "smart_worker_license_hmac_v1"
    private val jvmFallbackHmacKeyLazy: SecretKey by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        SecretKeySpec(ByteArray(32).also { SecureRandom().nextBytes(it) }, "HmacSHA256")
    }
    private const val PREFS_SEAL = "license_integrity_seal_v1"
    private const val KEY_SEAL_PREFIX = "seal_v1_"
    private const val KEY_CLOCK_GUARD = "clock_guard_v1"

    private data class SealedLicenseSnapshot(
        val localUserId: String,
        val deviceId: String,
        val accountStatus: String,
        val trialStartedAt: Long,
        val trialEndsAt: Long,
        val accessUntil: Long,
        val trialOperationsLimit: Int,
        val trialOperationsUsed: Int,
        val graceUntil: Long?,
        val accountTier: String,
        val maxWorkers: Int,
        val createdAt: Long
    )

    @Synchronized
    fun sealLicense(context: Context, account: LocalAccountEntity) {
        if (account.localUserId.isBlank() || account.deviceId.isBlank()) return
        try {
            val payload = canonicalPayload(account)
            val sig = signPayload(payload)
            val wrapper = JSONObject()
                .put("payload", payload)
                .put("sig", sig)
                .toString()
            val encrypted = SecurePrefsHelper.encryptSecret(wrapper)
            if (encrypted.isBlank()) {
                Log.e(TAG, "License seal not persisted because secure encryption is unavailable")
                return
            }
            val sealKey = sealStorageKey(account.deviceId)
            prefs(context).edit()
                .putString(sealKey, encrypted)
                .apply()
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to seal license snapshot: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    /**
     * Checks whether the supplied [LocalAccountEntity] exhibits signs of unauthorized local
     * privilege escalation (e.g., SQLite modification of `accountStatus`, `accessUntil`,
     * `trialEndsAt`, `trialStartedAt`, `trialOperationsLimit`, or `deviceId`).
     *
     * Restrictive status downgrades (`SUSPENDED`, `BLOCKED`, `PENDING_PAYMENT`, `EXPIRED`) are
     * never masked so explicit lockdowns remain intact.
     */
    @Synchronized
    fun isLicenseTampered(context: Context, account: LocalAccountEntity?): Boolean {
        if (account == null || account.deviceId.isBlank()) return false
        val sealKey = sealStorageKey(account.deviceId)
        val rawStored = prefs(context).getString(sealKey, null)?.trim() ?: return false
        if (rawStored.isBlank()) return false

        val sealed = decodeAndVerifySeal(rawStored) ?: return true

        // Only validate against the sealed record for this user & installation anchor
        if (sealed.localUserId != account.localUserId) {
            return true
        }
        if (account.deviceId != sealed.deviceId) {
            return true
        }
        if (account.createdAt != sealed.createdAt) {
            return true
        }

        // Allow strictly more-restrictive statuses (e.g. local enforcement or admin lock)
        if (account.accountStatus == AccountStatus.SUSPENDED ||
            account.accountStatus == AccountStatus.BLOCKED ||
            account.accountStatus == AccountStatus.PENDING_PAYMENT
        ) {
            return false
        }

        // Detect unauthorized privilege elevation or window extension
        val sealedRank = privilegeRank(sealed.accountStatus)
        val currentRank = privilegeRank(account.accountStatus)
        if (currentRank > sealedRank) return true
        if (account.accessUntil > sealed.accessUntil) return true
        if (account.trialEndsAt > sealed.trialEndsAt) return true
        if (account.trialStartedAt > sealed.trialStartedAt) return true
        if ((account.graceUntil ?: 0L) > (sealed.graceUntil ?: 0L)) return true
        if (account.trialOperationsLimit == 0 && sealed.trialOperationsLimit > 0) return true
        if (sealed.trialOperationsLimit > 0 && account.trialOperationsLimit > sealed.trialOperationsLimit) return true
        if (account.trialOperationsUsed < sealed.trialOperationsUsed) return true
        if (account.accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true) &&
            !sealed.accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)
        ) {
            return true
        }
        if (account.maxWorkers > sealed.maxWorkers) return true

        return false
    }

    @Synchronized
    fun recordMonotonicClockAnchor(
        context: Context,
        deviceId: String,
        wallMs: Long,
        elapsedMs: Long
    ): Pair<Long, Long> {
        val storageKey = clockStorageKey(deviceId)
        val raw = prefs(context).getString(storageKey, null)?.trim()
        var bestWall = wallMs
        var bestElapsed = elapsedMs
        if (!raw.isNullOrBlank()) {
            try {
                val decrypted = SecurePrefsHelper.decryptSecret(raw)
                val obj = JSONObject(decrypted)
                val payload = obj.optString("payload", "")
                val sig = obj.optString("sig", "")
                if (payload.isNotBlank() && verifyPayloadSignature(payload, sig)) {
                    val data = JSONObject(payload)
                    val prevWall = data.optLong("wallMs", 0L)
                    val prevElapsed = data.optLong("elapsedMs", 0L)
                    if (prevWall > 0L && elapsedMs >= prevElapsed) {
                        val advanced = prevWall + (elapsedMs - prevElapsed)
                        if (advanced > bestWall) bestWall = advanced
                    }
                    if (prevWall > bestWall) bestWall = prevWall
                    if (prevElapsed > bestElapsed && elapsedMs < prevElapsed) {
                        // Device rebooted; keep prevWall floor and reset elapsed anchor
                        bestElapsed = elapsedMs
                    } else if (prevElapsed > bestElapsed) {
                        bestElapsed = prevElapsed
                    }
                }
            } catch (_: Exception) {
                // Keep computed bestWall floor
            }
        }
        try {
            val payload = JSONObject()
                .put("wallMs", bestWall)
                .put("elapsedMs", bestElapsed)
                .toString()
            val wrapper = JSONObject()
                .put("payload", payload)
                .put("sig", signPayload(payload))
                .toString()
            val encrypted = SecurePrefsHelper.encryptSecret(wrapper)
            if (encrypted.isBlank()) {
                Log.e(TAG, "Clock anchor not persisted because secure encryption is unavailable")
                return bestWall to bestElapsed
            }
            prefs(context).edit()
                .putString(storageKey, encrypted)
                .apply()
        } catch (_: Exception) {
        }
        return bestWall to bestElapsed
    }

    @Synchronized
    fun isClockRewindDetected(
        context: Context,
        deviceId: String,
        rawWallNow: Long,
        elapsedNow: Long
    ): Boolean {
        val raw = prefs(context).getString(clockStorageKey(deviceId), null)?.trim().orEmpty()
        if (raw.isBlank()) return false
        return try {
            val decrypted = SecurePrefsHelper.decryptSecret(raw)
            val obj = JSONObject(decrypted)
            val payload = obj.optString("payload", "")
            val sig = obj.optString("sig", "")
            if (payload.isBlank() || !verifyPayloadSignature(payload, sig)) {
                return true
            }
            val data = JSONObject(payload)
            val prevWall = data.optLong("wallMs", 0L)
            val prevElapsed = data.optLong("elapsedMs", 0L)
            val monotonicFloor = if (prevWall > 0L && elapsedNow >= prevElapsed) {
                prevWall + (elapsedNow - prevElapsed)
            } else {
                prevWall
            }
            // Allow 15 minutes of normal NTP/timezone jitter; larger backwards rewind flags tamper
            monotonicFloor > 0L && rawWallNow + 900_000L < monotonicFloor
        } catch (_: Exception) {
            true
        }
    }

    @Synchronized
    fun clearForTests(context: Context) {
        prefs(context).edit().clear().commit()
    }

    private fun privilegeRank(status: String): Int = when (status) {
        AccountStatus.ACTIVE -> 4
        AccountStatus.TRIAL -> 3
        AccountStatus.GRACE_PERIOD -> 2
        AccountStatus.PENDING_PAYMENT -> 1
        AccountStatus.EXPIRED, AccountStatus.SUSPENDED, AccountStatus.BLOCKED -> 0
        else -> 0
    }

    private fun clockStorageKey(deviceId: String): String =
        "${KEY_CLOCK_GUARD}_${sha256Prefix(deviceId)}"

    private fun sealStorageKey(deviceId: String): String =
        "$KEY_SEAL_PREFIX${sha256Prefix(deviceId)}"

    private fun sha256Prefix(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(16)

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_SEAL, Context.MODE_PRIVATE)

    private fun canonicalPayload(a: LocalAccountEntity): String {
        return JSONObject()
            .put("localUserId", a.localUserId)
            .put("deviceId", a.deviceId)
            .put("accountStatus", a.accountStatus)
            .put("trialStartedAt", a.trialStartedAt)
            .put("trialEndsAt", a.trialEndsAt)
            .put("accessUntil", a.accessUntil)
            .put("trialOperationsLimit", a.trialOperationsLimit)
            .put("trialOperationsUsed", a.trialOperationsUsed)
            .put("graceUntil", a.graceUntil ?: -1L)
            .put("accountTier", a.accountTier.ifBlank { AccountTier.INDIVIDUAL }.uppercase())
            .put("maxWorkers", a.maxWorkers.coerceAtLeast(1))
            .put("createdAt", a.createdAt)
            .toString()
    }

    private fun decodeAndVerifySeal(rawStored: String): SealedLicenseSnapshot? {
        return try {
            val decrypted = SecurePrefsHelper.decryptSecret(rawStored)
            if (decrypted.isBlank()) return null
            val wrapper = JSONObject(decrypted)
            val payload = wrapper.optString("payload", "")
            val sig = wrapper.optString("sig", "")
            if (payload.isBlank() || sig.isBlank()) return null
            if (!verifyPayloadSignature(payload, sig)) return null
            val obj = JSONObject(payload)
            val graceRaw = obj.optLong("graceUntil", -1L)
            SealedLicenseSnapshot(
                localUserId = obj.getString("localUserId"),
                deviceId = obj.getString("deviceId"),
                accountStatus = obj.getString("accountStatus"),
                trialStartedAt = obj.getLong("trialStartedAt"),
                trialEndsAt = obj.getLong("trialEndsAt"),
                accessUntil = obj.getLong("accessUntil"),
                trialOperationsLimit = obj.getInt("trialOperationsLimit"),
                trialOperationsUsed = obj.getInt("trialOperationsUsed"),
                graceUntil = if (graceRaw > 0L) graceRaw else null,
                accountTier = obj.optString("accountTier", AccountTier.INDIVIDUAL),
                maxWorkers = obj.optInt("maxWorkers", 1),
                createdAt = obj.getLong("createdAt")
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun signPayload(payload: String): String {
        val macBytes = computeHmac(payload.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(macBytes, Base64.NO_WRAP)
    }

    private fun verifyPayloadSignature(payload: String, storedSigB64: String): Boolean {
        return try {
            val expected = computeHmac(payload.toByteArray(Charsets.UTF_8))
            val actual = Base64.decode(storedSigB64, Base64.NO_WRAP)
            MessageDigest.isEqual(expected, actual)
        } catch (_: Exception) {
            false
        }
    }

    private fun computeHmac(data: ByteArray): ByteArray {
        return try {
            val key = getOrCreateKeystoreHmacKey()
            Mac.getInstance("HmacSHA256").run {
                init(key)
                doFinal(data)
            }
        } catch (t: Throwable) {
            if (!SecurePrefsHelper.isJvmFallbackAllowedForRuntime()) {
                throw IllegalStateException("AndroidKeyStore HMAC unavailable; refusing non-test HMAC fallback", t)
            }
            val fallbackKey = getJvmFallbackHmacKey()
            Mac.getInstance("HmacSHA256").run {
                init(fallbackKey)
                doFinal(data)
            }
        }
    }

    @Synchronized
    private fun getOrCreateKeystoreHmacKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = (ks.getEntry(HMAC_KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
        if (existing != null) return existing
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            throw UnsupportedOperationException("AndroidKeyStore HMAC requires API 23+")
        }
        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            HMAC_KEY_ALIAS,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        ).build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    private fun getJvmFallbackHmacKey(): SecretKey = jvmFallbackHmacKeyLazy
}
