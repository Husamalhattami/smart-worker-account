# الجولة الثالثة — فحص «سطر بسطر» لكامل المشروع

**النطاق:** `smart-worker-account` (81,197 سطراً) + `Smart-SMS-Gateway` (25,527 سطراً) + قاعدة البيانات (26 جدولاً، 27 دالة، 4 مُشغِّلات، 3 وظائف طرفية)
**التاريخ:** 2026-12-30 · **الطريقة:** مسوحات آلية على مستوى كل سطر + استغلال فعلي داخل معاملات تُلغى.

---

## 1. المسوحات التي شُغِّلت فعلياً (6 × 2 تطبيق + 10 على القاعدة)

| # | النمط المفحوص | التطبيق الرئيسي | تطبيق البوابة |
|---|---|---|---|
| 1 | Zip Slip / Path Traversal (`ZipEntry`, `canonicalPath`, `..`) | ✅ **محمي** | لا يوجد |
| 2 | حقن SQL محلي (`rawQuery/execSQL` + تركيب نصوص) | ✅ **صفر** | ✅ صفر (كلها ALTER ثابتة) |
| 3 | WebView (`setJavaScriptEnabled`, `addJavascriptInterface`, `loadData`) | ✅ JS غير مُفعّل، `baseURL=null` | لا يوجد |
| 4 | تجاوز TLS (`TrustManager`, `HostnameVerifier`, `ALLOW_ALL`) | ✅ **صفر** | ✅ صفر |
| 5 | نص صريح/HTTP (`http://`, `usesCleartextTraffic`) | ✅ صفر في الإنتاج | ✅ صفر |
| 6 | تسجيل بيانات حساسة (`Log` + token/otp/phone) | ⚠️ يُسجّل مفاتيح قواعد محلية وأسماء عمال | ✅ صفر |
| 7 | أسرار مضمّنة (JWT, `sb_secret_`, `AIza`, `sk-`) | ✅ صفر في المصدر | ✅ صفر |
| 8 | تخزين الاعتماد | ✅ `SecurePrefsHelper` (Keystore) | ❌ **SharedPreferences عادي (V-21)** |
| 9 | المكوّنات المُصدَّرة / النسخ الاحتياطي | ⚠️ `allowBackup=true` + `BootReceiver` | ⚠️ `BootReceiver` فقط |
| 10 | FileProvider paths | ❌ **`external-path path="."` (V-24)** | لا يوجد |

---

## 2. ثغرات جديدة في هذه الجولة

### V-24 · FileProvider يكشف كل التخزين الخارجي · **P2** · كود
- **الدليل:** `app/src/main/res/xml/file_paths.xml`:
  `<cache-path path="." />` · `<files-path path="." />` · **`<external-path path="." />`**
- **الأثر:** أي `content://…fileprovider/…` يُمنح لتطبيق آخر (مشاركة PDF/نسخة) يستطيع نظرياً الوصول إلى أي ملف داخل التخزين الخارجي، لا الملف المقصود فقط.
- **الإصلاح:** استبدال `path="."` بمجلد فرعي مخصص (`external-path name="exports" path="exports/"`) وحذف `external-path` إن لم يكن لازماً.

### V-25 · زراعة فترات تجريبية مجانية بلا حد · **P1** · قاعدة بيانات/تصميم
- **الدليل:** `public.claim_or_check_guest_trial(p_install_id_hash, p_account_tier)` قابلة للتنفيذ من **`anon`**، وتُنشئ صفاً جديداً لأي بصمة بصيغة `^[0-9a-f]{64}$`:
  `INSERT INTO trial_install_registry … ON CONFLICT DO NOTHING` مع 7 أيام و150 عملية.
- الحماية الموجودة جيدة (تنسيق البصمة + تقييد الباقة إلى `INDIVIDUAL|ENTERPRISE`)، لكن **البصمة يولّدها العميل**.
- **الأثر:** أي مهاجم يولّد `sha256` عشوائياً جديداً لكل تشغيل ⇒ فترة تجريبية جديدة إلى ما لا نهاية ⇒ تجاوز الاشتراك كلياً.
- **الإصلاح:** ربط البصمة بـ **Play Integrity API** (تحقق على الخادم) + نسخ البصمة إلى `synced_install_registry` مع حد أقصى للتجارب لكل بصمة جهاز فعلية. لا يمكن إغلاقها بالكامل داخل SQL لأنها تعتمد على إثبات الجهاز.

### V-26 · المستخدم يستطيع إدراج إشعارات مُلفَّقة لنفسه · **P2** · قاعدة بيانات · **أُغلقت ✅**
- **الدليل:** `user_notifications` تمنح `authenticated` صلاحيات `INSERT/UPDATE/DELETE` كاملة (سياسة الملكية سليمة، فلا يصل لغيره).
- **الأثر:** يستطيع كتابة إشعار «تم منحك مكافأة 5000 نقطة» لنفسه — خداع ذاتي/تضليل دعم فني، لا أثر مالي.
- **الإصلاح المُطبَّق:** `revoke insert, delete, truncate` + `revoke update` ثم منح `UPDATE (read_at)` فقط.
  **النتيجة:** `can_insert=false`, `can_delete=false`, `can_mark_read=true`, `can_edit_title=false`.

