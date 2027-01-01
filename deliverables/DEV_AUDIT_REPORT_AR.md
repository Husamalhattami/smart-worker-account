# تقرير تدقيق هندسي شامل — تطبيق «حساب العامل الذكي»

**الجمهور المستهدف:** مطورو المشروع (Android + Supabase)
**الفرع المدقَّق:** `arena/c278579c-smart-worker-account` @ `ce64ace` (مقابل `main`)
**تاريخ التدقيق:** 2026-12-30
**نوع التدقيق:** تدقيق ساكن (Static) — قراءة كود + مسح آلي. **لا يوجد أي تعديل على الكود.**
**بيئة التدقيق:** مستودع Git فقط، بدون JDK / Gradle / Android SDK / وصول لقاعدة الإنتاج.

---

## 0) كيف تقرأ هذا التقرير

| الرمز | المعنى |
|---|---|
| **P0** | يجب الإصلاح قبل أي إصدار. يسبب فقدان بيانات، أو انحراف مالي، أو تعطّل مزامنة. |
| **P1** | يسبب أرقاماً خاطئة أو سلوكاً مضلِّلاً. يحتاج إصلاحاً في الدورة القادمة. |
| **P2** | دين تقني / كود ميت / مخاطر مستقبلية. |
| **[آلي]** | مُثبت بأمر أو سكربت (يمكنك إعادة تشغيله — انظر §3). |
| **[قراءة]** | مُثبت بقراءة يدوية للكود مع رقم السطر. |
| **[تشغيل]** | لا يمكن إثباته إلا بتشغيل التطبيق/الخادم — مذكور في §11. |

**ملاحظة أمانة علمية:** هذا التقرير **لا يدّعي** أنه قرأ كل سطر في المستودع. §2 يعطيك خريطة دقيقة لما قُرئ سطراً بسطر، وما فُحص بالأنماط، وما لم يُغطَّ. البنود أدناه مبنية على أدلة محددة (ملف:سطر) وليست تخمينات.

---

## 1) البطاقة التقنية

| العنصر | القيمة |
|---|---|
| الحزمة | `com.aistudio.salarycompanion.arifi` |
| الإصدار | `versionCode 133` / `1.3.3` |
| SDK | compile 36 / target 35 / min 24 |
| الواجهة | Jetpack Compose (RTL عربي) |
| التخزين المحلي | Room 21 (قاعدة **منفصلة لكل عامل**) + SharedPreferences |
| السحابة | Supabase (Auth + Postgres + RLS + RPC) + Edge Functions (Deno/TS) |
| المزامنة | طابور محلي (outbox) + LWW على `updated_at_ms` |
| النسخ الاحتياطي | `.json.gz` (V2) + `.zip` + `.db` + `.json` قديم |
| Dependencies بارزة | Room, Compose, OkHttp/Retrofit, AdMob, SpeechRecognizer, Biometric |
| الاختبارات | 52 ملفاً / **293** اختباراً (`app/src/test`) — **لم تُنفَّذ في هذه البيئة** |
| CI | `build-debug-apk.yml` (يشغّل `testDebugUnitTest`) و`release-apk.yml` |

---

## 2) خريطة التغطية الدقيقة

### 2.1 مقروء **سطراً بسطر** (100%)

| الملف | الأسطر |
|---|---|
| `data/Entities.kt` | 177 |
| `data/Dao.kt` | 253 |
| `data/AppDatabase.kt` | 838 |
| `data/SalaryRepository.kt` | 368 |
| `util/SalaryCalculationEngine.kt` | 774 |
| `util/LeaveUtils.kt` | 123 |
| `util/AbsenceUtils.kt` | 122 |
| `util/SecurePrefsHelper.kt` | 185 |
| `sync/MoneyUtils.kt` | 143 |
| `sync/SyncDao.kt` | 113 |
| `backup/CompressedJsonBackupCodec.kt` | 905 |
| `backup/BackupManager.kt` | 3132 |
| `AndroidManifest.xml`, `res/xml/*.xml`, `app/build.gradle.kts`, `build.gradle.kts`, `settings.gradle.kts`, `.github/workflows/*.yml` | ~600 |

### 2.2 مقروء **دالة بدالة + مقاطع كثيفة** (≈60–90%)

| الملف | الأسطر | ما لم يُقرأ بالكامل |
|---|---|---|
| `sync/SyncManager.kt` | 5529 | أجسام دوال مساعدة متوسطة الخطورة (نمط الفحص الآلي غطّاها) |
| `sync/SupabaseClient.kt` | 4081 | بعض دوال التحليل/البناء المساعدة |
| `viewmodel/SalaryViewModel.kt` | 6220 | أجزاء واجهة/تحويل نصوص (مسارات المال/الحذف/الاستعادة قُرئت) |
| `util/PdfPrintHelper.kt` | 2431 | تنسيق التصميم (منطق الأرقام قُرئ) |
| `util/WorkScheduleModels.kt` | ~480 | أجزاء عرض |
| `supabase/migrations/20261230_mandatory_yemen_phone_verification.sql` | 1816 | بعض الفروع الفرعية |
| `supabase/migrations/20261227_phase8_account_closures.sql` | 1080+ | أجزاء إنشاء الفهارس |
| `supabase/schema_phase2_subscriptions.sql` | 3373 | أجزاء الدفع/الإحالات |

### 2.3 فحص آلي شامل + قراءة موجَّهة (واجهة)

`ui/` = 15 ملفاً / **~29,800 سطر** — فُحصت بأنماط (حذف، `!!`، `catch`، `Locale`، `toInt()`، `remember`، `LaunchedEffect`) مع قراءة المقاطع المشتبهة. **لم تُقرأ سطراً بسطر.**

| ملف | أسطر | دوال |
|---|---|---|
| `ui/SalaryApp.kt` | 13,627 | 49 |
| `ui/SubscriptionAndAuthDialogs.kt` | 2,135 | 5 |
| `ui/AdminDashboardDialog.kt` | 1,936 | 12 |
| `ui/PhoneAuthComponents.kt` | 1,805 | 11 |
| `ui/OnboardingAndEnterpriseUi.kt` | 1,710 | 10 |
| `ui/AccountSyncDialog.kt` | 1,325 | 3 |
| `ui/AdminDashboardSubDialogs.kt` | 1,083 | 3 |
| `ui/BackupRestoreDialogs.kt` | 1,081 | 4 |
| `ui/WorkShiftManagementDialog.kt` | 856 | 4 |
| `ui/AdminReferralRewardModal.kt` | 853 | 3 |
| `ui/AdminReferralsTab.kt` | 607 | 3 |
| `ui/MandatoryPhoneLinkScreen.kt` | 539 | 2 |
| `ui/AdminWorkerAccountsTab.kt` | 535 | 4 |
| `ui/OperationStatusFeedbackOverlay.kt` | 359 | 2 |
| `ui/LaunchSplashOverlay.kt` | 242 | 1 |

**الخلاصة:** كل طبقات المنطق (بيانات، حسابات، نسخ، مزامنة، SQL الأساسي) مغطاة بعمق. الواجهة مغطاة بالأنماط + المقاطع الحساسة.

---

## 3) المنهجية (قابلة لإعادة التشغيل)

```bash
# 1) توقيعات RPC: ما يستدعيه Android مقابل ما تعرّفه SQL
grep -rhoE 'callRpc\([^,]*, *"[a-z0-9_]+"' app/src/main/java | grep -oE '"[a-z0-9_]+"' | tr -d '"' | sort -u
grep -rhoiE 'CREATE OR REPLACE FUNCTION [a-z0-9_.]+' supabase/ | sed 's/.*\.//' | sort -u

# 2) الدوال المعرّفة بلا أي مُستدعٍ (كود ميت)
for fn in markTransactionsSynced buildFullBackupZipInternal restoreBackupJson; do
  echo "$fn: $(grep -rn "$fn" app/src/main/java --include=*.kt | grep -v 'fun ' | wc -l) callers"
done

# 3) catch صامت (لا Log ولا throw ولا رسالة)
#    (سكربت Python في §3.1)

# 4) RLS: الجداول مقابل السياسات مقابل المنح
#    (سكربت Python في §3.2)

# 5) تنسيقات المال/التواريخ
grep -rn 'simpleDateFormat\|SimpleDateFormat(' app/src/main/java | grep -c 'Locale("ar")'
grep -rn '\.toInt()' app/src/main/java/com/example/ui/SalaryApp.kt | head

# 6) محاولة البناء/الاختبار (تفشل هنا لغياب JDK)
./gradlew :app:testDebugUnitTest --stacktrace
```

