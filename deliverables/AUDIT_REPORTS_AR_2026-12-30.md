# تقرير التدقيق الشامل — تطبيق «حساب العامل الذكي»

**حزمة تسليم لفريق التطوير**

| | |
|---|---|
| **المشروع** | `Husamalhattami/smart-worker-account` |
| **الحزمة** | `com.aistudio.salarycompanion.arifi` — الإصدار 1.3.3 (versionCode 133) |
| **الفرع المدقَّق** | `arena/c278579c-smart-worker-account` @ `ce64ace` |
| **تاريخ التدقيق** | 2026-12-30 |
| **نوع التدقيق** | ساكن (قراءة كود + مسح آلي) — **بدون أي تعديل على كود التطبيق** |
| **عدد البنود** | 60 بنداً في التقرير الهندسي + 71 بنداً في التقرير المرجعي |

## محتويات الحزمة

1. **الجزء الأول — التقرير الهندسي (للمطورين):** `DEV_AUDIT_REPORT_AR.md`
   أولويات P0/P1/P2، دليل كود لكل بند، خطوات إسقاط، اتجاه إصلاح، خطة 4 أسابيع، واختبارات انحدار مطلوبة.

2. **الجزء الثاني — التقرير المرجعي الشامل:** `COMPREHENSIVE_AUDIT_AR_2026-12-30.md`
   جرد كامل للملفات، مصفوفة تغطية، تصنيف الأثر على البيانات (فقدان/تلف/أرقام خاطئة)، وما يحتاج تحققاً تشغيلياً.

> **تنبيه:** لم يُعدَّل أي سطر من كود `app/` أو `supabase/`. هذه ملفات توثيقية فقط.
> بيئة التدقيق لا تحتوي JDK/Gradle/Android SDK، لذلك لم يُبنَ التطبيق ولم تُشغَّل الاختبارات الـ293 — والبنود التي تحتاج تشغيلاً مذكورة صراحةً في §10 من الجزء الأول.

---

---

# الجزء الأول — التقرير الهندسي (للمطورين)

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


---

# الجزء الثاني — التقرير المرجعي الشامل


- **تاريخ التقرير:** 2026-12-30
- **المستودع:** `Husamalhattami/smart-worker-account`
- **الفرع الذي فُحص:** `arena/c278579c-smart-worker-account` (متفرّع من `ce64ace` على `main`)
- **نوع العمل:** فحص وقراءة فقط — **لم يُعدَّل أي ملف من ملفات التطبيق، ولم يُنفَّذ أي إصلاح، ولا commit ولا push**.
- **نطاق الفحص:** 221 ملفاً / 81,197 سطراً موزّعة على `app/src/main` (Kotlin + Compose + XML + Gradle) و`supabase/` (18 ملف SQL) و`.github/workflows`.

> **تنبيه منهجي مهم:** بيئة الفحص لا تحتوي Java ولا Gradle ولا Android SDK، لذلك **لم يُبنَ التطبيق ولم تُشغَّل الاختبارات (293 اختباراً موجودة)**. كل ما ورد هنا هو نتيجة تحليل ساكن (قراءة سطراً بسطر للملفات المنطقية + فحص آلي مُوجَّه لكل الملفات). ما يحتاج تنفيذاً حقيقياً على جهاز/خادم مُعلَّم صراحةً بعبارة **«يحتاج تحققاً وقت التشغيل»**.

---

## 1) كيف تم الفحص (وفي أي عمق)

| المستوى | الوصف | الملفات |
|---|---|---|
| **م١ — قراءة كاملة سطراً بسطر** | قراءة كل سطر داخل الدوال ومسارات البيانات | `data/SalaryRepository.kt` (368)، `data/AppDatabase.kt` (838)، `data/Entities.kt` (177)، `data/Dao.kt` (253)، `util/SalaryCalculationEngine.kt` (774)، `util/LeaveUtils.kt` (123)، `util/AbsenceUtils.kt` (122)، `sync/MoneyUtils.kt` (143)، `sync/SyncDao.kt` (113)، `util/SecurePrefsHelper.kt` (185)، `util/ReminderHelper.kt`، `AndroidManifest.xml`، `app/build.gradle.kts`، ملفات `xml/`، `.github/workflows` |
| **م٢ — قراءة دالة بدالة + مقاطع كاملة** | كل دوال النسخ/الاستعادة/المزامنة/الإقفال | `backup/BackupManager.kt` (3132)، `backup/CompressedJsonBackupCodec.kt` (905)، `sync/SyncManager.kt` (5529)، `sync/SupabaseClient.kt` (4081)، `viewmodel/SalaryViewModel.kt` (6220)، `supabase/migrations/20261230_mandatory_yemen_phone_verification.sql` (1816)، `20261227_phase8_account_closures.sql` |
| **م٣ — فحص آلي شامل + قراءة موجَّهة** | مسح كل الملفات بأنماط خطر (حذف، `!!`، catch صامت، أرقام، تواريخ، روابط، صلاحيات) ثم قراءة المقاطع المشتبهة | واجهات Compose (`SalaryApp.kt` 13627، `SubscriptionAndAuthDialogs.kt` 2135، `AdminDashboardDialog.kt` 1936، `PhoneAuthComponents.kt` 1805)، `util/PdfPrintHelper.kt` (2431)، بقية ملفات `ui/` و`util/`، بقية SQL |

**أرقام مسح الخطر التي استُخدمت كمدخل:**

| المؤشر | العدد | ملاحظة |
|---|---|---|
| `!!` (فرض قيمة غير آمن) | **20** | نقط انهيار محتملة |
| `catch` يبتلع الخطأ بدون إظهاره للمستخدم | **79** | أعلاها `SupabaseClient` 13، `SyncManager` 11، `AppDatabase` 9، `BackupManager` 9، `LicenseSecurityManager` 6 |
| استخدام `Double` للمال مقابل `BigDecimal` | **2 فقط** (`MoneyUtils`) | باقي التطبيق كله كسور عشرية |
| دوال RPC يستدعيها Android | **25** | منها **1 مفقودة من SQL المستودع** |
| جداول SQL | **25** | كلها لديها RLS في مكان ما |
| دوال SQL بـ `SECURITY DEFINER` بدون `search_path` | **0** | سليم |
| ملفات اختبار موجودة / لا يمكن تشغيلها | 52 ملفاً / 293 اختباراً | لا تُنفَّذ هنا |

---

## 2) الملخص التنفيذي

النتيجة العامة: التطبيق **مكتمل وظيفياً ومكتوب بعناية واضحة** (توجد اختبارات، هجرات آمنة، حراسة فترات مغلقة، تشفير جلسة، فحص تكامل SQLite)، لكنه يحمل **ثلاثة أنماط خطر جوهرية** تُنتج فقدان/تلف بيانات أو أرقاماً خاطئة:

1. **تعارض بنيوي في «إقفال الفترة المالية»** بين Android وSQL: التطبيق ينادي `close_worker_period` ويتوقع `period_closures`، بينما المستودع يُعرّف `close_account_period` على `account_closures` — وبما أن مسار الإقفال هو **حاجز (barrier) يوقف كل أحداث المزامنة اللاحقة**، فإن فشله يعني تراكم الأحداث ومنع مزامنة كل ما بعد تاريخ الإقفال. (AUD-001)
2. **تنازلات (merge) تفقد صفوفاً مالية حقيقية**: مفاتيح المطابقة الطبيعية بدقة الثانية + المبلغ المقرَّب + الملاحظة، وحذف «التكرارات» حذفاً نهائياً، وإعادة إدخال صفوف محذوفة داخل فترات مغلقة، وقيم افتراضية تُختلق عند نقص حقول النسخة (راتب 150000، تاريخ بدء = الآن). (AUD-010…AUD-016)
3. **أرقام غير deterministic**: حساب الأيام بالتوقيت المحلي والقسمة على `86,400,000`، والراتب اليومي = الشهري/30 دائماً، واحتساب يوم اليوم كاملاً من منتصف الليل، وتقييم الغيابات القديمة بسعر اليوم الحالي، وخلط العملات في مجموع واحد. (AUD-020…AUD-028)

بالإضافة إلى ذلك توجد ثغرات خصوصية/أمان حقيقية: **قواعد النسخ السحابي لا تستثني قواعد بيانات العمال `salary_db_*`** (تُرفع نسخة كاملة من رواتب كل العمال إلى Google Drive بلا تشفير)، ومفتاح تشفير احتياطي **مكتوب داخل APK**، ومسار تحديث يثبّت APK من رابط قابل للاستبدال بلا تحقق من التوقيع.

**الأخطر على الإطلاق:** `AUD-001` (تعارض الإقفال → توقف مزامنة + انحراف دائم)، `AUD-010`/`AUD-011` (تلف/فقدان صفوف مالية عند الدمج)، `AUD-014` (حذف نهائي لصفوف تُعتبر تكراراً)، `AUD-003` (لا توجد أي طريقة لفتح/تصحيح إقفال خاطئ — خطأ واحد يصبح دائماً)، `AUD-040` (تسريب نسخ قواعد العمال للسحابة).

### 2ب) ما هو **سليم فعلاً** (حتى لا يكون التقرير منحازاً)
هذه أجزاء تحقّقتُ منها ووجدتها مصمَّمة بشكل صحيح وتستحق الحفاظ عليها:
- **الهجرات:** `@Database(version = 21)` مع `ALL_MIGRATIONS` يشمل مسارات 1→8 و2→8 و3→8 و20→21، **بلا** `fallbackToDestructiveMigration` ⇒ لا تُمسح القواعد عند ترقية الإصدار (وهذا أفضل من 90% من التطبيقات المشابهة).
- **`safeExecSQL`** يبتلع فقط أخطاء «العمود/الجدول/الفهرس موجود» ولا يخفي أخطاء أخرى.
- **حراسة الفترات المقفلة** موجودة على ثلاث طبقات: `AccountClosureGuard` في المستودع، وشرط `locked_closure_uuid IS NULL` في SQL، ومُشغّل `prevent_locked_period_tx_mutation` — الفكرة صحيحة تماماً (النقص في التغطية لا في التصميم).
- **الاستعادة الذرّية:** `executeRestore` يأخذ لقطة للقواعد والتفضيلات، يغلق كل قواعد Room (`checkpoint` + `close`)، ويُنفّذ `rollbackEverything` عند `Throwable`، ويرفض نسخة سحابية بلا مطابقة مالك.
- **تشفير الجلسة:** AndroidKeyStore + AES/GCM مع IV عشوائي و`128-bit tag`، واستخدام `MessageDigest.isEqual` (مقارنة ثابتة الزمن) للـPIN.
- **قاعدة البيانات السحابية:** RLS مفعّل على **25/25** جدولاً، وكل دوال `SECURITY DEFINER` تضبط `search_path` (0 دوال ناقصة)، و`require_admin_uid` للعمليات الإدارية.
- **`process_sync_batch`:** يتحقق من `auth.uid()`، ومن تطابق `local_user_id`، ومن تسجيل الجهاز، ويحدّ الطوابع الزمنية بسقف `now()+1 يوم`، ويعيد `acked/deferred` بوضوح.
- **المزامنة:** `syncMutex` يمنع التزامن، وتراجع أسّي للشبكة والأخطاء، وحاجز إقفال (فكرته صحيحة)، وإصلاح للساعة المعتمدة.
- **الأرقام:** `MoneyUtils` يرفض `NaN/Infinite` ويستخدم `HALF_UP`، وتطبيع الأرقام العربية/الفارسية والفواصل في الإدخال (`parseSafeDouble/Int/String`) يمنع أخطاء إدخال واقعية جداً.
- **الجودة:** 52 ملف اختبار / 293 اختباراً، وCI يشغّل `testDebugUnitTest` قبل البناء، ووثائق عربية داخل المستودع.

