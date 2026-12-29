# الوثيقة التحليلية والفنية الشاملة لآلية عمل تطبيق «حساب العامل الذكي» من البداية إلى النهاية

> **حالة الوثيقة:** توثيق تحليلي وفني مستخلص مباشرةً من الكود المصدري الفعلي (قراءة فقط — لم يُعدَّل أي ملف كود أو قاعدة بيانات أو معادلة مالية).
>
> **بيانات المشروع الفعلية:**
> - **الاسم العربي:** حساب العامل الذكي (Smart Worker Account)
> - **معرف التطبيق (`applicationId`):** `com.aistudio.salarycompanion.arifi`
> - **مساحة الاسم (`namespace`):** `com.example`
> - **الإصدار الحالي:** `versionName = "1.3.3"` (`versionCode = 133`)
> - **نطاق Android:** `minSdk = 24`، `targetSdk = 35`، `compileSdk = 36`
> - **حجم الشيفرة المفحوصة:** `60,423` سطر Kotlin + `15,382` سطر Supabase SQL/TypeScript + `774` سطر لوحة إدارة الويب (`admin-dashboard/index.html`) = **`76,579` سطراً إجمالياً**.
> - **القواعد المحلية:** Room `AppDatabase` (الإصدار `21`، 9 جداول)، Room `SyncDatabase` (`core_sync_database` الإصدار `6`، 5 جداول)، وملفات `SharedPreferences` متخصصة.
> - **الواجهة الخلفية السحابية:** Supabase (`25` جدول SQL موثّقة في المستودع، `43` دالة/Trigger/RPC SQL، `25` استدعاء RPC من Android، حاوية Storage باسم `worker-backups`، دالتا Edge Functions: `payment-webhook` و`smart-sms-gateway`).

---

## الفهرس التنفيذي