### 3.1 نتائج المسح الآلي الأساسية

| المؤشر | النتيجة |
|---|---|
| `!!` (non-null assertion) | **20** (منها **1 إيجابية كاذبة**: `SalaryApp.kt:1718` داخل نص) |
| `catch` صامت/فارغ | **98** (أعلاها `SupabaseClient` 19، `BackupManager` 11، `SyncManager` 11، `AppDatabase` 9، `LicenseSecurityManager` 6، `AppIntegrityHelper` 5) |
| `GlobalScope` / `runBlocking` / `Thread.sleep` | **0** (نقطة إيجابية) |
| `String.format` بلا `Locale.US` | **0** فعلياً (التزام جيد) |
| `SimpleDateFormat` | **21**، كلها `Locale("ar")`، صفر `DateTimeFormatter` |
| `BigDecimal` | **2** (كلها في `MoneyUtils`) مقابل `Double` في كل المشروع |
| `@Query` في Room | **87** (منها **54** بـ`SELECT *`) |
| دوال RPC في Android / الموجودة في SQL | **25 / 24** |
| جداول SQL / مفعّلة RLS / بلا أي سياسة | **25 / 25 / 1** (`trial_install_registry` — مقصود) |
| جداول مذكورة في المنح/السياسات بلا `CREATE TABLE` | **1** (`message_templates`) |

---

## 4) P0 — أعطال حرجة (فقدان/تلف بيانات، انحراف مالي، تعطّل مزامنة)

### DEV-001 — دالة الإقفال `close_worker_period` غير موجودة في SQL، وتوقيعها في التطبيق يخالف `close_account_period` `[آلي]`

**الموضع:** `sync/SupabaseClient.kt:2777-2833` ← `supabase/migrations/20261227_phase8_account_closures.sql:215-321`
**الدليل:**

- التطبيق: `callRpc(session, "close_worker_period", params)` والوسائط:
  `p_local_user_id, p_device_id, p_local_worker_key, p_close_uuid, p_period_start_ms, p_period_end_ms, p_opening_balance, p_closing_balance, p_currency, p_work_mode, p_snapshot` (السطور 2801-2812).
- SQL: `public.close_account_period(p_local_user_id, p_device_id, p_client_uuid, p_local_worker_key, p_period_start_ms, p_period_end_ms, p_net_balance_carried_forward, p_earned_total, p_spending_total, p_draw_total, p_deposit_total, p_absence_deduction_total, p_settlement_tx_uuid, p_note)` (السطور 215-229).
- نتيجة المقارنة الآلية: **24 من 25** دالة موجودة، والمفقودة الوحيدة هي `close_worker_period`.

**السيناريو:** أي عملية «إقفال شهر/فترة» من التطبيق → PostgREST يعيد `PGRST202 function not found` (أو 404) → `TransportCallResult.HttpError`.
**الأثر:** مسار الإقفال هو **حاجز (barrier)** في `SyncManager.kt:621-622`؛ فشله يعني بقاء `earliestClosure.id` ثابتاً و**حجب كل الأحداث ذات `id` أكبر إلى الأبد** (`SyncManager.kt:487-845`). النتيجة: توقف المزامنة الكامل بعد أول إقفال، ونمو الطابور، وبيانات على الجهاز لا تصل السحابة.
**اتجاه الإصلاح:** حسم الاسم على الخادم الحقيقي أولاً (`select proname, pg_get_function_arguments(oid) from pg_proc where proname like 'close%'`)، ثم توحيده في جهة العميل **و** المستودع، بما يشمل أسماء الوسائط والجداول (`period_closures` مقابل `account_closures` — `util/AccountClosureModels.kt:15-16`).

---

### DEV-002 — `syncState` في الجداول الفرعية لا يُحدَّث أبداً؛ الدالة موجودة ولا تُستدعى `[آلي]`

**الموضع:** `data/Dao.kt:44-45` (`markTransactionsSynced`) مقابل `sync/SyncDao.kt:60` (`markSynced` للطابور فقط)
**الدليل:** البحث عن أي استدعاء لـ`markTransactionsSynced` في `app/src/main/java` = **صفر** (الدالة معرّفة فقط).

**الأثر (ثلاثي):**
1. كل الصفوف تبقى `syncState = "PENDING"` بعد نجاح المزامنة (أكاذيب في الواجهة + إحصاءات خاطئة).
2. `backfillExistingWorkersToQueue` (`SyncManager.kt:279-346`) يعيد إدراجها في كل تشغيل → **دفع مكرر دائم**.
3. LWW في `recoverCloudWorkersIntoLocalRoomWithOutcome` يستخدم `existing.syncState != "PENDING"` كشرط كسر تعادل (`SyncManager.kt:~3800` فصاعداً) ⇒ صف **متزامَن فعلاً** يُعامل كأنه محلي غير مؤكَّد، فيُستبدل ببيانات سحابية أقدم.

**اتجاه الإصلاح:** استدعاء `markTransactionsSynced(ackedUuids)` (ومثيلاتها لكل الجداول) بعد كل `acked_event_ids`، أو توحيد الحالة في طبقة واحدة.

---

### DEV-003 — لا يوجد أي مسار لفتح/تصحيح إقفال خاطئ (في Android أو SQL) `[آلي]`

**الدليل:** بحث شامل عن `reopen|unlockClosure|isLocked = false|deleteClosure|removeClosure` في `app/src/main/java` = **صفر نتائج**.
وفي SQL: `ACCOUNT_CLOSURE` غير قابل للتعديل/الحذف داخل `process_sync_batch`، والمُشغّل `prevent_locked_period_tx_mutation` (`20261227_phase8_account_closures.sql:138-210`) يرفض تعديل/حذف أي حركة `tx_timestamp <= MAX(period_end_ms)`.

**الأثر:** خطأ واحد في الإقفال (بسبب DEV-020/DEV-021) يجمّد الحساب نهائياً: لا تصحيح، لا حذف، ولا إعادة تصفية. الخيار الوحيد للمستخدم: حذف العامل = فقدان كل تاريخه.
**اتجاه الإصلاح:** مسار إداري مُدقَّق (audit-logged) لإبطال إقفال: `reopen_account_period(uuid, reason)` يضبط `is_locked=false`، ويُرخّص المُشغّل عبر `current_setting('app.closure_reopen')`، مع قيد صلاحية + `admin_actions` + نافذة زمنية (مثلاً 24 ساعة).

---

### DEV-004 — دمج النسخ يتعامل مع الصفوف بمفتاح «الثانية + المبلغ + الوصف» ثم يحذف «التكرارات» حذفاً نهائياً `[قراءة]`

**الموضع:** `backup/CompressedJsonBackupCodec.kt` (توليد المفاتيح الطبيعية + `mergeWorkerIntoRoomDb`)
**الآلية:** يُشتق مفتاح طبيعي من `timestamp/1000` + `amount` مقرَّب + `pieceName`/`note` بأحرف صغيرة، وتُعتبر الصفوف ذات المفتاح المتساوي «تكراراً» ثم تُحذف نهائياً (`DELETE`).

**السيناريو الواقعي:** إدخال سريع لصرفيتين 2000 ريال لنفس اليوم/الوصف (شائع جداً) خلال نفس الثانية، أو استيراد دفعة صرفيات أنشأها `syncAutoDailySpendingsForWorker` لنفس اللحظة.
**الأثر:** **يُفقد أحدهما نهائياً** (لا soft-delete، ولا حدث حذف في الطابور) ⇒ السحابة تحتفظ بالصف، والجهاز حذفه ⇒ إعادة إدخاله في الاستعادة التالية (DEV-005) ⇒ حلقة فقدان/عودة.
**اتجاه الإصلاح:** المفتاح يجب أن يكون `clientUuid` (موجود وفريد `unique index` في كل الجداول). التكرار الحقيقي هو التكرار بـ`clientUuid` فقط. أي مفتاح مُشتق آخر يجب أن يكون «تشخيصياً» لا «قراري».