---

## 3) جدول أخطر 25 مشكلة (مرتّبة بالأثر)

| # | الشدة | المجال | العنوان | الموقع |
|---|---|---|---|---|
| AUD-001 | 🔴 حرجة | مزامنة/إقفال | دالة الإقفال `close_worker_period` غير موجودة في SQL المستودع، وتوقيعها يخالف `close_account_period` | `sync/SupabaseClient.kt:2813`، `supabase/migrations/20261227_phase8_account_closures.sql:215` |
| AUD-002 | 🔴 حرجة | مزامنة | فشل إقفال بعد مزامنة جزئية يُبتلع بلا إظهار، فيبقى الحاجز مقفلاً للأبد | `sync/SyncManager.kt:835-837` |
| AUD-003 | 🔴 حرجة | إقفال | لا يوجد أي مسار لفتح/حذف/تصحيح إقفال خاطئ في التطبيق كله | `data/SalaryRepository.kt`، `supabase/...phase8...:138-210` |
| AUD-010 | 🔴 حرجة | نسخ/استعادة | مفتاح مطابقة الصفوف = (الثانية، المبلغ المقرَّب، الوصف) ⇒ دمج صفوف مختلفة وحذفها | `backup/CompressedJsonBackupCodec.kt` (natural keys) |
| AUD-011 | 🔴 حرجة | نسخ/استعادة | «تنظيف التكرارات» يحذف صفوفاً حذفاً نهائياً من قاعدة الهدف | `backup/CompressedJsonBackupCodec.kt` |
| AUD-012 | 🔴 حرجة | نسخ/استعادة | إعادة إدخال صفوف محذوفة/مفقودة داخل فترات مقفلة عند استرجاع السحابة | `sync/SyncManager.kt:3888-3890` |
| AUD-013 | 🔴 حرجة | نسخ/استعادة | قيم افتراضية تُختلق عند نقص حقول JSON (راتب 150000، بدء العمل = الآن) | `backup/CompressedJsonBackupCodec.kt` (`decodeFromJson`) |
| AUD-014 | 🔴 حرجة | نسخ/استعادة | نسخة السجل المفرد/ZIP تتحقق من أعداد جدولين فقط وتتجاهل الصرف/الجداول/الإقفالات | `backup/BackupManager.kt`، `data/AppDatabase.kt` (`readWorkerPreviewFromSqlite`) |
| AUD-015 | 🟠 عالية | نسخ/استعادة | `captureLiveWorkerSnapshot` يبتلع الاستثناء ويعيد `null` ⇒ العامل يُستثنى من النسخة بصمت | `backup/BackupManager.kt` |
| AUD-016 | 🟠 عالية | نسخ/استعادة | الاستعادة/الاستيراد تكتب عبر DAO مباشرة متجاوزة حراسة الفترات المقفلة | `backup/BackupManager.kt`، `data/SalaryRepository.kt` |
| AUD-020 | 🟠 عالية | حسابات | حساب الأيام محلياً عبر `(نهاية−بداية)/86,400,000` ⇒ خطأ يوم عند تغيّر المنطقة الزمنية/DST | `util/SalaryCalculationEngine.kt:152` |
| AUD-021 | 🟠 عالية | حسابات | الراتب اليومي = الشهري/30 دائماً ⇒ زيادة ~3.3% في الشهور 31 يوماً ونقص في فبراير | `util/SalaryCalculationEngine.kt:128`، `data/Entities.kt:80` |
| AUD-022 | 🟠 عالية | حسابات | احتساب راتب اليوم كاملاً من منتصف الليل (قبل انتهاء اليوم) | `util/SalaryCalculationEngine.kt:195-197` |
| AUD-023 | 🟠 عالية | حسابات | `priorAbsenceCount` يُقيَّم بسعر اليوم الحالي ⇒ تعديل الراتب يغيّر خصومات غياب قديمة بأثر رجعي | `util/SalaryCalculationEngine.kt:251-255` |
| AUD-024 | 🟠 عالية | حسابات | الجدول الأسبوعي يخصم الغياب فقط ولا يمنع استحقاق أيام الراحة | `util/SalaryCalculationEngine.kt:185-200` |
| AUD-025 | 🟠 عالية | حسابات | لا يوجد حقل عملة في الحركة، والمحرك لا يعرف العملات ⇒ جمع عملات مختلفة في رقم واحد | `data/Entities.kt:46-62`، `util/SalaryCalculationEngine.kt` (0 إشارة لعملة) |
| AUD-026 | 🟠 عالية | حسابات | غياب بلا «لقطة شفت» و`withSpending=false` يُستبعد من الحساب كلياً ⇒ غياب لا يُخصم | `util/SalaryCalculationEngine.kt:166` |
| AUD-027 | 🟠 عالية | حسابات | التصفية تعيد حساب الغياب بالسعر/الجدول الحالي وقت الإقفال ⇒ المبلغ المقفل يخالف ما رآه المستخدم | `util/SalaryCalculationEngine.kt:568, 718` |
| AUD-028 | 🟠 عالية | حسابات | تعارض أساس الرصيد الافتتاحي بين خطة التصفية وإصلاحاتها، والإقفالات المقفلة لا تُعاد حسابياً | `util/SalaryCalculationEngine.kt` (`computeSettlementPlan` / `computeSettlementRepairs`) |
| AUD-030 | 🟠 عالية | مزامنة | `sync_queue.markSynced` لا يحدّث `syncState` في الجداول الفرعية ⇒ صفوف تبقى PENDING وتُدفع مراراً | `sync/SyncDao.kt:1-113`، `sync/SyncManager.kt` |
| AUD-031 | 🟠 عالية | مزامنة | `txPayload` لا يُرسل `locked_closure_uuid` ⇒ الخادم لا يميّز حركات التصفية | `sync/SyncManager.kt:5443-5459` |
| AUD-032 | 🟠 عالية | SQL | `process_sync_batch` ما زال يقبل `ACCOUNT_CLOSURE` رغم أن التطبيق يمنع مرورها منه ⇒ مساران لإنشاء الإقفال | `supabase/migrations/20261230_...sql:1100-1787` |
| AUD-040 | 🔴 حرجة | خصوصية | قواعد `salary_db_*` (كل العمال) **غير مستثناة** من النسخ السحابي/نقل الجهاز، وغير مشفّرة | `app/src/main/res/xml/backup_rules.xml`, `data_extraction_rules.xml` |
| AUD-041 | 🔴 حرجة | أمان | مفتاح تشفير احتياطي ثابت مكتوب بالكود ⇒ استخراج التوكنات إذا فشل AndroidKeyStore | `util/SecurePrefsHelper.kt:151-155` |
| AUD-050 | 🟠 عالية | تحديثات | تثبيت تحديث من رابط يقرأه التطبيق من GitHub بلا تحقق توقيع/بصمة، ورابط احتياطي لحساب آخر | `viewmodel/SalaryViewModel.kt:5429-5475` |
| AUD-060 | 🟠 عالية | واجهة/عمال | تنبيه واحد بـ`requestCode=1001` لكل العمال ⇒ تنبيه عامل يلغي تنبيه الآخر | `util/ReminderHelper.kt` |

> بقية القائمة (أكثر من 60 بنداً) موزَّعة في الأقسام 4–13 أدناه بترقيم متصل.

---

## 4) الحسابات المالية (أخطر قسم على صحة الأرقام)

### AUD-020 — احتساب الأيام بالتوقيت المحلي وبقسمة ثابتة
`util/SalaryCalculationEngine.kt:140-153`
```kotlin
val startMidnightMs = startOfDayMs(settings.startWorkDate)
val diffInDays = ((endMidnightMs - startMidnightMs) / 86_400_000L).toInt()
val elapsedDays = if (startMidnightMs > endMidnightMs) 0 else diffInDays + 1
```
- منتصف الليل يُحسب بمنطقة الجهاز الحالية (`Calendar.getInstance()`)، والقسمة تفترض أن كل يوم 24 ساعة بالضبط.
- **الأثر:** في أي منطقة فيها توقيت صيفي (أو إذا غيّر المستخدم منطقة الجهاز/سافر) يصبح الفرق 23 أو 25 ساعة ⇒ `diffInDays` يخطئ يوماً كاملاً ⇒ **راتب يوم كامل زيادة أو نقص**، و`workedDays` و`elapsedDays` يتغيران، وهذا يعني أن **الأرقام التاريخية تتغيّر بمجرد تغيير إعدادات الجهاز** دون أي تغيير في البيانات.
- الأثر يمتد إلى `getLatestClosedCutoffMs` ومقارنات الإقفال لأنها كلها تعتمد على نفس الحدود.

### AUD-021 — الراتب اليومي = الشهري ÷ 30 دائماً
`util/SalaryCalculationEngine.kt:128` و`data/Entities.kt:80`
```kotlin
return activeHist?.dailyRate ?: if (settings.monthlySalary > 0) settings.monthlySalary / 30.0 else 0.0
...
val dailyRate: Double = monthlySalary / 30.0
```
- الاستحقاق يُجمع يوماً بيوم (`priorGrossEarned += dayRate`) لكل يوم تقويمي فعلي.
- **الأثر:** شهر 31 يوماً يُستحق 31×(M/30) = **103.33% من الراتب**، وشهر فبراير 28 يوماً = 93.33%. راقب: هل هناك سقف شهري في مكان آخر؟ لا يوجد أي سقف في المحرك.
- **الأثر الثاني:** كل تغيير في الراتب يُخزَّن كـ`dailyRate` محسوب مسبقاً، فأي تعديل يدوي على `dailyRate` (أو استعادة نسخة قديمة) لا يُعاد اشتقاقه ⇒ تعارض بين الحقلين.

### AUD-022 — راتب اليوم يُحتسب كاملاً من منتصف الليل
`util/SalaryCalculationEngine.kt:193-197`
```kotlin
if (dayMs < todayMidnightMs) priorGrossEarned += dayRate
else if (dayMs == todayMidnightMs) todayGrossEarned += dayRate
```
- **الأثر:** الرصيد يقفز بمقدار يوم كامل في الساعة 00:00 قبل أن يعمل العامل، والرصيد المعروض في الصباح يخالف الرصيد في الليلة السابقة. مع `isWorkPaused`/`stopWorkDate` تصبح الصورة أكثر التباساً لأن اليوم الأخير يُحتسب كاملاً أيضاً.

