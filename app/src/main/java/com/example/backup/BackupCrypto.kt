package com.example.backup

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class BackupWrongPasswordException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Encrypts and decrypts Smart Worker backup archives using the SWBK1 envelope format:
 * [5B ASCII "SWBK1"][1B version=1][4B BE iterations][16B salt][12B GCM IV][AES-256-GCM ciphertext+16B tag]
 * The full 38-byte header is passed as GCM AAD so any header tampering invalidates the auth tag.
 */
object BackupCrypto {
    val MAGIC: ByteArray = "SWBK1".toByteArray(Charsets.US_ASCII)
    const val FORMAT_VERSION: Byte = 1
    const val DEFAULT_PBKDF2_ITERATIONS = 120_000
    const val MIN_PASSWORD_LENGTH = 6
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val KEY_BITS = 256
    private const val GCM_TAG_BITS = 128
    private const val HEADER_BYTES = 5 + 1 + 4 + SALT_BYTES + IV_BYTES // 38 bytes
    private const val MIN_ITERATIONS = 10_000
    private const val MAX_ITERATIONS = 1_000_000

    private val secureRandom = SecureRandom()

    fun isEncryptedHeader(header: ByteArray, length: Int = header.size): Boolean {
        if (length < MAGIC.size) return false
        for (i in MAGIC.indices) {
            if (header[i] != MAGIC[i]) return false
        }
        return true
    }

    fun isEncryptedFile(file: File): Boolean {
        if (!file.exists() || file.length() < MAGIC.size.toLong()) return false
        val header = ByteArray(MAGIC.size)
        val read = FileInputStream(file).use { it.read(header) }
        return isEncryptedHeader(header, read)
    }

    fun encryptBytes(
        plaintext: ByteArray,
        password: CharArray,
        iterations: Int = DEFAULT_PBKDF2_ITERATIONS
    ): ByteArray {
        require(password.isNotEmpty()) { "كلمة مرور تشفير النسخة الاحتياطية مطلوبة." }
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "عدد تكرارات PBKDF2 غير صالح." }

        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }
        val header = ByteBuffer.allocate(HEADER_BYTES)
            .put(MAGIC)
            .put(FORMAT_VERSION)
            .putInt(iterations)
            .put(salt)
            .put(iv)
            .array()

        val keyBytes = deriveKey(password, salt, iterations)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(header)
            val ciphertext = cipher.doFinal(plaintext)
            ByteArray(header.size + ciphertext.size).apply {
                System.arraycopy(header, 0, this, 0, header.size)
                System.arraycopy(ciphertext, 0, this, header.size, ciphertext.size)
            }
        } finally {
            keyBytes.fill(0)
        }
    }

    fun decryptBytes(encrypted: ByteArray, password: CharArray): ByteArray {
        if (encrypted.size <= HEADER_BYTES + 16) {
            throw IllegalArgumentException("ملف النسخة الاحتياطية المشفّرة تالف أو غير مكتمل.")
        }
        val header = encrypted.copyOfRange(0, HEADER_BYTES)
        if (!isEncryptedHeader(header, header.size)) {
            throw IllegalArgumentException("ترويسة ملف النسخة الاحتياطية المشفّرة غير صالحة.")
        }
        val buf = ByteBuffer.wrap(header)
        buf.position(MAGIC.size)
        val version = buf.get()
        if (version != FORMAT_VERSION) {
            throw IllegalArgumentException("إصدار تشفير النسخة الاحتياطية غير مدعوم ($version).")
        }
        val iterations = buf.int
        if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) {
            throw IllegalArgumentException("معاملات تشفير النسخة الاحتياطية غير صالحة.")
        }
        val salt = ByteArray(SALT_BYTES).also { buf.get(it) }
        val iv = ByteArray(IV_BYTES).also { buf.get(it) }
        val ciphertext = encrypted.copyOfRange(HEADER_BYTES, encrypted.size)

        val keyBytes = deriveKey(password, salt, iterations)
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(header)
            cipher.doFinal(ciphertext)
        } catch (e: AEADBadTagException) {
            throw BackupWrongPasswordException("كلمة المرور غير صحيحة أو أن ملف النسخة الاحتياطية تعرّض للتعديل.", e)
        } finally {
            keyBytes.fill(0)
        }
    }

    fun encryptFile(
        inputFile: File,
        outputFile: File,
        password: CharArray,
        iterations: Int = DEFAULT_PBKDF2_ITERATIONS
    ) {
        val plain = inputFile.readBytes()
        val encrypted = encryptBytes(plain, password, iterations)
        plain.fill(0)
        FileOutputStream(outputFile).use { out ->
            out.write(encrypted)
            out.fd.sync()
        }
    }

    fun decryptFile(
        encryptedFile: File,
        outputFile: File,
        password: CharArray
    ) {
        val encrypted = encryptedFile.readBytes()
        val plain = decryptBytes(encrypted, password)
        try {
            FileOutputStream(outputFile).use { out ->
                out.write(plain)
                out.fd.sync()
            }
        } finally {
            plain.fill(0)
        }
    }

    private fun deriveKey(password: CharArray, salt: ByteArray, iterations: Int): ByteArray {
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val spec = PBEKeySpec(password, salt, iterations, KEY_BITS)
        return try {
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
