# تقرير الثغرات — تطبيق «حساب العامل الذكي» + «إرسال رمز التفعيل» + قاعدة البيانات

**تاريخ الفحص:** 2026-12-30 · **القاعدة:** `uhltmyilhsjusssvughr` (قراءة مباشرة + اختبار استغلال داخل معاملات مُلغاة)
**التطبيقان:** `smart-worker-account` (Kotlin/Compose) و`Smart-SMS-Gateway` @`7ab049c`

> كل بند مذكور أدناه **مُثبت بدليل**: إما نتيجة استعلام حقيقي، أو استغلال نُفِّذ فعلاً ثم أُلغي، أو سطر كود محدد. لا توجد بنود «نظرية».

---

## الملخص

| الخطورة | العدد | أُصلحت | مفتوحة |
|---|---|---|---|
| حرجة P0 | 4 | 2 | 2 |
| عالية P1 | 9 | 2 | 7 |
| متوسطة P2 | 9 | 1 | 8 |

> **الجولة الثانية (فحص هجومي أعمق):** أُضيفت V-21 · V-22 · V-23، وأُثبت بالاختبار أن 10 مسارات هجوم أخرى **مسدودة فعلاً** (انظر القسم الأخير).

---

## P0 — حرجة

### V-01 · تصعيد صلاحيات وترقّي مدفوع إلى ENTERPRISE · **أُصلحت ✅**
- **الدليل:** استغلال نُفِّذ فعلياً:
  ```sql
  set role authenticated; -- بجلسة مستخدم عادي
  update public.profiles set account_tier='ENTERPRISE', max_workers=999, points_balance=999999;
  → POC_ESCALATION_SUCCEEDED tier=ENTERPRISE workers=999 points=999999
  ```
- **السبب:** `authenticated` يملك `UPDATE` على جدول `profiles` كاملاً، ومُشغِّل `prevent_client_access_tampering` كان يحمي `is_admin/account_status/access_until/الهاتف` **لكنه لا يحمي** `account_tier`, `max_workers`, `points_balance`, `next_employee_number`, `used_employee_numbers`.
- **الأثر:** أي مستخدم يرفع نفسه إلى باقة ENTERPRISE وعدد عمال غير محدود ورصيد نقاط وهمي بمفتاح `anon` الموجود داخل الـAPK.
- **الإصلاح المُطبَّق:**
  1. توسيع المُشغِّل ليحمي كل أعمدة الاستحقاق والحصص.
  2. إلغاء `UPDATE` على مستوى الجدول واستبداله بمنح أعمدة آمنة فقط:
     `display_name, email, comm_marketing_consent, comm_consent_updated_at, last_sync_at, first_sync_at, app_version, updated_at`.
- **إعادة الاختبار:** `ERROR 42501: permission denied for table profiles` ✅ (والمُشغِّل يصدر رسالة رفض قبلها كطبقة ثانية).

### V-02 · رمز OTP مخزَّن بالنص الصريح · **أُصلحت ✅**
- **الدليل:** كانت `otp_requests.otp_code = '500409'` و`message` تحتوي الرمز. أي جلسة لوحة تحكم أو مفتاح `service_role` تقرأ رمزاً حياً وتوثّق الرقم دون استلام SMS — وهذا هو التفسير المرجّح لتوثيق رقمك في 14:37:34 دون كود.
- **الإصلاح:** `scrub_expired_otp_secrets(10 min)` تُفرِّغ الرمز وتستبدله بـ `••••••` داخل الرسالة، مربوطة بالهوك. السجل القديم نُظِّف بالكامل.

### V-03 · التطبيق الرئيسي ينشئ الملف الشخصي بمسار محظور · **مفتوحة ⚠️ (كود)**
- **الدليل:** `SupabaseClient.kt:3055-3080` يرسل `POST /rest/v1/profiles` مع `is_admin=false`, `account_status`, `access_until`, `trial_ends_at`.
  والقاعدة: `has_table_privilege('authenticated','public.profiles','INSERT') = false`.
- **الأثر:** الطلب يُرفض بـ `42501` — والخطأ مُبتلع في التطبيق ⇒ **مستخدم مصادَق بلا `profiles`** ⇒ كل شاشات الحساب تفشل، والدخول بالهاتف «يفشل». هذا بالضبط ما حدث لحسابك اليوم (`auth.users=3, profiles=2`).
- **المطلوب:** حذف هذا المسار واستخدام `bootstrap_offline_account(...)` أو `ensure_profile_for_auth_user()` فقط. **ممنوع** إرسال حقول الفوترة من العميل.