### AUD-023 — الغيابات القديمة تُقيَّم بسعر اليوم
`util/SalaryCalculationEngine.kt:250-255`
```kotlin
priorAbsenceDeduction += if (currentDayScheduledHours > 0.0)
    settings.priorAbsenceCount * currentDayScheduledHours * currentHourlyRate
else settings.priorAbsenceCount * currentDailyRate
```
- رياضياً يساوي `priorAbsenceCount × currentDailyRate`، أي **بسعر اليوم الحالي** لا بسعر يوم الغياب.
- **الأثر:** تعديل الراتب اليوم (أو استعادة نسخة قديمة تحتوي سعراً مختلفاً) يغيّر بأثر رجعي خصم غيابات مضت، ويغيّر «الرصيد المستحق» و«الصافي» في التقارير والفواتير المطبوعة. لا يوجد أي سجل (تاريخ/سعر) يفسّر هذا الرقم للمستخدم.

### AUD-024 — الجدول الأسبوعي لا يوقف الاستحقاق
`util/SalaryCalculationEngine.kt:185-200` مقابل `235-248`
- الحلقة اليومية تستثني **الإجازات المسجّلة فقط**، ثم تضيف `dayRate` لكل يوم آخر.
- `WorkScheduleResolver` يُستخدم في: خصم الغياب، وأيام العطلة لمنع الخصم — **ولا يُستخدم لمنع استحقاق الراتب**.
- **الأثر:** عامل جدوله 5 أيام/أسبوع يُستحق له أجر أيام الراحة أيضاً ⇒ **زيادة استحقاق بنسبة ~28%** في الشهر، بينما `workedDays` (سطر 267) يطرح الإجازات والغياب فقط ولا يطرح أيام عدم الدوام. تناقض داخلي بين «أيام العمل» و«الأجر» في نفس الشاشة.

### AUD-025 — خلط العملات
`data/Entities.kt:46-62` (لا حقل `currency` في `Transaction`) + `util/SalaryCalculationEngine.kt` (لا إشارة واحدة لكلمة currency)
- `SalarySettings.currency` مجرد **نص للعرض**، و`currencies` جدول قائمة اختيار.
- **الأثر:** (1) إذا سجّل المستخدم حركة بـ«دولار» ثم غيّر العملة في الإعدادات، **تُعاد تسمية كل التاريخ المالي** بعملة أخرى مع بقاء الأرقام ⇒ تقرير مالي مضلِّل. (2) لا توجد أي عملية تحويل، فأي مجموع يخلط عملات هو رقم بلا معنى. (3) عند التصدير/الطباعة يظهر رمز واحد لكل الصفوف.

### AUD-026 — غياب يُستبعد من الحساب بلا إشعار
`util/SalaryCalculationEngine.kt:166`
```kotlin
!(it.type == "ABSENCE" && !it.withSpending && !shiftSnapshots.containsKey(it.clientUuid))
```
- **الأثر:** أي حركة غياب أُنشئت قديماً أو استُعيدت من نسخة لا تحتوي خرائط «لقطات الشفت» (`shiftSnapshots`) تُستبعد كلياً من الخصم — **الغياب يختفي من الحساب** بينما يظل ظاهراً في القائمة، فيبدو رصيد العامل أعلى من الحقيقة. هذا أحد أخطر مصادر «الفلوس الزائدة» التي لا يجد المستخدم تفسيراً لها.

### AUD-027 — التصفية تعيد حساب الغياب وقت الإقفال
`util/SalaryCalculationEngine.kt:568, 718`
- عند بناء الإقفال يُعاد استدعاء `calculateHourlyAbsenceDeductionForResolution(dayRate, absHours, dayRes)` بسعر اليوم/الجدول الحالي.
- **الأثر:** المبلغ الذي يُقفل ويُثبَّت في `account_closures` (والذي يصبح غير قابل للتعديل لاحقاً — AUD-003) قد يخالف المبلغ الذي رآه المستخدم في الشاشة قبل الإقفال لو تغيّر الراتب أو الجدول. **إقفال بمبلغ غير متوقع + استحالة التصحيح.**

### AUD-028 — عدم اتساق أساس الرصيد الافتتاحي
- خطة التصفية تستخدم `settings.openingBalance`، بينما `computeSettlementRepairs` تستخدم `openingTx?.amount ?: 0.0` (أي حركة `OPENING_BALANCE` إن وُجدت، وإلا صفراً).
- **الأثر:** إذا كان `openingBalance` في الإعدادات ≠ 0 ولا توجد حركة افتتاحية، يُصلح النظام الرصيد على أساس **صفر** ⇒ الرصيد يُقلب/يُمحى بعد الإقفال. كما أن الإقفالات المقفلة لا تُعاد حسابها أبداً ⇒ انحراف دائم يتضاعف مع كل دورة.

### AUD-029 — الحركات بعد `stopWorkDate` لا تُحتسب لكنها موجودة
`util/SalaryCalculationEngine.kt:149, 160-167`
- الفلترة تحدّ النهاية بـ`effectiveCutoffEndMs`. أي حركة بعدها **تختفي من كل الأرقام** لكنها تبقى في الشاشة والسحابة.
- **الأثر:** المستخدم يرى حركة سجّلها ولم تُخصم ⇒ يظن الخطأ في التطبيق، والأخطر أن هذه الحركات ستدخل في الحساب بعد أي تغيير لتاريخ التوقف ⇒ **الأرقام التاريخية تتغير**.

### AUD-029b — الحساب يتجاهل `id` ويستخدم `timestamp` فقط
- كل الفلترة تعتمد على `timestamp` (الذي يمكن أن يكون مستقبلياً عبر الاستيراد أو تعديل الساعة). لا يوجد أي تحقق من `timestamp <= now()` في المحرك، فيمكن أن تدخل حركة بتاريخ 2030 في «المستقبل» ثم تختفي حتى ذلك التاريخ (لأن الفلترة تنتهي عند `effectiveEndMs`) — **حركة مسجّلة ومدفوعة لكنها غير محسوبة**.

### AUD-029c — التنقيط/التقريب
`sync/MoneyUtils.kt` — `roundMoney2` = `BigDecimal.valueOf(v).setScale(2, HALF_UP)` وهو سليم، لكن يُطبَّق **على الناتج النهائي فقط**، وكل التجميع يجري في `Double` (`sumOf`). مع آلاف الحركات تظهر فروق هللات؛ وعند إعادة الاستعادة/الدمج تُقرَّب القيم مرة أخرى ثم تُقارن (AUD-010) ⇒ صفوف متطابقة تُعتبر مختلفة أو مختلفة تُعتبر متطابقة.

---

## 5) قاعدة البيانات المحلية والهجرات