---

### DEV-005 — استرجاع السحابة يعيد إدخال حركات مفقودة داخل فترة مقفلة `[قراءة]`

**الموضع:** `sync/SyncManager.kt:3888-3890` (داخل `recoverCloudWorkersIntoLocalRoomWithOutcome`)
**الآلية:** الحركات الموجودة محلياً داخل فترة مقفلة محمية من التعديل/الحذف العكسي، لكن الحركات **غير الموجودة محلياً** تُدرَج من السيرفر بلا استثناء للفترات المقفلة.

**الأثر:** بعد الإقفال تُضاف حركة قديمة ⇒ مجموع الحركات ≠ الرصيد المقفل ⇒ الشاشة تعرض رصيداً لا يطابق التفاصيل. وأي محاولة دفعها للسحابة تصطدم بالمُشغّل (`DEV-003`) فيبقى الصف محلياً للأبد ويُسدّ الطابور.

---

### DEV-006 — فشل الإقفال بعد نجاح جزئي للدفعة يُبتلع بلا إعادة محاولة ولا إشعار `[قراءة]`

**الموضع:** `sync/SyncManager.kt:835-837`
```kotlin
if (totalSynced == 0) RetryLater /* else: صمت */
```
**الأثر:** أسوأ حالة (أحداث غير مزامنة إلى الأبد) تُعرض للمستخدم كنجاح.

---

### DEV-007 — `txPayload` لا يرسل `locked_closure_uuid` بينما النسخة الاحتياطية ترسله `[قراءة]`

**الموضع:** `sync/SyncManager.kt:5443-5459` (payload المزامنة) مقابل `backup/CompressedJsonBackupCodec.kt:200-202` (النسخة تُصدّره).
**الأثر:** الخادم يعتمد على هذا الحقل في:
- منع تعديل الحركة داخل فترة مقفلة (`20261227_phase8_account_closures.sql:196-200`)
- التمييز بين حركة عادية وحركة التصفية.

بدون الحقل: حركة التصفية تُرفض من الخادم (تاريخها ≤ الحد المقفل و`locked_closure_uuid = null`) ⇒ **طابور مسدود عند حركة التصفية**.

---

### DEV-008 — مساران مختلفان لإنشاء الإقفال (Android يمنع، SQL يقبل) `[قراءة]`

`process_sync_batch` (`supabase/migrations/20261230_mandatory_yemen_phone_verification.sql:1100-1787`) ما زال يعالج `ACCOUNT_CLOSURE` (تحقق نوع + `ON CONFLICT DO NOTHING` + فحص `MAX(period_end_ms)`)، بينما التعليقات في `SyncManager.kt:621-622` و`AccountClosureModels.kt:98` تقول إن الإقفال **لا يمر** من هنا.
**الأثر:** أي عميل قديم أو مسار احتياطي ينشئ إقفالاً **بدون** حركة تصفية وبدون تعديل الرصيد/تاريخ البدء ⇒ إقفال ناقص غير قابل للتصحيح (DEV-003).

---

### DEV-009 — استيراد JSON القديم داخل `SalaryViewModel` يحذف كل الحركات ثم يُدخلها في حلقة غير معاملاتية (كود ميت خطِر) `[آلي]`

**الموضع:** `viewmodel/SalaryViewModel.kt:5642-5760` (`restoreBackupJson`)
```kotlin
if (root.has("transactions")) {
    val txArray = root.getJSONArray("transactions")
    targetRepo.deleteAllTransactions()      // ← حذف كامل أولاً (5706)
    for (...) { targetRepo.insertTransaction(tx) }  // ← إدخال واحد-واحد
}
```
**إثبات أنه غير مستخدم:** لا يوجد أي مُستدعٍ في `app/src/main` (فقط `exportBackupJson` مستخدمة في `Stage2SecurityAndDashboardTest.kt:109`).
**الأثر الكامن:** `insertTransaction` يمرّ عبر `AccountClosureGuard`؛ أي استثناء في منتصف الحلقة (حركة داخل فترة مقفلة، أو `WriteAccessBlockedException`) يترك الهدف **بحذف مكتمل وإدخال جزئي** — أخطر نمط تلف بيانات ممكن. وهو كود قابل للتفعيل بضغطة في المستقبل.
**ملاحظة إيجابية:** المسار الرسمي المستخدم فعلاً (`BackupManager.importLegacyLocalBackup` — `SalaryViewModel.kt:2959`) مصمَّم بأمان (دمج غير مُدمِّر، UUID حتمي، تحقق مالك، نسخة قراءة معزولة).
**اتجاه الإصلاح:** حذف `restoreBackupJson`/`exportBackupJson`، أو تحويل الحذف إلى soft-delete داخل `withTransaction {}` مع Rollback.

---

### DEV-010 — استيراد نسخة قديمة يمكن أن يفرض PIN لا يعرفه المستخدم `[قراءة]`

**الموضع:** `viewmodel/SalaryViewModel.kt:5670` (قراءة `securityPin` من الملف) + `5700-5702`:
```kotlin
if (importedSecEnabled && importedLegacyPin.length >= 4 && !appSecurityState.value.hasPinSet) {
    updateAppSecurity(true, importedLegacyPin, importedBioEnabled)
}
```
**الأثر:** استيراد نسخة شخص آخر (أو نسخة قديمة نسيت PINها) ⇒ يُفعّل قفل التطبيق بـPIN مجهول ⇒ **قفل خارج الحساب** مع بيانات بداخله.
**ملاحظة:** هذا في نفس الدالة الميتة DEV-009، فالأثر حالياً نظري — لكنه يُثبت أن هذه الدالة غير صالحة للاستخدام.

---

### DEV-011 — استعادة نسخة تُسقط قفل التطبيق بلا إشعار `[قراءة]`

- التصدير: `BackupManager.kt:502-508` يصفّر `securityPin/securityEnabled/biometricEnabled` (صحيح أمنياً).
- `CompressedJsonBackupCodec.encodeToJson` **لا يُصدّر** `securityEnabled`/`biometricEnabled` إطلاقاً.
- الـPIN الحقيقي في `app_security_prefs` (`SalaryViewModel.kt:889-934`) وهو **غير مشمول** بالنسخة.
**الأثر:** بعد الاستعادة على جهاز جديد، التطبيق يفتح بلا قفل، والمستخدم يظن أن الحماية انتقلت. يجب إظهار تنبيه صريح، أو تضمين `security_pin_hash` (بعد تشفيره بمفتاح مشتق من عبارة مرور).
**ملاحظة مهمة:** `SalarySettings.securityPin` **ما زال مستخدَماً** كمسار بديل (`SalaryViewModel.kt:3279-3298`، و`AppDatabase` يضيف العمود كترحيل) — فهو حقل قديم غير ميت، وتصفيره في التصدير يعني أن نسخة قديمة تُعيد تشغيل القفل بـ«لا شيء».

---

### DEV-012 — إجازة بلا `startDate` في نسخة تالفة/قديمة تبتلع كل أيام العمل `[قراءة]`

**الموضع:** `backup/CompressedJsonBackupCodec.kt:470`
```kotlin
startDate = lv.optLong("startDate", settings.startWorkDate),
```
مع `LeaveUtils.isDayInLeave`: إذا كان `endDate = null` فالإجازة **مفتوحة إلى ما لا نهاية**.
**الأثر:** سجل إجازة ناقص واحد (استيراد يدوي/نسخة معدّلة/تحويل صيغة) ⇒ كل يوم من `startWorkDate` إلى اليوم يُعتبر إجازة ⇒ **الاستحقاق = 0 والرصيد ينهار**، بلا رسالة خطأ. نفس النمط في `createdAt/updatedAt` الافتراضية (`settings.updatedAt`) التي تُفسد ترتيب LWW.

---

### DEV-013 — فك ضغط gzip/zip بلا أي حد للحجم أو عدد المدخلات (قنبلة ضغط) `[قراءة]`

