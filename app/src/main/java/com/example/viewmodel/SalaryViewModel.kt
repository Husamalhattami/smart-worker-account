package com.example.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.*
import com.example.sync.*
import com.example.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

import org.json.JSONArray
import org.json.JSONObject

data class PieceProductionSummary(
    val pieceName: String,
    val totalQuantity: Double,
    val unitPrice: Double,
    val totalEarned: Double
)

data class SalaryMetrics(
    val daysInMonth: Int = 30,
    val dailyRate: Double = 100.0,
    val elapsedDays: Int = 0,
    val absenceCount: Double = 0.0,
    val workedDays: Double = 0.0,
    val totalSpendings: Double = 0.0,
    val totalDraws: Double = 0.0,
    val totalDeposits: Double = 0.0,
    val earnedSalary: Double = 0.0,
    val netBalance: Double = 0.0,
    val openingBalance: Double = 0.0,
    val totalPiecesProduced: Double = 0.0,
    val workMode: String = "MONTHLY",
    val pieceTypeSummaries: List<PieceProductionSummary> = emptyList()
)

data class AppSecurityState(
    val isEnabled: Boolean = false,
    val pin: String = "",
    val isBiometricEnabled: Boolean = false
)

data class WorkerBalanceItem(
    val workerName: String,
    val currency: String,
    val monthlySalary: Double,
    val startWorkDate: Long,
    val netBalance: Double,
    val statusText: String,
    val workMode: String = "MONTHLY",
    val totalEarned: Double = 0.0,
    val totalDeductions: Double = 0.0,
    val totalPieces: Double = 0.0
)

private data class WorkerBalanceBreakdown(
    val netBalance: Double,
    val totalEarned: Double,
    val totalDeductions: Double,
    val totalPieces: Double
)

data class UpdateInfo(
    val hasUpdate: Boolean = false,
    val versionName: String = "",
    val changelog: String = "",
    val updateUrl: String = "",
    val isMandatory: Boolean = false
)

class SalaryViewModel(application: Application) : AndroidViewModel(application) {

    private val sharedPrefs = application.getSharedPreferences("salary_app_prefs", android.content.Context.MODE_PRIVATE)
    private val securityPrefs = application.getSharedPreferences("app_security_prefs", android.content.Context.MODE_PRIVATE)

    private val _appSecurityState = MutableStateFlow(
        AppSecurityState(
            isEnabled = securityPrefs.getBoolean("security_enabled", false),
            pin = securityPrefs.getString("security_pin", "") ?: "",
            isBiometricEnabled = securityPrefs.getBoolean("biometric_enabled", false)
        )
    )
    val appSecurityState: StateFlow<AppSecurityState> = _appSecurityState.asStateFlow()

    fun updateAppSecurity(enabled: Boolean, pin: String, biometricEnabled: Boolean) {
        securityPrefs.edit()
            .putBoolean("security_enabled", enabled)
            .putString("security_pin", pin)
            .putBoolean("biometric_enabled", biometricEnabled)
            .apply()
        _appSecurityState.value = AppSecurityState(
            isEnabled = enabled,
            pin = pin,
            isBiometricEnabled = biometricEnabled
        )
    }

    val activeUser = MutableStateFlow<String?>(null)
    val registeredUsers = MutableStateFlow<List<String>>(emptyList())
    val alwaysOpenDefaultAccount = MutableStateFlow(sharedPrefs.getBoolean("always_open_default_account", false))
    val defaultAccountName = MutableStateFlow<String?>(sharedPrefs.getString("default_account_name", null))

    fun setAlwaysOpenDefaultAccount(enabled: Boolean, targetUser: String? = null) {
        val editor = sharedPrefs.edit().putBoolean("always_open_default_account", enabled)
        if (enabled) {
            val userToSet = targetUser?.trim() ?: activeUser.value?.trim()
            if (!userToSet.isNullOrBlank()) {
                editor.putString("default_account_name", userToSet)
                defaultAccountName.value = userToSet
            }
        } else {
            editor.remove("default_account_name")
            defaultAccountName.value = null
        }
        editor.apply()
        alwaysOpenDefaultAccount.value = enabled
    }

    private fun getRepoForUser(userName: String?): SalaryRepository {
        val userDb = AppDatabase.getDatabaseForUser(getApplication(), userName)
        return SalaryRepository(
            userDb.salaryDao(),
            userDb.transactionDao(),
            userDb.currencyDao(),
            userDb.salaryHistoryDao(),
            userDb.leaveDao(),
            userDb.pieceTypeDao()
        )
    }

    private val currentRepoFlow = MutableStateFlow<SalaryRepository>(
        getRepoForUser(
            run {
                val uSet = sharedPrefs.getStringSet("registered_users", emptySet()) ?: emptySet()
                val isAlways = sharedPrefs.getBoolean("always_open_default_account", false)
                when {
                    uSet.size == 1 -> uSet.firstOrNull() ?: sharedPrefs.getString("active_user", null)
                    uSet.size > 1 && isAlways -> sharedPrefs.getString("default_account_name", null) ?: sharedPrefs.getString("active_user", null)
                    else -> null
                }
            }
        )
    )
    private val repository: SalaryRepository get() = currentRepoFlow.value
    private val ttsHelper: ArabicTtsHelper = ArabicTtsHelper(application)
    private val recorderHelper: VoiceRecorderHelper = VoiceRecorderHelper(application)
    private var isCheckingAutoSpendings = false

    val settings: StateFlow<SalarySettings?> = currentRepoFlow
        .flatMapLatest { it.salarySettings }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val transactions: StateFlow<List<Transaction>> = currentRepoFlow
        .flatMapLatest { it.allTransactions }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val currenciesState: StateFlow<List<CurrencyItem>> = currentRepoFlow
        .flatMapLatest { it.allCurrencies }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val salaryHistoriesState: StateFlow<List<SalaryHistory>> = currentRepoFlow
        .flatMapLatest { it.salaryHistories }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val leavesState: StateFlow<List<LeaveRecord>> = currentRepoFlow
        .flatMapLatest { it.allLeaves }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val pieceTypesState: StateFlow<List<PieceType>> = currentRepoFlow
        .flatMapLatest { it.allPieceTypes }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val metrics: StateFlow<SalaryMetrics>

    // Voice & UI State Flow
    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _isRecordingVoice = MutableStateFlow(false)
    val isRecordingVoice: StateFlow<Boolean> = _isRecordingVoice.asStateFlow()

    private val _isPlayingAudioId = MutableStateFlow<Int?>(null)
    val isPlayingAudioId: StateFlow<Int?> = _isPlayingAudioId.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    private val _userNotice = MutableSharedFlow<String>(extraBufferCapacity = 10)
    val userNotice: SharedFlow<String> = _userNotice.asSharedFlow()

    private val _updateInfo = MutableStateFlow(UpdateInfo())
    val updateInfo: StateFlow<UpdateInfo> = _updateInfo.asStateFlow()

