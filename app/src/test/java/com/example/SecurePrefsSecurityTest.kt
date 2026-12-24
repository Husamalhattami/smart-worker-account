package com.example

import com.example.util.SecurePrefsHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SecurePrefsSecurityTest {

    @Test
    fun bundledCryptoFallbackIsAllowedOnlyForDebugRobolectricRuntime() {
        assertTrue(SecurePrefsHelper.shouldAllowJvmFallback(true, "robolectric"))
        assertTrue(SecurePrefsHelper.shouldAllowJvmFallback(true, "ROBOLECTRIC-TEST"))
        assertFalse(SecurePrefsHelper.shouldAllowJvmFallback(false, "robolectric"))
        assertFalse(SecurePrefsHelper.shouldAllowJvmFallback(true, "google/panther/panther"))
        assertFalse(SecurePrefsHelper.shouldAllowJvmFallback(true, "google/sdk_gphone64_x86_64"))
        assertFalse(SecurePrefsHelper.shouldAllowJvmFallback(false, "google/panther/panther"))
    }

    @Test
    fun bundledFallbackCiphertextIsRecognizedOnlyInsideRobolectricTestRuntime() {
        assertTrue(SecurePrefsHelper.isEncryptedSecret("v1:AA==:AA=="))
        // The JVM fallback is AES-encrypted with an ephemeral test-only key. It is
        // recognized as encrypted only in Robolectric; production runtimes reject it.
        assertTrue(SecurePrefsHelper.isEncryptedSecret("v1_jvm:AA==:AA=="))
        assertTrue(SecurePrefsHelper.isLegacyInsecureFallbackSecret("v1_jvm:AA==:AA=="))
        assertFalse(SecurePrefsHelper.isLegacyInsecureFallbackSecret("v1:AA==:AA=="))
    }

    @Test
    fun secureSecretRoundTripsInTestRuntime() {
        val secret = "refresh-token-test-value"
        val encrypted = SecurePrefsHelper.encryptSecret(secret)

        assertTrue(encrypted.isNotBlank())
        assertTrue(SecurePrefsHelper.isEncryptedSecret(encrypted) ||
            SecurePrefsHelper.isLegacyInsecureFallbackSecret(encrypted))
        assertEquals(secret, SecurePrefsHelper.decryptSecret(encrypted))
    }
}
