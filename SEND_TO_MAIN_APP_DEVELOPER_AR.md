# رسالة إلى مطوّر تطبيق «حساب العامل الذكي»

> انسخ هذه الرسالة كاملة وأرسلها له. كل بند فيها مرفق بموقعه في الكود ومعيار القبول.

---

## مرحباً،

أُجري تدقيق أمني كامل على التطبيق وقاعدة البيانات (`uhltmyilhsjusssvughr`). **أُغلقت 8 ثغرات من جهة الخادم والقاعدة، ولا تحتاج منك أي تعديل مقابلها.** ما يلي هو **ما يحتاج يدك فعلياً** في كود التطبيق، مرتّباً بالأولوية.

---

## أولاً: ما تغيّر في الخادم ولا يجب أن تعكسه بالعكس

| ما تم | التفصيل |
|---|---|
| `profiles` صار محمياً على مستوى الأعمدة | `UPDATE` من العميل مسموح فقط لـ`display_name, phone, email, language, notifications_enabled, updated_at`. حقول `account_tier, daily_op_limit, operations_used, points_balance, is_admin, access_until` **ممنوعة** وتُرفض بـ`42501` |
| `user_notifications` | `INSERT` و`DELETE` **مسحوبان** من `authenticated`. مسموح `UPDATE(read_at)` فقط |
| قوالب الرسائل | `message_templates` هي المصدر الوحيد، وقد أُعيدت كتابتها لتكون **مقطع SMS واحد**: `OTP_ACTIVATION` 59 حرفاً، `OTP_PHONE_VERIFICATION` 58، `OTP_PASSWORD_RESET` 61 — `version = 2` |
| `otp_requests` | أُضيف تنظيف تلقائي: الرموز تُمسح بعد 10 دقائق، والطلبات المعلّقة تُعاد/تُنهى تلقائياً |
| **دالة جديدة: `ensure_current_profile(p_display_name, p_phone, p_email) → jsonb`** | تعيد نفس مخرجات `fetch_account_status`، وتُنشئ الملف الشخصي إن لم يوجد. **هذا هو إصلاح فشل الدخول بالهاتف** |
| `AndroidManifest.xml` | `allowBackup="false"` (تم في الفرع) |
| `res/xml/file_paths.xml` | حُذف `<external-path path="." />` (تم في الفرع) |

---

## ثانياً: المهام المطلوبة منك

### 🔴 M-1 · تنظيف مسار V-03 الميت — `SupabaseClient.kt`
- **السطر 3026–3070:** الدالة `ensureOwnProfileFallback` تحاول أولاً RPC `ensure_current_profile` ✅ ثم تسقط إلى `POST /rest/v1/profiles` (**السطر 3070**).
- **المشكلة:** فرع الـPOST **لا يمكن أن ينجح أبداً** بعد تحصين أعمدة `profiles`؛ وجوده يجعل تشخيص أي فشل مستحيلاً ويوهم المستخدم أن الحساب «قيد الإنشاء».
- **المطلوب:**
  1. أبقِ نداء `ensure_current_profile` كما هو (الدالة موجودة الآن).
  2. احذف/أوقف فرع الـ`POST /rest/v1/profiles` نهائياً، واستبدله برسالة خطأ عربية واضحة عند فشل الـRPC.
  3. تأكد أن `parseAccountStatus` تقرأ `found` و`phone_verified` من رد الدالة (الرد المُختبَر: `found=true, phone_verified=true, account_status=TRIAL`).
- **معيار القبول:** حساب جديد برقم هاتف ⇒ يُنشأ `profiles` تلقائياً، ولا يظهر أي طلب `POST /profiles` في السجل.

### 🔴 M-2 · منع إساءة إعادة إرسال رمز التفعيل (V-07)
- **الموضع:** شاشة التحقق (`PhoneAuthComponents.kt` / `MandatoryPhoneLinkScreen.kt`) ومسار `create_phone_link_challenge`.
- **المطلوب:**
  1. عدّاد إعادة إرسال **60 ثانية** يُعطّل الزر ويظهر وقتاً متبقياً.
  2. لا تعرض نص الخطأ الخام من الخادم للمستخدم؛ اعرض رسالة موحّدة بالعربية.
  3. إن وصل رد `429` ⇒ أظهر «انتظر X ثانية» ولا تُعد المحاولة تلقائياً.
- **معيار القبول:** 3 ضغطات متتالية لا تُنتج أكثر من رسالة واحدة.