    val localAccountState: StateFlow<LocalAccountEntity?> = SyncManager.observeAccount(application)
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val pendingSyncCount: StateFlow<Int> = SyncManager.observePendingCount(application)
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0)

    val cachedPlansState: StateFlow<List<CachedPlanEntity>> = SyncManager.observePlans(application)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val cachedPaymentsState: StateFlow<List<CachedPaymentEntity>> = SyncManager.observePayments(application)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _isSyncingNow = MutableStateFlow(false)
    val isSyncingNow: StateFlow<Boolean> = _isSyncingNow.asStateFlow()

    private val _requireSubscriptionPaywall = MutableStateFlow(false)
    val requireSubscriptionPaywall: StateFlow<Boolean> = _requireSubscriptionPaywall.asStateFlow()

    private val _cloudAuthBusy = MutableStateFlow(false)
    val cloudAuthBusy: StateFlow<Boolean> = _cloudAuthBusy.asStateFlow()

    private val _cloudAuthError = MutableStateFlow<String?>(null)
    val cloudAuthError: StateFlow<String?> = _cloudAuthError.asStateFlow()

    private val _adminSnapshot = MutableStateFlow<AdminDashboardSnapshot?>(null)
    val adminSnapshot: StateFlow<AdminDashboardSnapshot?> = _adminSnapshot.asStateFlow()

    private val _isAdminLoading = MutableStateFlow(false)
    val isAdminLoading: StateFlow<Boolean> = _isAdminLoading.asStateFlow()

    private val _adminError = MutableStateFlow<String?>(null)
    val adminError: StateFlow<String?> = _adminError.asStateFlow()

    private val _adminIsOfflineError = MutableStateFlow(false)
    val adminIsOfflineError: StateFlow<Boolean> = _adminIsOfflineError.asStateFlow()

    fun openSubscriptionPaywall() {
        _requireSubscriptionPaywall.value = true
    }

    fun dismissSubscriptionPaywall() {
        _requireSubscriptionPaywall.value = false
    }

    fun clearCloudAuthError() {
        _cloudAuthError.value = null
    }

    fun refreshSubscriptionStatus() {
        viewModelScope.launch(Dispatchers.IO) {
            val acc = SyncManager.refreshStatusFromServer(getApplication())
            if (acc != null) {
                val canWrite = SyncManager.canPerformWriteOperation(getApplication(), acc)
                if (!canWrite && _requireSubscriptionPaywall.value) {
                    // Keep paywall visible until activated
                }
            }
        }
    }

    private suspend fun enforceWriteAccess(): Boolean {
        val acc = SyncManager.ensureInitializedOffline(getApplication())
        val allowed = SyncManager.canPerformWriteOperation(getApplication(), acc)
        if (!allowed) {
            val status = SyncManager.evaluateEffectiveLocalAccess(getApplication(), acc)
            val msg = when (status) {
                AccountStatus.SUSPENDED -> "⛔ تم إيقاف حسابك مؤقتاً من قِبل الإدارة"
                AccountStatus.BLOCKED -> "🚫 هذا الحساب محظور من التعديل"
                AccountStatus.PENDING_PAYMENT -> "⏳ اشتراكك بانتظار تأكيد الدفع من الخادم"
                else -> "⚠️ انتهت الفترة المجانية أو الاشتراك. بياناتك محفوظة؛ يرجى الاشتراك للمتابعة."
            }
            _userNotice.tryEmit(msg)
            _requireSubscriptionPaywall.value = true
        }
        return allowed
    }

    fun registerCloudAccount(name: String, emailOrPhone: String, password: String, onSuccess: () -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            _cloudAuthBusy.value = true
            _cloudAuthError.value = null
            try {
                when (val res = SyncManager.registerCloudCredentials(getApplication(), name, emailOrPhone, password)) {
                    is AuthActionResult.Success -> {
                        _userNotice.tryEmit("✅ تم ربط الحساب المركزي بنجاح")
                        withContext(Dispatchers.Main) { onSuccess() }
                    }
                    is AuthActionResult.Error -> {
                        _cloudAuthError.value = res.message
                    }
                }
            } finally {
                _cloudAuthBusy.value = false
            }
        }
    }

    fun signInCloudAccount(emailOrPhone: String, password: String, onSuccess: () -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            _cloudAuthBusy.value = true
            _cloudAuthError.value = null
            try {
                when (val res = SyncManager.signInCloudCredentials(getApplication(), emailOrPhone, password)) {
                    is AuthActionResult.Success -> {
                        reloadRegisteredUsersFromPrefs()
                        val msg = if (res.recoveredWorkersCount > 0) {
                            "✅ تم تسجيل الدخول واستعادة ${res.recoveredWorkersCount} حساب عامل"
                        } else {
                            "✅ تم تسجيل الدخول ومزامنة حالة الاشتراك"
                        }
                        _userNotice.tryEmit(msg)
                        withContext(Dispatchers.Main) { onSuccess() }
                    }
                    is AuthActionResult.Error -> {
                        _cloudAuthError.value = res.message
                    }
                }
            } finally {
                _cloudAuthBusy.value = false
            }
        }
    }

    fun submitManualTransferPayment(
        plan: CachedPlanEntity,
        transferReference: String,
        userNote: String,
        onPreparedWhatsAppUrl: (whatsAppUrl: String, queuedOffline: Boolean) -> Unit
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            _cloudAuthBusy.value = true
            try {
                val res = SyncManager.submitManualPaymentRequest(
                    context = getApplication(),
                    plan = plan,
                    transferReference = transferReference,
                    userNote = userNote
                )
                val msg = if (res.queuedOffline) {
                    "💾 تم حفظ طلب الدفع محلياً (بانتظار المراجعة) وسيُرسل عند عودة الإنترنت."
                } else {
                    "🧾 تم إرسال طلب الدفع (بانتظار المراجعة). أرسل صورة الإيصال عبر واتساب."
                }
                _userNotice.tryEmit(msg)
                withContext(Dispatchers.Main) {
                    onPreparedWhatsAppUrl(res.whatsAppUrl, res.queuedOffline)
                }
            } finally {
                _cloudAuthBusy.value = false
            }
        }
    }

    fun signOutCloudAccount(onComplete: () -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            SyncManager.signOutCloudAccount(getApplication())
            _adminSnapshot.value = null
            _adminError.value = null
            _adminIsOfflineError.value = false
            _userNotice.tryEmit("تم تسجيل الخروج من الحساب السحابي مع بقاء بياناتك المحلية محفوظة")
            withContext(Dispatchers.Main) { onComplete() }
        }
    }

    fun clearAdminError() {
        _adminError.value = null
        _adminIsOfflineError.value = false
    }

    private fun handleAdminActionResult(
        result: AdminActionResult<AdminDashboardSnapshot>,
        successNotice: String? = null,
        onSuccess: (() -> Unit)? = null
    ) {
        when (result) {
            is AdminActionResult.Success -> {
                _adminSnapshot.value = result.data
                _adminError.value = null
                _adminIsOfflineError.value = false
                if (!successNotice.isNullOrBlank()) {
                    _userNotice.tryEmit(successNotice)
                }
                onSuccess?.let {
                    viewModelScope.launch(Dispatchers.Main) { it() }
                }
            }
            is AdminActionResult.Error -> {
                _adminError.value = result.message
                _adminIsOfflineError.value = result.isOffline
                _userNotice.tryEmit(result.message)
                if (result.isForbidden) {
                    _adminSnapshot.value = null
                }
            }
        }
    }

    fun loadAdminDashboard() {
        viewModelScope.launch(Dispatchers.IO) {
            _isAdminLoading.value = true
            _adminError.value = null
            _adminIsOfflineError.value = false
            try {
                val res = SyncManager.adminLoadDashboardSnapshot(getApplication())
                handleAdminActionResult(res)
            } finally {
                _isAdminLoading.value = false
            }
        }
    }

    fun adminUpdateUserAccess(
        userId: String,
        accountStatus: String,
        accessUntilMs: Long?,
        trialOperationsLimit: Int?,
        graceDays: Int,
        adminNote: String,
        reason: String,
        onSuccess: () -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            _isAdminLoading.value = true
            try {
                val res = SyncManager.adminUpdateUserAccess(
                    getApplication(), userId, accountStatus, accessUntilMs, trialOperationsLimit, graceDays, adminNote, reason
                )
                handleAdminActionResult(res, "✅ تم تحديث صلاحيات المستخدم", onSuccess)
            } finally {
                _isAdminLoading.value = false
            }
        }
    }

    fun adminManualActivateSubscription(
        userId: String,
        planId: String?,
        customDays: Int?,
        reason: String,
        onSuccess: () -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            _isAdminLoading.value = true
            try {
                val res = SyncManager.adminManualActivateSubscription(
                    getApplication(), userId, planId, customDays, reason
                )
                handleAdminActionResult(res, "✅ تم تفعيل الاشتراك يدوياً بنجاح", onSuccess)
            } finally {
                _isAdminLoading.value = false
            }
        }
    }

    fun adminManagePlan(
        id: String?,
        code: String,
        name: String,
        description: String,
        billingPeriod: String,
        price: Double,
        currency: String,
        durationDays: Int,
        discountPercent: Double,
        isActive: Boolean,
        onSuccess: () -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            _isAdminLoading.value = true
            try {
                val res = SyncManager.adminManagePlan(
                    getApplication(), id, code, name, description, billingPeriod, price, currency, durationDays, discountPercent, isActive
                )
                handleAdminActionResult(res, "✅ تم حفظ الباقة بنجاح", onSuccess)
            } finally {
                _isAdminLoading.value = false
            }
        }
    }

    fun adminUpdateTrialConfig(
        trialMode: String,
        defaultTrialDays: Int,
        defaultOperationsLimit: Int,
        startTrigger: String,
        defaultGraceDays: Int,
        supportContact: String,
        adminWhatsappNumber: String,
        transferInstructions: String,
        onSuccess: () -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            _isAdminLoading.value = true
            try {
                val res = SyncManager.adminUpdateTrialConfig(
                    getApplication(), trialMode, defaultTrialDays, defaultOperationsLimit, startTrigger, defaultGraceDays, supportContact, adminWhatsappNumber, transferInstructions
                )
                handleAdminActionResult(res, "✅ تم حفظ إعدادات التجربة والدفع بنجاح", onSuccess)
            } finally {
                _isAdminLoading.value = false
            }
        }
    }

    fun adminReviewPayment(
        paymentId: String,
        decision: String,
        customDays: Int?,
        customExpiresAtMs: Long?,
        rejectionReason: String,
        onSuccess: () -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            _isAdminLoading.value = true
            try {
                val res = SyncManager.adminReviewPayment(
                    getApplication(), paymentId, decision, customDays, customExpiresAtMs, rejectionReason
                )
                val msg = if (decision.uppercase() == "APPROVE") "✅ تم اعتماد الدفع وتفعيل الاشتراك" else "❌ تم رفض طلب الدفع مع تسجيل السبب"
                handleAdminActionResult(res, msg, onSuccess)
            } finally {
                _isAdminLoading.value = false
            }
        }
    }

    private fun reloadRegisteredUsersFromPrefs() {
        val usersSet = sharedPrefs.getStringSet("registered_users", emptySet())?.toMutableSet() ?: mutableSetOf()
        val savedActive = sharedPrefs.getString("active_user", null)
        if (!savedActive.isNullOrBlank()) usersSet.add(savedActive.trim())
        registeredUsers.value = usersSet.toList().sorted()
        val target = savedActive?.takeIf { it.isNotBlank() } ?: registeredUsers.value.firstOrNull()
        if (!target.isNullOrBlank()) {
            activeUser.value = target
            currentRepoFlow.value = getRepoForUser(target)
        }
    }

    fun triggerManualSync() {
        viewModelScope.launch(Dispatchers.IO) {
            _isSyncingNow.value = true
            try {
                when (val res = SyncManager.syncNow(getApplication())) {
                    is SyncRunResult.Success -> {
                        _userNotice.tryEmit("☁️ تمت المزامنة بنجاح (${res.syncedEventsCount} عملية)")
                    }
                    is SyncRunResult.DeferredConfigMissing -> {
                        _userNotice.tryEmit("⚠️ ${res.message}")
                    }
                    is SyncRunResult.RetryLater -> {
                        _userNotice.tryEmit("⏳ تعذرت المزامنة حالياً، محفوظة للإرسال التلقائي عند توفر الشبكة")
                    }
                }
            } finally {
                _isSyncingNow.value = false
            }
        }
    }

    fun updateCloudProfileIdentity(displayName: String, contactInfo: String) {
        viewModelScope.launch(Dispatchers.IO) {
            SyncManager.updateProfileIdentity(getApplication(), displayName, contactInfo)
            _userNotice.tryEmit("✅ تم حفظ بيانات الحساب وجدولتها للمزامنة")
        }
    }

    private val _speechInputText = MutableStateFlow("")
    val speechInputText: StateFlow<String> = _speechInputText.asStateFlow()

    private var speechRecognizerHelper: SpeechRecognizerHelper? = null
    private var temporaryAudioPath: String? = null

    init {
        val usersSet = sharedPrefs.getStringSet("registered_users", emptySet())?.toMutableSet() ?: mutableSetOf()
        val initialActive = sharedPrefs.getString("active_user", null)
        if (!initialActive.isNullOrBlank()) {
            usersSet.add(initialActive.trim())
        }
        val isAlwaysOpen = sharedPrefs.getBoolean("always_open_default_account", false)
        val defaultSavedUser = sharedPrefs.getString("default_account_name", null)

        val targetStartupUser = when {
            usersSet.size == 1 -> usersSet.first()
            usersSet.size > 1 && isAlwaysOpen && !defaultSavedUser.isNullOrBlank() && usersSet.contains(defaultSavedUser.trim()) -> defaultSavedUser.trim()
            usersSet.size > 1 && isAlwaysOpen && !initialActive.isNullOrBlank() && usersSet.contains(initialActive.trim()) -> initialActive.trim()
            else -> null
        }

        activeUser.value = targetStartupUser
        registeredUsers.value = usersSet.toList().sorted()

        // Ensure default settings and currencies exist in the database if empty
        viewModelScope.launch(Dispatchers.IO) {
            try {
                repository.seedDefaultCurrenciesIfEmpty()
                val current = repository.getSalarySettingsDirect()
                if (current == null) {
                    repository.insertOrUpdateSalarySettings(SalarySettings(id = 1, employeeName = targetStartupUser ?: initialActive ?: ""))
                    Log.d("SalaryViewModel", "Initialized default empty salary settings row in database.")
                } else {
                    if (!targetStartupUser.isNullOrBlank() && current.employeeName != targetStartupUser) {
                        repository.insertOrUpdateSalarySettings(current.copy(employeeName = targetStartupUser))
                    } else if (targetStartupUser.isNullOrBlank() && usersSet.isEmpty() && current.employeeName.isNotBlank()) {
                        val existingName = current.employeeName.trim()
                        usersSet.add(existingName)
                        sharedPrefs.edit().putStringSet("registered_users", usersSet).apply()
                        registeredUsers.value = usersSet.toList().sorted()
                        loginUser(existingName)
                    }
                }

                // Check for legacy security settings migration to global app security
                if (!securityPrefs.contains("security_enabled")) {
                    if (current != null && current.securityEnabled && current.securityPin.isNotBlank()) {
                        updateAppSecurity(
                            enabled = true,
                            pin = current.securityPin,
                            biometricEnabled = current.biometricEnabled
                        )
                        Log.d("SalaryViewModel", "Migrated legacy PIN from active worker to global app security.")
                    } else {
                        // Scan other registered users if needed
                        for (uName in usersSet) {
                            try {
                                val uDb = AppDatabase.getDatabaseForUser(getApplication(), uName)
                                val uSettings = uDb.salaryDao().getSalarySettingsDirect()
                                if (uSettings != null && uSettings.securityEnabled && uSettings.securityPin.isNotBlank()) {
                                    updateAppSecurity(
                                        enabled = true,
                                        pin = uSettings.securityPin,
                                        biometricEnabled = uSettings.biometricEnabled
                                    )
                                    Log.d("SalaryViewModel", "Migrated legacy PIN from user $uName to global app security.")
                                    break
                                }
                            } catch (e: Exception) {
                                Log.w("SalaryViewModel", "Failed to check legacy security for $uName", e)
                            }
                        }
                    }
                }

                repairSettlementBalancesIfNeeded(repository)
                SyncManager.ensureInitializedOffline(getApplication())
                SyncScheduler.scheduleOneTimeSync(getApplication())
            } catch (e: Exception) {
                Log.e("SalaryViewModel", "Error checking/initializing default settings", e)
            }
        }

        // Combine settings, transactions, salaryHistories, and leaves to compute metrics in real-time
        metrics = combine(settings, transactions, salaryHistoriesState, leavesState) { settingsVal, txList, historiesList, leavesList ->
            val actualSettings = settingsVal ?: SalarySettings()
            calculateSalaryMetrics(actualSettings, txList, historiesList, leavesList)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, SalaryMetrics())

        // Collect changes to settings to initialize user database if needed & schedule reminder
        viewModelScope.launch {
            settings.collect { actual ->
                if (actual != null) {
                    if (actual.dailyReminderEnabled) {
                        ReminderHelper.scheduleDailyReminder(
                            application,
                            actual.dailyReminderHour,
                            actual.dailyReminderMinute
                        )
                    }
                    if (actual.autoAddDailySpending) {
                        autoAddDailySpendingsIfEnabled(actual)
                    }
                }
            }
        }

        // Initialize Speech recognizer safely
        try {
            speechRecognizerHelper = SpeechRecognizerHelper(
                context = application,
                onResult = { result ->
                    _speechInputText.value = result
                    _isRecordingVoice.value = false // Stop pulsing/recording state
                    parseAndAddVoiceTransaction(result)
                },
                onError = { err ->
                    _errorMessage.value = err
                    _isRecordingVoice.value = false // Stop pulsing/recording state
                    speakOutText(err)
                },
                onListeningStateChange = { listening ->
                    _isListening.value = listening
                    if (!listening) {
                        _isRecordingVoice.value = false // Stop pulsing/recording state
                    }
                }
            )
        } catch (e: Exception) {
            Log.e("SalaryViewModel", "Failed to initialize SpeechRecognizerHelper", e)
            speechRecognizerHelper = null
        }
    }

    private fun String?.isNull_or_blank_check(): Boolean = this.isNullOrBlank()

    fun registerNewUserAccount(
        name: String,
        salary: Double,
        startDate: Long,
        currency: String,
        standardSpending: Double,
        dailyReminderEnabled: Boolean,
        dailyReminderHour: Int,
        dailyReminderMinute: Int,
        openingBalance: Double,
        workMode: String = "MONTHLY",
        initialPieces: List<Pair<String, Double>> = emptyList()
    ) {
        val trimmedName = name.trim()
        if (trimmedName.isBlank()) return

        val usersSet = sharedPrefs.getStringSet("registered_users", emptySet())?.toMutableSet() ?: mutableSetOf()
        val isBrandNew = !usersSet.contains(trimmedName)
        usersSet.add(trimmedName)
        activeUser.value?.let { curr ->
            if (curr.isNotBlank()) usersSet.add(curr.trim())
        }
        sharedPrefs.edit().putStringSet("registered_users", usersSet).apply()
        sharedPrefs.edit().putString("active_user", trimmedName).apply()
        registeredUsers.value = usersSet.toList().sorted()
        activeUser.value = trimmedName

        AppDatabase.closeDatabaseForUser(trimmedName)

        val newRepo = getRepoForUser(trimmedName)
        currentRepoFlow.value = newRepo

        viewModelScope.launch(Dispatchers.IO) {
            try {
                if (isBrandNew) {
                    newRepo.deleteAllTransactions()
                }
                newRepo.seedDefaultCurrenciesIfEmpty()
                val current = newRepo.getSalarySettingsDirect() ?: SalarySettings(id = 1)
                val effectiveSalary = if (workMode == "PIECE") 0.0 else salary
                val newSettings = current.copy(
                    id = 1,
                    monthlySalary = effectiveSalary,
                    startWorkDate = startDate,
                    currency = currency,
                    standardSpendingAmount = standardSpending,
                    priorAbsenceCount = 0,
                    priorSpendingsAmount = 0.0,
                    priorDrawsAmount = 0.0,
                    dailyReminderEnabled = dailyReminderEnabled,
                    dailyReminderHour = dailyReminderHour,
                    dailyReminderMinute = dailyReminderMinute,
                    employeeName = trimmedName,
                    voiceEnabled = true,
                    openingBalance = openingBalance,
                    workMode = workMode
                )
                newRepo.insertOrUpdateSalarySettings(newSettings)
                SyncManager.enqueueWorkerSettings(getApplication(), trimmedName, newSettings)
                if (workMode == "PIECE" && initialPieces.isNotEmpty()) {
                    initialPieces.forEach { (pieceName, unitPrice) ->
                        if (pieceName.isNotBlank() && unitPrice > 0.0) {
                            val piece = PieceType(
                                name = pieceName.trim(),
                                unitPrice = unitPrice
                            )
                            newRepo.insertPieceType(piece)
                            SyncManager.enqueuePieceType(getApplication(), trimmedName, piece)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e("SalaryViewModel", "Error registering new user account for $trimmedName", e)
            }
        }
    }

    fun loginUser(name: String) {
        val trimmedName = name.trim()
        if (trimmedName.isBlank()) return
        
        val usersSet = sharedPrefs.getStringSet("registered_users", emptySet())?.toMutableSet() ?: mutableSetOf()
        usersSet.add(trimmedName)
        sharedPrefs.edit()
            .putStringSet("registered_users", usersSet)
            .putString("active_user", trimmedName)
            .apply()
        
        registeredUsers.value = usersSet.toList().sorted()
        activeUser.value = trimmedName

        val newRepo = getRepoForUser(trimmedName)
        currentRepoFlow.value = newRepo

        viewModelScope.launch(Dispatchers.IO) {
            try {
                newRepo.seedDefaultCurrenciesIfEmpty()
                val current = newRepo.getSalarySettingsDirect()
                if (current == null) {
                    newRepo.insertOrUpdateSalarySettings(SalarySettings(id = 1, employeeName = trimmedName))
                } else if (current.employeeName != trimmedName) {
                    newRepo.insertOrUpdateSalarySettings(current.copy(employeeName = trimmedName))
                }
            } catch (e: Exception) {
                Log.e("SalaryViewModel", "Error initializing repo for user $trimmedName", e)
            }
        }
    }

    fun logoutUser() {
        sharedPrefs.edit().remove("active_user").apply()
        activeUser.value = null
        val defaultRepo = getRepoForUser(null)
        currentRepoFlow.value = defaultRepo
    }

    fun deleteUser(name: String) {
        val trimmedName = name.trim()
        val usersSet = sharedPrefs.getStringSet("registered_users", emptySet())?.toMutableSet() ?: mutableSetOf()
        usersSet.remove(trimmedName)
        sharedPrefs.edit().putStringSet("registered_users", usersSet)
            .remove("deleted_spending_dates_$trimmedName").apply()
        
        registeredUsers.value = usersSet.toList().sorted()
        
        if (sharedPrefs.getString("default_account_name", null) == trimmedName) {
            sharedPrefs.edit().remove("default_account_name").putBoolean("always_open_default_account", false).apply()
            alwaysOpenDefaultAccount.value = false
            defaultAccountName.value = null
        }
        
        AppDatabase.closeDatabaseForUser(trimmedName)
        
        try {
            val dbName = AppDatabase.getDatabaseNameForUser(trimmedName)
            getApplication<Application>().deleteDatabase(dbName)
            val dbFile = getApplication<Application>().getDatabasePath(dbName)
            File(dbFile.path + "-wal").delete()
            File(dbFile.path + "-shm").delete()
            File(dbFile.path + "-journal").delete()
        } catch (e: Exception) {
            e.printStackTrace()
        }

        if (activeUser.value == trimmedName) {
            val nextUser = registeredUsers.value.firstOrNull()
            if (nextUser != null) {
                loginUser(nextUser)
            } else {
                logoutUser()
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            SyncManager.enqueueWorkerDeleted(getApplication(), trimmedName)
        }
    }

    suspend fun getAllWorkersBalances(
        cutoffDateMs: Long? = null,
        selectedWorkerNames: Set<String>? = null
    ): List<WorkerBalanceItem> = withContext(Dispatchers.IO) {
        val users = registeredUsers.value
        val allUsers = if (users.isEmpty()) {
            activeUser.value?.let { listOf(it) } ?: emptyList()
        } else {
            users
        }
        val userList = if (selectedWorkerNames != null) {
            allUsers.filter { selectedWorkerNames.contains(it) }
        } else {
            allUsers
        }

        val result = mutableListOf<WorkerBalanceItem>()
        val effectiveCutoff = cutoffDateMs ?: System.currentTimeMillis()

        for (userName in userList) {
            try {
                val uDb = AppDatabase.getDatabaseForUser(getApplication(), userName)
                val uSettings = uDb.salaryDao().getSalarySettingsDirect() ?: SalarySettings(employeeName = userName)
                // Keep worker setting employeeName strictly in sync with userName
                if (uSettings.employeeName != userName) {
                    try {
                        uDb.salaryDao().insertOrUpdateSalarySettings(uSettings.copy(employeeName = userName))
                    } catch (_: Exception) {}
                }

                // مزامنة الصرفيات التلقائية اليومية لهذا العامل أولاً قبل احتساب الرصيد لمنع أي فروقات في الصرفة اليومية
                if (uSettings.autoAddDailySpending && uSettings.standardSpendingAmount > 0) {
                    syncAutoDailySpendingsForWorker(userName, uDb, uSettings)
                }

                val txList = uDb.transactionDao().getAllTransactionsDirect()
                val histories = uDb.salaryHistoryDao().getAllSalaryHistoriesDirect()
                val leaves = uDb.leaveDao().getAllLeavesDirect()

                val breakdown = calculateWorkerBalanceBreakdownAtCutoff(uSettings, txList, histories, leaves, effectiveCutoff)
                val balance = breakdown.netBalance

                val curr = if (uSettings.currency.isBlank()) "ريال" else uSettings.currency
                val status = when {
                    balance > 0.001 -> "له: " + String.format(Locale.US, "%,d", balance.toInt()) + " " + curr
                    balance < -0.001 -> "عليه: " + String.format(Locale.US, "%,d", Math.abs(balance).toInt()) + " " + curr
                    else -> "لا يوجد رصيد"
                }
                result.add(
                    WorkerBalanceItem(
                        workerName = userName,
                        currency = curr,
                        monthlySalary = uSettings.monthlySalary,
                        startWorkDate = uSettings.startWorkDate,
                        netBalance = balance,
                        statusText = status,
                        workMode = uSettings.workMode,
                        totalEarned = breakdown.totalEarned,
                        totalDeductions = breakdown.totalDeductions,
                        totalPieces = breakdown.totalPieces
                    )
                )
            } catch (e: Exception) {
                Log.e("SalaryViewModel", "Error calculating balance for user $userName", e)
            }
        }
        result
    }

    private fun calculateWorkerBalanceAtCutoff(
        settings: SalarySettings,
        txList: List<Transaction>,
        salaryHistories: List<SalaryHistory>,
        leaves: List<LeaveRecord> = emptyList(),
        cutoffDateMs: Long
    ): Double = calculateWorkerBalanceBreakdownAtCutoff(settings, txList, salaryHistories, leaves, cutoffDateMs).netBalance

    private fun calculateWorkerBalanceBreakdownAtCutoff(
        settings: SalarySettings,
        txList: List<Transaction>,
        salaryHistories: List<SalaryHistory>,
        leaves: List<LeaveRecord> = emptyList(),
        cutoffDateMs: Long
    ): WorkerBalanceBreakdown {
        val calCutoffMidnight = Calendar.getInstance().apply {
            timeInMillis = cutoffDateMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val cutoffMidnightMs = calCutoffMidnight.timeInMillis
        val cutoffEndOfDayMs = Calendar.getInstance().apply {
            timeInMillis = cutoffDateMs
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }.timeInMillis

        val openingTx = txList.firstOrNull { it.type == "OPENING_BALANCE" }
        val initialOpeningAmount = openingTx?.amount ?: settings.openingBalance

        // Did any SETTLEMENT happen on or before cutoffEndOfDayMs?
        val priorSettlement = txList.filter { it.type == "SETTLEMENT" && it.timestamp <= cutoffEndOfDayMs }
            .maxByOrNull { it.timestamp }

        val (baseOpening, baseStartMs) = if (priorSettlement != null) {
            val nextDayMs = Calendar.getInstance().apply {
                timeInMillis = priorSettlement.timestamp
                add(Calendar.DAY_OF_YEAR, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            Pair(priorSettlement.amount, nextDayMs)
        } else {
            val startCal = Calendar.getInstance().apply {
                timeInMillis = settings.startWorkDate
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            Pair(initialOpeningAmount, startCal)
        }

        if (baseStartMs > cutoffEndOfDayMs) {
            return WorkerBalanceBreakdown(
                netBalance = baseOpening,
                totalEarned = if (baseOpening > 0) baseOpening else 0.0,
                totalDeductions = if (baseOpening < 0) Math.abs(baseOpening) else 0.0,
                totalPieces = 0.0
            )
        }

        val effectiveWorkStop = settings.stopWorkDate?.let { stopMs ->
            Calendar.getInstance().apply {
                timeInMillis = stopMs
                set(Calendar.HOUR_OF_DAY, 23)
                set(Calendar.MINUTE, 59)
                set(Calendar.SECOND, 59)
                set(Calendar.MILLISECOND, 999)
            }.timeInMillis
        }

        val calcCal = Calendar.getInstance().apply {
            timeInMillis = baseStartMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        val activeTxs = txList.filter {
            it.timestamp >= baseStartMs && it.timestamp <= cutoffEndOfDayMs &&
            it.type != "SETTLEMENT" && it.type != "OPENING_BALANCE"
        }

        var totalEarned = 0.0
        var totalPieces = 0.0
        var absenceDeduction = 0.0

        if (settings.workMode == "PIECE") {
            val pieceTxs = activeTxs.filter { it.type == "PIECE_WORK" }
            totalEarned = pieceTxs.sumOf { it.amount }
            totalPieces = pieceTxs.sumOf { it.pieceQuantity }
        } else {
            while (calcCal.timeInMillis <= cutoffMidnightMs) {
                val dayMs = calcCal.timeInMillis
                val inLeave = LeaveUtils.isDayInLeave(dayMs, leaves)

                if (!inLeave && (effectiveWorkStop == null || dayMs <= effectiveWorkStop)) {
                    val activeHist = salaryHistories.filter { hist ->
                        val hMidnight = Calendar.getInstance().apply {
                            timeInMillis = hist.effectiveStartDate
                            set(Calendar.HOUR_OF_DAY, 0)
                            set(Calendar.MINUTE, 0)
                            set(Calendar.SECOND, 0)
                            set(Calendar.MILLISECOND, 0)
                        }.timeInMillis
                        hMidnight <= dayMs
                    }.maxByOrNull { it.effectiveStartDate }

                    val dayDailyRate = activeHist?.dailyRate ?: (if (settings.monthlySalary > 0) settings.monthlySalary / 30.0 else 5000.0)
                    totalEarned += dayDailyRate

                    val dayAbsTxs = activeTxs.filter { tx ->
                        val txCal = Calendar.getInstance().apply {
                            timeInMillis = tx.timestamp
                            set(Calendar.HOUR_OF_DAY, 0)
                            set(Calendar.MINUTE, 0)
                            set(Calendar.SECOND, 0)
                            set(Calendar.MILLISECOND, 0)
                        }
                        txCal.timeInMillis == dayMs && tx.type == "ABSENCE"
                    }
                    for (tx in dayAbsTxs) {
                        val absHours = if (tx.amount <= 0.0) 12.0 else tx.amount
                        absenceDeduction += absHours * (dayDailyRate / 12.0)
                    }
                }
                calcCal.add(Calendar.DAY_OF_YEAR, 1)
            }

            if (priorSettlement == null && settings.priorAbsenceCount > 0) {
                val currentDailyRate = if (settings.monthlySalary > 0) settings.monthlySalary / 30.0 else 5000.0
                absenceDeduction += settings.priorAbsenceCount * 12.0 * (currentDailyRate / 12.0)
            }
        }

        val priorSpendings = if (priorSettlement == null) settings.priorSpendingsAmount else 0.0
        val priorDraws = if (priorSettlement == null) settings.priorDrawsAmount else 0.0

        val totalSpendings = activeTxs.filter { it.type == "SPENDING" }.sumOf { it.amount } + priorSpendings
        val totalDraws = activeTxs.filter { it.type == "DRAW" }.sumOf { it.amount } + priorDraws
        val totalDeposits = activeTxs.filter { it.type == "DEPOSIT" }.sumOf { it.amount }

        val earnedSalary = maxOf(0.0, totalEarned - absenceDeduction)
        val effectiveSpendings = if (settings.isSpendingDeductedFromSalary) totalSpendings else 0.0
        val netBalance = baseOpening + earnedSalary + totalDeposits - effectiveSpendings - totalDraws
        val totalCreditSide = totalEarned + totalDeposits + (if (baseOpening > 0) baseOpening else 0.0)
        val effectiveAbsenceDed = minOf(absenceDeduction, totalEarned)
        val totalDebitSide = effectiveSpendings + totalDraws + effectiveAbsenceDed + (if (baseOpening < 0) Math.abs(baseOpening) else 0.0)
        return WorkerBalanceBreakdown(
            netBalance = netBalance,
            totalEarned = totalCreditSide,
            totalDeductions = totalDebitSide,
            totalPieces = totalPieces
        )
    }

    private fun calculateSalaryMetrics(
        settings: SalarySettings,
        txList: List<Transaction>,
        salaryHistories: List<SalaryHistory> = emptyList(),
        leaves: List<LeaveRecord> = emptyList()
    ): SalaryMetrics {
        val calendarNow = Calendar.getInstance()
        
        val calStartRaw = Calendar.getInstance().apply { timeInMillis = settings.startWorkDate }
        val isIntradayStart = calStartRaw.get(Calendar.HOUR_OF_DAY) != 0 || 
                              calStartRaw.get(Calendar.MINUTE) != 0 || 
                              calStartRaw.get(Calendar.SECOND) != 0

        val calStartMidnight = Calendar.getInstance().apply {
            timeInMillis = settings.startWorkDate
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val activePeriodStart = if (isIntradayStart) settings.startWorkDate else calStartMidnight.timeInMillis
        
        val calNowMidnight = Calendar.getInstance().apply {
            timeInMillis = settings.stopWorkDate ?: calendarNow.timeInMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        
        val diffInMillis = calNowMidnight.timeInMillis - calStartMidnight.timeInMillis
        val diffInDays = (diffInMillis / (1000 * 60 * 60 * 24)).toInt()
        val elapsedDays = if (calStartMidnight.timeInMillis > calNowMidnight.timeInMillis) {
            0
        } else {
            diffInDays + 1
        }

        val isPieceMode = settings.workMode == "PIECE"
        val activeTxList = txList.filter { it.timestamp >= activePeriodStart && it.type != "SETTLEMENT" && it.type != "OPENING_BALANCE" }
        val pieceWorkTxs = activeTxList.filter { it.type == "PIECE_WORK" }
        val totalPiecesProduced = pieceWorkTxs.sumOf { it.pieceQuantity }

        var grossEarned = 0.0
        var totalLeaveDays = 0
        var currentDailyRate = 0.0
        var absenceCount = 0.0
        var absenceDeduction = 0.0

        if (!isPieceMode) {
            // Calculate gross earned day-by-day based on active SalaryHistory for each day, excluding leave days
            for (d in 0 until elapsedDays) {
                val dayMs = calStartMidnight.timeInMillis + (d * 86400000L)
                if (LeaveUtils.isDayInLeave(dayMs, leaves)) {
                    totalLeaveDays++
                } else {
                    val activeHist = salaryHistories.filter { it.effectiveStartDate <= dayMs }
                        .maxByOrNull { it.effectiveStartDate }
                    val dayRate = activeHist?.dailyRate ?: (if (settings.monthlySalary > 0) settings.monthlySalary / 30.0 else 5000.0)
                    grossEarned += dayRate
                }
            }

            currentDailyRate = salaryHistories.filter { it.effectiveStartDate <= calendarNow.timeInMillis }
                .maxByOrNull { it.effectiveStartDate }?.dailyRate ?: (if (settings.monthlySalary > 0) settings.monthlySalary / 30.0 else 5000.0)
            val currentHourlyRate = currentDailyRate / 12.0

            val totalAbsenceHours = activeTxList.filter { it.type == "ABSENCE" }.sumOf {
                if (it.amount <= 0.0) 12.0 else it.amount
            } + (settings.priorAbsenceCount * 12.0)

            absenceDeduction = activeTxList.filter { it.type == "ABSENCE" }.sumOf { tx ->
                val txHours = if (tx.amount <= 0.0) 12.0 else tx.amount
                val txHist = salaryHistories.filter { it.effectiveStartDate <= tx.timestamp }
                    .maxByOrNull { it.effectiveStartDate }
                val txRate = txHist?.dailyRate ?: currentDailyRate
                txHours * (txRate / 12.0)
            } + (settings.priorAbsenceCount * 12.0 * currentHourlyRate)

            absenceCount = totalAbsenceHours / 12.0
        }

        val totalSpendings = activeTxList.filter { it.type == "SPENDING" }.sumOf { it.amount } + settings.priorSpendingsAmount
        val totalDraws = activeTxList.filter { it.type == "DRAW" }.sumOf { it.amount } + settings.priorDrawsAmount
        val totalDeposits = activeTxList.filter { it.type == "DEPOSIT" }.sumOf { it.amount }

        val workedDays = if (isPieceMode) {
            pieceWorkTxs.map { tx ->
                Calendar.getInstance().apply {
                    timeInMillis = tx.timestamp
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis
            }.distinct().size.toDouble()
        } else {
            maxOf(0.0, elapsedDays.toDouble() - totalLeaveDays.toDouble() - absenceCount)
        }

        val earnedSalary = if (isPieceMode) {
            pieceWorkTxs.sumOf { it.amount }
        } else {
            maxOf(0.0, grossEarned - absenceDeduction)
        }

        val netBalance = if (settings.isSpendingDeductedFromSalary) {
            earnedSalary + settings.openingBalance + totalDeposits - totalSpendings - totalDraws
        } else {
            earnedSalary + settings.openingBalance + totalDeposits - totalDraws
        }

        val pieceTypeSummaries = if (isPieceMode && pieceWorkTxs.isNotEmpty()) {
            pieceWorkTxs.groupBy { it.pieceName?.takeIf { n -> n.isNotBlank() } ?: "بالقطعة" }
                .map { (name, items) ->
                    PieceProductionSummary(
                        pieceName = name,
                        totalQuantity = items.sumOf { it.pieceQuantity },
                        unitPrice = items.lastOrNull()?.pieceUnitPrice ?: 0.0,
                        totalEarned = items.sumOf { it.amount }
                    )
                }
        } else {
            emptyList()
        }

        return SalaryMetrics(
            daysInMonth = 30,
            dailyRate = currentDailyRate,
            elapsedDays = elapsedDays,
            absenceCount = absenceCount,
            workedDays = workedDays,
            totalSpendings = totalSpendings,
            totalDraws = totalDraws,
            totalDeposits = totalDeposits,
            earnedSalary = earnedSalary,
            netBalance = netBalance,
            openingBalance = settings.openingBalance,
            totalPiecesProduced = totalPiecesProduced,
            workMode = settings.workMode,
            pieceTypeSummaries = pieceTypeSummaries
        )
    }

    // Helper to adjust current opening balance when a transaction prior to active period is added, modified, or deleted
    private fun adjustOpeningBalanceForOldTx(
        currentSettings: SalarySettings,
        oldTx: Transaction?,
        newTx: Transaction?
    ): SalarySettings {
        val dailyRate = if (currentSettings.monthlySalary > 0) currentSettings.monthlySalary / 30.0 else 5000.0
        val hourlyRate = dailyRate / 12.0

        val txTime = newTx?.timestamp ?: oldTx?.timestamp ?: return currentSettings
        if (txTime < currentSettings.startWorkDate) {
            val oldEffect = when (oldTx?.type) {
                "DEPOSIT", "PIECE_WORK" -> + (oldTx.amount)
                "SPENDING", "DRAW" -> - (oldTx.amount)
                "ABSENCE" -> if (currentSettings.workMode == "PIECE") 0.0 else {
                    val hrs = if (oldTx.amount <= 0.0) 12.0 else oldTx.amount
                    - (hrs * hourlyRate)
                }
                else -> 0.0
            }

            val newEffect = when (newTx?.type) {
                "DEPOSIT", "PIECE_WORK" -> + (newTx.amount)
                "SPENDING", "DRAW" -> - (newTx.amount)
                "ABSENCE" -> if (currentSettings.workMode == "PIECE") 0.0 else {
                    val hrs = if (newTx.amount <= 0.0) 12.0 else newTx.amount
                    - (hrs * hourlyRate)
                }
                else -> 0.0
            }

            val delta = newEffect - oldEffect
            if (delta != 0.0) {
                return currentSettings.copy(
                    openingBalance = currentSettings.openingBalance + delta
                )
            }
        }
        return currentSettings
    }

    // Explicitly Settle and Lock current active period: turns current net balance into new opening balance, resets active counters
    fun settleAndLockAccount(cutOffDateMs: Long = System.currentTimeMillis()) {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val currentSettings = repository.getSalarySettingsDirect() ?: SalarySettings()
            val txList = repository.getAllTransactionsDirect()

            // End of cutoff day: 23:59:59.999
            val calCutoffEnd = Calendar.getInstance().apply {
                timeInMillis = cutOffDateMs
                set(Calendar.HOUR_OF_DAY, 23)
                set(Calendar.MINUTE, 59)
                set(Calendar.SECOND, 59)
                set(Calendar.MILLISECOND, 999)
            }
            val effectiveCutoffMs = calCutoffEnd.timeInMillis

            // Period start midnight
            val calStartMidnight = Calendar.getInstance().apply {
                timeInMillis = currentSettings.startWorkDate
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }

            // Period cutoff midnight
            val calCutoffMidnight = Calendar.getInstance().apply {
                timeInMillis = cutOffDateMs
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }

            var totalEarnedSalary = 0.0
            var absenceDeduction = 0.0

            val salaryHistories = repository.getAllSalaryHistoriesDirect()
            val leaves = repository.getAllLeavesDirect()

            val activeTxList = txList.filter { 
                it.timestamp >= calStartMidnight.timeInMillis && it.timestamp <= effectiveCutoffMs && it.type != "SETTLEMENT" && it.type != "OPENING_BALANCE"
            }

            val calcCal = Calendar.getInstance().apply {
                timeInMillis = calStartMidnight.timeInMillis
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }

            val cutoffMidnightMs = calCutoffMidnight.timeInMillis

            if (currentSettings.workMode == "PIECE") {
                totalEarnedSalary = activeTxList.filter { it.type == "PIECE_WORK" }.sumOf { it.amount }
                absenceDeduction = 0.0
            } else {
                // Iterate day by day to calculate gross earned salary and absence deductions accurately using salaryHistories
                while (calcCal.timeInMillis <= cutoffMidnightMs) {
                    val dayMs = calcCal.timeInMillis
                    val inLeave = LeaveUtils.isDayInLeave(dayMs, leaves)
                    val activeHist = salaryHistories.filter { hist ->
                        val hMidnight = Calendar.getInstance().apply {
                            timeInMillis = hist.effectiveStartDate
                            set(Calendar.HOUR_OF_DAY, 0)
                            set(Calendar.MINUTE, 0)
                            set(Calendar.SECOND, 0)
                            set(Calendar.MILLISECOND, 0)
                        }.timeInMillis
                        hMidnight <= dayMs
                    }.maxByOrNull { it.effectiveStartDate }

                    val dayRate = activeHist?.dailyRate ?: (if (currentSettings.monthlySalary > 0) currentSettings.monthlySalary / 30.0 else 5000.0)
                    if (!inLeave) {
                        totalEarnedSalary += dayRate
                    }

                    val dayAbsTxs = activeTxList.filter { tx ->
                        val txCal = Calendar.getInstance().apply {
                            timeInMillis = tx.timestamp
                            set(Calendar.HOUR_OF_DAY, 0)
                            set(Calendar.MINUTE, 0)
                            set(Calendar.SECOND, 0)
                            set(Calendar.MILLISECOND, 0)
                        }
                        txCal.timeInMillis == dayMs && tx.type == "ABSENCE"
                    }
                    for (tx in dayAbsTxs) {
                        val absHours = if (tx.amount <= 0.0) 12.0 else tx.amount
                        absenceDeduction += absHours * (dayRate / 12.0)
                    }

                    calcCal.add(Calendar.DAY_OF_YEAR, 1)
                }

                if (currentSettings.priorAbsenceCount > 0) {
                    val currentDailyRate = salaryHistories.filter { it.effectiveStartDate <= calCutoffEnd.timeInMillis }
                        .maxByOrNull { it.effectiveStartDate }?.dailyRate ?: (if (currentSettings.monthlySalary > 0) currentSettings.monthlySalary / 30.0 else 5000.0)
                    absenceDeduction += currentSettings.priorAbsenceCount * 12.0 * (currentDailyRate / 12.0)
                }
            }

            val totalSpendings = activeTxList.filter { it.type == "SPENDING" }.sumOf { it.amount } + currentSettings.priorSpendingsAmount
            val totalDraws = activeTxList.filter { it.type == "DRAW" }.sumOf { it.amount } + currentSettings.priorDrawsAmount
            val totalDeposits = activeTxList.filter { it.type == "DEPOSIT" }.sumOf { it.amount }

            val netEarnedAfterAbsence = maxOf(0.0, totalEarnedSalary - absenceDeduction)
            val netSettlementBalance = if (currentSettings.isSpendingDeductedFromSalary) {
                currentSettings.openingBalance + netEarnedAfterAbsence + totalDeposits - totalSpendings - totalDraws
            } else {
                currentSettings.openingBalance + netEarnedAfterAbsence + totalDeposits - totalDraws
            }

            // 1. Record chronological SETTLEMENT transaction into database with effective cutoff timestamp
            val sdfDate = SimpleDateFormat("yyyy/MM/dd", Locale("ar"))
            val dateFormatted = sdfDate.format(Date(effectiveCutoffMs))
            val settlementTx = Transaction(
                type = "SETTLEMENT",
                amount = netSettlementBalance,
                timestamp = effectiveCutoffMs,
                voiceText = "🔒 تصفية وإقفال حساب وتدوير الرصيد"
            )
            repository.insertTransaction(settlementTx)
            SyncManager.enqueueTransaction(getApplication(), activeUser.value, settlementTx)

            // 2. Next period starts at start of next day
            val nextPeriodStartMs = calCutoffMidnight.apply { add(Calendar.DAY_OF_YEAR, 1) }.timeInMillis

            // Update baseline settings for the new period
            val updated = currentSettings.copy(
                openingBalance = netSettlementBalance,
                startWorkDate = nextPeriodStartMs,
                stopWorkDate = null,
                isWorkPaused = false,
                priorAbsenceCount = 0,
                priorSpendingsAmount = 0.0,
                priorDrawsAmount = 0.0,
                updatedAt = System.currentTimeMillis(),
                syncState = "PENDING"
            )
            repository.insertOrUpdateSalarySettings(updated)
            SyncManager.enqueueWorkerSettings(getApplication(), activeUser.value, updated)
            repairSettlementBalancesIfNeeded(repository)
            _userNotice.tryEmit("🔒 تم تصفية وإقفال حساب الفترة حتى $dateFormatted وتدوير الصافي (${netSettlementBalance.toInt()} ريال) بنجاح")
            speakOutText("تمت تصفية وإقفال حساب الفترة وتدوير الصافي المتبقي بنجاح")
        }
    }

    private suspend fun repairSettlementBalancesIfNeeded(repo: SalaryRepository) {
        val currentSettings = repo.getSalarySettingsDirect() ?: return
        val txList = repo.getAllTransactionsDirect()
        val settlementTxs = txList.filter { it.type == "SETTLEMENT" }.sortedBy { it.timestamp }
        if (settlementTxs.isEmpty()) return

        val salaryHistories = repo.getAllSalaryHistoriesDirect()
        val openingTx = txList.firstOrNull { it.type == "OPENING_BALANCE" }
        val initialOpening = openingTx?.amount ?: currentSettings.openingBalance
        val firstTxMs = txList.minOfOrNull { it.timestamp } ?: currentSettings.startWorkDate
        val initialStartMs = minOf(currentSettings.startWorkDate, firstTxMs, openingTx?.timestamp ?: currentSettings.startWorkDate)

        var prevOpening = initialOpening
        var prevStartMs = initialStartMs

        var updatedAny = false
        var finalSettlementNet = initialOpening

        for (sTx in settlementTxs) {
            val sCutoffMs = sTx.timestamp

            val calStartMidnight = Calendar.getInstance().apply {
                timeInMillis = prevStartMs
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }

            val calCutoffMidnight = Calendar.getInstance().apply {
                timeInMillis = sCutoffMs
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }

            val activeTxList = txList.filter {
                it.timestamp >= calStartMidnight.timeInMillis &&
                it.timestamp <= sCutoffMs &&
                it.type != "SETTLEMENT" &&
                it.type != "OPENING_BALANCE" &&
                it.id != sTx.id
            }

            var periodEarned = 0.0
            var periodAbsenceDeduction = 0.0

            val calcCal = Calendar.getInstance().apply {
                timeInMillis = calStartMidnight.timeInMillis
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }

            if (currentSettings.workMode == "PIECE") {
                periodEarned = activeTxList.filter { it.type == "PIECE_WORK" }.sumOf { it.amount }
                periodAbsenceDeduction = 0.0
            } else {
                while (calcCal.timeInMillis <= calCutoffMidnight.timeInMillis) {
                    val dayMs = calcCal.timeInMillis
                    val activeHist = salaryHistories.filter { hist ->
                        val hMidnight = Calendar.getInstance().apply {
                            timeInMillis = hist.effectiveStartDate
                            set(Calendar.HOUR_OF_DAY, 0)
                            set(Calendar.MINUTE, 0)
                            set(Calendar.SECOND, 0)
                            set(Calendar.MILLISECOND, 0)
                        }.timeInMillis
                        hMidnight <= dayMs
                    }.maxByOrNull { it.effectiveStartDate }

                    val dayRate = activeHist?.dailyRate ?: (if (currentSettings.monthlySalary > 0) currentSettings.monthlySalary / 30.0 else 5000.0)
                    periodEarned += dayRate

                    val dayAbsTxs = activeTxList.filter { tx ->
                        val txCal = Calendar.getInstance().apply {
                            timeInMillis = tx.timestamp
                            set(Calendar.HOUR_OF_DAY, 0)
                            set(Calendar.MINUTE, 0)
                            set(Calendar.SECOND, 0)
                            set(Calendar.MILLISECOND, 0)
                        }
                        txCal.timeInMillis == dayMs && tx.type == "ABSENCE"
                    }
                    for (tx in dayAbsTxs) {
                        val absHours = if (tx.amount <= 0.0) 12.0 else tx.amount
                        periodAbsenceDeduction += absHours * (dayRate / 12.0)
                    }

                    calcCal.add(Calendar.DAY_OF_YEAR, 1)
                }
            }

            val periodSpendings = activeTxList.filter { it.type == "SPENDING" }.sumOf { it.amount }
            val periodDraws = activeTxList.filter { it.type == "DRAW" }.sumOf { it.amount }
            val periodDeposits = activeTxList.filter { it.type == "DEPOSIT" }.sumOf { it.amount }

            val netEarned = maxOf(0.0, periodEarned - periodAbsenceDeduction)
            val calculatedNetBalance = if (currentSettings.isSpendingDeductedFromSalary) {
                prevOpening + netEarned + periodDeposits - periodSpendings - periodDraws
            } else {
                prevOpening + netEarned + periodDeposits - periodDraws
            }

            if (Math.abs(sTx.amount - calculatedNetBalance) > 0.01) {
                repo.insertTransaction(sTx.copy(amount = calculatedNetBalance))
                updatedAny = true
            }

            finalSettlementNet = calculatedNetBalance
            prevOpening = calculatedNetBalance
            prevStartMs = calCutoffMidnight.apply { add(Calendar.DAY_OF_YEAR, 1) }.timeInMillis
        }

        if (updatedAny || Math.abs(currentSettings.openingBalance - finalSettlementNet) > 0.01) {
            repo.insertOrUpdateSalarySettings(
                currentSettings.copy(openingBalance = finalSettlementNet)
            )
        }
    }

    // Toggle pause/resume work
    fun toggleWorkPause(isPaused: Boolean) {
        viewModelScope.launch {
            val currentSettings = repository.getSalarySettingsDirect() ?: SalarySettings()
            val now = System.currentTimeMillis()
            if (isPaused) {
                val updated = currentSettings.copy(
                    isWorkPaused = true,
                    stopWorkDate = now
                )
                repository.insertOrUpdateSalarySettings(updated)
                _userNotice.tryEmit("⏸️ تم إيقاف احتساب العمل والتراكم اليومي مؤقتاً (وضع الإجازة)")
                speakOutText("تم إيقاف احتساب العمل مؤقتاً")
            } else {
                val pauseStart = currentSettings.stopWorkDate
                val newStartWorkDate = if (pauseStart != null && now > pauseStart) {
                    val pausedDuration = now - pauseStart
                    currentSettings.startWorkDate + pausedDuration
                } else {
                    currentSettings.startWorkDate
                }
                val updated = currentSettings.copy(
                    isWorkPaused = false,
                    stopWorkDate = null,
                    startWorkDate = newStartWorkDate
                )
                repository.insertOrUpdateSalarySettings(updated)
                _userNotice.tryEmit("▶️ تم استئناف احتساب العمل والأجر اليومي بنجاح")
                speakOutText("تم استئناف احتساب العمل بنجاح")
            }
        }
    }

    // Leave / Vacation Management Operations
    fun addLeavePeriod(startDate: Long, endDate: Long?, reason: String = "إجازة") {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val startMidnight = Calendar.getInstance().apply {
                timeInMillis = startDate
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis

            val endMidnight = endDate?.let {
                Calendar.getInstance().apply {
                    timeInMillis = it
                    set(Calendar.HOUR_OF_DAY, 23)
                    set(Calendar.MINUTE, 59)
                    set(Calendar.SECOND, 59)
                    set(Calendar.MILLISECOND, 999)
                }.timeInMillis
            }

            val leave = LeaveRecord(
                startDate = startMidnight,
                endDate = endMidnight,
                reason = reason.ifBlank { "إجازة" }
            )
            repository.insertLeave(leave)
            SyncManager.enqueueLeave(getApplication(), activeUser.value, leave)
            _userNotice.tryEmit("🏖️ تم حفظ فترة الإجازة بنجاح")
            speakOutText("تم تسجيل الإجازة بنجاح")
        }
    }

    fun endOngoingLeave(leaveId: Int, endDate: Long = System.currentTimeMillis()) {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val leaves = repository.getAllLeavesDirect()
            val target = leaves.find { it.id == leaveId }
            if (target != null) {
                val endMidnight = Calendar.getInstance().apply {
                    timeInMillis = endDate
                    set(Calendar.HOUR_OF_DAY, 23)
                    set(Calendar.MINUTE, 59)
                    set(Calendar.SECOND, 59)
                    set(Calendar.MILLISECOND, 999)
                }.timeInMillis

                val updated = target.copy(
                    endDate = endMidnight,
                    updatedAt = System.currentTimeMillis(),
                    syncState = "PENDING"
                )
                repository.updateLeave(updated)
                SyncManager.enqueueLeave(getApplication(), activeUser.value, updated)
                _userNotice.tryEmit("▶️ تم إنهاء الإجازة واعتماد تاريخ العودة")
                speakOutText("تم إنهاء الإجازة واستئناف احتساب العمل")
            }
        }
    }

    fun deleteLeavePeriod(leaveId: Int) {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val existing = repository.getLeaveByIdDirect(leaveId)
            repository.deleteLeaveById(leaveId)
            if (existing != null) {
                SyncManager.enqueueLeave(getApplication(), activeUser.value, existing, "DELETE")
            }
            _userNotice.tryEmit("🗑️ تم حذف فترة الإجازة")
        }
    }

    fun updateLeavePeriod(leave: LeaveRecord) {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val updated = leave.copy(updatedAt = System.currentTimeMillis(), syncState = "PENDING")
            repository.updateLeave(updated)
            SyncManager.enqueueLeave(getApplication(), activeUser.value, updated)
            _userNotice.tryEmit("✏️ تم تحديث فترة الإجازة")
        }
    }

    // Update Salary settings (with custom name, currency, standard spending, historical adjustments, and daily reminder settings)
    fun updateSalarySettings(
        salary: Double,
        startDate: Long,
        currency: String,
        standardSpending: Double,
        priorAbsences: Int,
        priorSpendings: Double,
        priorDraws: Double,
        dailyReminderEnabled: Boolean,
        dailyReminderHour: Int,
        dailyReminderMinute: Int,
        employeeName: String,
        voiceEnabled: Boolean = true,
        openingBalance: Double = 0.0,
        securityEnabled: Boolean = false,
        securityPin: String = "",
        biometricEnabled: Boolean = false,
        autoAddDailySpending: Boolean = false,
        isSpendingDeductedFromSalary: Boolean = true,
        isWorkPaused: Boolean = false,
        themeMode: String = "DARK",
        appLanguage: String = "ar",
        workMode: String? = null
    ) {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val current = repository.getSalarySettingsDirect() ?: SalarySettings()
            val resolvedWorkMode = workMode ?: current.workMode
            val resolvedSalary = if (resolvedWorkMode == "PIECE") 0.0 else salary

            // Check if monthly salary rate changed or user explicitly reset start date
            var finalOpeningBalance = openingBalance
            var finalStartDate = startDate
            var finalPriorAbsences = if (resolvedWorkMode == "PIECE") 0 else priorAbsences
            var finalPriorSpendings = priorSpendings
            var finalPriorDraws = priorDraws

            if (resolvedWorkMode != "PIECE" && current.workMode != "PIECE" &&
                current.monthlySalary > 0.0 && resolvedSalary != current.monthlySalary && startDate == current.startWorkDate
            ) {
                val txList = repository.getAllTransactionsDirect()
                val oldMetrics = calculateSalaryMetrics(current, txList)
                // Lock in net balance under old rate into opening balance & create settlement transaction
                finalOpeningBalance = oldMetrics.netBalance
                finalStartDate = System.currentTimeMillis()

                val settlementTx = Transaction(
                    type = "SETTLEMENT",
                    amount = oldMetrics.netBalance,
                    timestamp = finalStartDate,
                    voiceText = "🔒 تصفية وإقفال حساب وتعديل الراتب إلى ${resolvedSalary.toInt()} (الراتب السابق: ${current.monthlySalary.toInt()})"
                )
                repository.insertTransaction(settlementTx)
                SyncManager.enqueueTransaction(getApplication(), activeUser.value, settlementTx)

                finalPriorAbsences = 0
                finalPriorSpendings = 0.0
                finalPriorDraws = 0.0
            }

            val updated = current.copy(
                monthlySalary = resolvedSalary,
                startWorkDate = finalStartDate,
                currency = currency,
                standardSpendingAmount = standardSpending,
                priorAbsenceCount = finalPriorAbsences,
                priorSpendingsAmount = finalPriorSpendings,
                priorDrawsAmount = finalPriorDraws,
                dailyReminderEnabled = dailyReminderEnabled,
                dailyReminderHour = dailyReminderHour,
                dailyReminderMinute = dailyReminderMinute,
                employeeName = employeeName,
                voiceEnabled = voiceEnabled,
                openingBalance = finalOpeningBalance,
                securityEnabled = securityEnabled,
                securityPin = securityPin,
                biometricEnabled = biometricEnabled,
                autoAddDailySpending = autoAddDailySpending,
                isSpendingDeductedFromSalary = isSpendingDeductedFromSalary,
                isWorkPaused = isWorkPaused,
                themeMode = themeMode,
                appLanguage = appLanguage,
                workMode = resolvedWorkMode,
                updatedAt = System.currentTimeMillis(),
                syncState = "PENDING"
            )
            repository.insertOrUpdateSalarySettings(updated)
            val targetWorkerForSync = employeeName.ifBlank { activeUser.value }
            SyncManager.enqueueWorkerSettings(getApplication(), targetWorkerForSync, updated)

            if (resolvedWorkMode != "PIECE") {
                val calMidnight = Calendar.getInstance().apply {
                    timeInMillis = finalStartDate
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                val newHistory = SalaryHistory(
                    monthlySalary = resolvedSalary,
                    dailyRate = resolvedSalary / 30.0,
                    effectiveStartDate = calMidnight.timeInMillis,
                    note = "تحديث إعدادات الراتب"
                )
                repository.insertSalaryHistory(newHistory)
                SyncManager.enqueueSalaryHistory(getApplication(), targetWorkerForSync, newHistory)
            }

            // Ensure initial OPENING_BALANCE transaction is recorded if non-zero and no prior settlement/opening exists
            val existingTx = repository.getAllTransactionsDirect()
            val hasOpeningOrSettlement = existingTx.any { it.type == "OPENING_BALANCE" || it.type == "SETTLEMENT" }
            if (!hasOpeningOrSettlement && Math.abs(finalOpeningBalance) > 0.001) {
                val openingTx = Transaction(
                    type = "OPENING_BALANCE",
                    amount = finalOpeningBalance,
                    timestamp = finalStartDate,
                    voiceText = if (finalOpeningBalance >= 0) "رصيد افتتاحي سابق (له)" else "رصيد افتتاحي سابق (عليه سلف)"
                )
                repository.insertTransaction(openingTx)
                SyncManager.enqueueTransaction(getApplication(), targetWorkerForSync, openingTx)
            }

            if (employeeName.isNotBlank()) {
                loginUser(employeeName)
            }

            // Re-schedule or cancel alarm based on settings change
            if (dailyReminderEnabled) {
                ReminderHelper.scheduleDailyReminder(
                    getApplication(),
                    dailyReminderHour,
                    dailyReminderMinute
                )
            } else {
                ReminderHelper.cancelDailyReminder(getApplication())
            }

            speakOutText("تم تحديث الإعدادات والتنبيه الصوتي اليومي بنجاح")
        }
    }

    // Piece Types & Piece Work Operations
    fun addPieceType(name: String, unitPrice: Double) {
        val trimmedName = name.trim()
        if (trimmedName.isBlank() || unitPrice <= 0.0) return
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val pieceType = PieceType(name = trimmedName, unitPrice = unitPrice)
            repository.insertPieceType(pieceType)
            SyncManager.enqueuePieceType(getApplication(), activeUser.value, pieceType)
            _userNotice.tryEmit("✅ تم إضافة صنف القطعة: $trimmedName")
            speakOutText("تم إضافة صنف $trimmedName بسعر ${ArabicNumbersToWords.convert(unitPrice.toInt())}")
        }
    }

    fun updatePieceType(pieceType: PieceType) {
        if (pieceType.name.isBlank() || pieceType.unitPrice <= 0.0) return
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val updated = pieceType.copy(
                name = pieceType.name.trim(),
                updatedAt = System.currentTimeMillis(),
                syncState = "PENDING"
            )
            repository.updatePieceType(updated)
            SyncManager.enqueuePieceType(getApplication(), activeUser.value, updated)
            _userNotice.tryEmit("✏️ تم تحديث سعر القطعة: ${updated.name}")
        }
    }

    fun deletePieceType(id: Int) {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val existing = repository.getPieceTypeByIdDirect(id)
            repository.deletePieceTypeById(id)
            if (existing != null) {
                SyncManager.enqueuePieceType(getApplication(), activeUser.value, existing, "DELETE")
            }
            _userNotice.tryEmit("🗑️ تم حذف صنف القطعة")
        }
    }

    fun addPieceWorkTransaction(
        pieceType: PieceType,
        quantity: Double,
        note: String? = null,
        customTimestamp: Long? = null
    ) {
        if (quantity <= 0.0 || pieceType.unitPrice <= 0.0) return
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val totalAmount = quantity * pieceType.unitPrice
            val qtyDisplay = if (quantity % 1.0 == 0.0) quantity.toInt().toString() else String.format(Locale.US, "%.1f", quantity)
            val autoDesc = "إنتاج $qtyDisplay × ${pieceType.name} (${pieceType.unitPrice.toInt()} للقطعة)"
            val finalNote = if (!note.isNullOrBlank()) "$autoDesc - ${note.trim()}" else autoDesc
            val tx = Transaction(
                type = "PIECE_WORK",
                amount = totalAmount,
                timestamp = customTimestamp ?: System.currentTimeMillis(),
                voiceText = finalNote,
                pieceName = pieceType.name,
                pieceQuantity = quantity,
                pieceUnitPrice = pieceType.unitPrice
            )
            repository.insertTransaction(tx)
            SyncManager.enqueueTransaction(getApplication(), activeUser.value, tx)

            val currentSettings = repository.getSalarySettingsDirect()
            if (currentSettings != null) {
                val adjusted = adjustOpeningBalanceForOldTx(currentSettings, null, tx)
                if (adjusted != currentSettings) {
                    repository.insertOrUpdateSalarySettings(adjusted)
                    SyncManager.enqueueWorkerSettings(getApplication(), activeUser.value, adjusted)
                }
            }

            val cur = settings.value?.currency ?: "ريال يمني"
            val amountInWords = ArabicNumbersToWords.convert(totalAmount.toInt())
            val announceText = "تم تسجيل إنتاج $qtyDisplay ${pieceType.name} بمبلغ $amountInWords $cur"
            _userNotice.tryEmit("✅ $announceText")
            speakOutText(announceText)
        }
    }

    // Add Direct Transaction
    fun addTransaction(type: String, amount: Double, audioPath: String? = null, text: String? = null, customTimestamp: Long? = null) {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val tx = Transaction(
                type = type,
                amount = amount,
                timestamp = customTimestamp ?: System.currentTimeMillis(),
                voiceNotePath = audioPath,
                voiceText = text
            )
            repository.insertTransaction(tx)
            SyncManager.enqueueTransaction(getApplication(), activeUser.value, tx)
            
            val currentSettings = repository.getSalarySettingsDirect()
            if (currentSettings != null) {
                val adjusted = adjustOpeningBalanceForOldTx(currentSettings, null, tx)
                if (adjusted != currentSettings) {
                    repository.insertOrUpdateSalarySettings(adjusted)
                    SyncManager.enqueueWorkerSettings(getApplication(), activeUser.value, adjusted)
                }
            }
            
            val cur = settings.value?.currency ?: "ريال يمني"
            // Speak confirmation in clean Arabic words
            val amountInWords = ArabicNumbersToWords.convert(amount.toInt())
            val announceText = when (type) {
                "SPENDING" -> "تم تسجيل صرفة بقيمة $amountInWords $cur"
                "DRAW" -> "تم تسجيل سحبية بقيمة $amountInWords $cur"
                "DEPOSIT" -> "تم تسجيل إيداع للحساب بقيمة $amountInWords $cur"
                "ABSENCE" -> {
                    if (amount >= 12.0 || amount <= 0.0) {
                        "تم تسجيل غياب يوم كامل"
                    } else {
                        val hrsDesc = AbsenceUtils.formatAbsenceHoursDescription(amount)
                        "تم تسجيل غياب لمدة $hrsDesc"
                    }
                }
                else -> "تم تسجيل عملية جديدة"
            }
            _userNotice.tryEmit("✅ $announceText")
            speakOutText(announceText)
        }
    }

    // Parse voice commands using Gemini or fallback
    private fun parseAndAddVoiceTransaction(inputText: String) {
        viewModelScope.launch {
            // First show parsing alert
            _errorMessage.value = "جاري فهم كلامك..."
            
            // Attempt Gemini parsing
            var parsedResult = withContext(Dispatchers.IO) {
                GeminiClient.parseArabicVoiceText(inputText)
            }
            
            // Fallback to local regex parser if Gemini fails or is offline
            if (parsedResult == null) {
                parsedResult = LocalArabicParser.parse(inputText)
            }

            _errorMessage.value = null

            if (parsedResult != null) {
                // If it's a valid parsing
                val audioPathToSave = temporaryAudioPath
                temporaryAudioPath = null // consume it
                
                addTransaction(
                    type = parsedResult.type,
                    amount = parsedResult.amount,
                    audioPath = audioPathToSave,
                    text = parsedResult.note?.ifBlank { null } ?: inputText
                )
            } else {
                _errorMessage.value = "عذراً، لم أستطع فهم المبلغ أو العملية"
                speakOutText("عذراً، لم أفهم العملية. يرجى تكرار التسجيل بصوت واضح")
            }
        }
    }

    // Voice Notes Player / Recorder
    fun startVoiceRecordingForCommand() {
        viewModelScope.launch {
            recorderHelper.stopPlayback()
            temporaryAudioPath = null
            _isRecordingVoice.value = true
            speakOutText("تكلم الآن، أنا أسمعك")
            // Start Speech recognizer safely without resource conflict
            speechRecognizerHelper?.startListening()
        }
    }

    fun stopVoiceRecordingForCommand() {
        _isRecordingVoice.value = false
        speechRecognizerHelper?.stopListening()
    }

    fun playTransactionVoiceNote(transaction: Transaction) {
        val path = transaction.voiceNotePath ?: return
        _isPlayingAudioId.value = transaction.id
        recorderHelper.playAudio(path) {
            _isPlayingAudioId.value = null
        }
    }

    fun stopAudioPlayback() {
        recorderHelper.stopPlayback()
        _isPlayingAudioId.value = null
    }

    // Announce current balance and status aloud using Arabic words
    fun announceFinancialStatus() {
        val m = metrics.value
        val s = settings.value ?: SalarySettings()
        val cur = s.currency
        
        val earnedStr = ArabicNumbersToWords.convert(m.earnedSalary.toInt())
        val spendingsStr = ArabicNumbersToWords.convert(m.totalSpendings.toInt())
        val drawsStr = ArabicNumbersToWords.convert(m.totalDraws.toInt())
        
        val balanceSpeech = when {
            m.netBalance > 0.001 -> "لديك في حسابك صافي متبقي لك في ذمة صاحب العمل قدره ${ArabicNumbersToWords.convert(m.netBalance.toInt())} $cur"
            m.netBalance < -0.001 -> "عليك سلف ومسحوبات مستحقة السداد قدرها ${ArabicNumbersToWords.convert(Math.abs(m.netBalance.toInt()))} $cur"
            else -> "حسابك مصفر ومتطابق تماماً بدون أي متبقي"
        }
        
        val openingStr = if (Math.abs(s.openingBalance) > 0.001) {
            val opWords = ArabicNumbersToWords.convert(Math.abs(s.openingBalance.toInt()))
            if (s.openingBalance > 0) "برصيد افتتاحي سابق لك قدره $opWords $cur. " else "برصيد افتتاحي سابق عليك كمسحوبات قدره $opWords $cur. "
        } else {
            ""
        }
        
        val text = if (s.workMode == "PIECE") {
            val piecesWords = ArabicNumbersToWords.convert(m.totalPiecesProduced.toInt())
            "$balanceSpeech. ${openingStr}ومستحقاتك من الشغل بالقطعة حتى اليوم هي $earnedStr $cur بإجمالي $piecesWords قطعة. وإجمالي مصروفاتك هو $spendingsStr $cur. وإجمالي سحبياتك وسلفياتك هي $drawsStr $cur."
        } else {
            val absenceCountText = if (m.absenceCount % 1.0 == 0.0) {
                ArabicNumbersToWords.convert(m.absenceCount.toInt()) + " أيام"
            } else {
                String.format(Locale.US, "%.1f", m.absenceCount) + " أيام"
            }
            "$balanceSpeech. ${openingStr}وراتبك المستحق حتى اليوم هو $earnedStr $cur. وإجمالي مصروفاتك هو $spendingsStr $cur. وإجمالي سحبياتك وسلفياتك هي $drawsStr $cur. وغبت $absenceCountText."
        }
        speakOutText(text)
    }

    fun speakOutText(text: String) {
        if (settings.value?.voiceEnabled != false) {
            ttsHelper.speak(text)
        }
    }

    private fun getDeletedSpendingDates(user: String?): MutableSet<String> {
        val key = "deleted_spending_dates_${user ?: "default"}"
        val set = sharedPrefs.getStringSet(key, null)
        return set?.toMutableSet() ?: mutableSetOf()
    }

    private fun saveDeletedSpendingDate(user: String?, dateStr: String) {
        val key = "deleted_spending_dates_${user ?: "default"}"
        val current = getDeletedSpendingDates(user)
        current.add(dateStr)
        sharedPrefs.edit().putStringSet(key, current).apply()
    }

    fun deleteTransaction(tx: Transaction) {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            if (tx.type == "SPENDING") {
                val cal = Calendar.getInstance().apply {
                    timeInMillis = tx.timestamp
                }
                val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.ENGLISH)
                val dateStr = sdf.format(cal.time)
                saveDeletedSpendingDate(activeUser.value, dateStr)
            }

            repository.deleteTransaction(tx)
            SyncManager.enqueueTransaction(getApplication(), activeUser.value, tx, "DELETE")
            
            val currentSettings = repository.getSalarySettingsDirect()
            if (currentSettings != null) {
                val adjusted = adjustOpeningBalanceForOldTx(currentSettings, tx, null)
                if (adjusted != currentSettings) {
                    repository.insertOrUpdateSalarySettings(adjusted)
                    SyncManager.enqueueWorkerSettings(getApplication(), activeUser.value, adjusted)
                }
            }

            // Delete voice file if exists
            tx.voiceNotePath?.let { path ->
                val file = File(path)
                if (file.exists()) {
                    file.delete()
                }
            }
            _userNotice.tryEmit("🗑️ تم مسح العملية بنجاح")
            speakOutText("تم مسح العملية")
        }
    }

    fun updateTransaction(tx: Transaction) {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val oldTxList = repository.getAllTransactionsDirect()
            val oldTx = oldTxList.find { it.id == tx.id }
            val updatedTx = tx.copy(updatedAt = System.currentTimeMillis(), syncState = "PENDING")
            repository.insertTransaction(updatedTx)
            SyncManager.enqueueTransaction(getApplication(), activeUser.value, updatedTx)

            val currentSettings = repository.getSalarySettingsDirect()
            if (currentSettings != null && oldTx != null) {
                val adjusted = adjustOpeningBalanceForOldTx(currentSettings, oldTx, updatedTx)
                if (adjusted != currentSettings) {
                    repository.insertOrUpdateSalarySettings(adjusted)
                    SyncManager.enqueueWorkerSettings(getApplication(), activeUser.value, adjusted)
                }
            }

            _userNotice.tryEmit("✏️ تم تحديث العملية بنجاح")
            speakOutText("تم تحديث العملية بنجاح")
        }
    }

    fun resetAllData() {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val user = activeUser.value
            sharedPrefs.edit().remove("deleted_spending_dates_${user ?: "default"}").apply()
            repository.deleteAllTransactions()
            repository.deleteAllPieceTypes()
            repository.insertOrUpdateSalarySettings(SalarySettings())
            speakOutText("تم تصفير جميع البيانات والبدء من جديد")
        }
    }

    fun getReportText(): String {
        val m = metrics.value
        val s = settings.value ?: SalarySettings()
        val cur = s.currency
        val sdf = SimpleDateFormat("yyyy/MM/dd", Locale("ar"))
        val startDateStr = sdf.format(Date(s.startWorkDate))

        val actualWorkedDays = m.workedDays
        val avgSpendingPerDay = if (actualWorkedDays > 0) m.totalSpendings / actualWorkedDays else 0.0
        val avgDrawsPerDay = if (actualWorkedDays > 0) m.totalDraws / actualWorkedDays else 0.0
        val dailySalaryRate = m.dailyRate
        val employeeName = if (s.employeeName.isBlank()) "حسام الحطامي" else s.employeeName

        val openingBalanceLine = if (s.openingBalance != 0.0) "\n            💰 رصيد افتتاحي (حساب سابق): ${s.openingBalance.toInt()} $cur" else ""

        if (s.workMode == "PIECE") {
            val totalPiecesStr = if (m.totalPiecesProduced % 1.0 == 0.0) m.totalPiecesProduced.toInt().toString() else String.format(Locale.US, "%.1f", m.totalPiecesProduced)
            return """
            📊 *تقرير الحساب المالي (نظام القطعة) للموظف: $employeeName* 📊
            
            📅 تاريخ بدء العمل: $startDateStr
            ✂️ نظام الحساب: بالقطعة (حسب الإنتاج)
            💰 مستحقات الإنتاج حتى اليوم: ${m.earnedSalary.toInt()} $cur$openingBalanceLine
            🧵 إجمالي القطع المنتجة: $totalPiecesStr قطعة
            🛠️ أيام الإنتاج المسجلة: ${actualWorkedDays.toInt()} أيام
            
            ------------------------
            💸 *التفاصيل المالية:*
            🍔 إجمالي المصروفات اليومية: ${m.totalSpendings.toInt()} $cur
            💸 إجمالي السحبيات (سلفيات): ${m.totalDraws.toInt()} $cur
            
            ========================
            ${when {
                m.netBalance > 0.001 -> "💵 *المبلغ المتبقي الصافي له: ${m.netBalance.toInt()} $cur*"
                m.netBalance < -0.001 -> "⚠️ *المبلغ المطلوب سداده عليه (سلف ومسحوبات فائضة): ${Math.abs(m.netBalance.toInt())} $cur*"
                else -> "⚖️ *الحساب مصفر ومتطابق تماماً (0 $cur)*"
            }}
            ========================
            
            تم التصدير بواسطة تطبيق حساب العامل الذكي 📱
        """.trimIndent()
        }

        return """
            📊 *تقرير الحساب المالي للموظف: $employeeName* 📊
            
            📅 تاريخ بدء العمل: $startDateStr
            💵 الراتب الشهري الأساسي: ${s.monthlySalary.toInt()} $cur
            💰 الراتب المستحق حتى اليوم: ${m.earnedSalary.toInt()} $cur$openingBalanceLine
            
            📅 إجمالي أيام المنقضية: ${m.elapsedDays} أيام
            ❌ غيابات غير مدفوعة: ${m.absenceCount} أيام
            🛠️ أيام الشغل الفعلية: ${actualWorkedDays} أيام
            
            ------------------------
            💸 *التفاصيل لأيام الشغل كامل:*
            🍔 إجمالي المصروفات اليومية: ${m.totalSpendings.toInt()} $cur
            💸 إجمالي السحبيات (سلفيات): ${m.totalDraws.toInt()} $cur
            
            ------------------------
            📅 *التفاصيل لليوم الواحد:*
            💵 مستحق الراتب لليوم الواحد: ${dailySalaryRate.toInt()} $cur
            🍔 متوسط الصرفيات لليوم الواحد: ${avgSpendingPerDay.toInt()} $cur
            💸 متوسط السحبيات لليوم الواحد: ${avgDrawsPerDay.toInt()} $cur
            
            ========================
            ${when {
                m.netBalance > 0.001 -> "💵 *المبلغ المتبقي الصافي له: ${m.netBalance.toInt()} $cur*"
                m.netBalance < -0.001 -> "⚠️ *المبلغ المطلوب سداده عليه (سلف ومسحوبات فائضة): ${Math.abs(m.netBalance.toInt())} $cur*"
                else -> "⚖️ *الحساب مصفر ومتطابق تماماً (0 $cur)*"
            }}
            ========================
            
            تم التصدير بواسطة تطبيق حساب العامل الذكي 📱
        """.trimIndent()
    }

    private val autoAddMutex = Mutex()

    suspend fun syncAutoDailySpendingsForWorker(
        workerName: String,
        uDb: AppDatabase,
        settings: SalarySettings
    ) = withContext(Dispatchers.IO) {
        if (!settings.autoAddDailySpending || settings.standardSpendingAmount <= 0) return@withContext
        autoAddMutex.withLock {
            try {
                val txList = uDb.transactionDao().getAllTransactionsDirect()
                val leaves = uDb.leaveDao().getAllLeavesDirect()
                val deletedDatesSet = getDeletedSpendingDates(workerName)
                val dateFormat = SimpleDateFormat("yyyy-MM-dd", Locale.ENGLISH)
                
                // إذا تم تقفيل/تصفية حساب سابق، تبدأ الصرفة التلقائية من اليوم التالي للتصفية
                val priorSettlement = txList.filter { it.type == "SETTLEMENT" }.maxByOrNull { it.timestamp }
                val effectiveStartMs = if (priorSettlement != null) {
                    Calendar.getInstance().apply {
                        timeInMillis = priorSettlement.timestamp
                        add(Calendar.DAY_OF_YEAR, 1)
                        set(Calendar.HOUR_OF_DAY, 0)
                        set(Calendar.MINUTE, 0)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                    }.timeInMillis
                } else {
                    settings.startWorkDate
                }

                val calStart = Calendar.getInstance().apply {
                    timeInMillis = effectiveStartMs
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                
                val calToday = Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }

                val maxAllowedCal = settings.stopWorkDate?.let { stopMs ->
                    Calendar.getInstance().apply {
                        timeInMillis = stopMs
                        set(Calendar.HOUR_OF_DAY, 0)
                        set(Calendar.MINUTE, 0)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                    }
                }
                val targetEndCal = if (maxAllowedCal != null && maxAllowedCal.before(calToday)) maxAllowedCal else calToday
                
                val existingSpendingDays = txList.filter { it.type == "SPENDING" }.map { tx ->
                    Calendar.getInstance().apply {
                        timeInMillis = tx.timestamp
                        set(Calendar.HOUR_OF_DAY, 0)
                        set(Calendar.MINUTE, 0)
                        set(Calendar.SECOND, 0)
                        set(Calendar.MILLISECOND, 0)
                    }.timeInMillis
                }.toSet()

                val listToInsert = mutableListOf<Transaction>()
                val daysLimit = 180
                var daysAdded = 0
                
                while (!calStart.after(targetEndCal) && daysAdded < daysLimit) {
                    val dayMidnight = calStart.timeInMillis
                    val dateStr = dateFormat.format(calStart.time)
                    val inLeave = LeaveUtils.isDayInLeave(dayMidnight, leaves)
                    if (!inLeave && !existingSpendingDays.contains(dayMidnight) && !deletedDatesSet.contains(dateStr)) {
                        listToInsert.add(
                            Transaction(
                                type = "SPENDING",
                                amount = settings.standardSpendingAmount,
                                timestamp = dayMidnight + 12 * 60 * 60 * 1000, // ظهراً
                                voiceText = "صرفة يومية تلقائية 🤖"
                            )
                        )
                    }
                    calStart.add(Calendar.DAY_OF_YEAR, 1)
                    daysAdded++
                }

                if (listToInsert.isNotEmpty()) {
                    for (tx in listToInsert) {
                        uDb.transactionDao().insertTransaction(tx)
                        SyncManager.enqueueTransaction(getApplication(), workerName, tx)
                    }
                    if (workerName == activeUser.value && settings.voiceEnabled) {
                        speakOutText("تمت إضافة الصرفيات التلقائية المتأخرة")
                    }
                }
            } catch (e: Exception) {
                Log.e("SalaryViewModel", "Error auto-adding spendings for $workerName", e)
            }
        }
    }

    private fun autoAddDailySpendingsIfEnabled(settings: SalarySettings) {
        viewModelScope.launch(Dispatchers.IO) {
            val user = activeUser.value
            if (user != null) {
                val uDb = AppDatabase.getDatabaseForUser(getApplication(), user)
                syncAutoDailySpendingsForWorker(user, uDb, settings)
            }
        }
    }

    fun checkForUpdates(isManual: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            if (isManual) {
                _userNotice.tryEmit("🔍 جاري فحص التحديثات المباشرة...")
            }

            val urlsToTry = listOf(
                "https://raw.githubusercontent.com/Husamalhattami/smart-worker-account/main/update.json",
                "https://raw.githubusercontent.com/Husamalhattami/smart-worker-account/master/update.json",
                "https://raw.githubusercontent.com/Husamalhattami/smart-worker-account/main/version.json",
                "https://raw.githubusercontent.com/Husamalhattami/smart-worker-account/master/version.json"
            )
            var success = false
            var lastResponseCode = -1

            for (urlString in urlsToTry) {
                try {
                    val url = java.net.URL(urlString)
                    val connection = url.openConnection() as java.net.HttpURLConnection
                    connection.requestMethod = "GET"
                    connection.connectTimeout = 6000
                    connection.readTimeout = 6000
                    connection.useCaches = false
                    connection.setRequestProperty("Cache-Control", "no-cache, no-store, must-revalidate")
                    connection.setRequestProperty("Pragma", "no-cache")
                    connection.setRequestProperty("User-Agent", "AndroidSalaryApp/1.3.1")

                    lastResponseCode = connection.responseCode
                    if (lastResponseCode == 200) {
                        val text = connection.inputStream.bufferedReader().use { it.readText() }
                        val json = org.json.JSONObject(text)
                        
                        val versionCode = if (json.has("versionCode")) {
                            json.optInt("versionCode", json.optString("versionCode", "131").toIntOrNull() ?: 131)
                        } else {
                            json.optInt("version_code", 131)
                        }
                        
                        val versionName = json.optString("versionName", json.optString("version_name", "1.3.1"))
                        val changelog = json.optString("changelog", json.optString("notes", ""))
                        val updateUrl = json.optString("updateUrl", json.optString("download_url", "https://github.com/husamalhattami100"))
                        val isMandatory = json.optBoolean("isMandatory", json.optBoolean("is_mandatory", json.optBoolean("forceUpdate", json.optBoolean("force_update", false))))

                        val hasNewer = isRemoteVersionNewer(versionCode, versionName)

                        if (hasNewer) {
                            _updateInfo.value = UpdateInfo(
                                hasUpdate = true,
                                versionName = versionName,
                                changelog = changelog,
                                updateUrl = updateUrl,
                                isMandatory = isMandatory
                            )
                            if (isManual) {
                                _userNotice.tryEmit("📢 يتوفر تحديث جديد v$versionName!")
                            }
                        } else {
                            _updateInfo.value = UpdateInfo(hasUpdate = false)
                            if (isManual) {
                                _userNotice.tryEmit("✅ أنت تستخدم أحدث إصدار من التطبيق (v1.3.1)")
                            }
                        }
                        success = true
                        break
                    }
                } catch (e: Exception) {
                    Log.e("SalaryViewModel", "Error fetching update from $urlString", e)
                }
            }

            if (!success) {
                _updateInfo.value = UpdateInfo(hasUpdate = false)
                if (isManual) {
                    if (lastResponseCode > 0) {
                        _userNotice.tryEmit("⚠️ تعذر العثور على ملف التحديث في السيرفر (كود $lastResponseCode)")
                    } else {
                        _userNotice.tryEmit("⚠️ تعذر الاتصال بسيرفر التحديثات. يرجى التأكد من توفر الإنترنت")
                    }
                }
            }
        }
    }

    private fun isRemoteVersionNewer(remoteCode: Int, remoteName: String): Boolean {
        val currentCode = 131
        val currentName = "1.3.1"

        // If remote code is clearly an integer higher than 130 (e.g. 131, 140, etc.)
        if (remoteCode > currentCode && remoteCode >= 100) {
            return true
        }

        // Compare semantic version names (e.g. "1.3.0" vs "1.4.0")
        val currentParts = currentName.split(".").mapNotNull { it.trim().toIntOrNull() }
        val remoteParts = remoteName.split(".").mapNotNull { it.trim().toIntOrNull() }

        if (currentParts.isNotEmpty() && remoteParts.isNotEmpty()) {
            val maxLen = maxOf(currentParts.size, remoteParts.size)
            for (i in 0 until maxLen) {
                val cPart = currentParts.getOrElse(i) { 0 }
                val rPart = remoteParts.getOrElse(i) { 0 }
                if (rPart > cPart) return true
                if (rPart < cPart) return false
            }
            return false
        }

        return false
    }

    suspend fun exportBackupJson(): String = withContext(Dispatchers.IO) {
        val s = repository.getSalarySettingsDirect() ?: SalarySettings()
        val txs = repository.getAllTransactionsDirect()
        val pieceTypes = repository.getAllPieceTypesDirect()

        val settingsObj = JSONObject().apply {
            put("id", s.id)
            put("monthlySalary", s.monthlySalary)
            put("startWorkDate", s.startWorkDate)
            put("stopWorkDate", s.stopWorkDate ?: 0L)
            put("currency", s.currency)
            put("standardSpendingAmount", s.standardSpendingAmount)
            put("priorAbsenceCount", s.priorAbsenceCount)
            put("priorSpendingsAmount", s.priorSpendingsAmount)
            put("priorDrawsAmount", s.priorDrawsAmount)
            put("dailyReminderEnabled", s.dailyReminderEnabled)
            put("dailyReminderHour", s.dailyReminderHour)
            put("dailyReminderMinute", s.dailyReminderMinute)
            put("employeeName", s.employeeName)
            put("voiceEnabled", s.voiceEnabled)
            put("openingBalance", s.openingBalance)
            put("securityEnabled", s.securityEnabled)
            put("securityPin", s.securityPin)
            put("biometricEnabled", s.biometricEnabled)
            put("autoAddDailySpending", s.autoAddDailySpending)
            put("isSpendingDeductedFromSalary", s.isSpendingDeductedFromSalary)
            put("themeMode", s.themeMode)
            put("appLanguage", s.appLanguage)
            put("workMode", s.workMode)
        }

        val txArray = JSONArray()
        for (tx in txs) {
            val obj = JSONObject().apply {
                put("id", tx.id)
                put("type", tx.type)
                put("amount", tx.amount)
                put("timestamp", tx.timestamp)
                put("voiceNotePath", tx.voiceNotePath ?: "")
                put("voiceText", tx.voiceText ?: "")
                put("pieceName", tx.pieceName ?: "")
                put("pieceQuantity", tx.pieceQuantity)
                put("pieceUnitPrice", tx.pieceUnitPrice)
            }
            txArray.put(obj)
        }

        val pieceArray = JSONArray()
        for (p in pieceTypes) {
            val pObj = JSONObject().apply {
                put("id", p.id)
                put("name", p.name)
                put("unitPrice", p.unitPrice)
                put("createdAt", p.createdAt)
            }
            pieceArray.put(pObj)
        }

        val root = JSONObject().apply {
            put("version", 2)
            put("appName", "SmartWorkerAccount")
            put("exportDate", System.currentTimeMillis())
            put("settings", settingsObj)
            put("transactions", txArray)
            put("pieceTypes", pieceArray)
        }

        root.toString(2)
    }

    suspend fun restoreBackupJson(jsonString: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val root = JSONObject(jsonString)
            var targetName = activeUser.value ?: ""

            if (root.has("settings")) {
                val sObj = root.getJSONObject("settings")
                val backupName = sObj.optString("employeeName", "").trim()
                if (backupName.isNotBlank()) {
                    targetName = backupName
                } else if (targetName.isBlank()) {
                    targetName = "حساب_افتراضي"
                }

                val usersSet = sharedPrefs.getStringSet("registered_users", emptySet())?.toMutableSet() ?: mutableSetOf()
                usersSet.add(targetName)
                sharedPrefs.edit()
                    .putStringSet("registered_users", usersSet)
                    .putString("active_user", targetName)
                    .apply()

                registeredUsers.value = usersSet.toList().sorted()
                activeUser.value = targetName

                val targetRepo = getRepoForUser(targetName)
                currentRepoFlow.value = targetRepo

                val restoredSettings = SalarySettings(
                    id = 1,
                    monthlySalary = sObj.optDouble("monthlySalary", 150000.0),
                    startWorkDate = sObj.optLong("startWorkDate", sObj.optLong("startDate", System.currentTimeMillis())),
                    stopWorkDate = if (sObj.has("stopWorkDate") && sObj.getLong("stopWorkDate") > 0) sObj.getLong("stopWorkDate") else null,
                    currency = sObj.optString("currency", "ريال يمني"),
                    standardSpendingAmount = sObj.optDouble("standardSpendingAmount", sObj.optDouble("standardSpending", 2000.0)),
                    priorAbsenceCount = sObj.optInt("priorAbsenceCount", sObj.optInt("priorAbsences", 0)),
                    priorSpendingsAmount = sObj.optDouble("priorSpendingsAmount", sObj.optDouble("priorSpendings", 0.0)),
                    priorDrawsAmount = sObj.optDouble("priorDrawsAmount", sObj.optDouble("priorDraws", 0.0)),
                    dailyReminderEnabled = sObj.optBoolean("dailyReminderEnabled", true),
                    dailyReminderHour = sObj.optInt("dailyReminderHour", 5),
                    dailyReminderMinute = sObj.optInt("dailyReminderMinute", 0),
                    employeeName = targetName,
                    voiceEnabled = sObj.optBoolean("voiceEnabled", true),
                    openingBalance = sObj.optDouble("openingBalance", 0.0),
                    securityEnabled = sObj.optBoolean("securityEnabled", false),
                    securityPin = sObj.optString("securityPin", ""),
                    biometricEnabled = sObj.optBoolean("biometricEnabled", false),
                    autoAddDailySpending = sObj.optBoolean("autoAddDailySpending", false),
                    isSpendingDeductedFromSalary = sObj.optBoolean("isSpendingDeductedFromSalary", true),
                    themeMode = sObj.optString("themeMode", "DARK"),
                    appLanguage = sObj.optString("appLanguage", "ar"),
                    workMode = sObj.optString("workMode", "MONTHLY")
                )
                targetRepo.insertOrUpdateSalarySettings(restoredSettings)

                if (root.has("transactions")) {
                    val txArray = root.getJSONArray("transactions")
                    targetRepo.deleteAllTransactions()
                    for (i in 0 until txArray.length()) {
                        val obj = txArray.getJSONObject(i)
                        val vNote = obj.optString("voiceNotePath", obj.optString("audioNotePath", ""))
                        val vText = obj.optString("voiceText", obj.optString("note", ""))
                        val pName = obj.optString("pieceName", "")
                        val tx = Transaction(
                            id = 0,
                            type = obj.optString("type", "SPENDING"),
                            amount = obj.optDouble("amount", 0.0),
                            timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                            voiceNotePath = if (vNote.isBlank()) null else vNote,
                            voiceText = if (vText.isBlank()) null else vText,
                            pieceName = if (pName.isBlank()) null else pName,
                            pieceQuantity = obj.optDouble("pieceQuantity", 0.0),
                            pieceUnitPrice = obj.optDouble("pieceUnitPrice", 0.0)
                        )
                        targetRepo.insertTransaction(tx)
                    }
                }

                if (root.has("pieceTypes")) {
                    val pieceArray = root.getJSONArray("pieceTypes")
                    targetRepo.deleteAllPieceTypes()
                    for (i in 0 until pieceArray.length()) {
                        val pObj = pieceArray.getJSONObject(i)
                        val pName = pObj.optString("name", "").trim()
                        val pPrice = pObj.optDouble("unitPrice", 0.0)
                        if (pName.isNotEmpty() && pPrice > 0.0) {
                            targetRepo.insertPieceType(
                                PieceType(
                                    id = 0,
                                    name = pName,
                                    unitPrice = pPrice,
                                    createdAt = pObj.optLong("createdAt", System.currentTimeMillis())
                                )
                            )
                        }
                    }
                }
            }

            _userNotice.tryEmit("✅ تم استعادة النسخة الاحتياطية بنجاح لـ ($targetName)!")
            true
        } catch (e: Exception) {
            Log.e("SalaryViewModel", "Error restoring backup JSON", e)
            _userNotice.tryEmit("❌ فشلت استعادة النسخة الاحتياطية. صيغة الملف غير صحيحة.")
            false
        }
    }

    fun addCustomCurrency(name: String, symbol: String, flag: String = "💱") {
        viewModelScope.launch {
            val trimmedName = name.trim()
            val trimmedSymbol = symbol.trim().ifEmpty { trimmedName }
            if (trimmedName.isNotEmpty()) {
                val id = "CUSTOM_${System.currentTimeMillis()}"
                repository.insertCurrency(
                    CurrencyItem(
                        id = id,
                        name = trimmedName,
                        symbol = trimmedSymbol,
                        flag = flag.trim().ifEmpty { "💱" },
                        isCustom = true
                    )
                )
                _userNotice.tryEmit("✅ تم إضافة العملة الجديدة: $trimmedName")
            }
        }
    }

    fun deleteCurrency(currencyItem: CurrencyItem) {
        viewModelScope.launch {
            repository.deleteCurrency(currencyItem)
            _userNotice.tryEmit("🗑️ تم حذف العملة")
        }
    }

    fun addSalaryHistory(monthlySalary: Double, effectiveStartDate: Long, note: String = "") {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val dailyRate = if (monthlySalary > 0) monthlySalary / 30.0 else 0.0
            val calMidnight = Calendar.getInstance().apply {
                timeInMillis = effectiveStartDate
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val history = SalaryHistory(
                monthlySalary = monthlySalary,
                dailyRate = dailyRate,
                effectiveStartDate = calMidnight.timeInMillis,
                note = note.trim()
            )
            repository.insertSalaryHistory(history)
            SyncManager.enqueueSalaryHistory(getApplication(), activeUser.value, history)
            
            // Also update current salary settings if this is the newest rate
            val currentSettings = repository.getSalarySettingsDirect() ?: SalarySettings()
            val histories = repository.getAllSalaryHistoriesDirect()
            val latestHistory = histories.maxByOrNull { it.effectiveStartDate }
            if (latestHistory != null && latestHistory.effectiveStartDate >= currentSettings.startWorkDate) {
                val updatedSettings = currentSettings.copy(
                    monthlySalary = latestHistory.monthlySalary,
                    updatedAt = System.currentTimeMillis(),
                    syncState = "PENDING"
                )
                repository.insertOrUpdateSalarySettings(updatedSettings)
                SyncManager.enqueueWorkerSettings(getApplication(), activeUser.value, updatedSettings)
            }
            _userNotice.tryEmit("✅ تم حفظ سجل الراتب للفيئة المالية المحدد")
        }
    }

    fun deleteSalaryHistory(id: Int) {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val existing = repository.getSalaryHistoryByIdDirect(id)
            repository.deleteSalaryHistoryById(id)
            if (existing != null) {
                SyncManager.enqueueSalaryHistory(getApplication(), activeUser.value, existing, "DELETE")
            }
            _userNotice.tryEmit("🗑️ تم حذف سجل الراتب")
        }
    }

    override fun onCleared() {
        super.onCleared()
        ttsHelper.shutdown()
        recorderHelper.stopPlayback()
        speechRecognizerHelper?.destroy()
    }
}
