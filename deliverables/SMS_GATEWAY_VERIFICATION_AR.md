# تحقّق من إصلاحات بوابة الرسائل — الالتزام cd12c9d

**المستودع:** `Husamalhattami/Smart-SMS-Gateway`
**الالتزام:** `cd12c9d` — 2026-12-31 12:57 — «feat(otp): add template versioning and gateway health enhancements»
**حجم التغيير:** 34 ملفاً، +1559/−353 سطراً
**تاريخ الفحص:** 2026-12-31

---

## النتيجة: ستة بنود مكتملة، والسابع مُعالَج

| البند | الحالة | الدليل من الكود |
|---|---|---|
| G-0 جاهزية الشريحة | ✅ مكتمل | `SmsManager.getDefault()` لم يبقَ له أثر إلا في **تعليق** داخل `TestSimHelper.kt:12`. `SubscriptionManager` في 4 ملفات، و`SimNotReady` معالَج في 4 مواضع في `OtpGatewayEngine.kt` |
| G-1 إخراج المخطط | ✅ مكتمل | `docs/schema.sql` موجود (3,539 بايت) وفيه `otp_gateway_health` بثلاث إشارات. لا DDL لـSupabase داخل `app/src/main` سوى ترحيل Room في `AppDatabase.kt` وهو المستثنى المتفق عليه |
| G-2 تتبّع القوالب | ✅ مكتمل | `template_version` في 5 ملفات، و`attempt_id` في 8 |
| G-3 تنقية الأخطاء | ✅ مكتمل | `SafeLog.kt` جديد (33 سطراً) يُغلّف كل سجل ولا يرمي استثناء في اختبارات JVM، و`RemoteApiException` في 3 ملفات |
| G-4 المراقبة | ✅ مكتمل | `HEALTH_POLL_INTERVAL_MS = 60_000L` في `OtpGatewayService.kt:321`، والدالة صارت تُرجع `pending` و`processing` و`stuck_processing` مع حدّ 3 دقائق للحالة العالقة |
| G-5 التخزين الآمن | ✅ مكتمل | عند فشل فك التشفير: `prefs.edit().remove(cipherKey).remove(ivKey).apply()` — أي مسح النص وIV معاً |
| G-6 نص OTP حرفي | ✅ مكتمل | الإرسال من `renderedBody` و`messageTemplate.trim()` دون أي إلحاق سطر أو توقيع |
| G-7 تسجيل التسليم | ✅ مُعالَج | `ACTION_SMS_DELIVERED` في `SmsDispatcher.kt` و`SmsStatusReceiver.kt` و`OtpGatewayEngine.kt`، وتحديث الحالة إلى `sent` عبر `attempt_id` |

## ما تغيّر في الدوال السحابية

الدالتان تغيّرتا فعلاً: `otp-sms-gateway/index.ts` (+73) و`reward-sms-gateway/index.ts` (+9). أهم تغيير:

- فحص الصحة صار يجلب `pending` و`processing` معاً ويحسب العالق.
- قائمة الحالات المسموحة ضمّت `pending` بعد أن كانت تستثنيها.

**وأهم من ذلك — الحماية:** الدالة تتحقق من `x-gateway-token` بمقارنة ثابتة الزمن **في كل طلب حتى مع `verify_jwt = false`**، وترفض بـ`GATEWAY_TOKEN_NOT_CONFIGURED` إذا لم يُضبط السر أو كان أقصر من 16 حرفاً.

هذا يُجيب على اعتراضي السابق على `--no-verify-jwt`: الشرط صار مقبولاً بوجود السر. لكن **ترتيب النشر مهم**، وإلا توقّف إرسال الرسائل.

## ترتيب النشر الصحيح

```bash
# 1) الأسرار أولاً — قبل أي نشر
supabase secrets set SMS_GATEWAY_TOKEN=<سلسلة عشوائية 32+ حرفاً>
supabase secrets set REWARD_SMS_GATEWAY_TOKEN=<سلسلة عشوائية أخرى>

# 2) ثم النشر
supabase functions deploy otp-sms-gateway --no-verify-jwt
supabase functions deploy reward-sms-gateway --no-verify-jwt

# 3) ثم فحص أن السر مقبول
curl -s -H "x-gateway-token: <السر>" \
  https://<project>.supabase.co/functions/v1/otp-sms-gateway?health=1
```

**ثم في التطبيق:** إدخال نفس القيمتين في إعدادات البوابة. التطبيق يرسل الترويسة فعلاً من `SupabaseClient.kt:1302`، ويعالج `INVALID_GATEWAY_TOKEN` في السطر 1779 — أي أن العقد متطابق بين الطرفين.