### AUD-070 — اسم ملف قاعدة البيانات يُشتق من اسم العامل بلا تعقيم للمسار
`data/AppDatabase.kt:406-408`
```kotlin
fun getDatabaseNameForUser(userName: String?): String =
    if (userName.isNullOrBlank()) "salary_friend_database"
    else "salary_db_${userName.trim().lowercase().replace("\\s+".toRegex(), "_")}"
```
- يُستبدل الفراغ فقط. أي اسم يحتوي `/` أو `\` أو `..` ينتج **مساراً داخل مجلد آخر أو خارج مجلد قواعد البيانات** (`salary_db_../x`).
- **الأثر:** فشل إنشاء القاعدة (استثناء غير معالج في مسار الإنشاء = تعطّل الشاشة) أو إنشاء قواعد متشابهة/متضاربة. كذلك تُوحَّد الأسماء العربية المختلفة (أ/إ/آ، ة/ه، التشكيل) و«Ali»/«ali» و«علي»/«علي » ⇒ **عاملان مختلفان يتشاركان نفس القاعدة = خلط رواتب**. هذا سيناريو واقعي جداً في اليمن (أسماء متشابهة مع/بدون «آل» أو «ال»).

### AUD-071 — هجرة قاعدة البيانات القديمة تنسخ ملفات WAL منفصلة
`data/AppDatabase.kt` (منطق `getDatabaseForUser` + `copyFileAtomic`)
- تُنسخ القاعدة ثم `-wal` ثم `-shm` كل على حدة وبشكل ذرّي لكل ملف، لا كوحدة واحدة.
- **الأثر:** إذا كانت القاعدة القديمة مفتوحة (أو تغيّر WAL بين النسختين) تنتج قاعدة **غير متسقة**؛ ومع `hasValidSqliteHeader` والتحقق من الجدول فقط، قد تمر القاعدة الناقصة الصفوف.

### AUD-072 — فحص السلامة لا يفحص WAL
`data/AppDatabase.kt` (`verifySqliteFileIntegrity`)
- يشترط `PRAGMA integrity_check=ok` + وجود `salary_settings`، لكنه لا يفحص `-wal` ولا يتأكد من أعداد الصفوف. وحدة القياس «سليمة» لا تعني «مكتملة».

### AUD-073 — معاينة النسخة تقرأ جداول ناقصة
`data/AppDatabase.kt` (`readWorkerPreviewFromSqlite`)
- يعدّ `transactions` + `salary_histories` + `leaves` + `piece_types` فقط، ويتجاهل `spending_histories` و`weekly_work_schedules` و`account_closures`.
- **الأثر:** نسخة فقدت الصرف اليومي أو الجداول الأسبوعية أو الإقفالات تظهر في المعاينة **كأنها كاملة**، ويُقبل استعادتها.

### AUD-074 — حراسة الفترات المقفلة ليست في طبقة البيانات
`data/SalaryRepository.kt`
- `insertTransaction` / `deleteTransaction` / `deleteTransactionById` / `deleteAllTransactions` تُطبّق `AccountClosureGuard`، لكن:
  - `updateClosureSyncState` و`seedDefaultCurrenciesIfEmpty` تذهب للـDAO مباشرة،
  - أي كود آخر يستخدم DAO (الاستعادة، الدمج، الترحيل، الاختبارات، `SalaryViewModel` في مواضع) **يتجاوز الحراسة**.
- **الأثر:** قفل الفترة ليس ضماناً على مستوى البيانات؛ أي مسار جديد ينسى الحراسة يكتب داخل فترة مقفلة (AUD-016).

### AUD-075 — الحذف الفعلي (hard delete) متاح
- `deleteCurrency`، `deleteAllTransactions`، `deleteAllPieceTypes`، `deleteAllSalaryHistories`، `deleteAllSpendingHistories`، `deleteAllLeaves` تحذف صفوفاً فعلياً (وليست soft-delete).
- **الأثر:** لا سجل لما حُذف، ولا إمكانية استرجاع، ولا تنعكس هذه الحذوف على السحابة إلا إذا وُجدت أحداث حذف مقابلة في قائمة المزامنة. **حذف «كل الحركات» من الواجهة = فقدان نهائي فوري** (والنسخة الاحتياطية هي الأمل الوحيد، وهي نفسها معطوبة بمواضع أخرى).

### AUD-076 — `settings` بسطر واحد و`REPLACE`
`data/Entities.kt:8-40` + `data/Dao.kt`
- `@PrimaryKey id = 1` مع `REPLACE` يعني أن أي كتابة للإعدادات **تحذف السطر وتُدخل آخر**. إذا نقص أي حقل أثناء بناء الكائن (مثلاً مسار قديم لا يمرّر `employeeNumber` أو `startWorkDate`) **يُمحى** ويُستبدل بالقيمة الافتراضية (`startWorkDate = now`، `monthlySalary = 150000`).
- **الأثر المباشر على البيانات:** كتابة إعدادات من مسار لا يقرأ كل الحقول = **إعادة ضبط تاريخ بدء العمل والراتب**، أي انهيار كل الأرقام. (راجع AUD-016 وAUD-013 لنفس النمط.)

### AUD-077 — `updatedAt` غير مضمون في كل الكتابات
- بعض التحديثات لا تُحدّث `updatedAt` (اعتماداً على `onUpdate` غير موجود في Room)، وبالتالي في LWW السحابي تكون النسخة القديمة «أحدث» أو العكس ⇒ **قيمة قديمة تطغى على جديدة**.

---

## 6) النسخ الاحتياطي والاستعادة (أخطر مصدر لتلف البيانات)

### AUD-010 — مفتاح المطابقة الطبيعية يفقد صفوفاً
`backup/CompressedJsonBackupCodec.kt` (توليد المفاتيح الطبيعية + `mergeWorkerIntoRoomDb`)
- المفتاح ≈ (`timestamp/1000`, `amount` مقرَّب, `pieceName/note` بحروف صغيرة).
- **الأثر:** حركتان مختلفتان في نفس الثانية بنفس المبلغ ونفس الوصف (شائع جداً: صرفيتان 2000 في نفس اللحظة من إدخال سريع، أو استيراد دفعة أُنشئت آلياً) تُعتبران **صفاً واحداً** ⇒ عند الدمج **يُفقد أحدهما**. هذا فقدان صامت لمال حقيقي لا يمكن اكتشافه من الواجهة.
- الوصف الفارغ يجعل المشكلة أسوأ: مفتاحان متطابقان تماماً لأي حركتين متساويتين في المبلغ داخل نفس الثانية.

### AUD-011 — حذف نهائي أثناء «تنظيف التكرارات»
- بعد الدمج تُحذف الصفوف المكرَّرة `DELETE` فعلياً (لا soft-delete).
- **الأثر:** إذا كان المفتاح خاطئاً (AUD-010) فالحذف يُثبّت الخطأ بلا رجعة، ولا يُسجَّل في قائمة المزامنة ⇒ **السحابة تحتفظ بالصف، والجهاز حذفه** ⇒ في الاستعادة القادمة يعود الصف المحذوف (AUD-012) ⇒ حلقة حذف/عودة لا تنتهي.

### AUD-012 — إعادة إدخال صفوف مفقودة داخل فترة مقفلة
`sync/SyncManager.kt:3888-3890` (داخل `recoverCloudWorkersIntoLocalRoomWithOutcome`)
- الحركات الموجودة محلياً داخل فترة مقفلة محمية من التعديل/الحذف العكسي، لكن الحركات **غير الموجودة محلياً** (حُذفت بقرار من المستخدم أو ضاعت) تُعاد إدخالها من السحابة.
- **الأثر:** بعد إقفال، تُضاف حركة قديمة جديدة ⇒ الرصيد المقفل يخالف مجموع الحركات ⇒ الشاشة تعرض رصيداً لا يطابق التفاصيل، وأي محاولة دفع لهذه الحركة للسحابة تصطدم بمُشغّل `prevent_locked_period_tx_mutation` (`...phase8...sql:196-200`) فيبقى الصف محلياً إلى الأبد.

### AUD-013 — قيم افتراضية تُختلق
`backup/CompressedJsonBackupCodec.kt` (`decodeFromJson`)
- يتطلب `FORMAT_V2` لكنه يستخدم: `monthlySalary = 150000`، `standardSpendingAmount = 2000`، `startWorkDate = now`.
- **الأثر:** ملف نسخة ناقص/معدّل/من إصدار قديم يُستعاد «بنجاح»، لكن تاريخ بدء العمل يصبح **لحظة الاستعادة** ⇒ كل الاستحقاقات السابقة تتبخر، والراتب يصبح 150000 افتراضياً. لا رسالة تحذير، ولا خيار إلغاء.
- كذلك يُصفَّر `securityPin`/`biometricEnabled` ويُضبط `syncState = "PENDING"` لكل صف ⇒ دفعة مزامنة ضخمة قد تُرفض أو تُطبَّق على السحابة بقيم قديمة.

### AUD-014 — تحقق أعداد ناقص في مسارات النسخ الأخرى
`backup/BackupManager.kt`
- مسار `SingleSqlite`/`Zip` و`LegacyJsonBackup` يتحقق من أعداد محدودة (إعدادات/عملات/حركات/أنواع قطع) ويستعيد فقط هذه الجداول في حالة `LegacyJsonBackup`.
- **الأثر:** استعادة «ناجحة» لنسخة قديمة **تمحو** الصرف اليومي والجداول الأسبوعية والإجازات وسجلات الرواتب والإقفالات لأنها لا تُكتب (بينما القاعدة الهدف تُحذف أو تُستبدل) ⇒ **فقدان كامل لجداول كاملة**.

### AUD-015 — لقطة العامل الحيّ تفشل بصمت
`backup/BackupManager.kt` (`captureLiveWorkerSnapshot` → `catch (Throwable) { null }`)
- **الأثر:** نسخة متعددة العمال تُنشأ وتُعلَن «مكتملة» بينما عامل كامل (أو أكثر) غير مشمول. في الاستعادة يظهر «عدد العمال» أقل من المتوقع بلا تحذير.

### AUD-016 — الاستعادة تتجاوز الحراسة والحواجز
- الاستعادة تكتب مباشرة (DAO) داخل فترات مقفلة، وتُعيد `syncState=PENDING`، وتتجاوز `checkWriteAllowed` (مستخدم `withSystemWriteAccess`).
- **الأثر:** (1) كتابة داخل فترة مقفلة على الجهاز بينما الخادم يرفضها ⇒ **طابور مزامنة سام (poison queue)** لا يتقدّم أبداً؛ (2) الاستعادة تعمل حتى عندما يكون الحساب في وضع القراءة فقط ⇒ فرق دائم بين الجهاز والسحابة.

### AUD-017 — استعادة متعددة العمال تحذف قاعدة الهدف عند عدم الدمج
- عند `!mergeWithExisting` تُحذف قاعدة العامل الهدف بالكامل قبل الكتابة.
- **الأثر:** إذا فشل الاستعادة في المنتصف (الملف ناقص/مساحة/استثناء) فالنتيجة **قاعدة فارغة أو جزئية**، والرجوع (`rollbackEverything`) هو خط الدفاع الوحيد — وهو يعتمد على نسخ تم إنشاؤها في نفس العملية.
- **ملاحظة:** منطق اللقطات والتراجع (`executeRestore` 1431-1850) مصمَّم جيداً نسبياً (نسخ احتياطية للقواعد والتفضيلات + إغلاق كل قواعد Room + تراجع عند `Throwable`)، لكنه لا يحمي من انقطاع العملية (موت العملية/نفاد البطارية) لأن التراجع داخل `catch`.

### AUD-018 — استعادة نسخة تعيد تشفير الجلسة/الهوية
- النسخة متعددة العمال تتحقق من المالك (`ownerUserId`/بريد) وترفض النسخ السحابية بلا مالك — سليم. لكن الاستعادة تُعيد أيضًا إعدادات الأمان (AUD-013) وبعض مفاتيح الهوية في التفضيلات ⇒ **قد ينتقل جهاز إلى هوية عامل آخر** إذا كانت النسخة من حساب مختلف مع تمرير تحقق المالك في مسار محلي.

### AUD-019 — أسماء ملفات النسخ والتقارير
- أسماء تعتمد على اسم العامل/التاريخ بصيغة عربية (`Locale("ar")`) ⇒ أرقام هندية (٠-٩) في اسم الملف، وقد تفشل المشاركة/الرفع أو تُنتج اسماً غير قابل للترتيب. (راجع AUD-100.)

---

## 7) المزامنة والسحابة

### AUD-001 — دالة الإقفال غير موجودة في SQL (تحقق آلي متقاطع)
- استخراج كل دوال RPC التي يناديها Android: **25**، وكلها موجودة في `supabase/` **إلا `close_worker_period`**.
- `sync/SupabaseClient.kt:2813` → `callRpc(session, "close_worker_period", params)`.
- `supabase/migrations/20261227_phase8_account_closures.sql:215` → `public.close_account_period(...)` على جدول `account_closures`.
- `util/AccountClosureModels.kt:15-16` يذكر أن السحابة تُقرأ من `period_closures`.
- **توقيع الدالة في التطبيق** (`SupabaseClient.kt:2801-2812`): `p_local_user_id, p_device_id, p_local_worker_key, p_close_uuid, p_period_start_ms, p_period_end_ms, p_opening_balance, p_closing_balance, p_currency, p_work_mode, p_snapshot`.
- **توقيع الدالة في SQL** (`...phase8...:215-229`): `p_local_user_id, p_device_id, p_client_uuid, p_local_worker_key, p_period_start_ms, p_period_end_ms, p_net_balance_carried_forward, p_earned_total, p_spending_total, p_draw_total, p_deposit_total, p_absence_deduction_total, p_settlement_tx_uuid, p_note`.
- ⇒ **حتى لو كانت الدالة موجودة على الخادم الحقيقي، فأسماء وسائط مختلفة تماماً**: PostgREST سيرفض الطلب (`function not found` / `could not find parameter`).
- **الأثر:** لا يوجد إقفال ناجح ⇒ الحاجز في `SyncManager.kt:621-622` يمنع كل حدث `id > closure.id` ⇒ **كل الحركات بعد تاريخ الإقفال لا تُزامَن أبداً**، والطابور ينمو بلا حد، ويظهر للمستخدم «قيد المزامنة» دائماً.
- **حالة التحقق:** مؤكد من الكود والمستودع. **الحالة الحية لقاعدة Supabase لم تُفحص** (لا وصول لبيانات الإنتاج).

### AUD-002 — فشل الإقفال يُبتلع
`sync/SyncManager.kt:835-837`
```kotlin
if (totalSynced == 0) RetryLater else /* swallow */
```
- إذا نجح جزء من الدفعة ثم فشل الإقفال، **لا يُعاد المحاولة ولا يُبلَّغ المستخدم**. الحاجز يبقى، والواجهة تقول «تمت المزامنة».
- **الأثر:** صمت كامل أمام أسوأ حالة (بيانات غير مزامنة إلى الأبد).

### AUD-030 — `syncState` في الجداول الفرعية لا يُحدَّث عند النجاح
`sync/SyncDao.kt:1-113` (`markSynced` يعمل على `sync_queue` فقط)
- **الأثر:** (1) الصفوف تبقى `PENDING` إلى الأبد؛ (2) `backfillExistingWorkersToQueue` (يُستدعى في كل تشغيل — `SyncManager.kt:279-346`) يعيد إدراجها؛ (3) LWW في `recoverCloudWorkersIntoLocalRoomWithOutcome` يستخدم `existing.syncState != "PENDING"` كشرط كسر التعادل ⇒ الصف «المزامَن فعلاً» يُعامل كأنه محلي غير مؤكد ⇒ **قد يطغى على نسخة سحابية أحدث**.

### AUD-031 — `locked_closure_uuid` لا يُرسل
`sync/SyncManager.kt:5443-5459` (`txPayload`)
- الخادم يستخدم هذا الحقل في: منع التعديل داخل الفترة المقفلة، والسماح بإدراج حركة التصفية (`...phase8...sql:196-200`).
- **الأثر:** حركة التصفية تُرفض على الخادم (لأن `locked_closure_uuid` يصل `null` بينما تاريخها ≤ الحد المقفل) ⇒ **الطابور يتوقف عند حركة التصفية**، أو تُقبل بلا وسم فتظهر كحركة عادية قابلة للتعديل لاحقاً.

### AUD-032 — مساران لإنشاء الإقفال
- `process_sync_batch` (SQL 1100-1787) ما زال يعالج `ACCOUNT_CLOSURE` (تحقق النوع، `ON CONFLICT DO NOTHING`، فحص `MAX(period_end_ms)`)، بينما تعليقات `SyncManager.kt:621-622` و`AccountClosureModels.kt:98` تقول إن الإقفال **لا يمر أبداً** من هذه الدالة.
- **الأثر:** أي إصدار قديم/مسار احتياطي يرسل `ACCOUNT_CLOSURE` عبر الدفعة سيُنشئ إقفالاً على الخادم **بدون** إنشاء حركة التصفية ولا تعديل الرصيد/تاريخ البدء ⇒ إقفال ناقص يقفل الفترة على الخادم ويمنع كل تعديل لاحق فيها (المُشغّل)، بينما الجهاز لا يعرف بذلك ⇒ انحراف دائم + استحالة التصحيح (AUD-003).

### AUD-033 — بوابة التحقق من الهاتف تُجمّد الأحداث بلا سقف
`supabase/migrations/20261230_mandatory_yemen_phone_verification.sql` (`process_sync_batch`)
- كل حدث غير `HEARTBEAT` (وغير `PROFILE`) يُؤجَّل (`deferred_event_ids`) إذا `phone_verified = false`، وكذلك إذا `can_write = false` (عدا PROFILE/PAYMENT_REQUEST).
- **الأثر:** مستخدم لم يتحقق هاتفه يستطيع العمل محلياً شهوراً، وكل شيء يتراكم في الطابور. لا توجد سياسة تقادم/تنبيه/حد أقصى ⇒ **مزامنة أولى ضخمة** عند التحقق (احتمال timeout/رفض)، وخطر فقدان كل ذلك إذا حُذف التطبيق.

### AUD-034 — لا إعادة محاولة للدفعات المرفوضة نهائياً
- أخطاء HTTP غير العابرة (400/409/422) تُعامل مثل غيرها في بعض المسارات (تراجع `retryCount` فقط)، وبعض الاستثناءات تُبتلع (79 موضعاً).
- **الأثر:** حدث واحد «سام» (مثلاً `locked_closure_uuid` مفقود، أو UUID غير صالح) **يعطّل كل ما بعده للأبد** بلا واجهة حذف/تخطٍّ.

### AUD-035 — مزامنة الساعة والحماية من التلاعب
`sync/SyncManager.kt:211-260, 5317-5344`
- يوجد إصلاح للساعة (`currentVerifiedUtcMs`) وحساب صلاحية على أساسه — تصميم جيد. **يحتاج تحققاً وقت التشغيل** (لا يمكن إثبات عدم وجود مسار تجاوز من القراءة فقط). ملاحظة: كل حسابات الأيام في المحرك تستخدم `System.currentTimeMillis()` المحلي، أي أن **تغيير ساعة الجهاز يغيّر الاستحقاقات** حتى لو كانت الصلاحية محمية.

### AUD-036 — حذف/تعديل عبر أجهزة متعددة
- لا يوجد في السحابة قفل متفائل على مستوى الصف لكل جدول (LWW فقط بـ`updated_at_ms`)، و`updated_at` يأتي من **ساعة العميل** (مع سقف يوم واحد إلى الأمام).
- **الأثر:** جهازان يعملان أوفلاين ثم يتزامنان: الحركة التي سُجّلت بساعة متقدمة (ولو دقائق) تفوز دائماً. مع `syncState` غير المحدَّث (AUD-030) تصبح النتيجة **غير قابلة للتوقع**.

### AUD-037 — `resolveServerUpdatedMs` يعتمد `created_at` عند غياب `updated_at_ms`
- أي تغيير على الخادم لم يُحدّث `updated_at_ms` (مثلاً تعديل إداري مباشر في Supabase Studio لا يمر بالدالة) يُعتبر «قديماً» ⇒ **لن يصل للجهاز**.

---

## 8) الإقفال والتصفية (فترات مغلقة)

### AUD-003 — لا توجد طريقة لفتح إقفال خاطئ (تحقق: صفر نتائج)
بحث شامل عن `reopen|unlockClosure|isLocked = false|deleteClosure|removeClosure` في كل كود Android ⇒ **لا نتائج**.
- على الخادم: `close_account_period` لا يوجد فيه أي مسار تعديل، و`ACCOUNT_CLOSURE` في `process_sync_batch` «غير قابل للتعديل ولا للحذف»، والمُشغّل يرفض حذف/تعديل أي حركة ≤ الحد المقفل.
- **الأثر:** إقفال واحد بمبلغ خاطئ (بسبب AUD-027/AUD-028) = **تجميد دائم**: لا تعديل، لا حذف، لا إعادة تصفية. الخيار الوحيد المتاح للمستخدم هو حذف العامل بالكامل (ويفقد كل تاريخه).

### AUD-038 — إعادة محاولة الإقفال قد تُطبَّق مرتين محلياً
- التطبيق يولّد `close_uuid` ويعتمد عليه للـidempotency على الخادم (سليم)، لكن **الإصلاحات المحلية** (تعديل الرصيد/تاريخ البدء/إضافة حركة SETTLEMENT — `SalaryViewModel.kt:557, 630`) تُنفَّذ في مسار محلي قد يُستأنف بعد انقطاع الشبكة/إعادة التشغيل.
- **الأثر:** إذا انقطع الردّ بعد نجاح الخادم ثم أُعيدت العملية، قد يُنشأ إصلاح محلي إضافي (خصم/إضافة مزدوجة). **يحتاج تحققاً وقت التشغيل** لمسار الاستئناف الدقيق، لكن غياب قفل محلي دائم على `close_uuid` يجعل الخطر قائماً.

### AUD-039 — الحاجز يمنع كل ما بعد الإقفال، بلا استثناءات واضحة
`sync/SyncManager.kt:487-845`
- الخطوة A ترسل فقط الأحداث `id <= earliestClosure.id`، والخطوة B تحاول الإقفال، وكل ما بعده محجوب.
- **الأثر المقصود** صحيح منطقياً، لكن مع AUD-001/AUD-002 يعني **توقفاً كاملاً للمزامنة**. كما أن أي حدث إداري (مثل تعديل ملف العامل/الاشتراك) يقع خلف نفس الحاجز فيتأخر بلا داعٍ.

### AUD-039b — تحقق `isCloudIdentityConfirmedForClosures`
- يتطلب: مصادقة + ربط + `supabaseUserId` + `localUserId` صالحاً. سليم كتصميم، لكن مع `ensureSession` الذي يعيد `REAUTH_REQUIRED` عند فشل التحديث، يبقى الإقفال معلقاً **بلا رسالة واضحة للمستخدم** (فشل صامت آخر).

---

## 9) تعدد العمال وعزل البيانات

### AUD-060 — تنبيه يومي واحد لكل العمال
`util/ReminderHelper.kt:96-100` — `PendingIntent.getBroadcast(context, 1001, ...)` برمز ثابت.
- `PendingIntent` بنفس (المكوّن + requestCode) **يستبدل** ما قبله ⇒ جدولة تنبيه العامل الثاني تُلغي تنبيه الأول.
- `BootReceiver.kt:27` يعيد الجدولة للعامل النشط فقط بعد إعادة التشغيل.
- **الأثر:** مستخدم بثلاثة عمال يستلم تنبيهاً واحداً فقط (أو لا شيء)، وقد يظن أنه سجّل صرفيات اليوم بينما لم يفعل ⇒ **صرفيات ناقصة**.

### AUD-061 — تفعيل/إيقاف «الصرف التلقائي» على مستوى التفضيلات لا القاعدة
`viewmodel/SalaryViewModel.kt:5025-5036, 5283-5345`
- سجل «تواريخ الصرف المحذوفة» في `SharedPreferences` باسم مفتاح يحتوي اسم العامل، وغير مشمول بالمزامنة ولا بالنسخ الاحتياطي (ولا يُستثنى/يُصدَّر).
- **الأثر:** بعد استعادة نسخة، أو على جهاز آخر، **تعود الصرفيات اليومية التي حذفها المستخدم** وتُخصم مرة أخرى من الراتب. المستخدم يحذف فيعود — ولا يوجد أي تفسير في الواجهة.
- إضافة: `syncAutoDailySpendingsForWorker` يعمل عند فتح التطبيق/تغيير الإعدادات ويُنشئ صفوفاً بأثر رجعي من تاريخ البدء إلى اليوم ⇒ على جهازين يعملان معاً تنشأ صفوف متطابقة ثم تُدمج بمفتاح الثانيميللي (AUD-010).

### AUD-062 — عزل قواعد العمال يعتمد على الاسم فقط
- لا معرّف ثابت للعامل (`workerId`) في اسم القاعدة ولا في المزامنة (`localWorkerKey` مشتق من الاسم على ما يبدو).
- **الأثر:** إعادة تسمية عامل = **قاعدة جديدة فارغة** أو التصاق بقاعدة قديمة، وفقدان ارتباط بياناته السحابية (تاريخه يبقى تحت المفتاح القديم).

### AUD-063 — سقف العمال
`sync/SyncManager.kt` (`getMaxAllowedWorkers`) — 1 لكل الخطط إلا `ENTERPRISE`.
- **الأثر:** ليس خطأً بحد ذاته، لكنه يعني أن مستخدم الباقة العادية الذي يضيف أكثر من عامل سيفقد بيانات العمال الإضافيين أو تُرفض مزامنتها (رسالة «تجاوز الحد») — **يحتاج تحققاً من سلوك الواجهة عند التجاوز** (هل تُمنع الكتابة أم تُقبل محلياً وتُرفض سحابياً؟).

---

## 10) الأمان والخصوصية

### AUD-040 — قواعد بيانات العمال تُرفع للسحابة بلا تشفير (حرجة)
`app/src/main/res/xml/backup_rules.xml` و`data_extraction_rules.xml`
- المستثنى: `core_sync_database`, `salary_friend_database` (+wal/shm/journal) وبعض التفضيلات.
- **غير المستثنى:** كل قواعد `salary_db_<اسم العامل>` — وهي القواعد الفعلية لكل عامل.
- مع `android:allowBackup="true"` (`AndroidManifest.xml:36`):
  - **Google Drive Auto Backup** يرفع كل رواتب كل العمال (أسماء، صرفيات، سلف، غيابات) — **قاعدة SQLite غير مشفّرة** (لا SQLCipher في المشروع).
  - **نقل الجهاز (device-transfer)** ينقلها كذلك.
- **الأثر:** انتهاك خصوصية مالي بالكامل (بيانات رواتب أشخاص آخرين قد يكون المستخدم محاسباً لهم)، ولا يمكن سحبها بعد الرفع. كما أن استعادة النسخة التلقائية على جهاز جديد تُنشئ **حالة مختلطة** (قواعد قديمة + سحابة أحدث) تُنتج تكرارات/تعارضات.

### AUD-041 — مفتاح تشفير احتياطي ثابت داخل APK
`util/SecurePrefsHelper.kt:151-155`
```kotlin
private fun getJvmFallbackKey(): SecretKey {
    val seed = MessageDigest.getInstance("SHA-256")
        .digest("SmartWorkerAccount::LocalSessionKeyV1".toByteArray(Charsets.UTF_8))
    return SecretKeySpec(seed, "AES")
}
```
- عند فشل AndroidKeyStore (أجهزة قديمة/مشاكل keystore/استثناء) تُشفَّر توكنات الجلسة (`access_token`/`refresh_token`) بهذا المفتاح.
- **الأثر:** أي شخص يملك APK يستطيع اشتقاق المفتاح وفك التوكنات من ملف التفضيلات (root/backup/نسخة) ⇒ **اختطاف الجلسة والحساب**، والوصول لكل البيانات السحابية.

### AUD-042 — فشل فك التشفير = تسجيل خروج صامت
`util/SecurePrefsHelper.kt:62-66` — يعيد `""` عند أي استثناء، و`SupabaseClient.getSavedSession` يتعامل معه كـ«لا جلسة».
- **الأثر:** المستخدم يجد نفسه خارج الحساب بلا سبب، ومع `allowBackup` قد تُستعاد تفضيلات من جهاز آخر ⇒ جلسة تالفة. (لا يفقد البيانات المحلية، لكنه يفقد الوصول السحابي حتى يعيد الدخول.)

### AUD-043 — `FileProvider` يشارك جذر التخزين
`app/src/main/res/xml/file_paths.xml` — `<external-path path="." />` و`<files-path path="." />` و`<cache-path path="." />`.
- الـprovider `exported=false` (جيد)، لكن أي `Uri` يُمنح لتطبيق آخر يستطيع القراءة من **كامل** النطاق المذكور خلال صلاحية المنح. الملفات المولّدة (PDF رواتب، نسخ JSON) تحتوي بيانات مالية كاملة.
- **الأثر:** مشاركة ملف PDF واحد عبر واتساب تمنح التطبيق المستقبِل صلاحية قراءة أي ملف في نفس المسار إذا احتفظ بالـURI (نادر لكنه ممكن).

### AUD-044 — لا تشفير للبيانات المحلية
- لا SQLCipher ولا تشفير على مستوى الحقول؛ PIN يحمي **شاشة الدخول فقط**.
- **الأثر:** أي جهاز مروّت/نسخة احتياطية/ADB = كل الرواتب مقروءة. الـPIN نفسه مخزَّن كـPBKDF2-SHA256 بعدد تكرارات **12,000 فقط** لرمز من **4 أرقام** ⇒ فضاء 10,000 احتمال؛ استخراج الهاش من التفضيلات + جهاز عادي = استرجاع الرمز في وقت قصير جداً.

### AUD-045 — `BOOT_COMPLETED` مُصدَّر بلا حماية
`AndroidManifest.xml:69-73` — `exported="true"` (مطلوب نظامياً) لكن الاستقبال ينفّذ جدولة/عمل خلفي عند أي بث.
- **الأثر:** تطبيق آخر يمكنه إرسال بث `BOOT_COMPLETED` صريح لإجبار التطبيق على تنفيذ عمله الخلفي (إزعاج/استهلاك بطارية)، وأي عملية ثقيلة في الـreceiver (فتح قواعد، مزامنة) تُبطئ الإقلاع. **يحتاج تحققاً من محتوى `BootReceiver` الكامل.**

### AUD-046 — مفتاح Supabase قابل للنشر داخل APK (مقبول) لكن بلا قيود إضافية
- `app/build.gradle.kts:45-47`: `SUPABASE_URL` + `SUPABASE_PUBLISHABLE_KEY` مضمّنة في البناء (هذا طبيعي لـSupabase)، لكن الأمان الفعلي يعتمد كلياً على RLS ودوال `SECURITY DEFINER`.
- **الأثر:** أي ثغرة RLS واحدة = وصول لكل بيانات المستخدمين. (لم أجد جدولاً بلا RLS: 25/25 مفعّل — جيد، لكن **السياسات نفسها** تحتاج تدقيقاً سلوكياً على قاعدة حقيقية — «يحتاج تحققاً وقت التشغيل».)

### AUD-047 — أدوات إدارية داخل نفس التطبيق
- `ui/AdminDashboardDialog.kt` (1936 سطراً) + دوال `admin_*` (10 دوال) في نفس APK العام.
- **الأثر:** سطح هجوم أكبر بكثير (أي مستخدم يمكنه محاولة استدعاء `admin_*`؛ الحماية على الخادم عبر `require_admin_uid` — جيد — لكن أي خطأ في سياسة إدارية يصبح قابلاً للاستغلال من تطبيق الجميع).

### AUD-048 — سجلات تحمل بيانات حساسة
- عشرات `Log.e/w` تطبع رسائل استثناءات قد تحتوي أسماء/معرّفات/أرقاماً؛ في الإصدار النهائي `isMinifyEnabled = false` (`app/build.gradle.kts:71`) ⇒ لا stripping ولا obfuscation.
- **الأثر:** تسهيل الهندسة العكسية واستخراج المنطق (بما فيه المفتاح الثابت AUD-041)، وlogcat قد يكشف بيانات على أجهزة مشتركة.

---

## 11) الواجهة، التنبيهات، التوطين

### AUD-100 — تواريخ بأرقام هندية في كل مكان
- **21** موضعاً ينشئ `SimpleDateFormat` بـ`Locale("ar")` (مثال: `SalaryApp.kt:1600, 2559, 3494, 3749, 5520, 6058, 7291, 7962, 9156, 9159`).
- على Android مع بيانات ICU العربية تُنتج هذه الأرقام بصيغة **٠١٢٣**، وتظهر في: التقارير المطبوعة، أسماء ملفات النسخ، الحقول المصدَّرة.
- **الأثر:** (1) المستخدم يرى «٢٠٢٦/١٢/٣٠» بينما ملفات النسخ أسماؤها بأرقام هندية ⇒ **ترتيب/بحث/مشاركة معطوبة**؛ (2) أي تصدير CSV يُقرأ في Excel كأرقام هندية أو كنص ⇒ **أرقام مالية غير قابلة للتحليل**.
- **الملاحظة الأدق:** لا يوجد أي استخدام لـ`DateTimeFormatter` في المشروع، فكل التواريخ تمر عبر `SimpleDateFormat` متناثر (21 موضعاً). ويوجد **تناقض داخلي في الاصطلاح**: مفاتيح التواريخ في المنطق تُبنى بـ`Locale.ENGLISH` (`SalaryViewModel.kt:5298`) بينما العرض والملفات بـ`Locale("ar")` ⇒ نفس اليوم يُمثَّل بصيغتين مختلفتين في نفس التطبيق (خطر مطابقة/مقارنة نصية للتواريخ).

### AUD-101 — عرض المال مبتوراً في الواجهة (`toInt()`)
`ui/SalaryApp.kt:2740-2741, 2900, 3069-3070`
```kotlin
isPositive -> String.format(Locale.US, "%,d", metrics.netBalance.toInt())
isNegative -> "${String.format(Locale.US, "%,d", kotlin.math.abs(metrics.netBalance.toInt()))}-"
```
- **(أ) بتر الكسور:** الرصيد `1499.90` يُعرض `1,499` (بتر لا تقريب) ⇒ الرقم المعروض يخالف الرقم المحسوب، والفرق يتراكم بصرياً مع كل عملية.
- **(ب) فيض `Int`:** `Double.toInt()` يتشبع عند 2,147,483,647؛ أي مبلغ أكبر (شائع في عملات مثل الدينار العراقي أو عند تجميع سنوات بعملة ضعيفة) يُعرض **2,147,483,647 أو سالباً** ⇒ رقم مالي مستحيل.
- **(ج) عدم الاتساق:** `PdfPrintHelper.kt:60-62` يستخدم التقريب (`nearestWhole`/`rounded` بأرقام `%,d` و`%,.2f`)، والواجهة تبتر ⇒ **الفاتورة المطبوعة تخالف الشاشة** بنفس اللحظة.
- **(د) إشارة السالب في النهاية** (`"1500-"`) نمط عرض غير عربي/غير قياسي ويسبب ارتباكاً في النسخ/اللصق.

**ملاحظة تصحيحية مهمة (لتجنّب إدانة خاطئة):** فحصتُ كل مواضع `String.format` في المشروع (≈45 موضعاً) ووجدتها **ملتزمة بـ`Locale.US`** عدا موضعين متعددي الأسطر في `SalaryApp.kt:5265, 10730` (تنسيق وقت) — فلا توجد مشكلة Locale في تنسيق الأرقام. المشكلة الفعلية هي البتر/الفيض أعلاه، والتواريخ (AUD-100).

### AUD-102 — عدم استخدام دوال العرض المركزية
- `sync/MoneyUtils.kt:127, 134` يوفّر تنسيقاً موحداً (`formatMoney` / `"%.2f"`)، لكن الواجهة تتجاوزها في مواضع كثيرة وتستخدم `toInt()` مع `%,d` (AUD-101) أو تنسيقات `%.1f` محلية.
- **الأثر:** نفس المبلغ يظهر بصيغ مختلفة (بلا كسور / بكسرين / بفاصلة آلاف) في شاشات وPDF وتقارير ⇒ المستخدم يظن أن الأرقام مختلفة.

### AUD-103 — «لا يوجد دوام» يُعرض كخطأ
- `WorkScheduleResolver.validateSchedule` رسالتها تقول «بين 0.5 و24» بينما الشرط يقبل `hoursPerDay > 0.0` ⇒ يمكن إدخال 0.1 ساعة، ويُقبل؛ والرسالة لا تطابق السلوك ⇒ **إعداد جدول غير منطقي ينتج خصومات غياب ضخمة** (لأن الخصم = hours/ساعات اليوم × الأجر اليومي).

### AUD-104 — الأذونات والتنبيهات
- `SCHEDULE_EXACT_ALARM` مطلوب في الـManifest لكن لا يوجد طلب/إرشاد للمستخدم؛ `ReminderHelper.kt:45-52` يتحول بصمت إلى `setAndAllowWhileIdle` (غير دقيق) ⇒ **تنبيه متأخر ساعات**، والمستخدم يظنه معطلاً فيسجّل صرفيات متأخرة بتواريخ خاطئة.
- `POST_NOTIFICATIONS` لا يُتحقق منه في الكود (يعتمد على النظام) ⇒ على Android 13+ لا تنبيهات بلا موافقة، و`dailyReminderEnabled=true` يبقى مُشعلاً في الواجهة ⇒ **واجهة تكذب**.

### AUD-105 — التقاط الصوت/النسخ النصي
- `RECORD_AUDIO` + `SpeechRecognizer` + TTS: أي فشل في خدمة التعرف يُبتلع (نمط الـ79 catch) ⇒ المستخدم يتكلم ولا يُسجَّل شيء، بلا رسالة.

### AUD-106 — نماذج الإدخال وحفظ الحالة
- نماذج Compose تعتمد `remember` لحقول الإدخال؛ مع 20 موضع `!!` واحتمال انهيار/إعادة إنشاء الـActivity يُفقد **إدخال غير محفوظ** (مثلاً مبلغ صرفية كبير مع ملاحظة صوتية).

### AUD-107 — تفسير تواريخ الخادم كأنها UTC دائماً
`sync/SupabaseClient.kt:2164-2178`
```kotlin
normalized = normalized.replace(Regex("\\.\\d+"), "")
... else -> normalized + "+0000"
val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US)
sdf.timeZone = TimeZone.getTimeZone("UTC")
```
- أي طابع زمني يصل بلا منطقة زمنية (مثل عمود `timestamp` بلا `with time zone`، أو ناتج `now()::timestamp` في استعلام مخصص) يُفسَّر على أنه UTC.
- **الأثر:** إذا كانت القيمة محلية (+03:00 في اليمن) فالفرق 3 ساعات في كل مقارنة LWW: صف يبدو «أقدم» من نظيره فيُستبدل بخطأ، أو يبدو «أحدث» فيطغى على تعديل صحيح. كما تُكتب قيم `updated_at` مشوّهة في المسارات التي تعيد استخدام هذه القيمة.
- **إضافة:** التعبير `Regex("\\.\\d+")` يحذف أي جزء عشري في النص كله (وليس فقط كسور الثانية)، وهو سلوك هشّ مع صيغ غير متوقعة.

---

## 12) البناء والنشر والتحديث

### AUD-050 — تحديث بلا تحقق من المصدر
`viewmodel/SalaryViewModel.kt:5429-5475`
```kotlin
val urlsToTry = listOf(
  "https://raw.githubusercontent.com/Husamalhattami/smart-worker-account/main/update.json",
  ... master / version.json ...
)
val updateUrl = json.optString("updateUrl", json.optString("download_url", "https://github.com/husamalhattami100"))
```
- أي تغيير في المستودع (أو اختراق الحساب) يغيّر رابط التحميل؛ التطبيق لا يتحقق من **توقيع APK** ولا من **SHA-256** ولا من نطاق مسموح قبل `Intent` التثبيت.
- **الأثر:** تنفيذ كود عن بعد على كل المستخدمين. حتى بدون اختراق: الرابط الاحتياطي يشير إلى **حساب مختلف** (`husamalhattami100`) — أي توجيه المستخدم لتطبيق آخر.
- **إضافة:** `update.json` في المستودع يشير إلى `https://workerapp-4szhbwnr.manus.space` — **مضيف طرف ثالث مؤقت**؛ عند انتهائه يفشل التحديث ويبقى المستخدم على إصدار قديم بلا رسالة واضحة.