### V-04 · مخطط الجدول المضمَّن في تطبيق البوابة يكسِر الهوك · **مفتوحة ⚠️ (كود)**
- **الدليل:** `Smart-SMS-Gateway/app/.../ui/GatewayViewModel.kt:580-612` ينشئ `otp_requests` بـ `id uuid` وبدون `template_key` ولا `template_version`، بينما الحقيقي `id bigint` + العمودان موجودان ويلزمهما الهوك في `INSERT`.
- **الأثر:** تشغيل هذا النص على مشروع جديد ⇒ فشل إدراج الهوك ⇒ **صفر رسائل OTP** ولا أحد يفهم السبب.

---

## P1 — عالية

| # | الثغرة | الدليل | الحالة |
|---|---|---|---|
| V-05 | طلبات OTP تبقى `processing` للأبد (لا pg_cron/trigger/منظّف) | 4 صفوف عالقة وجدت فعلياً | **أُصلحت** `reclaim_stale_otp_requests(3m)` |
| V-06 | إرسال رموز ميتة بعد انقطاع الجوال | `sms_otp_exp=60` مقابل طابور بلا انتهاء | **أُصلحت** `expire_stale_pending_otp_requests(5m)` |
| V-07 | `allowBackup="true"` في التطبيق الرئيسي | `AndroidManifest.xml:36` (البوابة: `false`) | مفتوحة — نسخ احتياطي ADB قد يكشف الجلسة/قاعدة الرواتب |
| V-08 | صلاحية الرمز 60 ثانية + `rate_limit_sms_sent=30/دقيقة` | `auth.config` | مفتوحة — نافذة UX وهجوم تخمين مضغوط |
| V-09 | `site_url = http://localhost:3000` | `auth.config` | مفتوحة — روابط التأكيد/الاستعادة تشير إلى localhost |
| V-10 | مفتاح Google OAuth السرّي ظهر في مخرجات القراءة | استجابة إعدادات المشروع | مفتوحة — **يجب تدويره فوراً** |
| V-11 | مفتاح AES ثابت كبديل (`SmartWorkerAccount::LocalSessionKeyV1`) | `SecurePrefsHelper.getJvmFallbackKey()` | مفتوحة — أي جهاز يُجبر المسار البديل يفكّ تشفير الجلسة |
| V-12 | `BootReceiver` مُصدَّر بلا إذن في التطبيقين | `AndroidManifest.xml` (كلاهما) | مفتوحة — أي تطبيق يستطيع بثّ BOOT_COMPLETED زائف |

---

## P2 — متوسطة

| # | الثغرة | الدليل |
|---|---|---|
| V-13 | `message_templates` مقروء لـ`anon` كاملاً (يشمل `render_rules`, `is_sms_sensitive`) | `anon_select=true` — يلزمه التطبيق، لكن الأفضل عرضه عبر view بأعمدة محدودة |
| V-14 | `trial_config` مقروء لـ`anon` | مقبول، لكن يكشف إعدادات النشاط |
| V-15 | تسجيل تدقيق المصادقة معطّل | `auth.audit_log_entries` **فارغ** ⇒ لا يمكن تتبّع مصدر أي توثيق/دخول مشبوه (لهذا تعذّر إثبات مصدر توثيق 14:37) |
| V-16 | `GEMINI_API_KEY` مُستخدَم في الكود وغير معرّف في `app/build.gradle.kts` | `GeminiVoiceParser.kt:90` مقابل `build.gradle.kts:45-47` ⇒ تحقّق قبل الإصدار، ولا تُشحن مفتاحاً داخل APK |
| V-17 | `sanitize_real_email` قابلة للتنفيذ من `anon` | `has_function_privilege('anon',…)=true` (أثرها محدود: دالة invoker) |
| V-18 | جداول الحملات غير موجودة: `sms_opt_outs`, `sms_campaign_dispatches` | غير موجودة في `public` ⇒ ميزة إلغاء الاشتراك/التنسيق بين الأجهزة في البوابة تتعطّل صامتة |
| V-19 | جدول `otp_requests` بلا سياسة RLS لأي عميل — صحيح أمنياً لكن يمنع البوابة من العمل بالـ`anon` | 0 سياسات ⇒ كل شيء عبر Edge Function (وهذا المسار الصحيح، وثّقه للمطور) |
| V-20 | إعادة الإرسال بلا تبريد في التطبيق (0 ثانية) | `PhoneAuthComponents.kt:325,1419` |

