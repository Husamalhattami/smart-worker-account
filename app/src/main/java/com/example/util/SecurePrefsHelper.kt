package com.example.util

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

object SecurePrefsHelper {
    private const val TAG = "SecurePrefsHelper"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "smart_worker_session_aes_key_v1"
    private const val PREFIX_KEYSTORE = "v1:"
    private const val PREFIX_PBKDF2_LEGACY = "pbkdf2$"
    private const val PREFIX_PBKDF2_V2 = "pbkdf2v2$"
    private const val PREFIX_SHA256 = "sha256$"
    internal const val PBKDF2_ITERATIONS = 120_000
    internal const val LEGACY_PBKDF2_ITERATIONS = 12_000
    internal const val PIN_MAX_FAILED_ATTEMPTS = 5
    internal const val PIN_LOCKOUT_DURATION_MS = 5 * 60 * 1000L
    private const val PIN_LOCKOUT_PREFS = "pin_lockout_prefs"
    private const val KEY_PIN_FAILED_ATTEMPTS = "failed_attempts"
    private const val KEY_PIN_LOCKED_UNTIL_MS = "locked_until_ms"
    private const val GCM_TAG_BITS = 128

    private val secureRandom = SecureRandom()

    @Volatile
    private var testOnlyKeyProvider: (() -> SecretKey)? = null

    /** Strictly for JVM unit tests where AndroidKeyStore is unavailable. Always null in production. */
    internal fun setTestKeyProviderForTests(provider: (() -> SecretKey)?) {
        testOnlyKeyProvider = provider
    }

    fun isEncryptedSecret(stored: String?): Boolean {
        val trimmed = stored?.trim().orEmpty()
        return trimmed.startsWith(PREFIX_KEYSTORE)
    }

    fun encryptSecret(plaintext: String): String {
        if (plaintext.isBlank()) return ""
        return try {
            val testProvider = testOnlyKeyProvider
            if (testProvider != null) {
                encryptWithKey(testProvider(), PREFIX_KEYSTORE, plaintext, allowExplicitIv = true)
            } else {
                val key = getOrCreateKeystoreSecretKey()
                encryptWithKey(key, PREFIX_KEYSTORE, plaintext, allowExplicitIv = false)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "AndroidKeyStore encrypt unavailable (${t.javaClass.simpleName}); refusing insecure fallback storage")
            ""
        }
    }

    fun decryptSecret(stored: String?): String {
        val value = stored?.trim().orEmpty()
        if (value.isBlank()) return ""
        return try {
            when {
                value.startsWith(PREFIX_KEYSTORE) -> {
                    val key = testOnlyKeyProvider?.invoke() ?: getOrCreateKeystoreSecretKey()
                    decryptWithKey(key, value.removePrefix(PREFIX_KEYSTORE))
                }
                value.startsWith("v1_jvm:") -> {
                    // Legacy hardcoded-key format is retired for security; caller must re-authenticate.
                    Log.w(TAG, "Retired legacy fallback secret encountered; requiring re-authentication")
                    ""
                }
                else -> value // Legacy plaintext secret awaiting transparent migration
            }
        } catch (t: Throwable) {
            val prefix = value.substringBefore(':', missingDelimiterValue = "raw")
            Log.e(TAG, "Failed to decrypt stored secret (prefix=$prefix, err=${t.javaClass.simpleName}: ${t.message})")
            ""
        }
    }