**الموضع:**
- `CompressedJsonBackupCodec.kt:95-105` — `GZIPInputStream(...).readText()` **بلا سقف** (يُقرأ الناتج المفكوك كاملاً في `String`).
- `BackupManager.kt:1014` — الاستدعاء داخل `inspectMultiWorkerGzipJson`.
- `BackupManager.kt:1112-1167` — `extractArchiveToDirectory` تفكّ كل المدخلات بلا حد إجمالي (بحماية `..` و`canonicalPath` جيدة، لكن بلا سقف حجم/عدد).
**الأثر:** ملف gzip بحجم 1 MB يمكن أن يتوسّع إلى جيجابايت ⇒ `OutOfMemoryError`/نفاد مساحة الكاش عند **مجرد معاينة** الملف (قبل أي تأكيد من المستخدم) ⇒ انهيار التطبيق أو فقدان نسخ مؤقتة أخرى في نفس المجلد.
**ملاحظة إيجابية:** حماية Zip-Slip موجودة ومطبَّقة في المسارين (`BackupManager.kt:1121-1126` و`1147-1152`).

---

### DEV-014 — نسخ الملف بالكامل إلى الكاش قبل التحقق، بلا سقف حجم `[قراءة]`

**الموضع:** `BackupManager.kt:925-930` (نسخ `input.copyTo(output)` ثم فحص الترويسة).
**الأثر:** اختيار ملف 5 GB من «التنزيلات» = امتلاء `cacheDir` (وقد يمنع النظام الكتابة) قبل أن يُقال للمستخدم «صيغة غير مدعومة».

---

### DEV-015 — ملف نسخة ناقص الحقول يُستعاد بنجاح بقيم مُختلقة `[قراءة]`

**الموضع:** `CompressedJsonBackupCodec.decodeFromJson`
**القيم الافتراضية:** `monthlySalary = 150000`، `standardSpendingAmount = 2000`، `startWorkDate = now`، `updatedAt = settings.updatedAt`، `syncState = "PENDING"` لكل الصفوف.
**الأثر:** استعادة «ناجحة» لمستخدم لا يعرف أن تاريخ بدء العمل صار **لحظة الاستعادة** ⇒ كل الاستحقاقات السابقة تتبخر، والراتب 150000 افتراضياً. لا تحذير ولا خيار إلغاء.

---

### DEV-016 — التحقق بعد التصدير يتحقق من «عدد العمال» فقط `[قراءة]`

**الموضع:** `BackupManager.kt:608-613`
```kotlin
val verifiedPayload = CompressedJsonBackupCodec.decodeFromJson(verifyJson)
if (verifiedPayload.workers.size != workerPayloads.size) return null
```
**الأثر:** عامل بلا حركات أو بجداول فارغة يمرّ. لا مقارنة لأعداد الصفوف لكل جدول (`transactions/spendingHistories/leaves/salaryHistories/accountClosures`) ولا لمجموع المبالغ — وهو أرخص اختبار تكامل ممكن.

---

### DEV-017 — `captureLiveWorkerSnapshot` يُسقط عاملاً كاملاً بصمت `[قراءة]`

**الموضع:** `BackupManager.kt:1324+`
```kotlin
catch (t: Throwable) { null }   // يُترجم إلى "تخطَّ هذا العامل"
```
**الأثر:** نسخة متعددة العمال تُعلَن «مكتملة» بلا هذا العامل. المستخدم يكتشف ذلك في يوم الاستعادة.

---

### DEV-018 — الحذف الفعلي (hard delete) متاح عبر طبقة البيانات والواجهة `[قراءة]`

**الموضع:** `data/Dao.kt` — `deleteAllTransactions`، `deleteAllSalaryHistories`، `deleteAllSpendingHistories`، `deleteAllLeaves`، `deleteTransactionById`… و`data/SalaryRepository.kt` يعرّضها، و`SalaryViewModel:5145-5177` (`resetAllData`) يستخدمها.
**الأثر:** لا سجل لما حُذف، ولا إمكانية استرجاع، ولا حدث حذف مضمون في الطابور. أي خطأ في تأكيد المستخدم = فقدان نهائي فوري (والنسخة الاحتياطية نفسها فيها مشاكل DEV-004/015).

---

### DEV-019 — خلط العملات في مجموع واحد (لا حقل عملة في الحركة) `[آلي]`

**الدليل:**
- `data/Entities.kt:46-62` — `Transaction` بلا حقل `currency`.
- `util/SalaryCalculationEngine.kt` — **صفر** إشارة لكلمة `currency` في 774 سطراً.
- `SalarySettings.currency` نص عرض واحد + جدول `currencies` للاختيار.
**الأثر:** (أ) تغيير العملة في الإعدادات **يعيد تسمية كل التاريخ المالي** بعملة أخرى مع بقاء الأرقام؛ (ب) أي مجموع يخلط عملات هو رقم بلا معنى؛ (ج) لا تحويل ولا سعر صرف ولا فصل أرصدة.

---

### DEV-020 — إقفال بمبلغ مختلف عن الذي رآه المستخدم، ثم لا يمكن تصحيحه `[قراءة]`

**الموضع:** `util/SalaryCalculationEngine.kt:568, 718` (إعادة حساب خصم الغياب بسعر/جدول **لحظة الإقفال**) + `computeSettlementRepairs` (أساس `openingTx?.amount ?: 0.0`) مقابل `computeSettlementPlan` (أساس `settings.openingBalance`).
**الأثر:** تغيير الراتب أو الجدول الأسبوعي بين المعاينة والإقفال يُنتج مبلغاً مقفلاً مختلفاً، ويُثبَّت نهائياً (DEV-003). تعارض أساس الرصيد الافتتاحي يمكن أن يقلب الرصيد بعد الإقفال.

---

## 5) P1 — أخطاء حسابية وسلوك مضلِّل

### DEV-021 — الراتب اليومي = الشهري ÷ 30 دائماً `[قراءة]`

`util/SalaryCalculationEngine.kt:128` و`data/Entities.kt:80`.
| الحالة | الحساب | النتيجة مقابل راتب 150,000 |
|---|---|---|
| يناير (31 يوماً) | 31 × 5000 | **155,000** (+3.33%) |
| فبراير (28) | 28 × 5000 | **140,000** (−6.67%) |
| أبريل (30) | 30 × 5000 | 150,000 (صحيح) |
لا يوجد أي سقف شهري في المحرك.

### DEV-022 — احتساب يوم اليوم كاملاً من منتصف الليل
`util/SalaryCalculationEngine.kt:193-197`. الرصيد يقفز بمقدار يوم في 00:00 قبل أن يُعمل؛ تقارير الصباح تخالف تقارير الليلة السابقة.
**اتجاه:** `dayFraction = elapsedMinutesToday / scheduledMinutesToday` أو احتساب اليوم عند إغلاقه.

### DEV-023 — الغيابات القديمة تُقيَّم بسعر اليوم الحالي
`util/SalaryCalculationEngine.kt:250-255` — رياضياً `priorAbsenceCount × currentDailyRate`. تغيير الراتب يغيّر بأثر رجعي خصومات غيابات مضت، ولا يوجد سجل يفسّر الرقم.

### DEV-024 — الجدول الأسبوعي لا يوقف الاستحقاق
`util/SalaryCalculationEngine.kt:185-200` يضيف `dayRate` لكل يوم غير إجازة؛ `WorkScheduleResolver` يُستخدم فقط لمنع خصم الغياب (236). النتيجة: أجر أيام الراحة يُستحق (~+28% لجدول 5 أيام)، و`workedDays` (267) لا يطرحها ⇒ تناقض داخلي بين «أيام العمل» و«الأجر».

### DEV-025 — غياب بلا «لقطة شفت» يُستبعد من الحساب كلياً
`util/SalaryCalculationEngine.kt:166`:
```kotlin
!(it.type == "ABSENCE" && !it.withSpending && !shiftSnapshots.containsKey(it.clientUuid))
```
غياب أُنشئ قبل تفعيل الشفتات، أو استُعيد من نسخة بلا `shiftAbsenceSnapshotsJson`، **لا يُخصم** ويبقى ظاهراً في القائمة ⇒ رصيد أعلى من الحقيقة بلا تفسير.

