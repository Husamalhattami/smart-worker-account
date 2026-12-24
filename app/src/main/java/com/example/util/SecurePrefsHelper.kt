package com.example.util

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.BuildConfig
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
import javax.crypto.spec.SecretKeySpec

object SecurePrefsHelper {
    private const val TAG = "SecurePrefsHelper"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "smart_worker_session_aes_key_v1"
    private const val PREFIX_KEYSTORE = "v1:"
    private const val PREFIX_FALLBACK = "v1_jvm:"
    private const val PREFIX_PBKDF2 = "pbkdf2$"
    private const val PREFIX_SHA256 = "sha256$"
    private const val PBKDF2_ITERATIONS = 12_000
    private const val GCM_TAG_BITS = 128

    private val secureRandom = SecureRandom()
    private val jvmFallbackKeyLazy: SecretKey by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        SecretKeySpec(ByteArray(32).also { secureRandom.nextBytes(it) }, "AES")
    }

    fun isEncryptedSecret(stored: String?): Boolean {
        val value = stored?.trim().orEmpty()
        return value.startsWith(PREFIX_KEYSTORE) ||
            (isJvmFallbackAllowedForRuntime() && value.startsWith(PREFIX_FALLBACK))
    }

    internal fun isLegacyInsecureFallbackSecret(stored: String?): Boolean {
        return stored?.trim().orEmpty().startsWith(PREFIX_FALLBACK)
    }

    internal fun shouldAllowJvmFallback(debugBuild: Boolean, fingerprint: String): Boolean {
        return debugBuild && fingerprint.contains("robolectric", ignoreCase = true)
    }

    internal fun isJvmFallbackAllowedForRuntime(): Boolean {
        return shouldAllowJvmFallback(BuildConfig.DEBUG, Build.FINGERPRINT.orEmpty())
    }

    fun encryptSecret(plaintext: String): String {
        if (plaintext.isBlank()) return ""
        return try {
            val key = getOrCreateKeystoreSecretKey()
            encryptWithKey(key, PREFIX_KEYSTORE, plaintext)
        } catch (t: Throwable) {
            if (!isJvmFallbackAllowedForRuntime()) {
                Log.e(TAG, "AndroidKeyStore encryption unavailable; refusing non-test fallback (${t.javaClass.simpleName})")
                return ""
            }
            Log.w(TAG, "Using test-only JVM fallback key under Robolectric (${t.javaClass.simpleName})")
            encryptWithKey(getJvmFallbackKey(), PREFIX_FALLBACK, plaintext)
        }
    }

    fun decryptSecret(stored: String?): String {
        val value = stored?.trim().orEmpty()
        if (value.isBlank()) return ""
        return try {
            when {
                value.startsWith(PREFIX_KEYSTORE) -> {
                    val key = getOrCreateKeystoreSecretKey()
                    decryptWithKey(key, value.removePrefix(PREFIX_KEYSTORE))
                }
                value.startsWith(PREFIX_FALLBACK) -> {
                    if (!isJvmFallbackAllowedForRuntime()) {
                        Log.e(TAG, "Rejected legacy JVM fallback ciphertext outside Robolectric")
                        return ""
                    }
                    decryptWithKey(getJvmFallbackKey(), value.removePrefix(PREFIX_FALLBACK))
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
            "$PREFIX_PBKDF2$saltB64$$hashB64"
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
                storedHash.startsWith(PREFIX_PBKDF2) -> {
                    val parts = storedHash.removePrefix(PREFIX_PBKDF2).split("$")
                    if (parts.size != 2) return false
                    val salt = Base64.decode(parts[0], Base64.NO_WRAP)
                    val expected = Base64.decode(parts[1], Base64.NO_WRAP)
                    val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                    val spec = PBEKeySpec(enteredPin.toCharArray(), salt, PBKDF2_ITERATIONS, expected.size * 8)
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

    private fun getJvmFallbackKey(): SecretKey = jvmFallbackKeyLazy

    private fun encryptWithKey(key: SecretKey, prefix: String, plaintext: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val iv = if (prefix == PREFIX_KEYSTORE) {
            null
        } else {
            ByteArray(12).also { secureRandom.nextBytes(it) }
        }
        if (iv == null) {
            cipher.init(Cipher.ENCRYPT_MODE, key)
        } else {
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