### 🟠 M-3 · تشفير النسخ الاحتياطي (V-22)
- **الملف:** `patches/V22_BACKUP_ENCRYPTION_PATCH_AR.md` داخل المستودع — يحتوي التصميم + الشيفرة الكاملة + 6 اختبارات قبول.
- **الملخص:** ترويسة `SWBK1` + AES-256-GCM بمفتاح من `PBKDF2-HMAC-SHA256(كلمة مرور المستخدم, salt, 150k)`. النسخ القديمة غير المشفّرة تبقى قابلة للاستعادة كما هي.
- **شرط:** لا تُغيّر صيغة الأرشيف دون تنفيذ مسار الاستعادة في نفس الـcommit، ولا تختبر على بيانات مستخدم حقيقي.

### 🟠 M-4 · إزالة المفتاح الاحتياطي الثابت (V-11) — `util/SecurePrefsHelper.kt:153`
- **المشكلة:** عند فشل Android Keystore يستخدم الكود مفتاحاً مشتقاً من نص ثابت:
  `MessageDigest.getInstance("SHA-256").digest("SmartWorkerAccount::LocalSessionKeyV1".toByteArray())`
  أي أن التشفير يصبح معلوماً لأي أحد.
- **المطلوب:** احذف المسار الاحتياطي. عند فشل Keystore ⇒ **لا تحفظ الجلسة** وأعد `null` مع مطالبة المستخدم بإعادة تسجيل الدخول. الفشل الآمن أفضل من تشفير وهمي.

### 🟡 M-5 · رابط `smartworker://` بلا معالِج (V-23) — `AndroidManifest.xml:62`
- الإعلان عن المخطط موجود في الـManifest، و**لا يوجد أي `getQueryParameter`/معالِج** في `MainActivity` ⇒ سطح هجوم بلا وظيفة (يمكن لأي تطبيق فتح `smartworker://auth/callback?...`).
- **المطلوب:** إما تنفيذ معالِج يتحقق من `code` عبر PKCE **ويتجاهل أي توكن يصل في الرابط**، أو **احذف الإعلان** (الأسرع والأكثر أماناً).

### 🟡 M-6 · عقد القوالب — لا تُبنى رسائل OTP محلياً
- أي نص رمز/رسالة يجب أن يأتي من `message_templates` عبر `template_key` + `template_vars`، والخادم هو من يُركّب النص.
- `MessageTemplateCatalog.kt` يجب أن يبقى **للعرض فقط** (نسخة توضيحية)، ولا يُستعمل لتوليد أي رسالة تُرسل.

---

## ثالثاً: ممنوعات (ستكسر ما أُصلح)

- ❌ لا تُعِد `allowBackup="true"`.
- ❌ لا تُعِد `<external-path path="." />` إلى `file_paths.xml`.
- ❌ لا تكتب مباشرة في `profiles`/`user_notifications`/`otp_requests` عبر REST — استخدم الـRPC.
- ❌ لا تضع `service_role` أو أي مفتاح سري في التطبيق.
- ❌ لا تغيّر التصميم البصري أو مخطط قاعدة البيانات؛ العقد مملوك للقاعدة.
- ❌ لا تُرسل أي تعديل على القوالب من التطبيق (الـAPK المثبَّت لا يرسل شيئاً متعلقاً بالقوالب).

---

## رابعاً: كيف تتحقق قبل التسليم

```sql
-- 1) الطابور نظيف
select public.otp_gateway_health();          -- pending=0 processing=0 stuck_processing=0

-- 2) القوالب مقطع واحد
select template_key, version,
       length(private.render_message_template(template_key,
              '{"OTP_CODE":"123456"}'::jsonb, array['SMS']::text[])) as chars
from public.message_templates where template_key like 'OTP_%';
-- المتوقع: 58 / 59 / 61 وكلها ≤ 70

-- 3) لا رموز صريحة
select count(*) from public.otp_requests where coalesce(otp_code,'') <> '';
```

**اختبار جهاز إلزامي:** حساب جديد برقم `+967 7xx xxx xxx` ⇒ رمز واحد ⇒ إدخال ⇒ **يجب أن يدخل التطبيق دون شاشة عالقة**.

---

## خامساً: خارج نطاقي (لا تنتظره مني)

- تدوير مفتاح Google OAuth، ضبط `sms_otp_exp` إلى 300، تفعيل تدقيق المصادقة ⇒ **لوحة Supabase، مهام مالك المشروع**.
- Play Integrity (لمنع زراعة التجربة المجانية) ⇒ قرار منتج + تكامل لاحق.

شكراً — أي غموض في بند، أرسل لي رقم البند (M-1 … M-6) وسأرسل المقطع الكامل.
