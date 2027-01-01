# V-22 — تشفير النسخ الاحتياطي: تصميم جاهز للتنفيذ (لم أطبّقه عمداً)

## لماذا لم أطبّقه الآن

هذه الترقية تغيّر **صيغة ملفات النسخ الاحتياطي** التي تمثل شبكة أمان بيانات المستخدم (رواتب، سحوبات، عهود). تطبيقها بلا مُصرِّف ولا جهاز اختبار يعني احتمال:
- إنتاج أرشيف لا يمكن استعادته (فقدان بيانات المستخدمين)،
- أو كسر استعادة النسخ القديمة.

لذلك سلّمتك هنا **التصميم الكامل + الشيفرة الجاهزة + خطة الاختبار**، بدل تعديل أعمى في 2,221 سطراً من `BackupManager`.

---

## الصيغة المقترحة (متوافقة مع القديم)

```
ملف النسخة الجديد:
┌────────┬─────────┬──────────┬──────────┬───────────────────────────┐
│ "SWBK1"│ ver=1   │ salt(16) │ iv(12)   │ AES-256-GCM(zip bytes)    │
└────────┴─────────┴──────────┴──────────┴───────────────────────────┘
```
- إن لم يوجد الترويسة `SWBK1` ⇒ الملف قديم غير مشفّر ⇒ يُستعاد بالمسار الحالي كما هو (توافق خلفي كامل).
- المفتاح: `PBKDF2-HMAC-SHA256(كلمة مرور المستخدم, salt, 150_000, 256-bit)`.
- لا تُخزَّن كلمة المرور إطلاقاً؛ تُطلب عند التصدير والاستعادة فقط.

## الشيفرة (Kotlin — `backup/BackupCrypto.kt` جديد)

```kotlin
package com.example.backup

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

object BackupCrypto {
    private val MAGIC = byteArrayOf('S'.code.toByte(), 'W'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte(), 1)
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val TAG_BITS = 128
    private const val ITERATIONS = 150_000

    fun isEncrypted(bytes: ByteArray): Boolean =
        bytes.size > MAGIC.size + SALT_LEN + IV_LEN &&
            (0 until MAGIC.size).all { bytes[it] == MAGIC[it] }

    fun encrypt(plainZip: ByteArray, password: CharArray): ByteArray {
        val salt = ByteArray(SALT_LEN).also { SecureRandom().nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { SecureRandom().nextBytes(it) }
        val key = deriveKey(password, salt)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        val body = cipher.doFinal(plainZip)
        return MAGIC + salt + iv + body
    }

    fun decrypt(payload: ByteArray, password: CharArray): ByteArray {
        require(isEncrypted(payload)) { "NOT_ENCRYPTED_BACKUP" }
        var off = MAGIC.size
        val salt = payload.copyOfRange(off, off + SALT_LEN); off += SALT_LEN
        val iv = payload.copyOfRange(off, off + IV_LEN); off += IV_LEN
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, deriveKey(password, salt), GCMParameterSpec(TAG_BITS, iv))
        return cipher.doFinal(payload, off, payload.size - off) // GCM: throws AEADBadTagException on wrong password
    }

    private fun deriveKey(password: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, ITERATIONS, 256)
        val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(raw, "AES")
    }
}
```

## نقاط الإدخال بالضبط

| الملف | السطر التقريبي | التعديل |
|---|---|---|
| `BackupManager.kt` | 757 (`buildFullBackupZipInternal`) | بعد إنتاج الأرشيف في الذاكرة: إن طُلبت كلمة مرور ⇒ `BackupCrypto.encrypt(bytes, pwd)` قبل الكتابة |
| `BackupManager.kt` | 1121 (`extractArchiveToDirectory`) | قبل فتح `ZipFile`: إن `BackupCrypto.isEncrypted(bytes)` ⇒ اطلب كلمة المرور، فُكّ التشفير إلى ملف مؤقت، ثم أكمل نفس المنطق |
| `ui/SalaryApp.kt` | حوار النسخ الاحتياطي | حقل كلمة مرور اختياري + تأكيدها؛ إلزامية للتصدير المشفّر |
| `sync/SyncManager.kt` | مسار الاستعادة السحابية | تمرير كلمة المرور من الحوار إلى `restoreFromStream` |

## خطة الاختبار (إلزامية قبل النشر)

1. تصدير **بدون** كلمة مرور ⇒ ملف يبدأ بـ`PK` ⇒ يُستعاد بالمسار القديم ✔
2. تصدير **بكلمة مرور** ⇒ يبدأ بـ`SWBK1` ⇒ الاستعادة بكلمة صحيحة تنجح ✔
3. الاستعادة بكلمة خاطئة ⇒ `AEADBadTagException` ⇒ رسالة عربية واضحة، **ولا يُلمس** أي بيانات محلية ✔
4. استعادة نسخة قديمة غير مشفّرة عبر النسخة الجديدة ⇒ تنجح ✔
5. ملف مبتور/تالف ⇒ رفض نظيف دون كتابة جزئية ✔
6. كلمة مرور 8 أحرف ⇒ زمن الاشتقاق ≤ 1.5 ثانية على جهاز متوسط (150k دورة) ✔

## بديل أرخص إن أردت التنفيذ فوراً

تشفير الأرشيف بمفتاح مشتق من **مفتاح Keystore الخاص بالجهاز** (بلا كلمة مرور) يحمي من التسريب عبر المشاركة/الرفع، لكنه لا يحمي إن انتقل الملف لجهاز آخر — أي تفقد النسخة قيمتها كوسيلة نقل/استعادة بين الأجهزة. لذلك الفكرة أعلاه (كلمة مرور) هي الصحيحة لمنتج تجاري.