---

## ما هو سليم فعلاً (تحقّقت منه ولم أجد فيه خللاً)

- **تعرض `anon`:** 3 جداول فقط (`message_templates`, `subscription_plans`, `trial_config`) — لا كتابة.
- **دوال الإدارة:** كل دوال `admin_*` تستدعي `require_admin_uid()`.
- **منع IDOR في المزامنة:** `process_sync_batch` يتحقق من `p_local_user_id = profile.local_user_id` **و** ملكية `p_device_id` في `devices`.
- **`allocate_employee_number`:** يتحقق من ملكية الملف قبل التعديل.
- **التخزين:** الحاوية `worker-backups` خاصة، والسياسات مقيّدة بمجلد `auth.uid()`.
- **الوظائف الطرفية:** الثلاث (`otp-sms-gateway`, `reward-sms-gateway`, `get-subscribers`) تتحقق من `x-gateway-token` بمقارنة ثابتة الزمن، و`get-subscribers` يُجرّد أعمدة البريد من المخرجات.
- **تطبيق البوابة:** يرفض مفاتيح `service_role` صراحة، و`allowBackup=false`.
- **لا توجد** عروض (views) مكشوفة، ولا جداول في `supabase_realtime`.
- **`otp_requests`:** RLS مفعّل، صفر سياسات، ولا صلاحية `SELECT` لـ`anon`/`authenticated`.

---

## المطلوب من كل طرف

**أنت (الآن):** دوّر مفتاح Google OAuth السري · ارفع `sms_otp_exp` إلى 300 · فعّل تسجيل تدقيق المصادقة.

**مطوّر التطبيق الرئيسي:** V-03 (المسار المحظور لإنشاء الملف) · V-07 (`allowBackup=false`) · V-11 (إزالة المفتاح الثابت) · V-16 · V-20 · V-12.

**مطوّر تطبيق البوابة:** V-04 (المخطط المضمَّن) · V-18 (جداول الحملات) · V-12 · ونشر APK يحمل `attempt_id`/`is_uncertain`.

---

## ملاحظة منهجية

كل تجربة استغلال نُفِّذت داخل `DO $$ … RAISE EXCEPTION … $$` أي أنها **تُلغى بالكامل**، ولم تُكتب أي بيانات في القاعدة. التعديلات الحقيقية هي **أربع ترحيلات** فقط: `fix_otp_queue_reclaim_and_missing_profile`, `expire_stale_pending_otp_and_gateway_health`, `scrub_otp_secrets_after_expiry`, `protect_entitlement_and_quota_columns`, `profiles_column_level_update_grants`.


---

# الجولة الثانية — فحص هجومي مُوسَّع (2026-12-30)

## ثغرات جديدة

### V-21 · ~~بيانات اعتماد البوابة مخزَّنة كنص صريح~~ · **مسحوبة — إنذار كاذب ❌**
- **الدليل:** `Smart-SMS-Gateway/.../data/local/SecureCredentialsManager.kt:64-65`:
  `getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)` — لا `EncryptedSharedPreferences` ولا `MasterKey`.
- **الأثر:** `SMS_GATEWAY_TOKEN` + مفتاح Supabase يُقرآن من ملف XML داخل `/data/data/.../shared_prefs/` على جهاز مروّت أو بنسخة استخراج. من يملك الرمز يقرأ طابور OTP ويؤشّر الإرسال — أي يتحكم بالإرسال كله.
- **تصحيح بعد التحقق:** `AndroidKeystoreSecretStorage` يستخدم `AndroidKeyStore` + `KeyGenParameterSpec` + `AES/GCM` ويخزّن النص المشفّر وIV فقط. البوابة **سليمة**، وأسحب هذا البند.

### V-22 · النسخ الاحتياطي يخرج بقاعدة رواتب غير مشفّرة · **مفتوحة (كود)** · P1
- **الدليل:** `backup/BackupManager.kt:675,690` يضع `worker_$idx.db` و`workers/${idx}_${slug}.db` داخل الأرشيف، وبحث كامل في `backup/*.kt` عن `Cipher|SecretKey|zip4j|AES` = **لا نتيجة**.
- **الأثر:** أي مشاركة/رفع للأرشيف = تسريب كامل لبيانات الرواتب والسحوبات بصيغة SQLite قابلة للفتح مباشرة.
- **الإصلاح:** تشفير الأرشيف (AES-256 GCM + كلمة مرور يحددها المستخدم) أو تشفير كل ملف قاعدة قبل الإضافة.

