# خريطة ربط القوالب بالعمليات — «الهيكل المنظّم» المعتمد

**الغاية:** المطوّر قال «هذه نصوص القوالب وليست إثباتاً أن كل عملية تستدعي قالبها». هذه الوثيقة تُثبت — أو تنفي — الربط لكل قالب من الـ29، وتُصلح الخلل الذي كان يُفسد شكل الرسائل.

---

## 1) الخلل الذي كان يجعل الرسائل «غير مرتبة» — أُصلح الآن ✅

**المشكلة:** القاعدة تخزّن المقاطع الشرطية بصيغة `{{?VAR}} ... {{/VAR}}`، بينما مُركِّب التطبيق
(`MessageTemplateCatalog.kt:319`) كان يقرأ `{{#VAR}}` فقط.

**النتيجة قبل الإصلاح:** أي رسالة تحتوي مقطعاً شرطياً كانت تُعرض في التطبيق مع بقايا الصيغة، هكذا:

```
⚠️ نحيطك علمًا بتعذر اعتماد مكافأة الدعوة{{?REFERRAL_CODE}} للرمز ({REFERRAL_CODE}){{/REFERRAL_CODE}}.
```

**بعد الإصلاح:** يقبل المُركِّب الصيغتين:

```kotlin
// قبل
Regex("""\{\{#([A-Za-z0-9_]+)\}\}(.*?)\{\{/\1\}\}""", DOT_MATCHES_ALL)
// بعد
Regex("""\{\{[#?]([A-Za-z0-9_]+)\}\}(.*?)\{\{/\1\}\}""", DOT_MATCHES_ALL)
```

**قبل/بعد فعلياً:**
```
قبل: ⚠️ نحيطك علمًا بتعذر اعتماد مكافأة الدعوة{{?REFERRAL_CODE}} للرمز (SW-123){{/REFERRAL_CODE}}.
بعد: ⚠️ نحيطك علمًا بتعذر اعتماد مكافأة الدعوة للرمز (SW-123).
```

وهذا يفسّر تماماً ملاحظتك أن القوالب «غير منظمة» داخل التطبيق رغم أنها مرتبة في القاعدة.

---

## 2) الهيكل المعتمد (المعيار الثابت لكل قالب)

| العنصر | القاعدة |
|---|---|
| المفتاح | `template_key` بحروف كبيرة ونمط `GROUP_ACTION` |
| القناة | `SMS` · `IN_APP` · `IN_APP_AND_SMS` · `IN_APP_AND_OPTIONAL_SMS` · `EXTERNAL_SHARE` |
| النص | `body_template` فقط — **لا نصوص مكتوبة داخل الكود** |
| المتغيّرات | `{UPPER_SNAKE}` داخل النص، وتُعرَّف في `required_vars` / `optional_vars` |
| الشرط | `{{?VAR}} ... {{/VAR}}` — يظهر المقطع فقط إذا وُجد المتغيّر |
| التوقيع | `إدارة حساب العامل الذكي` في نهاية الرسائل الرسمية |
| النسخة | `version` يزيد مع كل تعديل — والتطبيق يعرض ما في القاعدة لا ما في الكود |
| حدود SMS | ≤ 70 حرفاً للرسائل العربية = مقطع واحد (قوالب OTP ملتزمة) |

---

## 3) خريطة الربط — 29 قالباً

> «معرّف» = موجود في `MessageTemplateId` داخل التطبيق · «مُستدعى» = يوجد كود يستدعيه فعلاً · «مُصدر» = من ينتجه.