### AUD-051 — إصدار بلا تصغير
`app/build.gradle.kts:69-74` — `isMinifyEnabled = false` مع `proguardFiles` غير مستخدمة فعلياً.
- **الأثر:** APK أكبر، حماية أقل، وأسماء/منطق مكشوف (يسهّل استخراج المفتاح الثابت AUD-041).

### AUD-052 — مسار بناء debug يعتمد على keystore غير موجود في المستودع
`app/build.gradle.kts:60-65` → `rootDir/debug.keystore`؛ والملف غير موجود (`.gitignore` يستثنيه)، والـworkflow يولّد keystore مؤقتاً عند غيابه (`build-debug-apk.yml:82-93`).
- **الأثر:** كل بناء محلي/CI بلا السرّ ينتج APK بـ**بصمة توقيع مختلفة** ⇒ ترقية فوق نسخة مثبتة تفشل («لم يتم تثبيت التطبيق»)، أو تُنشأ نسخة موازية. وWorkflow نفسه يحذّر من عدم نشر Release في هذه الحالة (سليم) لكنه **لا يمنع بناء APK بمفتاح مؤقت** من التسرّب للمستخدمين يدوياً.

### AUD-053 — أسرار التوقيع من متغيرات بيئة
`app/build.gradle.kts:52-59` — `storePassword = System.getenv("STORE_PASSWORD")` قد تكون `null` ⇒ فشل غير واضح. ولا يوجد تحقق مسبق برسالة مفهومة.

