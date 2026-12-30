# رسالة إلى مطوّر تطبيق «إرسال رمز التفعيل» (Smart-SMS-Gateway)

**من:** مراجعة فنية مبنية على فحص المستودع `Husamalhattami/Smart-SMS-Gateway` (25,527 سطر Kotlin) + قراءة مباشرة لقاعدة البيانات الحيّة
**التاريخ:** 2026-12-30

---

## أولاً: خط الأنابيب الحالي كما هو مُثبت فعلياً (لا كما يفترض الكود)

```
GoTrue (صلاحية 60 ثانية)
  └─ SMS Hook: public.send_sms_to_gateway_v2
       ├─ يقرأ public.message_templates (قالب + إصدار)
       ├─ INSERT otp_requests (status='pending', is_authorized=true, template_key, template_version, id=bigint)
       ├─ reclaim_stale_otp_requests(3m)   ← جديد
       └─ expire_stale_pending_otp_requests(5m) ← جديد
  └─ Edge Function: otp-sms-gateway   (verify_jwt=false + x-gateway-token + service_role داخلياً)
       ├─ fetch_pending_otp  → status=pending & is_authorized=eq.true
       ├─ claim_otp          → PATCH status=processing + gateway_id (شرط: pending + is_authorized)
       └─ report_status      → sent / failed
  └─ تطبيق الأندرويد: SmsDispatcher → SmsManager → SmsStatusReceiver
```

**كل أسماء الوظائف والحقول متطابقة** بين التطبيق والوظائف المنشورة والقاعدة (`otp-sms-gateway`, `SMS_GATEWAY_TOKEN` موجود، الفهرس `idx_otp_requests_pending_authorized` موجود). إذن **العطل ليس في العقد**، بل في التنفيذ على الجهاز.

---

## ثانياً: الأدلة من الإنتاج (13 طلباً)

| الملاحظة | القيمة الحيّة | الدلالة |
|---|---|---|
| نجاح واحد فقط | id 34 — `sent_at` بعد **28 ثانية** | الإرسال يعمل، لكنه بطيء |
| فشل مؤكد | ids 29–33: `SMS_SEND_FAILED / GENERIC_FAILURE` على «شريحة 1 — Yemen Mobile» | الشبكة/الرصيد/طول الرسالة |
| فشل مهلة | ids 38–40: «تعذر تأكيد نتيجة الإرسال خلال المهلة (30 ثانية)» | `SENDING_TIMEOUT_MS = 30s` قصير جداً |
| `attempt_id` | **NULL في كل الصفوف** | النسخة المثبتة على الجوال **أقدم** من الكود في المستودع |
| `is_uncertain` | `false` في كل الصفوف | نفس السبب: التتبع الجديد غير موجود في الـAPK |
| `sim_info` | «الشريحة الافتراضية» في أغلب الحالات | إرسال عبر الشريحة الافتراضية لا الشريحة المختارة |
| `gateway_id` | 6 معرّفات مختلفة | عدة تثبيتات/أجهزة تتناوب على نفس الطابور |
| طول الرسالة | 133–164 حرفاً بعد التصيير | **2–3 مقاطع UCS-2 لكل رمز** (العربية+الإيموجي) |

---

## ثالثاً: العيوب المطلوب إصلاحها (بأولوية)

### 1) انشر بناءً جديداً — الـAPK المثبت أقدم من الكود — P0
`attempt_id` و`is_uncertain` مكتوبان في `SupabaseClient.kt:805-809` لكنهما `NULL/false` في كل صفوف الإنتاج.
**المطلوب:** بناء جديد + التحقق: أي محاولة جديدة يجب أن تحمل `attempt_id` غير فارغ.

### 2) مهلة الثلاثين ثانية غير واقعية — P0
`OtpGatewayEngine.kt:1738` — `SENDING_TIMEOUT_MS = 30_000L`.
على شبكات اليمن، تأكيد `SMS_SENT` يتأخر كثيراً؛ النتيجة `is_uncertain` وإيقاف إعادة المحاولة ⇒ المستخدم لا يستلم شيئاً.
**المطلوب:** 60–90 ثانية قابلة للضبط، وعدم اعتبار الجزء «فاشلاً» قبل انتهاء كل الأجزاء.

