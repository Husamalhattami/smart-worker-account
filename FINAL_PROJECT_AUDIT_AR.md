# التقرير النهائي الشامل لمراجعة مشروع «حساب العامل الذكي» (`FINAL_PROJECT_AUDIT_AR.md`)

> **تاريخ الفحص:** 29 ديسمبر 2026  
> **نطاق المراجعة:** فحص مستقل بالكامل اعتماداً على الكود الفعلي، وقاعدتي البيانات المحليتين (`AppDatabase v21` و`SyncDatabase v6`)، وملفات `supabase/` (SQL وEdge Functions)، و`admin-dashboard/index.html`، ونتائج تشغيل حزمة الاختبارات الآلية الفعلية — دون الاعتماد على ملف التوثيق السابق وحده.  
> **حالة الالتزام بشروط الفحص:** **قراءة وتحليل فقط — صفر تعديلات على كود Android أو Room أو SyncDatabase أو المعادلات المالية أو ملفات SQL أو Supabase، وصفر عمليات حذف.**

---

## الملخص التنفيذي

- **إجمالي الملفات التي جرى فحصها/جردها في نطاق المشروع:** تطبيق Android (`com.aistudio.salarycompanion.arifi`، `versionName = 1.3.3`، `versionCode = 133`، Room `AppDatabase v21`، `SyncDatabase v6`)، ملفات `supabase/` (15 ملف SQL + دالتا Edge Functions)، ولوحة الإدارة على الويب `admin-dashboard/index.html`.
- **نتيجة الاختبارات الآلية المنفذة فعلياً:** `./gradlew :app:testDebugUnitTest` → **`BUILD SUCCESSFUL in 11s`** — **`48` ملف اختبار، `272` اختباراً، `0` فشل، `0` خطأ، `0` متخطى** (تعمل ضد بيئة Robolectric ومحاكيات داخلية Fake، وليس ضد Supabase الحي).
- **إجمالي المشكلات والتعارضات والنواقص المرصودة والموثقة بالدليل:** **`27` ملاحظة**:
  - **حرجة (`Critical`):** **`5`**
  - **عالية (`High`):** **`7`**
  - **متوسطة (`Medium`):** **`9`**
  - **منخفضة (`Low`):** **`6`**
- **أخطر 5 فجوات تحتاج قراراً قبل أي تنفيذ:**
  1. تعارض دالة وجدول إقفال الفترات بين كود Android (`close_worker_period` / `worker_period_closures` / `period_closures`) وملفات SQL بالمستودع (`close_account_period` / `account_closures`).
  2. تعارض بداية ترقيم الموظفين بين المحرك المحلي (`1+`) وبين عميل Supabase والنسخ الاحتياطي وملفات SQL (`>= 101`).
  3. غياب مسار حذف الحساب والبيانات السحابية نهائياً (مخاطر متطلبات Google Play Data Safety).
  4. غياب التحقق من التوقيع/السر (`SEND_SMS_HOOK_SECRET` / `webhook-signature`) في Edge Function لبوابة الرسائل `smart-sms-gateway` (ثغرة استنزاف SMS/OTP bombing إن نُشرت دون حماية خارجية).
  5. عدم مزامنة الحقول السابقة المؤثرة على الرصيد (`priorAbsenceCount`, `priorSpendingsAmount`, `priorDrawsAmount`) ولقطات غياب الورديات (`LocalShiftSnapshotStore`) إلى Supabase، مما يؤدي لتغير صامت في رصيد العامل عند تبديل الجهاز عبر المزامنة السحابية فقط.
- **حالة التحقق الحي من Supabase:** **تعذر التحقق الحي** لعدم وجود `.env` أو `service_role` أو اتصال CLI/MCP مباشر بقاعدة بيانات Supabase الحية في هذه البيئة (وضوح تام وفق شروط الفحص).

---

## الفهرس