### DEV-026 — حساب الأيام بالتوقيت المحلي وقسمة ثابتة
`util/SalaryCalculationEngine.kt:140-153`: منتصف الليل بمنطقة الجهاز و`/86_400_000` ⇒ خطأ يوم كامل عند DST أو تغيير المنطقة. الأرقام التاريخية تتغيّر بتغيير إعدادات الجهاز دون لمس البيانات.
**اتجاه:** `java.time.LocalDate` + `ChronoUnit.DAYS.between` بمنطقة عمل ثابتة محفوظة مع العامل.

### DEV-027 — الحركات بعد `stopWorkDate` ومستقبل التاريخ
`util/SalaryCalculationEngine.kt:149-167`: أي حركة `timestamp > effectiveCutoffEndMs` تُستبعد من كل الأرقام لكنها تُعرض وتُزامَن. ولا تحقق من `timestamp <= now`، فحركة بسنة 2030 تُسجَّل وتختفي.

### DEV-028 — عرض المال مبتوراً وفيض `Int`
`ui/SalaryApp.kt:2740-2741, 2900, 3069-3070`:
```kotlin
String.format(Locale.US, "%,d", metrics.netBalance.toInt())
```
(أ) `1499.90` يُعرض `1,499` (بتر لا تقريب)؛ (ب) مبالغ > 2,147,483,647 تتشبع/تنقلب (شائع مع الدينار العراقي أو تجميع سنوات)؛ (ج) `PdfPrintHelper.kt:60-62` يستخدم التقريب ⇒ **الفاتورة تخالف الشاشة**.

### DEV-029 — تواريخ بأرقام هندية في العرض والملفات
21 موضعاً بـ`Locale("ar")` (`SalaryApp.kt:1600, 2559, 3494, 3749, 5520, 6058, 7291, 7962, 9156, 9159, 9165, 9709, 11814, 12203, 12658, 13286`، `SalaryViewModel.kt:656, 5201`، `AccountSyncDialog.kt:135`، `BackupRestoreDialogs.kt:60, 390`) ⇒ «٢٠٢٦/١٢/٣٠» في PDF وأسماء ملفات/تصدير. وفي نفس الوقت مفاتيح التواريخ في المنطق `Locale.ENGLISH` (`SalaryViewModel.kt:5298`) ⇒ اصطلاحان متعارضان.
**اتجاه:** عرض `Locale("ar", "YE")` مع `u-nu-latn` (أرقام لاتينية)، أو `NumberFormat` صريح؛ والملفات دائماً `Locale.US`.

### DEV-030 — تنبيه يومي واحد لكل العمال
`util/ReminderHelper.kt:96-100` — `PendingIntent.getBroadcast(context, 1001, …)` برمز ثابت ⇒ جدولة عامل تُلغي تنبيه الآخر. `BootReceiver.kt:27` يعيد الجدولة للنشط فقط.

### DEV-031 — حذف الصرف اليومي يُسجَّل في تفضيلات محلية فقط
`SalaryViewModel.kt:5025-5036` — `deleted_spending_dates_<worker>` في `SharedPreferences`، **غير مزامَنة وغير مشمولة بالنسخة** ⇒ بعد الاستعادة/على جهاز آخر **تعود الصرفية المحذوفة وتُخصم مرة أخرى**.

### DEV-032 — استحقاق العمل بالقطعة والغياب
`SalaryCalculationEngine.kt:264-267` — `workedDays` في وضع PIECE = عدد الأيام المختلفة للحركات؛ الشاشات تعرض «أيام العمل» بمعنى آخر. يحتاج توحيد التعريف.

### DEV-033 — التحقق من الجدول لا يطابق رسالته
`util/WorkScheduleModels.kt` — الرسالة «بين 0.5 و24» والشرط `hoursPerDay > 0.0` ⇒ يمكن إدخال 0.1 ساعة، والخصم = `hours/ساعات اليوم × الأجر اليومي` ⇒ خصومات ضخمة.

### DEV-034 — جدول أيام الإجازة المفتوحة
`util/LeaveUtils.kt` — `endDate = null` ⇒ إجازة مفتوحة. لا تحقق من `startDate <= endDate`، ولا من تقاطع الإجازات ⇒ إجازة واحدة خاطئة تُلغي الاستحقاق إلى الأبد (انظر DEV-012).

### DEV-035 — `toInt()`/`optDouble` على أرقام غير محدودة
`supabase`+`SyncClient.parseSafeDouble` يحمي من `NaN/Inf`، لكن مسارات JSON المحلية (`optDouble`) لا تتحقق ⇒ `NaN` قد يدخل `Double` ويُسمّم كل المجاميع (لأن `MoneyUtils` يتحقق في التقريب فقط). يحتاج تحققاً عند الإدخال.

### DEV-036 — ترتيب أولوية `updatedAt` عند تعارض `resolveDailyRateForDay`
`SalaryCalculationEngine.kt` — كسر التعادل بـ`updatedAt, id`؛ مع `id` المحلي (المتغير بين الأجهزة) تكون النتيجة غير حتمية عبر الأجهزة. والأفضل `clientUuid`.

### DEV-037 — مجموع المبالغ قبل التقريب
كل التجميع `sumOf` في `Double` ثم `roundMoney2` على الناتج فقط. مع آلاف الحركات تظهر فروق هللات، وتختلف عن مجموع الأعمدة المعروضة (كل عمود مقرَّب على حدة) ⇒ «المجموع لا يساوي مجموع الصفوف» في التقارير.

### DEV-038 — تقارير PDF ترث كل أخطاء المحرك
`util/PdfPrintHelper.kt` (2431 سطراً) يستهلك نفس `SalaryMetrics`، وأي إصلاح للـDEV-021…027 يجب أن يُختبر على PDF كنقطة تسليم رسمية (مستند يُقدَّم لطرف ثالث).

---

## 6) P1/P2 — الأمان والخصوصية

### DEV-040 — قواعد بيانات العمال **غير مستثناة** من النسخ السحابي، وغير مشفّرة `[قراءة]`

**الموضع:** `app/src/main/res/xml/backup_rules.xml` و`data_extraction_rules.xml` + `AndroidManifest.xml:36` (`allowBackup="true"`)
**المستثنى حالياً:** `core_sync_database`, `salary_friend_database` (+wal/shm/journal) وخمس تفضيلات.
**غير المستثنى:** كل قواعد `salary_db_<اسم العامل>` — أي **القواعد الفعلية لكل العمال**.

**الأثر:**
1. Google Auto Backup يرفع رواتب كل العمال (أسماء، صرفيات، سلف، غيابات) — SQLite **بلا تشفير** (لا SQLCipher في المشروع).
2. `device-transfer` ينقلها كذلك.
3. الاستعادة التلقائية على جهاز جديد تُنتج حالة مختلطة (قواعد قديمة + سحابة أحدث) ⇒ تكرارات/تعارضات.

**اتجاه الإصلاح:** استثناء `salary_db_*` (لا يمكن ذلك بأنماط glob في XML؛ الحل: نقل قواعد العمال إلى `no_backup/` أو إلى `databases` مع `exclude` لكل اسم، أو `allowBackup=false` + النسخ المخصّص الموجود أصلاً)، وتشفير القاعدة (SQLCipher) كخيار مستقل.

---

### DEV-041 — مفتاح تشفير احتياطي ثابت مكتوب داخل APK `[قراءة]`

`util/SecurePrefsHelper.kt:151-155`
```kotlin
private fun getJvmFallbackKey(): SecretKey =
    SecretKeySpec(MessageDigest.getInstance("SHA-256")
        .digest("SmartWorkerAccount::LocalSessionKeyV1".toByteArray()), "AES")
```
عند أي فشل في AndroidKeyStore تُشفَّر توكنات الجلسة (`access_token`/`refresh_token`) بهذا المفتاح.
**الأثر:** أي شخص يفكّ APK يشتق المفتاح ويفك التوكنات من ملف التفضيلات ⇒ **اختطاف الجلسة والحساب** وكل البيانات السحابية.
**اتجاه:** عند فشل Keystore: لا تحفظ التوكن (اطلب إعادة تسجيل الدخول)، ولا تستخدم مفتاحاً مشتقاً من ثابت.

---