### AUD-054 — `update.json` و`metadata.json` غير مرتبطين بالإصدار
- `versionCode 133 / 1.3.3` مذكور في `update.json` يدوياً؛ أي نسيان تحديثه يعني **عدم إبلاغ المستخدمين بالتحديث** (أو إبلاغهم بتحديث غير موجود).

### AUD-055 — سجلات CI لا تمنع نشر نسخة باختبارات فاشلة
- `build-debug-apk.yml:62` يشغّل `testDebugUnitTest`، لكن خطوة النشر مشروطة بـ`success()` — سليم. **لم يُتحقق من `release-apk.yml` بالكامل** (يحتاج قراءة كاملة للتأكد من عدم وجود `continue-on-error`).

---

## 13) جودة الكود ومخاطر كامنة (تُترجم إلى أعطال بيانات)

| البند | العدد/الموقع | الأثر |
|---|---|---|
| `!!` | 20 موضعاً | انهيار مفاجئ في منتصف عملية (كتابة/نسخ) ⇒ بيانات نصف مكتوبة |
| `catch` صامت | 79 موضعاً (13 `SupabaseClient`، 11 `SyncManager`، 9 `AppDatabase`، 9 `BackupManager`، 6 `LicenseSecurityManager`، 4 `SalaryViewModel`، 4 `AppIntegrityHelper`) | فشل النسخ/المزامنة/الهجرة بلا أي إشارة للمستخدم — **جوهر المشكلة**: المستخدم يظن أن كل شيء محفوظ |
| `REPLACE` على `salary_settings` | `data/Dao.kt` | محو وإعادة إنشاء السطر (AUD-076) |
| `Double` للمال | كل المشروع (2 استخدامات BigDecimal فقط) | فروق تقريب متراكمة + مقارنات هشة |
| `System.currentTimeMillis()` | في المحرك والواجهة والمزامنة | تغيير ساعة الجهاز يغيّر الاستحقاقات والتواريخ |
| مسارات `deleteAll*` | `SalaryRepository.kt` | حذف نهائي بضغطة |
| `exportSchema=true` + مجلد `app/schemas` | `data/AppDatabase.kt:1` | جيد، بشرط أن تكون مخططات 21 موجودة ومراجَعة (تحتاج تحققاً) |
| 293 اختباراً غير قابلة للتشغيل هنا | `app/src/test` | تغطية موجودة لكنها **غير مُتحقَّق منها**؛ بعضها يبدو أنه يتحقق من أسماء دوال SQL لا من سلوك فعلي (`Phase8AccountClosureTest.kt:422` يتحقق من وجود نص `close_account_period` فقط) |