1. [نطاق ومنهجية الفحص والقيود الفعلية](#1-نطاق-ومنهجية-الفحص-والقيود-الفعلية)
2. [مراجعة التطبيق والأقسام والشاشات والربط الداخلي](#2-مراجعة-التطبيق-والأقسام-والشاشات-والربط-الداخلي)
3. [مراجعة الحسابات والموظفين وترقيمهم](#3-مراجعة-الحسابات-والموظفين-وترقيمهم)
4. [مراجعة جميع العمليات والمعادلات المالية وكشوف الحساب](#4-مراجعة-جميع-العمليات-والمعادلات-المالية-وكشوف-الحساب)
5. [مراجعة Supabase وEdge Functions ولوحة الإدارة](#5-مراجعة-supabase-وedge-functions-ولوحة-الإدارة)
6. [مراجعة التوافق بين Android وRoom v21 وSyncDatabase v6 وSQL والنسخ الاحتياطية](#6-مراجعة-التوافق-بين-android-وroom-v21-وsyncdatabase-v6-وsql-والنسخ-الاحتياطية)
7. [مراجعة الأمان وحماية البيانات والنسخ الاحتياطي التلقائي](#7-مراجعة-الأمان-وحماية-البيانات-والنسخ-الاحتياطي-التلقائي)
8. [مراجعة دورة الاشتراك والتجربة المجانية والاستخدام الكاملة](#8-مراجعة-دورة-الاشتراك-والتجربة-المجانية-والاستخدام-الكاملة)
9. [الجدول الموحد لجميع المشاكل والنواقص والتعارضات (27 ملاحظة)](#9-الجدول-الموحد-لجميع-المشاكل-والنواقص-والتعارضات-27-ملاحظة)
10. [جدول جميع الوظائف التي جرى اختبارها/فحصها ونتائجها الفعلية](#10-جدول-جميع-الوظائف-التي-جرى-اختبارهافحصها-ونتائجها-الفعلية)
11. [مخطط المشكلات والعلاقات والاعتماديات بينها (Mermaid)](#11-مخطط-المشكلات-والعلاقات-والاعتماديات-بينها-mermaid)
12. [خطة الإصلاح الشاملة المرتبة حسب الأولوية والمخاطر](#12-خطة-الإصلاح-الشاملة-المرتبة-حسب-الأولوية-والمخاطر)
13. [قائمة التغييرات المطلوبة موزعة على التطبيق وقاعدة البيانات والسحابة](#13-قائمة-التغييرات-المطلوبة-موزعة-على-التطبيق-وقاعدة-البيانات-والسحابة)

---

## 1. نطاق ومنهجية الفحص والقيود الفعلية

| البند | الحالة الفعلية في بيئة الفحص |
|---|---|
| ملفات المشروع المحلية (`app/`, `supabase/`, `admin-dashboard/`) | **مفحوصة مباشرة من القرص** (قراءة وتحليل + `grep` شامل) |
| مخططات Room المصدّرة (`app/schemas/`) | **مفحوصة وموجودة:** `AppDatabase`: `16/17/20/21.json` — `SyncDatabase`: `4/5/6.json` |
| اختبارات JVM/Robolectric الآلية | **نُفذت فعلياً:** `./gradlew :app:testDebugUnitTest --no-daemon` |
| ملف `.env` المحلي | **غير موجود** (يوجد `.env.example` فقط بقيم `GEMINI_API_KEY`, `SUPABASE_PUBLISHABLE_KEY`, `GOOGLE_WEB_CLIENT_ID`) |
| الاتصال الحي بقاعدة Supabase الحية / Dashboard | **تعذر التحقق الحي:** لا تتوفر صلاحية `service_role` أو جلسة Supabase CLI أو اتصال SQL مباشر، وممنوع تنفيذ أي SQL |
| محاكي Android / ADB / جهاز فعلي | **غير متاح:** لم يُختبر العرض البصري الفعلي أو الطباعة الفيزيائية أو بوابة SMS أو Google OAuth الحقيقية أو إعلانات AdMob الحية |
| مستودع `.git` محلي | **غير موجود** داخل بيئة العمل؛ الرفع إلى GitHub يتم عبر زر **GitHub** في AI Studio |

---

## 2. مراجعة التطبيق والأقسام والشاشات والربط الداخلي

تم التحقق من هيكل التطبيق عبر ملفات `app/src/main/java/com/example/`:
- **الطبقة الرئيسية:** `MainActivity.kt`، `MainApplication.kt` (يهيئ `SalaryRepository`، ثم `SyncManager.ensureInitializedOffline`، ثم `AdMobManager.setAdsDisabled`/`init`، ثم جدولة `SyncScheduler`).
- **إدارة الحالة والربط:** `SalaryViewModel.kt` (6,070 سطراً) يربط بين `SalaryRepository` / `AppDatabase` وبين `SyncManager` وبين المخازن المحلية في `SharedPreferences` (`EmployeeRegistryManager`, `CompanySettingsStore`, `LocalWorkScheduleStore`, `LocalShiftStore`, `LocalShiftSnapshotStore`, `DailyReportApprovalStore`, `GuestTrialManager`).
- **الواجهات الرئيسية (`ui/`):**
  - `SalaryApp.kt` (12,801 سطراً — الواجهة الرئيسية، سجل العمليات، التقارير، معاينة كشف الحساب، إدارة الموظفين، الإعدادات، نافذة النسخ الاحتياطي، وغيرها).
  - `OnboardingAndEnterpriseUi.kt` (اختيار نوع الحساب، إعدادات المؤسسة، التجربة المجانية).
  - `SubscriptionAndAuthDialogs.kt` (تسجيل الدخول، إنشاء الحساب، رمز الإحالة، موافقة التواصل `comm_marketing_consent`، الاشتراكات والدفع اليدوي).
  - `PhoneAuthComponents.kt` (OTP والتحقق من الهاتف وربطه).
  - `AccountSyncDialog.kt` (إدارة الحساب السحابي والمزامنة).
  - `BackupRestoreDialogs.kt` (النسخ الاحتياطي/الاستعادة المحلية والسحابية JSON.GZ وSQLite).
  - `WorkShiftManagementDialog.kt` (إدارة الورديات وتوزيع الساعات).
  - لوحة الأدمن داخل التطبيق (`AdminDashboardDialog.kt`, `AdminDashboardSubDialogs.kt`, `AdminReferralsTab.kt`, `AdminReferralRewardModal.kt`, `AdminWorkerAccountsTab.kt`).
- **أبرز خلل ربط داخلي مرصود:**
  - `StatementPreviewDialog` (`SalaryApp.kt:1258-1301`) **مفصول عن الفلاتر** المختارة من شاشة خيارات PDF عند المشاركة (`onShare`) وعند الطباعة (`onPrint`).
  - زر `approveDailyReport` (`SalaryViewModel.kt:457-466`) **يوحي بترحيل المستحقات** بينما يقتصر على حفظ التاريخ في `SharedPreferences`.
  - إعدادات التواصل والتسويق `comm_marketing_consent` (`SubscriptionAndAuthDialogs.kt:464, 488-489`) **غير مرتبطة لا بالمزامنة ولا بالنسخ الاحتياطي**.
  - جداول الدوام الأسبوعية (`weekly_work_schedules`) والورديات (`WorkShift`) **مفصولة عن طبقة المزامنة السحابية** (`SyncManager.kt`).

---

## 3. مراجعة الحسابات والموظفين وترقيمهم

| المحور | الحالة الفعلية في الكود | ملاحظة/خطر |
|---|---|---|
| الفصل بين الحساب الفردي `INDIVIDUAL` والمؤسسة `ENTERPRISE` | مفعل في `AccountTier`، `CompanySettingsStore`، `LocalWorkScheduleStore`، `LocalShiftStore`، ومقيد بعدد عمال لكل فئة (`1` فردي مقابل `3` افتراضياً للمؤسسة في التجربة). | يوجد تعارض في نطاق الترقيم عند النسخ/المزامنة (انظر **AUD-H01**). |
| بداية ترقيم الموظفين | `EmployeeRegistryManager.kt:15` يستخدم **`FIRST_EMPLOYEE_NUMBER = 1`** مع دعم الأرقام القديمة **`101+`** (`LEGACY_FIRST_EMPLOYEE_NUMBER = 101`). | **تعارض حرج (`AUD-C02`):** الخادم وعميل Supabase والنسخ الاحتياطي لا يزالون يفرضون `>= 101`! |
| منع التكرار وإعادة الاستخدام | `EmployeeRegistryManager.kt` يحتفظ بـ `usedNumbers` حتى بعد الحذف/الأرشفة، و`checkCanDeleteWorker` يمنع حذف أي موظف مرتبط بسجلات مالية/تشغيلية. | سليم منطقياً داخل النطاق الواحد، **لكن** `BackupManager.kt:565-566, 1908-1912, 1967-1971` و`SyncManager.kt:3587-3592, 3633-3637` يستدعيانه **دون تمرير `scope`** (`AUD-H01`). |
| ثبات الرقم الوظيفي بعد الحفظ | محلياً عبر `allocateOrGetLockedNumber` (`EmployeeRegistryManager.kt:175-182`) وسحابياً عبر trigger `trg_worker_accounts_lock_emp_number` (`20261225_...sql:68-96`). | جيد للأرقام `>= 101`، **لكن** Trigger الخادم لا يقفل ولا يزامن الأرقام `1..100` (`AUD-C02`). |
| إعادة التسمية وحماية الربط السحابي | `EmployeeRegistryManager.recordSyncKeyAlias` / `resolveSyncKey` يحافظان على `local_worker_key` الأصلي عبر التسميات المتسلسلة، و`LocalShiftSnapshotStore.renameWorkerKey` ينقل لقطات الورديات. | متماسك محلياً. |
| اسم ملف قاعدة بيانات الموظف | `AppDatabase.kt:407` يستخدم `trim().lowercase().replace("\\s+".toRegex(), "_")`. | **خطر تصادم (`AUD-M07`):** `"محمد علي"` و`"محمد_علي"` يتحولان إلى نفس الملف `salary_db_محمد_علي`. |
| بيانات المؤسسة (`CompanySettings`) | منفصلة عن `SalarySettings` في `CompanySettingsStore` وجدول `public.company_settings` مع دمج LWW. | `toSyncPayloadJson()` (`CompanyAndTrialModels.kt:49-59`) لا يرسل `work_schedules_json` (`AUD-H07`). |

---

## 4. مراجعة جميع العمليات والمعادلات المالية وكشوف الحساب

تم فحص `SalaryCalculationEngine.kt` و`WorkShiftModels.kt` و`LeaveUtils.kt` و`SalaryViewModel.kt` و`SalaryApp.kt` و`PdfPrintHelper.kt` مباشرة:

| العملية / المعادلة | ما يفعله الكود فعلياً | النتيجة / الملاحظات |
|---|---|---|
| اليومي / الشهري (`MONTHLY`) | `dailyRate = monthlySalary / 30.0` (أو من آخر `SalaryHistory` سارٍ <= تاريخ اليوم). `elapsedDays` من `startWorkDate` حتى `min(today, stopWorkDate)`. | يُستبعد يوم الإجازة من الأجر ومن الغياب (`LeaveUtils.isDayInLeave`). |
| فصل مستحقات اليوم الحالي (التدوير التلقائي) | الأيام السابقة (`< todayMidnightMs`) تدخل في `accumulatedEarned` و`netBalance`. اليوم الحالي (`== todayMidnightMs`) يبقى في `todayPendingEarned` حتى انتقال التاريخ. | واضح ومنضبط في `calculateSalaryMetrics` و`calculateWorkerBalanceBreakdownAtCutoff`. |
| أجور القطعة (`PIECE`) | `accumulatedEarned = sum(PIECE_WORK.amount)` للأيام السابقة؛ `todayPendingEarned` لليوم الحالي؛ لا يُحتسب أجر ثابت ولا خصم غياب. | سليم ومغطى باختبارات الوحدة. |
| الصرفيات والسحبيات والإيداعات | `isSpendingDeductedFromSalary == true`: `net = accumulatedEarned + opening + deposits - spendings - draws`. وإن كان `false`: تُستبعد `spendings` من الخصم من الراتب. | **تباين حرج عند المزامنة (`AUD-C05`):** الحقول `priorSpendingsAmount`, `priorDrawsAmount`, `priorAbsenceCount` لا تُزامن سحابياً! |
| الغياب دون وردية (`withSpending = false`) | مستبعد صراحة من الحساب عبر `!(it.type == "ABSENCE" && !it.withSpending && !shiftSnapshots.containsKey(it.clientUuid))` (`SalaryCalculationEngine.kt:166`). | **تباين سلوكي/تجربة مستخدم (`AUD-M04`):** غياب الوردية يخصم الراتب دائماً حتى مع `withSpending = false` (`WorkShiftModels.kt:303`)، ما يخلق تعارضاً دلالياً بين «بدون صرفة» و«لا يُخصم». |
| الغياب المرتبط بالورديات (`ShiftAbsenceSnapshot`) | يعتمد كلياً على لقطة تاريخية محفوظة في `SharedPreferences` (`LocalShiftSnapshotStore`) ومفهرسة بـ `tx.clientUuid`. | **خلل خطير بين الأجهزة (`AUD-C05`):** إذا استعاد المستخدم حسابه من Supabase (دون JSON.GZ)، تُفقد `shiftSnapshots` فيُعامل غياب الوردية بـ `withSpending=false` كأنه **غير مخصوم** مما يضخّم الرصيد! |
| دالة `adjustedAutoDailySpendingForDay` | `WorkShiftModels.kt:417-422`: كلا فرعي `if (isSpendingDeductedFromSalary)` و`else` يعيدان نفس المعادلة `baseDailySpending * (1.0 - fraction)`. | منطق مكرر يحتاج مراجعة/تنظيف (`AUD-L04`). |
| الإجازات (`LeaveUtils`) | الإجازة المفتوحة (`endDate == null`) تشمل كل يوم `>= startDate`. تُستثنى من الأجر والغياب. | سليم. |
| اعتماد التقارير اليومية (`approveDailyReport`) | `SalaryViewModel.kt:457-466`: يحفظ التاريخ فقط في `DailyReportApprovalStore` (`SharedPreferences`)؛ **لا يُنشئ أي قيد مالي ولا يُقفل اليوم ولا يُزامن سحابياً**. | **ملاحظة متوسطة (`AUD-M01`):** رسالة الواجهة تقول «وترحيل مستحقات اليوم مرة واحدة فقط» رغم عدم حدوث ترحيل مالي فعلي. |
| إقفال الفترات والتسويات (`performAccountClosure`) | يحسب `computeSettlementPlan` وينشئ `SETTLEMENT` و`AccountClosure` و`OPENING_BALANCE` أول مرة. `computeSettlementRepairs` يحترم الفترات المقفلة (`lockedClosureUuid` أو `<= latestLockedCutoffMs`). | **خطأ لقطة (`AUD-M03`):** `SalaryViewModel.kt:571` يحسب `absenceDeductionTotal = maxOf(0.0, breakdown.totalDeductions - spendingTotal - drawTotal)` رغم اختلاف معنى `totalDeductions` عندما `isSpendingDeductedFromSalary == false` أو `baseOpening < 0`! بالإضافة إلى **التعارض الحرج مع السحابة (`AUD-C01`)**. |
| فروق طفيفة في حدود الفترة والغياب السابق | `calculateSalaryMetrics` يستخدم `activePeriodStart` لحظياً إذا بدأ الدوام بوقت غير منتصف الليل (`:146`) ويضرب `priorAbsenceCount * currentDayScheduledHours * currentHourlyRate` (`:251-255`)، بينما دوال التسوية والقطع تستخدم `startOfDayMs` و`priorAbsenceCount * currentDailyRate`. | فروق تقريب/حدود بسيطة (`AUD-L05`). |
| معاينة كشف الحساب والطباعة والمشاركة | `PdfPrintHelper.kt` يهرّب مدخلات HTML عبر `escapeHtml(...)` (آمن من حقن HTML). **لكن** `StatementPreviewDialog` (`SalaryApp.kt:1262-1299`) يُسقط الفلاتر والسجلات عند `onShare` ويُعيد ضبطها لقيم ثابتة (`null`/`ALL`/`AFTER_EACH_TX`) عند `onPrint`. | **خلل عالٍ (`AUD-H02`).** |

---

## 5. مراجعة Supabase وEdge Functions ولوحة الإدارة

> **تنويه:** ما يلي تم التحقق منه من ملفات `supabase/` و`SupabaseClient.kt` و`admin-dashboard/index.html`. **أما حالة الخادم الحي (الجداول الفعلية، قيم `trial_config` الحية، الأسرار المنشورة، وسياسات RLS المطبقة حالياً) فتعذّر التحقق منها حياً لعدم توفر صلاحية وصول لخادم Supabase.**

### أ) الجداول المعرفة في ملفات SQL بالمستودع (25 جدولاً)
`access_grants`, `account_closures`, `admin_actions`, `company_settings`, `company_work_schedules`, `devices`, `install_events`, `payments`, `profile_auth_identities`, `profile_link_challenges`, `profiles`, `referrals`, `reward_sms_requests`, `subscription_plans`, `subscriptions`, `sync_events`, `trial_config`, `trial_install_registry`, `worker_accounts`, `worker_currencies`, `worker_leaves`, `worker_piece_types`, `worker_salary_histories`, `worker_spending_histories`, `worker_transactions`.

### ب) دوال RPC المستدعاة من Android (`26` استدعاءً، `25` موجودة في `supabase/` و`1` مفقودة!)
- **موجودة في SQL بالمستودع (25):** `link_current_auth_phone_identity`, `create_phone_link_challenge`, `complete_phone_link_challenge`, `bootstrap_offline_account`, `process_sync_batch`, `fetch_account_status`, `pull_user_cloud_data`, `allocate_employee_number`, `claim_or_check_guest_trial`, `link_guest_trial_install_to_profile`, `create_checkout_payment`, `submit_manual_payment_request`, `ensure_current_profile`, `is_current_admin`, `admin_get_dashboard_snapshot`, `admin_update_user_access`, `admin_manual_activate_subscription`, `admin_manage_plan`, `admin_update_trial_config`, `admin_review_payment`, `admin_set_worker_suspended`, `admin_update_user_tier`, `grant_referral_reward`, `admin_retry_reward_sms`, `record_cloud_backup_metadata`.
- **مفقودة تماماً من ملفات SQL بالمستودع (1):** **`close_worker_period`** (`0` ملفات!) — بينما يوجد `close_account_period` في `20261227_phase8_account_closures.sql`.
- **مفقودة كلياً في التطبيق وSQL معاً:** أي دالة لحذف الحساب السحابي نهائياً (`delete_account` / حذف ذاتي للمستخدم).

### ج) Edge Functions (`supabase/functions/`)
1. **`smart-sms-gateway/index.ts`:**
   - **ثغرة حرجة (`AUD-C04`):** رغم وجود تعليق `SEND_SMS_HOOK_SECRET (optional)` وتضمين `webhook-signature` في ترويسة CORS، **لا يوجد أي تحقق من توقيع أو سر الطلب** داخل الدالة! أي طلب POST يحتوي `{ phone, otp }` يُمرَّر مباشرة إلى `SMART_SMS_GATEWAY_URL` باستخدام `SMART_SMS_GATEWAY_API_KEY`.
   - **إيجابي:** يدعم حالات `signup/login/recovery` وكذلك `phone_change` (`user.new_phone`).
2. **`payment-webhook/index.ts`:**
   - **إيجابي:** يرفض الطلبات عند غياب `PAYMENT_WEBHOOK_SECRET` ويتحقق من `HMAC-SHA256` قبل استدعاء `apply_verified_payment`.
   - **ملاحظة متوسطة (`AUD-M09`):** المقارنة بالسطر `:27` (`===`) ليست ثابتة الزمن (`timingSafeEqual`)، ويُعلن `stripe-signature` في CORS دون معالجته (يقرأ `x-webhook-signature` فقط).

### د) لوحة الإدارة على الويب (`admin-dashboard/index.html`)
- **إيجابي:** تستخدم `escHtml(...)` عند حقن بيانات المستخدمين والباقات والمدفوعات وسجل الإجراءات داخل `innerHTML` (لا توجد ثغرة XSS واضحة في العرض المجدول).
- **فجوات (`AUD-M05` و`AUD-L03`):** تفتقر لتبويب/دعم الإحالات (`referrals`, `reward_sms_requests`)، وإعدادات التجربة المجانية الجديدة (`individual_max_workers`, `enterprise_max_workers`, `guest_trial_days`, `guest_trial_operations_limit`)، وعرض الإقفالات وجداول الدوام، كما تستدعي CDN لـ `supabase-js@2` دون وسم SRI `integrity`.

### هـ) موافقة التواصل والرسائل
- `SubscriptionAndAuthDialogs.kt:464, 488-489` يحفظ خيار `comm_marketing_consent` و`comm_consent_updated_at` **محلياً فقط في `authPrefs`**. لا يوجد عمود أو RPC في `supabase/` ولا حقل في JSON.GZ (`AUD-M02`).

---

## 6. مراجعة التوافق بين Android وRoom v21 وSyncDatabase v6 وSQL والنسخ الاحتياطية

### مصفوفة التوافق والتحقق من التعارضات الخمسة الرئيسية

| # | بند التعارض | كود Android | Room v21 / SyncDB v6 | ملفات SQL بالمشروع | النسخة الاحتياطية `JSON.GZ` | Supabase الحي |
|---|---|---|---|---|---|---|
| 1 | **إقفال الفترات** | `SupabaseClient:2753` يستدعي `close_worker_period` ويفضل `period_closures` | `account_closures` + `lockedClosureUuid` | `account_closures` + `close_account_period` (مُعلّمة بعدم التنفيذ قبل المراجعة) | مشمولة عبر `accountClosures` | **تعذر التحقق الحي** (معلق في الكود باسم `worker_period_closures`) |
| 2 | **ترقيم الموظفين** | `EmployeeRegistryManager` يبدأ من `1`؛ **لكن** `SupabaseClient:2654,2658` يشترط `>= 101` | `employeeNumber` (`0` = غير مسند، التعليق يقول `>= 101`) | `DEFAULT 101`، الفهرس/Trigger/`allocate_employee_number` تشترط `>= 101` | **يجبر** `nextEmployeeNumber.coerceAtLeast(101)` | **تعذر التحقق الحي** |
| 3 | **حذف الحساب السحابي** | **غير موجود** (لا شاشة ولا استدعاء) | لا ينطبق | **غير موجود** | غير منطبق | **تعذر التحقق الحي** |
| 4 | **إعدادات التجربة المجانية** | `CompanyAndTrialModels:94-95` = **5 أيام / 20 عملية**؛ `SupabaseClient:105-106` = **5 / 20** | `SyncEntities:21` = **20 عملية**؛ `SyncDatabase:46` (`MIGRATION_1_2`) = **150 عملية** | `schema_phase2_subscriptions.sql` = **30 يوماً / 150 عملية** (مع fallback **15 يوماً** بسطري `:3177,3329`)؛ `20261225_...sql` = **7 أيام / 150 عملية** | غير مضمنة | **تعذر التحقق الحي** |
| 5 | **حقول محلية لا تُزامن سحابياً** | `priorAbsenceCount`, `priorSpendingsAmount`, `priorDrawsAmount`, `autoAddDailySpending`, `voiceNotePath`, `LocalShiftStore`, `LocalShiftSnapshotStore`, `LocalWorkScheduleStore`, `DailyReportApprovalStore`, `comm_marketing_consent` | `prior*`, `autoAddDailySpending`, `weekly_work_schedules`, `voiceNotePath` في Room v21؛ الورديات واللقطات والاعتمادات والموافقة في `SharedPreferences` فقط | لا توجد أعمدة لـ `prior*` أو الورديات/اللقطات أو الاعتمادات أو `comm_marketing_consent`؛ `company_work_schedules` موجود في SQL دون استخدامه من `SyncManager` | تشمل `prior*` و`schedules` و`shifts` و`snapshots` و`approvedReportDays`؛ **تفتقد** الصوتيات الفعلية و`comm_marketing_consent` | **تعذر التحقق الحي** |

---

## 7. مراجعة الأمان وحماية البيانات والنسخ الاحتياطي التلقائي

- **عزل بيانات المستخدمين (RLS):** الجداول المفحوصة (`company_settings`, `company_work_schedules`, `account_closures`, `worker_accounts`) تفعل RLS وتتحقق من ملكية الملف عبر `profiles.auth_user_id = auth.uid()` (+ `profile_auth_identities`). **تعذر التحقق الحي** من سياسات الجداول الأخرى المطبقة على الخادم الفعلي.
- **حماية رمز القفل (`securityPin`):** يتم تجزئة الرمز بـ PBKDF2-HMAC-SHA256 مع salt عشوائي (`SecurePrefsHelper.kt:69-85`) ومقارنته بزمن ثابت (`MessageDigest.isEqual`). **ملاحظة منخفضة (`AUD-L02`):** عدد التكرارات `12,000` أقل من التوصيات الحديثة.
- **تشفير الجلسات وختم الترخيص (`LicenseSecurityManager.kt`):** يستخدم Android Keystore (AES-GCM وHMAC-SHA256) وكشف إرجاع الساعة (`isClockRewindDetected`). **ملاحظتان:**
  - **عالية (`AUD-H06`):** ملفات `backup_rules.xml` و`data_extraction_rules.xml` لا تستثني `license_integrity_seal_v1.xml` ولا قواعد بيانات الموظفين `salary_db_*`. استعادة الختم على جهاز جديد دون مفتاح Keystore القديم تتسبب في وسم الحساب خطأً بأنه متلاعب به (`isLicenseTampered == true`)!
  - **منخفضة (`AUD-L01`):** وجود مفاتيح JVM احتياطية ثابتة عند فشل Keystore (`SecurePrefsHelper.kt:151-155`, `LicenseSecurityManager.kt:334-338`).
- **الإعدادات والأسرار (`app/build.gradle.kts`):**
  - `SUPABASE_PUBLISHABLE_KEY` له قيمة افتراضية مضمنة بالكود (`:27`) — مفتاح عام (`publishable/anon`) وليس `service_role`، لكن يُستحسن نقله حصراً لـ Secrets/CI (`AUD-M08`).
  - `isMinifyEnabled = false` في بناء `release` (`:64`) يزيد حجم التطبيق وسهولة الهندسة العكسية (`AUD-M08`).
  - `GOOGLE_WEB_CLIENT_ID` يعود فارغاً `""` عند غياب `.env` مما يعطل تسجيل الدخول الأصلي عبر Google Credential Manager في بناءات بدون متغير البيئة.
- **الإعلانات (`AdMobManager.kt`):** معرف التطبيق إنتاجي، **لكن** معرفات الوحدات الإعلانية (`BANNER_ID`, `INTERSTITIAL_ID`, `REWARDED_ID` بالأسطر `61-63`) هي **معرفات الاختبار الرسمية من Google (`3940256099942544`)** رغم التعليق الذي يصفها بـ «الحقيقية الرسمية» (`AUD-H05`).
- **منع التكرار عند إعادة المحاولة (Idempotency):**
  - العمليات المالية تستخدم `clientUuid` فريداً مع فهرس UNIQUE في Room وSupabase.
  - الإقفالات تستخدم UUID حتمياً (`deterministicClosureUuid`) و`insertIfAbsent`.
  - احتساب عمليات الضيف يستخدم `recordGuestOperationOnce` بمفتاح فريد.
- **سلامة البيانات عند التصدير:** `AppDatabase.exportDatabaseSnapshotAtomic` (`AppDatabase.kt:826-827`) يغلق قاعدة البيانات النشطة بعد `checkpoint` ما قد يتعارض مع مراقبي Flow النشطين (`AUD-M06`).

---

## 8. مراجعة دورة الاشتراك والتجربة المجانية والاستخدام الكاملة

1. **التثبيت وأول فتح:** تهيئة حساب أوفلاين (`MainApplication.kt:32`) → شاشة Onboarding لاختيار `INDIVIDUAL` أو `ENTERPRISE` (`GuestTrialManager`) → قفل النوع بمجرد بدء التجربة لمنع التحايل.
2. **التجربة المجانية ومكافحة إعادة التثبيت:**
   - محلياً: `GuestTrialManager` يولّد `installIdHash` (SHA-256 من `ANDROID_ID`) ويخزنه محلياً، ويعدّ العمليات لمرة واحدة، مع إقفال النوع.
   - سحابياً: `claim_or_check_guest_trial` و`link_guest_trial_install_to_profile` يربطان الجهاز بـ `trial_install_registry`.
   - **المشكلة:** القيم الافتراضية للمدة والعمليات غير موحدة بين الكود والترحيلات (**5 / 7 / 15 / 30 يوماً** و**20 / 150 عملية** — `AUD-H03`).
3. **الترقية والاشتراك والدفع:** إنشاء طلب دفع (`create_checkout_payment` أو `submit_manual_payment_request`) → مراجعة أدمن (`admin_review_payment`) أو webhook (`payment-webhook` → `apply_verified_payment`).
4. **انتهاء الاشتراك ووضع القراءة فقط:** يُفرض عبر `canWrite = false` (في `LocalAccountEntity` و`fetch_account_status` و`process_sync_batch`) مع منع الإقفال والتعديلات المالية، بينما تبقى القراءة والتصدير متاحة.
5. **تغيير الجهاز / تسجيل الخروج / الاستعادة:**
   - عند الاستعادة عبر **ملف `JSON.GZ` الكامل**: تُستعاد العمليات، الإقفالات، الورديات، لقطات الورديات، جداول الدوام، واعتمادات التقارير اليومية — **باستثناء** الملفات الصوتية الفعلية و`comm_marketing_consent`، مع قفز العداد إلى `101` (`AUD-C02`) وضياع فصل `scope` (`AUD-H01`).
   - عند الاستعادة عبر **مزامنة Supabase فقط (دون JSON.GZ)**: تُفقد `prior*` (`AUD-C05`)، والورديات ولقطاتها وجداول الدوام (`AUD-H07` و`AUD-C05`)، واعتمادات التقارير اليومية (`AUD-M01`)، وملفات الصوت (`AUD-H04`).
   - عند استعادة **Android Auto Backup**: خطر تعطّل فحص الترخيص بسبب عدم استثناء `license_integrity_seal_v1.xml` (`AUD-H06`).

---

## 9. الجدول الموحد لجميع المشاكل والنواقص والتعارضات (27 ملاحظة)

| المعرف | الخطورة | العنوان | الموقع الدقيق | السبب الجذري | الأثر | حالة التحقق |
|---|---|---|---|---|---|---|
| **AUD-C01** | **حرجة** | تعارض دالة وجدول إقفال الفترات | `SupabaseClient.kt:2600,2753`, `AccountClosureModels.kt:15-16`, `20261227_phase8_account_closures.sql:39,215,1080` | التطبيق يستدعي `close_worker_period` ويتوقع `period_closures` بينما SQL المستودع يعرّف `close_account_period` و`account_closures` | فشل مزامنة إقفال الفترات أو انحراف المخطط عند إعادة بناء الخادم من SQL المستودع | **متحقق فعلياً من الكود** (الحالة الحية: تعذر التحقق) |
| **AUD-C02** | **حرجة** | تعارض بداية ترقيم الموظفين (`1+` مقابل `>=101`) | `EmployeeRegistryManager.kt:15`, `SupabaseClient.kt:2654,2658`, `CompressedJsonBackupCodec.kt:64,127`, `20261225_...sql:53,65,74,160` | تحديث المحرك المحلي إلى `1+` دون تحديث عميل Supabase وملفات SQL والنسخ الاحتياطي | رفض أرقام `1..100` سحابياً وقفز العداد تلقائياً إلى `101` بعد النسخ/الاستعادة | **متحقق فعلياً من الكود** |
| **AUD-C03** | **حرجة** | غياب مسار حذف الحساب والبيانات السحابية نهائياً | `app/src/main/`, `supabase/`, `admin-dashboard/` (صفر نتائج) | لم يُصمم تدفق UI أو RPC لحذف الحساب ذاتياً | مخالفة سياسة حذف الحساب في Google Play وغياب حق المستخدم في محو بياناته | **متحقق فعلياً من الكود** |
| **AUD-C04** | **حرجة** | غياب التحقق من التوقيع/السر في `smart-sms-gateway` | `supabase/functions/smart-sms-gateway/index.ts:4,30-95` | `SEND_SMS_HOOK_SECRET` موصوف كاختياري ولا يُفحص إطلاقاً | استغلال البوابة لإرسال رسائل OTP عشوائية واستنزاف الرصيد إذا نُشرت دون حماية خارجية | **متحقق فعلياً من الكود** (إعدادات النشر الحية: تعذر التحقق) |
| **AUD-C05** | **حرجة** | تغير صامت في الرصيد عند تبديل الجهاز بالمزامنة السحابية فقط | `SyncManager.kt:3596-3616,5311-5332`, `WorkShiftModels.kt:612`, `SalaryCalculationEngine.kt:166` | عدم مزامنة `priorAbsenceCount`, `priorSpendingsAmount`, `priorDrawsAmount` ولقطات `LocalShiftSnapshotStore` | اختلاف رصيد العامل بين جهازين وتجاهل خصم غياب الوردية بـ `withSpending=false` | **متحقق فعلياً من الكود** |
| **AUD-H01** | عالية | إسقاط معامل `scope` في النسخ الاحتياطي والمزامنة للترقيم | `BackupManager.kt:565-566,1908-1912,1967-1971`, `SyncManager.kt:3587-3592,3633-3637` | استدعاءات `EmployeeRegistryManager` بدون تمرير `scope` | تداخل سجل الأرقام بين الحساب الفردي والمؤسسات أو ضياع العزل | **متحقق فعلياً من الكود** |
| **AUD-H02** | عالية | `StatementPreviewDialog` يُسقط الفلاتر والسجلات عند المشاركة والطباعة | `SalaryApp.kt:1262-1299` | تمرير قيم ثابتة في `onPrint` وإغفال المعاملات في `onShare` | كشف حساب مطبوع/مشارك لا يطابق المعاينة المعروضة للمستخدم | **متحقق فعلياً من الكود** |
| **AUD-H03** | عالية | تضارب إعدادات التجربة المجانية عبر 6 مواضع (`30/15/7/5` أيام، `150/20` عملية) | `schema_phase2_subscriptions.sql:74-78,3177,3329`, `20261225_...sql:275-289`, `CompanyAndTrialModels.kt:91-96`, `SupabaseClient.kt:103-112`, `SyncDatabase.kt:46`, `SyncEntities.kt:21` | غياب مصدر واحد موحد للقيم الافتراضية عبر الترحيلات والعميل | تجربة مستخدم غير متسقة وتفاوت مدة/حد التجربة بين الأوفلاين والخادم | **متحقق فعلياً من الكود** |
| **AUD-H04** | عالية | التسجيلات الصوتية غير مرفوعة ولا مضمنة في النسخة الاحتياطية | `CompressedJsonBackupCodec.kt:194`, `SyncManager.kt:3748`, `BackupManager.kt:2349,2592` | حفظ المسار المحلي فقط وتصفره المزامنة إلى `null` | ضياع جميع الملاحظات الصوتية عند تغيير الهاتف أو استعادة النسخة | **متحقق فعلياً من الكود** |
| **AUD-H05** | عالية | معرفات وحدات إعلانات AdMob اختبارية في كود الإنتاج | `AdMobManager.kt:61-63` | بقاء معرفات `3940256099942544` رغم تعليق «الحقيقية الرسمية» | عدم تحقيق عائد إعلاني فعلي وخلط بيئة الاختبار بالإنتاج | **متحقق فعلياً من الكود** |
| **AUD-H06** | عالية | عدم استثناء `license_integrity_seal_v1.xml` و`salary_db_*` من Auto Backup | `res/xml/backup_rules.xml`, `res/xml/data_extraction_rules.xml`, `LicenseSecurityManager.kt:28,82` | إضافة ملفات جديدة دون تحديث قواعد النسخ الاحتياطي لنظام Android | وسم كاذب بالتلاعب بالترخيص عند الانتقال لجهاز جديد ونسخ جزئي غير متسق لـ `salary_db_*` | **متحقق فعلياً من الكود** |
| **AUD-H07** | عالية | عدم مزامنة جداول الدوام الأسبوعية والورديات سحابياً | `CompanyAndTrialModels.kt:49-59`, `SalaryViewModel.kt`, `SyncManager.kt` | حفظها في `SharedPreferences` وإغفال `work_schedules_json` من `toSyncPayloadJson()` | ضياع جداول الدوام والورديات عند المزامنة على جهاز جديد رغم وجود جدول `company_work_schedules` في SQL | **متحقق فعلياً من الكود** |
| **AUD-M01** | متوسطة | اعتماد التقرير اليومي لا يرحّل مستحقات ولا يُزامن سحابياً | `SalaryViewModel.kt:457-466` | تسجيل التاريخ محلياً في `DailyReportApprovalStore` فقط | مضلل نصياً («وترحيل مستحقات اليوم») وتُفقد الاعتمادات خارج JSON.GZ | **متحقق فعلياً من الكود** |
| **AUD-M02** | متوسطة | عدم مزامنة أو نسخ موافقة التواصل `comm_marketing_consent` | `SubscriptionAndAuthDialogs.kt:464,488-489` | حفظها في `authPrefs` فقط دون حقل خادم أو نسخة احتياطية | فقدان سجل موافقة المستخدم القانوني عند تغيير الجهاز أو حذف التطبيق | **متحقق فعلياً من الكود** |
| **AUD-M03** | متوسطة | خطأ حساب `absenceDeductionTotal` في سجل `AccountClosure` | `SalaryViewModel.kt:571` | طرح `spendingTotal` دائماً من `totalDeductions` مع إهمال `isSpendingDeductedFromSalary` و`baseOpening < 0` | قيمة إحصائية خاطئة في لقطة الإقفال عند إيقاف خصم الصرفة أو وجود رصيد افتتاحي سالب | **متحقق فعلياً من الكود** |
| **AUD-M04** | متوسطة | تناقض معنى `withSpending=false` بين الغياب اليومي وغياب الوردية | `SalaryCalculationEngine.kt:166`, `WorkShiftModels.kt:303` | قرارا تصميم مختلفان لنفس الحقل المنطقي `withSpending` | إرباك المستخدم في فهم متى يُخصم الغياب من الراتب | **متحقق فعلياً من الكود** |
| **AUD-M05** | متوسطة | لوحة الويب `admin-dashboard/index.html` متأخرة عن لوحة الأدمن بالتطبيق | `admin-dashboard/index.html` (صفر نتائج للحقول الجديدة) | عدم تحديث لوحة الويب بعد إضافة الإحالات وإعدادات التجربة الجديدة والإقفالات | عجز الأدمن عن إدارة هذه الميزات من المتصفح | **متحقق فعلياً من الكود** |
| **AUD-M06** | متوسطة | إغلاق `AppDatabase` أثناء تصدير لقطة SQLite | `AppDatabase.kt:826-827` | استدعاء `closeDatabaseForUser` داخل `exportDatabaseSnapshotAtomic` | احتمال استثناء/توقف مراقبي Flow النشطين أثناء التصدير | **احتمال مُستدل من الكود** (يحتاج اختبار ضغط فعلي) |
| **AUD-M07** | متوسطة | احتمالية تصادم أسماء قواعد بيانات الموظفين المحلية | `AppDatabase.kt:407` | استبدال المسافات بـ `_` فقط دون تطبيع أو معرف فريد | تداخل بيانات موظفين مثل `"محمد علي"` و`"محمد_علي"` | **متحقق فعلياً من الكود** |
| **AUD-M08** | متوسطة | إيقاف `isMinifyEnabled` في Release ومفتاح افتراضي مضمن وغياب `.env` | `app/build.gradle.kts:27,37,64` | إعداد بناء غير مخصص للإنتاج الكامل | سهولة تفكيك APK وغياب `GOOGLE_WEB_CLIENT_ID` افتراضياً | **متحقق فعلياً من الكود** |
| **AUD-M09** | متوسطة | مقارنة توقيع HMAC غير ثابتة الزمن وتجاهل `stripe-signature` | `supabase/functions/payment-webhook/index.ts:12,27,48` | استخدام `===` بدلاً من مقارنة ثابتة الزمن، وعدم معالجة رأس Stripe | ضعف أمني محدود وتناقض في ترويسات CORS | **متحقق فعلياً من الكود** |
| **AUD-L01** | منخفضة | مفاتيح احتياطية ثابتة عند فشل Android Keystore | `SecurePrefsHelper.kt:151-155`, `LicenseSecurityManager.kt:334-338` | دعم بيئة الاختبار JVM داخل كود الإنتاج | إضعاف التشفير/الختم فقط على الأجهزة التي تفشل فيها خدمة Keystore | **متحقق فعلياً من الكود** |
| **AUD-L02** | منخفضة | `PBKDF2_ITERATIONS = 12_000` أقل من التوصيات الحديثة | `SecurePrefsHelper.kt:27` | خيار موازنة أداء قديم | أضعف نسبياً ضد التخمين السريع إن سُحبت قاعدة البيانات من جهاز مروّت | **متحقق فعلياً من الكود** |
| **AUD-L03** | منخفضة | غياب وسم SRI (`integrity`) على سكربت CDN بلوحة الويب | `admin-dashboard/index.html:7` | تحميل `supabase-js@2` من jsDelivr دون بصمة | خطر سلسلة توريد محدود إذا تعرض CDN للاختراق | **متحقق فعلياً من الكود** |
| **AUD-L04** | منخفضة | فرعا `if/else` متطابقان في `adjustedAutoDailySpendingForDay` | `WorkShiftModels.kt:417-422` | كود مكرر دون أثر مختلف حالياً | صعوبة الصيانة واحتمال سوء فهم المنطق | **متحقق فعلياً من الكود** |
| **AUD-L05** | منخفضة | فروق حدودية طفيفة في `startWorkDate` اللحظي و`priorAbsenceCount` | `SalaryCalculationEngine.kt:146,251-255,377,451,499,553` | اختلاف بسيط بين دوال الحساب والتسوية | فرق محتمل طفيف في حالات بدء الدوام وسط اليوم أو يوم الإجازة | **متحقق فعلياً من الكود** |
| **AUD-L06** | منخفضة | تعليقات متقادمة/متناقضة بالكود | `Entities.kt:34`, `SalaryViewModel.kt:4350`, `AdMobManager.kt:59` | بقاء تعليقات قديمة بعد تغييرات سابقة | يضلل المراجعين والمطورين | **متحقق فعلياً من الكود** |

---

## 10. جدول جميع الوظائف التي جرى اختبارها/فحصها ونتائجها الفعلية

| الوظيفة / المسار | نوع التحقق المنفذ فعلياً | النتيجة الفعلية |
|---|---|---|
| حزمة اختبارات الوحدة وRobolectric الكاملة (48 ملفاً) | `./gradlew :app:testDebugUnitTest` | **ناجح:** `272` اختباراً / `0` فشل / `0` خطأ / `0` متخطى (11 ثانية) |
| مخططات Room (`AppDatabase v21` و`SyncDatabase v6`) | فحص `app/schemas/` + `AppDatabase.kt` + `SyncDatabase.kt` | **متحقق:** الملفات متوفرة ومتطابقة (`16/17/20/21.json`, `4/5/6.json`) |
| تطابق أسماء RPC بين Android وSQL | فحص آلي متقاطع عبر `SupabaseClient.kt` و`supabase/` | **25/26 متطابقة** — **`close_worker_period` مفقودة في SQL** |
| حماية XSS في PDF ولوحة الإدارة | فحص `escapeHtml` (`PdfPrintHelper.kt`) و`escHtml` (`admin-dashboard/index.html`) | **متحقق (آمن):** كلاهما يهرّب النصوص |
| قواعد Android Auto Backup | فحص `backup_rules.xml` و`data_extraction_rules.xml` | **فجوة مكتشفة:** `license_integrity_seal_v1.xml` و`salary_db_*` غير مستثناة |
| حذف الحساب السحابي النهائي | بحث شامل عبر Android و`supabase/` و`admin-dashboard/` | **غير موجود** |
| بوابة الرسائل `smart-sms-gateway` | فحص كود Edge Function + اختبار حي؟ | **ثغرة مكتشفة في الكود** / اختبار الإرسال الحي **تعذر** |
| بوابة `payment-webhook` | فحص كود Edge Function + اختبار حي؟ | **فجوة طفيفة في الكود** / اختبار الدفع الحي **تعذر** |
| اتصال/مخطط Supabase الحي (الجداول، RLS، القيم الحية) | غير ممكن في بيئة العزل دون `service_role` أو CLI | **تعذر التحقق الحي** |
| تسجيل الدخول الحقيقي (Google OAuth / الهاتف OTP) | لا يوجد `.env` ولا جهاز/محاكي | **تعذر الاختبار الحي** |
| إعلانات AdMob والعرض البصري والطباعة الفيزيائية | لا يوجد محاكي أو ADB أو جهاز فعلي | **تعذر الاختبار الحي** (لكن اكتُشفت معرفات الاختبار في `AdMobManager.kt`) |

---

## 11. مخطط المشكلات والعلاقات والاعتماديات بينها (Mermaid)

```mermaid
flowchart TD
    subgraph Critical["أخطاء حرجة (P0)"]
        C1["AUD-C01: تعارض close_worker_period / account_closures"]
        C2["AUD-C02: تعارض الترقيم 1+ مقابل >=101"]
        C3["AUD-C03: غياب حذف الحساب السحابي"]
        C4["AUD-C04: غياب توقيع smart-sms-gateway"]
        C5["AUD-C05: فقدان prior* وshiftSnapshots بالمزامنة"]
    end

    subgraph High["أخطاء عالية (P1)"]
        H1["AUD-H01: إسقاط scope للترقيم"]
        H2["AUD-H02: أخطاء فلاتر StatementPreviewDialog"]
        H3["AUD-H03: تضارب إعدادات التجربة المجانية"]
        H4["AUD-H04: ضياع الملفات الصوتية"]
        H5["AUD-H05: معرفات AdMob اختبارية"]
        H6["AUD-H06: Auto Backup يشمل الختم وsalary_db_*"]
        H7["AUD-H07: عدم مزامنة جداول الدوام والورديات"]
    end

    subgraph Medium["ملاحظات متوسطة (P2)"]
        M1["AUD-M01: approveDailyReport محلي ومضلل"]
        M2["AUD-M02: عدم مزامنة comm_marketing_consent"]
        M3["AUD-M03: خطأ absenceDeductionTotal بالإقفال"]
        M4["AUD-M04: تعارض withSpending للورديات"]
        M5["AUD-M05: تأخر لوحة الويب admin-dashboard"]
        M6["AUD-M06: إغلاق DB أثناء التصدير"]
        M7["AUD-M07: تصادم أسماء salary_db_*"]
        M8["AUD-M08: isMinifyEnabled=false ومفاتيح البناء"]
        M9["AUD-M09: مقارنة HMAC غير ثابتة الزمن"]
    end

    C1 --> M3
    C2 --> H1
    C2 --> M7
    H7 --> C5
    M4 --> C5
    H3 --> M5
    C1 --> M5
    H6 --> C5
    C3 --> M2
```

---

## 12. خطة الإصلاح الشاملة المرتبة حسب الأولوية والمخاطر

| المرحلة | الترتيب | المشاكل المشمولة | الحل المقترح | الملفات / الكائنات المتأثرة | المخاطر وحماية البيانات القديمة | الاختبارات المطلوبة |
|---|---|---|---|---|---|---|
| **0 — تحقق حي إلزامي (Read-Only)** | 1 | `AUD-C01`, `AUD-C02`, `AUD-H03`, `AUD-C04` | استعلام قراءة فقط على Supabase الحي لمعرفة: اسم الجدول/الدالة الفعلية للإقفال، قيمة `trial_config` الحالية، أرقام الموظفين الموجودة، وحالة `verify_jwt`/Hook secret لبوابة SMS. | Supabase Dashboard / SQL Read-Only | **صفر مخاطر** (قراءة فقط). | لقطة Schema Diff موثقة بين الحي والمستودع. |
| **1 — أمان وامتثال فوري (P0)** | 2 | `AUD-C04`, `AUD-M09` | إلزام التحقق من توقيع `SEND_SMS_HOOK_SECRET` (Standard Webhooks) في `smart-sms-gateway`، واستخدام مقارنة ثابتة الزمن في `payment-webhook` ودعم `stripe-signature` إن لزم. | `supabase/functions/smart-sms-gateway/index.ts`, `supabase/functions/payment-webhook/index.ts` | متوسطة (يجب ضبط Secret بالخادم قبل فرض التحقق حتى لا يتوقف OTP). | اختبارات رفض الطلب غير الموقع + قبول الطلب الموقع. |
| **1 — أمان وامتثال فوري (P0)** | 3 | `AUD-C03`, `AUD-M02` | تصميم RPC `delete_my_account` مع شاشة تأكيد وإعادة مصادقة وحذف متسلسل آمن للبيانات والملفات السحابية مع الاحتفاظ فقط بسجلات الفوترة القانونية مجهّلة الهوية إن لزم، ومزامنة `comm_marketing_consent`. | `SupabaseClient.kt`, `AccountSyncDialog.kt`, `SubscriptionAndAuthDialogs.kt`, ترحيل SQL جديد | عالية (لا رجعة فيها؛ تتطلب تأكيداً مزدوجاً + تصدير نسخة احتياطية اختياري قبل الحذف). | اختبارات RLS وعزل الحذف لعدم مساس أي مستخدم آخر. |
| **2 — سلامة الأرصدة والتوافق (P0/P1)** | 4 | `AUD-C01`, `AUD-M03` | توحيد العقد بين Android وSQL (اعتماد ما يعمل فعلياً في الحي أو نشر migration متوافق دون فقد أي صف)، وإصلاح حساب `absenceDeductionTotal` في `SalaryViewModel.kt:571`. | `AccountClosureModels.kt`, `SupabaseClient.kt`, `SalaryViewModel.kt`, `supabase/migrations/` | **عالية جداً** (بيانات مالية مقفلة — يُمنع حذف أي صف أو تغيير `close_uuid` سابق). | اختبارات إقفال متعدد الفترات ومقارنة `absenceDeductionTotal` مع `isSpendingDeductedFromSalary = false` ورصيد سالب. |
| **2 — سلامة الأرصدة والتوافق (P0/P1)** | 5 | `AUD-C02`, `AUD-H01` | قرار واحد واضح لبداية الترقيم (`1+` أو `>=101`) وتطبيقه في جميع الطبقات (المقترح: `>= 1` مع الحفاظ التام على جميع الأرقام القديمة `101+` وعدم إعادة استخدامها)، وتمرير `scope` في جميع استدعاءات `EmployeeRegistryManager`. | `EmployeeRegistryManager.kt`, `SupabaseClient.kt`, `CompressedJsonBackupCodec.kt`, `BackupManager.kt`, `SyncManager.kt`, ترحيل SQL جديد | عالية (حظر تعديل الأرقام المحفوظة مسبقاً `IMMUTABLE`). | اختبارات: موظفون قدامى `101+` + جدد `1+` + أرشفة + استعادة JSON.GZ + مزامنة مؤسستين منفصلتين. |
| **2 — سلامة الأرصدة والتوافق (P0/P1)** | 6 | `AUD-C05`, `AUD-H07`, `AUD-M01`, `AUD-M04` | (أ) إضافة `prior_absence_count`, `prior_spendings_amount`, `prior_draws_amount`, `auto_add_daily_spending` لمزامنة `worker_accounts` (إضافية فقط)؛ (ب) مزامنة الورديات ولقطاتها وجداول الدوام واعتمادات التقارير (أو اعتماد ملف `JSON.GZ` كمصدر تشغيلي وحيد مع إشعار واضح)؛ (ج) توحيد نص ووظيفة `approveDailyReport` وتوضيح سلوك `withSpending=false` في غياب الوردية. | `SyncManager.kt`, `CompanyAndTrialModels.kt`, `SalaryViewModel.kt`, `WorkShiftModels.kt`, `SalaryCalculationEngine.kt`, SQL إضافي | **عالية** (يجب أن تكون التغييرات إضافية بقيم افتراضية `0`/`true` لحماية الأرصدة القديمة). | اختبار تبديل جهاز كامل عبر المزامنة السحابية ومطابقة صافي الرصيد بالهللة/الفلس. |
| **3 — جودة التقارير والإنتاج (P1/P2)** | 7 | `AUD-H02`, `AUD-H05`, `AUD-H06`, `AUD-H03` | (أ) تمرير الفلاتر والسجلات من `StatementPreviewDialog` لـ `onPrint` و`onShare`؛ (ب) استبدال معرفات AdMob الاختبارية بوحدات الإنتاج الحقيقية؛ (ج) استثناء `license_integrity_seal_v1.xml` و`salary_db_*` (أو تعميم نمط الاستثناء) في XML Backup؛ (د) توحيد القيم الافتراضية للتجربة في مصدر واحد. | `SalaryApp.kt`, `AdMobManager.kt`, `backup_rules.xml`, `data_extraction_rules.xml`, `CompanyAndTrialModels.kt`, `SyncDatabase.kt`, SQL | منخفضة–متوسطة (مع الانتباه لعدم مسح بيانات المستخدم المحلي أثناء تحديث قواعد Backup). | اختبارات مطابقة PDF المطبوع/المشارك للمعاينة + اختبار ترخيص بعد التحديث. |
| **4 — الوسائط ولوحة الإدارة والتصلب (P1/P2/P3)** | 8 | `AUD-H04`, `AUD-M05`, `AUD-M06`, `AUD-M07`, `AUD-M08`, `AUD-L01..L06` | رفع الصوتيات عند الطلب لـ Supabase Storage (مسار منفصل عن JSON.GZ لتفادي التضخيم)، تحديث `admin-dashboard/index.html` (+ SRI)، تصحيح `exportDatabaseSnapshotAtomic`، حماية أسماء `salary_db_*` مستقبلاً دون كسر القديمة، تفعيل `isMinifyEnabled` مع قواعد ProGuard مختبرة، وتنظيف التعليقات والكود المكرر. | `BackupManager.kt`, `SyncManager.kt`, `admin-dashboard/index.html`, `AppDatabase.kt`, `app/build.gradle.kts`, `SecurePrefsHelper.kt`, `LicenseSecurityManager.kt` | متوسطة (خاصةً `isMinifyEnabled` و`salary_db_*` — يجب عمل ترحيل شفاف لأسماء القواعد القديمة فقط). | اختبارات ProGuard/R8 + اختبارات رفع/استعادة صوت + اختبار ضغط تصدير أثناء الإدخال. |

---

## 13. قائمة التغييرات المطلوبة موزعة على التطبيق وقاعدة البيانات والسحابة

### أ) تغييرات تطبيق Android (لم تُنفذ بعد — تنتظر موافقتك)
- توحيد `close_worker_period` / `close_account_period` وفق نتيجة الفحص الحي.
- تعديل `SupabaseClient.kt` و`CompressedJsonBackupCodec.kt` لاعتماد بداية الترقيم المتفق عليها (`1+` أو `>=101`) وتمرير `scope` في `BackupManager.kt` و`SyncManager.kt`.
- إضافة مزامنة `prior*` و`autoAddDailySpending` (أو استراتيجية JSON.GZ الشاملة المعتمدة) ولقطات الورديات وجداول الدوام واعتمادات التقارير اليومية و`comm_marketing_consent`.
- إضافة شاشة وتدفق حذف الحساب السحابي النهائي (`delete_my_account`).
- إصلاح `StatementPreviewDialog` (`onShare`/`onPrint`) وإصلاح `absenceDeductionTotal` وتوضيح نص `approveDailyReport` وسلوك `withSpending=false`.
- استبدال معرفات اختبار AdMob، تحديث `backup_rules.xml` و`data_extraction_rules.xml`، تحسين `exportDatabaseSnapshotAtomic`، وإعداد `isMinifyEnabled` + ProGuard + `GOOGLE_WEB_CLIENT_ID` في Secrets.
- تنظيف `WorkShiftModels.kt:417-422` والتعليقات المتقادمة ورفع `PBKDF2_ITERATIONS` (اختيارياً للحسابات الجديدة).

### ب) تغييرات قاعدة البيانات المحلية (Room v21 / SyncDatabase v6)
- **لا حاجة لتعديل Room v21 فوراً** إلا إذا تقرر نقل الورديات ولقطاتها أو اعتمادات التقارير اليومية من `SharedPreferences` إلى جداول Room (يوصى بتقييمه لاحقاً مع إبقاء `SyncDatabase` بقيمة افتراضية موحدة لحد العمليات التجريبية).
- إضافة قواعد استثناء واضحة لملفات `salary_db_*` و`license_integrity_seal_v1.xml` في XML النسخ التلقائي.

### ج) تغييرات Supabase والسحابة ولوحة الإدارة
- مطابقة Migration إقفال الفترات مع الخادم الحي (جدول + RPC) بعد الفحص الحي للقراءة فقط.
- تحديث Trigger والفهرس و`allocate_employee_number` و`next_employee_number` لقرار الترقيم الموحد مع حماية كل الأرقام السابقة.
- إضافة أعمدة اختيارية إضافية (`prior_*`، `auto_add_daily_spending`، `marketing_consent`، `marketing_consent_updated_at`) وحل تخزين الصوتيات (Supabase Storage bucket منفصل مقيد بـ RLS).
- إضافة RPC آمنة `delete_my_account` مع حذف متسلسل مضبوط.
- فرض التحقق من توقيع `SEND_SMS_HOOK_SECRET` داخل `smart-sms-gateway` وتثبيت مقارنة ثابتة الزمن في `payment-webhook`.
- توحيد قيم `trial_config` الافتراضية في ملفات SQL ولوحة الإدارة.
- تحديث `admin-dashboard/index.html` لإضافة الإحالات وإعدادات التجربة الجديدة والإقفالات مع وسم SRI.

---

> **الخطوة التالية المقترحة:** مراجعة هذا التقرير والموافقة على قرارين قبل بدء أي تعديل:  
> 1. **بداية ترقيم الموظفين المعتمدة:** `1+` (مع حفظ القديم `101+`) أم `101+`؟  
> 2. **مرجع الحقيقة السحابي للمزامنة:** إكمال مزامنة الجداول (`prior*`, الورديات، اللقطات، الجداول الأسبوعية، الاعتمادات) أم اعتماد ملف `JSON.GZ` الواحد الشامل كمصدر تشغيلي وحيد؟  
> وبمجرد تزويدنا بنتيجة فحص قراءة فقط لخادم Supabase الحي وموافقتك، نبدأ تنفيذ المرحلة 1 وفق الخطة أعلاه.