### DEV-042 — فشل فك التشفير = تسجيل خروج صامت `[قراءة]`

`SecurePrefsHelper.decryptSecret` يعيد `""` عند أي استثناء (`62-66`)، ثم `SupabaseClient.getSavedSession` يعامله كـ«لا جلسة».
**الأثر:** المستخدم يُطرد بلا سبب واضح؛ ومع `allowBackup` قد تصل تفضيلات جهاز آخر ⇒ جلسة تالفة يصعب تشخيصها. يجب التمييز بين «لا جلسة» و«جلسة تالفة» في الواجهة.

---

### DEV-043 — رمز PIN من 4 أرقام بـPBKDF2 12,000 فقط، وبيانات غير مشفّرة `[قراءة]`

`SecurePrefsHelper.kt:27` (`PBKDF2_ITERATIONS = 12_000`) + `SalaryApp.kt:5456-5459` (4 أرقام).
**الأثر:** فضاء 10,000 احتمال × 12,000 تكرار = استرجاع الرمز في ثوانٍ على جهاز عادي بعد الحصول على الهاش (نسخة/روت/ADB). والـPIN يحمي الشاشة فقط؛ الملفات مفتوحة.
**ملاحظة:** التصميم (salt + `MessageDigest.isEqual`) سليم؛ المشكلة في القوة الإجمالية والتهديد النموذجي (جهاز مادي).

---

### DEV-044 — `FileProvider` يشارك جذر التخزين `[قراءة]`

`app/src/main/res/xml/file_paths.xml`: `<external-path path="." />` + `<files-path path="." />` + `<cache-path path="." />`.
الـprovider `exported=false` و`grantUriPermissions=true` (جيد)، لكن أي URI ممنوح لتطبيق آخر يمنحه صلاحية القراءة من **كامل** النطاق خلال مدة المنح، لا الملف المطلوب فقط (حسب سلوك المنح). الملفات المولّدة تحتوي رواتب كاملة.
**اتجاه:** تضييق المسارات إلى `SmartWorker/` فقط.

---

### DEV-045 — `BOOT_COMPLETED` مُصدَّر ينفّذ عملاً خلفياً `[قراءة]`

`AndroidManifest.xml:69-73` — مطلوب نظامياً، لكن تأكد أن `BootReceiver` لا يفتح قواعد/يزامن بشكل ثقيل، وأنه محصّن ضد البث الصريح المتكرر من تطبيقات أخرى.

---

### DEV-046 — مفتاح Gemini مضمَّن في APK `[قراءة]`

`util/GeminiVoiceParser.kt:90` — `@Query("key") apiKey: String = BuildConfig.GEMINI_API_KEY`، والمفتاح يُبنى في `app/build.gradle.kts` ضمن `BuildConfig`.
**الأثر:** استخراج المفتاح واستهلاك الحصة/الفاتورة. وإن كان الصوت يُرسل إلى Google فذلك يعني إرسال **ملاحظات مالية منطوقة** إلى طرف ثالث — يجب توثيقه في سياسة الخصوصية وإتاحة تعطيله.
**اتجاه:** وسيط (Edge Function) يخفي المفتاح + حدود استخدام لكل مستخدم.

---

### DEV-047 — تحديث التطبيق بلا تحقق من التوقيع، ورابط احتياطي لحساب آخر `[قراءة]`

`viewmodel/SalaryViewModel.kt:5429-5475`
```kotlin
val urlsToTry = listOf("https://raw.githubusercontent.com/Husamalhattami/smart-worker-account/main/update.json", …)
val updateUrl = json.optString("updateUrl", json.optString("download_url", "https://github.com/husamalhattami100"))
```
**الأثر:** أي تغيير في المستودع/الحساب يغيّر رابط التنزيل؛ لا تحقق من **توقيع APK** ولا **SHA-256** ولا **نطاق مسموح** ⇒ تنفيذ كود عن بعد على كل المستخدمين. والرابط الاحتياطي يشير إلى **حساب مختلف** تماماً.
**إضافة:** `update.json` يشير إلى `https://workerapp-4szhbwnr.manus.space` (مضيف طرف ثالث مؤقت) — عند انتهائه يفشل التحديث بلا رسالة مفيدة.
**اتجاه:** تحقق من التوقيع (نفس `signingConfig`)، وتثبيت النطاق/الرابط، ورفع الملف على GitHub Releases مع بصمة SHA-256 داخل `update.json`.

---

### DEV-048 — لوحة إدارة كاملة داخل APK العام `[قراءة]`

`ui/AdminDashboardDialog.kt` (1936) + 10 دوال `admin_*`. الحماية على الخادم عبر `require_admin_uid` (سليم)، لكن أي خطأ في سياسة إدارية يصبح قابلاً للاستغلال من تطبيق الجميع. يُفضّل تطبيق إداري منفصل أو ويب.

---

### DEV-049 — قراءة عامة (anon) لجدولي التسعير/التجربة `[آلي]`

`supabase/schema_phase2_subscriptions.sql`: `trial_config_read_all … TO authenticated, anon USING (true)` و`GRANT SELECT ON trial_config/subscription_plans TO anon`.
**الأثر:** كشف خطط الأسعار وحدود التجربة لأي زائر — ليس اختراقاً لكنه يكشف استراتيجية التسعير. قرار تجاري لا ثغرة.

---

### DEV-050 — بناء Debug بمفتاح مؤقت في CI `[قراءة]`

`app/build.gradle.kts:60-65` يشير إلى `rootDir/debug.keystore` (غير موجود في المستودع)، و`.github/workflows/build-debug-apk.yml:82-93` يولّد مفتاحاً مؤقتاً عند غياب السرّ.
**الأثر:** APK بـ**بصمة توقيع مختلفة** ⇒ فشل الترقية فوق نسخة مثبتة («لم يتم تثبيت التطبيق»). الـworkflow يحذّر من النشر في هذه الحالة (جيد) لكن الملف قد يتسرّب يدوياً.

---

## 7) قاعدة البيانات وSQL

### DEV-060 — جدول `message_templates` مُستخدَم ومُنح بلا `CREATE TABLE` في المستودع (انحراف مخطط) `[آلي]`

**الدليل:** `supabase/migrations/20261229_message_templates_central_access.sql` يُفعّل RLS ويمنح SELECT وينشئ سياسة — لكن **لا يوجد `CREATE TABLE public.message_templates` في أي ملف** (25 جدولاً آخر كلها منشأة). ويعتمد عليه `supabase/functions/smart-sms-gateway/index.ts` كمصدر وحيد لقوالب الرسائل.
**الأثر:** لا يمكن إعادة بناء قاعدة من الصفر من هذا المستودع؛ بيئة جديدة ستفشل في الـEdge Function. كما لا يمكن مراجعة أعمدة/fهارس الجدول.
**اتجاه:** إضافة ملف هجرة يحتوي `CREATE TABLE IF NOT EXISTS` كامل + تعليقات الأعمدة (وإن كان منشأً خارجياً، وثّق ذلك).

### DEV-061 — `trial_install_registry`: RLS بلا سياسات — **مقصود، ليس خطأ** `[آلي]`

`ALTER TABLE … ENABLE ROW LEVEL SECURITY` + `REVOKE ALL … FROM PUBLIC, anon, authenticated` + صفر سياسات ⇒ لا وصول مباشر، فقط عبر RPC. **لا تُبلِّغ عنه كخلل.** ذُكر هنا لمنع الالتباس مع DEV-060.

### DEV-062 — `process_sync_batch` يقبل `ACCOUNT_CLOSURE` رغم أن العميل لا يرسلها (مسار مزدوج) — انظر DEV-008.

### DEV-063 — بوابة التحقق من الهاتف تُؤجّل الأحداث بلا سقف ولا تقادم `[قراءة]`

`supabase/migrations/20261230_mandatory_yemen_phone_verification.sql` (داخل `process_sync_batch`): كل حدث غير `HEARTBEAT` (وغير `PROFILE`) يُؤجَّل إذا `phone_verified = false`، وكذلك إذا `can_write = false`.
**الأثر:** مستخدم غير متحقق يعمل محلياً شهوراً، وكل شيء يتراكم ⇒ **أول مزامنة ضخمة** قد تنتهي بمهلة/رفض، وخطر فقدان كل ذلك عند حذف التطبيق. لا سياسة تقادم ولا تنبيه في الواجهة.