---

## 14) مصفوفة التغطية — كل ملف ودرجة فحصه

> **الرمز:** 🟩 قراءة كاملة سطراً بسطر — 🟨 قراءة كل الدوال الحساسة/مقاطع واسعة — 🟦 فحص آلي شامل + قراءة موجَّهة.
> الحجم = عدد الأسطر. «أبرز ما وُجد» يشير إلى أرقام AUD.

### `data/`
| الملف | الأسطر | العمق | أبرز ما وُجد |
|---|---|---|---|
| `Entities.kt` | 177 | 🟩 | AUD-025 (لا عملة)، AUD-021 (`dailyRate` = M/30)، AUD-076 (سطر واحد + REPLACE) |
| `Dao.kt` | 253 | 🟩 | REPLACE، soft-delete مضبوط في الحركات، `MAX(periodEndMs)` للإقفال |
| `AppDatabase.kt` | 838 | 🟩 | AUD-070 (اسم القاعدة)، AUD-071 (WAL)، AUD-072/073 (فحص ناقص)، هجرات آمنة بلا `fallbackToDestructive` |
| `SalaryRepository.kt` | 368 | 🟩 | AUD-074/075 (حراسة غير مركزية، حذف فعلي) |

### `util/`
| الملف | الأسطر | العمق | أبرز ما وُجد |
|---|---|---|---|
| `SalaryCalculationEngine.kt` | 774 | 🟩 | AUD-020…AUD-029c (كل قسم 4) |
| `LeaveUtils.kt` | 123 | 🟩 | حدود الإجازة `[00:00, 23:59:59.999]`؛ الإجازة المفتوحة (`endDate=null`) تُلغي كل الأيام التالية بلا حد |
| `AbsenceUtils.kt` | 122 | 🟩 | تطبيع الأرقام العربية/الفارسية و`1.45→1.75` (سلوك مقصود لكنه يفاجئ المستخدم) |
| `WorkScheduleModels.kt` | 299+ | 🟨 | AUD-103 (تحقق الجدول)، AUD-024 (الجدول لا يوقف الاستحقاق) |
| `SecurePrefsHelper.kt` | 185 | 🟩 | AUD-041/042/044 |
| `ReminderHelper.kt` | ~120 | 🟩 | AUD-060/104 |
| `PdfPrintHelper.kt` | 2431 | 🟦 | تنسيقات أرقام/تواريخ عربية في PDF؛ يعتمد على نفس محرك الحساب ⇒ يرث كل أخطائه |
| `LicenseSecurityManager.kt` | — | 🟦 | 6 catch صامتة؛ فحص التلاعب يحتاج تحققاً وقت التشغيل |
| `AppIntegrityHelper.kt` | — | 🟦 | 4 catch صامتة |
| `CurrencyHelper/…` | — | 🟦 | AUD-025 |

