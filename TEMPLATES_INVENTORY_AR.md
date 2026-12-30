# القوالب الموجودة حالياً في القاعدة — جرد كامل (29 قالباً)

**القاعدة:** `uhltmyilhsjusssvughr` · **الجدول:** `public.message_templates` · **اللحظة:** 2026-12-30

---

## 1) الجرد الكامل

| # | القالب | التصنيف | القناة | النسخة | الطول |
|---|---|---|---|---|---|
| 1 | `ACCOUNT_UPDATED` | ACCOUNT_SECURITY | IN_APP | 1 | 148 |
| 2 | `ADMIN_NOTIFICATION` | ACCOUNT_SECURITY | IN_APP_AND_OPTIONAL_SMS | 1 | 77 |
| 3 | `NEW_DEVICE_LOGIN` | ACCOUNT_SECURITY | IN_APP_AND_OPTIONAL_SMS | 1 | 217 |
| 4 | `ADMIN_GRANT_NOTIFICATION` | ADMIN_REWARDS | IN_APP_AND_SMS | 1 | 395 |
| 5 | `ADMIN_REWARD_CUSTOM` | ADMIN_REWARDS | IN_APP_AND_SMS | 1 | 369 |
| 6 | `ADMIN_REWARD_DAYS` | ADMIN_REWARDS | IN_APP_AND_SMS | 1 | 330 |
| 7 | `ADMIN_REWARD_PLAN` | ADMIN_REWARDS | IN_APP_AND_SMS | 1 | 388 |
| 8 | `ADMIN_REWARD_POINTS` | ADMIN_REWARDS | IN_APP_AND_SMS | 1 | 260 |
| 9 | `REFERRAL_INVITATION` | REFERRALS | EXTERNAL_SHARE | 1 | 237 |
| 10 | `REFERRAL_REGISTERED` | REFERRALS | IN_APP | 1 | 263 |
| 11 | `REFERRAL_REWARD_GRANTED` | REFERRALS | IN_APP_AND_OPTIONAL_SMS | 1 | 436 |
| 12 | `REFERRAL_REWARD_PENDING` | REFERRALS | IN_APP | 1 | 195 |
| 13 | `REFERRAL_REWARD_REJECTED` | REFERRALS | IN_APP | 1 | 181 |
| 14 | `OTP_ACTIVATION` | REGISTRATION_VERIFICATION | **SMS** | **2** | 63 |
| 15 | `OTP_PASSWORD_RESET` | REGISTRATION_VERIFICATION | **SMS** | **2** | 65 |
| 16 | `OTP_PHONE_VERIFICATION` | REGISTRATION_VERIFICATION | **SMS** | **2** | 62 |
| 17 | `WELCOME` | REGISTRATION_VERIFICATION | IN_APP | 1 | 209 |
| 18 | `PAYMENT_FAILED` | SUBSCRIPTIONS | IN_APP | 1 | 205 |
| 19 | `SUBSCRIPTION_ACTIVATED` | SUBSCRIPTIONS | IN_APP_AND_SMS | 1 | 258 |
| 20 | `SUBSCRIPTION_EXPIRED` | SUBSCRIPTIONS | IN_APP_AND_SMS | 1 | 201 |
| 21 | `SUBSCRIPTION_EXPIRING_3_DAYS` | SUBSCRIPTIONS | IN_APP_AND_SMS | 1 | 214 |
| 22 | `SUBSCRIPTION_RENEWED` | SUBSCRIPTIONS | IN_APP_AND_SMS | 1 | 195 |
| 23 | `BACKUP_CREATED` | SYNC_BACKUP_DEVICES | IN_APP | 1 | 147 |
| 24 | `BACKUP_RESTORE_FAILED` | SYNC_BACKUP_DEVICES | IN_APP | 1 | 118 |
| 25 | `BACKUP_RESTORED` | SYNC_BACKUP_DEVICES | IN_APP | 1 | 182 |
| 26 | `DEVICE_LINKED` | SYNC_BACKUP_DEVICES | IN_APP | 1 | 114 |
| 27 | `DEVICE_UNLINKED` | SYNC_BACKUP_DEVICES | IN_APP | 1 | 116 |
| 28 | `SYNC_FAILED` | SYNC_BACKUP_DEVICES | IN_APP | 1 | 147 |
| 29 | `SYNC_SUCCESS` | SYNC_BACKUP_DEVICES | IN_APP | 1 | 116 |

**الخلاصة:** 29 قالباً · **3 فقط عبر SMS** (وهي المضبوطة على مقطع واحد) · 12 قابلة للإرسال برسائل نصية إضافية · الباقي داخل التطبيق فقط.