### DEV-064 — تفسير تواريخ الخادم كأنها UTC دائماً `[قراءة]`

`sync/SupabaseClient.kt:2164-2178` — عند غياب المنطقة الزمنية تُضاف `+0000`. أي عمود `timestamp` محلي (+03:00) يُقرأ بفرق 3 ساعات ⇒ ترتيب LWW خاطئ: صف «أقدم» يطغى أو «أحدث» يُهمَل.

### DEV-065 — اسم قاعدة البيانات يُشتق من اسم العامل بلا تعقيم `[قراءة]`

`data/AppDatabase.kt:406-408`
```kotlin
"salary_db_${userName.trim().lowercase().replace("\\s+".toRegex(), "_")}"
```
يُستبدل الفراغ فقط. اسم يحتوي `/` أو `..` ينتج مساراً خارج مجلد القواعد أو يفشل. وتوحيد الأسماء (أ/إ/آ، ة/ه، Ali/ali) يجعل **عاملين يتشاركان قاعدة واحدة = خلط رواتب**.
**اتجاه:** `workerId` ثابت (UUID) كاسم للقاعدة + عرض الاسم للتواصل فقط.

### DEV-066 — الهجرات سليمة كتصميم لكن تحتاج تحققاً `[قراءة]`

`@Database(version = 21)` + `ALL_MIGRATIONS` يشمل 1→8/2→8/3→8 و20→21، **بلا** `fallbackToDestructiveMigration` — ممتاز. المتبقي: التحقق من **استمرارية** السلسلة 8→9→…→21 عبر الاختبارات (توجد `DatabaseMigrationAuditTest.kt`، لم تُنفَّذ هنا).

### DEV-067 — نسخ WAL أثناء الهجرة القديمة غير ذرّي `[قراءة]`

`AppDatabase.getDatabaseForUser` ينسخ القاعدة ثم `-wal` ثم `-shm` كلٌّ على حدة (`copyFileAtomic` لكل ملف). إذا كانت القديمة مفتوحة أو تغيّر WAL بين النسختين، النتيجة قاعدة غير متسقة تمر من `integrity_check` و`salary_settings` لكنها ناقصة صفوفاً.

---

## 8) جودة الكود، كود ميت، وتكرار

### DEV-070 — دوال معرّفة بلا أي مُستدعٍ في `main` `[آلي]`

| الدالة | الموقع | الأثر |
|---|---|---|
| `markTransactionsSynced` | `data/Dao.kt:44-45` | يسبب DEV-002 مباشرة |
| `buildFullBackupZipInternal` | `backup/BackupManager.kt:637-799` | مسار ZIP **ميت بالكامل**؛ يحتوي أيضاً شرطاً ميتاً: `if (defaultDb.exists()) listOf(null) else listOf(null)` (السطور 657-659) |
| `restoreBackupJson` | `viewmodel/SalaryViewModel.kt:5642-…` | نمط حذف-ثم-إدخال خطر (DEV-009) قابل للتفعيل بضغطة |

**اتجاه:** إمّا حذفها أو تغطيتها باختبار يجعل إعادة تفعيلها مستحيلة الخطأ.

### DEV-071 — 98 `catch` صامت `[آلي]`

أعلى الملفات: `SupabaseClient` 19 (`914, 1165, 1184, 1322, 1963, 2022, 2125, 2179, 2336, 2345, 2446, 2452, 2507, 2566, 2614, 2628, 3963, 3998, 4053`)، `BackupManager` 11 (`412, 426, 833, 1064, 1309, 1984, 2165, 2239, 2502, 2840, 3128`)، `SyncManager` 11 (`182, 368, 736, 2775, 2817, 2926, 4635, 4726, 4838, 4903, 4988`)، `AppDatabase` 9 (`85, 101, 418, 492, 542, 573, 613, 626, 661`).
**الأثر:** هذه هي **السبب الجذري** لشعور المستخدم بأن «النسخ يعمل» بينما هو لا يعمل. كل `catch` يجب أن يترك أثراً: `Log` + رمز خطأ (`AppErrorFormatter` موجود!) + حالة في الواجهة.

### DEV-072 — 20 `!!` `[آلي]`

`SyncManager.kt:5118`، `OnboardingAndEnterpriseUi.kt:1069`، `SalaryApp.kt:1912, 8023, 8049, 13363`، `SubscriptionAndAuthDialogs.kt:2073`، `EmployeeRegistryManager.kt:184`، `SalaryCalculationEngine.kt:516, 521, 680, 681`، `SalaryViewModel.kt:534, 2807, 2808, 2842, 2843, 4366`.
**ملاحظة:** `SalaryCalculationEngine.kt:516/521` محميتان بشرط `usePriorSettlementBaseline`؛ راجعهما بعد أي تعديل على الشرط. أما `SalaryViewModel:2807-2843` (نتيجة النسخ) فقابلة للانهيار عند مسار خطأ ناقص ⇒ **انهيار أثناء عملية نسخ**.

### DEV-073 — تكرار وظيفي في مسارات الاستعادة `[قراءة]`

أربع صيغ استعادة (`.json.gz` V2، `.zip` V1، `.db`، `.json` قديم) + **مسارَي استيراد** (آمن في `BackupManager`، وخطر في `SalaryViewModel`) + نسختا دمج (سحابي `SyncManager`, محلي `Codec`) بقواعد LWW مختلفة قليلاً.
**الأثر:** كل إصلاح يجب أن يُطبَّق 4 مرات؛ والتباعد بينها سبب مباشر لأكثر من بند في هذا التقرير.

### DEV-074 — `operationsCount` بمعانٍ مختلفة `[قراءة]`

`GzipJsonWorkerPayload.activeOperationsCount` يعدّ غير المحذوف من 5 جداول (بدون `accountClosures`)، بينما مسار ZIP يعدّ 4 جداول من `preview`، بينما `BackupWorkerEntry` لا يحمل عدّ الصرف/الإقفالات. ⇒ رقم «العمليات» في واجهة النسخ لا يعني شيئاً ثابتاً.

---

## 9) تصحيحات على تقرير سابق (شفافية)

| ما ورد سابقاً | التصحيح بعد تدقيق أعمق |
|---|---|
| «استعادة نسخة تطغى على `securityPin`/`biometricEnabled` في الإعدادات» | **غير دقيق:** الـPIN الفعلي في `app_security_prefs` (خارج النسخة). `SalarySettings.securityPin` مسار قديم بديل فقط. البند الصحيح هو **DEV-011** (القفل يختفي بعد الاستعادة). |
| «21 `SimpleDateFormat` بلا `Locale`» | **خطأ عدّ:** كل الـ21 تستخدم `Locale("ar")`. المشكلة الحقيقية أرقام هندية + تعارض مع `Locale.ENGLISH` (DEV-029). |
| «جدول بـRLS بلا سياسات = ثغرة» | **غير صحيح** لـ`trial_install_registry`: REVOKE صريح + وصول عبر RPC فقط = تصميم صحيح (DEV-061). |
| «`!!` في `SalaryApp.kt:1718`» | **إيجابية كاذبة** (داخل نص عربي). العدد الفعلي 19. |

---

## 10) ما لم يُتحقق منه (يحتاج تشغيلاً)