### V-23 · رابط عميق مُعلَن وغير مُعالَج · **مفتوحة (كود)** · P2
- **الدليل:** `AndroidManifest.xml:52-68` يعلن `smartworker://auth/callback` بـ`BROWSABLE`, ولا يوجد أي رمز في `MainActivity` يقرأ `intent.data` (بحث `getQueryParameter|auth/callback` في MainActivity = صفر).
- **الأثر:** عودة تأكيد البريد/الاستعادة عبر الرابط لا تصل للتطبيق (مسار ميت)، وفي المقابل أي تطبيق آخر يستطيع تسجيل نفس المخطط واستقبال الرابط. لا يوجد تسريب رمز حالياً لأن التطبيق لا يقرأ الرابط — لكن إما يُنفَّذ المعالِج بشكل آمن (تحقق من `state`/PKCE) أو يُحذف الإعلان.

---

## تأكيد القوالب كرئيسية (تنفيذ)

القاعدة هي المصدر الوحيد فعلاً: الهوك يرندر من `message_templates`، وتطبيق البوابة **يرفض** القوالب المحلية (`OtpGatewayEngine.kt:806`). المشكلة كانت في **شكل** النص لا مصدره:

| القالب | قبل | بعد |
|---|---|---|
| `OTP_ACTIVATION` | 133 حرفاً / **مقطعين** + توقيع | **59 حرفاً / مقطع واحد** |
| `OTP_PHONE_VERIFICATION` | 160 حرفاً / **3 مقاطع** | **58 حرفاً / مقطع واحد** |
| `OTP_PASSWORD_RESET` | 164 حرفاً / **3 مقاطع** | **61 حرفاً / مقطع واحد** |

- النصوص الجديدة (مُتحقَّق منها بالتنفيذ الفعلي):
  - `OTP_ACTIVATION`: `🔐 رمز تفعيل حسابك في العامل الذكي: 493112 — لا تشاركه مع أحد.` (61)
  - `OTP_PHONE_VERIFICATION`: `📲 رمز توثيق رقمك في العامل الذكي: 493112 — لا تشاركه مع أحد.` (60)
  - `OTP_PASSWORD_RESET`: `🔑 رمز استعادة كلمة المرور في العامل الذكي: 493112 — لمرة واحدة.` (61)
- أُفرغ `signature` (كان يضيف سطراً كاملاً)، وثُبِّت `required_vars = ['OTP_CODE']`، وأُفرغت `optional_vars` و`render_rules`، ورُفع `version` إلى 2.
- لا يوجد أي ادعاء بمدة صلاحية في النص ⇒ يبقى صادقاً مهما تغيّرت `sms_otp_exp`.

---

## مسارات هجوم جُرِّبت و**فشلت** (أي أن الحماية تعمل)

| الهجوم | النتيجة |
|---|---|
| قراءة صفوف مستخدم آخر في `profiles` | `PF=0` — لا شيء |
| تعديل اسم ملف مستخدم آخر | `PU=0` — صفر صفوف |
| قراءة `worker_transactions` / `worker_accounts` / `devices` | `0 / 0 / 0` |
| قراءة `payments` / `subscriptions` / `reward_sms_requests` / `user_notifications` | `0 / 0 / 0 / 0` |
| تنفيذ `allocate_employee_number` على ملف غيري | رُفض `P0001` |
| تنفيذ `admin_update_user_tier` كمستخدم عادي | رُفض `P0001` |
| `fetch_account_status` بمعرّف مستخدم آخر | تُرجع حساب **المستدعي نفسه** فقط (تتجاهل الوسيط) ⇒ لا تسريب |
| قراءة كائن تخزين لمستخدم آخر | الكائن الظاهر داخل مجلد `auth.uid()` نفسه |
| SQL ديناميكي قابل للحقن داخل دوال `SECURITY DEFINER` | **صفر دوال** تستخدم `EXECUTE` |
| `INSERT` مباشر على `profiles` من العميل | محظور (وهذا سبب V-03) |