### 3) الرسائل متعددة المقاطع تصنع الفشل — P0
قالب `OTP_PHONE_VERIFICATION` = **160 حرفاً = 3 مقاطع** ⇒ 3 `PendingIntent` لكل رمز، وأي جزء لا يؤكد خلال المهلة يُسقط الطلب كله، والتكلفة 3×.
**المطلوب:**
- تسجيل قالب OTP واحد قصير (≤ 70 حرفاً) في `message_templates` للوصول إلى **مقطع واحد**.
- في `SmsDispatcher.kt:72-80`: عند مقطع واحد استخدم `sendTextMessage` لا `sendMultipartTextMessage`.
- اعرض في السجل عدد المقاطع الفعلي (`parts.size`) لتشخيص الفشل.

### 4) الشريحة الافتراضية — P1
`SimCardManager.resolveSimLabel(-1)` = «الشريحة الافتراضية»؛ أغلب الفشل جاء منها.
**المطلوب:** إن كانت هناك شريحتان، اختر الشريحة المخصصة للإرسال صراحةً (`subscriptionId`)، وامنع الإرسال إذا لم تُحدَّد.

### 5) مخطط الجدول داخل التطبيق خاطئ — P1 (قنبلة موقوتة)
`GatewayViewModel.kt:580-612` (نص `SUPABASE_SQL_SCHEMA`) ينشئ `otp_requests` بـ `id uuid` و**بدون `template_key` / `template_version`**.
لو شُغّل هذا النص على مشروع جديد، فسيفشل `INSERT` داخل الهوك (عمود غير موجود) ⇒ **لن يُرسل أي رمز أبداً**، وسيظهر خطأ في Supabase Auth غير مفهوم للمستخدم.
**المطلوب:** احذف النص أو اجعله مطابقاً للمخطط الحيّ: `id bigint generated always as identity`, مع `template_key`, `template_version`, `attempt_id`, `is_uncertain`, `idempotency_key`.

### 6) مفتاحا `attempt_id` و`idempotency_key` غير مستغلّين — P1
`idempotency_key` عليه فهرس فريد لكنه `NULL` دائماً؛ لا يوجد حماية فعلية من التكرار.
**المطلوب:** املأه بـ `sha256(remote_id + attempt_no)` أو ما يعادله عند كل إرسال.

### 7) وصّلك مؤشر صحة جاهز — P2
أضفت في القاعدة:
```sql
select public.otp_gateway_health();
-- {pending, processing, sent_24h, failed_24h, stuck_processing,
--  last_sent_at, avg_delivery_seconds, queue_age_seconds, templates_active}
```
**المطلوب:** اعرضه في شاشة اللوحة بدل الأرقام المحلية، فهو الحقيقة على الخادم.

### 8) لا تعتمد على الكتابة المباشرة بالـanon key — تأكيد
`GatewayViewModel.kt:336` تنبّه إلى `42501` عند قراءة `otp_requests`. القاعدة **لا تمنح anon/authenticated أي وصول إلى `otp_requests`** (0 سياسات RLS) — وهذا مقصود وآمن.
**المطلوب:** المسار الوحيد هو Edge Function `otp-sms-gateway` بـ `x-gateway-token`. لا تضع `service_role` في التطبيق مطلقاً.

---

## رابعاً: اختبارات القبول

1. طلب رمز من التطبيق الرئيسي ⇒ صف جديد `pending` + `template_key` غير فارغ ⇒ يظهر في التطبيق خلال ≤ 10 ثوانٍ.
2. بعد الإرسال: `status = sent`, `sent_at` غير فارغ, `attempt_id` غير فارغ, `sim_info` باسم شريحة حقيقية.
3. قطع الشبكة ثم الإرسال ⇒ `is_uncertain = true` + سبب واضح، ولا إعادة إرسال تلقائية.
4. `select public.otp_gateway_health();` ⇒ `stuck_processing = 0` دائماً بعد 3 دقائق.