---

## 2) القوالب الثلاثة التي تُرسل كرسالة SMS (نصوصها النهائية المؤكدة)

| القالب | النص الخام في القاعدة | كما يظهر على الهاتف | الحروف |
|---|---|---|---|
| `OTP_ACTIVATION` | `رمز تفعيل حسابك في العامل الذكي: {OTP_CODE} — لا تشاركه مع أحد.` | 🔐 رمز تفعيل حسابك في العامل الذكي: 493112 — لا تشاركه مع أحد. | **59** |
| `OTP_PHONE_VERIFICATION` | `رمز توثيق رقمك في العامل الذكي: {OTP_CODE} — لا تشاركه مع أحد.` | 📲 رمز توثيق رقمك في العامل الذكي: 493112 — لا تشاركه مع أحد. | **58** |
| `OTP_PASSWORD_RESET` | `رمز استعادة كلمة المرور في العامل الذكي: {OTP_CODE} — لمرة واحدة.` | 🔑 رمز استعادة كلمة المرور في العامل الذكي: 493112 — لمرة واحدة. | **61** |

- المتغيّر الوحيد: `{OTP_CODE}` · لا توقيع · لا إيموجي · كلها **≤ 70** ⇒ **مقطع واحد**.

---

## 3) القوالب الأخرى التي قد تصل كرسالة نصية (بداية النص فقط)

| القالب | يبدأ بـ | القناة |
|---|---|---|
| `ADMIN_GRANT_NOTIFICATION` | نحيطك علماً باعتماد منحة إدارية جديدة… | IN_APP_AND_SMS |
| `ADMIN_REWARD_CUSTOM` | تم منحك مكافأة إدارية خاصة… | IN_APP_AND_SMS |
| `ADMIN_REWARD_DAYS` | تم منحك مكافأة إدارية معتمدة… (أيام اشتراك) | IN_APP_AND_SMS |
| `ADMIN_REWARD_PLAN` | تم منحك مكافأة إدارية معتمدة… (باقة اشتراك) | IN_APP_AND_SMS |
| `ADMIN_REWARD_POINTS` | تم منحك مكافأة إدارية معتمدة… (نقاط) | IN_APP_AND_SMS |
| `SUBSCRIPTION_ACTIVATED` | تمت الموافقة على اشتراكك وتفعيله بنجاح… | IN_APP_AND_SMS |
| `SUBSCRIPTION_EXPIRED` | نحيطك علماً بانتهاء صلاحية اشتراكك… | IN_APP_AND_SMS |
| `SUBSCRIPTION_EXPIRING_3_DAYS` | تذكير مهم: يتبقى N على انتهاء اشتراكك… | IN_APP_AND_SMS |
| `SUBSCRIPTION_RENEWED` | تم تجديد اشتراكك بنجاح… | IN_APP_AND_SMS |
| `ADMIN_NOTIFICATION` | {MESSAGE_BODY} | IN_APP_AND_OPTIONAL_SMS |
| `NEW_DEVICE_LOGIN` | تنبيه أمني: تم تسجيل دخول لحسابك من جهاز جديد… | IN_APP_AND_OPTIONAL_SMS |
| `REFERRAL_REWARD_GRANTED` | تهانينا! تم اعتماد ومنح مكافأة الدعوة… | IN_APP_AND_OPTIONAL_SMS |

> ⚠️ هذه طويلة (195–436 حرفاً). إن أُرسلت كـSMS فستُقسَّم إلى **3–7 مقاطع**. قرار منتج مطلوب: هل تُرسل SMS أصلاً أم تبقى داخل التطبيق؟

---

## 4) اعرضها بنفسك (أمر واحد)

```sql
select template_key, channel, version, body_template
from public.message_templates
order by category, template_key;
```

ولمشاهدة النص النهائي بعد تركيب المتغيّرات:

```sql
select template_key,
       private.render_message_template(template_key,
              '{"OTP_CODE":"493112"}'::jsonb, array['SMS']::text[]) as النص
from public.message_templates
where template_key like 'OTP_%';
```

---

## 5) للتحرير

- التعديل يتم **في القاعدة فقط** (ترحيل يرفع `version`)، بلا إعادة بناء أي تطبيق.
- جلسة التحرير الجاهزة بالصيغ البديلة والمقاسات: `TEMPLATES_EDIT_SESSION_AR.md`.
- أي قالب تريد نصه الكامل أو تعديله، اذكره بالاسم وسأعرضه/أعدّله فوراً.