1. [رحلة المستخدم منذ وصول التطبيق حتى الوصول للواجهة الرئيسية](#1-رحلة-المستخدم-منذ-وصول-التطبيق-حتى-الوصول-للواجهة-الرئيسية)
2. [مقارنة أنواع الحسابات (`INDIVIDUAL` مقابل `ENTERPRISE`)](#2-مقارنة-أنواع-الحسابات-individual-مقابل-enterprise)
3. [الحصر الشامل لجميع الأقسام والشاشات والنوافذ والأزرار والحقول](#3-الحصر-الشامل-لجميع-الأقسام-والشاشات-والنوافذ-والأزرار-والحقول)
4. [دورة حياة الموظف والعمل اليومي](#4-دورة-حياة-الموظف-والعمل-اليومي)
5. [دورة الحسابات المالية (المعادلات الفعلية من الكود + أمثلة رقمية)](#5-دورة-الحسابات-المالية-المعادلات-الفعلية-من-الكود--أمثلة-رقمية)
6. [دورة الاشتراك والتجربة المجانية والتفعيل والقراءة فقط](#6-دورة-الاشتراك-والتجربة-المجانية-والتفعيل-والقراءة-فقط)
7. [معمارية السحابة وقواعد البيانات (Supabase + Room + Storage)](#7-معمارية-السحابة-وقواعد-البيانات-supabase--room--storage)
8. [دورة النسخ الاحتياطي والمزامنة (إجابات الأسئلة العشرة)](#8-دورة-النسخ-الاحتياطي-والمزامنة-إجابات-الأسئلة-العشرة)
9. [دورة إدارة الحساب (الإنشاء، الربط، التعديل، الخروج، الاستعادة، الحذف)](#9-دورة-إدارة-الحساب-الإنشاء-الربط-التعديل-الخروج-الاستعادة-الحذف)
10. [دليل رسائل المستخدم وأكواد الأخطاء (`124` كوداً منظماً)](#10-دليل-رسائل-المستخدم-وأكواد-الأخطاء-124-كوداً-منظماً)
11. [مصير البيانات والحساب عند كل نهاية استخدام](#11-مصير-البيانات-والحساب-عند-كل-نهاية-استخدام)
12. [جدول تحليل الملفات البرمجية (مفحوص فعلياً)](#12-جدول-تحليل-الملفات-البرمجية-مفحوص-فعلياً)
13. [تقرير الأخطاء والنواقص والتعارضات (مصنف حسب الخطورة)](#13-تقرير-الأخطاء-والنواقص-والتعارضات-مصنف-حسب-الخطورة)
14. [تقرير ما تم التحقق منه مقابل ما لم يتم التحقق منه](#14-تقرير-ما-تم-التحقق-منه-مقابل-ما-لم-يتم-التحقق-منه)
15. [المخططات البصرية (Mermaid)](#15-المخططات-البصرية-mermaid)

---

## 1. رحلة المستخدم منذ وصول التطبيق حتى الوصول للواجهة الرئيسية

### 1.1 كيف يحصل المستخدم على التطبيق وتثبيته؟
- يُوزّع التطبيق كحزمة Android APK/AAB مبنية من `app/build.gradle.kts` (`applicationId = com.aistudio.salarycompanion.arifi`، `versionName = 1.3.3`).
- آلية التحقق من التحديثات داخل التطبيق (`SalaryViewModel.checkForUpdates`, سطر `5273`) تقرأ ملف `update.json` من مستودع GitHub:
  - `https://raw.githubusercontent.com/Husamalhattami/smart-worker-account/main/update.json`
  - احتياطي: `.../master/update.json`
- ملف `update.json` الحالي يشير إلى `updateUrl: "https://workerapp-4szhbwnr.manus.space"` (حالة توفر هذا الرابط الخارجي **غير متحقق منها**).

### 1.2 ماذا يحدث تقنياً عند فتح التطبيق لأول مرة؟
1. **`MainApplication.onCreate()`** (`app/src/main/java/com/example/MainApplication.kt:18-50`):
   - يربط سياق التطبيق بـ `SalaryRepository.bindAppContext(this)` لتفعيل حارس الكتابة `checkWriteAllowed()`.
   - يُشغّل مهمة خلفية (`Dispatchers.IO`) تقوم بـ:
     - تنظيف ملفات `app_webview/variations_seed*` التالفة المحتملة.
     - تهيئة الحساب المحلي أوفلاين via `SyncManager.ensureInitializedOffline(this)` (ينشئ `deviceId` مرتبطاً بـ `ANDROID_ID` عبر SHA-256 في `DeviceIdentityProvider.kt`، وينشئ صف `local_account` في `SyncDatabase`).
     - التحقق مما إذا كان الحساب معفياً من الإعلانات (`isAdFreeAccount`). إذا لم يكن كذلك، يهيّئ `AdMobManager.init(...)`.
     - جدولة المزامنة الفورية لمرة واحدة (`SyncScheduler.scheduleOneTimeSync`) والمزامنة الدورية كل **6 ساعات** (`SyncScheduler.schedulePeriodicSync`).
2. **`MainActivity.onCreate()`** (`app/src/main/java/com/example/MainActivity.kt:19-69`):
   - يفعّل العرض الكامل `enableEdgeToEdge()`.
   - يقرأ وضع السمة من `AppPreferencesStore` (`LIGHT` / `DARK` / `SYSTEM` — الافتراضي `SYSTEM`).
   - يمرر `viewModel` (`SalaryViewModel`) إلى `SalaryApp(viewModel)`.
   - يعالج نوعين فقط من الـ Intents:
     - `FROM_REMINDER = true` → ينتظر `1.5` ثانية ثم ينطق تذكيراً صوتياً (إن كان الصوت مفعلاً).
     - `smartworker://auth/callback` → يستدعي `viewModel.completeGoogleSignIn(data)`.
   - **فجوة مكتشفة:** لا يعالج `MainActivity` المفتاح `notification_action` المرسل من `AppNotificationHelper.kt:121`.
3. **أول أذونات تظهر تلقائياً (`SalaryApp.kt:416-428`):**
   - فور تحميل الشاشة (`LaunchedEffect(Unit)`): يبحث التطبيق عن تحديثات تلقائياً (`checkForUpdates(isManual = false)`), ثم يطلب مباشرةً إذن الميكروفون `RECORD_AUDIO` وإذن الإشعارات `POST_NOTIFICATIONS` (في Android 13+) **حتى قبل إكمال شاشة الترحيب أو الضغط على زر الصوت**.

### 1.3 ترتيب الشاشات عند التشغيل (`SalaryApp.kt:478-588`)
التوجيه يتم شرطياً داخل `SalaryApp` (لا يستخدم Navigation Compose):
1. **`AppLockScreen`** (إن كان القفل مفعلاً `appSecurityState.isEnabled && !isAppUnlocked`): يطلب رمز PIN (محفوظ بصيغة PBKDF2-HMAC-SHA256 في `SecurePrefsHelper`) أو البصمة البيومترية (`BiometricPrompt` عبر `FragmentActivity`).
2. **مؤشر تحميل دائري (`CircularProgressIndicator`)**: إن كان `settingsState == null && activeUser != null` أثناء فتح قاعدة بيانات العامل.
3. **`AccountTypeOnboardingScreen`** (`OnboardingAndEnterpriseUi.kt:45`): تظهر فقط عند التثبيت الجديد إذا تحقق الكل:
   - `!guestTrialState.hasConfirmedOnboarding`
   - `registeredUsers.isEmpty()`
   - `localAccountState?.isAuthenticatedUser != true`
   - `!showEmployeesFromHub`
   - تحتوي على: اختيار نوع الحساب (`فردي INDIVIDUAL` أو `مؤسسة ENTERPRISE`)، ملخص التجربة المجانية (`5` أيام أو `20` عملية)، زر **«ابدأ التجربة المجانية»**، زر **«تسجيل الدخول / إنشاء حساب»**، زر **«الموظفين»**، وزر **«استعادة نسخة احتياطية سابقة»**.
4. **`WelcomeLoginScreen`** (`SalaryApp.kt:9273`): تظهر إذا فُتحت من زر «الموظفين»، أو طلب المستخدم تبديل الحساب، أو لا يوجد عامل نشط/مسجل. فيها: إضافة موظف جديد، فتح موظف مسجل، طباعة أرصدة العمال، فتح المصادقة السحابية، حالة المزامنة، استعادة/نسخ احتياطي محلي، ولوحة الأدمن (للأدمن الموثّق فقط).
5. **الشاشة الرئيسية (`SalaryApp` Scaffold)**: تفتح بعد اختيار أو إضافة موظف نشط؛ تعرض شريط علوي (`TopAppBar`)، بطاقة ترحيب، مؤشر الرصيد الدائري (`BalanceDial`)، إحصائيات سريعة (`StatsSection`)، الإدخال الصوتي، الإجراءات السريعة، سجل العمليات الأخيرة، قسم التقارير، ولافتة AdMob (لغير المعفيين).

### 1.4 مسارات إنشاء الحساب والتحقق (النجاح + الخطأ)
- **المسار (أ) — البريد الإلكتروني وكلمة المرور (`CloudAuthDialog`):**
  - إنشاء حساب جديد (`signup`) مع خيار موافقة تسويقية اختيارية (`auth_marketing_consent_checkbox` تُحفظ محلياً فقط في `SharedPreferences`!).
  - عند الحاجة لتأكيد البريد، تظهر رسالة `AUTH-EMAIL-CONFIRM-REQ` / `AUTH-EMAIL-NOT-CONFIRMED`.
  - بعد التسجيل يظهر تنبيه إرشادي يوصي بربط رقم الهاتف عبر OTP.
- **المسار (ب) — رقم الهاتف اليمني + OTP (`PhoneAuthComponents.kt`):**
  - يدعم **اليمن فقط (`+967`، 9 أرقام تبدأ بـ `77/78` يمن موبايل، `71` سبأفون، `73` YOU، `70` Y)**.
  - باقي الدول العربية الـ 9 معروضة بحالة `isEnabled = false` (`PHONE-COUNTRY-DISABLED`).
  - يُرسل OTP عبر Supabase Auth Send SMS Hook → Edge Function `smart-sms-gateway`.
  - أخطاء شائعة: `PHONE-LEN-9`، `PHONE-CARRIER-UNKNOWN`، `AUTH-OTP-LEN`، `AUTH-OTP-INVALID`، `AUTH-SMS-GATEWAY`، `AUTH-PHONE-PROVIDER-DISABLED`.
- **المسار (ج) — Google Sign-In (`GoogleSignInHelper.kt`):**
  - المسار الأول: `CredentialManager` (`GetSignInWithGoogleOption` ثم `GetGoogleIdOption`).
  - المسار الاحتياطي: متصفح/Custom Tab OAuth PKCE يعود عبر `smartworker://auth/callback`.
  - يتطلب `GOOGLE_WEB_CLIENT_ID` (يُقرأ من `.env` أو متغير بيئة؛ إن كان فارغاً يعيد `GSI-CFG-MISSING` ويعرض خيار المتصفح).
- **المسار (د) — تجربة مجانية بدون تسجيل (Guest Trial):**
  - تبدأ محلياً عبر `GuestTrialManager.startGuestTrial()` وتُقفل فئة الحساب (`isTrialTierLocked = true`).
  - يتم التحقق منها لاحقاً على الخادم عبر RPC `claim_or_check_guest_trial(p_install_id_hash, p_account_tier)` لمنع إعادة استخدام التجربة بعد حذف وإعادة تثبيت التطبيق.
  - عند تسجيل الدخول لاحقاً، تُربط بيانات الضيف بالحساب عبر `beginGuestMigration` → مزامنة → `markMigratedToUser` (وإذا فشلت المزامنة تبقى `FAILED_RETRYABLE` دون حذف بيانات الضيف).

---

## 2. مقارنة أنواع الحسابات (`INDIVIDUAL` مقابل `ENTERPRISE`)

| البعد | حساب فردي (`INDIVIDUAL`) | حساب مؤسسة (`ENTERPRISE`) |
|---|---|---|
| **1. التسجيل والدخول** | نفس مسارات المصادقة (بريد / هاتف `+967` / Google / ضيف) | نفس مسارات المصادقة، مع تثبيت `accountTier = ENTERPRISE` في `local_account` و`profiles` |
| **2. إضافة الموظفين** | يقتصر افتراضياً على **موظف واحد** (`individualMaxWorkers = 1`) في التجربة والباقات الفردية | يدعم **عدة موظفين** (`enterpriseMaxWorkers = 3` افتراضياً في التجربة، وأكثر حسب الباقة المفعلة `maxWorkers`) |
| **3. الترقيم الوظيفي** | يبدأ محلياً من `1` ضمن نطاق `SCOPE_INDIVIDUAL` (القديم `101+` محفوظ) | يبدأ محلياً من `1` ضمن نطاق `ENTERPRISE_<ownerId>` لكل مؤسسة (القديم `101+` محفوظ) — **تعارض مع الخادم الذي ما زال يشترط `>= 101`!** |
| **4. الصلاحيات** | صاحب الحساب نفسه يملك كافة الصلاحيات على سجله الواحد | صاحب المؤسسة يملك صلاحية إدارة العمال وإعدادات الشركة؛ **لا يوجد نظام أدوار متعددة المستخدمين (مدير/محاسب/عامل) مستقل في السحابة حالياً** |
| **5. التجربة المجانية** | `5` أيام أو `20` عملية (سياسة محلية افتراضية قابلة للتعديل من الخادم `trial_config`)، حتى `1` موظف | `5` أيام أو `20` عملية، حتى `3` موظفين، ويُقفل نوع الحساب فور بدء التجربة لمنع التبديل |
| **6. الحدود والقيود** | البطاقات الإضافية في `WorkerAccountsDialog` تُقفل بشارة «🔒 مقفل (حساب فردي)» عند تجاوز الحد | يتحكم الخادم في الحد الأقصى عبر `max_workers` داخل `process_sync_batch` |
| **7. الاشتراكات** | باقات `account_tier = INDIVIDUAL` (يُعرض في `SubscriptionPaywallDialog`) | باقات `account_tier = ENTERPRISE` + خيار طلب باقة مؤسسة مخصصة (`CustomEnterprisePlanDialog`) عبر واتساب |
| **8. إعدادات المنشأة والجدول** | لا تظهر بيانات الشركة في ترويسة PDF؛ له جدول دوام وورديات محلية بنطاق `INDIVIDUAL` | يظهر `EnterpriseHubSection` و`CompanySettingsDialog` (اسم الشركة، العنوان، الهاتف، البريد، أوقات العمل)، وتُطبع بيانات الشركة في ترويسة PDF؛ له جدول دوام وورديات بنطاق `ENTERPRISE` |
| **9. العمليات المالية** | نفس محرك الحساب (`SalaryCalculationEngine`) بالكامل | نفس محرك الحساب، مستقل تماماً لكل عامل بقاعدة Room منفصلة (`salary_db_<worker>`) |
| **10. التقارير والكشوفات** | كشف حساب PDF / معاينة / مشاركة يدوية عبر Sharesheet باسم الموظف | كشف فردي بترويسة المؤسسة + طباعة تقرير أرصدة جميع العمال (`PrintWorkersOptionsDialog`) |
| **11. النسخ الاحتياطي والمزامنة** | ملف سحابي واحد `worker-backups/<ownerId>/latest_backup.json.gz` + مزامنة جداول SQL | ملف سحابي واحد يشمل بيانات المؤسسة وجميع العمال + مزامنة جداول SQL (`company_settings`, `worker_accounts`, إلخ) |
| **12. نهاية الحساب** | عند الانتهاء يتحول لوضع القراءة فقط (`canWrite = false`) مع بقاء البيانات المحلية | نفس السلوك: قراءة فقط للجميع مع منع الإضافة/التعديل/الحذف أو التصفية حتى التجديد |

---

## 3. الحصر الشامل لجميع الأقسام والشاشات والنوافذ والأزرار والحقول

> تم الحصر مباشرةً من ملفات `app/src/main/java/com/example/ui/` (12 ملفاً + حزمة `theme/`).

### 3.1 قسم التهيئة والدخول والقفل
| الواجهة / Composable | الملف | النوع | أبرز الأزرار والحقول | التخزين / الربط | حالات الفشل |
|---|---|---|---|---|---|
| `AccountTypeOnboardingScreen` | `OnboardingAndEnterpriseUi.kt:45` | شاشة كاملة | بطاقتا `فردي`/`مؤسسة`، «ابدأ التجربة المجانية»، «تسجيل الدخول / إنشاء حساب»، «الموظفين»، «استعادة نسخة احتياطية» | `GuestTrialManager` (`SharedPreferences`) | قفل الفئة بعد بدء التجربة؛ رفض إعادة التجربة لنفس `installIdHash` |
| `WelcomeLoginScreen` | `SalaryApp.kt:9273` | شاشة كاملة | قائمة العمال، فتح/إضافة/حذف موظف، تبديل «الفتح الدائم»، طباعة الأرصدة، المصادقة السحابية، إدارة المزامنة، النسخ الاحتياطي، لوحة الأدمن | `salary_app_prefs`، `AppDatabase` لكل عامل، `SyncDatabase` | منع التبديل في الفردي إذا كان مقفلاً؛ منع الحذف عند وجود حركات |
| `AppLockScreen` | `SalaryApp.kt:7367` | شاشة كاملة | حقل PIN (4 أرقام)، زر دخول، زر البصمة | `SecurePrefsHelper` (PBKDF2) + `BiometricPrompt` | PIN خاطئ، إلغاء/فشل البصمة |

### 3.2 الواجهة الرئيسية ومكوناتها (`SalaryApp.kt`)
| الواجهة / القسم | الموقع | أبرز الأزرار والعناصر | التخزين / الربط |
|---|---|---|---|
| `TopAppBar` | `SalaryApp.kt:590` | شعار التطبيق، اسم الموظف، زر القائمة الرئيسية، زر البحث/الفلترة/التبديل | `activeUser`, `settingsState` |
| `WelcomeSection` | `SalaryApp.kt:2503` | ترحيب باسم الموظف، حالة العمل/الإجازة/التوقف | `SalarySettings`, `LeaveRecord` |
| `BalanceDial` | `SalaryApp.kt:2670` | مؤشر الرصيد الصافي الدائري، المستحق المتراكم، رصيد اليوم المعلّق | `SalaryMetrics` |
| `StatsSection` / `StatCard` | `SalaryApp.kt:2823` | بطاقات: الأيام المنقضية، أيام العمل، الغياب، المصروفات، السحبيات، الإيداعات، صافي المستحق | `SalaryMetrics` |
| `VoiceInputSection` | `SalaryApp.kt:3129` | زر الميكروفون للتسجيل الصوتي وتحويل الكلام لنص | `SpeechRecognizerHelper`, `VoiceRecorderHelper`, `RECORD_AUDIO` |
| `QuickActionsSection` | `SalaryApp.kt:3203` | أزرار إضافة سريعة: صرفة، سحبية، غياب، إيداع، إنتاج بالقطعة | تفتح `AddTransactionDialog` |
| `TransactionsFeedSection` / `TransactionItem` | `SalaryApp.kt:3340` | قائمة الحركات غير المحذوفة مع شارات النوع و«مع الصرفة/بدون صرفة/لا يُخصم» أو قفل الإقفال | `transactions` (Room v21) |
| `ReportActionSection` | `SalaryApp.kt:3581` | أزرار كشف الحساب/الطباعة/الاعتماد | يفتح `PdfOptionsDialog` / `approveDailyReport` |
| `GuestTrialStatusBanner` | `OnboardingAndEnterpriseUi.kt:323` | شريط حالة التجربة (الأيام والعمليات المتبقية) + زر الترقية/التسجيل | `GuestTrialManager` |
| `EnterpriseHubSection` | `OnboardingAndEnterpriseUi.kt:404` | بلاطات (`EnterpriseHubTile`): إعدادات المؤسسة، الموظفين، الدوام الأسبوعي، الورديات، التقارير | `CompanySettingsStore`, `LocalWorkScheduleStore` |

### 3.3 نوافذ العمليات اليومية وإعدادات الموظف (`SalaryApp.kt`)
| النافذة | الموقع | الوظيفة وأبرز الأزرار/الحقول | التخزين / الربط | ملاحظات / أخطاء |
|---|---|---|---|---|
| `MainMenuDialog` | `SalaryApp.kt:10072` | القائمة الشاملة مقسمة إلى `MenuSectionGroup` و`MenuOptionCard`: الحساب السحابي، الاشتراك، الموظفين، إعدادات الراتب/التطبيق، تاريخ الرواتب والصرفة، الإجازات، أنواع القطع، الورديات، النسخ الاحتياطي، الدليل، التحديثات، عن المطور، لوحة الأدمن | تربط كافة النوافذ | — |
| `AddTransactionDialog` | `SalaryApp.kt:3643` | إضافة: `SPENDING` / `DRAW` / `ABSENCE` (عادي أو ورديات، مع/بدون صرفة) / `DEPOSIT` / `PIECE_WORK`؛ منتقي تاريخ ووقت، مبلغ، ساعات غياب، ملاحظة، تسجيل صوتي | `transactions` + `LocalShiftSnapshotStore` | تُحظر في وضع القراءة فقط أو داخل فترة مقفلة مالياً |
| `EditTransactionDialog` | `SalaryApp.kt:6889` | تعديل أو حذف ناعم (`isDeleted=1`) لحركة قائمة (مع خيار `مع الصرفة / بدون صرفة` للغياب) | `transactions` | تُقفل الحركات التابعة لـ `AccountClosure` |
| `UserSettingsDialog` | `SalaryApp.kt:5652` | تعديل اسم الموظف، **رقم الهاتف (`contactPhone`)**، البريد، الملاحظات، الرقم الوظيفي (للقراءة فقط بعد الحفظ)، نمط العمل (`MONTHLY`/`PIECE`)، الراتب، الصرفة اليومية، الرصيد الافتتاحي، العملة، خصم الصرفة من الراتب، الصرفة التلقائية، إيقاف العمل المؤقت | `salary_settings` (Room v21) | — |
| `SettingsDialog` | `SalaryApp.kt:4740` | إعدادات التطبيق: الصوت (`voiceEnabled`)، التذكير اليومي (تفعيل/ساعة/دقيقة)، القفل (`securityEnabled`, PIN 4 أرقام، `biometricEnabled`)، السمة (`SYSTEM`/`LIGHT`/`DARK`)، اللغة (`ar`/`en`/`fr`/`ur`) | `AppPreferencesStore`, `SecurePrefsHelper`, `ReminderHelper` | تذكير `SCHEDULE_EXACT_ALARM` غير متحقق منه بـ `canScheduleExactAlarms()` |
| `CurrencySelectionDialog` / `AddCustomCurrencyDialog` | `SalaryApp.kt:6506`, `6738` | اختيار العملة الافتراضية أو إضافة عملة مخصصة | `currencies` (Room) + `worker_currencies` | تحذير عند تغيير العملة مع وجود حركات مالية |
| `SalaryHistoryDialog` | `SalaryApp.kt:10973` | إضافة/تعديل/حذف سجل تغييرات الراتب وتاريخ سريانها | `salary_histories` | يدعم الدمج عبر `clientUuid` |
| `SpendingHistoryDialog` | `SalaryApp.kt:11361` | إضافة/تعديل/حذف سجل تغييرات الصرفة اليومية | `spending_histories` | يدعم الدمج عبر `clientUuid` |
| `LeaveManagementDialog` / `LeaveEndDatePickerDialog` | `SalaryApp.kt:11820`, `12453` | إضافة/إنهاء/حذف إجازة رسمية (مفتوحة أو محددة المدة) | `leave_records` | تمنع احتساب الراتب أو خصم الغياب خلالها |
| `PieceTypesDialog` | `SalaryApp.kt:12518` | إدارة أصناف القطع وسعر الوحدة لعمال القطعة | `piece_types` | — |
| `WorkerAccountsDialog` | `SalaryApp.kt:7551` | قائمة الموظفين، تبديل العامل النشط، إضافة موظف جديد برقم وظيفي (`new_employee_number_input`)، حذف/أرشفة موظف | `salary_app_prefs` + `AppDatabase` متعدد + `EmployeeRegistryManager` | **فجوة:** البطاقات لا تعرض رقم الموظف أو `contactPhone` مباشرة! |
| `PdfOptionsDialog` | `SalaryApp.kt:5177` | فلاتر كشف الحساب (من/إلى، إظهار الملخص، وضع الرصيد، نوع الحركة)، معاينة، طباعة PDF، مشاركة يدوية | `PdfPrintHelper` | زر «مشاركة» يفتح Android Sharesheet يدوياً فقط |
| `StatementPreviewDialog` (ضمن `SalaryApp.kt:1258`) | `SalaryApp.kt` | معاينة HTML RTL لكشف الحساب + أزرار «مشاركة» و«طباعة» | `PdfPrintHelper` | **خلل مؤكد:** زر «طباعة» يصفّر الفلاتر إلى `null`/`ALL`! وزر «مشاركة» يسقط الفلاتر والسجلات التاريخية! |
| `PrintWorkersOptionsDialog` | `SalaryApp.kt:8729` | خيارات طباعة كشف أرصدة جميع العمال (مفعلين/مؤرشفين، فلاتر) | `PdfPrintHelper` | — |
| `DatePickerDialogHelper` | `SalaryApp.kt:6855` | منتقي تاريخ موحد | مؤقت في الحالة | — |
| `AppGuideDialog`, `AppUpdateDialog`, `DeveloperInfoDialog` | `SalaryApp.kt:10456`, `10605`, `10770` | دليل الاستخدام، تفاصيل التحديث ورابط التحميل، معلومات المطور والتواصل | `update.json`، الشعار الموحد `AppOfficialLogo` | — |

### 3.4 نوافذ المؤسسة والدوام والورديات (`OnboardingAndEnterpriseUi.kt` & `WorkShiftManagementDialog.kt`)
| النافذة / البطاقة | الملف | الوظيفة | التخزين |
|---|---|---|---|
| `CompanySettingsDialog` | `OnboardingAndEnterpriseUi.kt:563` | تعديل اسم المؤسسة، وقت البدء/الانتهاء، أيام العمل/أسبوع، ساعات الوردية، العنوان، الهاتف، البريد، الملاحظات | `CompanySettingsStore` + `company_settings` (Supabase) |
| `WeeklyWorkSchedulesEntryCard` / `WeeklyWorkScheduleEditorDialog` / `WorkScheduleGroupFormDialog` | `OnboardingAndEnterpriseUi.kt:779`, `904`, `1292` | محرر جدول الدوام الأسبوعي الـ 7 أيام (السبت-الجمعة) أو المجموعات وتحديد العطل الأسبوعية | `LocalWorkScheduleStore` (**محلي + `.json.gz` فقط**؛ ليس في Sync Queue) |
| `WorkShiftsEntryCard` / `WorkShiftManagementDialog` / `WorkShiftRowCard` / `WorkShiftFormDialog` | `WorkShiftManagementDialog.kt:76`, `161`, `460`, `602` | إضافة/تعديل/تعطيل/حذف الورديات (بما في ذلك الليلية عبر منتصف الليل) + وضع التوزيع (`BY_HOURS` / `EQUAL_SPLIT`) | `LocalShiftStore` (**محلي + `.json.gz` فقط**) |

### 3.5 نوافذ المصادقة والاشتراك والنسخ الاحتياطي والمزامنة
| النافذة | الملف | الوظيفة وأبرز الأزرار/الحقول | التخزين / الربط |
|---|---|---|---|
| `CloudAuthDialog` | `SubscriptionAndAuthDialogs.kt:76` | تسجيل دخول/إنشاء حساب بالبريد، التبديل لهاتف `+967` (`PhoneAuthSection`)، استعادة كلمة المرور (`PasswordRecoverySection`)، دخول Google، مربع موافقة رسائل العروض (`auth_marketing_consent_checkbox`) | Supabase Auth + `GoogleSignInHelper` + `SharedPreferences` |
| `PhoneAuthSection` (+ المكونات الفرعية) | `PhoneAuthComponents.kt:47` | اختيار الدولة (اليمن فقط مفعّلة)، حقل 9 أرقام مع كشف المشغل (`YemenCarrierLogoBadge` / `DetectedCarrierBanner`)، `SimSlotSelectorCard`، خطوات OTP (`PhoneOtpProgressHeader`) | Supabase Auth + `smart-sms-gateway` |
| `PhoneLinkingSection` | `PhoneAuthComponents.kt:1506` | ربط رقم هاتف بحساب بريد/Google قائم عبر تحدي OTP (`create_phone_link_challenge` / `complete_phone_link_challenge`) | `profile_link_challenges`, `profile_auth_identities` |
| `SubscriptionPaywallDialog` | `SubscriptionAndAuthDialogs.kt:806` | عرض الباقات المتاحة (فردي/مؤسسة، عملات متعددة)، اختيار باقة، إرسال طلب تحويل يدوي + مرجع الحوالة، فتح واتساب الإدارة لإرسال الإيصال، عرض سجل المدفوعات | `cached_subscription_plans`, `cached_payments`, `submit_manual_payment_request` |
| `CustomEnterprisePlanCard` / `CustomEnterprisePlanDialog` | `SubscriptionAndAuthDialogs.kt:1830`, `1891` | طلب باقة مؤسسة مخصصة بعدد موظفين محدد وإرسال تفاصيله عبر واتساب | لا يكتب في جدول SQL؛ يفتح مشاركة/واتساب |
| `AccountSyncDialog` | `AccountSyncDialog.kt:68` | عرض حالة الحساب السحابي، زر المزامنة اليدوية، عدد العمليات المعلقة، زر ربط الهاتف، زر النسخ/الاسترجاع السحابي، زر تسجيل الخروج، رمز الإحالة ومشاركته | `SyncManager`, `CloudBackupManager`, `InviteReferralHelper` |
| `BackupDialog` / `BackupSelectionDialog` | `BackupRestoreDialogs.kt:42`, `381` | تصدير نسخة `.json.gz` محلية (عبر SAF `CreateDocument`)، مشاركة الملف، اختيار ملف استعادة، عرض النسخ المحفوظة، زر رفع/استرجاع سحابي | `BackupManager`, `CloudBackupManager` |
| `LegacyLocalBackupImportDialog` / `MultiWorkerRestoreSelectionDialog` | `BackupRestoreDialogs.kt:615`, `888` | استيراد النسخ القديمة (SQLite/ZIP) واختيار العمال المراد استعادتهم (دمج أو استبدال) | `BackupManager` |

### 3.6 نوافذ لوحة الإدارة (الأدمن)
| النافذة / التبويب | الملف | الوظيفة | RPCs المستخدمة |
|---|---|---|---|
| `AdminDashboardDialog` | `AdminDashboardDialog.kt:92` | لوحة إدارة شاملة داخل التطبيق (تظهر فقط عندما `isAdmin && isAuthenticatedUser`): شريط إحصائيات `AdminStatsStrip`، تبويبات المستخدمين، المدفوعات، الباقات، إعدادات التجربة، سجل التدقيق | `admin_get_dashboard_snapshot`, `admin_update_trial_config` |
| `AdminUserManageModal` | `AdminDashboardSubDialogs.kt:41` | تعديل صلاحية/حالة المستخدم، التمديد، التفعيل اليدوي، تغيير الفئة `INDIVIDUAL`/`ENTERPRISE` | `admin_update_user_access`, `admin_manual_activate_subscription`, `admin_update_user_tier` |
| `AdminPlanEditorModal` | `AdminDashboardSubDialogs.kt:500` | إنشاء وتعديل الباقات (الاسم، السعر، العملة، المدة، الفئة، عدد العمال، المزايا) | `admin_manage_plan` |
| `AdminPaymentReviewModal` | `AdminDashboardSubDialogs.kt:907` | قبول أو رفض طلبات الدفع اليدوي مع سبب | `admin_review_payment` |
| `AdminWorkerAccountsTab` | `AdminWorkerAccountsTab.kt:51` | عرض حسابات العمال وتفاصيلهم وتعليق/إلغاء تعليق عامل | `admin_set_worker_suspended` |
| `AdminReferralsTab` / `AdminUserReferralsModal` / `AdminGrantRewardModal` | `AdminReferralsTab.kt:115`, `AdminReferralRewardModal.kt:98`, `416` | عرض الإحالات، منح مكافأة إحالة/إدارية، إعادة إرسال SMS المكافأة | `grant_referral_reward`, `admin_retry_reward_sms` |
| **لوحة الويب `admin-dashboard/index.html`** | `admin-dashboard/index.html` (774 سطراً) | لوحة ويب HTML/JS مستقلة بـ 6 RPCs فقط (بدون تبويبات الإحالات وتعليق العمال وتغيير الفئة) | 6 من أصل 10 RPCs إدارية |

---

## 4. دورة حياة الموظف والعمل اليومي

1. **الإضافة والترقيم (`SalaryViewModel.registerNewUserAccount` + `EmployeeRegistryManager`):**
   - يُنشأ لكل موظف ملف قاعدة Room منفصل (`salary_db_<sanitized_name>`).
   - يُحجز رقم وظيفي لا يُعاد استخدامه أبداً (حتى بعد الأرشفة/الحذف) ويُقفل بعد الحفظ.
   - **آلية منع التكرار:** `usedNumbers` + `workerMap` في `SharedPreferences` + فهرس فريد `(user_id, employee_number)` على السحابة.
   - **تعارض حرج موثق:** الترقيم المحلي يبدأ من `1` ضمن نطاق `INDIVIDUAL`/`ENTERPRISE_<ownerId>` بينما RPC الخادم `allocate_employee_number` يرفض الأرقام `< 101`!
2. **تحديد نظام العمل (`workMode`):**
   - `MONTHLY` (بالشهر — يحسب يومية = الراتب الشهري ÷ 30).
   - `PIECE` (بالقطعة — يعتمد على سجلات `PIECE_WORK` وأصناف `PieceType`).
3. **ضبط الدوام والورديات والإجازات:**
   - **جدول الدوام الأسبوعي** (`LocalWorkScheduleStore`): يحدد ساعات العمل لكل يوم من السبت للجمعة أو يجعله عطلة أسبوعية (`isActive=false` ⇒ لا يُخصم غياب فيه).
   - **الورديات** (`LocalShiftStore`): ورديات مرنة (بما في ذلك الليلية العابرة لمنتصف الليل `endTime <= startTime`)، وتوزيع `BY_HOURS` أو `EQUAL_SPLIT`.
   - **الإجازات** (`leave_records`): إجازة مفتوحة أو محددة المدة ⇒ يُوقَف احتساب الراتب وخصم الغياب في أيامها.
4. **تسجيل الحركات اليومية (`transactions`):**
   - `SPENDING`: صرفة يومية (أو تلقائية عبر `autoAddDailySpending`).
   - `DRAW`: سحبية / سلفة.
   - `DEPOSIT`: إيداع / دفعة للحساب.
   - `ABSENCE`: غياب كامل أو بالساعات (`AbsenceUtils.parseAbsenceHours` يقبل `1:30`، `1.30`، `1.45`=1.75 ساعة!) أو غياب وردية (يُنشئ لقطة تاريخية غير قابلة للتغيير `ShiftAbsenceSnapshot`).
   - `PIECE_WORK`: إنتاج بالقطعة (`pieceName`, `pieceQuantity`, `pieceUnitPrice`, `amount`).
   - **حماية ضد التكرار:** لكل سجل `clientUuid` فريد (`UNIQUE INDEX`).
5. **الاستحقاق والترحيل التلقائي (Option A Rollover):**
   - كل ما قبل منتصف ليل اليوم (`< todayMidnightMs`) يدخل في `accumulatedEarned` و`netBalance`.
   - استحقاق **اليوم الحالي** (`== todayMidnightMs`) يظهر منفصلاً كـ `todayPendingEarned` ولا يُضاف للرصيد الصافي إلا تلقائياً عند دخول اليوم الجديد.
6. **اعتماد التقرير اليومي (`approveDailyReport`):**
   - يسجل تاريخ اليوم في `DailyReportApprovalStore` (مرة واحدة لكل عامل/يوم).
   - **فجوة موثقة:** رسالة النجاح تقول «تم الترحيل»، لكنه فعلياً **لا ينشئ قيداً محاسبياً ولا يقفل اليوم** — الترحيل يحدث آلياً عند تغير التاريخ!
7. **الإقفال والتصفية المالية (`performAccountClosure` + `AccountClosureGuard`):**
   - سجل غير قابل للتعديل (`account_closures`) + حركة `SETTLEMENT` (+ حركة `OPENING_BALANCE` أول مرة إن غابت).
   - **حماية الفترة المقفلة:** `SalaryRepository` و`AccountClosureGuard` (وفي السحابة Trigger `trg_prevent_locked_period_tx_mutation`) يمنعان إضافة أو تعديل أو حذف أي حركة `timestamp <= latestClosedCutoffMs`.
8. **كشف الحساب والطباعة والمشاركة (`PdfPrintHelper.kt`):**
   - HTML RTL موحد بترويسة المؤسسة (إن وجدت)، عبارة «الموظف:»، ولعمال القطعة عمود «الأيام / التواريخ المسجلة» يعرض التواريخ الفعلية المسجلة دون اختلاق أيام.
   - طباعة عبر `PrintManager` أو مشاركة يدوية عبر `Intent.ACTION_SEND` (`FileProvider`).
9. **الأرشفة والحذف (`EmployeeRegistryManager.checkCanDeleteWorker`):**
   - إذا وُجد أي سجل مالي/تشغيلي مرتبط بالموظف (معاملات، رواتب، صرفات، إجازات، قطع)، **يُمنع الحذف نهائياً** ويُقترح الأرشفة/التعطيل مع بقاء الرقم الوظيفي محجوزاً للأبد.

---

## 5. دورة الحسابات المالية (المعادلات الفعلية من الكود + أمثلة رقمية)

> جميع المعادلات أدناه منسوخة حرفياً من `SalaryCalculationEngine.kt`، `WorkScheduleModels.kt`، `WorkShiftModels.kt`، و`MoneyUtils.kt`.

### 5.1 ثوابت وتقريب
- عدد أيام الشهر القياسي: **`30` يوماً ثابتاً** (`SalaryCalculationEngine.kt:82,306`).
- التقريب المالي: `MoneyUtils.roundMoney2(x)` (منزلتان عشريتان).
- اليوم الفعلي للاستحقاق: لا تتجاوز نهاية الفترة `minOf(endOfDay(nowMs), endOfDay(stopWorkDate))`.

### 5.2 معادلات الأجر اليومي والاستحقاق (`calculateSalaryMetrics`)
- **النظام الشهري (`workMode != "PIECE"`):**
  - `dailyRate(day) = أحدث سجل SalaryHistory سارٍ (effectiveStartDate <= day)`، وإلا `monthlySalary / 30.0`.
  - لكل يوم من `startWorkDate` حتى `effectiveEndMs`:
    - إذا كان اليوم داخل إجازة رسمية (`LeaveUtils.isDayInLeave`) ⇒ لا يُضاف للراتب ويُحسب في `totalLeaveDays`.
    - وإلا: إن كان `day < todayMidnight` يُضاف إلى `priorGrossEarned`، وإن كان `day == todayMidnight` يُضاف إلى `todayGrossEarned`.
- **نظام القطعة (`workMode == "PIECE"`):**
  - `priorEarned = sum(PIECE_WORK.amount حيث day < todayMidnight)`
  - `todayPendingEarned = sum(PIECE_WORK.amount حيث day == todayMidnight)`

### 5.3 معادلة خصم الغياب (`WorkScheduleResolver` & `ShiftCalculator`)
1. **غياب عادي بدون وردية:**
   - إذا كان `withSpending == false` («بدون صرفة»): **يُستبعد كلياً من الحساب ولا يُخصم!** (`SalaryCalculationEngine.kt:166`, وتظهر بالواجهة شارة `لا يُخصم`).
   - إذا كان اليوم داخل إجازة رسمية أو عطلة أسبوعية (`blocksAbsenceDeduction == true`) ⇒ **الخصم = `0`**.
   - غير ذلك:
     - `hours = if (tx.amount <= 0) dayScheduledHours else tx.amount`
     - `deduction = minOf(dayRate, hours * (dayRate / dayScheduledHours))`
2. **غياب وردية (`shiftSnapshots.containsKey(tx.clientUuid)`):**
   - تُستخدم اللقطة التاريخية الثابتة `ShiftAbsenceSnapshot` (تعديل الورديات لاحقاً لا يمس الماضي!).
   - نسبة الوردية:
     - `BY_HOURS`: `shiftHours / totalDayShiftHours`
     - `EQUAL_SPLIT`: `1.0 / activeShiftsCountForDay`
   - **هام:** `salaryDeduction = dailyRate * ratio` **يُخصم دائماً حتى لو كان `withSpending == false`!** (عكس الغياب غير المربوط بوردية!).
   - الصرفة للغياب بالوردية: إذا `withSpending == true && !isSpendingDeductedFromSalary` يُسجَّل `externalSpendingCharge` منفصلاً ولا يُطرح من الراتب.
3. **الغياب السابق (`priorAbsenceCount`):**
   - `priorAbsenceDeduction += priorAbsenceCount * currentDailyRate`.

### 5.4 معادلة صافي الرصيد (`netBalance`)
- `accumulatedEarned = maxOf(0.0, priorGrossEarned - priorAbsenceDeduction)` (أو مجموع قطع الأيام السابقة).
- `todayPendingEarned = maxOf(0.0, todayGrossEarned - todayAbsenceDeduction)` (أو قطع اليوم).
- **إن كانت الصرفة تُخصم من الراتب (`isSpendingDeductedFromSalary == true`):**
  $$\text{netBalance} = \text{accumulatedEarned} + \text{openingBalance} + \text{totalDeposits} - \text{totalSpendings} - \text{totalDraws}$$
- **إن كانت الصرفة خارج الراتب (`isSpendingDeductedFromSalary == false`):**
  $$\text{netBalance} = \text{accumulatedEarned} + \text{openingBalance} + \text{totalDeposits} - \text{totalDraws}$$
- **تنبيه تشغيلي مهم (سطور `260-289`):** `totalSpendings` و`totalDraws` و`totalDeposits` تشمل حركات **اليوم الحالي** فوراً، بينما `accumulatedEarned` لا يشمل راتب اليوم إلا بعد منتصف الليل!

### 5.5 أمثلة رقمية تطبيقية
1. **عامل شهري (راتب `150,000`، اليومية = `5,000`، بدء قبل `10` أيام + اليوم، إجازة يوم `1`، غياب `3` ساعات من أصل `12` ساعة، صرفة داخل الراتب `15,000`، سحبية `20,000`، رصيد افتتاحي `10,000`):**
   - أيام سابقة مستحقة (مع خصم يوم الإجازة) = `9 × 5,000 = 45,000`
   - خصم الغياب = `3 × (5,000 / 12) = 1,250`
   - `accumulatedEarned = 45,000 - 1,250 = 43,750`
   - `todayPendingEarned = 5,000` (معلّق لمنتصف الليل)
   - `netBalance = 43,750 + 10,000 - 15,000 - 20,000 = 18,750`
2. **غياب وردية (`BY_HOURS`، يومية `6,000`، وردية صباحية `8` ساعات + مسائية `4` ساعات = `12` ساعة، غاب المسائية):**
   - النسبة = `4 / 12 = 1/3` ⇒ `salaryDeduction = 2,000` (يُخصم حتى لو اختار «بدون صرفة»!).
3. **عامل قطعة (أنتج أمس `100` قطعة × `250` = `25,000`، أنتج اليوم `40` قطعة × `250` = `10,000`، سحب `8,000`):**
   - `accumulatedEarned = 25,000`، `todayPendingEarned = 10,000`، `netBalance = 25,000 - 8,000 = 17,000`.

### 5.6 التصفية وإعادة إصلاح التسويات (`computeSettlementPlan` & `computeSettlementRepairs`)
- عند التصفية الأولى يُنشأ سجل `OPENING_BALANCE` لحفظ الرصيد الافتتاحي الأصلي (لمنع مضاعفة الرصيد لاحقاً أثناء `computeSettlementRepairs`).
- عند إعادة حساب التسويات، **أي تسوية داخل فترة مقفلة (`AccountClosure`) لا يُعاد حسابها أو تعديلها أبداً**.

---

## 6. دورة الاشتراك والتجربة المجانية والتفعيل والقراءة فقط

1. **بدء التجربة المجانية (`GuestTrialManager`):**
   - القيم الافتراضية المحلية في `CompanyAndTrialModels.kt:91-96`: **`5` أيام أو `20` عملية**، `1` موظف للفردي و`3` للمؤسسة.
   - **تعارض موثق بين الطبقات:** `SyncDatabase.kt:46` يضع `DEFAULT 150` عملية، وSQL `20261221_restore_profile_linking_schema.sql` يضع `30` يوماً في تعريف الجدول و`15` يوماً كاحتياطي في الدوال، و`DeviceIdentityProvider.kt:53` يعلق على `15` يوماً! (تُعتمد قيمة `trial_config` من الخادم عند الاتصال).
2. **حماية ضد التلاعب (`LicenseSecurityManager.kt`):**
   - ختم HMAC-SHA256 في Android Keystore لحقول `LocalAccountEntity` لمنع تعديل SQLite.
   - ساعة رتيبة (`recordMonotonicClockAnchor` + `isClockRewindDetected`) تكشف إرجاع ساعة الجهاز للخلف (هامش `15` دقيقة).
   - **فجوة أمنية متوسطة:** إذا رمى Keystore أي استثناء، يرجع صامتاً إلى مفتاح ثابت داخل الكود `"SmartWorkerAccount::LicenseHmacFallbackV1"`.
3. **حالات الحساب (`AccountStatus`):** `TRIAL` → `ACTIVE` → `GRACE_PERIOD` (`3` أيام افتراضياً) → `EXPIRED` / `PENDING_PAYMENT` / `SUSPENDED` / `BLOCKED`.
4. **شاشة الدفع والباقات (`SubscriptionPaywallDialog`):**
   - الدفع اليدوي (تحويل/حوالة): ينشئ `CachedPaymentEntity` محلياً ويرسل `submit_manual_payment_request` للسحابة + فتح واتساب الإدارة لإرسال الإيصال.
   - الدفع الإلكتروني المؤتمت: جاهز عبر Edge Function `payment-webhook` بتحقق `HMAC-SHA256` (`PAYMENT_WEBHOOK_SECRET`) يستدعي `apply_verified_payment`. **التكامل الفعلي مع بوابة دفع خارجية (Stripe/PayTabs/Moyasar) غير مفعّل/غير متحقق منه من الكود.**
5. **إنفاذ وضع القراءة فقط (`SalaryRepository.checkWriteAllowed`):**
   - كل عملية كتابة في `SalaryRepository` (إضافة/تعديل/حذف حركة، إعدادات، راتب، صرفة، إجازة، قطعة، عملة، إقفال) تمر عبر `SyncManager.canPerformWriteOperation`.
   - إذا انتهى الاشتراك/التجربة ⇒ ترمي `WriteAccessBlockedException` وتتحول الواجهة إلى قراءة فقط مع إمكانية العرض والطباعة والنسخ الاحتياطي وتصدير البيانات.
6. **الإعلانات (`AdMobManager.kt`):**
   - تُعطَّل الإعلانات للمشتركين المعفيين (`isAdFreeAccount`).
   - **ملاحظة حرجة للإنتاج:** رغم وجود `APP_ID` الحقيقي، لا تزال `BANNER_ID` و`INTERSTITIAL_ID` و`REWARDED_ID` تستخدم **معرفات الاختبار الرسمية من Google!**

---

## 7. معمارية السحابة وقواعد البيانات (Supabase + Room + Storage)

### 7.1 قواعد البيانات المحلية
- **`AppDatabase` (الإصدار `21`، ملف منفصل لكل موظف `salary_db_<name>`):**
  1. `salary_settings` (مع `employeeNumber`, `contactPhone`, `contactEmail`, `employeeNotes`, `workMode`, إلخ)
  2. `transactions` (`clientUuid` فريد، `withSpending`, `lockedClosureUuid`, `isDeleted` للحذف الناعم)
  3. `currencies`
  4. `salary_histories`
  5. `spending_histories`
  6. `leave_records`
  7. `piece_types`
  8. `weekly_work_schedules` *(ملاحظة: `WeeklyWorkScheduleDao` غير محقون في `SalaryRepository`؛ التخزين الفعلي يعتمد على `LocalWorkScheduleStore` في `SharedPreferences`!)*
  9. `account_closures`
- **`SyncDatabase` (`core_sync_database` الإصدار `6`):**
  1. `local_account`
  2. `install_events_local`
  3. `sync_queue` (كيانات الطابور الـ 10: `ACCOUNT_CLOSURE`, `CURRENCY`, `LEAVE`, `PAYMENT_REQUEST`, `PIECE_TYPE`, `PROFILE`, `SALARY_HISTORY`, `SPENDING_HISTORY`, `TRANSACTION`, `WORKER`)
  4. `cached_subscription_plans`
  5. `cached_payments`

### 7.2 جداول Supabase SQL (`25` جدولاً موثقاً في المستودع)
| الفئة | الجداول | الوظيفة |
|---|---|---|
| **الهوية والربط** | `profiles`, `profile_auth_identities`, `profile_link_challenges`, `devices`, `install_events` | الملفات الشخصية، ربط البريد/Google/الهاتف، الأجهزة، التثبيتات |
| **الاشتراكات والدفع** | `trial_config`, `trial_install_registry`, `subscription_plans`, `subscriptions`, `access_grants`, `payments` | سياسة التجربة ومنع إعادة استخدامها، الباقات، الاشتراكات، الصلاحيات، المدفوعات |
| **الإحالات والإدارة** | `referrals`, `reward_sms_requests`, `admin_actions` | نظام الإحالات والمكافآت ورسائل SMS وسجل التدقيق الإداري |
| **المزامنة التشغيلية** | `sync_events`, `company_settings`, `company_work_schedules`, `worker_accounts`, `worker_currencies`, `worker_transactions`, `worker_salary_histories`, `worker_spending_histories`, `worker_leaves`, `worker_piece_types`, `account_closures` | طابور الأحداث Idempotent (`event_id`)، إعدادات المؤسسة، العمال، الحركات، التواريخ، الإجازات، القطع، والإقفالات |

- **الأمان والعزل:** تم إحصاء `96` سياسة RLS (`CREATE POLICY`) في ملفات SQL، مع ربط الملكية عبر `auth.uid()` و`profile_auth_identities` ومنع تلاعب العميل بصلاحياته عبر Trigger `prevent_client_access_tampering`.
- **Supabase Storage:** حاوية واحدة **`worker-backups`** تحفظ ملف `<ownerId>/latest_backup.json.gz` (مع دعم استعادة النسخ القديمة `latest_backup.zip`).
- **Edge Functions:**
  - `supabase/functions/payment-webhook/index.ts`: استقبال إشعارات الدفع الموقّعة HMAC-SHA256.
  - `supabase/functions/smart-sms-gateway/index.ts`: بوابة إرسال OTP بالعربية عبر `SMART_SMS_GATEWAY_URL`.

### 7.3 جميع RPCs المستدعاة من Android (`25` دالة)
| المجموعة | الدوال |
|---|---|
| **الحساب والمصادقة والربط** | `bootstrap_offline_account`, `ensure_current_profile`, `fetch_account_status`, `is_current_admin`, `link_current_auth_phone_identity`, `create_phone_link_challenge`, `complete_phone_link_challenge`, `link_guest_trial_install_to_profile` |
| **المزامنة والبيانات والترقيم والإقفال** | `process_sync_batch`, `pull_user_cloud_data`, `allocate_employee_number`, **`close_worker_period`** *(تعارض مع ملف الهجرة الذي يعرّف `close_account_period`!)*, `record_cloud_backup_metadata` |
| **الدفع** | `create_checkout_payment`, `submit_manual_payment_request` |
| **الإدارة والإحالات** | `admin_get_dashboard_snapshot`, `admin_manage_plan`, `admin_manual_activate_subscription`, `admin_retry_reward_sms`, `admin_review_payment`, `admin_set_worker_suspended`, `admin_update_trial_config`, `admin_update_user_access`, `admin_update_user_tier`, `grant_referral_reward` |

*(دوال SQL أخرى موجودة في ملفات الهجرة وتعمل داخلياً/Triggers: `apply_verified_payment`, `build_account_status_payload`, `claim_or_check_guest_trial`, `close_account_period`, `compute_effective_profile_access`, `enforce_reward_sms_security`, `extract_verified_auth_phone_digits`, `handle_new_auth_user`, `is_profile_owned_by_auth_uid`, `link_auth_identities_by_contact`, `normalize_phone_digits`, `prevent_employee_number_change`, `prevent_locked_period_tx_mutation`, `require_admin_uid`, `resolve_currency_metadata`, `resolve_current_profile`, `sanitize_real_email`, `sync_work_schedules_from_json`).*

---

## 8. دورة النسخ الاحتياطي والمزامنة (إجابات الأسئلة العشرة)

1. **متى يتم النسخ الاحتياطي؟** يدوياً من `BackupDialog` (تصدير محلي أو رفع سحابي فوري)، وتلقائياً عبر `CloudBackupWorker` كل **48 ساعة** (`MIN_AUTO_INTERVAL_MS = 47h`) بشرط وجود إنترنت وحساب سحابي موثّق.
2. **ماذا تحتوي نسخة `.json.gz` (`SMART_WORKER_GZIP_JSON_V2`)؟** جميع العمال (النشطين والمؤرشفين)، إعداداتهم (`SalarySettings` مع تصفير `securityPin`/`securityEnabled`/`biometricEnabled` عند الاستعادة لأسباب أمنية)، العملات، المعاملات (شاملة المحذوفة ناعماً و`lockedClosureUuid` و`withSpending`)، تواريخ الرواتب والصرفة، الإجازات، أصناف القطع، الإقفالات (`accountClosures`)، لقطات غياب الورديات (`shiftAbsenceSnapshotsJson`)، **اعتمادات التقارير اليومية (`approvedReportDays`)**، إعدادات المؤسسة، جداول الدوام والورديات ووضع التوزيع (`updatedAt` للدمج الآمن). **لا تحتوي** على الملفات الصوتية الفعلية (مسار الملف المحلي فقط `voiceNotePath`).
3. **أين تُحفظ النسخة؟** محلياً في الموقع الذي يختاره المستخدم عبر Android SAF (`CreateDocument`)، وسحابياً في `worker-backups/<canonicalOwnerId>/latest_backup.json.gz`.
4. **كيف تتم الاستعادة؟** عبر فحص الملف (`inspectBackupFromBytes`) ثم التحقق من تطابق المالك (`CLOUDBKP-OWNER-MISMATCH`) ثم `BackupManager.executeRestore` (يدعم الدمج أو الاستبدال واختيار عمال محددين). في السحابة، يجرب `latest_backup.json.gz` ثم `latest_backup.gz` ثم `latest_backup.zip`.
5. **كيف تعمل المزامنة السحابية؟** مزدوجة (المرحلة 1 مكتملة، المرحلة 2 لم تبدأ): طابور `sync_queue` يرسل الأحداث عبر `process_sync_batch` (كل `6` ساعات أو فوراً عند الاتصال أو يدوياً)، **بالإضافة** إلى ملف `.json.gz` الشامل في Storage.
6. **ماذا يحدث عند إضافة أو تعديل بيانات؟** تُحفظ محلياً فوراً في Room بـ `syncState = "PENDING"` وتُدرج في `sync_queue` مع `eventId` فريد؛ وعند المزامنة تصبح `SYNCED`.
7. **كيف يتصرف التطبيق بدون إنترنت؟** يعمل 100% محلياً (Offline-First) لكل العمليات المالية والطباعة والنسخ المحلي؛ الأحداث السحابية تبقى `PENDING` في `sync_queue` ويُعاد إرسالها بـ Exponential Backoff فور عودة الشبكة.
8. **ماذا يحدث عند الدخول من جهاز آخر؟** يُسحب الحساب عبر `pull_user_cloud_data` وتُستعاد النسخة السحابية `.json.gz` إن لزم مع دمج السجلات بـ `clientUuid`؛ **لكن** الملفات الصوتية لن تنتقل، والبيانات غير المزامَنة محلياً على الجهاز الأول لن تظهر.
9. **كيف يُمنع فقدان أو تكرار البيانات؟** عبر `clientUuid` الفريد في Room وSupabase، و`event_id` الفريد في `sync_events`، والحذف الناعم (`isDeleted = 1` / Tombstones)، وفحص `ownerUserId` قبل الاستعادة.
10. **كيف تُحل التعارضات؟** عبر سياسة **Last-Write-Wins (LWW)** بالمقارنة على `updatedAt` (معمول بها في العمال، المعاملات، إعدادات المؤسسة، جداول الدوام، والورديات)، بينما **الإقفالات المالية (`account_closures`) غير قابلة للكتابة فوقها أبداً**، والأرقام الوظيفية تقفل عند أول رقم صالح.

---

## 9. دورة إدارة الحساب (الإنشاء، الربط، التعديل، الخروج، الاستعادة، الحذف)

| العملية | ما يحدث محلياً | ما يحدث سحابياً | الحالة |
|---|---|---|---|
| **إنشاء حساب** | إنشاء/تحديث `local_account` وحفظ الجلسة مشفرة | إنشاء مستخدم Auth + `profiles` + ربط `install_id_hash` إن وُجد | مكتمل |
| **تعديل البيانات** | تحديث `salary_settings` / `company_settings` | دفع التغييرات عبر `process_sync_batch` | مكتمل |
| **ربط الهاتف بالبريد/Google** | استدعاء `PhoneLinkingSection` وتحديث `local_account.phone` | `create_phone_link_challenge` → OTP → `complete_phone_link_challenge` | مكتمل (اليمن فقط) |
| **ربط البريد بالهاتف** | لا يوجد مسار مستقل مخصص داخل `PhoneLinkingSection` | يتطلب مراجعة/دمج عبر `link_auth_identities_by_contact` | جزئي |
| **تغيير/استعادة كلمة المرور** | `PasswordRecoverySection` في `CloudAuthDialog` | عبر Supabase Auth Recovery / OTP | مكتمل |
| **تسجيل الخروج (`signOutCloudAccount`)** | مسح الجلسة و`GoogleSignInHelper.clearCredentialState`، تصفير `supabaseUserId`/`isAuthenticatedUser`/`isAdmin`، **إبقاء بيانات Room المحلية محفوظة** | إنهاء الجلسة المحلية (لا يحذف أي بيانات على Supabase) | مكتمل |
| **حذف موظف (`deleteUser`)** | يُمنع إن وُجدت حركات؛ إن كان فارغاً يُزال من القائمة ويبقى رقمه محجوزاً | يظل الرقم الوظيفي محجوزاً | مكتمل |
| **حذف الحساب السحابي نهائياً** | **غير موجود في التطبيق!** | **لا يوجد RPC لحذف الحساب (`delete_account`)!** | **مفقود (فجوة حرجة لسياسة Google Play!)** |
| **انتهاء الاشتراك** | قراءة فقط (`canWrite = false`) | رفض الكتابة في `process_sync_batch` وتحويل الأحداث لـ `DEFERRED_ACCESS` | مكتمل |
| **استعادة الحساب / نقل لجهاز جديد** | تسجيل دخول بنفس الهوية → سحب البيانات + استعادة `.json.gz` | دمج من Supabase + `worker-backups` | مكتمل (باستثناء الملفات الصوتية) |

---

## 10. دليل رسائل المستخدم وأكواد الأخطاء (`124` كوداً منظماً)

يستخدم التطبيق `AppErrorFormatter.withCode(msg, code)` لإلحاق `[كود الخطأ: <CODE>]` بجميع الأخطاء التشغيلية، و`MessageTemplateCatalog` لقوالب الرسائل العربية الموحدة.

| الفئة | أمثلة أكواد الخطأ | السبب | الإجراء المطلوب من المستخدم | معالجة تلقائية؟ |
|---|---|---|---|---|
| **المصادقة والبريد** | `AUTH-INVALID-CREDENTIALS`, `AUTH-EMAIL-NOT-CONFIRMED`, `AUTH-EMAIL-CONFIRM-REQ`, `AUTH-USER-EXISTS`, `AUTH-USER-BANNED`, `AUTH-RATE-LIMIT`, `AUTH-WEAK-PASSWORD`, `AUTH-SIGNUP-DISABLED` | بيانات دخول خاطئة، بريد غير مؤكد، حظر، تجاوز محاولات | تصحيح البيانات/تأكيد البريد/الانتظار | لا |
| **الهاتف وOTP** | `PHONE-COUNTRY-DISABLED`, `PHONE-LEN-9`, `PHONE-CARRIER-UNKNOWN`, `AUTH-OTP-LEN`, `AUTH-OTP-INVALID`, `AUTH-SMS-GATEWAY`, `AUTH-PHONE-PROVIDER-DISABLED`, `AUTH-PHONE-EXISTS` | دولة غير اليمن، طول غير 9، بادئة غير يمنية، رمز خاطئ، عطل بوابة SMS | إدخال رقم يمني صحيح أو إعادة إرسال الرمز | لا |
| **ربط الهاتف** | `AUTH-LINK-CHALLENGE`, `AUTH-LINK-CHALLENGE-EXPIRED`, `AUTH-LINK-OTP`, `AUTH-LINK-COMPLETE`, `AUTH-LINK-OFFLINE` | انتهاء مهلة التحدي، انقطاع إنترنت، رمز خاطئ | إعادة طلب رمز ربط جديد مع إنترنت | لا |
| **Google OAuth** | `GSI-CFG-MISSING`, `GSI-GMS-*`, `GSI-NO-CRED`, `GSI-CANCEL`, `GSI-CANCEL-TECH`, `OAUTH-BROWSER`, `OAUTH-PKCE`, `OAUTH-OFFLINE` | غياب `GOOGLE_WEB_CLIENT_ID`، خدمات Play غير جاهزة، إلغاء | استخدام الدخول عبر المتصفح أو التحقق من Google Play | يسقط تلقائياً للخيار الثاني |
| **النسخ المحلي والسحابي** | `BACKUP-BUSY`, `BACKUP-EMPTY-WORKERS`, `BACKUP-EXPORT`, `BACKUP-SAVE`, `BACKUP-SHARE-MISSING`, `CLOUDBKP-AUTH-REQUIRED`, `CLOUDBKP-NOT-FOUND`, `CLOUDBKP-OWNER-MISMATCH`, `CLOUDBKP-CORRUPT`, `CLOUDBKP-UPLOAD`, `CLOUDBKP-DOWNLOAD` | عملية جارية، عدم وجود عمال، عدم تسجيل دخول، نسخة تخص حساباً آخر، تلف ملف | تسجيل الدخول/الاتصال/اختيار ملف صحيح | إعادة محاولة للانقطاع فقط |
| **المزامنة والاتصال** | `SYNC-OFFLINE`, `SYNC-AUTH-REQUIRED`, `SYNC-BATCH`, `SYNC-SESS`, `SYNC-RETRY`, `SYNC-CLOSE`, `SYNC-CFG-MISSING`, `*-NET-TIMEOUT`, `*-NET-DNS`, `*-NET-SSL` | غياب إنترنت، انتهاء جلسة، رفض خادم | التحقق من الإنترنت أو إعادة تسجيل الدخول | نعم (WorkManager Backoff) |
| **الإدارة** | `ADMIN-FORBIDDEN`, `ADMIN-FORBIDDEN-ANON`, `ADMIN-FORBIDDEN-ROLE`, `ADMIN-OFFLINE`, `ADMIN-REFERRAL-ALREADY-GRANTED` | حساب غير أدمن أو أوفلاين أو مكافأة مكررة | الدخول بحساب أدمن مع إنترنت | لا |
| **التنبيهات المالية والتأكيد** | `TRIAL_EXPIRED_MESSAGE`, `LOCKED_PERIOD_MESSAGE_AR`, `LOCKED_SETTLEMENT_MESSAGE_AR`, `DUPLICATE_CLOSURE_MESSAGE_AR` | انتهاء تجربة/اشتراك أو محاولة تعديل فترة مقفلة | التجديد أو اختيار تاريخ بعد الإقفال | منع فوري داخل Repository |
| **رسائل النجاح والتذكيرات** | `WELCOME`, `BACKUP_CREATED`, `BACKUP_RESTORED`, `REFERRAL_GRANTED`, «تم حفظ ساعات وأيام الدوام محلياً» | إتمام العمليات بنجاح | لا يوجد | منع التكرار بـ `SharedPreferencesMessageDeduplicationStore` |

---

## 11. مصير البيانات والحساب عند كل نهاية استخدام

| السيناريو | مصير البيانات المحلية على الهاتف | مصير البيانات السحابية (Supabase + Storage) |
|---|---|---|
| **انتهاء التجربة المجانية** | تبقى كاملة (وضع قراءة فقط) | تبقى محفوظة (إن كان الحساب موثقاً)؛ تُحظر الكتابة الجديدة |
| **انتهاء الاشتراك وعدم التجديد** | تبقى كاملة (وضع قراءة فقط) | تبقى كاملة؛ الأحداث الجديدة تتحول إلى `DEFERRED_ACCESS` |
| **ترك التطبيق لفترة طويلة** | تبقى محفوظة كما هي | تبقى محفوظة (لا توجد سياسة حذف تلقائي للحسابات الخاملة) |
| **تسجيل الخروج** | **تبقى محفوظة** على الجهاز، وتُزال الجلسة فقط | تبقى كاملة وآمنة على السحابة |
| **تغيير الهاتف** | لا تنتقل إلا باستعادة نسخة `.json.gz` أو المزامنة | تُستعاد بالكامل عند الدخول بنفس الحساب **(ما عدا التسجيلات الصوتية)** |
| **حذف التطبيق (Uninstall)** | تُحذف قواعد Room و`SharedPreferences` (ما لم يشملها Android Auto Backup) | تبقى محفوظة بالكامل؛ بصمة `installIdHash` تمنع إعادة التجربة بعد التثبيت |
| **استعادة نسخة احتياطية** | تدمج أو تستبدل حسب اختيار المستخدم مع الحفاظ على أقفال الفترات | تُرفع عند المزامنة/النسخ التالي |
| **حذف الحساب نهائياً** | **غير مدعوم حالياً** | **غير مدعوم حالياً** (يتطلب بناء مسار وتطبيق RPC متوافق مع سياسة Google Play) |

---

## 12. جدول تحليل الملفات البرمجية (مفحوص فعلياً)

### 12.1 ملفات Android الرئيسية (`app/src/main/java/com/example/` — `68` ملفاً، `60,423` سطراً)
| الملف | الأسطر | المسؤولية | القسم / الشاشات المرتبطة | الجداول / RPCs |
|---|---:|---|---|---|
| `MainActivity.kt` | 70 | نقطة الدخول، Edge-to-Edge، السمة، OAuth callback، TTS تذكير | تشغيل التطبيق | — |
| `MainApplication.kt` | 70 | تهيئة Repository، الحساب أوفلاين، AdMob، جدولة المزامنة | تشغيل التطبيق | `local_account` |
| `data/Entities.kt` | 177 | كيانات Room v21 الـ 9 | قاعدة البيانات المحلية | جميع جداول `AppDatabase` |
| `data/Dao.kt` | 253 | واجهات الاستعلام الـ 9 | قاعدة البيانات المحلية | جميع جداول `AppDatabase` |
| `data/AppDatabase.kt` | 838 | بناء Room v21 + هجرات 1→21 + فحص سلامة SQLite + نسخ ذري | قاعدة البيانات والنسخ | `salary_db_<worker>` |
| `data/SalaryRepository.kt` | 368 | بوابة البيانات وحارس الكتابة `checkWriteAllowed` و`AccountClosureGuard` | جميع الشاشات المالية | `AppDatabase` + `SyncDatabase` |
| `sync/SyncEntities.kt` | 150 | كيانات `SyncDatabase` v6 | المزامنة والاشتراك | `local_account`, `sync_queue`, إلخ |
| `sync/SyncDao.kt` | 113 | استعلامات طابور المزامنة والباقات والمدفوعات | المزامنة والاشتراك | `core_sync_database` |
| `sync/SyncDatabase.kt` | 131 | بناء وهجرات `SyncDatabase` 1→6 | المزامنة والاشتراك | `core_sync_database` |
| `sync/SupabaseClient.kt` | 4,021 | عميل HTTP REST/Auth/RPC/Storage (`worker-backups`) | السحابة | 25 RPC + Storage |
| `sync/SyncManager.kt` | 5,420 | محرك المزامنة، الاسترداد السحابي، الأدمن، الترقيم، تسجيل الخروج | السحابة والأدمن | `process_sync_batch`, `pull_user_cloud_data`, إلخ |
| `sync/SyncScheduler.kt` | 64 | جدولة `SyncWorker` (6س) و`CloudBackupWorker` (48س) | الخلفية | WorkManager |
| `sync/SyncWorker.kt` / `CloudBackupWorker.kt` | 24 / 26 | عمال الخلفية للمزامنة والنسخ | الخلفية | WorkManager |
| `sync/DeviceIdentityProvider.kt` | 108 | بصمة الجهاز (`ANDROID_ID` SHA-256) | التجربة والأمان | `sync_identity_prefs` |
| `sync/LicenseSecurityManager.kt` | 339 | ختم HMAC للترخيص + حماية الساعة الرتيبة | الأمان والترخيص | `license_integrity_seal_v1` |
| `sync/MoneyUtils.kt` | 143 | تقريب وتنسيق المبالغ | المحرك المالي | — |
| `sync/AppIntegrityHelper.kt` | 145 | فحص سلامة التطبيق | الأمان | — |
| `backup/BackupManager.kt` | 3,132 | تصدير/استيراد/فحص/دمج `.json.gz` وSQLite وZIP | النسخ الاحتياطي | `AppDatabase` + `SharedPreferences` |
| `backup/CloudBackupManager.kt` | 448 | رفع وتنزيل `latest_backup.json.gz` لـ Supabase Storage | النسخ السحابي | `record_cloud_backup_metadata` + Storage |
| `backup/CompressedJsonBackupCodec.kt` | 905 | ترميز وفك ترميز `SMART_WORKER_GZIP_JSON_V2` | النسخ الاحتياطي | — |
| `viewmodel/SalaryViewModel.kt` | 6,069 | إدارة الحالة والعمليات المالية والتسجيل والأدمن والتحديثات | جميع الواجهات | `SalaryRepository`, `SyncManager`, `BackupManager` |
| `ui/SalaryApp.kt` | 12,800 | الموجه الرئيسي + الشاشة الرئيسية + 17 نافذة/شاشة فرعية | الأساسية والعمليات والتقارير | — |
| `ui/OnboardingAndEnterpriseUi.kt` | 1,602 | شاشة التهيئة + مركز المؤسسة + إعدادات الشركة + محرر الدوام | التهيئة والمؤسسة | `CompanySettingsStore`, `LocalWorkScheduleStore` |
| `ui/WorkShiftManagementDialog.kt` | 802 | إدارة الورديات ووضع التوزيع | الورديات | `LocalShiftStore` |
| `ui/PhoneAuthComponents.kt` | 1,767 | دخول الهاتف اليمني + استعادة كلمة المرور + ربط الهاتف | المصادقة | Supabase Auth |
| `ui/SubscriptionAndAuthDialogs.kt` | 2,086 | نافذة الدخول السحابي + Paywall + باقة المؤسسة المخصصة | الدخول والاشتراك | `submit_manual_payment_request` |
| `ui/AccountSyncDialog.kt` | 1,240 | حالة الحساب والمزامنة والإحالات وتسجيل الخروج | الحساب والمزامنة | `SyncManager` |
| `ui/BackupRestoreDialogs.kt` | 1,081 | نوافذ النسخ الاحتياطي والاستعادة والاختيار | النسخ الاحتياطي | `BackupManager` |
| `ui/AdminDashboardDialog.kt` | 1,936 | لوحة الأدمن الرئيسية + تبويبات المدفوعات/الباقات/التجربة/التدقيق | الإدارة | `admin_*` RPCs |
| `ui/AdminDashboardSubDialogs.kt` | 1,083 | نوافذ إدارة المستخدم/الباقة/مراجعة الدفع | الإدارة | `admin_*` RPCs |
| `ui/AdminReferralsTab.kt` / `AdminReferralRewardModal.kt` | 607 / 853 | الإحالات ومنح المكافآت وSMS | الإدارة | `grant_referral_reward`, `admin_retry_reward_sms` |
| `ui/AdminWorkerAccountsTab.kt` | 535 | تبويب عمال المشتركين وتعليق العامل | الإدارة | `admin_set_worker_suspended` |
| `ui/theme/{AppDesignSystem,Color,Theme,Type}.kt` | 446 إجمالي | نظام التصميم الموحد + الشعار الرسمي + خطوط Cairo/IBM Plex | التصميم العام | — |
| `util/SalaryCalculationEngine.kt` | 738 | محرك الحسابات المالية والاستحقاق والتصفية والإصلاح | الحسابات المالية | — |
| `util/WorkScheduleModels.kt` | 622 | جداول الدوام الأسبوعية + `DailyReportApprovalStore` | الدوام والتقارير | `SharedPreferences` |
| `util/WorkShiftModels.kt` | 692 | الورديات + `ShiftAbsenceSnapshot` + `LocalShiftStore` | الورديات | `SharedPreferences` |
| `util/AccountClosureModels.kt` | 407 | نموذج وحارس الإقفالات المالية غير القابلة للتعديل | الإقفال والتدوير | `account_closures` |
| `util/CompanyAndTrialModels.kt` | 508 | إعدادات المؤسسة وسياسة وحالة التجربة المجانية | المؤسسة والتجربة | `SharedPreferences` |
| `util/EmployeeRegistryManager.kt` | 375 | ترقيم الموظفين المستقل + منع إعادة الاستخدام + Aliases | إدارة الموظفين | `salary_app_prefs` |
| `util/PdfPrintHelper.kt` | 2,431 | توليد كشوفات HTML RTL، طباعة، مشاركة يدوية | التقارير والطباعة | `FileProvider` |
| `util/AppErrorFormatter.kt` | 134 | تنسيق أكواد الأخطاء الموحدة `[كود الخطأ: ...]` | جميع رسائل الخطأ | — |
| `util/MessageTemplateCatalog.kt` / `MessageEventDispatcher.kt` | 725 / 346 | قوالب الرسائل العربية ومنع تكرار الإرسال | الإشعارات والرسائل | `smart_worker_message_ledger` |
| `util/AppNotificationHelper.kt` | 344 | إشعارات الاشتراكات والمكافآت | الإشعارات | `NotificationManager` |
| `util/ReminderHelper.kt` / `ReminderAlarmReceiver.kt` / `BootReceiver.kt` | 108 / 195 / 45 | التذكير اليومي وإعادة جدولته بعد إعادة التشغيل | التذكيرات | `AlarmManager` |
| `util/GoogleSignInHelper.kt` | 371 | CredentialManager + OAuth | تسجيل الدخول | Google Identity |
| `util/PhoneCountryAndCarrierHelper.kt` / `SimSubscriptionHelper.kt` | 181 / 116 | تحقق الرقم اليمني وكشف المشغل وقراءة الشريحة | مصادقة الهاتف | — |
| `util/AdMobManager.kt` | 368 | إدارة إعلانات AdMob (لافتة + بيني) | الإعلانات | Google Mobile Ads |
| `util/SecurePrefsHelper.kt` | 185 | تشفير الأسرار (AES-GCM Keystore) وتجزئة PIN (PBKDF2) | الأمان | Android Keystore |
| `util/AppPreferencesStore.kt` / `AppLanguage.kt` | 179 / 337 | تفضيلات اللغة والسمة والصوت المستقلة محلياً | الإعدادات | `app_global_prefs` |
| `util/LeaveUtils.kt` / `AbsenceUtils.kt` | 123 / 122 | أدوات الإجازات وتحليل ساعات الغياب | الحضور والغياب | — |
| `util/SpeechRecognizerHelper.kt` / `VoiceRecorderHelper.kt` / `ArabicTtsHelper.kt` / `ArabicNumbersToWords.kt` | 135 / 100 / 53 / 75 | الصوت، التسجيل، النطق، تفقيط الأرقام | الصوت | — |
| `util/InviteReferralHelper.kt` | 268 | مشاركة وروابط الإحالات | الإحالات | — |
| `util/GeminiVoiceParser.kt` | 288 | **كود ميت غير مستخدم** يعتمد `BuildConfig.GEMINI_API_KEY` | — | غير مستدعى |

### 12.2 ملفات Supabase (`17` ملفاً، `15,382` سطراً) ولوحة الويب
- `supabase/schema_phase1.sql` (`703`)، `schema_phase2_subscriptions.sql` (`3,373`)، `audit_and_referrals_upgrade.sql` (`1,463`)، `fix_phone_profile_linking.sql` (`2,484`).
- `supabase/migrations/`: `20261221_fix_grant_referral_reward_rpc.sql` (`480`)، `20261221_restore_profile_linking_schema.sql` (`1,994`)، `20261223_phase1_absence_with_spending.sql` (`394`)، `20261224_phase2_spending_histories.sql` (`722`)، `20261225_phases3_4_5_employees_company_trial.sql` (`1,141`)، `20261226_phase6_work_schedules.sql` (`904`)، `20261227_phase8_account_closures.sql` (`1,095`).
- `supabase/verify_*.sql` (`4` ملفات تحقق)، `supabase/functions/payment-webhook/index.ts` (`109`)، `supabase/functions/smart-sms-gateway/index.ts` (`132`).
- `admin-dashboard/index.html` (`774`).

---

## 13. تقرير الأخطاء والنواقص والتعارضات (مصنف حسب الخطورة)

> **ملاحظة:** لم يتم إصلاح أي من المشاكل التالية التزاماً بشرط القراءة فقط قبل مراجعة التقرير والموافقة الصريحة.

### 🔴 حرجة (Critical)
1. **انحراف (Drift) بين RPC الإقفال في Android وملف الهجرة في المستودع**
   - **الموقع:** `app/src/main/java/com/example/sync/SupabaseClient.kt:2753` مقابل `supabase/migrations/20261227_phase8_account_closures.sql:39,326`.
   - **السبب الجذري:** التطبيق يستدعي `close_worker_period` ويقرأ أولاً `period_closures`، بينما ملف الهجرة في المستودع ينشئ `account_closures` وRPC باسم `close_account_period`.
   - **الأثر:** أي إعادة نشر/تهيئة لقاعدة بيانات من هذا المستودع ستكسر الإقفال السحابي بخطأ `PGRST202`!
2. **تضارب الترقيم الوظيفي الجديد (يبدأ من `1`) مع الخادم وملف النسخ المضغوط (يشترطان `>= 101`)**
   - **الموقع:** `EmployeeRegistryManager.kt:15` مقابل `CompressedJsonBackupCodec.kt:64,127` مقابل `supabase/migrations/20261225_phases3_4_5_employees_company_trial.sql:53,65,74,160`.
   - **السبب الجذري:** الترقيم المحلي نُقل إلى `1+` مع عزل النطاقات، لكن `CompressedJsonBackupCodec` ما زال يفرض `coerceAtLeast(101)`، وRPC `allocate_employee_number` يرفع استثناءً لأي رقم `< 101`.
   - **الأثر:** فشل تخصيص/مزامنة الأرقام `1..100` سحابياً أو تجاهلها في الفهرس الفريد والنسخة الاحتياطية!
3. **غياب ميزة حذف الحساب السحابي نهائياً (In-App Account Deletion)**
   - **الموقع:** غير موجود في `ui/` أو `SyncManager.kt` أو `supabase/`.
   - **الأثر:** مخالفة محتملة لسياسة Google Play للتطبيقات التي تسمح بإنشاء حسابات، وعجز المستخدم عن مسح بياناته السحابية نهائياً.

### 🟠 عالية (High)
4. **معاينة كشف الحساب (`StatementPreviewDialog`) تسقط جميع الفلاتر عند الطباعة والمشاركة**
   - **الموقع:** `app/src/main/java/com/example/ui/SalaryApp.kt:1262-1290`.
   - **السبب الجذري:** `onPrint` يمرر قيماً ثابتة (`startDateFilter = null, endDateFilter = null, balanceDisplayMode = "AFTER_EACH_TX", transactionTypeFilter = "ALL"`)، و`onShare` يسقط الفلاتر و`salaryHistories` و`leaves` والورديات!
   - **الأثر:** يطبع أو يشارك المستخدم كشفاً مختلفاً عما شاهده في المعاينة!
5. **تسريب/فقدان النطاق (`scope`) للترقيم الوظيفي في النسخ الاحتياطي والمزامنة**
   - **الموقع:** `BackupManager.kt:565-566, 1908-1912, 1967-1971` و`SyncManager.kt:3587-3592, 3633-3637`.
   - **السبب الجذري:** استدعاءات `readUsedNumbers`, `getNextCounterValue`, `mergeExternalRegistryState` لا تمرر `scope`.
   - **الأثر:** قد لا تنتقل أرقام النطاقات الجديدة (`INDIVIDUAL` / `ENTERPRISE_<ownerId>`) عند الاستعادة أو المزامنة، أو تتصادم عبر المؤسسات.
6. **معرفات وحدات إعلانات AdMob الإنتاجية لا تزال معرفات اختبار!**
   - **الموقع:** `app/src/main/java/com/example/util/AdMobManager.kt:61-63`.
   - **الأثر:** لن يحقق التطبيق أي عائد إعلاني حقيقي عند النشر (رغم أن التعليق يقول إنها معرفات حقيقية).
7. **عدم نسخ أو مزامنة الملفات الصوتية الفعلية**
   - **الموقع:** `CompressedJsonBackupCodec.kt:194` و`SyncManager.kt:3748`.
   - **الأثر:** عند استرجاع النسخة على جهاز جديد أو من السحابة، يظهر النص/المسار المحلي القديم لكن التسجيل الصوتي الفعلي مفقود.

### 🟡 متوسطة (Medium)
8. **تناقض سلوك خيار «بدون صرفة» في الغياب**
   - **الموقع:** `SalaryCalculationEngine.kt:166` (الغياب العادي «بدون صرفة» **لا يُخصم** من الراتب) مقابل `WorkShiftModels.kt:303` (غياب الوردية «بدون صرفة» **يُخصم** دائماً من الراتب).
   - **الأثر:** إرباك محاسبي محتمل للمستخدم عند استخدام نفس التسمية لمعنيين مختلفين.
9. **رسالة «اعتماد التقرير اليومي» لا تعكس التنفيذ الفعلي**
   - **الموقع:** `SalaryViewModel.kt:457-466`.
   - **الأثر:** تقول الرسالة «وترحيل مستحقات اليوم» بينما الكود يحفظ التاريخ فقط في `DailyReportApprovalStore` بدون قيد ترحيل أو قفل فعلي.
10. **تضارب قيم التجربة المجانية الافتراضية عبر الطبقات**
    - **الموقع:** `CompanyAndTrialModels.kt:94-95` (`5` أيام / `20` عملية) مقابل `SyncDatabase.kt:46` (`150` عملية) مقابل `20261221_restore_profile_linking_schema.sql:236,1152` (`30` يوماً / `15` يوماً).
11. **طلب أذونات خطيرة (`RECORD_AUDIO`, `POST_NOTIFICATIONS`) فور فتح التطبيق**
    - **الموقع:** `SalaryApp.kt:416-428`، إضافة لعدم فحص `canScheduleExactAlarms()` عند جدولة `SCHEDULE_EXACT_ALARM`.
12. **موافقة الرسائل التسويقية (`auth_marketing_consent_checkbox`) محلية فقط**
    - **الموقع:** `SubscriptionAndAuthDialogs.kt` (`SharedPreferences` فقط؛ لا تُزامَن لجدول `profiles`).
13. **عدم عرض رقم الموظف ورقم الهاتف على بطاقة العامل في `WorkerAccountsDialog`**
    - **الموقع:** `SalaryApp.kt:8086-8109`.
14. **تجاهل `notification_action` عند النقر على إشعارات الاشتراك والإدارة**
    - **الموقع:** `AppNotificationHelper.kt:121` مقابل `MainActivity.kt:37-58`.
15. **بديل HMAC الثابت داخل الكود (`LicenseSecurityManager.kt:308-314`)**
    - **الأثر:** يُضعف مقاومة التلاعب إذا فشل Android Keystore في أي جهاز حقيقي.
16. **نقص الميزات في لوحة الويب `admin-dashboard/index.html` مقارنةً بلوحة Android**
    - ينقصها: الإحالات والمكافآت، إعادة إرسال SMS، تعليق العمال، تغيير فئة الحساب.
17. **وجود `isMinifyEnabled = false` في بناء Release (`app/build.gradle.kts:64`)**
    - يزيد حجم APK ويترك أسماء الأصناف قابلة للقراءة عند الهندسة العكسية.

### 🟢 منخفضة (Low)
18. **كود ومكتبات ميتة/غير مستخدمة:** `GeminiVoiceParser.kt` (غير مستدعى، يشير لـ `BuildConfig.GEMINI_API_KEY`)، ومكتبتا `firebase-ai` و`firebase-appcheck-recaptcha` في `app/build.gradle.kts:134,145` بدون استدعاءات في الكود.
19. **تعليقات برمجية قديمة غير متوافقة:** `Entities.kt:34` (`>=101`)، و`DeviceIdentityProvider.kt:53` (`15-day free trial`).
20. **تضمين `WeeklyWorkScheduleDao` في `AppDatabase` دون حقنه في `SalaryRepository`** (يعمل النظام عبر `LocalWorkScheduleStore` في `SharedPreferences`).
21. **عدم توفر حقول `openingBalance`, `currency`, `workMode` في كيان Room `AccountClosureEntity`** (موجودة فقط في `AccountClosure` السحابي).
22. **نقص مدة الإنتاج (`startDate`/`endDate`/`daysCount`) لعمليات القطعة المفردة:** سجل `Transaction` يملك `timestamp` واحداً فقط.
23. **مفتاح Supabase Publishable Key الاحتياطي والرابط مضمّنان داخل `app/build.gradle.kts:27,38`** ورقم واتساب الإدارة مضمّن كافتراضي في `SyncEntities.kt:27`.
24. **تأثر `getDatabaseNameForUser(name)`** بتحويل الحروف لصغيرة واستبدال المسافات بـ `_` (احتمال نادر لتصادم اسمين مختلفين يؤولان لنفس اسم الملف).
25. **إلزام رقم الهاتف باليمن فقط (`+967`)** بينما الـ 9 دول الأخرى معطلة (`isEnabled = false`).
26. **المزامنة المزدوجة ما زالت نشطة (المرحلة 2 لم تبدأ):** لا يزال `.json.gz` وجداول SQL يُحفظان معاً، ولا توجد مزامنة SQL مباشرة لـ `DailyReportApprovalStore` أو `WorkShifts`.

---

## 14. تقرير ما تم التحقق منه مقابل ما لم يتم التحقق منه

### ✅ تم التحقق منه فعلياً من الكود والاختبارات السابقة
- هيكل وبنية جميع ملفات Kotlin (`68` ملفاً)، وملفات Supabase SQL/TS (`17` ملفاً)، و`admin-dashboard/index.html`.
- جميع معادلات `SalaryCalculationEngine`، `WorkScheduleResolver`، `ShiftCalculator`، و`AccountClosureGuard`.
- جميع الجداول المحلية (Room v21 وSyncDatabase v6) وجداول Supabase الـ 25 وRPCs الـ 25 المستدعاة من Android.
- جميع الشاشات والنوافذ والأزرار والمسارات داخل الـ 12 ملف UI.
- نتيجة البناء والاختبارات الموثقة من آخر دورة قبل هذا التقرير: `48` مجموعة اختبار، `272` اختباراً ناجحاً، `0` فشل، ونجاح `compile_applet`.

### ⚠️ لم يتم التحقق منه (لا يمكن إثباته من القراءة فقط)
- **الحالة الحية (Live) لقاعدة Supabase:** ما هي النسخة المطبّقة فعلياً على الإنتاج من `close_worker_period` مقابل `close_account_period`، ومن `allocate_employee_number`، وقيم جدول `trial_config` الحية، ومفاتيح الأسرار (`SMART_SMS_GATEWAY_URL`, `PAYMENT_WEBHOOK_SECRET`, `GOOGLE_WEB_CLIENT_ID`).
- **الأجهزة الحقيقية / المحاكي:** تجربة تدفق Google Sign-In الحقيقي، استقبال رسائل SMS OTP عبر `smart-sms-gateway`، اختبار البصمة، اختبار `AlarmManager` مع تحسينات البطارية (Doze Mode)، وتجربة الطباعة الفعلية على طابعة خارجية.
- **بوابات الدفع الإلكترونية الآلية:** رغم وجود `payment-webhook`، لم يُتحقق من ربط Stripe/PayTabs/Moyasar فعلياً.
- **صلاحية رابط التحديث الخارجي:** `https://workerapp-4szhbwnr.manus.space` في `update.json`.
- **عدم وجود مستودع `.git` محلي في بيئة العمل:** لا يمكن تنفيذ `git push` مباشرةً من داخل الحاوية.

---

## 15. المخططات البصرية (Mermaid)

### 15.1 رحلة المستخدم الكاملة (من التثبيت حتى نهاية الاستخدام)
```mermaid
flowchart TD
    A[تنزيل وتثبيت APK v1.3.3] --> B[MainApplication.onCreate]
    B --> C[تهيئة أوفلاين + deviceId + جدولة المزامنة 6س]
    C --> D[MainActivity.onCreate + طلب RECORD_AUDIO / POST_NOTIFICATIONS]
    D --> E{هل القفل مفعل؟}
    E -- نعم --> F[AppLockScreen: PIN / بصمة]
    F --> G
    E -- لا --> G{مستخدم جديد بلا بيانات؟}
    G -- نعم --> H[AccountTypeOnboardingScreen]
    H --> H1[اختيار فردي / مؤسسة]
    H1 --> H2[ابدأ التجربة المجانية 5 أيام / 20 عملية]
    H1 --> H3[تسجيل الدخول / إنشاء حساب: بريد / هاتف +967 / Google]
    H1 --> H4[استعادة نسخة احتياطية .json.gz]
    H2 --> I[WelcomeLoginScreen: إضافة/اختيار موظف]
    H3 --> I
    H4 --> I
    G -- لا --> I
    I --> J[الشاشة الرئيسية SalaryApp Scaffold]
    J --> K[عمليات يومية + تقارير PDF + نسخ احتياطي + مزامنة]
    K --> L{حالة الاشتراك}
    L -- نشط/تجربة --> K
    L -- منتهٍ --> M[وضع القراءة فقط + Paywall / تحويل يدوي]
    M -- تفعيل/تجديد --> K
    J --> N[تسجيل خروج: تبقى البيانات المحلية]
```

### 15.2 دورة عمل الموظف اليومية
```mermaid
flowchart LR
    A[إضافة موظف وحجز رقم وظيفي غير قابل للإعادة] --> B[اختيار النمط: شهري أو بالقطعة]
    B --> C[ضبط الدوام الأسبوعي / الورديات / الإجازات]
    C --> D[تسجيل الحركات: صرفة / سحبية / غياب / إيداع / قطعة]
    D --> E{نوع الغياب}
    E -- بدون وردية وبدون صرفة --> E1[لا يُخصم من الراتب]
    E -- غياب وردية --> E2[لقطة ثابتة ShiftAbsenceSnapshot + خصم دائم]
    E -- غياب عادي مع الصرفة --> E3[خصم نسبي حسب ساعات اليوم]
    E1 --> F[الرصيد: السابق فقط netBalance + اليوم معلّق todayPendingEarned]
    E2 --> F
    E3 --> F
    F --> G[اعتماد التقرير اليومي - SharedPreferences]
    G --> H[تصفية وإقفال الفترة: AccountClosure + قفل التعديل]
    H --> I[كشف حساب PDF / معاينة / مشاركة يدوية]
```

### 15.3 دورة البيانات المحلية والسحابية
```mermaid
flowchart TB
    subgraph Local[الجهاز المحلي - Offline-First]
        R1[(AppDatabase v21\nsalary_db_worker)]
        R2[(SyncDatabase v6\ncore_sync_database)]
        SP[(SharedPreferences\nالدوام/الورديات/الاعتمادات/الترقيم)]
        GZIP[ملف النسخة الشاملة\nSMART_WORKER_GZIP_JSON_V2\n.json.gz]
    end
    subgraph Cloud[Supabase Cloud]
        AUTH[Supabase Auth + Smart SMS Gateway]
        SQL[(25 جدول SQL + 96 سياسة RLS\nprocess_sync_batch / pull_user_cloud_data)]
        ST[(Supabase Storage\nworker-backups/ownerId/latest_backup.json.gz)]
        ADM[لوحة الإدارة Android / Web]
    end

    R1 -->|PENDING events| R2
    R2 -->|كل 6س / يدوي / عند الاتصال| SQL
    SQL -->|LWW pull + tombstones| R1
    R1 --> GZIP
    SP --> GZIP
    GZIP -->|CloudBackupWorker كل 48س / يدوي| ST
    ST -->|استعادة + تحقق مالك| GZIP
    GZIP -. لا تشمل .-> VN[التسجيلات الصوتية المحلية]
    AUTH --> SQL
    AUTH --> ST
    ADM --> SQL
```

---

*نهاية الوثيقة — تم إعدادها بدقة من قراءة الشيفرة المصدرية فقط دون أي تعديل على ملفات التطبيق أو قواعد البيانات.*
