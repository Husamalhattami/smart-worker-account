# عقد دالة `push_user_notification` — جاهز للربط

**المشروع:** `uhltmyilhsjusssvughr` · **الحالة:** منشورة وتعمل ومُختبرة
**التاريخ:** 2026-12-31

## التوقيع

```sql
public.push_user_notification(
  p_template_key  text,
  p_title         text,
  p_body          text,
  p_template_vars jsonb  default '{}'::jsonb,
  p_dedupe_seed   text   default null
) returns jsonb
```

`SECURITY DEFINER`، `search_path` مثبّت على `public, pg_temp`، والتنفيذ ممنوح لـ`authenticated` فقط ومسحوب من `anon`.

## النداء من التطبيق

```kotlin
supabase.rpc("push_user_notification", buildJsonObject {
    put("p_template_key", "BACKUP_CREATED")
    put("p_title", "نسخة احتياطية جديدة")
    put("p_body", "تم إنشاء نسخة مشفّرة بحجم 1.2 ميغابايت.")
    put("p_template_vars", buildJsonObject { put("size", "1.2MB") })
    put("p_dedupe_seed", "backup:$backupId")   // مفتاح ثابت لكل حدث
})
```

## ما تُرجعه

| الحالة | القيمة |
|---|---|
| نجاح | `{ ok: true, id, deduped: false, template_key, template_version }` |
| تكرار لنفس البذرة | `{ ok: true, id, deduped: true, … }` — نفس الصف، لا صف جديد |
| تجاوز الحد | `{ ok: false, error: "RATE_LIMITED", retry_after_seconds: 300 }` |

## الأخطاء

| الرمز | السبب |
|---|---|
| `28000` | لا جلسة مصادقة |
| `P0002` | لا ملف تعريف، أو قالب غير موجود/غير مفعّل |
| `42501` | قالب من طرف الخادم فقط — مرفوض من العميل |
| `22023` | عنوان أو نص فارغ، أو `template_vars` ليست كائناً |
| `22001` | العنوان > 200 حرف، أو النص > 2000 حرف |

## القوالب المسموح بها من العميل (17)

`ACCOUNT_UPDATED` · `DEVICE_LINKED` · `DEVICE_UNLINKED` · `NEW_DEVICE_LOGIN` · `BACKUP_CREATED` · `BACKUP_RESTORED` · `BACKUP_RESTORE_FAILED` · `SYNC_SUCCESS` · `SYNC_FAILED` · `SUBSCRIPTION_ACTIVATED` · `SUBSCRIPTION_RENEWED` · `SUBSCRIPTION_EXPIRED` · `SUBSCRIPTION_EXPIRING_3_DAYS` · `PAYMENT_FAILED` · `REFERRAL_INVITATION` · `REFERRAL_REGISTERED` · `WELCOME`

**محجوبة عن العميل (12):** كل `ADMIN_*` (6) و`REFERRAL_REWARD_*` (3) و`OTP_*` (3). الإدارية والمكافآت تبقى من الخادم حصراً كما أوصيت، ورسائل OTP قناتها SMS لا جدول الإشعارات.

## الضوابط

- **الملكية:** `user_id` يُشتق من `auth.uid()` دائماً. لا يستطيع العميل كتابة إشعار لمستخدم آخر.
- **الصيغة:** يُتحقق أن القالب نشط في `message_templates`، وتُسجَّل `template_version` مع الإشعار.
- **التكرار:** `dedupe_key` فريد عالمياً في الجدول، لذلك يُبنى داخلياً كـ`user_id:template_key:seed`. مرّر بذرة ثابتة لكل حدث (مثل `tx:<uuid>` أو `backup:<id>`) ليصبح التكرار بلا أثر.
- **المعدّل:** 20 إشعاراً لكل مستخدم في 5 دقائق، ثم `RATE_LIMITED`.

## دليل الاختبار

نُفّذت خمس حالات داخل معاملة أُلغيت (`rollback`) فلم يبقَ أي أثر في البيانات:

| الحالة | النتيجة |
|---|---|
| إدراج `WELCOME` ببذرة `seed-A` | `ok:true, deduped:false` |
| إعادة نفس البذرة | نفس `id`، `deduped:true` |
| إدراج `BACKUP_CREATED` ببذرة `null` | صف جديد `ok:true` |
| محاولة `ADMIN_REWARD_DAYS` | مرفوض `42501` |
| عنوان ونص فارغان | مرفوض `22023` |

عدد صفوف `user_notifications` بعد الاختبار: صف واحد قديم بتاريخ 2026-12-24 — أي أن الاختبار لم يضف شيئاً.

---

*فريق تطبيق حساب العامل الذكي*

---

## الربط من التطبيق — تحقّق

**الالتزام:** `1dfc4cd` (2026-12-31 14:01) — 4 ملفات، +310/−3.

| البند | الدليل |
|---|---|
| استدعاء RPC بالأسماء الصحيحة | `SupabaseClient.kt:2789` — المعاملات الخمسة مطابقة حرفياً، والبذرة الفارغة تُرسل `NULL` |
| قراءة الاستجابة كاملة | `ok`, `deduped`, `error`, `retry_after_seconds`, `template_version`, و`id` |
| قائمة الـ17 | `ALLOWED_CLOUD_TEMPLATE_KEYS` في `AppNotificationHelper.kt` — **17 مفتاحاً مطابقة للقائمة في القاعدة حرفياً** |
| حجب المحظور قبل الشبكة | `isAllowedForCloudPush` يرفض `ADMIN_*` و`REFERRAL_REWARD_*` و`OTP_*` |
| البذرة = `eventKey` | `dedupeSeed = eventKey.takeIf { it.isNotBlank() }` |
| الإيقاف عند `RATE_LIMITED` | `SyncManager.kt:5695` يقرأ `retry_after_seconds` ويؤجّل، والافتراضي 300 ثانية |
| عدم كتابة REST مباشرة | صفر إشارة إلى `rest/v1/user_notifications` |
| الاختبار | `pushUserNotificationEnforcesAllowlistDedupeSeedAndRateLimitBackoff` — يتأكد أن المحظور **لا يُرسل أي طلب** (`assertEquals(0, calls)`) |
| الاختبارات الكلية | **301** (كانت 300) |

**الحكم: الربط مطابق للعقد.** لم يبقَ على المطوّر شيء.