    fun hashPin(pin: String): String {
        if (pin.isEmpty()) return ""
        val salt = ByteArray(16).also { secureRandom.nextBytes(it) }
        val saltB64 = Base64.encodeToString(salt, Base64.NO_WRAP)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            val spec = PBEKeySpec(pin.toCharArray(), salt, PBKDF2_ITERATIONS, 256)
            val hash = factory.generateSecret(spec).encoded
            spec.clearPassword()
            val hashB64 = Base64.encodeToString(hash, Base64.NO_WRAP)
            "$PREFIX_PBKDF2_V2$PBKDF2_ITERATIONS$$saltB64$$hashB64"
        } catch (_: Throwable) {
            val digest = sha256Salted(salt, pin)
            val hashB64 = Base64.encodeToString(digest, Base64.NO_WRAP)
            "$PREFIX_SHA256$saltB64$$hashB64"
        }
    }

    fun verifyPin(enteredPin: String, storedHash: String?): Boolean {
        if (enteredPin.isEmpty() || storedHash.isNullOrBlank()) return false
        return try {
            when {
                storedHash.startsWith(PREFIX_PBKDF2_V2) -> {
                    val parts = storedHash.removePrefix(PREFIX_PBKDF2_V2).split("$")
                    if (parts.size != 3) return false
                    val iters = parts[0].toIntOrNull() ?: return false
                    if (iters !in 1_000..1_000_000) return false
                    val salt = Base64.decode(parts[1], Base64.NO_WRAP)
                    val expected = Base64.decode(parts[2], Base64.NO_WRAP)
                    val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    val spec = PBEKeySpec(enteredPin.toCharArray(), salt, iters, expected.size * 8)
                    val actual = factory.generateSecret(spec).encoded
                    spec.clearPassword()
                    MessageDigest.isEqual(actual, expected)
                }
                storedHash.startsWith(PREFIX_PBKDF2_LEGACY) -> {
                    val parts = storedHash.removePrefix(PREFIX_PBKDF2_LEGACY).split("$")
                    if (parts.size != 2) return false
                    val salt = Base64.decode(parts[0], Base64.NO_WRAP)
                    val expected = Base64.decode(parts[1], Base64.NO_WRAP)
                    val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    val spec = PBEKeySpec(enteredPin.toCharArray(), salt, LEGACY_PBKDF2_ITERATIONS, expected.size * 8)
                    val actual = factory.generateSecret(spec).encoded
                    spec.clearPassword()
                    MessageDigest.isEqual(actual, expected)
                }
                storedHash.startsWith(PREFIX_SHA256) -> {
                    val parts = storedHash.removePrefix(PREFIX_SHA256).split("$")
                    if (parts.size != 2) return false
                    val salt = Base64.decode(parts[0], Base64.NO_WRAP)
                    val expected = Base64.decode(parts[1], Base64.NO_WRAP)
                    val actual = sha256Salted(salt, enteredPin)
                    MessageDigest.isEqual(actual, expected)
                }
                else -> {
                    MessageDigest.isEqual(
                        enteredPin.toByteArray(Charsets.UTF_8),
                        storedHash.toByteArray(Charsets.UTF_8)
                    )
                }
            }
        } catch (_: Throwable) {
            false
        }
    }

    /** Returns true if PIN entry is currently locked out after repeated failures. */
    fun isPinLockedOut(context: android.content.Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PIN_LOCKOUT_PREFS, android.content.Context.MODE_PRIVATE)
        val lockedUntil = prefs.getLong(KEY_PIN_LOCKED_UNTIL_MS, 0L)
        return lockedUntil > nowMs
    }

    /** Remaining lockout duration in seconds (0 if not locked). */
    fun remainingPinLockoutSeconds(context: android.content.Context, nowMs: Long = System.currentTimeMillis()): Int {
        val prefs = context.applicationContext.getSharedPreferences(PIN_LOCKOUT_PREFS, android.content.Context.MODE_PRIVATE)
        val lockedUntil = prefs.getLong(KEY_PIN_LOCKED_UNTIL_MS, 0L)
        val diff = lockedUntil - nowMs
        return if (diff > 0L) ((diff + 999L) / 1000L).toInt() else 0
    }

    /** Verifies PIN while enforcing a hard lockout after 5 consecutive failed attempts. */
    fun verifyPinWithLockout(
        context: android.content.Context,
        enteredPin: String,
        storedHash: String?,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PIN_LOCKOUT_PREFS, android.content.Context.MODE_PRIVATE)
        if (prefs.getLong(KEY_PIN_LOCKED_UNTIL_MS, 0L) > nowMs) {
            return false
        }
        val ok = verifyPin(enteredPin, storedHash)
        if (ok) {
            prefs.edit().remove(KEY_PIN_FAILED_ATTEMPTS).remove(KEY_PIN_LOCKED_UNTIL_MS).apply()
        } else {
            val attempts = prefs.getInt(KEY_PIN_FAILED_ATTEMPTS, 0) + 1
            val editor = prefs.edit().putInt(KEY_PIN_FAILED_ATTEMPTS, attempts)
            if (attempts >= PIN_MAX_FAILED_ATTEMPTS) {
                editor.putLong(KEY_PIN_LOCKED_UNTIL_MS, nowMs + PIN_LOCKOUT_DURATION_MS)
            }
            editor.apply()
        }
        return ok
    }

    fun resetPinLockout(context: android.content.Context) {
        context.applicationContext.getSharedPreferences(PIN_LOCKOUT_PREFS, android.content.Context.MODE_PRIVATE)
            .edit().clear().apply()
    }

    private fun sha256Salted(salt: ByteArray, value: String): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(salt)
        md.update(value.toByteArray(Charsets.UTF_8))
        return md.digest()
    }

    @Synchronized
    private fun getOrCreateKeystoreSecretKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
        if (existing != null) return existing
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            throw UnsupportedOperationException("AndroidKeyStore AES/GCM requires API 23+")
        }
        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    private fun encryptWithKey(
        key: SecretKey,
        prefix: String,
        plaintext: String,
        allowExplicitIv: Boolean
    ): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        if (!allowExplicitIv) {
            cipher.init(Cipher.ENCRYPT_MODE, key)
        } else {
            val iv = ByteArray(12).also { secureRandom.nextBytes(it) }
            cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        }
        val actualIv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val ivB64 = Base64.encodeToString(actualIv, Base64.NO_WRAP)
        val ctB64 = Base64.encodeToString(ciphertext, Base64.NO_WRAP)
        return "$prefix$ivB64:$ctB64"
    }

    private fun decryptWithKey(key: SecretKey, payload: String): String {
        val colonIdx = payload.indexOf(':')
        if (colonIdx <= 0) return ""
        val iv = Base64.decode(payload.substring(0, colonIdx), Base64.NO_WRAP)
        val ciphertext = Base64.decode(payload.substring(colonIdx + 1), Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(ciphertext), Charsets.UTF_8)
    }
}