| # | البند | كيف يتحقق المطور |
|---|---|---|
| 1 | وجود `close_worker_period` على الخادم الحقيقي وأسماؤها/وسائطها | `select p.proname, pg_get_function_arguments(p.oid) from pg_proc p join pg_namespace n on n.oid=p.pronamespace where n.nspname='public' and p.proname like 'close%';` |
| 2 | اسم جدول الإقفال الفعلي (`period_closures` أم `account_closures`) | `select table_name from information_schema.tables where table_schema='public' and table_name like '%closure%';` |
| 3 | سلوك RLS فعلياً بين حسابين | تسجيل دخول بحسابين واستدعاء `worker_transactions?select=*` من كلٍّ |
| 4 | نجاح/فشل بناء التطبيق والاختبارات الـ293 | `./gradlew :app:testDebugUnitTest --stacktrace` على جهاز فيه JDK 17 + SDK 35 |
| 5 | هل يُستخدم المفتاح الاحتياطي الثابت فعلاً على أجهزة المستخدمين | تتبّع `Log.w("SecurePrefsHelper", …)` في Crashlytics/التحليلات |
| 6 | هل تُرفع `salary_db_*` فعلاً إلى Google Drive | جهاز حقيقي + `adb shell bmgr backupnow <pkg>` ثم فحص السجل |
| 7 | سلوك الاستئناف بعد انقطاع أثناء الإقفال (تكرار التطبيق) | محاكاة: قطع الشبكة بعد إرسال RPC وقبل الردّ |
| 8 | هل `AdMobManager` يعرض إطاراً وهمياً في الإنتاج | قراءة `util/AdMobManager.kt:252, 296` + فحص UI على جهاز |
| 9 | حدود الخطة عند إضافة عامل ثانٍ: رفض محلي أم رفض سحابي؟ | تجربة حساب TRIAL وإضافة عاملين |

---

## 11) خطة عمل مقترحة (بالترتيب)

### الأسبوع 1 — P0 (لا إصدار قبلها)
1. **DEV-001**: حسم اسم/توقيع دالة الإقفال + اختبار تكامل حقيقي (RPC من جهاز).
2. **DEV-002**: استدعاء `markTransactionsSynced` (ومثيلاتها) بعد كل ACK + اختبار: صف مُزامَن ⇒ `syncState='SYNCED'`.
3. **DEV-004**: تحويل مفتاح الدمج إلى `clientUuid` فقط + اختبار: حركتان بنفس الثانية/المبلغ ⇒ **تبقيان**.
4. **DEV-007**: إضافة `locked_closure_uuid` إلى `txPayload` + اختبار إقفال كامل من الطرفين.
5. **DEV-003**: قرار منتجي: هل نُضيف `reopen_account_period` مُدقَّق؟ (بدونه أي خطأ إقفال = فقدان حساب).
6. **DEV-040**: استثناء `salary_db_*` من النسخ السحابي/النقل (أو `allowBackup=false`).

### الأسبوع 2 — P0/P1 (سلامة الأرقام)
7. **DEV-021/022/023/024/026**: إعادة كتابة نواة حساب الأيام كوحدة نقية (`SalaryEngine`) مع اختبارات ذهبية: 31/30/28 يوماً، DST، جدول 5 أيام، تغيير راتب في منتصف الشهر.
8. **DEV-019**: قرار: منع تعديل العملة بعد أول حركة، أو إضافة `currency` لكل حركة + أرصدة منفصلة.
9. **DEV-013/014**: سقف حجم ملف + سقف ناتج فك الضغط + عدد مدخلات.
10. **DEV-015**: رفض النسخة الناقصة (`startWorkDate` إلزامي) بدل اختلاق قيم.

### الأسبوع 3 — P1 (سلوك/واجهة)
11. **DEV-028/029**: تنسيق مركزي واحد للأرقام (تقريب لا بتر، `Long` لا `Int`) وتوحيد التواريخ لاتينياً في الملفات.
12. **DEV-030/031**: تنبيه لكل عامل (requestCode مشتق من الاسم) + نقل `deleted_spending_dates` إلى قاعدة البيانات مع مزامنة.
13. **DEV-071**: سياسة: كل `catch` يُسجّل + يُعيد رمزاً. ابدأ بالملفات الخمسة الأعلى.

### الأسبوع 4 — P2 (دين تقني)
14. حذف/تعطيل الكود الميت (DEV-070)، وتوحيد مسارات الاستعادة الأربعة في مسار واحد (DEV-073).
15. **DEV-060**: `CREATE TABLE message_templates` في هجرة.
16. تحويل `dailyRate` المحسوب إلى مشتق لا مخزَّن، والتقريب النقدي إلى `Long` (هللات) بدل `Double`.

### اختبارات مطلوبة (لمنع الانحدار)
```
• BackupRoundTripPropertyTest: 1000 حركة عشوائية، منها 50 بنفس الثانية/المبلغ ⇒ تُستعاد كلها بنفس clientUuid والمبالغ.
• DayCountingGoldenTest: تواريخ ثابتة + timezone محدد + DST + 28/29/30/31 يوماً.
• ClosureBarrierTest: فشل RPC الإقفال ⇒ لا يُعلَن نجاح، ولا تتقدّم الأحداث.
• SyncStateTest: بعد ACK ⇒ كل الصفوف SYNCED، وbackfill لا يعيد إدراجها.
• LwwTieBreakTest: نفس updatedAt على جهازين ⇒ نتيجة حتمية بـclientUuid.
```

---

## 12) جدول مرجعي سريع (كل البنود)

| المعرف | الشدة | المجال | السطر المرجعي |
|---|---|---|---|
| DEV-001 | P0 | مزامنة/إقفال | `SupabaseClient.kt:2813` / `phase8…sql:215` |
| DEV-002 | P0 | مزامنة | `Dao.kt:44` + `SyncDao.kt:60` |
| DEV-003 | P0 | إقفال | غياب كامل |
| DEV-004 | P0 | نسخ | `CompressedJsonBackupCodec.kt` |
| DEV-005 | P0 | مزامنة | `SyncManager.kt:3888-3890` |
| DEV-006 | P0 | مزامنة | `SyncManager.kt:835-837` |
| DEV-007 | P0 | مزامنة | `SyncManager.kt:5443-5459` |
| DEV-008 | P0 | SQL | `20261230…sql:1100-1787` |
| DEV-009 | P0(كامن) | استيراد | `SalaryViewModel.kt:5706` |
| DEV-010 | P0(كامن) | أمان | `SalaryViewModel.kt:5670,5700` |
| DEV-011 | P0 | أمان | `BackupManager.kt:502-508` |
| DEV-012 | P0 | نسخ | `CompressedJsonBackupCodec.kt:470` |
| DEV-013 | P0 | نسخ/DoS | `CompressedJsonBackupCodec.kt:95-105` |
| DEV-014 | P1 | نسخ/DoS | `BackupManager.kt:925-930` |
| DEV-015 | P0 | نسخ | `decodeFromJson` |
| DEV-016 | P1 | نسخ | `BackupManager.kt:608-613` |
| DEV-017 | P1 | نسخ | `BackupManager.kt:1324+` |
| DEV-018 | P1 | بيانات | `Dao.kt` / `SalaryViewModel:5145` |
| DEV-019 | P0 | حسابات | `Entities.kt:46-62` |
| DEV-020 | P0 | حسابات/إقفال | `SalaryCalculationEngine.kt:568,718` |
| DEV-021…027 | P1 | حسابات | `SalaryCalculationEngine.kt` |
| DEV-028…029 | P1 | واجهة | `SalaryApp.kt:2740+` |
| DEV-030…038 | P1 | سلوك/تقارير | متفرق |
| DEV-040…050 | P1/P2 | أمان | متفرق |
| DEV-060…067 | P1/P2 | SQL | متفرق |
| DEV-070…074 | P2 | جودة | متفرق |

**عدد البنود الفعلية: 60 بنداً** (P0: **15**، P1: **38**، P2: **5–7**) + بندان توضيحيان ليسا خللاً (DEV-061، DEV-062) + 4 تصحيحات شفافية في §9.

> ملاحظة على العدّ: `DEV-021…038` = 18 بنداً حسابياً/سلوكياً، `DEV-040…050` = 11 بنداً أمنياً، `DEV-060…067` = 8 بنود SQL (منها بندان توضيحيان)، `DEV-070…074` = 5 بنود جودة.

---

## 13) ملاحظة ختامية

- لم يُعدَّل أي سطر في `app/` أو `supabase/`. هذا التقرير و`COMPREHENSIVE_AUDIT_AR_2026-12-30.md` ملفان توثيقيان فقط.
- كل بند يحمل موضعاً محدداً؛ البنود غير المثبتة تشغيلياً مجمّعة في §10.
- إن أردت، الخطوة التالية المنطقية هي تحويل البنود إلى **GitHub Issues** (issue لكل P0) بوسوم `severity:P0` و`area:sync|backup|calc|security` — يمكن إنشاؤها من هذا الجدول مباشرة.