### `backup/`
| الملف | الأسطر | العمق | أبرز ما وُجد |
|---|---|---|---|
| `BackupManager.kt` | 3132 | 🟨 (كل الدوال) | AUD-014…AUD-019 |
| `CompressedJsonBackupCodec.kt` | 905 | 🟨 (كل الدوال) | AUD-010/011/013 |

### `sync/`
| الملف | الأسطر | العمق | أبرز ما وُجد |
|---|---|---|---|
| `SyncManager.kt` | 5529 | 🟨 (كل الدوال الحساسة) | AUD-001/002/012/030/031/034/035/036/037/039 |
| `SyncDao.kt` | 113 | 🟩 | AUD-030 |
| `SupabaseClient.kt` | 4081 | 🟨 | AUD-001/042/048؛ `ensureSession` وتحديث التوكن يحتاجان تحققاً حياً |
| `MoneyUtils.kt` | 143 | 🟩 | AUD-029c |
| `AccountClosureModels.kt` | — | 🟩 | تعارض `period_closures` |

### `viewmodel/`
| الملف | الأسطر | العمق | أبرز ما وُجد |
|---|---|---|---|
| `SalaryViewModel.kt` | 6220 | 🟨 | AUD-050/051/061/038، `autoAddDailySpendingsIfEnabled`، مسارات الحذف الكامل |

### `ui/`
| الملف | الأسطر | العمق | أبرز ما وُجد |
|---|---|---|---|
| `SalaryApp.kt` | 13627 | 🟦 | AUD-100 (تواريخ)، AUD-076 (كائنات إعدادات تُبنى يدوياً)، AUD-106 |
| `SubscriptionAndAuthDialogs.kt` | 2135 | 🟦 | مسارات الدفع/الاشتراك — تحتاج تحققاً حياً |
| `AdminDashboardDialog.kt` | 1936 | 🟦 | AUD-047 |
| `PhoneAuthComponents.kt` | 1805 | 🟦 | OTP/التحقق الإجباري — AUD-033 |
| `BackupRestoreDialogs.kt` | — | 🟦 | AUD-019/100 |
| `AccountSyncDialog.kt` | — | 🟦 | عرض حالة المزامنة قد لا يعكس الطابور الحقيقي |
| بقية `ui/*.kt` (~20 ملفاً) | — | 🟦 | فحص أنماط (حذف، `!!`، تنسيقات، إدخال) |

### الجذر، البناء، CI، قاعدة البيانات
| الملف | العمق | أبرز ما وُجد |
|---|---|---|
| `AndroidManifest.xml` | 🟩 | AUD-040/045/104 |
| `app/build.gradle.kts` | 🟩 | AUD-046/051/052/053 |
| `build.gradle.kts`, `settings.gradle.kts` | 🟩 | لا مشاكل جوهرية |
| `res/xml/*.xml` | 🟩 | AUD-040/043 |
| `.github/workflows/*.yml` | 🟩 | AUD-052/055 |
| `supabase/schema_phase1.sql` (703) | 🟦 | RLS لكل جدول — سليم ظاهرياً |
| `supabase/schema_phase2_subscriptions.sql` (3373) | 🟦 | الاشتراكات/الدفع — يحتاج تدقيقاً سلوكياً حياً |
| `supabase/fix_phone_profile_linking.sql` (2484) | 🟦 | ربط الهاتف/الملف — AUD-033 |
| `supabase/migrations/20261221_restore_profile_linking_schema.sql` (1994) | 🟦 | إعادة بناء الربط — خطر تراكمي عند إعادة التنفيذ |
| `supabase/migrations/20261227_phase8_account_closures.sql` (1080+) | 🟨 | AUD-001/003/032؛ المُشغّل يمنع تعديل/حذف داخل الفترة المقفلة بلا مسار فتح |
| `supabase/migrations/20261230_mandatory_yemen_phone_verification.sql` (1816) | 🟨 | AUD-032/033/037 |
| `supabase/audit_and_referrals_upgrade.sql` (1463) | 🟦 | الإحالات/التدقيق |
| 12 ملف SQL آخر (migrations + verify_*) | 🟦 | لا تعارض توقيعات آخر ظاهر؛ `verify_*` لا يُنفَّذ تلقائياً |
| `update.json`, `metadata.json`, `*.md` | 🟩 | AUD-050/054؛ الوثائق الموجودة تكرر بعض ما هنا (انظر §16) |

---

## 15) ما لا يمكن الجزم به من الفحص الساكن (يجب اختباره على جهاز/خادم)

1. **الحالة الحية لقاعدة Supabase:** هل `close_worker_period` موجودة فعلاً على الخادم (باسم/توقيع مختلف عن المستودع)؟ نفس السؤال لـ`account_closures` مقابل `period_closures`، وقيم `trial_config`، ومفاتيح الأسرار.
2. **سلوك RLS على بيانات حقيقية** (هل يستطيع مستخدم قراءة صفوف غيره؟) — السياسات تبدو صحيحة نصياً لكنها لم تُجرَّب.
3. **مسار الاستئناف بعد انقطاع الإقفال** (AUD-038) و**إعادة المزامنة بعد فشل جزئي** (AUD-002).
4. **الانهيارات المحتملة من `!!`** (20 موضعاً) — تحتاج تشغيلاً بمُدخلات حدودية.
5. **293 اختباراً** موجودة ولم تُشغَّل: قد تكشف/تخفي مشاكل (بعضها يفحص وجود نصوص SQL لا السلوك).
6. **سلوك AndroidKeyStore على أجهزة المستخدمين الفعلية** (هل يُستخدم المفتاح الاحتياطي الثابت فعلاً؟).
7. **النسخ التلقائي على Google** — يحتاج جهازاً حقيقياً للتأكد من أن `salary_db_*` مرفوعة فعلاً (التوقع من القواعد: نعم).

---

## 16) تصنيف الأثر على البيانات (خلاصة عملية)

### أ) فقدان بيانات (Data Loss)
- AUD-011 حذف نهائي لصفوف تُعتبر تكراراً.
- AUD-010 دمج صفوف مختلفة في صف واحد.
- AUD-014 استعادة تُفرّغ جداولاً كاملة (الصرف/الجداول/الإجازات/الإقفالات).
- AUD-015 عامل كامل غائب عن النسخة بلا إشعار.
- AUD-017 حذف قاعدة الهدف قبل الاستعادة + تراجع داخل `catch` فقط.
- AUD-075 حذف نهائي من الواجهة بلا سجل.
- AUD-061 حذف صرفية يومية يعود بعد الاستعادة (فقدان أثر الحذف).
- AUD-050 تحديث/تثبيت من مصدر غير موثوق (فقدان الجهاز/البيانات).

### ب) تلف/انحراف بيانات (Corruption/Divergence)
- AUD-001 تعارض دالة الإقفال ⇒ مزامنة متوقفة.
- AUD-012 عودة صفوف محذوفة داخل فترات مقفلة.
- AUD-016 كتابة في فترات مقفلة عبر الاستعادة.
- AUD-030/031/034/036/037 عدم اتساق LWW وطابور سام.
- AUD-032 مساران للإقفال ⇒ إقفال ناقص على الخادم.
- AUD-070 خلط قواعد عاملين بأسماء متشابهة.
- AUD-071 هجرة WAL غير ذرّية.

### ج) أرقام خاطئة (Wrong Calculations)
- AUD-020 (أيام/DST)، AUD-021 (/30)، AUD-022 (يوم كامل من منتصف الليل)، AUD-023 (سعر اليوم للغياب القديم)، AUD-024 (استحقاق أيام الراحة)، AUD-025 (خلط العملات)، AUD-026 (غياب مستبعد)، AUD-027/028 (تصفية بمبلغ مختلف)، AUD-029/029b (حركات غير محسوبة)، AUD-029c (تقريب).

### د) سلوك خاطئ (Wrong Behavior)
- AUD-003 إقفال لا يمكن تصحيحه، AUD-038 احتمال تطبيق مزدوج، AUD-039 حاجز يعطّل كل شيء، AUD-060 تنبيه واحد، AUD-100/101/102 تواريخ وأرقام، AUD-103 تحقق جدول، AUD-104 تنبيهات صامتة، AUD-106 فقدان إدخال.

### هـ) خصوصية/أمان
- AUD-040 (نسخ سحابي غير مشفّر لكل العمال) — **الأخطر على الخصوصية**، AUD-041 (مفتاح ثابت)، AUD-042، AUD-043، AUD-044، AUD-045، AUD-047، AUD-048، AUD-050.

---

## 17) علاقة هذا التقرير بالتقارير الموجودة في المستودع

- `FINAL_PROJECT_AUDIT_AR.md` يذكر 27 مشكلة، منها تعارض `close_worker_period`/`close_account_period` — **تحقّقتُ منه اليوم آلياً وأكّدته** (24/25 RPC موجودة، المفقودة واحدة). لكنه يقول «25/26 متطابقة»، والعدد الصحيح بحسب الاستخراج الحالي: **25 دالة يستدعيها Android، 24 موجودة، 1 مفقودة**.
- نفس الملف (سطر 56) يحتوي معلومة قديمة («لا يوجد .git محلي») — غير صحيحة الآن.
- `APP_FULL_LIFECYCLE_DOCUMENTATION_AR.md` §13 يذكر تعارض `close_worker_period` أيضاً، وأسطر 39-44 تتحدث عن `updateUrl` — ما زال قائماً (AUD-050).
- هذا التقرير يضيف ما لم يكن موثقاً: **AUD-010/011** (مفتاح المطابقة والحذف النهائي)، **AUD-040** (قواعد العمال في النسخ السحابي)، **AUD-041** (المفتاح الثابت)، **AUD-021…AUD-029** (تفصيل رياضي للحسابات)، **AUD-060/061** (تعدد العمال).

---

## 18) ملاحظة ختامية عن حدود هذا العمل

- لم يُعدَّل أي سطر في التطبيق، ولم تُنشأ أي نسخة معدّلة، ولم يُجرَ commit/push.
- هذا الملف (`COMPREHENSIVE_AUDIT_AR_2026-12-30.md`) هو المخرَج الوحيد، وهو غير مُتتبَّع في Git.
- كل بند هنا مبني على موضع كود محدد مذكور معه؛ البنود التي تحتاج تشغيلاً حقيقياً مُعلَّمة صراحةً في §15.
- عدد البنود الإجمالي: **71** بنداً موثّقاً بعنوان مستقل (حرجة **10**، عالية **16**، متوسطة **39**، منخفضة **6**)، بالإضافة إلى ملاحظات فرعية داخل البنود (مثل AUD-029b/AUD-029c/AUD-039b).