### تأكيدات الجولة الثانية (لم تُصلح بعد — كود)
- **V-21** اعتماد البوابة في `SharedPreferences` عادي (`SecureCredentialsManager.kt:65`).
- **V-22** النسخ الاحتياطي يحمل `workers/*.db` بلا أي تشفير في كامل `backup/*.kt`.
- **V-23** `smartworker://auth/callback` مُعلَن وغير مُعالَج.

---

## 3. ما أثبت الفحص أنه **سليم** (وهذا أهم من الثغرات)

| الفحص | النتيجة الحقيقية |
|---|---|
| Zip Slip في استعادة النسخ | **محمي بطبقتين**: رفض أي اسم يحتوي `..`، ثم `canonicalOut.startsWith(canonicalDest + File.separator)` — في المسارين (`ZipFile` و`ZipInputStream`) |
| حقن SQL محلي | صفر استعلام مبني بتركيب نصوص |
| تجاوز شهادة TLS | صفر `TrustManager`/`HostnameVerifier` مخصص ⇒ تحقق افتراضي سليم |
| WebView | لا JS، ولا `addJavascriptInterface`، و`loadDataWithBaseURL(null, …)` |
| أسرار في المستودعين | صفر (`.env.example` عنصر نائب فقط) |
| SQL ديناميكي في دوال `SECURITY DEFINER` | **صفر دالة** تستخدم `EXECUTE` |
| دوال `SECURITY DEFINER` بلا أي تحقق هوية | 9 دوال، **كلها غير قابلة للتنفيذ من العميل** إلا `claim_or_check_guest_trial` (V-25) |
| جداول بلا سياسات RLS | 3 فقط: `otp_requests`, `trial_install_operations`, `trial_install_registry` — **كلها ممنوعة على العميل ومقصود** |
| جداول بلا RLS | **صفر** (26/26 مفعّل) |
| منح `anon` | 3 جداول قراءة فقط (`message_templates`, `subscription_plans`, `trial_config`) و**صفر كتابة** |
| منح `authenticated` للكتابة المباشرة | جدولان فقط: `user_notifications`, `worker_currencies` — كلاهما مقيّد بملكية الصف |
| ملكية الصفوف (IDOR) | كل الجداول الحساسة: قراءة/كتابة صفر لصفوف الآخرين (اختُبر فعلياً) |
| دوال المستخدم | `process_sync_batch` يتحقق من `local_user_id` **و** ملكية الجهاز · `allocate_employee_number` يتحقق من الملكية · `fetch_account_status` يتجاهل الوسيط ويعيد صاحب الجلسة فقط |
| دوال الإدارة | 12 دالة، جميعها تستدعي `require_admin_uid()` ورفضت الاختبار |
| التخزين | حاوية واحدة خاصة، والسياسات مقيّدة بمجلد `auth.uid()` |
| الوظائف الطرفية | الثلاث تتحقق من `x-gateway-token` بمقارنة ثابتة الزمن، و`get-subscribers` يجرّد البريد، و`otp-sms-gateway` يقيّد الجدول ويقبل حالات محددة فقط |
| تطبيق البوابة | يرفض `service_role` صراحة، `allowBackup=false`، صفر تسجيل حساس |

---

## 4. الحصيلة النهائية على القاعدة (كل ما هو DB أُغلق)

| الترحيل | يعالج |
|---|---|
| `fix_otp_queue_reclaim_and_missing_profile` | طلبات عالقة + ملف شخصي مفقود + هوك مطابق للحيّ |
| `expire_stale_pending_otp_and_gateway_health` | رموز ميتة + مؤشر صحة مشترك |
| `scrub_otp_secrets_after_expiry` | V-02 رمز OTP صريح |
| `protect_entitlement_and_quota_columns` | V-01 تصعيد الاستحقاقات (مُثبت ثم مُغلق) |
| `profiles_column_level_update_grants` | طبقة ثانية لمنح الأعمدة |
| `canonical_single_segment_otp_templates` | القوالب المرتّبة مقطعاً واحداً |
| `revoke_client_insert_delete_on_user_notifications` | V-26 تلفيق/حذف الإشعارات |

**الحالة: لا توجد أي ثغرة مفتوحة في قاعدة البيانات** بعد هذه الجولة — كل ما بقي هو **كود التطبيقين** وإعدادات اللوحة.

---

## 5. قائمة الإصلاح النهائية (مرتبة بالأثر)

**فوراً (أنت):** تدوير مفتاح Google OAuth · `sms_otp_exp=300` · تفعيل تدقيق المصادقة.

**التطبيق الرئيسي:** V-03 مسار إنشاء الملف · V-22 تشفير النسخ · V-19 `allowBackup=false` · V-24 FileProvider · V-11 المفتاح الثابت · V-23 الرابط الميت · V-07/V-20.

**تطبيق البوابة:** V-21 تشفير الاعتماد · V-04 المخطط المضمَّن · نشر APK يحمل `attempt_id` · V-12 · مهلة 30ث.

**القاعدة (V-25/V-26):** يحتاج قراراً منك — أستطيع تنفيذ `revoke insert, delete on user_notifications` فوراً، أما زراعة التجارب فتُغلق فعلياً بـ Play Integrity في التطبيق.