إن نسيت الخطوة الأولى فالنتيجة: كل طلب يعود بـ`GATEWAY_TOKEN_NOT_CONFIGURED` ولا تُرسل أي رسالة.

## ثلاث نقاط تحتاج جواباً من المطوّر

1. **عدد الاختبارات:** المستودع فيه **139** اختبار `@Test` ولا يوجد `@Ignore` واحد، وتقريره يقول 136. أي ثلاثة لا تُحسب، ولماذا؟
2. **صور مرفوعة في المستودع العام:** `public/assets/aistudio/` فيه 3 صور `Screenshot…SMS…jpg` بحجم ~390 كيلوبايت لكل واحدة، وواحدة منها أُضيفت في هذا الالتزام. صور شاشة قد تحوي أرقاماً أو رسائل شخصية. تُحذف من المستودع ومن تاريخه.
3. **التحقق الميداني:** لا أستطيع تشغيل اختبارات Gradle في بيئتي (لا JDK). التحقق على هاتف فعلي بشريحتين وحالة Doze يبقى عندي — لكن بعد النشر لا قبله.

## ما لم أستطع التحقق منه

- تشغيل الاختبارات الـ139: يحتاج JDK وAndroid SDK، وكلاهما غير متوفر في بيئتي. أرقام الاختبارات أعلاه من عدّ التعريفات لا من تشغيلها.
- سلوك الشريحتين فعلياً على جهاز حقيقي.
- وصول الرسائل لأرقام يمنية حقيقية.

---

*فريق تطبيق حساب العامل الذكي*

---

# إضافة: تحليل الاختبار الفاشل ومسألة الأقواس

**التاريخ:** 2026-12-31 — بعد رد المطوّر عن التنظيف.

## الحقيقة: العيب في الاختبار لا في الكود

قال المطوّر إن `readyMessageCatalog_rendersConditionalMustacheBlocksAndDoubleBracesCleanly` يفشل لأن القيم تظهر `{الشهريه}` بدل `الشهريه`.

فحصت عقد القوالب في القاعدة فعلياً:

| القالب | كيف يكتب المتغيّر |
|---|---|
| `OTP_ACTIVATION` | `{OTP_CODE}` — قوس واحد |
| `SUBSCRIPTION_EXPIRED` | `{EXPIRY_DATE}` و`{PLAN_NAME}` — قوس واحد، والمقطع الشرطي `{{?PLAN_NAME}}…{{/PLAN_NAME}}` بقوسين |
| `SUBSCRIPTION_RENEWED` | `{PLAN_NAME}` و`{EXPIRY_DATE}` و`{DATE}` |
| `WELCOME` | `{{?USER_NAME}} يا {USER_NAME}{{/USER_NAME}}` |
| `REFERRAL_INVITATION` | `{APP_LINK}` و`{REFERRAL_CODE}` |

**العقد إذن:** القيم بقوس واحد `{VAR}`، والمقاطع الشرطية بقوسين `{{?VAR}}`. وهذا بالضبط ما ينفّذه `placeholderRegex` في التطبيقين (`ReadyMessageTemplates.kt:176` و`MessageTemplateCatalog.kt:318`).

أما الاختبار فيمرّر نموذجاً مخترعاً بقوسين للقيمة نفسها `({{PLAN_NAME}})` و`{{END_DATE}}` — وهو ما لا تكتبه القاعدة أبداً. لذا الرسائل الحقيقية **سليمة**، والفشل محصور في الاختبار.

## القرار الموصى به

لا نلمس نصوص القوالب. نوسّع المُستبدِل ليقبل الصيغتين: قوس واحد وقوسان. التغيير لا يمسّ سلوكاً قائماً — القوالب الحالية بقوس واحد تبقى تعمل كما هي — لكنه يجعل التطبيق محصّناً ضد الصيغة الأخرى إن كُتبت لاحقاً.

```kotlin
private val doubleBraceRegex = Regex("""\{\{([a-zA-Z0-9_]+)\}\}""")
private val singleBraceRegex = Regex("""\{([a-zA-Z0-9_]+)\}""")
// القوسان أولاً، ثم القوس الواحد — كي لا يُستهلك الداخلي قبل الخارجي
```

ويجب أن يستخدم `extractPlaceholders` التعبيرين معاً مع إزالة التكرار.

## حالة التنظيف

لم يُدفع شيء من التنظيف حتى الآن: `main` ما زال `cd12c9d`، والصور الثلاث ما زالت في `public/assets/aistudio/`، و`README.md` غير موجود في الجذر.
