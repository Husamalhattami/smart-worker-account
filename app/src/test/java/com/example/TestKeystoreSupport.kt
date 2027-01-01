package com.example

import com.example.util.SecurePrefsHelper
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Provides an ephemeral, randomly generated AES-256 key strictly for JVM/Robolectric unit tests
 * where AndroidKeyStore is unavailable. Never used in production code.
 */
internal object TestKeystoreSupport {
    private var activeKey: SecretKey? = null

    fun install() {
        val key = activeKey ?: KeyGenerator.getInstance("AES").apply {
            init(256)
        }.generateKey().also { activeKey = it }
        SecurePrefsHelper.setTestKeyProviderForTests { key }
    }

    fun uninstall() {
        SecurePrefsHelper.setTestKeyProviderForTests(null)
    }
}