| # | القالب | القناة | معرّف | مُستدعى | من يُصدره |
|---|---|---|---|---|---|
| 1 | `OTP_ACTIVATION` | SMS | ✅ | ✅ | التطبيق يرسل `template_key` → القاعدة تُركّب |
| 2 | `OTP_PHONE_VERIFICATION` | SMS | ✅ | ✅ | نفسه |
| 3 | `OTP_PASSWORD_RESET` | SMS | ✅ | ✅ | نفسه |
| 4 | `WELCOME` | IN_APP | ✅ | ✅ | التطبيق |
| 5 | `REFERRAL_INVITATION` | EXTERNAL_SHARE | ✅ | ✅ | التطبيق (مشاركة) |
| 6 | `REFERRAL_REGISTERED` | IN_APP | ✅ | ✅ | التطبيق |
| 7 | `REFERRAL_REWARD_GRANTED` | OPTIONAL_SMS | ✅ | ✅ | التطبيق + `create_referral_reward_notification` (القاعدة) |
| 8 | `REFERRAL_REWARD_PENDING` | IN_APP | ✅ | ❌ | **لا شيء** |
| 9 | `REFERRAL_REWARD_REJECTED` | IN_APP | ✅ | ❌ | **لا شيء** |
| 10 | `ADMIN_GRANT_NOTIFICATION` | IN_APP_AND_SMS | ✅ | ❌ | **لا شيء** |
| 11 | `ADMIN_REWARD_CUSTOM` | IN_APP_AND_SMS | ✅ | ❌ | **لا شيء** |
| 12 | `ADMIN_REWARD_DAYS` | IN_APP_AND_SMS | ✅ | ❌ | **لا شيء** |
| 13 | `ADMIN_REWARD_PLAN` | IN_APP_AND_SMS | ✅ | ❌ | **لا شيء** |
| 14 | `ADMIN_REWARD_POINTS` | IN_APP_AND_SMS | ✅ | ❌ | **لا شيء** |
| 15 | `SUBSCRIPTION_ACTIVATED` | IN_APP_AND_SMS | ✅ | ✅ | التطبيق |
| 16 | `SUBSCRIPTION_EXPIRING_3_DAYS` | IN_APP_AND_SMS | ✅ | ✅ | التطبيق |
| 17 | `SUBSCRIPTION_EXPIRED` | IN_APP_AND_SMS | ✅ | ✅ | التطبيق |
| 18 | `SUBSCRIPTION_RENEWED` | IN_APP_AND_SMS | ✅ | ✅ | التطبيق |
| 19 | `PAYMENT_FAILED` | IN_APP | ✅ | ✅ | التطبيق |
| 20 | `ADMIN_NOTIFICATION` | OPTIONAL_SMS | ✅ | ❌ | **لا شيء** |
| 21 | `NEW_DEVICE_LOGIN` | OPTIONAL_SMS | ✅ | ❌ | **لا شيء** |
| 22 | `ACCOUNT_UPDATED` | IN_APP | ✅ | ❌ | **لا شيء** |
| 23 | `SYNC_SUCCESS` | IN_APP | ✅ | ✅ | التطبيق |
| 24 | `SYNC_FAILED` | IN_APP | ✅ | ✅ | التطبيق |
| 25 | `BACKUP_CREATED` | IN_APP | ✅ | ✅ | التطبيق |
| 26 | `BACKUP_RESTORED` | IN_APP | ✅ | ✅ | التطبيق |
| 27 | `BACKUP_RESTORE_FAILED` | IN_APP | ✅ | ✅ | التطبيق |
| 28 | `DEVICE_LINKED` | IN_APP | ✅ | ❌ | **لا شيء** |
| 29 | `DEVICE_UNLINKED` | IN_APP | ✅ | ❌ | **لا شيء** |

**النتيجة:** 29/29 معرّف في التطبيق · **17 مربوط فعلاً** · **12 قالباً «يتيماً»** موجود نصه ولا يُستدعى من أي مكان.
وفي القاعدة: دالة واحدة فقط تكتب في `user_notifications` (`create_referral_reward_notification`).

---

## 4) القوالب الـ12 غير المربوطة — أين يجب ربطها

| القالب | العملية التي يجب أن تُصدره |
|---|---|
| `REFERRAL_REWARD_PENDING` | لحظة تسجيل دعوة جديدة (ينتقل الطلب إلى «قيد المراجعة») |
| `REFERRAL_REWARD_REJECTED` | عند رفض الإدارة لمكافأة الدعوة |
| `ADMIN_REWARD_POINTS` / `_DAYS` / `_PLAN` / `_CUSTOM` | عند تنفيذ `admin_*` المانحة للمكافأة |
| `ADMIN_GRANT_NOTIFICATION` | عند إنشاء منحة إدارية عامة |
| `ADMIN_NOTIFICATION` | عند بثّ رسالة من لوحة الإدارة |
| `NEW_DEVICE_LOGIN` | عند إنشاء جلسة على جهاز جديد (حدث أمني — مهم) |
| `ACCOUNT_UPDATED` | عند تغيير البريد/الاسم/اللغة من الإعدادات |
| `DEVICE_LINKED` / `DEVICE_UNLINKED` | عند ربط/إلغاء ربط جهاز |

---

## 5) ما يجب أن يفعله المطوّر (بدون إعادة كتابة أي نص)

1. **استدعِ المفتاح، لا النص:** كل حدث يُرسل `template_key` + `template_vars`، والقاعدة تُركّب.
2. **احذف النصوص المكرّرة** من `MessageTemplateCatalog` تدريجياً لتتحوّل إلى **احتياطي offline فقط**؛ والمصدر يبقى القاعدة (محدّثة فعلاً عبر `fetchMessageTemplates`).
3. **أضف الاستدعاءات الـ12 الناقصة** حسب الجدول أعلاه.
4. **لا تُغيّر صيغة `{{?VAR}}`** في القاعدة، والمُركِّب عُدّل ليقبلها (تم في هذا الفرع).

---

## 6) تحقق سريع

```sql
-- القوالب المفعّلة وحالتها
select template_key, channel, version, is_active
from public.message_templates order by category, template_key;

-- مثال على إزالة المقطع الشرطي تلقائياً عند غياب المتغيّر
select private.render_message_template('ADMIN_REWARD_POINTS',
  '{"BENEFICIARY_NAME":"X","POINTS":"100","REASON":"R"}'::jsonb,
  array['IN_APP_AND_SMS']::text[]);
-- النتيجة: بلا سطر التاريخ وبلا أي {{?...}}
```
