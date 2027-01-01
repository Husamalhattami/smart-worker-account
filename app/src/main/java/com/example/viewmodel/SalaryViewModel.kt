package com.example.viewmodel

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.example.BuildConfig
import com.example.backup.*
import com.example.data.*
import com.example.sync.*
import com.example.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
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
    val pieceTypeSummaries: List<PieceProductionSummary> = emptyList(),
    val accumulatedEarned: Double = 0.0,
    val todayPendingEarned: Double = 0.0,
    val todayPiecesProduced: Double = 0.0,
    val todayAbsenceDeduction: Double = 0.0,
    val totalAbsenceDeduction: Double = 0.0,
    val absentShiftCount: Int = 0,
    val externalShiftSpendingTotal: Double = 0.0,
    val isSpendingDeductedFromSalary: Boolean = true,
    val grossEarnedBeforeAbsence: Double = 0.0
)

data class AppSecurityState(
    val isEnabled: Boolean = false,
    val hasPinSet: Boolean = false,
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
    val totalPieces: Double = 0.0,
    val accumulatedEarned: Double = 0.0,
    val todayPendingEarned: Double = 0.0
)

private data class WorkerBalanceBreakdown(
    val netBalance: Double,
    val totalEarned: Double,
    val totalDeductions: Double,
    val totalPieces: Double,
    val accumulatedEarned: Double = 0.0,
    val todayPendingEarned: Double = 0.0
)

data class UpdateInfo(
    val hasUpdate: Boolean = false,
    val versionName: String = "",
    val changelog: String = "",
    val updateUrl: String = "",
    val isMandatory: Boolean = false
)

data class SubscriptionActivatedNotice(
    val planName: String,
    val expiryLabel: String,
    val title: String = "",
    val body: String = "",
    val isRenewal: Boolean = false
)

enum class PhoneOtpStep {
    ENTER_PHONE,
    VERIFY_OTP,
    CREATE_PASSWORD
}

data class PhoneOtpUiState(
    val step: PhoneOtpStep = PhoneOtpStep.ENTER_PHONE,
    val selectedCountry: PhoneCountryOption = PhoneCountryAndCarrierHelper.DEFAULT_COUNTRY,
    val localDigits: String = "",
    val verifiedPhoneE164: String = "",
    val verifiedSession: SupabaseSession? = null,
    val resendCooldownSeconds: Int = 0
)

enum class PhoneLinkStep {
    IDLE,
    ENTER_PHONE,
    VERIFY_OTP
}

data class PhoneLinkUiState(
    val step: PhoneLinkStep = PhoneLinkStep.IDLE,
    val localDigits: String = "",
    val pendingPhoneE164: String = "",
    val resendCooldownSeconds: Int = 0
)

enum class PasswordResetStep {
    IDLE,
    EMAIL_INPUT,
    EMAIL_SENT,
    PHONE_ENTER,
    PHONE_VERIFY_OTP,
    PHONE_NEW_PASSWORD
}

data class PasswordResetUiState(
    val step: PasswordResetStep = PasswordResetStep.IDLE,
    val email: String = "",
    val localDigits: String = "",
    val pendingPhoneE164: String = "",
    val verifiedSession: SupabaseSession? = null,
    val resendCooldownSeconds: Int = 0
)

sealed class SyncUiStatus {
    data object Idle : SyncUiStatus()
    data object Syncing : SyncUiStatus()
    data class Success(val syncedCount: Int, val timestampMs: Long = System.currentTimeMillis()) : SyncUiStatus()
    data class Failed(val reason: String, val timestampMs: Long = System.currentTimeMillis()) : SyncUiStatus()
}

class SalaryViewModel(application: Application) : AndroidViewModel(application) {

    private val sharedPrefs = application.getSharedPreferences("salary_app_prefs", android.content.Context.MODE_PRIVATE)
    private val securityPrefs = application.getSharedPreferences("app_security_prefs", android.content.Context.MODE_PRIVATE)

    init {
        val legacyPlainPin = securityPrefs.getString("security_pin", "").orEmpty().trim()
        val existingHash = securityPrefs.getString("security_pin_hash", "").orEmpty().trim()
        if (legacyPlainPin.isNotEmpty() || securityPrefs.contains("security_pin")) {
            val editor = securityPrefs.edit().remove("security_pin")
            if (legacyPlainPin.isNotEmpty() && existingHash.isEmpty()) {
                editor.putString("security_pin_hash", SecurePrefsHelper.hashPin(legacyPlainPin))
            }
            editor.apply()
        }
    }

    private val _appSecurityState = MutableStateFlow(
        run {
            val hasHash = !securityPrefs.getString("security_pin_hash", "").isNullOrBlank()
            val enabled = securityPrefs.getBoolean("security_enabled", false) && hasHash
            AppSecurityState(
                isEnabled = enabled,
                hasPinSet = hasHash,
                isBiometricEnabled = enabled && securityPrefs.getBoolean("biometric_enabled", false)
            )
        }
    )
    val appSecurityState: StateFlow<AppSecurityState> = _appSecurityState.asStateFlow()

    // --- Device-local app-wide preferences (language, themeMode, voiceEnabled) ---
    private val _appPreferences = MutableStateFlow(com.example.util.AppPreferencesStore.load(application))
    val appPreferences: StateFlow<com.example.util.AppGlobalPreferences> = _appPreferences.asStateFlow()

    // --- Employee registry (independent 1+ numbering for Individual vs per-Enterprise, preserving legacy 101+) ---
    fun activeEmployeeNumberScope(): String {
        val acc = localAccountState.value
        val isEnt = if (acc?.isAuthenticatedUser == true) {
            acc.accountTier.equals(com.example.sync.AccountTier.ENTERPRISE, ignoreCase = true)
        } else {
            _guestTrialState.value.selectedAccountTier.equals(com.example.sync.AccountTier.ENTERPRISE, ignoreCase = true)
        }
        return if (isEnt) {
            com.example.util.EmployeeRegistryManager.buildEnterpriseScopeKey(acc?.supabaseUserId)
        } else {
            com.example.util.EmployeeRegistryManager.SCOPE_INDIVIDUAL
        }
    }

    private val _employeeNumbers = MutableStateFlow(
        com.example.util.EmployeeRegistryManager.readWorkerNumberMap(sharedPrefs).toMap()
    )
    val employeeNumbers: StateFlow<Map<String, Int>> = _employeeNumbers.asStateFlow()

    private fun refreshEmployeeNumbersMap() {
        val legacyMap = com.example.util.EmployeeRegistryManager.readWorkerNumberMap(sharedPrefs)
        val scopedMap = com.example.util.EmployeeRegistryManager.readWorkerNumberMap(sharedPrefs, activeEmployeeNumberScope())
        val merged = linkedMapOf<String, Int>()
        merged.putAll(legacyMap)
        merged.putAll(scopedMap)
        _employeeNumbers.value = merged.toMap()
    }

    fun peekNextEmployeeNumber(): Int {
        return com.example.util.EmployeeRegistryManager.nextAvailableNumber(
            prefs = sharedPrefs,
            scope = activeEmployeeNumberScope()
        )
    }

    fun getEmployeeNumberForWorker(workerName: String): Int? {
        return com.example.util.EmployeeRegistryManager.getAssignedNumber(sharedPrefs, workerName, activeEmployeeNumberScope())
            ?: com.example.util.EmployeeRegistryManager.getAssignedNumber(sharedPrefs, workerName)
    }

    // --- Phase 5: Account type selection, configurable free trial & separate company settings ---
    private val _companySettings = MutableStateFlow(com.example.util.CompanySettingsStore.load(sharedPrefs))
    val companySettings: StateFlow<com.example.util.CompanySettings> = _companySettings.asStateFlow()

    private val _trialPolicy = MutableStateFlow(com.example.util.GuestTrialManager.loadPolicy(sharedPrefs))
    val trialPolicy: StateFlow<com.example.util.ConfigurableTrialPolicy> = _trialPolicy.asStateFlow()

    private val _guestTrialState = MutableStateFlow(com.example.util.GuestTrialManager.loadState(sharedPrefs))
    val guestTrialState: StateFlow<com.example.util.GuestTrialState> = _guestTrialState.asStateFlow()

    private val _individualWorkSchedules = MutableStateFlow(
        com.example.util.LocalWorkScheduleStore.load(sharedPrefs, com.example.util.WorkScheduleScope.INDIVIDUAL)
    )
    val individualWorkSchedules: StateFlow<List<com.example.util.WeeklyWorkSchedule>> = _individualWorkSchedules.asStateFlow()

    private val _enterpriseWorkSchedules = MutableStateFlow(
        com.example.util.LocalWorkScheduleStore.load(sharedPrefs, com.example.util.WorkScheduleScope.ENTERPRISE)
    )
    val enterpriseWorkSchedules: StateFlow<List<com.example.util.WeeklyWorkSchedule>> = _enterpriseWorkSchedules.asStateFlow()

    private val _individualWorkShifts = MutableStateFlow(
        com.example.util.LocalShiftStore.loadShifts(sharedPrefs, com.example.util.WorkScheduleScope.INDIVIDUAL)
    )
    val individualWorkShifts: StateFlow<List<com.example.util.WorkShift>> = _individualWorkShifts.asStateFlow()

    private val _enterpriseWorkShifts = MutableStateFlow(
        com.example.util.LocalShiftStore.loadShifts(sharedPrefs, com.example.util.WorkScheduleScope.ENTERPRISE)
    )
    val enterpriseWorkShifts: StateFlow<List<com.example.util.WorkShift>> = _enterpriseWorkShifts.asStateFlow()

    private val _individualShiftDistributionMode = MutableStateFlow(
        com.example.util.LocalShiftStore.loadDistributionMode(sharedPrefs, com.example.util.WorkScheduleScope.INDIVIDUAL)
    )
    val individualShiftDistributionMode: StateFlow<com.example.util.ShiftDistributionMode> = _individualShiftDistributionMode.asStateFlow()

    private val _enterpriseShiftDistributionMode = MutableStateFlow(
        com.example.util.LocalShiftStore.loadDistributionMode(sharedPrefs, com.example.util.WorkScheduleScope.ENTERPRISE)
    )
    val enterpriseShiftDistributionMode: StateFlow<com.example.util.ShiftDistributionMode> = _enterpriseShiftDistributionMode.asStateFlow()

    private val _activeShiftSnapshots = MutableStateFlow<Map<String, com.example.util.ShiftAbsenceSnapshot>>(emptyMap())
    val activeShiftSnapshots: StateFlow<Map<String, com.example.util.ShiftAbsenceSnapshot>> = _activeShiftSnapshots.asStateFlow()

    fun isEnterpriseAccountActive(): Boolean {
        val acc = localAccountState.value
        val guestTier = _guestTrialState.value.selectedAccountTier
        return if (acc != null && acc.isAuthenticatedUser) {
            acc.accountTier.equals(com.example.sync.AccountTier.ENTERPRISE, ignoreCase = true)
        } else {
            guestTier.equals(com.example.sync.AccountTier.ENTERPRISE, ignoreCase = true)
        }
    }

    fun currentWorkSchedules(isEnterprise: Boolean = isEnterpriseAccountActive()): List<com.example.util.WeeklyWorkSchedule> {
        return if (isEnterprise) {
            _enterpriseWorkSchedules.value.filter { !it.isDeleted }
        } else {
            _individualWorkSchedules.value.filter { !it.isDeleted }
        }
    }

    fun currentWorkShifts(isEnterprise: Boolean = isEnterpriseAccountActive()): List<com.example.util.WorkShift> {
        return if (isEnterprise) {
            _enterpriseWorkShifts.value.filter { !it.isDeleted }
        } else {
            _individualWorkShifts.value.filter { !it.isDeleted }
        }
    }

    fun currentShiftDistributionMode(isEnterprise: Boolean = isEnterpriseAccountActive()): com.example.util.ShiftDistributionMode {
        return if (isEnterprise) _enterpriseShiftDistributionMode.value else _individualShiftDistributionMode.value
    }

    fun currentShiftSnapshots(workerKey: String? = activeUser.value): Map<String, com.example.util.ShiftAbsenceSnapshot> {
        return com.example.util.LocalShiftSnapshotStore.loadAll(sharedPrefs, workerKey)
    }

    fun reloadLocalWorkSchedules() {
        _companySettings.value = com.example.util.CompanySettingsStore.load(sharedPrefs)
        _individualWorkSchedules.value = com.example.util.LocalWorkScheduleStore.load(
            sharedPrefs,
            com.example.util.WorkScheduleScope.INDIVIDUAL
        )
        _enterpriseWorkSchedules.value = com.example.util.LocalWorkScheduleStore.load(
            sharedPrefs,
            com.example.util.WorkScheduleScope.ENTERPRISE
        )
        reloadLocalWorkShifts()
    }

    fun reloadLocalWorkShifts() {
        _individualWorkShifts.value = com.example.util.LocalShiftStore.loadShifts(
            sharedPrefs,
            com.example.util.WorkScheduleScope.INDIVIDUAL
        )
        _enterpriseWorkShifts.value = com.example.util.LocalShiftStore.loadShifts(
            sharedPrefs,
            com.example.util.WorkScheduleScope.ENTERPRISE
        )
        _individualShiftDistributionMode.value = com.example.util.LocalShiftStore.loadDistributionMode(
            sharedPrefs,
            com.example.util.WorkScheduleScope.INDIVIDUAL
        )
        _enterpriseShiftDistributionMode.value = com.example.util.LocalShiftStore.loadDistributionMode(
            sharedPrefs,
            com.example.util.WorkScheduleScope.ENTERPRISE
        )
        _activeShiftSnapshots.value = com.example.util.LocalShiftSnapshotStore.loadAll(sharedPrefs, activeUser.value)
    }

    fun saveWorkShift(
        scope: com.example.util.WorkScheduleScope,
        shift: com.example.util.WorkShift
    ): Boolean {
        val check = com.example.util.ShiftCalculator.validateShift(shift)
        return check.fold(
            onSuccess = { valid ->
                val allExisting = com.example.util.LocalShiftStore.loadShifts(sharedPrefs, scope, includeDeleted = true).toMutableList()
                val idx = allExisting.indexOfFirst { it.shiftUuid == valid.shiftUuid }
                if (idx >= 0) allExisting[idx] = valid else allExisting.add(valid)
                val visible = com.example.util.LocalShiftStore.saveShifts(sharedPrefs, scope, allExisting)
                if (scope == com.example.util.WorkScheduleScope.ENTERPRISE) {
                    _enterpriseWorkShifts.value = visible
                } else {
                    _individualWorkShifts.value = visible
                }
                _userNotice.tryEmit("✅ تم حفظ الوردية «${valid.name}» محلياً")
                true
            },
            onFailure = { err ->
                _userNotice.tryEmit("⚠️ ${err.message ?: "بيانات الوردية غير صحيحة"}")
                false
            }
        )
    }

    fun toggleWorkShiftActive(
        scope: com.example.util.WorkScheduleScope,
        shiftUuid: String,
        isActive: Boolean
    ) {
        val allExisting = com.example.util.LocalShiftStore.loadShifts(sharedPrefs, scope, includeDeleted = true).toMutableList()
        val idx = allExisting.indexOfFirst { it.shiftUuid == shiftUuid }
        if (idx < 0) return
        allExisting[idx] = allExisting[idx].copy(isActive = isActive, updatedAt = System.currentTimeMillis())
        val visible = com.example.util.LocalShiftStore.saveShifts(sharedPrefs, scope, allExisting)
        if (scope == com.example.util.WorkScheduleScope.ENTERPRISE) {
            _enterpriseWorkShifts.value = visible
        } else {
            _individualWorkShifts.value = visible
        }
        _userNotice.tryEmit(if (isActive) "✅ تم إعادة تفعيل الوردية" else "⏸️ تم تعطيل الوردية مؤقتاً (السجلات السابقة محفوظة)")
    }

    fun deleteWorkShift(
        scope: com.example.util.WorkScheduleScope,
        shiftUuid: String
    ) {
        val allExisting = com.example.util.LocalShiftStore.loadShifts(sharedPrefs, scope, includeDeleted = true).toMutableList()
        val idx = allExisting.indexOfFirst { it.shiftUuid == shiftUuid }
        if (idx < 0) return
        val workerKeys = (registeredUsers.value + listOfNotNull(activeUser.value, "default")).distinct()
        val isUsed = com.example.util.LocalShiftSnapshotStore.isShiftUsedAcrossWorkers(sharedPrefs, workerKeys, shiftUuid)
        if (isUsed) {
            // Soft delete preserves all historical absence & spending snapshots
            allExisting[idx] = allExisting[idx].copy(isActive = false, isDeleted = true, updatedAt = System.currentTimeMillis())
            _userNotice.tryEmit("🗂️ تم إيقاف وأرشفة الوردية دون حذف أي سجل تاريخي مرتبط بها")
        } else {
            allExisting.removeAt(idx)
            _userNotice.tryEmit("🗑️ تم حذف الوردية غير المستخدمة")
        }
        val visible = com.example.util.LocalShiftStore.saveShifts(sharedPrefs, scope, allExisting)
        if (scope == com.example.util.WorkScheduleScope.ENTERPRISE) {
            _enterpriseWorkShifts.value = visible
        } else {
            _individualWorkShifts.value = visible
        }
    }

    fun saveShiftDistributionMode(
        scope: com.example.util.WorkScheduleScope,
        mode: com.example.util.ShiftDistributionMode
    ) {
        com.example.util.LocalShiftStore.saveDistributionMode(sharedPrefs, scope, mode)
        if (scope == com.example.util.WorkScheduleScope.ENTERPRISE) {
            _enterpriseShiftDistributionMode.value = mode
        } else {
            _individualShiftDistributionMode.value = mode
        }
        _userNotice.tryEmit("✅ طريقة توزيع الورديات: ${mode.labelAr()}")
    }

    fun saveWorkSchedules(
        scope: com.example.util.WorkScheduleScope,
        schedules: List<com.example.util.WeeklyWorkSchedule>
    ): Boolean {
        val check = com.example.util.WorkScheduleResolver.validateScheduleList(schedules)
        return check.fold(
            onSuccess = { valid ->
                val saved = com.example.util.LocalWorkScheduleStore.save(sharedPrefs, scope, valid)
                when (scope) {
                    com.example.util.WorkScheduleScope.INDIVIDUAL -> _individualWorkSchedules.value = saved
                    com.example.util.WorkScheduleScope.ENTERPRISE -> {
                        _enterpriseWorkSchedules.value = saved
                        _companySettings.value = com.example.util.CompanySettingsStore.load(sharedPrefs)
                    }
                }
                _userNotice.tryEmit("✅ تم حفظ ساعات وأيام الدوام محلياً")
                true
            },
            onFailure = { err ->
                _userNotice.tryEmit("⚠️ ${err.message ?: "تعذر حفظ جدول الدوام"}")
                false
            }
        )
    }

    fun approveDailyReport(dayMs: Long = System.currentTimeMillis()): Boolean {
        val workerKey = activeUser.value?.trim().orEmpty().ifBlank { "default" }
        val newlyApproved = com.example.util.DailyReportApprovalStore.approveDayOnce(sharedPrefs, workerKey, dayMs)
        if (newlyApproved) {
            _userNotice.tryEmit("✅ تم اعتماد التقرير اليومي وترحيل مستحقات اليوم مرة واحدة فقط")
        } else {
            _userNotice.tryEmit("ℹ️ تم اعتماد هذا التقرير اليومي مسبقاً ولا يمكن ترحيله مرتين")
        }
        return newlyApproved
    }

    fun isTransactionLocked(tx: Transaction): Boolean {
        val closures = accountClosuresState.value.map { com.example.util.AccountClosure.fromEntity(it) }
        return !com.example.util.AccountClosureGuard.canMutateTransaction(tx, null, closures).isAllowed
    }

    fun performAccountClosure(cutoffDateMs: Long, note: String = "", onResult: ((Boolean, String) -> Unit)? = null) {
        viewModelScope.launch {
            val canWrite = enforceWriteAccess()
            val workerKey = activeUser.value?.trim().orEmpty().ifBlank { "default" }
            val cloudAcc = localAccountState.value
            val hasOwnerPermission = cloudAcc?.isAuthenticatedUser == true ||
                _guestTrialState.value.isGuestTrialActive ||
                cloudAcc == null
            val existingClosures = repository.getAllClosuresDirect().map { com.example.util.AccountClosure.fromEntity(it) }

            val guard = com.example.util.AccountClosureGuard.validateNewClosure(
                cutoffDateMs = cutoffDateMs,
                existingClosures = existingClosures,
                canWrite = canWrite,
                hasOwnerPermission = hasOwnerPermission,
                workerKey = workerKey
            )
            if (guard is com.example.util.ClosureGuardResult.Blocked) {
                _userNotice.tryEmit("🔒 ${guard.messageAr}")
                onResult?.invoke(false, guard.messageAr)
                return@launch
            }

            try {
                val db = AppDatabase.getDatabaseForUser(getApplication(), activeUser.value)
                val settingsNow = repository.getSalarySettingsDirect() ?: SalarySettings()
                if (SalaryCalculationEngine.startOfDayMs(cutoffDateMs) < SalaryCalculationEngine.startOfDayMs(settingsNow.startWorkDate)) {
                    val msg = "تاريخ الإقفال لا يمكن أن يسبق تاريخ بداية الفترة الحالية."
                    _userNotice.tryEmit("🔒 $msg")
                    onResult?.invoke(false, msg)
                    return@launch
                }
                val txList = repository.getAllTransactionsDirect()
                val histories = repository.getAllSalaryHistoriesDirect()
                val leaves = repository.getAllLeavesDirect()
                val schedules = currentWorkSchedules()
                val shiftSnaps = currentShiftSnapshots(activeUser.value)

                val plan = SalaryCalculationEngine.computeSettlementPlan(
                    settings = settingsNow,
                    txList = txList,
                    salaryHistories = histories,
                    leaves = leaves,
                    cutOffDateMs = cutoffDateMs,
                    weeklySchedules = schedules,
                    shiftSnapshots = shiftSnaps,
                    payRestDay = _appPreferences.value.payRestDay
                )
                val breakdown = SalaryCalculationEngine.calculateWorkerBalanceBreakdownAtCutoff(
                    settings = settingsNow,
                    txList = txList,
                    salaryHistories = histories,
                    leaves = leaves,
                    cutoffDateMs = cutoffDateMs,
                    nowMs = plan.effectiveCutoffMs,
                    weeklySchedules = schedules,
                    shiftSnapshots = shiftSnaps,
                    payRestDay = _appPreferences.value.payRestDay
                )
                val now = System.currentTimeMillis()
                val isCloudBound = SyncManager.isCloudIdentityConfirmedForClosures(cloudAcc)
                val closureScope = if (isCloudBound) {
                    cloudAcc!!.localUserId.trim()
                } else {
                    SyncManager.localGuestClosureScope(getApplication())
                }
                val closureUuid = com.example.util.AccountClosureGuard.deterministicClosureUuid(
                    accountScope = closureScope,
                    workerKey = workerKey,
                    periodStartMs = plan.priorStartMidnightMs,
                    periodEndMs = plan.effectiveCutoffMs
                )
                val activePeriodTxs = txList.filter {
                    !it.isDeleted &&
                        it.timestamp >= plan.priorStartMidnightMs &&
                        it.timestamp <= plan.effectiveCutoffMs &&
                        it.type != "SETTLEMENT" &&
                        it.type != "OPENING_BALANCE" &&
                        !(it.type == "ABSENCE" && !it.withSpending && !shiftSnaps.containsKey(it.clientUuid))
                }
                val spendingTotal = activePeriodTxs.filter { it.type == "SPENDING" }.sumOf { it.amount }
                val drawTotal = activePeriodTxs.filter { it.type == "DRAW" }.sumOf { it.amount }
                val depositTotal = activePeriodTxs.filter { it.type == "DEPOSIT" }.sumOf { it.amount }

                val trimmedNote = note.trim().ifBlank { "إقفال وتدوير حساب" }
                // Unified UUID: live close_worker_period sets SETTLEMENT.client_uuid = close_uuid
                val settlementTx = Transaction(
                    type = "SETTLEMENT",
                    amount = plan.settlementAmount,
                    timestamp = plan.effectiveCutoffMs,
                    voiceText = "🔒 $trimmedNote (فترة مقفلة)",
                    clientUuid = closureUuid,
                    updatedAt = now,
                    syncState = if (isCloudBound) "PENDING" else "SYNCED",
                    lockedClosureUuid = closureUuid
                )
                val closure = com.example.util.AccountClosure(
                    clientUuid = closureUuid,
                    workerKey = workerKey,
                    periodStartMs = plan.priorStartMidnightMs,
                    periodEndMs = plan.effectiveCutoffMs,
                    netBalanceCarriedForward = plan.settlementAmount,
                    earnedTotal = breakdown.totalEarned,
                    spendingTotal = spendingTotal,
                    drawTotal = drawTotal,
                    depositTotal = depositTotal,
                    absenceDeductionTotal = maxOf(0.0, breakdown.totalDeductions - spendingTotal - drawTotal),
                    settlementTxUuid = closureUuid,
                    note = trimmedNote,
                    closedByUserId = closureScope,
                    closedAtMs = now,
                    updatedAt = now,
                    syncState = if (isCloudBound) "PENDING" else com.example.util.AccountClosureGuard.SYNC_STATE_LOCAL_ONLY,
                    isLocked = true,
                    openingBalance = settingsNow.openingBalance,
                    currency = settingsNow.currency,
                    workMode = settingsNow.workMode
                )

                var baselineToEnqueue: Transaction? = null
                val rolledSettings = settingsNow.copy(
                    openingBalance = plan.settlementAmount,
                    startWorkDate = plan.nextPeriodStartMs,
                    stopWorkDate = null,
                    isWorkPaused = false,
                    priorAbsenceCount = 0,
                    priorSpendingsAmount = 0.0,
                    priorDrawsAmount = 0.0,
                    updatedAt = now,
                    syncState = if (isCloudBound) "SYNCED" else "LOCAL_ONLY"
                )

                val committed = db.withTransaction {
                    val insertedRowId = db.accountClosureDao().insertIfAbsent(closure.toEntity())
                    if (insertedRowId <= 0L) {
                        return@withTransaction false
                    }

                    // One-time pre-closure OPENING_BALANCE audit baseline (belongs to CLOSED period, never double-counted).
                    // Deterministic UUID prevents duplicates; enqueued BEFORE closure barrier (id < closure.id).
                    plan.openingBaselineTxToInsert?.let { baseline ->
                        val baselineUuid = com.example.util.AccountClosureGuard.deterministicOpeningBaselineUuid(
                            accountScope = closureScope,
                            workerKey = workerKey,
                            periodStartMidnightMs = plan.priorStartMidnightMs
                        )
                        if (txList.none { it.clientUuid == baselineUuid }) {
                            val baselineLocked = baseline.copy(
                                clientUuid = baselineUuid,
                                lockedClosureUuid = closureUuid
                            )
                            repository.insertTransaction(baselineLocked, allowInternalClosureSettlement = true)
                            baselineToEnqueue = baselineLocked
                        }
                    }

                    // Local optimistic SETTLEMENT uses the exact same UUID as close_uuid;
                    // Do NOT enqueue SETTLEMENT or rolled-over WORKER settings separately to process_sync_batch
                    // because live close_worker_period creates SETTLEMENT and rolls balance/start_work_date atomically.
                    repository.insertTransaction(settlementTx, allowInternalClosureSettlement = true)
                    repository.insertOrUpdateSalarySettings(rolledSettings)
                    true
                }

                if (!committed) {
                    val msg = com.example.util.AccountClosureGuard.DUPLICATE_CLOSURE_MESSAGE_AR
                    _userNotice.tryEmit("🔒 $msg")
                    onResult?.invoke(false, msg)
                    return@launch
                }

                if (isCloudBound) {
                    baselineToEnqueue?.let { baselineLocked ->
                        SyncManager.enqueueTransaction(getApplication(), activeUser.value, baselineLocked, countUsage = false)
                    }
                    SyncManager.enqueueAccountClosure(
                        context = getApplication(),
                        user = activeUser.value,
                        closure = closure,
                        isLocalOnly = false
                    )
                }

                val currLabel = settingsNow.currency.ifBlank { "ريال يمني" }
                val sdfDate = SimpleDateFormat("yyyy/MM/dd", Locale.US)
                val dateFormatted = sdfDate.format(Date(plan.effectiveCutoffMs))
                val msg = "🔒 تم تصفية وإقفال حساب الفترة حتى $dateFormatted وتدوير الصافي (${MoneyUtils.formatNumber2(plan.settlementAmount)} $currLabel) بنجاح"
                _userNotice.tryEmit(msg)
                speakOutText("تمت تصفية وإقفال حساب الفترة وتدوير الصافي المتبقي بنجاح")
                onResult?.invoke(true, msg)
            } catch (t: Throwable) {
                val msg = "تعذّر تنفيذ الإقفال والتدوير: ${t.message ?: "خطأ غير متوقع"}"
                _userNotice.tryEmit("❌ $msg")
                onResult?.invoke(false, msg)
            }
        }
    }

    fun saveCompanySettings(updated: com.example.util.CompanySettings) {
        val incomingSchedules = updated.workSchedules.filter { !it.isDeleted }
        val validatedSchedules = if (incomingSchedules.isNotEmpty()) {
            com.example.util.WorkScheduleResolver.validateScheduleList(incomingSchedules).getOrElse { err ->
                _userNotice.tryEmit("⚠️ ${err.message ?: "تعذر حفظ جدول الدوام"}")
                return
            }
        } else {
            emptyList()
        }
        val savedSchedules = com.example.util.LocalWorkScheduleStore.save(
            sharedPrefs,
            com.example.util.WorkScheduleScope.ENTERPRISE,
            validatedSchedules
        )
        _enterpriseWorkSchedules.value = savedSchedules

        val pending = updated.copy(
            workSchedulesJson = com.example.util.WorkScheduleResolver.toJsonArrayString(savedSchedules),
            updatedAt = System.currentTimeMillis(),
            syncState = "PENDING"
        )
        com.example.util.CompanySettingsStore.save(sharedPrefs, pending)
        val saved = com.example.util.CompanySettingsStore.load(sharedPrefs)
        _companySettings.value = saved
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Mirror into local Room table only — weekly schedules are NEVER sent to Supabase
                SyncManager.enqueueCompanySettings(getApplication(), saved)
            } catch (e: Exception) {
                Log.w("SalaryViewModel", "Failed to save/enqueue company settings sync: ${e.message}")
            }
        }
        _userNotice.tryEmit("✅ تم حفظ إعدادات الشركة وساعات الدوام")
    }

    fun updateConfigurableTrialPolicy(policy: com.example.util.ConfigurableTrialPolicy) {
        com.example.util.GuestTrialManager.savePolicy(sharedPrefs, policy)
        _trialPolicy.value = policy
    }

    fun selectOnboardingAccountType(accountTier: String) {
        val allowed = com.example.util.GuestTrialManager.selectAccountType(sharedPrefs, accountTier)
        _guestTrialState.value = com.example.util.GuestTrialManager.loadState(sharedPrefs)
        if (!allowed) {
            _userNotice.tryEmit("⚠️ لا يمكن تغيير نوع الحساب أثناء التجربة المجانية النشطة. يمكنك الترقية عند الاشتراك.")
        }
    }

    fun confirmOnboardingForAuth(accountTier: String) {
        val state = com.example.util.GuestTrialManager.confirmOnboardingForAuth(sharedPrefs, accountTier)
        _guestTrialState.value = state
    }

    fun startFreeGuestTrial(accountTier: String): Boolean {
        val installHash = com.example.util.GuestTrialManager.computeInstallIdHash(getApplication(), sharedPrefs)
        val res = com.example.util.GuestTrialManager.startGuestTrial(
            prefs = sharedPrefs,
            accountTier = accountTier,
            installIdHash = installHash,
            nowMs = System.currentTimeMillis()
        )
        return res.fold(
            onSuccess = { state ->
                _guestTrialState.value = state
                val label = if (state.selectedAccountTier == com.example.sync.AccountTier.ENTERPRISE) "المؤسسة" else "الفردي"
                _userNotice.tryEmit("✅ بدأت التجربة المجانية ($label) بدون تسجيل دخول")
                // Server-side anti-reinstall verification (non-blocking; revokes immediately if already consumed on server)
                viewModelScope.launch(Dispatchers.IO) {
                    val verifyRes = SyncManager.verifyGuestTrialWithServer(getApplication(), sharedPrefs, state.selectedAccountTier)
                    verifyRes.onSuccess { verified ->
                        withContext(Dispatchers.Main) {
                            _guestTrialState.value = verified
                            _trialPolicy.value = com.example.util.GuestTrialManager.loadPolicy(sharedPrefs)
                            if (verified.isExpired(System.currentTimeMillis(), _trialPolicy.value) &&
                                !verified.serverTrialRejectedReason.isNullOrBlank()
                            ) {
                                _userNotice.tryEmit("⚠️ ${verified.serverTrialRejectedReason}")
                                _requireSubscriptionPaywall.value = true
                            }
                        }
                    }
                }
                true
            },
            onFailure = { err ->
                _userNotice.tryEmit("⚠️ ${err.message ?: "تعذر بدء التجربة المجانية على هذا الجهاز."}")
                _requireSubscriptionPaywall.value = true
                false
            }
        )
    }

    /**
     * Ensures a fresh offline installation has a local default worker profile so the app
     * opens directly to Home with zero login/email/phone wall (Batch 2 Section 3).
     */
    fun ensureLocalDefaultWorker(defaultName: String = "العامل") {
        if (registeredUsers.value.isNotEmpty() || !activeUser.value.isNullOrBlank()) return
        val prefsNow = _appPreferences.value
        val s = settings.value ?: SalarySettings()
        registerNewUserAccount(
            name = defaultName,
            salary = s.monthlySalary.takeIf { it > 0.0 } ?: 150_000.0,
            startDate = s.startWorkDate.takeIf { it > 0L } ?: System.currentTimeMillis(),
            currency = s.currency.ifBlank { "ريال يمني" },
            standardSpending = s.standardSpendingAmount,
            dailyReminderEnabled = s.dailyReminderEnabled,
            dailyReminderHour = s.dailyReminderHour,
            dailyReminderMinute = s.dailyReminderMinute,
            openingBalance = 0.0,
            workMode = s.workMode.ifBlank { "MONTHLY" },
            initialPieces = emptyList()
        )
        if (!guestTrialState.value.hasConfirmedOnboarding) {
            _guestTrialState.value = com.example.util.GuestTrialManager.confirmOnboardingForAuth(
                sharedPrefs,
                com.example.sync.AccountTier.INDIVIDUAL
            )
        }
    }

    fun effectiveAccountTier(): String {
        val cloudAcc = localAccountState.value
        if (cloudAcc?.isAuthenticatedUser == true) {
            return cloudAcc.accountTier.ifBlank { com.example.sync.AccountTier.INDIVIDUAL }
        }
        return _guestTrialState.value.selectedAccountTier.ifBlank { com.example.sync.AccountTier.INDIVIDUAL }
    }

    fun isEnterpriseMode(): Boolean {
        return effectiveAccountTier().equals(com.example.sync.AccountTier.ENTERPRISE, ignoreCase = true)
    }

    fun effectiveMaxAllowedWorkers(): Int {
        val cloudAcc = localAccountState.value
        if (cloudAcc?.isAuthenticatedUser == true) {
            return SyncManager.getMaxAllowedWorkers(cloudAcc)
        }
        val state = _guestTrialState.value
        val policy = _trialPolicy.value
        return if (state.isGuestTrialActive) {
            policy.maxWorkersForTier(state.selectedAccountTier)
        } else {
            maxOf(SyncManager.getMaxAllowedWorkers(cloudAcc), policy.maxWorkersForTier(state.selectedAccountTier))
        }
    }

    fun isGuestTrialExpiredNow(): Boolean {
        val cloudAcc = localAccountState.value
        if (cloudAcc?.isAuthenticatedUser == true) return false
        return _guestTrialState.value.isExpired(System.currentTimeMillis(), _trialPolicy.value)
    }

    fun recordGuestOperationIfNeeded(operationUniqueKey: String? = null) {
        val cloudAcc = localAccountState.value
        if (cloudAcc?.isAuthenticatedUser == true) return
        if (_guestTrialState.value.isGuestTrialActive) {
            val updated = if (!operationUniqueKey.isNullOrBlank()) {
                com.example.util.GuestTrialManager.recordGuestOperationOnce(sharedPrefs, operationUniqueKey)
            } else {
                com.example.util.GuestTrialManager.recordGuestOperation(sharedPrefs)
            }
            _guestTrialState.value = updated
            if (updated.isExpired(System.currentTimeMillis(), _trialPolicy.value)) {
                _userNotice.tryEmit("⏳ تم الوصول إلى حد عمليات التجربة المجانية. جميع بياناتك محفوظة؛ يمكنك الاشتراك أو تسجيل الدخول للمتابعة.")
                _requireSubscriptionPaywall.value = true
            }
        }
    }

    fun migrateGuestTrialDataToAuthenticatedUser(authenticatedUserId: String) {
        val started = com.example.util.GuestTrialManager.beginGuestMigration(sharedPrefs, authenticatedUserId)
        _guestTrialState.value = com.example.util.GuestTrialManager.loadState(sharedPrefs)
        if (!started) return

        viewModelScope.launch(Dispatchers.IO) {
            try {
                // 1) Enqueue organization/company settings separately from employees
                val cs = com.example.util.CompanySettingsStore.load(sharedPrefs)
                if (cs.companyName.isNotBlank() || cs.phone.isNotBlank() || cs.address.isNotBlank() || cs.email.isNotBlank() || cs.notes.isNotBlank()) {
                    SyncManager.enqueueCompanySettings(getApplication(), cs)
                }

                // 2) Enqueue ALL workers and their child entities without double-counting guest operations
                val users = registeredUsers.value
                for (worker in users) {
                    val db = AppDatabase.getDatabaseForUser(getApplication(), worker)
                    val s = db.salaryDao().getSalarySettingsDirect()
                    if (s != null) {
                        SyncManager.enqueueWorkerSettings(getApplication(), worker, s)
                    }
                    db.transactionDao().getAllTransactionsDirect().forEach { tx ->
                        SyncManager.enqueueTransaction(getApplication(), worker, tx, countUsage = false)
                    }
                    db.salaryHistoryDao().getAllSalaryHistoriesDirect().forEach { sh ->
                        SyncManager.enqueueSalaryHistory(getApplication(), worker, sh)
                    }
                    db.spendingHistoryDao().getAllSpendingHistoriesDirect().forEach { sph ->
                        SyncManager.enqueueSpendingHistory(getApplication(), worker, sph)
                    }
                    db.leaveDao().getAllLeavesDirect().forEach { lv ->
                        SyncManager.enqueueLeave(getApplication(), worker, lv)
                    }
                    db.pieceTypeDao().getAllPieceTypesDirect().forEach { pt ->
                        SyncManager.enqueuePieceType(getApplication(), worker, pt)
                    }
                }

                // 3) Wait for actual server sync confirmation before disabling guest trial mode
                val syncRes = SyncManager.syncNow(getApplication())
                val pendingRemaining = SyncManager.getPendingSyncCountDirect(getApplication())

                if (syncRes is SyncRunResult.Success && pendingRemaining == 0) {
                    // Bind the install hash to the authenticated profile server-side
                    SyncManager.linkGuestTrialInstallToProfile(getApplication(), sharedPrefs)
                    com.example.util.GuestTrialManager.markMigratedToUser(sharedPrefs, authenticatedUserId)
                    withContext(Dispatchers.Main) {
                        _guestTrialState.value = com.example.util.GuestTrialManager.loadState(sharedPrefs)
                        _userNotice.tryEmit("✅ تم تأكيد مزامنة ونقل جميع بيانات التجربة إلى حسابك بنجاح بدون تكرار")
                    }
                } else {
                    val errReason = when (syncRes) {
                        is SyncRunResult.RetryLater -> syncRes.message
                        is SyncRunResult.DeferredConfigMissing -> syncRes.message
                        is SyncRunResult.Success -> "تبقى ($pendingRemaining) عملية قيد الانتظار للمزامنة"
                    }
                    com.example.util.GuestTrialManager.markGuestMigrationFailed(sharedPrefs, errReason)
                    withContext(Dispatchers.Main) {
                        _guestTrialState.value = com.example.util.GuestTrialManager.loadState(sharedPrefs)
                        _userNotice.tryEmit("⚠️ تعذر تأكيد نقل بيانات التجربة الآن. بياناتك محفوظة بأمان، ويمكنك إعادة المحاولة.")
                    }
                }
            } catch (e: Exception) {
                Log.e("SalaryViewModel", "Guest trial migration failed", e)
                com.example.util.GuestTrialManager.markGuestMigrationFailed(
                    sharedPrefs,
                    e.message ?: "تعذرت المزامنة مؤقتاً"
                )
                withContext(Dispatchers.Main) {
                    _guestTrialState.value = com.example.util.GuestTrialManager.loadState(sharedPrefs)
                    _userNotice.tryEmit("⚠️ حدث خطأ أثناء نقل بيانات التجربة. بياناتك محفوظة بأمان ويمكنك إعادة المحاولة.")
                }
            }
        }
    }

    fun verifyAppPin(enteredPin: String): Boolean {
        val storedHash = securityPrefs.getString("security_pin_hash", null)
        return SecurePrefsHelper.verifyPinWithLockout(getApplication(), enteredPin, storedHash)
    }

    fun isAppPinLockedOut(): Boolean = SecurePrefsHelper.isPinLockedOut(getApplication())

    fun remainingPinLockoutSeconds(): Int = SecurePrefsHelper.remainingPinLockoutSeconds(getApplication())

    fun updateAppSecurity(enabled: Boolean, pin: String, biometricEnabled: Boolean) {
        val trimmedPin = pin.trim()
        val existingHash = securityPrefs.getString("security_pin_hash", "").orEmpty()
        if (!enabled) {
            securityPrefs.edit()
                .putBoolean("security_enabled", false)
                .remove("security_pin")
                .remove("security_pin_hash")
                .putBoolean("biometric_enabled", false)
                .apply()
            _appSecurityState.value = AppSecurityState(
                isEnabled = false,
                hasPinSet = false,
                isBiometricEnabled = false
            )
            return
        }

        val targetHash = when {
            trimmedPin.length >= 4 -> SecurePrefsHelper.hashPin(trimmedPin)
            trimmedPin.isEmpty() && existingHash.isNotBlank() -> existingHash
            else -> ""
        }
        if (targetHash.isBlank()) {
            _userNotice.tryEmit("⚠️ يرجى إدخال رمز PIN مكون من 4 أرقام لتفعيل قفل التطبيق.")
            securityPrefs.edit()
                .putBoolean("security_enabled", false)
                .remove("security_pin")
                .putBoolean("biometric_enabled", false)
                .apply()
            _appSecurityState.value = AppSecurityState(
                isEnabled = false,
                hasPinSet = false,
                isBiometricEnabled = false
            )
            return
        }

        securityPrefs.edit()
            .putBoolean("security_enabled", true)
            .remove("security_pin")
            .putString("security_pin_hash", targetHash)
            .putBoolean("biometric_enabled", biometricEnabled)
            .apply()
        _appSecurityState.value = AppSecurityState(
            isEnabled = true,
            hasPinSet = true,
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
            userDb.pieceTypeDao(),
            userDb.spendingHistoryDao(),
            userDb.accountClosureDao()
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

    val spendingHistoriesState: StateFlow<List<SpendingHistory>> = currentRepoFlow
        .flatMapLatest { it.spendingHistories }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val leavesState: StateFlow<List<LeaveRecord>> = currentRepoFlow
        .flatMapLatest { it.allLeaves }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val pieceTypesState: StateFlow<List<PieceType>> = currentRepoFlow
        .flatMapLatest { it.allPieceTypes }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val accountClosuresState: StateFlow<List<AccountClosureEntity>> = currentRepoFlow
        .flatMapLatest { it.accountClosures }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _currentDayStartMs = MutableStateFlow(SalaryCalculationEngine.startOfDayMs(System.currentTimeMillis()))

    val metrics: StateFlow<SalaryMetrics>

    fun refreshCurrentDayIfChanged() {
        val todayStart = SalaryCalculationEngine.startOfDayMs(System.currentTimeMillis())
        if (_currentDayStartMs.value != todayStart) {
            _currentDayStartMs.value = todayStart
        }
    }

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

    private val _lastSyncStatus = MutableStateFlow<SyncUiStatus>(SyncUiStatus.Idle)
    val lastSyncStatus: StateFlow<SyncUiStatus> = _lastSyncStatus.asStateFlow()

    private val _requireSubscriptionPaywall = MutableStateFlow(false)
    val requireSubscriptionPaywall: StateFlow<Boolean> = _requireSubscriptionPaywall.asStateFlow()

    private val _cloudAuthBusy = MutableStateFlow(false)
    val cloudAuthBusy: StateFlow<Boolean> = _cloudAuthBusy.asStateFlow()

    private val _activeAuthMethod = MutableStateFlow<String?>(null)
    val activeAuthMethod: StateFlow<String?> = _activeAuthMethod.asStateFlow()

    private val _cloudAuthError = MutableStateFlow<String?>(null)
    val cloudAuthError: StateFlow<String?> = _cloudAuthError.asStateFlow()

    private val _offerGoogleBrowserFallback = MutableStateFlow(false)
    val offerGoogleBrowserFallback: StateFlow<Boolean> = _offerGoogleBrowserFallback.asStateFlow()

    private val _phoneOtpState = MutableStateFlow(PhoneOtpUiState())
    val phoneOtpState: StateFlow<PhoneOtpUiState> = _phoneOtpState.asStateFlow()
    private var phoneOtpCooldownJob: Job? = null

    private val _phoneLinkState = MutableStateFlow(PhoneLinkUiState())
    val phoneLinkState: StateFlow<PhoneLinkUiState> = _phoneLinkState.asStateFlow()
    private var phoneLinkCooldownJob: Job? = null

    private val _passwordResetState = MutableStateFlow(PasswordResetUiState())
    val passwordResetState: StateFlow<PasswordResetUiState> = _passwordResetState.asStateFlow()
    private var passwordResetCooldownJob: Job? = null

    private val _cloudAuthCompleted = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val cloudAuthCompleted: SharedFlow<Unit> = _cloudAuthCompleted.asSharedFlow()

    private val _isCloudRecoveryBusy = MutableStateFlow(false)
    val isCloudRecoveryBusy: StateFlow<Boolean> = _isCloudRecoveryBusy.asStateFlow()

    private val _isPlansRefreshing = MutableStateFlow(false)
    val isPlansRefreshing: StateFlow<Boolean> = _isPlansRefreshing.asStateFlow()
    @Volatile
    private var lastAutoPlansRefreshMs: Long = 0L

    private val _plansSyncError = MutableStateFlow<String?>(null)
    val plansSyncError: StateFlow<String?> = _plansSyncError.asStateFlow()

    private val _isBackupRestoreBusy = MutableStateFlow(false)
    val isBackupRestoreBusy: StateFlow<Boolean> = _isBackupRestoreBusy.asStateFlow()

    val cloudBackupStatus: StateFlow<CloudBackupStatus> = CloudBackupManager.observeStatus(application)

    private val _cloudLinkedWorkerName = MutableStateFlow(SyncManager.getCloudLinkedWorkerKey(application))
    val cloudLinkedWorkerName: StateFlow<String?> = _cloudLinkedWorkerName.asStateFlow()

    val isIndividualCloudSwitchLocked: StateFlow<Boolean> = combine(
        localAccountState,
        registeredUsers,
        _cloudLinkedWorkerName
    ) { acc, users, _ ->
        SyncManager.isIndividualCloudSwitchLocked(application, acc, users)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val canWriteOperations: StateFlow<Boolean> = localAccountState
        .map { acc -> SyncManager.canPerformWriteOperation(application, acc) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    val myInviteCode: StateFlow<String> = localAccountState
        .map { acc ->
            val uid = acc?.localUserId?.takeIf { it.isNotBlank() } ?: ""
            if (uid.isNotBlank()) InviteReferralHelper.codeForUser(uid) else ""
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    private val _subscriptionActivatedNotice = MutableStateFlow<SubscriptionActivatedNotice?>(null)
    val subscriptionActivatedNotice: StateFlow<SubscriptionActivatedNotice?> = _subscriptionActivatedNotice.asStateFlow()

    fun dismissSubscriptionActivatedNotice() {
        _subscriptionActivatedNotice.value = null
    }

    private val _adminPendingPaymentsCount = MutableStateFlow(0)
    val adminPendingPaymentsCount: StateFlow<Int> = _adminPendingPaymentsCount.asStateFlow()

    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var lastNetworkTriggerMs: Long = 0L

    private val _archivedWorkers = MutableStateFlow<Set<String>>(
        (sharedPrefs.getStringSet("archived_workers", emptySet()) ?: emptySet())
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toSet()
    )
    val archivedWorkers: StateFlow<Set<String>> = _archivedWorkers.asStateFlow()

    fun isWorkerArchived(workerName: String): Boolean {
        val trimmed = workerName.trim()
        return _archivedWorkers.value.any { it.equals(trimmed, ignoreCase = true) }
    }

    fun archiveWorker(workerName: String) {
        val trimmed = workerName.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val updated = _archivedWorkers.value.toMutableSet().apply { add(trimmed) }
            sharedPrefs.edit().putStringSet("archived_workers", updated).apply()
            _archivedWorkers.value = updated
            if (activeUser.value.equals(trimmed, ignoreCase = true)) {
                val nextActive = registeredUsers.value.firstOrNull { candidate ->
                    !candidate.equals(trimmed, ignoreCase = true) && !updated.any { it.equals(candidate, ignoreCase = true) }
                }
                if (nextActive != null) {
                    loginUser(nextActive)
                }
            }
            _userNotice.tryEmit("📦 تم أرشفة حساب العامل ($trimmed) مع الاحتفاظ بكامل بياناته")
        }
    }

    fun unarchiveWorker(workerName: String) {
        val trimmed = workerName.trim()
        if (trimmed.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            if (!enforceWriteAccess()) return@launch
            val acc = SyncManager.getAccountDirect(getApplication())
            val activeCount = registeredUsers.value.count { !isWorkerArchived(it) }
            if (!SyncManager.canCreateAdditionalWorker(getApplication(), acc, activeCount)) {
                withContext(Dispatchers.Main) {
                    _userNotice.tryEmit("⚠️ لا يمكن استعادة العامل؛ تم بلوغ الحد الأقصى للعمال في باقتك الحالية.")
                    _requireSubscriptionPaywall.value = true
                }
                return@launch
            }
            val updated = _archivedWorkers.value
                .filterNot { it.equals(trimmed, ignoreCase = true) }
                .toSet()
            sharedPrefs.edit().putStringSet("archived_workers", updated).apply()
            _archivedWorkers.value = updated
            withContext(Dispatchers.Main) {
                _userNotice.tryEmit("✅ تم استعادة حساب العامل ($trimmed) للعمل النشط")
            }
        }
    }

    private val _lastBackupFileInfo = MutableStateFlow<BackupFileSummary?>(null)
    val lastBackupFileInfo: StateFlow<BackupFileSummary?> = _lastBackupFileInfo.asStateFlow()

    private val _pendingBackupInspection = MutableStateFlow<InspectedBackup?>(null)
    val pendingBackupInspection: StateFlow<InspectedBackup?> = _pendingBackupInspection.asStateFlow()

    private val _backupOperationResult = MutableStateFlow<Pair<Boolean, String>?>(null)
    val backupOperationResult: StateFlow<Pair<Boolean, String>?> = _backupOperationResult.asStateFlow()

    private val _savedBackupFiles = MutableStateFlow<List<File>>(BackupManager.listSavedBackupFiles(application))
    val savedBackupFiles: StateFlow<List<File>> = _savedBackupFiles.asStateFlow()

    private val _adminSnapshot = MutableStateFlow<AdminDashboardSnapshot?>(null)
    val adminSnapshot: StateFlow<AdminDashboardSnapshot?> = _adminSnapshot.asStateFlow()

    private val _isAdminLoading = MutableStateFlow(false)
    val isAdminLoading: StateFlow<Boolean> = _isAdminLoading.asStateFlow()

    private val _adminError = MutableStateFlow<String?>(null)
    val adminError: StateFlow<String?> = _adminError.asStateFlow()

    private val _adminIsOfflineError = MutableStateFlow(false)
    val adminIsOfflineError: StateFlow<Boolean> = _adminIsOfflineError.asStateFlow()

    private var adminPaymentsLimit = 50
    private var adminActionsLimit = 50

    val hasActiveFinancialTransactions: StateFlow<Boolean> =
        combine(transactions, salaryHistoriesState) { txList, historiesList ->
            SalaryCalculationEngine.hasFinancialTransactionsAffectingCurrency(txList, historiesList)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun openSubscriptionPaywall() {
        _requireSubscriptionPaywall.value = true
    }

    fun dismissSubscriptionPaywall() {
        _requireSubscriptionPaywall.value = false
    }

    fun clearCloudAuthError() {
        _cloudAuthError.value = null
        _offerGoogleBrowserFallback.value = false
        if (!_cloudAuthBusy.value) {
            _activeAuthMethod.value = null
        }
    }

    fun selectPhoneCountry(country: PhoneCountryOption) {
        _phoneOtpState.update { it.copy(selectedCountry = country) }
        if (!country.isEnabled || country.dialCode != PhoneCountryAndCarrierHelper.YEMEN_DIAL_CODE) {
            _cloudAuthError.value = AppErrorFormatter.withCode(
                PhoneCountryAndCarrierHelper.UNSUPPORTED_COUNTRY_MESSAGE,
                "PHONE-COUNTRY-DISABLED"
            )
        } else {
            _cloudAuthError.value = null
        }
    }

    fun updatePhoneLocalDigits(raw: String) {
        val sanitized = PhoneCountryAndCarrierHelper.sanitizeYemeniLocalInput(raw)
        _phoneOtpState.update { it.copy(localDigits = sanitized) }
        _cloudAuthError.value = null
    }

    fun resetPhoneOtpFlow(keepPhoneDigits: Boolean = true) {
        phoneOtpCooldownJob?.cancel()
        _cloudAuthError.value = null
        _phoneOtpState.update { curr ->
            PhoneOtpUiState(
                step = PhoneOtpStep.ENTER_PHONE,
                selectedCountry = curr.selectedCountry,
                localDigits = if (keepPhoneDigits) curr.localDigits else "",
                verifiedPhoneE164 = "",
                verifiedSession = null,
                resendCooldownSeconds = 0
            )
        }
    }

    private fun startOtpResendCooldown(seconds: Int = 60) {
        phoneOtpCooldownJob?.cancel()
        phoneOtpCooldownJob = viewModelScope.launch {
            for (rem in seconds downTo 0) {
                _phoneOtpState.update { it.copy(resendCooldownSeconds = rem) }
                if (rem > 0) delay(1000L)
            }
        }
    }

    fun sendPhoneSignupOtp() {
        if (_cloudAuthBusy.value) return
        val current = _phoneOtpState.value
        if (current.resendCooldownSeconds > 0) {
            _cloudAuthError.value = "يرجى الانتظار ${current.resendCooldownSeconds} ثانية قبل إعادة إرسال الرمز."
            return
        }
        val validationMsg = PhoneCountryAndCarrierHelper.validateCountryAndYemenPhone(
            current.selectedCountry,
            current.localDigits
        )
        if (validationMsg != null) {
            _cloudAuthError.value = validationMsg
            return
        }
        val phoneE164 = PhoneCountryAndCarrierHelper.toE164YemenPhone(current.localDigits)
        viewModelScope.launch(Dispatchers.IO) {
            _activeAuthMethod.value = "PHONE_OTP"
            _cloudAuthBusy.value = true
            _cloudAuthError.value = null
            _offerGoogleBrowserFallback.value = false
            try {
                when (val res = SyncManager.sendPhoneSignupOtp(getApplication(), phoneE164)) {
                    is SyncManager.PhoneOtpSendResult.Sent -> {
                        withContext(Dispatchers.Main) {
                            _phoneOtpState.update {
                                it.copy(
                                    step = PhoneOtpStep.VERIFY_OTP,
                                    verifiedPhoneE164 = res.phoneE164
                                )
                            }
                            startOtpResendCooldown(60)
                            _userNotice.tryEmit("📩 تم إرسال رمز التحقق إلى ${res.phoneE164}")
                        }
                    }
                    is SyncManager.PhoneOtpSendResult.Error -> {
                        _cloudAuthError.value = res.message
                        withContext(Dispatchers.Main) {
                            res.retryAfterSeconds?.let { wait -> startOtpResendCooldown(wait) }
                            _userNotice.tryEmit("❌ ${res.message}")
                        }
                    }
                }
            } finally {
                _cloudAuthBusy.value = false
                _activeAuthMethod.value = null
            }
        }
    }

    fun verifyPhoneSignupOtp(otpCode: String) {
        if (_cloudAuthBusy.value) return
        val current = _phoneOtpState.value
        val cleanOtp = PhoneCountryAndCarrierHelper.normalizeAsciiDigits(otpCode)
        if (cleanOtp.length < 4) {
            _cloudAuthError.value = AppErrorFormatter.withCode(
                "يرجى إدخال رمز التحقق المكون من 6 أرقام",
                "AUTH-OTP-LEN"
            )
            return
        }
        val phoneE164 = current.verifiedPhoneE164.ifBlank {
            PhoneCountryAndCarrierHelper.toE164YemenPhone(current.localDigits)
        }
        viewModelScope.launch(Dispatchers.IO) {
            _activeAuthMethod.value = "PHONE_OTP"
            _cloudAuthBusy.value = true
            _cloudAuthError.value = null
            try {
                when (val res = SyncManager.verifyPhoneSignupOtp(getApplication(), phoneE164, cleanOtp)) {
                    is SyncManager.PhoneOtpVerifyResult.Verified -> {
                        withContext(Dispatchers.Main) {
                            phoneOtpCooldownJob?.cancel()
                            _phoneOtpState.update {
                                it.copy(
                                    step = PhoneOtpStep.CREATE_PASSWORD,
                                    verifiedPhoneE164 = res.phoneE164,
                                    verifiedSession = res.session,
                                    resendCooldownSeconds = 0
                                )
                            }
                            _userNotice.tryEmit("✅ تم التحقق من رقم الهاتف؛ قم بإنشاء كلمة المرور الآن")
                        }
                    }
                    is SyncManager.PhoneOtpVerifyResult.Error -> {
                        _cloudAuthError.value = res.message
                        withContext(Dispatchers.Main) {
                            _userNotice.tryEmit("❌ ${res.message}")
                        }
                    }
                }
            } finally {
                _cloudAuthBusy.value = false
                _activeAuthMethod.value = null
            }
        }
    }

    fun completePhoneOtpSignup(
        displayName: String,
        password: String,
        confirmPassword: String,
        referredByCode: String = "",
        onSuccess: () -> Unit = {}
    ) {
        if (_cloudAuthBusy.value) return
        val current = _phoneOtpState.value
        val session = current.verifiedSession
        if (session == null) {
            _cloudAuthError.value = AppErrorFormatter.withCode(
                "يرجى إتمام التحقق من رمز SMS أولاً",
                "AUTH-OTP-SESSION-MISSING"
            )
            return
        }
        if (displayName.trim().isBlank()) {
            _cloudAuthError.value = AppErrorFormatter.withCode(
                "يرجى إدخال الاسم الكامل",
                "AUTH-VAL-NAME"
            )
            return
        }
        if (password.length < 6) {
            _cloudAuthError.value = AppErrorFormatter.withCode(
                "كلمة المرور يجب أن تكون 6 أحرف على الأقل",
                "AUTH-VAL-PASSWORD"
            )
            return
        }
        if (password != confirmPassword) {
            _cloudAuthError.value = AppErrorFormatter.withCode(
                "كلمة المرور وتأكيد كلمة المرور غير متطابقتين",
                "AUTH-VAL-PASSWORD-MATCH"
            )
            return
        }
        val phoneE164 = current.verifiedPhoneE164.ifBlank {
            PhoneCountryAndCarrierHelper.toE164YemenPhone(current.localDigits)
        }
        viewModelScope.launch(Dispatchers.IO) {
            _activeAuthMethod.value = "PHONE_OTP"
            _cloudAuthBusy.value = true
            _cloudAuthError.value = null
            try {
                when (
                    val res = SyncManager.completePhoneOtpSignup(
                        context = getApplication(),
                        verifiedSession = session,
                        phoneE164 = phoneE164,
                        displayName = displayName.trim(),
                        password = password,
                        referredByCode = referredByCode
                    )
                ) {
                    is AuthActionResult.Success -> {
                        ensureRecoveredActiveWorkerRoomSettings()
                        val baseMsg = "✅ تم إنشاء الحساب برقم الهاتف وتفعيله بنجاح"
                        val msg = res.cloudSyncWarning?.takeIf { it.isNotBlank() }?.let { "$baseMsg\n⚠️ $it" } ?: baseMsg
                        withContext(Dispatchers.Main) {
                            reloadRegisteredUsersFromPrefs()
                            if (res.account.canWrite) {
                                _requireSubscriptionPaywall.value = false
                            }
                            resetPhoneOtpFlow(keepPhoneDigits = false)
                            _userNotice.tryEmit(msg)
                            _cloudAuthCompleted.tryEmit(Unit)
                            onSuccess()
                        }
                    }
                    is AuthActionResult.Error -> {
                        _cloudAuthError.value = res.message
                        withContext(Dispatchers.Main) {
                            _userNotice.tryEmit("❌ ${res.message}")
                        }
                    }
                }
            } finally {
                _cloudAuthBusy.value = false
                _activeAuthMethod.value = null
            }
        }
    }

    fun startPhoneLinkFlow(initialPhone: String = "") {
        phoneLinkCooldownJob?.cancel()
        SyncManager.clearPendingPhoneLinkState()
        _cloudAuthError.value = null
        val sanitized = PhoneCountryAndCarrierHelper.sanitizeYemeniLocalInput(initialPhone)
        _phoneLinkState.value = PhoneLinkUiState(
            step = PhoneLinkStep.ENTER_PHONE,
            localDigits = sanitized,
            pendingPhoneE164 = "",
            resendCooldownSeconds = 0
        )
    }

    fun updatePhoneLinkDigits(raw: String) {
        val sanitized = PhoneCountryAndCarrierHelper.sanitizeYemeniLocalInput(raw)
        _phoneLinkState.update { it.copy(localDigits = sanitized) }
        _cloudAuthError.value = null
    }

    fun resetPhoneLinkFlow() {
        phoneLinkCooldownJob?.cancel()
        SyncManager.clearPendingPhoneLinkState()
        _cloudAuthError.value = null
        _phoneLinkState.value = PhoneLinkUiState(step = PhoneLinkStep.IDLE)
    }

    private fun startPhoneLinkCooldown(seconds: Int = 60) {
        phoneLinkCooldownJob?.cancel()
        phoneLinkCooldownJob = viewModelScope.launch {
            for (rem in seconds downTo 0) {
                _phoneLinkState.update { it.copy(resendCooldownSeconds = rem) }
                if (rem > 0) delay(1000L)
            }
        }
    }

    fun sendPhoneLinkOtp() {
        if (_cloudAuthBusy.value) return
        val current = _phoneLinkState.value
        if (current.resendCooldownSeconds > 0) {
            _cloudAuthError.value = "يرجى الانتظار ${current.resendCooldownSeconds} ثانية قبل إعادة إرسال الرمز."
            return
        }
        val validationMsg = PhoneCountryAndCarrierHelper.validateCountryAndYemenPhone(
            PhoneCountryAndCarrierHelper.DEFAULT_COUNTRY,
            current.localDigits
        )
        if (validationMsg != null) {
            _cloudAuthError.value = validationMsg
            return
        }
        val phoneE164 = PhoneCountryAndCarrierHelper.toE164YemenPhone(current.localDigits)
        val accNow = localAccountState.value
        val curNorm = PhoneCountryAndCarrierHelper.normalizeAsciiDigits(accNow?.phone.orEmpty())
        val newNorm = PhoneCountryAndCarrierHelper.normalizeAsciiDigits(phoneE164)
        if (accNow?.phoneVerified == true && curNorm.isNotBlank() && curNorm == newNorm) {
            _cloudAuthError.value = AppErrorFormatter.withCode(
                "هذا الرقم موثق ومرتبط بحسابك حالياً بالفعل. أدخل رقماً يمنياً جديداً لتغييره.",
                "AUTH-PHONE-SAME-AS-CURRENT"
            )
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _activeAuthMethod.value = "PHONE_LINK"
            _cloudAuthBusy.value = true
            _cloudAuthError.value = null
            try {
                when (val res = SyncManager.startAuthenticatedPhoneLinkOtp(getApplication(), phoneE164)) {
                    is SyncManager.PhoneOtpSendResult.Sent -> {
                        withContext(Dispatchers.Main) {
                            _phoneLinkState.update {
                                it.copy(
                                    step = PhoneLinkStep.VERIFY_OTP,
                                    pendingPhoneE164 = res.phoneE164
                                )
                            }
                            startPhoneLinkCooldown(60)
                            _userNotice.tryEmit("📩 تم إرسال رمز التحقق SMS لربط رقم الهاتف ${res.phoneE164}")
                        }
                    }
                    is SyncManager.PhoneOtpSendResult.Error -> {
                        _cloudAuthError.value = res.message
                        withContext(Dispatchers.Main) {
                            res.retryAfterSeconds?.let { wait -> startPhoneLinkCooldown(wait) }
                            _userNotice.tryEmit("❌ ${res.message}")
                        }
                    }
                }
            } finally {
                _cloudAuthBusy.value = false
                _activeAuthMethod.value = null
            }
        }
    }

    fun confirmPhoneLinkOtp(otpCode: String, onSuccess: () -> Unit = {}) {
        if (_cloudAuthBusy.value) return
        val current = _phoneLinkState.value
        val cleanOtp = PhoneCountryAndCarrierHelper.normalizeAsciiDigits(otpCode)
        if (cleanOtp.length < 4) {
            _cloudAuthError.value = AppErrorFormatter.withCode(
                "يرجى إدخال رمز التحقق المكون من 6 أرقام",
                "AUTH-LINK-OTP-LEN"
            )
            return
        }
        val phoneE164 = current.pendingPhoneE164.ifBlank {
            PhoneCountryAndCarrierHelper.toE164YemenPhone(current.localDigits)
        }
        viewModelScope.launch(Dispatchers.IO) {
            _activeAuthMethod.value = "PHONE_LINK"
            _cloudAuthBusy.value = true
            _cloudAuthError.value = null
            try {
                when (val res = SyncManager.verifyAndCompletePhoneLinkOtp(getApplication(), phoneE164, cleanOtp)) {
                    is AuthActionResult.Success -> {
                        val baseMsg = "✅ تم توثيق وربط رقم الهاتف بحسابك بنجاح"
                        val msg = res.cloudSyncWarning?.takeIf { it.isNotBlank() }?.let { "$baseMsg\n⚠️ $it" } ?: baseMsg
                        withContext(Dispatchers.Main) {
                            resetPhoneLinkFlow()
                            _userNotice.tryEmit(msg)
                            onSuccess()
                        }
                    }
                    is AuthActionResult.Error -> {
                        _cloudAuthError.value = res.message
                        withContext(Dispatchers.Main) {
                            _userNotice.tryEmit("❌ ${res.message}")
                        }
                    }
                }
            } finally {
                _cloudAuthBusy.value = false
                _activeAuthMethod.value = null
            }
        }
    }

    fun resetPasswordRecoveryState(isPhoneMode: Boolean, prefillEmail: String = "", prefillPhone: String = "") {
        passwordResetCooldownJob?.cancel()
        _cloudAuthError.value = null
        _passwordResetState.value = PasswordResetUiState(
            step = if (isPhoneMode) PasswordResetStep.PHONE_ENTER else PasswordResetStep.EMAIL_INPUT,
            email = prefillEmail.trim(),
            localDigits = PhoneCountryAndCarrierHelper.sanitizeYemeniLocalInput(prefillPhone),
            pendingPhoneE164 = "",
            verifiedSession = null,
            resendCooldownSeconds = 0
        )
    }

    fun closePasswordRecovery() {
        passwordResetCooldownJob?.cancel()
        _cloudAuthError.value = null
        _passwordResetState.value = PasswordResetUiState(step = PasswordResetStep.IDLE)
    }

    fun updatePasswordResetEmail(email: String) {
        _passwordResetState.update { it.copy(email = email) }
        _cloudAuthError.value = null
    }

    fun updatePasswordResetPhoneDigits(raw: String) {
        val sanitized = PhoneCountryAndCarrierHelper.sanitizeYemeniLocalInput(raw)
        _passwordResetState.update { it.copy(localDigits = sanitized) }
        _cloudAuthError.value = null
    }

    private fun startPasswordResetCooldown(seconds: Int = 60) {
        passwordResetCooldownJob?.cancel()
        passwordResetCooldownJob = viewModelScope.launch {
            for (rem in seconds downTo 0) {
                _passwordResetState.update { it.copy(resendCooldownSeconds = rem) }
                if (rem > 0) delay(1000L)
            }
        }
    }

    fun sendEmailPasswordReset() {
        if (_cloudAuthBusy.value) return
        val email = _passwordResetState.value.email.trim()
        viewModelScope.launch(Dispatchers.IO) {
            _activeAuthMethod.value = "PASSWORD_RESET"
            _cloudAuthBusy.value = true
            _cloudAuthError.value = null
            try {
                when (val res = SyncManager.sendEmailPasswordReset(getApplication(), email)) {
                    is SyncManager.PasswordResetSendResult.Sent -> {
                        withContext(Dispatchers.Main) {
                            _passwordResetState.update {
                                it.copy(step = PasswordResetStep.EMAIL_SENT, email = res.target)
                            }
                            _userNotice.tryEmit("📧 تم إرسال رابط استعادة كلمة المرور إلى ${res.target}")
                        }
                    }
                    is SyncManager.PasswordResetSendResult.Error -> {
                        _cloudAuthError.value = res.message
                        withContext(Dispatchers.Main) {
                            _userNotice.tryEmit("❌ ${res.message}")
                        }
                    }
                }
            } finally {
                _cloudAuthBusy.value = false
                _activeAuthMethod.value = null
            }
        }
    }

    fun sendPhonePasswordResetOtp() {
        if (_cloudAuthBusy.value) return
        val current = _passwordResetState.value
        if (current.resendCooldownSeconds > 0) {
            _cloudAuthError.value = "يرجى الانتظار ${current.resendCooldownSeconds} ثانية قبل إعادة إرسال الرمز."
            return
        }
        val validationMsg = PhoneCountryAndCarrierHelper.validateCountryAndYemenPhone(
            PhoneCountryAndCarrierHelper.DEFAULT_COUNTRY,
            current.localDigits
        )
        if (validationMsg != null) {
            _cloudAuthError.value = validationMsg
            return
        }
        val phoneE164 = PhoneCountryAndCarrierHelper.toE164YemenPhone(current.localDigits)
        viewModelScope.launch(Dispatchers.IO) {
            _activeAuthMethod.value = "PASSWORD_RESET"
            _cloudAuthBusy.value = true
            _cloudAuthError.value = null
            try {
                when (val res = SyncManager.sendPhonePasswordResetOtp(getApplication(), phoneE164)) {
                    is SyncManager.PhoneOtpSendResult.Sent -> {
                        withContext(Dispatchers.Main) {
                            _passwordResetState.update {
                                it.copy(
                                    step = PasswordResetStep.PHONE_VERIFY_OTP,
                                    pendingPhoneE164 = res.phoneE164
                                )
                            }
                            startPasswordResetCooldown(60)
                            _userNotice.tryEmit("📩 تم إرسال رمز استعادة كلمة المرور إلى ${res.phoneE164}")
                        }
                    }
                    is SyncManager.PhoneOtpSendResult.Error -> {
                        _cloudAuthError.value = res.message
                        withContext(Dispatchers.Main) {
                            res.retryAfterSeconds?.let { wait -> startPasswordResetCooldown(wait) }
                            _userNotice.tryEmit("❌ ${res.message}")
                        }
                    }
                }
            } finally {
                _cloudAuthBusy.value = false
                _activeAuthMethod.value = null
            }
        }
    }

    fun verifyPhonePasswordResetOtp(otpCode: String) {
        if (_cloudAuthBusy.value) return
        val current = _passwordResetState.value
        val cleanOtp = PhoneCountryAndCarrierHelper.normalizeAsciiDigits(otpCode)
        if (cleanOtp.length < 4) {
            _cloudAuthError.value = AppErrorFormatter.withCode(
                "يرجى إدخال رمز التحقق المكون من 6 أرقام",
                "AUTH-RESET-OTP-LEN"
            )
            return
        }
        val phoneE164 = current.pendingPhoneE164.ifBlank {
            PhoneCountryAndCarrierHelper.toE164YemenPhone(current.localDigits)
        }
        viewModelScope.launch(Dispatchers.IO) {
            _activeAuthMethod.value = "PASSWORD_RESET"
            _cloudAuthBusy.value = true
            _cloudAuthError.value = null
            try {
                when (val res = SyncManager.verifyPhoneSignupOtp(getApplication(), phoneE164, cleanOtp)) {
                    is SyncManager.PhoneOtpVerifyResult.Verified -> {
                        withContext(Dispatchers.Main) {
                            passwordResetCooldownJob?.cancel()
                            _passwordResetState.update {
                                it.copy(
                                    step = PasswordResetStep.PHONE_NEW_PASSWORD,
                                    pendingPhoneE164 = res.phoneE164,
                                    verifiedSession = res.session,
                                    resendCooldownSeconds = 0
                                )
                            }
                            _userNotice.tryEmit("✅ تم التحقق من الرمز، أدخل كلمة المرور الجديدة الآن")
                        }
                    }
                    is SyncManager.PhoneOtpVerifyResult.Error -> {
                        _cloudAuthError.value = res.message
                        withContext(Dispatchers.Main) {
                            _userNotice.tryEmit("❌ ${res.message}")
                        }
                    }
                }
            } finally {
                _cloudAuthBusy.value = false
                _activeAuthMethod.value = null
            }
        }
    }

    fun completePhonePasswordReset(
        newPassword: String,
        confirmPassword: String,
        onSuccess: () -> Unit = {}
    ) {
        if (_cloudAuthBusy.value) return
        val current = _passwordResetState.value
        val session = current.verifiedSession
        if (session == null) {
            _cloudAuthError.value = AppErrorFormatter.withCode(
                "يرجى التحقق من رمز SMS أولاً",
                "AUTH-RESET-NO-SESSION"
            )
            return
        }
        if (newPassword.length < 6) {
            _cloudAuthError.value = AppErrorFormatter.withCode(
                "كلمة المرور الجديدة يجب أن تكون 6 أحرف على الأقل",
                "AUTH-VAL-PASSWORD"
            )
            return
        }
        if (newPassword != confirmPassword) {
            _cloudAuthError.value = AppErrorFormatter.withCode(
                "كلمة المرور وتأكيدها غير متطابقتين",
                "AUTH-VAL-PASSWORD-MATCH"
            )
            return
        }
        val phoneE164 = current.pendingPhoneE164.ifBlank {
            PhoneCountryAndCarrierHelper.toE164YemenPhone(current.localDigits)
        }
        viewModelScope.launch(Dispatchers.IO) {
            _activeAuthMethod.value = "PASSWORD_RESET"
            _cloudAuthBusy.value = true
            _cloudAuthError.value = null
            try {
                when (val res = SyncManager.completePhonePasswordReset(getApplication(), session, phoneE164, newPassword)) {
                    is AuthActionResult.Success -> {
                        ensureRecoveredActiveWorkerRoomSettings()
                        val baseMsg = "✅ تم تعيين كلمة المرور الجديدة وتسجيل الدخول بنجاح"
                        val msg = res.cloudSyncWarning?.takeIf { it.isNotBlank() }?.let { "$baseMsg\n⚠️ $it" } ?: baseMsg
                        withContext(Dispatchers.Main) {
                            reloadRegisteredUsersFromPrefs()
                            if (res.account.canWrite) {
                                _requireSubscriptionPaywall.value = false
                            }
                            closePasswordRecovery()
                            _userNotice.tryEmit(msg)
                            _cloudAuthCompleted.tryEmit(Unit)
                            onSuccess()
                        }
                    }
                    is AuthActionResult.Error -> {
                        _cloudAuthError.value = res.message
                        withContext(Dispatchers.Main) {
                            _userNotice.tryEmit("❌ ${res.message}")
                        }
                    }
                }
            } finally {
                _cloudAuthBusy.value = false
                _activeAuthMethod.value = null
            }
        }
    }

    fun refreshSubscriptionStatus(isManual: Boolean = false) {
        if (_isPlansRefreshing.value) return
        val nowMs = System.currentTimeMillis()
        if (!isManual && lastAutoPlansRefreshMs > 0L && (nowMs - lastAutoPlansRefreshMs) < 30_000L) {
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _isPlansRefreshing.value = true
            if (!isManual) {
                lastAutoPlansRefreshMs = nowMs
            }
            if (isManual) {
                _plansSyncError.value = null
            }
            try {
                when (val outcome = SyncManager.refreshStatusFromServerWithOutcome(getApplication())) {
                    is PlansRefreshOutcome.Success -> {
                        _plansSyncError.value = null
                        if (isManual) {
                            val notice = if (outcome.plansCount > 0) {
                                "✅ تم تحديث الباقات بنجاح (${outcome.plansCount} باقة)"
                            } else {
                                "⚠️ تم الاتصال بالخادم، لكن لا توجد باقات مفعلة حالياً."
                            }
                            _userNotice.tryEmit(notice)
                        }
                    }
                    is PlansRefreshOutcome.Error -> {
                        _plansSyncError.value = outcome.message
                        if (isManual) {
                            _userNotice.tryEmit("⚠️ ${outcome.message}")
                        }
                    }
                }
            } finally {
                _isPlansRefreshing.value = false
            }
        }
    }

    private suspend fun enforceWriteAccess(): Boolean {
        val cloudAcc = localAccountState.value
        val guestState = _guestTrialState.value
        if (cloudAcc?.isAuthenticatedUser != true && guestState.isGuestTrialActive) {
            if (guestState.isExpired(System.currentTimeMillis(), _trialPolicy.value)) {
                _userNotice.tryEmit(
                    AppErrorFormatter.withCode(
                        "⏳ انتهت الفترة أو الحد المسموح للتجربة المجانية. يرجى تسجيل الدخول أو الاشتراك للمتابعة.",
                        "GUEST-TRIAL-EXPIRED"
                    )
                )
                _requireSubscriptionPaywall.value = true
                return false
            }
            return true
        }
        val acc = SyncManager.ensureInitializedOffline(getApplication())
        val allowed = SyncManager.canPerformWriteOperation(getApplication(), acc)
        if (!allowed) {
            val status = SyncManager.evaluateEffectiveLocalAccess(getApplication(), acc)
            val (msg, code) = when (status) {
                AccountStatus.SUSPENDED -> "⛔ تم إيقاف حسابك مؤقتاً من قِبل الإدارة" to "ACCESS-SUSPENDED"
                AccountStatus.BLOCKED -> "🚫 هذا الحساب محظور من التعديل" to "ACCESS-BLOCKED"
                AccountStatus.PENDING_PAYMENT -> "⏳ اشتراكك بانتظار تأكيد الدفع من الخادم" to "ACCESS-PENDING"
                else -> SyncManager.TRIAL_EXPIRED_MESSAGE to "ACCESS-EXPIRED"
            }
            _userNotice.tryEmit(AppErrorFormatter.withCode(msg, code))
            _requireSubscriptionPaywall.value = true
        }
        return allowed
    }

    fun registerCloudAccount(
        name: String,
        emailOrPhone: String,
        password: String,
        referredByCode: String = "",
        onSuccess: () -> Unit = {}
    ) {
        if (_cloudAuthBusy.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _activeAuthMethod.value = "EMAIL"
            _cloudAuthBusy.value = true
            _cloudAuthError.value = null
            _offerGoogleBrowserFallback.value = false
            try {
                when (
                    val res = SyncManager.registerCloudCredentials(
                        context = getApplication(),
                        displayName = name,
                        emailOrPhone = emailOrPhone,
                        password = password,
                        referredByCode = referredByCode
                    )
                ) {
                    is AuthActionResult.Success -> {
                        val baseMsg = "✅ تم ربط الحساب المركزي بنجاح"
                        val msg = res.cloudSyncWarning?.takeIf { it.isNotBlank() }?.let { "$baseMsg\n⚠️ $it" } ?: baseMsg
                        withContext(Dispatchers.Main) {
                            reloadRegisteredUsersFromPrefs()
                            if (res.account.canWrite) {
                                _requireSubscriptionPaywall.value = false
                            }
                            _userNotice.tryEmit(msg)
                            _cloudAuthCompleted.tryEmit(Unit)
                            onSuccess()
                        }
                    }
                    is AuthActionResult.Error -> {
                        _cloudAuthError.value = res.message
                        withContext(Dispatchers.Main) {
                            _userNotice.tryEmit("❌ ${res.message}")
                        }
                    }
                }
            } finally {
                _cloudAuthBusy.value = false
                _activeAuthMethod.value = null
            }
        }
    }

    fun reportCloudAuthError(message: String, code: String = "AUTH-UI-ERR") {
        val formatted = AppErrorFormatter.withCode(message, code)
        _cloudAuthError.value = formatted
        _userNotice.tryEmit("❌ $formatted")
    }

    private suspend fun ensureRecoveredActiveWorkerRoomSettings() {
        val resolvedActive = sharedPrefs.getString("active_user", null)?.trim()
        if (resolvedActive.isNullOrBlank()) return
        try {
            SalaryRepository.withSystemWriteAccess {
                val repo = getRepoForUser(resolvedActive)
                repo.seedDefaultCurrenciesIfEmpty()
                val existingSettings = repo.getSalarySettingsDirect()
                if (existingSettings == null) {
                    repo.insertOrUpdateSalarySettings(SalarySettings(id = 1, employeeName = resolvedActive))
                } else if (existingSettings.employeeName.isBlank()) {
                    repo.insertOrUpdateSalarySettings(existingSettings.copy(employeeName = resolvedActive))
                }
            }
        } catch (e: Exception) {
            Log.e("SalaryViewModel", "Error ensuring Room settings after sign-in for $resolvedActive", e)
        }
    }

    fun launchGoogleBrowserSignIn(onLaunchBrowser: () -> Unit) {
        _cloudAuthError.value = null
        _offerGoogleBrowserFallback.value = false
        _activeAuthMethod.value = "GOOGLE"
        onLaunchBrowser()
    }

    fun signInWithGoogleNative(
        hostContext: android.content.Context
    ) {
        if (_cloudAuthBusy.value) return
        viewModelScope.launch {
            _activeAuthMethod.value = "GOOGLE"
            _cloudAuthBusy.value = true
            _cloudAuthError.value = null
            _offerGoogleBrowserFallback.value = false
            var handedOffToBrowser = false
            try {
                when (val tokenRes = GoogleSignInHelper.signIn(hostContext)) {
                    is GoogleIdTokenResult.Success -> {
                        _isCloudRecoveryBusy.value = true
                        val authRes = withContext(Dispatchers.IO) {
                            SyncManager.completeGoogleIdTokenSignIn(
                                context = getApplication(),
                                idToken = tokenRes.idToken,
                                rawNonce = tokenRes.rawNonce
                            ).also {
                                if (it is AuthActionResult.Success) {
                                    ensureRecoveredActiveWorkerRoomSettings()
                                }
                            }
                        }
                        when (authRes) {
                            is AuthActionResult.Success -> {
                                val baseMsg = if (authRes.recoveredWorkersCount > 0) {
                                    "✅ تم تسجيل الدخول عبر Google واسترجاع ${authRes.recoveredWorkersCount} حسابات و${authRes.recoveredOperationsCount} عملية"
                                } else {
                                    "✅ تم تسجيل الدخول عبر Google وربط الحساب بنجاح"
                                }
                                val msg = authRes.cloudSyncWarning?.takeIf { it.isNotBlank() }?.let { "$baseMsg\n⚠️ $it" } ?: baseMsg
                                reloadRegisteredUsersFromPrefs()
                                if (authRes.account.canWrite) {
                                    _requireSubscriptionPaywall.value = false
                                }
                                _userNotice.tryEmit(msg)
                                _cloudAuthCompleted.tryEmit(Unit)
                            }
                            is AuthActionResult.Error -> {
                                _cloudAuthError.value = authRes.message
                                _offerGoogleBrowserFallback.value = true
                                _userNotice.tryEmit("❌ ${authRes.message}")
                            }
                        }
                    }
                    is GoogleIdTokenResult.Error -> {
                        _cloudAuthError.value = tokenRes.message
                        _offerGoogleBrowserFallback.value =
                            tokenRes.suggestBrowserFallback || tokenRes.isTechnicalFailure
                        val prefix = if (tokenRes.isCancelled) "⚠️ " else "❌ "
                        _userNotice.tryEmit("$prefix${tokenRes.message}")
                    }
                }
            } finally {
                _isCloudRecoveryBusy.value = false
                _cloudAuthBusy.value = false
                if (!handedOffToBrowser) {
                    _activeAuthMethod.value = null
                }
            }
        }
    }

    fun completeGoogleSignIn(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            _activeAuthMethod.value = "GOOGLE"
            _cloudAuthBusy.value = true
            _isCloudRecoveryBusy.value = true
            _cloudAuthError.value = null
            _offerGoogleBrowserFallback.value = false
            try {
                when (val res = SyncManager.completeGoogleSignIn(getApplication(), uri)) {
                    is AuthActionResult.Success -> {
                        ensureRecoveredActiveWorkerRoomSettings()
                        val baseMsg = if (res.recoveredWorkersCount > 0) {
                            "✅ تم تسجيل الدخول عبر Google واسترجاع ${res.recoveredWorkersCount} حسابات و${res.recoveredOperationsCount} عملية"
                        } else {
                            "✅ تم تسجيل الدخول عبر Google وربط الحساب بنجاح"
                        }
                        val msg = res.cloudSyncWarning?.takeIf { it.isNotBlank() }?.let { "$baseMsg\n⚠️ $it" } ?: baseMsg
                        withContext(Dispatchers.Main) {
                            reloadRegisteredUsersFromPrefs()
                            if (res.account.canWrite) {
                                _requireSubscriptionPaywall.value = false
                            }
                            _userNotice.tryEmit(msg)
                            _cloudAuthCompleted.tryEmit(Unit)
                        }
                    }
                    is AuthActionResult.Error -> {
                        _cloudAuthError.value = res.message
                        _offerGoogleBrowserFallback.value = true
                        withContext(Dispatchers.Main) {
                            _userNotice.tryEmit("❌ ${res.message}")
                        }
                    }
                }
            } finally {
                _isCloudRecoveryBusy.value = false
                _cloudAuthBusy.value = false
                _activeAuthMethod.value = null
            }
        }
    }

    fun signInCloudAccount(emailOrPhone: String, password: String, onSuccess: () -> Unit = {}) {
        if (_cloudAuthBusy.value) return
        val methodTag = if (emailOrPhone.contains("@")) "EMAIL" else "PHONE"
        viewModelScope.launch(Dispatchers.IO) {
            _activeAuthMethod.value = methodTag
            _cloudAuthBusy.value = true
            _isCloudRecoveryBusy.value = true
            _cloudAuthError.value = null
            _offerGoogleBrowserFallback.value = false
            try {
                when (val res = SyncManager.signInCloudCredentials(getApplication(), emailOrPhone, password)) {
                    is AuthActionResult.Success -> {
                        ensureRecoveredActiveWorkerRoomSettings()
                        val baseMsg = if (res.recoveredWorkersCount > 0) {
                            "✅ تم استرجاع ${res.recoveredWorkersCount} حسابات و${res.recoveredOperationsCount} عملية"
                        } else {
                            "✅ تم تسجيل الدخول ومزامنة حالة الحساب"
                        }
                        val msg = res.cloudSyncWarning?.takeIf { it.isNotBlank() }?.let { "$baseMsg\n⚠️ $it" } ?: baseMsg
                        withContext(Dispatchers.Main) {
                            reloadRegisteredUsersFromPrefs()
                            if (res.account.canWrite) {
                                _requireSubscriptionPaywall.value = false
                            }
                            _userNotice.tryEmit(msg)
                            _cloudAuthCompleted.tryEmit(Unit)
                            onSuccess()
                        }
                    }
                    is AuthActionResult.Error -> {
                        _cloudAuthError.value = res.message
                        withContext(Dispatchers.Main) {
                            _userNotice.tryEmit("❌ ${res.message}")
                        }
                    }
                }
            } finally {
                _isCloudRecoveryBusy.value = false
                _cloudAuthBusy.value = false
                _activeAuthMethod.value = null
            }
        }
    }

    fun recoverAccountsFromCloud(onComplete: (Boolean, String) -> Unit = { _, _ -> }) {
        if (_isCloudRecoveryBusy.value) {
            _userNotice.tryEmit("⏳ جاري استعادة الحسابات بالفعل، يرجى الانتظار...")
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            _isCloudRecoveryBusy.value = true
            _cloudAuthError.value = null
            try {
                when (val outcome = SyncManager.recoverCloudDataNow(getApplication())) {
                    is CloudRecoveryOutcome.Success -> {
                        val s = outcome.summary
                        val msg = "✅ تم استرجاع ${s.workersCount} حسابات و${s.operationsCount} عملية"
                        withContext(Dispatchers.Main) {
                            reloadRegisteredUsersFromPrefs()
                            _userNotice.tryEmit(msg)
                            onComplete(true, msg)
                        }
                    }
                    is CloudRecoveryOutcome.Error -> {
                        _cloudAuthError.value = outcome.message
                        withContext(Dispatchers.Main) {
                            _userNotice.tryEmit("❌ ${outcome.message}")
                            onComplete(false, outcome.message)
                        }
                    }
                }
            } finally {
                _isCloudRecoveryBusy.value = false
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
            SyncManager.clearCloudLinkedPrimaryWorker(getApplication())
            _cloudLinkedWorkerName.value = null
            _adminSnapshot.value = null
            _adminPendingPaymentsCount.value = 0
            _adminError.value = null
            _adminIsOfflineError.value = false
            _lastSyncStatus.value = SyncUiStatus.Idle
            _cloudAuthError.value = null
            _offerGoogleBrowserFallback.value = false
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
                updateAdminPendingNotifications(result.data)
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
                    _adminPendingPaymentsCount.value = 0
                }
            }
        }
    }

    private fun updateAdminPendingNotifications(snapshot: AdminDashboardSnapshot) {
        val pending = snapshot.payments.filter {
            it.status.equals(PaymentStatus.PENDING, ignoreCase = true) ||
                it.status.equals(PaymentStatus.PENDING_REVIEW, ignoreCase = true)
        }
        _adminPendingPaymentsCount.value = pending.size
        val knownIds = sharedPrefs.getStringSet("last_notified_admin_payment_ids", emptySet()).orEmpty()
        val newPending = pending.filter { it.id.isNotBlank() && !knownIds.contains(it.id) }
        val allKnownUpdated = (knownIds + pending.mapNotNull { it.id.takeIf(String::isNotBlank) }).toSet()
        if (allKnownUpdated != knownIds) {
            sharedPrefs.edit().putStringSet("last_notified_admin_payment_ids", allKnownUpdated).apply()
        }
        if (newPending.isNotEmpty()) {
            val latest = newPending.first()
            val applicant = InviteReferralHelper.cleanDisplayName(latest.userName)
                .ifBlank { latest.userPhone.ifBlank { latest.userEmail }.ifBlank { "مشترك" } }
            val planLabel = latest.planName.ifBlank { "باقة اشتراك" }
            _userNotice.tryEmit("🔔 طلب اشتراك جديد من $applicant (${pending.size} بانتظار المراجعة)")
            AppNotificationHelper.notifyAdminNewSubscriptionRequest(
                context = getApplication(),
                pendingCount = pending.size,
                latestApplicant = applicant,
                planLabel = planLabel
            )
        }
    }

    fun loadAdminDashboard(
        paymentsLimit: Int = adminPaymentsLimit,
        actionsLimit: Int = adminActionsLimit
    ) {
        adminPaymentsLimit = paymentsLimit.coerceAtLeast(25)
        adminActionsLimit = actionsLimit.coerceAtLeast(25)
        viewModelScope.launch(Dispatchers.IO) {
            _isAdminLoading.value = true
            _adminError.value = null
            _adminIsOfflineError.value = false
            try {
                val res = SyncManager.adminLoadDashboardSnapshot(
                    context = getApplication(),
                    paymentsLimit = adminPaymentsLimit,
                    paymentsOffset = 0,
                    actionsLimit = adminActionsLimit,
                    actionsOffset = 0
                )
                handleAdminActionResult(res)
            } finally {
                _isAdminLoading.value = false
            }
        }
    }

    fun loadMoreAdminPayments() {
        val current = _adminSnapshot.value ?: return
        if (_isAdminLoading.value) return
        val nextLimit = (current.payments.size + 50).coerceAtLeast(adminPaymentsLimit + 50)
        loadAdminDashboard(paymentsLimit = nextLimit, actionsLimit = adminActionsLimit)
    }

    fun loadMoreAdminActions() {
        val current = _adminSnapshot.value ?: return
        if (_isAdminLoading.value) return
        val nextLimit = (current.adminActions.size + 50).coerceAtLeast(adminActionsLimit + 50)
        loadAdminDashboard(paymentsLimit = adminPaymentsLimit, actionsLimit = nextLimit)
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
        currencyName: String = "",
        currencySymbol: String = "",
        onSuccess: () -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            _isAdminLoading.value = true
            try {
                val res = SyncManager.adminManagePlan(
                    getApplication(), id, code, name, description, billingPeriod, price, currency, durationDays, discountPercent, isActive, currencyName, currencySymbol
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

    fun adminManagePlanExtended(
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
        currencyName: String = "",
        currencySymbol: String = "",
        accountTier: String = AccountTier.INDIVIDUAL,
        maxWorkers: Int = 1,
        operationsLimit: Int? = null,
        features: String = "",
        onSuccess: () -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            _isAdminLoading.value = true
            try {
                val res = SyncManager.adminManagePlanExtended(
                    getApplication(),
                    id,
                    code,
                    name,
                    description,
                    billingPeriod,
                    price,
                    currency,
                    durationDays,
                    discountPercent,
                    isActive,
                    currencyName,
                    currencySymbol,
                    accountTier,
                    maxWorkers,
                    operationsLimit,
                    features
                )
                handleAdminActionResult(res, "✅ تم حفظ الباقة بنجاح", onSuccess)
            } finally {
                _isAdminLoading.value = false
            }
        }
    }

    fun adminSetWorkerSuspended(
        workerAccountId: String,
        suspend: Boolean,
        reason: String,
        onSuccess: () -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            _isAdminLoading.value = true
            try {
                val res = SyncManager.adminSetWorkerSuspended(
                    getApplication(),
                    workerAccountId,
                    suspend,
                    reason
                )
                val msg = if (suspend) "⛔ تم إيقاف حساب العامل مؤقتاً" else "✅ تم إعادة تفعيل حساب العامل"
                handleAdminActionResult(res, msg, onSuccess)
            } finally {
                _isAdminLoading.value = false
            }
        }
    }

    fun adminUpdateUserTier(
        userId: String,
        accountTier: String,
        maxWorkers: Int,
        reason: String,
        onSuccess: () -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            _isAdminLoading.value = true
            try {
                val res = SyncManager.adminUpdateUserTier(
                    getApplication(),
                    userId,
                    accountTier,
                    maxWorkers,
                    reason
                )
                handleAdminActionResult(res, "✅ تم تحديث نوع الحساب وحد العمال بنجاح", onSuccess)
            } finally {
                _isAdminLoading.value = false
            }
        }
    }

    fun adminGrantReferralReward(
        request: GrantReferralRewardRequest,
        onSuccess: () -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            _isAdminLoading.value = true
            try {
                val res = SyncManager.adminGrantReferralReward(getApplication(), request)
                val msg = if (request.queueSms) {
                    "✅ تم منح المكافأة وتسجيل طلب إرسال SMS في قائمة الانتظار"
                } else {
                    "✅ تم منح المكافأة وتطبيقها على حساب المستفيد بنجاح"
                }
                handleAdminActionResult(res, msg, onSuccess)
            } finally {
                _isAdminLoading.value = false
            }
        }
    }

    fun adminRetryRewardSms(
        smsRequestId: String,
        reason: String = "إعادة محاولة إرسال رسالة المكافأة",
        onSuccess: () -> Unit = {}
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            _isAdminLoading.value = true
            try {
                val res = SyncManager.adminRetryRewardSms(getApplication(), smsRequestId, reason)
                handleAdminActionResult(res, "🔄 تم تحديث حالة رسالة المكافأة إلى إعادة المحاولة", onSuccess)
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

    internal fun reloadRegisteredUsersFromPrefs() {
        val deduped = linkedMapOf<String, String>()
        (sharedPrefs.getStringSet("registered_users", emptySet()) ?: emptySet())
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .sorted()
            .forEach { deduped.putIfAbsent(it.lowercase(Locale.US), it) }
        val savedActive = sharedPrefs.getString("active_user", null)?.trim()?.takeIf { it.isNotBlank() }
        if (savedActive != null && !deduped.containsKey(savedActive.lowercase(Locale.US))) {
            deduped[savedActive.lowercase(Locale.US)] = savedActive
        }
        val sortedUsers = deduped.values.toList().sorted()
        registeredUsers.value = sortedUsers
        alwaysOpenDefaultAccount.value = sharedPrefs.getBoolean("always_open_default_account", false)
        defaultAccountName.value = sharedPrefs.getString("default_account_name", null)
        val target = savedActive?.let { act -> sortedUsers.firstOrNull { it.equals(act, ignoreCase = true) } }
            ?: sortedUsers.firstOrNull()
        activeUser.value = target
        currentRepoFlow.value = getRepoForUser(target)
        _cloudLinkedWorkerName.value = SyncManager.getCloudLinkedWorkerKey(getApplication())
        reloadLocalWorkSchedules()
    }

    private fun rebindOpenRepositoryPreservingUser(preferredActiveUser: String?) {
        val deduped = linkedMapOf<String, String>()
        (sharedPrefs.getStringSet("registered_users", emptySet()) ?: emptySet())
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .sorted()
            .forEach { deduped.putIfAbsent(it.lowercase(Locale.US), it) }
        val sortedUsers = deduped.values.toList().sorted()
        registeredUsers.value = sortedUsers
        val resolvedPreferred = preferredActiveUser?.trim()?.takeIf { it.isNotBlank() }?.let { pref ->
            sortedUsers.firstOrNull { it.equals(pref, ignoreCase = true) }
        }
        activeUser.value = resolvedPreferred
        currentRepoFlow.value = getRepoForUser(resolvedPreferred)
    }

    fun refreshSavedBackupFiles() {
        _savedBackupFiles.value = BackupManager.listSavedBackupFiles(getApplication())
    }

    fun clearBackupOperationResult() {
        _backupOperationResult.value = null
    }

    fun notifyBackupMessage(success: Boolean, message: String) {
        _backupOperationResult.value = success to message
    }

    fun exportFullBackupToPhone(
        encryptionPassword: String? = null,
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        if (_isBackupRestoreBusy.value) {
            val msg = AppErrorFormatter.withCode("⏳ توجد عملية نسخ احتياطي أو استعادة قيد التنفيذ بالفعل.", "BACKUP-BUSY")
            _backupOperationResult.value = false to msg
            onComplete(false, msg)
            return
        }
        val previousActiveUser = activeUser.value
        _isBackupRestoreBusy.value = true
        viewModelScope.launch(Dispatchers.IO) {
            var callbackSuccess = false
            var callbackMessage = ""
            try {
                when (val outcome = BackupManager.saveFullBackupToDevice(getApplication(), encryptionPassword)) {
                    is ExportOutcome.Success -> {
                        _lastBackupFileInfo.value = outcome.summary
                        callbackSuccess = true
                        callbackMessage = outcome.message
                    }
                    is ExportOutcome.Error -> {
                        callbackSuccess = false
                        callbackMessage = AppErrorFormatter.withCode(outcome.reason, "BACKUP-EXPORT-ERR")
                    }
                }
            } catch (t: Throwable) {
                Log.e("SalaryViewModel", "exportFullBackupToPhone failed", t)
                callbackSuccess = false
                callbackMessage = AppErrorFormatter.withCode(
                    "❌ فشل إنشاء النسخة الاحتياطية: ${t.localizedMessage ?: "خطأ غير متوقع"}",
                    AppErrorFormatter.exceptionCode("BACKUP-EXPORT", t)
                )
            } finally {
                withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                    rebindOpenRepositoryPreservingUser(previousActiveUser)
                    refreshSavedBackupFiles()
                    _isBackupRestoreBusy.value = false
                    if (callbackMessage.isNotBlank()) {
                        _backupOperationResult.value = callbackSuccess to callbackMessage
                        _userNotice.tryEmit(callbackMessage)
                        onComplete(callbackSuccess, callbackMessage)
                    }
                }
            }
        }
    }

    fun exportFullBackupToUri(
        uri: Uri,
        encryptionPassword: String? = null,
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        if (_isBackupRestoreBusy.value) {
            val msg = AppErrorFormatter.withCode("⏳ توجد عملية نسخ احتياطي أو استعادة قيد التنفيذ بالفعل.", "BACKUP-BUSY")
            _backupOperationResult.value = false to msg
            onComplete(false, msg)
            return
        }
        val previousActiveUser = activeUser.value
        _isBackupRestoreBusy.value = true
        viewModelScope.launch(Dispatchers.IO) {
            var callbackSuccess = false
            var callbackMessage = ""
            try {
                when (val outcome = BackupManager.exportFullBackupToUri(getApplication(), uri, encryptionPassword = encryptionPassword)) {
                    is ExportOutcome.Success -> {
                        _lastBackupFileInfo.value = outcome.summary
                        callbackSuccess = true
                        callbackMessage = outcome.message
                    }
                    is ExportOutcome.Error -> {
                        callbackSuccess = false
                        callbackMessage = AppErrorFormatter.withCode(outcome.reason, "BACKUP-URI-ERR")
                    }
                }
            } catch (t: Throwable) {
                Log.e("SalaryViewModel", "exportFullBackupToUri failed", t)
                callbackSuccess = false
                callbackMessage = AppErrorFormatter.withCode(
                    "❌ تعذر تصدير النسخة الاحتياطية: ${t.localizedMessage ?: "خطأ غير متوقع"}",
                    AppErrorFormatter.exceptionCode("BACKUP-URI", t)
                )
            } finally {
                withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                    rebindOpenRepositoryPreservingUser(previousActiveUser)
                    refreshSavedBackupFiles()
                    _isBackupRestoreBusy.value = false
                    if (callbackMessage.isNotBlank()) {
                        _backupOperationResult.value = callbackSuccess to callbackMessage
                        _userNotice.tryEmit(callbackMessage)
                        onComplete(callbackSuccess, callbackMessage)
                    }
                }
            }
        }
    }

    fun prepareFullBackupForShare(onReady: (File, BackupFileSummary) -> Unit, onFailure: (String) -> Unit = {}) {
        if (_isBackupRestoreBusy.value) {
            val msg = AppErrorFormatter.withCode("⏳ توجد عملية نسخ احتياطي أو استعادة قيد التنفيذ بالفعل.", "BACKUP-BUSY")
            _backupOperationResult.value = false to msg
            onFailure(msg)
            return
        }
        val previousActiveUser = activeUser.value
        _isBackupRestoreBusy.value = true
        viewModelScope.launch(Dispatchers.IO) {
            var readyPair: Pair<File, BackupFileSummary>? = null
            var successMsg: String? = null
            var errMsg: String? = null
            try {
                when (val outcome = BackupManager.prepareShareBackupFile(getApplication())) {
                    is ExportOutcome.Success -> {
                        _lastBackupFileInfo.value = outcome.summary
                        val file = outcome.file
                        if (file != null) {
                            readyPair = file to outcome.summary
                            successMsg = outcome.message
                        } else {
                            errMsg = AppErrorFormatter.withCode("❌ تعذر العثور على الملف المؤقت للمشاركة.", "BACKUP-SHARE-MISSING")
                        }
                    }
                    is ExportOutcome.Error -> {
                        errMsg = AppErrorFormatter.withCode(outcome.reason, "BACKUP-SHARE-ERR")
                    }
                }
            } catch (t: Throwable) {
                Log.e("SalaryViewModel", "prepareFullBackupForShare failed", t)
                errMsg = AppErrorFormatter.withCode(
                    "❌ تعذر تجهيز النسخة الاحتياطية للمشاركة: ${t.localizedMessage ?: "خطأ غير متوقع"}",
                    AppErrorFormatter.exceptionCode("BACKUP-SHARE", t)
                )
            } finally {
                withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                    rebindOpenRepositoryPreservingUser(previousActiveUser)
                    _isBackupRestoreBusy.value = false
                    val ready = readyPair
                    if (ready != null) {
                        successMsg?.let { _userNotice.tryEmit(it) }
                        onReady(ready.first, ready.second)
                    } else {
                        val err = errMsg ?: AppErrorFormatter.withCode("❌ تعذر تجهيز ملف المشاركة.", "BACKUP-SHARE-FAIL")
                        _backupOperationResult.value = false to err
                        _userNotice.tryEmit(err)
                        onFailure(err)
                    }
                }
            }
        }
    }

    fun inspectBackupFromUri(uri: Uri, password: String? = null) {
        if (_isBackupRestoreBusy.value) {
            _backupOperationResult.value = false to AppErrorFormatter.withCode("⏳ توجد عملية استعادة أخرى قيد التنفيذ بالفعل.", "RESTORE-BUSY")
            return
        }
        _isBackupRestoreBusy.value = true
        viewModelScope.launch(Dispatchers.IO) {
            var inspectedResult: InspectedBackup? = null
            var errResult: String? = null
            try {
                val (inspected, errMsg) = BackupManager.inspectBackupFromUri(getApplication(), uri, password = password)
                inspectedResult = inspected
                if (inspected == null) {
                    errResult = AppErrorFormatter.withCode(errMsg ?: "❌ تعذر قراءة ملف النسخة الاحتياطية المختار.", "RESTORE-INSPECT-URI")
                }
            } catch (t: Throwable) {
                Log.e("SalaryViewModel", "inspectBackupFromUri failed", t)
                errResult = AppErrorFormatter.withCode(
                    "❌ فشل فحص ملف النسخة الاحتياطية: ${t.localizedMessage ?: "ملف غير صالح"}",
                    AppErrorFormatter.exceptionCode("RESTORE-INSPECT-URI", t)
                )
            } finally {
                withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                    _isBackupRestoreBusy.value = false
                    if (inspectedResult != null) {
                        _pendingBackupInspection.value = inspectedResult
                    } else if (errResult != null) {
                        _backupOperationResult.value = false to errResult!!
                        _userNotice.tryEmit(errResult!!)
                    }
                }
            }
        }
    }

    fun inspectBackupFromFile(file: File, password: String? = null) {
        if (_isBackupRestoreBusy.value) {
            _backupOperationResult.value = false to AppErrorFormatter.withCode("⏳ توجد عملية استعادة أخرى قيد التنفيذ بالفعل.", "RESTORE-BUSY")
            return
        }
        _isBackupRestoreBusy.value = true
        viewModelScope.launch(Dispatchers.IO) {
            var inspectedResult: InspectedBackup? = null
            var errResult: String? = null
            try {
                val (inspected, errMsg) = BackupManager.inspectBackupFromFile(getApplication(), file, password = password)
                inspectedResult = inspected
                if (inspected == null) {
                    errResult = AppErrorFormatter.withCode(errMsg ?: "❌ تعذر قراءة ملف النسخة الاحتياطية.", "RESTORE-INSPECT-FILE")
                }
            } catch (t: Throwable) {
                Log.e("SalaryViewModel", "inspectBackupFromFile failed", t)
                errResult = AppErrorFormatter.withCode(
                    "❌ فشل فحص ملف النسخة الاحتياطية: ${t.localizedMessage ?: "ملف غير صالح"}",
                    AppErrorFormatter.exceptionCode("RESTORE-INSPECT-FILE", t)
                )
            } finally {
                withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                    _isBackupRestoreBusy.value = false
                    if (inspectedResult != null) {
                        _pendingBackupInspection.value = inspectedResult
                    } else if (errResult != null) {
                        _backupOperationResult.value = false to errResult!!
                        _userNotice.tryEmit(errResult!!)
                    }
                }
            }
        }
    }

    fun cancelPendingBackupRestore() {
        val pending = _pendingBackupInspection.value
        _pendingBackupInspection.value = null
        BackupManager.cleanupInspectedBackup(pending)
    }

    fun confirmPendingBackupRestore(
        selectedWorkers: Set<String>? = null,
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val inspected = _pendingBackupInspection.value ?: return
        if (_isBackupRestoreBusy.value) {
            val msg = AppErrorFormatter.withCode("⏳ توجد عملية استعادة أخرى قيد التنفيذ بالفعل.", "RESTORE-BUSY")
            _backupOperationResult.value = false to msg
            onComplete(false, msg)
            return
        }
        val previousActiveUser = activeUser.value
        _pendingBackupInspection.value = null
        _isBackupRestoreBusy.value = true
        viewModelScope.launch(Dispatchers.IO) {
            var success = false
            var message = ""
            try {
                if (!enforceWriteAccess()) {
                    BackupManager.cleanupInspectedBackup(inspected)
                    success = false
                    message = AppErrorFormatter.withCode(SyncManager.TRIAL_EXPIRED_MESSAGE, "ACCESS-EXPIRED")
                } else {
                when (
                    val outcome = BackupManager.executeRestore(
                        context = getApplication(),
                        inspected = inspected,
                        selectedWorkers = selectedWorkers,
                        fallbackActiveUser = previousActiveUser
                    )
                ) {
                    is RestoreOutcome.Success -> {
                        success = true
                        message = outcome.message
                    }
                    is RestoreOutcome.Error -> {
                        success = false
                        message = AppErrorFormatter.withCode(outcome.reason, "RESTORE-EXEC-ERR")
                    }
                }
                }
            } catch (t: Throwable) {
                Log.e("SalaryViewModel", "confirmPendingBackupRestore failed", t)
                BackupManager.cleanupInspectedBackup(inspected)
                success = false
                message = AppErrorFormatter.withCode(
                    "❌ فشلت استعادة النسخة الاحتياطية: ${t.localizedMessage ?: "خطأ غير متوقع"}",
                    AppErrorFormatter.exceptionCode("RESTORE-EXEC", t)
                )
            } finally {
                withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                    if (success) {
                        reloadRegisteredUsersFromPrefs()
                    } else {
                        rebindOpenRepositoryPreservingUser(previousActiveUser)
                    }
                    refreshSavedBackupFiles()
                    _isBackupRestoreBusy.value = false
                    val finalMsg = message.ifBlank {
                        AppErrorFormatter.withCode("❌ تعذر إكمال استعادة النسخة الاحتياطية.", "RESTORE-INCOMPLETE")
                    }
                    _backupOperationResult.value = success to finalMsg
                    _userNotice.tryEmit(finalMsg)
                    onComplete(success, finalMsg)
                }
            }
        }
    }

    fun confirmLegacyLocalBackupImport(
        targetWorkerName: String? = null,
        userConfirmed: Boolean = true,
        onComplete: (Boolean, String) -> Unit = { _, _ -> }
    ) {
        val inspected = _pendingBackupInspection.value ?: return
        if (!userConfirmed) {
            val msg = AppErrorFormatter.withCode(
                "يجب تأكيد المستخدم صراحةً بعد معاينة البيانات قبل استيراد النسخة المحلية القديمة.",
                "LEGACY-IMPORT-CONFIRM-REQUIRED"
            )
            _backupOperationResult.value = false to msg
            onComplete(false, msg)
            return
        }
        if (_isBackupRestoreBusy.value) {
            val msg = AppErrorFormatter.withCode("⏳ توجد عملية استعادة أو استيراد أخرى قيد التنفيذ بالفعل.", "LEGACY-IMPORT-BUSY")
            _backupOperationResult.value = false to msg
            onComplete(false, msg)
            return
        }
        val previousActiveUser = activeUser.value
        _pendingBackupInspection.value = null
        _isBackupRestoreBusy.value = true
        viewModelScope.launch(Dispatchers.IO) {
            var success = false
            var message = ""
            try {
                if (!enforceWriteAccess()) {
                    BackupManager.cleanupInspectedBackup(inspected)
                    success = false
                    message = AppErrorFormatter.withCode(SyncManager.TRIAL_EXPIRED_MESSAGE, "ACCESS-EXPIRED")
                } else {
                    when (
                        val outcome = BackupManager.importLegacyLocalBackup(
                            context = getApplication(),
                            inspected = inspected,
                            targetWorkerName = targetWorkerName,
                            userConfirmed = true,
                            fallbackActiveUser = previousActiveUser
                        )
                    ) {
                        is LegacyImportOutcome.Success -> {
                            success = true
                            message = outcome.message
                        }
                        is LegacyImportOutcome.Error -> {
                            success = false
                            message = outcome.reason
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.e("SalaryViewModel", "confirmLegacyLocalBackupImport failed", t)
                BackupManager.cleanupInspectedBackup(inspected)
                success = false
                message = AppErrorFormatter.withCode(
                    "❌ فشل استيراد النسخة المحلية القديمة: ${t.localizedMessage ?: "خطأ غير متوقع"}",
                    AppErrorFormatter.exceptionCode("LEGACY-IMPORT-EXEC", t)
                )
            } finally {
                withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                    if (success) {
                        reloadRegisteredUsersFromPrefs()
                    } else {
                        rebindOpenRepositoryPreservingUser(previousActiveUser)
                    }
                    refreshSavedBackupFiles()
                    _isBackupRestoreBusy.value = false
                    val finalMsg = message.ifBlank {
                        AppErrorFormatter.withCode("❌ تعذر إكمال استيراد النسخة المحلية القديمة.", "LEGACY-IMPORT-INCOMPLETE")
                    }
                    _backupOperationResult.value = success to finalMsg
                    _userNotice.tryEmit(finalMsg)
                    onComplete(success, finalMsg)
                }
            }
        }
    }

    fun triggerManualSync() {
        viewModelScope.launch(Dispatchers.IO) {
            _isSyncingNow.value = true
            _lastSyncStatus.value = SyncUiStatus.Syncing
            try {
                when (val res = SyncManager.syncNow(getApplication())) {
                    is SyncRunResult.Success -> {
                        _lastSyncStatus.value = SyncUiStatus.Success(
                            syncedCount = res.syncedEventsCount,
                            timestampMs = System.currentTimeMillis()
                        )
                        val syncMsg = when (
                            val r = com.example.util.MessageTemplateCatalog.render(
                                com.example.util.MessageTemplateId.SYNC_SUCCESS,
                                mapOf(
                                    "OPERATIONS_COUNT" to res.syncedEventsCount.toString(),
                                    "DATE" to com.example.util.MessageTemplateCatalog.formatDateArabic(System.currentTimeMillis())
                                )
                            )
                        ) {
                            is com.example.util.MessageRenderResult.Success -> r.message.body
                            else -> "☁️ تمت المزامنة بنجاح (${res.syncedEventsCount} عملية)"
                        }
                        _userNotice.tryEmit(syncMsg)
                    }
                    is SyncRunResult.DeferredConfigMissing -> {
                        val reason = AppErrorFormatter.withCode(res.message, "SYNC-CFG-MISSING")
                        _lastSyncStatus.value = SyncUiStatus.Failed(
                            reason = reason,
                            timestampMs = System.currentTimeMillis()
                        )
                        _userNotice.tryEmit("⚠️ $reason")
                    }
                    is SyncRunResult.RetryLater -> {
                        val isConnectivityError = res.message.contains("SYNC-OFFLINE") ||
                            res.message.contains("-NET") ||
                            res.message.contains("لا يوجد اتصال")
                        val suffix = if (isConnectivityError) {
                            "محفوظة للإرسال التلقائي عند توفر الشبكة"
                        } else {
                            "محفوظة محلياً لإعادة المحاولة لاحقاً"
                        }
                        val stamped = AppErrorFormatter.withCode(
                            "تعذرت المزامنة حالياً: ${res.message} ($suffix)",
                            "SYNC-RETRY"
                        )
                        _lastSyncStatus.value = SyncUiStatus.Failed(
                            reason = stamped,
                            timestampMs = System.currentTimeMillis()
                        )
                        val syncFailMsg = when (
                            val r = com.example.util.MessageTemplateCatalog.render(
                                com.example.util.MessageTemplateId.SYNC_FAILED,
                                mapOf(
                                    "REASON" to stamped,
                                    "DATE" to com.example.util.MessageTemplateCatalog.formatDateArabic(System.currentTimeMillis())
                                )
                            )
                        ) {
                            is com.example.util.MessageRenderResult.Success -> r.message.body
                            else -> "⏳ $stamped"
                        }
                        _userNotice.tryEmit(syncFailMsg)
                    }
                }
            } catch (t: Throwable) {
                Log.e("SalaryViewModel", "triggerManualSync failed", t)
                val reason = AppErrorFormatter.withCode(
                    "فشل تنفيذ المزامنة اليدوية: ${t.localizedMessage ?: "خطأ غير متوقع"}",
                    AppErrorFormatter.exceptionCode("SYNC-MANUAL", t)
                )
                _lastSyncStatus.value = SyncUiStatus.Failed(
                    reason = reason,
                    timestampMs = System.currentTimeMillis()
                )
                val syncFailMsg = when (
                    val r = com.example.util.MessageTemplateCatalog.render(
                        com.example.util.MessageTemplateId.SYNC_FAILED,
                        mapOf(
                            "REASON" to reason,
                            "DATE" to com.example.util.MessageTemplateCatalog.formatDateArabic(System.currentTimeMillis())
                        )
                    )
                ) {
                    is com.example.util.MessageRenderResult.Success -> r.message.body
                    else -> "❌ $reason"
                }
                _userNotice.tryEmit(syncFailMsg)
            } finally {
                _isSyncingNow.value = false
            }
        }
    }

    fun triggerManualCloudBackup(onComplete: (Boolean, String) -> Unit = { _, _ -> }) {
        val previousActiveUser = activeUser.value
        viewModelScope.launch(Dispatchers.IO) {
            var ok = false
            var msg = ""
            try {
                when (val outcome = CloudBackupManager.performCloudBackup(getApplication(), force = true)) {
                    is CloudBackupOutcome.Success -> {
                        ok = true
                        msg = outcome.message
                    }
                    is CloudBackupOutcome.RetryableError -> {
                        ok = false
                        msg = AppErrorFormatter.withCode(outcome.message, "CLOUDBKP-RETRY")
                    }
                    is CloudBackupOutcome.PermanentError -> {
                        ok = false
                        msg = AppErrorFormatter.withCode(outcome.message, "CLOUDBKP-PERM-ERR")
                    }
                    is CloudBackupOutcome.NotAuthenticated -> {
                        ok = false
                        msg = AppErrorFormatter.withCode(outcome.message, "CLOUDBKP-AUTH-REQUIRED")
                    }
                }
            } catch (t: Throwable) {
                Log.e("SalaryViewModel", "triggerManualCloudBackup failed", t)
                ok = false
                msg = AppErrorFormatter.withCode(
                    "❌ تعذر رفع النسخة السحابية: ${t.localizedMessage ?: "خطأ غير متوقع"}",
                    AppErrorFormatter.exceptionCode("CLOUDBKP-UPLOAD", t)
                )
            } finally {
                withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                    rebindOpenRepositoryPreservingUser(previousActiveUser)
                    if (msg.isNotBlank()) {
                        _userNotice.tryEmit(msg)
                    }
                    onComplete(ok, msg)
                }
            }
        }
    }

    fun restoreLatestCloudBackupFromStorage(onComplete: (Boolean, String) -> Unit = { _, _ -> }) {
        val previousActiveUser = activeUser.value
        _isBackupRestoreBusy.value = true
        viewModelScope.launch(Dispatchers.IO) {
            var ok = false
            var msg = ""
            try {
                when (val outcome = CloudBackupManager.restoreLatestCloudBackup(getApplication())) {
                    is RestoreOutcome.Success -> {
                        ok = true
                        msg = outcome.message
                    }
                    is RestoreOutcome.Error -> {
                        ok = false
                        msg = AppErrorFormatter.withCode(outcome.reason, "CLOUDBKP-RESTORE-ERR")
                    }
                }
            } catch (t: Throwable) {
                Log.e("SalaryViewModel", "restoreLatestCloudBackupFromStorage failed", t)
                ok = false
                msg = AppErrorFormatter.withCode(
                    "❌ تعذر استعادة النسخة السحابية: ${t.localizedMessage ?: "خطأ غير متوقع"}",
                    AppErrorFormatter.exceptionCode("CLOUDBKP-RESTORE", t)
                )
            } finally {
                withContext(Dispatchers.Main + kotlinx.coroutines.NonCancellable) {
                    if (ok) {
                        reloadRegisteredUsersFromPrefs()
                    } else {
                        rebindOpenRepositoryPreservingUser(previousActiveUser)
                    }
                    refreshSavedBackupFiles()
                    _isBackupRestoreBusy.value = false
                    if (msg.isNotBlank()) {
                        _backupOperationResult.value = ok to msg
                        _userNotice.tryEmit(msg)
                    }
                    onComplete(ok, msg)
                }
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
        SalaryRepository.bindAppContext(application)
        com.example.util.MessageTemplateRepository.initialize(application)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                com.example.util.MessageTemplateRepository.refreshTemplates(application)
            } catch (t: Throwable) {
                Log.w("SalaryViewModel", "Initial message template sync skipped: ${t.message}")
            }
        }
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
                SalaryRepository.withSystemWriteAccess {
                    repository.seedDefaultCurrenciesIfEmpty()
                    val current = repository.getSalarySettingsDirect()
                    // One-time migration to app-global SharedPreferences BEFORE any default row is inserted.
                    // Existing users keep their saved theme/language/voice; brand-new installs get (ar, SYSTEM, false).
                    if (!com.example.util.AppPreferencesStore.isInitialized(getApplication<Application>())) {
                        val legacyCandidate = current ?: usersSet.firstNotNullOfOrNull { uName ->
                            try {
                                AppDatabase.getDatabaseForUser(getApplication(), uName).salaryDao().getSalarySettingsDirect()
                            } catch (_: Exception) {
                                null
                            }
                        }
                        _appPreferences.value = if (legacyCandidate != null) {
                            com.example.util.AppPreferencesStore.migrateOnceFromLegacy(
                                context = getApplication<Application>(),
                                legacyAppLanguage = legacyCandidate.appLanguage,
                                legacyThemeMode = legacyCandidate.themeMode,
                                legacyVoiceEnabled = legacyCandidate.voiceEnabled
                            )
                        } else {
                            com.example.util.AppPreferencesStore.initializeDefaultsIfNeeded(getApplication<Application>())
                        }
                    }
                    val globalPrefsNow = _appPreferences.value
                    if (current == null) {
                        repository.insertOrUpdateSalarySettings(
                            SalarySettings(
                                id = 1,
                                employeeName = targetStartupUser ?: initialActive ?: "",
                                themeMode = globalPrefsNow.themeMode,
                                appLanguage = globalPrefsNow.appLanguage,
                                voiceEnabled = globalPrefsNow.voiceEnabled
                            )
                        )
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

                    // Migrate legacy per-worker PINs to salted hash and scrub plaintext from worker SQLite tables
                    val needsGlobalSecurityMigration = !securityPrefs.contains("security_enabled")
                    if (current != null && current.securityPin.isNotBlank()) {
                        if (needsGlobalSecurityMigration && current.securityEnabled) {
                            updateAppSecurity(
                                enabled = true,
                                pin = current.securityPin,
                                biometricEnabled = current.biometricEnabled
                            )
                            Log.d("SalaryViewModel", "Migrated legacy PIN from active worker to hashed global app security.")
                        }
                        repository.insertOrUpdateSalarySettings(current.copy(securityPin = ""))
                    }
                    for (uName in usersSet) {
                        try {
                            val uDb = AppDatabase.getDatabaseForUser(getApplication(), uName)
                            val uSettings = uDb.salaryDao().getSalarySettingsDirect()
                            if (uSettings != null && uSettings.securityPin.isNotBlank()) {
                                if (needsGlobalSecurityMigration && !securityPrefs.getBoolean("security_enabled", false) && uSettings.securityEnabled) {
                                    updateAppSecurity(
                                        enabled = true,
                                        pin = uSettings.securityPin,
                                        biometricEnabled = uSettings.biometricEnabled
                                    )
                                    Log.d("SalaryViewModel", "Migrated legacy PIN from user $uName to hashed global app security.")
                                }
                                uDb.salaryDao().insertOrUpdateSalarySettings(uSettings.copy(securityPin = ""))
                            }
                        } catch (e: Exception) {
                            Log.w("SalaryViewModel", "Failed to migrate/scrub legacy security for $uName", e)
                        }
                    }

                    repairSettlementBalancesIfNeeded(repository)
                }
                SyncManager.ensureInitializedOffline(getApplication())
                SyncScheduler.scheduleOneTimeSync(getApplication())
                SyncScheduler.schedulePeriodicCloudBackup(getApplication())
                if (SyncManager.isInternetAvailable(getApplication())) {
                    if (CloudBackupManager.isOverdueForAutoBackup(getApplication())) {
                        CloudBackupManager.performCloudBackup(getApplication(), force = false)
                    }
                    val accNow = SyncManager.getAccountDirect(getApplication())
                    if (accNow?.isAdmin == true && accNow.isAuthenticatedUser) {
                        val snapRes = SyncManager.adminLoadDashboardSnapshot(getApplication(), paymentsLimit = 25, actionsLimit = 25)
                        if (snapRes is AdminActionResult.Success) {
                            _adminSnapshot.value = snapRes.data
                            updateAdminPendingNotifications(snapRes.data)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.e("SalaryViewModel", "Error checking/initializing default settings", e)
            }
        }

        registerNetworkAutoSyncCallback(application)

        viewModelScope.launch {
            localAccountState.collect { acc ->
                _cloudLinkedWorkerName.value = SyncManager.getCloudLinkedWorkerKey(getApplication())
                if (acc != null) {
                    checkAndEmitSubscriberActivationNotice(acc)
                }
            }
        }

        // Automatically trigger daily rollover at local midnight even if the app stays open without internet
        viewModelScope.launch {
            while (true) {
                val now = System.currentTimeMillis()
                val nextMidnight = Calendar.getInstance().apply {
                    timeInMillis = SalaryCalculationEngine.startOfDayMs(now)
                    add(Calendar.DAY_OF_YEAR, 1)
                }.timeInMillis
                val waitMs = (nextMidnight - now + 500L).coerceIn(1_000L, 86_400_500L)
                delay(waitMs)
                refreshCurrentDayIfChanged()
            }
        }

        viewModelScope.launch {
            activeUser.collect { user ->
                _activeShiftSnapshots.value = com.example.util.LocalShiftSnapshotStore.loadAll(sharedPrefs, user)
            }
        }

        // Combine settings, transactions, salaryHistories, leaves, currentDayStartMs, and shiftSnapshots to compute metrics in real-time
        metrics = combine(
            settings,
            transactions,
            salaryHistoriesState,
            leavesState,
            combine(_currentDayStartMs, _activeShiftSnapshots, _appPreferences) { d, s, p -> Triple(d, s, p) }
        ) { settingsVal, txList, historiesList, leavesList, daySnapsPrefs ->
            val actualSettings = settingsVal ?: SalarySettings()
            val effectiveNowMs = maxOf(System.currentTimeMillis(), daySnapsPrefs.first)
            calculateSalaryMetrics(actualSettings, txList, historiesList, leavesList, effectiveNowMs, daySnapsPrefs.second, daySnapsPrefs.third.payRestDay)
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
        initialPieces: List<Pair<String, Double>> = emptyList(),
        requestedEmployeeNumber: Int? = null,
        contactPhone: String = "",
        contactEmail: String = "",
        employeeNotes: String = ""
    ) {
        val trimmedName = name.trim()
        if (trimmedName.isBlank()) return

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val usersSet = sharedPrefs.getStringSet("registered_users", emptySet())?.toMutableSet() ?: mutableSetOf()
                activeUser.value?.let { curr ->
                    if (curr.isNotBlank()) usersSet.add(curr.trim())
                }
                val isBrandNew = usersSet.none { it.equals(trimmedName, ignoreCase = true) }
                if (!enforceWriteAccess()) {
                    return@launch
                }
                if (isBrandNew) {
                    val acc = SyncManager.getAccountDirect(getApplication())
                    val activeCount = usersSet.count { !isWorkerArchived(it) }
                    val maxWorkersAllowed = if (acc?.isAuthenticatedUser == true) {
                        SyncManager.getMaxAllowedWorkers(acc)
                    } else {
                        effectiveMaxAllowedWorkers()
                    }
                    if (activeCount >= maxWorkersAllowed) {
                        withContext(Dispatchers.Main) {
                            _userNotice.tryEmit(
                                AppErrorFormatter.withCode(
                                    "⚠️ تم الوصول للحد الأقصى للموظفين ($maxWorkersAllowed) في باقتك الحالية. قم بالترقية لإضافة موظفين جدد.",
                                    "WORKER-LIMIT-REACHED"
                                )
                            )
                            _requireSubscriptionPaywall.value = true
                        }
                        return@launch
                    }
                }

                val numScope = activeEmployeeNumberScope()
                // Collect existing saved numbers in this scope to guarantee uniqueness without cross-scope collision
                val existingNumbers = mutableSetOf<Int>()
                usersSet.forEach { w ->
                    com.example.util.EmployeeRegistryManager.getAssignedNumber(sharedPrefs, w, numScope)?.let { existingNumbers.add(it) }
                }

                val existingDbSettings = if (!isBrandNew) {
                    try { AppDatabase.getDatabaseForUser(getApplication(), trimmedName).salaryDao().getSalarySettingsDirect() } catch (_: Exception) { null }
                } else null

                val assignedNumberResult = SyncManager.allocateEmployeeNumberOnlineOrLocal(
                    context = getApplication(),
                    prefs = sharedPrefs,
                    workerName = trimmedName,
                    requestedNumber = if (isBrandNew) requestedEmployeeNumber else null,
                    existingSavedNumber = existingDbSettings?.employeeNumber ?: 0,
                    additionalExistingNumbers = existingNumbers,
                    scope = numScope
                )
                val assignedEmployeeNumber = assignedNumberResult.getOrElse { err ->
                    withContext(Dispatchers.Main) {
                        _userNotice.tryEmit("⚠️ ${err.message ?: "رقم الموظف غير صالح أو مكرر."}")
                    }
                    return@launch
                }

                usersSet.add(trimmedName)
                sharedPrefs.edit()
                    .putStringSet("registered_users", usersSet)
                    .putString("active_user", trimmedName)
                    .apply()

                withContext(Dispatchers.Main) {
                    refreshEmployeeNumbersMap()
                    registeredUsers.value = usersSet.toList().sorted()
                    activeUser.value = trimmedName
                }

                AppDatabase.closeDatabaseForUser(trimmedName)

                val newRepo = getRepoForUser(trimmedName)
                withContext(Dispatchers.Main) {
                    currentRepoFlow.value = newRepo
                }

                if (isBrandNew) {
                    newRepo.deleteAllTransactions()
                }
                newRepo.seedDefaultCurrenciesIfEmpty()
                val current = newRepo.getSalarySettingsDirect() ?: SalarySettings(id = 1)
                val lockedNumber = if (current.employeeNumber >= com.example.util.EmployeeRegistryManager.FIRST_EMPLOYEE_NUMBER) {
                    current.employeeNumber
                } else {
                    assignedEmployeeNumber
                }
                val effectiveSalary = if (workMode == "PIECE") 0.0 else salary
                val globalPrefsForNewWorker = com.example.util.AppPreferencesStore.load(getApplication<Application>())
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
                    voiceEnabled = globalPrefsForNewWorker.voiceEnabled,
                    themeMode = globalPrefsForNewWorker.themeMode,
                    appLanguage = globalPrefsForNewWorker.appLanguage,
                    openingBalance = openingBalance,
                    workMode = workMode,
                    employeeNumber = lockedNumber,
                    contactPhone = contactPhone.trim().ifBlank { current.contactPhone },
                    contactEmail = contactEmail.trim().ifBlank { current.contactEmail },
                    employeeNotes = employeeNotes.trim().ifBlank { current.employeeNotes },
                    updatedAt = System.currentTimeMillis(),
                    syncState = "PENDING"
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
                if (isBrandNew) {
                    recordGuestOperationIfNeeded("worker:$trimmedName")
                }
            } catch (e: Exception) {
                Log.e("SalaryViewModel", "Error registering new user account for $trimmedName", e)
            }
        }
    }

    fun loginUser(name: String) {
        val trimmedName = name.trim()
        if (trimmedName.isBlank()) return

        val allWorkers = registeredUsers.value
        val currentAcc = localAccountState.value
        if (!SyncManager.canSwitchToWorker(getApplication(), currentAcc, trimmedName, allWorkers)) {
            val linked = SyncManager.getCloudLinkedWorkerKey(getApplication()) ?: trimmedName
            _userNotice.tryEmit(
                AppErrorFormatter.withCode(
                    "🔒 الحساب الفردي مقفل على ($linked). قم بالترقية إلى باقة المؤسسات للتبديل بين عدة حسابات.",
                    "WORKER-SWITCH-LOCKED"
                )
            )
            _requireSubscriptionPaywall.value = true
            return
        }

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
                SalaryRepository.withSystemWriteAccess {
                    newRepo.seedDefaultCurrenciesIfEmpty()
                    val current = newRepo.getSalarySettingsDirect()
                    if (current == null) {
                        newRepo.insertOrUpdateSalarySettings(SalarySettings(id = 1, employeeName = trimmedName))
                    } else if (current.employeeName != trimmedName) {
                        newRepo.insertOrUpdateSalarySettings(current.copy(employeeName = trimmedName))
                    }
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

    /**
     * Renames an employee without changing their locked employeeNumber or breaking linked records.
     */
    fun renameWorker(oldName: String, newName: String) {
        val oldTrim = oldName.trim()
        val newTrim = newName.trim()
        if (oldTrim.isBlank() || newTrim.isBlank() || oldTrim == newTrim) return
        viewModelScope.launch(Dispatchers.IO) {
            if (!enforceWriteAccess()) return@launch
            renameWorkerInternal(oldTrim, newTrim)
        }
    }

    /**
     * Performs an atomic employee rename preserving:
     * - canonical cloud sync worker key alias (prevents duplicate Supabase worker records),
     * - locked employeeNumber,
     * - all local transactions/histories/leaves/closures in the Room DB,
     * - registered_users, active_user, default_account_name, archived_workers so old name never returns on restart.
     */
    private suspend fun renameWorkerInternal(oldTrim: String, newTrim: String): Boolean {
        return try {
            val usersSet = sharedPrefs.getStringSet("registered_users", emptySet())?.toMutableSet() ?: mutableSetOf()
            if (usersSet.any { it.equals(newTrim, ignoreCase = true) && !it.equals(oldTrim, ignoreCase = true) }) {
                withContext(Dispatchers.Main) {
                    _userNotice.tryEmit("⚠️ يوجد موظف آخر بنفس الاسم ($newTrim).")
                }
                return false
            }

            val canonicalSyncKey = com.example.util.EmployeeRegistryManager.recordSyncKeyAlias(
                prefs = sharedPrefs,
                oldName = oldTrim,
                newName = newTrim
            )

            val oldDb = AppDatabase.getDatabaseForUser(getApplication(), oldTrim)
            val oldSettings = oldDb.salaryDao().getSalarySettingsDirect() ?: SalarySettings(id = 1, employeeName = oldTrim)
            val lockedNumber = oldSettings.employeeNumber
            val updatedSettings = oldSettings.copy(
                employeeName = newTrim,
                employeeNumber = lockedNumber,
                updatedAt = System.currentTimeMillis(),
                syncState = "PENDING"
            )
            oldDb.salaryDao().insertOrUpdateSalarySettings(updatedSettings)
            SyncManager.enqueueWorkerSettings(getApplication(), canonicalSyncKey, updatedSettings)

            com.example.util.EmployeeRegistryManager.transferNumberOnRename(
                prefs = sharedPrefs,
                oldName = oldTrim,
                newName = newTrim,
                fallbackNumber = lockedNumber,
                scope = activeEmployeeNumberScope()
            )
            com.example.util.EmployeeRegistryManager.transferNumberOnRename(
                prefs = sharedPrefs,
                oldName = oldTrim,
                newName = newTrim,
                fallbackNumber = lockedNumber
            )
            com.example.util.LocalShiftSnapshotStore.renameWorkerKey(sharedPrefs, oldTrim, newTrim)

            // Copy DB files cleanly to new DB key so all linked transactions/histories/leaves/closures stay intact
            val oldDbName = AppDatabase.getDatabaseNameForUser(oldTrim)
            val newDbName = AppDatabase.getDatabaseNameForUser(newTrim)
            if (oldDbName != newDbName) {
                AppDatabase.checkpointAndCloseForUser(getApplication(), oldTrim)
                AppDatabase.closeDatabaseForUser(newTrim)
                val oldFile = getApplication<Application>().getDatabasePath(oldDbName)
                val newFile = getApplication<Application>().getDatabasePath(newDbName)
                if (oldFile.exists()) {
                    AppDatabase.copyFileAtomic(oldFile, newFile, verifySqliteHeader = false)
                    oldFile.delete()
                    File(oldFile.path + "-wal").delete()
                    File(oldFile.path + "-shm").delete()
                    File(oldFile.path + "-journal").delete()
                }
            }

            usersSet.removeAll { it.equals(oldTrim, ignoreCase = true) }
            usersSet.add(newTrim)
            val archived = _archivedWorkers.value.map {
                if (it.equals(oldTrim, ignoreCase = true)) newTrim else it
            }.toSet()
            val editor = sharedPrefs.edit()
                .putStringSet("registered_users", usersSet)
                .putStringSet("archived_workers", archived)
            if (activeUser.value.equals(oldTrim, ignoreCase = true)) {
                editor.putString("active_user", newTrim)
            }
            if (sharedPrefs.getString("default_account_name", null).equals(oldTrim, ignoreCase = true)) {
                editor.putString("default_account_name", newTrim)
            }
            editor.commit()

            val newRepo = getRepoForUser(newTrim)
            withContext(Dispatchers.Main) {
                _archivedWorkers.value = archived
                refreshEmployeeNumbersMap()
                registeredUsers.value = usersSet.toList().sorted()
                if (activeUser.value.equals(oldTrim, ignoreCase = true)) {
                    activeUser.value = newTrim
                    currentRepoFlow.value = newRepo
                }
                _userNotice.tryEmit("✅ تم تعديل اسم الموظف إلى ($newTrim) مع الحفاظ الكامل على الرقم الوظيفي وكافة السجلات")
            }
            true
        } catch (e: Exception) {
            Log.e("SalaryViewModel", "Error renaming worker $oldTrim -> $newTrim", e)
            false
        }
    }

    fun deleteUser(name: String) {
        val trimmedName = name.trim()
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            // Phase 3 rule: block deletion when ANY financial or operational record exists
            val (checkResult, existingEmpNumber) = withContext(Dispatchers.IO) {
                val uDb = AppDatabase.getDatabaseForUser(getApplication(), trimmedName)
                val settings = uDb.salaryDao().getSalarySettingsDirect()
                val txCount = uDb.transactionDao().getAllTransactionsDirect().size
                val shCount = uDb.salaryHistoryDao().getAllSalaryHistoriesDirect().size
                val sphCount = uDb.spendingHistoryDao().getAllSpendingHistoriesDirect().size
                val lvCount = uDb.leaveDao().getAllLeavesDirect().size
                val ptCount = uDb.pieceTypeDao().getAllPieceTypesDirect().size
                val res = com.example.util.EmployeeRegistryManager.checkCanDeleteWorker(
                    transactionCount = txCount,
                    salaryHistoryCount = shCount,
                    spendingHistoryCount = sphCount,
                    leaveCount = lvCount,
                    pieceTypeCount = ptCount
                )
                Pair(res, settings?.employeeNumber ?: 0)
            }

            if (!checkResult.canDelete) {
                _userNotice.tryEmit("⚠️ ${checkResult.reasonAr}")
                return@launch
            }

            // Permanently reserve employee number so it is NEVER reused after deletion
            com.example.util.EmployeeRegistryManager.releaseLiveMappingKeepReserved(
                prefs = sharedPrefs,
                workerName = trimmedName,
                employeeNumber = existingEmpNumber,
                scope = activeEmployeeNumberScope()
            )
            com.example.util.EmployeeRegistryManager.releaseLiveMappingKeepReserved(
                prefs = sharedPrefs,
                workerName = trimmedName,
                employeeNumber = existingEmpNumber
            )
            refreshEmployeeNumbersMap()

            val usersSet = sharedPrefs.getStringSet("registered_users", emptySet())?.toMutableSet() ?: mutableSetOf()
            usersSet.remove(trimmedName)
            val updatedArchived = _archivedWorkers.value.filterNot { it.equals(trimmedName, ignoreCase = true) }.toSet()
            sharedPrefs.edit().putStringSet("registered_users", usersSet)
                .putStringSet("archived_workers", updatedArchived)
                .remove("deleted_spending_dates_$trimmedName").apply()
            _archivedWorkers.value = updatedArchived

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
                Log.e("SalaryViewModel", "Failed deleting database files for $trimmedName", e)
            }

            if (activeUser.value == trimmedName) {
                val nextUser = registeredUsers.value.firstOrNull()
                if (nextUser != null) {
                    loginUser(nextUser)
                } else {
                    logoutUser()
                }
            }
            withContext(Dispatchers.IO) {
                SyncManager.enqueueWorkerDeleted(getApplication(), trimmedName)
            }
            _userNotice.tryEmit("✅ تم حذف الموظف ($trimmedName) مع الاحتفاظ برقمه الوظيفي محجوزاً لمنع إعادة استخدامه")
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
                        val syncedSettings = uSettings.copy(
                            employeeName = userName,
                            updatedAt = System.currentTimeMillis(),
                            syncState = "PENDING"
                        )
                        uDb.salaryDao().insertOrUpdateSalarySettings(syncedSettings)
                        SyncManager.enqueueWorkerSettings(getApplication(), userName, syncedSettings)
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
                val formattedAbs = formatReportAmount(kotlin.math.abs(balance))
                val status = when {
                    balance > 0.001 -> "له: $formattedAbs $curr"
                    balance < -0.001 -> "عليه: $formattedAbs $curr"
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
                        totalPieces = breakdown.totalPieces,
                        accumulatedEarned = breakdown.accumulatedEarned,
                        todayPendingEarned = breakdown.todayPendingEarned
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
        cutoffDateMs: Long,
        shiftSnapshots: Map<String, com.example.util.ShiftAbsenceSnapshot> = currentShiftSnapshots()
    ): WorkerBalanceBreakdown {
        val result = SalaryCalculationEngine.calculateWorkerBalanceBreakdownAtCutoff(
            settings = settings,
            txList = txList,
            salaryHistories = salaryHistories,
            leaves = leaves,
            cutoffDateMs = cutoffDateMs,
            weeklySchedules = currentWorkSchedules(),
            shiftSnapshots = shiftSnapshots,
            payRestDay = _appPreferences.value.payRestDay
        )
        return WorkerBalanceBreakdown(
            netBalance = result.netBalance,
            totalEarned = result.totalEarned,
            totalDeductions = result.totalDeductions,
            totalPieces = result.totalPieces,
            accumulatedEarned = result.accumulatedEarned,
            todayPendingEarned = result.todayPendingEarned
        )
    }

    private fun calculateSalaryMetrics(
        settings: SalarySettings,
        txList: List<Transaction>,
        salaryHistories: List<SalaryHistory> = emptyList(),
        leaves: List<LeaveRecord> = emptyList(),
        nowMs: Long = System.currentTimeMillis(),
        shiftSnapshots: Map<String, com.example.util.ShiftAbsenceSnapshot> = _activeShiftSnapshots.value,
        payRestDay: Boolean = _appPreferences.value.payRestDay
    ): SalaryMetrics {
        return SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = txList,
            salaryHistories = salaryHistories,
            leaves = leaves,
            nowMs = nowMs,
            weeklySchedules = currentWorkSchedules(),
            shiftSnapshots = shiftSnapshots,
            payRestDay = payRestDay
        )
    }

    private fun formatReportAmount(amount: Double): String {
        val rounded = MoneyUtils.roundMoney2(amount)
        return if (kotlin.math.abs(rounded % 1.0) < 0.001) {
            String.format(Locale.US, "%,d", kotlin.math.round(rounded).toLong())
        } else {
            MoneyUtils.formatNumber2(rounded)
        }
    }

    // Helper to adjust current opening balance when a transaction prior to active period is added, modified, or deleted
    // When SETTLEMENT records exist, repairSettlementBalancesIfNeeded() recalculates the chain directly without double-adjusting here.
    private fun adjustOpeningBalanceForOldTx(
        currentSettings: SalarySettings,
        oldTx: Transaction?,
        newTx: Transaction?,
        salaryHistories: List<SalaryHistory> = emptyList(),
        hasSettlements: Boolean = false
    ): SalarySettings {
        if (hasSettlements) return currentSettings

        fun txEffect(tx: Transaction?): Double {
            if (tx == null || tx.timestamp >= currentSettings.startWorkDate) return 0.0
            if (tx.type == "SETTLEMENT" || tx.type == "OPENING_BALANCE") return 0.0
            val dayMs = SalaryCalculationEngine.startOfDayMs(tx.timestamp)
            val dailyRate = SalaryCalculationEngine.resolveDailyRateForDay(dayMs, currentSettings, salaryHistories)
            val scheduledHours = com.example.util.WorkScheduleResolver.resolveScheduledHoursForDay(dayMs, currentWorkSchedules())
            return when (tx.type) {
                "DEPOSIT", "PIECE_WORK" -> +tx.amount
                "SPENDING" -> if (currentSettings.isSpendingDeductedFromSalary) -tx.amount else 0.0
                "DRAW" -> -tx.amount
                "ABSENCE" -> {
                    val snap = currentShiftSnapshots()[tx.clientUuid]
                    when {
                        currentSettings.workMode == "PIECE" -> 0.0
                        snap != null -> -snap.salaryDeductionAmount
                        !tx.withSpending -> 0.0
                        else -> {
                            val hrs = if (tx.amount <= 0.0) scheduledHours else tx.amount
                            -com.example.util.WorkScheduleResolver.calculateHourlyAbsenceDeduction(dailyRate, hrs, scheduledHours)
                        }
                    }
                }
                else -> 0.0
            }
        }

        val delta = txEffect(newTx) - txEffect(oldTx)
        if (kotlin.math.abs(delta) > 0.0001) {
            return currentSettings.copy(
                openingBalance = MoneyUtils.roundMoney2(currentSettings.openingBalance + delta)
            )
        }
        return currentSettings
    }

    // Explicitly Settle and Lock current active period: turns current net balance into new opening balance, resets active counters
    fun settleAndLockAccount(cutOffDateMs: Long = System.currentTimeMillis()) {
        performAccountClosure(
            cutoffDateMs = cutOffDateMs,
            note = "تصفية وإقفال حساب وتدوير الرصيد"
        )
    }

    private suspend fun repairSettlementBalancesIfNeeded(repo: SalaryRepository) {
        val currentSettings = repo.getSalarySettingsDirect() ?: return
        val txList = repo.getAllTransactionsDirect()
        if (txList.none { !it.isDeleted && it.type == "SETTLEMENT" }) return

        val salaryHistories = repo.getAllSalaryHistoriesDirect()
        val leaves = repo.getAllLeavesDirect()
        val lockedClosures = repo.getAllClosuresDirect().map { com.example.util.AccountClosure.fromEntity(it) }
        val repair = SalaryCalculationEngine.computeSettlementRepairs(
            settings = currentSettings,
            txList = txList,
            salaryHistories = salaryHistories,
            leaves = leaves,
            weeklySchedules = currentWorkSchedules(),
            lockedClosures = lockedClosures,
            shiftSnapshots = currentShiftSnapshots(),
            payRestDay = _appPreferences.value.payRestDay
        )
        if (!repair.changed) return

        val now = System.currentTimeMillis()
        repair.updatedSettlements.forEach { updatedTx ->
            if (!com.example.util.AccountClosureGuard.canMutateTransaction(updatedTx, null, lockedClosures).isAllowed) {
                return@forEach
            }
            val syncedTx = updatedTx.copy(updatedAt = now, syncState = "PENDING")
            repo.insertTransaction(syncedTx)
            SyncManager.enqueueTransaction(getApplication(), activeUser.value, syncedTx)
        }
        repair.updatedOpeningBalance?.let { newOpening ->
            val updatedSettings = currentSettings.copy(
                openingBalance = newOpening,
                updatedAt = now,
                syncState = "PENDING"
            )
            repo.insertOrUpdateSalarySettings(updatedSettings)
            SyncManager.enqueueWorkerSettings(getApplication(), activeUser.value, updatedSettings)
        }
    }

    // Toggle pause/resume work
    fun toggleWorkPause(isPaused: Boolean) {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val currentSettings = repository.getSalarySettingsDirect() ?: SalarySettings()
            val now = System.currentTimeMillis()
            if (isPaused) {
                val updated = currentSettings.copy(
                    isWorkPaused = true,
                    stopWorkDate = now,
                    updatedAt = now,
                    syncState = "PENDING"
                )
                repository.insertOrUpdateSalarySettings(updated)
                SyncManager.enqueueWorkerSettings(getApplication(), activeUser.value, updated)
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
                    startWorkDate = newStartWorkDate,
                    updatedAt = now,
                    syncState = "PENDING"
                )
                repository.insertOrUpdateSalarySettings(updated)
                SyncManager.enqueueWorkerSettings(getApplication(), activeUser.value, updated)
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
            recordGuestOperationIfNeeded("leave:${leave.clientUuid}")
            repairSettlementBalancesIfNeeded(repository)
            _userNotice.tryEmit("🏖️ تم حفظ فترة الإجازة بنجاح")
            speakOutText("تم تسجيل الإجازة بنجاح")
        }
    }

    fun endOngoingLeave(leaveId: Int, endDate: Long) {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val leaves = repository.getAllLeavesDirect()
            val target = leaves.find { it.id == leaveId }
            if (target != null) {
                val startMidnight = SalaryCalculationEngine.startOfDayMs(target.startDate)
                val endMidnight = Calendar.getInstance().apply {
                    timeInMillis = endDate
                    set(Calendar.HOUR_OF_DAY, 23)
                    set(Calendar.MINUTE, 59)
                    set(Calendar.SECOND, 59)
                    set(Calendar.MILLISECOND, 999)
                }.timeInMillis
                if (endMidnight < startMidnight) {
                    _userNotice.tryEmit("⚠️ تاريخ انتهاء الإجازة يجب أن يكون في نفس يوم البدء أو بعده")
                    return@launch
                }

                val updated = target.copy(
                    endDate = endMidnight,
                    updatedAt = System.currentTimeMillis(),
                    syncState = "PENDING"
                )
                repository.updateLeave(updated)
                SyncManager.enqueueLeave(getApplication(), activeUser.value, updated)
                repairSettlementBalancesIfNeeded(repository)
                _userNotice.tryEmit("▶️ تم تحديد تاريخ انتهاء الإجازة بنجاح")
                speakOutText("تم تحديث تاريخ انتهاء الإجازة")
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
            repairSettlementBalancesIfNeeded(repository)
            _userNotice.tryEmit("🗑️ تم حذف فترة الإجازة")
        }
    }

    fun updateLeavePeriod(leave: LeaveRecord) {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val updated = leave.copy(updatedAt = System.currentTimeMillis(), syncState = "PENDING")
            repository.updateLeave(updated)
            SyncManager.enqueueLeave(getApplication(), activeUser.value, updated)
            repairSettlementBalancesIfNeeded(repository)
            _userNotice.tryEmit("✏️ تم تحديث فترة الإجازة")
        }
    }

    fun updatePayRestDay(payRestDay: Boolean) {
        _appPreferences.value = com.example.util.AppPreferencesStore.setPayRestDay(getApplication(), payRestDay)
        val msg = if (payRestDay) {
            "تم تفعيل احتساب أجر يوم الراحة"
        } else {
            "تم إيقاف احتساب أجر يوم الراحة (يُخصم كيوم غياب)"
        }
        _userNotice.tryEmit(msg)
    }

    fun reopenAccountClosure(
        closure: com.example.util.AccountClosure,
        reason: String,
        onResult: ((Boolean, String) -> Unit)? = null
    ) {
        viewModelScope.launch {
            val workerKey = com.example.util.EmployeeRegistryManager.resolveSyncKey(
                sharedPrefs,
                activeUser.value?.trim().orEmpty()
            )
            val isLocalOnly = closure.syncState == com.example.util.AccountClosureGuard.SYNC_STATE_LOCAL_ONLY ||
                com.example.util.AccountClosureGuard.isLocalOnlyScope(closure.closedByUserId)
            val outcome = SyncManager.reopenAccountPeriod(
                context = getApplication(),
                workerKey = workerKey,
                closureId = closure.clientUuid,
                reason = reason,
                isLocalOnlyClosure = isLocalOnly
            )
            _userNotice.tryEmit(if (outcome.success) "🔓 ${outcome.message}" else "⚠️ ${outcome.message}")
            onResult?.invoke(outcome.success, outcome.message)
        }
    }

    fun updateAppPreferences(
        voiceEnabled: Boolean,
        dailyReminderEnabled: Boolean,
        dailyReminderHour: Int,
        dailyReminderMinute: Int,
        themeMode: String,
        appLanguage: String,
        payRestDay: Boolean = _appPreferences.value.payRestDay
    ) {
        viewModelScope.launch {
            val savedPrefs = com.example.util.AppPreferencesStore.save(
                context = getApplication(),
                appLanguage = appLanguage,
                themeMode = themeMode,
                voiceEnabled = voiceEnabled,
                payRestDay = payRestDay
            )
            _appPreferences.value = savedPrefs

            SalaryRepository.withSystemWriteAccess {
                val current = repository.getSalarySettingsDirect() ?: SalarySettings()
                val updated = current.copy(
                    voiceEnabled = savedPrefs.voiceEnabled,
                    dailyReminderEnabled = dailyReminderEnabled,
                    dailyReminderHour = dailyReminderHour,
                    dailyReminderMinute = dailyReminderMinute,
                    themeMode = savedPrefs.themeMode,
                    appLanguage = savedPrefs.appLanguage
                )
                repository.insertOrUpdateSalarySettings(updated)
            }

            if (dailyReminderEnabled) {
                ReminderHelper.scheduleDailyReminder(
                    getApplication(),
                    dailyReminderHour,
                    dailyReminderMinute
                )
            } else {
                ReminderHelper.cancelDailyReminder(getApplication())
            }

            if (savedPrefs.voiceEnabled) {
                ttsHelper.speak("تم حفظ إعدادات التطبيق بنجاح")
            }
            _userNotice.tryEmit("✅ تم حفظ إعدادات التطبيق بنجاح")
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
        voiceEnabled: Boolean = false,
        openingBalance: Double = 0.0,
        securityEnabled: Boolean = false,
        securityPin: String = "",
        biometricEnabled: Boolean = false,
        autoAddDailySpending: Boolean = false,
        isSpendingDeductedFromSalary: Boolean = true,
        isWorkPaused: Boolean = false,
        themeMode: String = "SYSTEM",
        appLanguage: String = "ar",
        workMode: String? = null,
        confirmCurrencyChangeWithSettlement: Boolean = false,
        contactPhone: String? = null,
        contactEmail: String? = null,
        employeeNotes: String? = null
    ) {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val current = repository.getSalarySettingsDirect() ?: SalarySettings()
            val resolvedWorkMode = workMode ?: current.workMode
            val resolvedSalary = if (resolvedWorkMode == "PIECE") 0.0 else salary
            val txList = repository.getAllTransactionsDirect()
            val historiesList = repository.getAllSalaryHistoriesDirect()

            val requestedCurrency = currency.trim().ifBlank { current.currency.ifBlank { "ريال يمني" } }
            val hasFinData = SalaryCalculationEngine.hasFinancialTransactionsAffectingCurrency(txList, historiesList)
            val currencyChanged = requestedCurrency != current.currency.trim() && current.currency.isNotBlank()
            val finalCurrency = if (currencyChanged && hasFinData && !confirmCurrencyChangeWithSettlement) {
                _userNotice.tryEmit("⚠️ لا يمكن تغيير عملة حساب به عمليات مالية مسجلة بدون تصفية أو تأكيد؛ تم الإبقاء على (${current.currency}).")
                current.currency
            } else {
                requestedCurrency
            }

            val oldActiveKey = activeUser.value?.trim()?.takeIf { it.isNotBlank() } ?: current.employeeName.trim()
            val targetWorkerForSync = com.example.util.EmployeeRegistryManager.resolveSyncKey(sharedPrefs, oldActiveKey)

            // Check if monthly salary rate changed mid-period after active elapsed work
            var finalOpeningBalance = MoneyUtils.roundMoney2(openingBalance)
            var finalStartDate = startDate
            var finalPriorAbsences = if (resolvedWorkMode == "PIECE") 0 else priorAbsences
            var finalPriorSpendings = priorSpendings
            var finalPriorDraws = priorDraws

            val nowMs = System.currentTimeMillis()
            val hasPriorDaysOrTx = SalaryCalculationEngine.startOfDayMs(current.startWorkDate) < SalaryCalculationEngine.startOfDayMs(nowMs) ||
                txList.any { !it.isDeleted && it.type != "OPENING_BALANCE" && it.type != "SETTLEMENT" }

            if (resolvedWorkMode != "PIECE" && current.workMode != "PIECE" &&
                current.monthlySalary > 0.0 &&
                kotlin.math.abs(resolvedSalary - current.monthlySalary) > 0.01 &&
                startDate == current.startWorkDate && hasPriorDaysOrTx
            ) {
                val existingClosures = repository.getAllClosuresDirect().map { com.example.util.AccountClosure.fromEntity(it) }
                val effectiveCutoffMs = SalaryCalculationEngine.endOfDayMs(nowMs)
                val latestLockedCutoffMs = com.example.util.AccountClosureGuard.latestClosedCutoffMs(existingClosures)
                val isTodayAlreadyLocked = latestLockedCutoffMs != null && effectiveCutoffMs <= latestLockedCutoffMs
                val hasSameOrLaterSettlement = txList.any {
                    !it.isDeleted && it.type == "SETTLEMENT" && SalaryCalculationEngine.endOfDayMs(it.timestamp) >= effectiveCutoffMs
                }

                if (!isTodayAlreadyLocked && !hasSameOrLaterSettlement) {
                    val leaves = repository.getAllLeavesDirect()
                    val schedules = currentWorkSchedules()
                    val shiftSnaps = currentShiftSnapshots(activeUser.value)
                    val startMidnight = SalaryCalculationEngine.startOfDayMs(current.startWorkDate)
                    var effectiveHistories = historiesList
                    if (effectiveHistories.none { !it.isDeleted && SalaryCalculationEngine.startOfDayMs(it.effectiveStartDate) <= startMidnight }) {
                        val prevHist = SalaryHistory(
                            monthlySalary = current.monthlySalary,
                            dailyRate = MoneyUtils.roundMoney2(current.monthlySalary / 30.0),
                            effectiveStartDate = startMidnight,
                            note = "الراتب قبل التعديل"
                        )
                        repository.insertSalaryHistory(prevHist)
                        SyncManager.enqueueSalaryHistory(getApplication(), targetWorkerForSync, prevHist)
                        effectiveHistories = effectiveHistories + prevHist
                    }

                    val plan = SalaryCalculationEngine.computeSettlementPlan(
                        settings = current,
                        txList = txList,
                        salaryHistories = effectiveHistories,
                        leaves = leaves,
                        cutOffDateMs = nowMs,
                        weeklySchedules = schedules,
                        shiftSnapshots = shiftSnaps,
                        payRestDay = _appPreferences.value.payRestDay
                    )
                    val breakdown = SalaryCalculationEngine.calculateWorkerBalanceBreakdownAtCutoff(
                        settings = current,
                        txList = txList,
                        salaryHistories = effectiveHistories,
                        leaves = leaves,
                        cutoffDateMs = nowMs,
                        nowMs = plan.effectiveCutoffMs,
                        weeklySchedules = schedules,
                        shiftSnapshots = shiftSnaps,
                        payRestDay = _appPreferences.value.payRestDay
                    )

                    val cloudAcc = localAccountState.value
                    val isCloudBound = SyncManager.isCloudIdentityConfirmedForClosures(cloudAcc)
                    val closureScope = if (isCloudBound) {
                        cloudAcc!!.localUserId.trim()
                    } else {
                        SyncManager.localGuestClosureScope(getApplication())
                    }
                    val closureUuid = com.example.util.AccountClosureGuard.deterministicClosureUuid(
                        accountScope = closureScope,
                        workerKey = oldActiveKey.ifBlank { "default" },
                        periodStartMs = plan.priorStartMidnightMs,
                        periodEndMs = plan.effectiveCutoffMs
                    )
                    val activePeriodTxs = txList.filter {
                        !it.isDeleted &&
                            it.timestamp >= plan.priorStartMidnightMs &&
                            it.timestamp <= plan.effectiveCutoffMs &&
                            it.type != "SETTLEMENT" &&
                            it.type != "OPENING_BALANCE" &&
                            !(it.type == "ABSENCE" && !it.withSpending && !shiftSnaps.containsKey(it.clientUuid))
                    }
                    val spendingTotal = activePeriodTxs.filter { it.type == "SPENDING" }.sumOf { it.amount }
                    val drawTotal = activePeriodTxs.filter { it.type == "DRAW" }.sumOf { it.amount }
                    val depositTotal = activePeriodTxs.filter { it.type == "DEPOSIT" }.sumOf { it.amount }
                    val closureNote = "تصفية وإقفال حساب وتعديل الراتب إلى ${formatReportAmount(resolvedSalary)} (الراتب السابق: ${formatReportAmount(current.monthlySalary)})"

                    val settlementTx = Transaction(
                        type = "SETTLEMENT",
                        amount = plan.settlementAmount,
                        timestamp = plan.effectiveCutoffMs,
                        voiceText = "🔒 $closureNote",
                        clientUuid = closureUuid,
                        updatedAt = nowMs,
                        syncState = if (isCloudBound) "PENDING" else "SYNCED",
                        lockedClosureUuid = closureUuid
                    )
                    val closure = com.example.util.AccountClosure(
                        clientUuid = closureUuid,
                        workerKey = oldActiveKey.ifBlank { "default" },
                        periodStartMs = plan.priorStartMidnightMs,
                        periodEndMs = plan.effectiveCutoffMs,
                        netBalanceCarriedForward = plan.settlementAmount,
                        earnedTotal = breakdown.totalEarned,
                        spendingTotal = spendingTotal,
                        drawTotal = drawTotal,
                        depositTotal = depositTotal,
                        absenceDeductionTotal = maxOf(0.0, breakdown.totalDeductions - spendingTotal - drawTotal),
                        settlementTxUuid = closureUuid,
                        note = closureNote,
                        closedByUserId = closureScope,
                        closedAtMs = nowMs,
                        updatedAt = nowMs,
                        syncState = if (isCloudBound) "PENDING" else com.example.util.AccountClosureGuard.SYNC_STATE_LOCAL_ONLY,
                        isLocked = true,
                        openingBalance = current.openingBalance,
                        currency = current.currency,
                        workMode = current.workMode
                    )

                    val db = AppDatabase.getDatabaseForUser(getApplication(), activeUser.value)
                    var baselineToEnqueue: Transaction? = null
                    val committed = db.withTransaction {
                        val insertedRowId = db.accountClosureDao().insertIfAbsent(closure.toEntity())
                        if (insertedRowId <= 0L) {
                            return@withTransaction false
                        }
                        plan.openingBaselineTxToInsert?.let { baselineTx ->
                            val baselineUuid = com.example.util.AccountClosureGuard.deterministicOpeningBaselineUuid(
                                accountScope = closureScope,
                                workerKey = oldActiveKey.ifBlank { "default" },
                                periodStartMidnightMs = plan.priorStartMidnightMs
                            )
                            if (txList.none { it.clientUuid == baselineUuid }) {
                                val baselineLocked = baselineTx.copy(
                                    clientUuid = baselineUuid,
                                    lockedClosureUuid = closureUuid
                                )
                                repository.insertTransaction(baselineLocked, allowInternalClosureSettlement = true)
                                baselineToEnqueue = baselineLocked
                            }
                        }
                        repository.insertTransaction(settlementTx, allowInternalClosureSettlement = true)
                        true
                    }

                    if (committed) {
                        if (isCloudBound) {
                            baselineToEnqueue?.let { baselineLocked ->
                                SyncManager.enqueueTransaction(getApplication(), targetWorkerForSync, baselineLocked, countUsage = false)
                            }
                            SyncManager.enqueueAccountClosure(
                                context = getApplication(),
                                user = activeUser.value,
                                closure = closure,
                                isLocalOnly = false
                            )
                        }
                        finalOpeningBalance = plan.settlementAmount
                        finalStartDate = plan.nextPeriodStartMs
                        finalPriorAbsences = 0
                        finalPriorSpendings = 0.0
                        finalPriorDraws = 0.0
                    } else {
                        finalOpeningBalance = current.openingBalance
                        finalStartDate = current.startWorkDate
                    }
                } else {
                    // Already closed or settled through today: do NOT create a duplicate/overlapping settlement
                    finalOpeningBalance = current.openingBalance
                    finalStartDate = current.startWorkDate
                }
            }

            val globalPrefsNow = com.example.util.AppPreferencesStore.load(getApplication<Application>())
            val updated = current.copy(
                monthlySalary = resolvedSalary,
                startWorkDate = finalStartDate,
                currency = finalCurrency,
                standardSpendingAmount = standardSpending,
                priorAbsenceCount = finalPriorAbsences,
                priorSpendingsAmount = finalPriorSpendings,
                priorDrawsAmount = finalPriorDraws,
                dailyReminderEnabled = dailyReminderEnabled,
                dailyReminderHour = dailyReminderHour,
                dailyReminderMinute = dailyReminderMinute,
                employeeName = employeeName,
                voiceEnabled = globalPrefsNow.voiceEnabled,
                openingBalance = finalOpeningBalance,
                securityEnabled = securityEnabled,
                securityPin = "",
                biometricEnabled = biometricEnabled,
                autoAddDailySpending = autoAddDailySpending,
                isSpendingDeductedFromSalary = isSpendingDeductedFromSalary,
                isWorkPaused = isWorkPaused,
                themeMode = globalPrefsNow.themeMode,
                appLanguage = globalPrefsNow.appLanguage,
                workMode = resolvedWorkMode,
                // Employee number is strictly immutable once saved (>= 101)
                employeeNumber = current.employeeNumber,
                contactPhone = contactPhone?.trim() ?: current.contactPhone,
                contactEmail = contactEmail?.trim() ?: current.contactEmail,
                employeeNotes = employeeNotes?.trim() ?: current.employeeNotes,
                updatedAt = System.currentTimeMillis(),
                syncState = "PENDING"
            )
            repository.insertOrUpdateSalarySettings(updated)
            SyncManager.enqueueWorkerSettings(getApplication(), targetWorkerForSync, updated)
            // Keep registered_users, active_user, DB filename, registry number & cloud sync alias in sync when name changes
            val oldName = oldActiveKey.trim()
            val newName = employeeName.trim()
            if (oldName.isNotBlank() && newName.isNotBlank() && !oldName.equals(newName, ignoreCase = true)) {
                renameWorkerInternal(oldName, newName)
            }

            if (resolvedWorkMode != "PIECE" && resolvedSalary > 0.0) {
                val calMidnight = SalaryCalculationEngine.startOfDayMs(finalStartDate)
                val existingSameDay = historiesList.firstOrNull {
                    !it.isDeleted && SalaryCalculationEngine.startOfDayMs(it.effectiveStartDate) == calMidnight
                }
                if (existingSameDay == null || kotlin.math.abs(existingSameDay.monthlySalary - resolvedSalary) > 0.01) {
                    val newHistory = SalaryHistory(
                        id = existingSameDay?.id ?: 0,
                        monthlySalary = resolvedSalary,
                        dailyRate = MoneyUtils.roundMoney2(resolvedSalary / 30.0),
                        effectiveStartDate = calMidnight,
                        note = "تحديث إعدادات الراتب",
                        clientUuid = existingSameDay?.clientUuid ?: UUID.randomUUID().toString(),
                        updatedAt = System.currentTimeMillis(),
                        syncState = "PENDING"
                    )
                    repository.insertSalaryHistory(newHistory)
                    SyncManager.enqueueSalaryHistory(getApplication(), targetWorkerForSync, newHistory)
                }
            }

            // Preserve baseline SpendingHistory and log new rate when standardSpending changes
            if (kotlin.math.abs(standardSpending - current.standardSpendingAmount) > 0.01 && standardSpending > 0.0) {
                val spendingHistoriesList = repository.getAllSpendingHistoriesDirect()
                val startMidnight = SalaryCalculationEngine.startOfDayMs(current.startWorkDate)
                val todayMidnight = SalaryCalculationEngine.startOfDayMs(nowMs)
                if (current.standardSpendingAmount > 0.0 &&
                    spendingHistoriesList.none { !it.isDeleted && SalaryCalculationEngine.startOfDayMs(it.effectiveStartDate) <= startMidnight }
                ) {
                    val prevSpendHist = SpendingHistory(
                        dailyAmount = MoneyUtils.roundMoney2(current.standardSpendingAmount),
                        effectiveStartDate = startMidnight,
                        note = "الصرفية قبل التعديل"
                    )
                    repository.insertSpendingHistory(prevSpendHist)
                    SyncManager.enqueueSpendingHistory(getApplication(), targetWorkerForSync, prevSpendHist)
                }
                val existingSameDaySpend = spendingHistoriesList.firstOrNull {
                    !it.isDeleted && SalaryCalculationEngine.startOfDayMs(it.effectiveStartDate) == todayMidnight
                }
                if (existingSameDaySpend == null || kotlin.math.abs(existingSameDaySpend.dailyAmount - standardSpending) > 0.01) {
                    val newSpendHist = SpendingHistory(
                        id = existingSameDaySpend?.id ?: 0,
                        dailyAmount = MoneyUtils.roundMoney2(standardSpending),
                        effectiveStartDate = todayMidnight,
                        note = "تحديث إعدادات الصرفية",
                        clientUuid = existingSameDaySpend?.clientUuid ?: UUID.randomUUID().toString(),
                        updatedAt = System.currentTimeMillis(),
                        syncState = "PENDING"
                    )
                    repository.insertSpendingHistory(newSpendHist)
                    SyncManager.enqueueSpendingHistory(getApplication(), targetWorkerForSync, newSpendHist)
                }
            }

            // Ensure initial OPENING_BALANCE transaction is recorded if non-zero and no prior settlement/opening exists
            val existingTx = repository.getAllTransactionsDirect()
            val hasOpeningOrSettlement = existingTx.any { !it.isDeleted && (it.type == "OPENING_BALANCE" || it.type == "SETTLEMENT") }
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
            repairSettlementBalancesIfNeeded(repository)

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
            recordGuestOperationIfNeeded("piece:${pieceType.clientUuid}")
            _userNotice.tryEmit("✅ تم إضافة صنف القطعة: $trimmedName")
            speakOutText("تم إضافة صنف $trimmedName بسعر ${ArabicNumbersToWords.convert(unitPrice.toLong())}")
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
            val targetTs = customTimestamp ?: System.currentTimeMillis()
            val closures = repository.getAllClosuresDirect().map { com.example.util.AccountClosure.fromEntity(it) }
            val lockCheck = com.example.util.AccountClosureGuard.canInsertTransactionAt(targetTs, "PIECE_WORK", closures)
            if (lockCheck is com.example.util.ClosureGuardResult.Blocked) {
                _userNotice.tryEmit("🔒 ${lockCheck.messageAr}")
                return@launch
            }
            val totalAmount = MoneyUtils.roundMoney2(quantity * pieceType.unitPrice)
            val qtyDisplay = if (quantity % 1.0 == 0.0) quantity.toInt().toString() else String.format(Locale.US, "%.1f", quantity)
            val autoDesc = "إنتاج $qtyDisplay × ${pieceType.name} (${formatReportAmount(pieceType.unitPrice)} للقطعة)"
            val finalNote = if (!note.isNullOrBlank()) "$autoDesc - ${note.trim()}" else autoDesc
            val tx = Transaction(
                type = "PIECE_WORK",
                amount = totalAmount,
                timestamp = targetTs,
                voiceText = finalNote,
                pieceName = pieceType.name,
                pieceQuantity = quantity,
                pieceUnitPrice = pieceType.unitPrice
            )
            repository.insertTransaction(tx)
            SyncManager.enqueueTransaction(getApplication(), activeUser.value, tx)
            recordGuestOperationIfNeeded("tx:${tx.clientUuid}")

            val currentSettings = repository.getSalarySettingsDirect()
            if (currentSettings != null) {
                val allTxs = repository.getAllTransactionsDirect()
                val histories = repository.getAllSalaryHistoriesDirect()
                val hasSettlements = allTxs.any { !it.isDeleted && it.type == "SETTLEMENT" }
                val adjusted = adjustOpeningBalanceForOldTx(currentSettings, null, tx, histories, hasSettlements)
                if (adjusted != currentSettings) {
                    val syncedAdj = adjusted.copy(updatedAt = System.currentTimeMillis(), syncState = "PENDING")
                    repository.insertOrUpdateSalarySettings(syncedAdj)
                    SyncManager.enqueueWorkerSettings(getApplication(), activeUser.value, syncedAdj)
                }
            }
            repairSettlementBalancesIfNeeded(repository)

            val cur = settings.value?.currency ?: "ريال يمني"
            val amountInWords = ArabicNumbersToWords.convert(totalAmount.toLong())
            val announceText = "تم تسجيل إنتاج $qtyDisplay ${pieceType.name} بمبلغ $amountInWords $cur"
            _userNotice.tryEmit("✅ $announceText")
            speakOutText(announceText)
        }
    }

    // Add Direct Transaction
    fun addTransaction(
        type: String,
        amount: Double,
        audioPath: String? = null,
        text: String? = null,
        customTimestamp: Long? = null,
        withSpending: Boolean = true
    ) {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val targetTs = customTimestamp ?: System.currentTimeMillis()
            val closures = repository.getAllClosuresDirect().map { com.example.util.AccountClosure.fromEntity(it) }
            val lockCheck = com.example.util.AccountClosureGuard.canInsertTransactionAt(targetTs, type, closures)
            if (lockCheck is com.example.util.ClosureGuardResult.Blocked) {
                _userNotice.tryEmit("🔒 ${lockCheck.messageAr}")
                return@launch
            }
            val absDayRes = if (type == "ABSENCE") {
                com.example.util.WorkScheduleResolver.resolveForDay(
                    com.example.util.SalaryCalculationEngine.startOfDayMs(targetTs),
                    currentWorkSchedules()
                )
            } else null
            if (type == "ABSENCE" && absDayRes != null && absDayRes.isHoliday && withSpending) {
                val dayName = com.example.util.WorkScheduleResolver.dayLabelAr(
                    com.example.util.WorkScheduleResolver.dayOfWeekForMs(targetTs)
                )
                _userNotice.tryEmit("🏖️ يوم $dayName عطلة أسبوعية — لا يُحسب غياباً ولا تُخصم مستحقات.")
                return@launch
            }
            val normalizedAmount = if (type == "ABSENCE") amount else MoneyUtils.roundMoney2(amount)
            val tx = Transaction(
                type = type,
                amount = normalizedAmount,
                timestamp = targetTs,
                voiceNotePath = audioPath,
                voiceText = text,
                withSpending = if (type == "ABSENCE") withSpending else true
            )
            repository.insertTransaction(tx)
            SyncManager.enqueueTransaction(getApplication(), activeUser.value, tx)
            recordGuestOperationIfNeeded("tx:${tx.clientUuid}")
            
            val currentSettings = repository.getSalarySettingsDirect()
            if (currentSettings != null) {
                val allTxs = repository.getAllTransactionsDirect()
                val histories = repository.getAllSalaryHistoriesDirect()
                val hasSettlements = allTxs.any { !it.isDeleted && it.type == "SETTLEMENT" }
                val adjusted = adjustOpeningBalanceForOldTx(currentSettings, null, tx, histories, hasSettlements)
                if (adjusted != currentSettings) {
                    val syncedAdj = adjusted.copy(updatedAt = System.currentTimeMillis(), syncState = "PENDING")
                    repository.insertOrUpdateSalarySettings(syncedAdj)
                    SyncManager.enqueueWorkerSettings(getApplication(), activeUser.value, syncedAdj)
                }
            }
            repairSettlementBalancesIfNeeded(repository)
            
            val cur = settings.value?.currency ?: "ريال يمني"
            // Speak confirmation in clean Arabic words
            val amountInWords = ArabicNumbersToWords.convert(amount.toLong())
            val announceText = when (type) {
                "SPENDING" -> "تم تسجيل صرفة بقيمة $amountInWords $cur"
                "DRAW" -> "تم تسجيل سحبية بقيمة $amountInWords $cur"
                "DEPOSIT" -> "تم تسجيل إيداع للحساب بقيمة $amountInWords $cur"
                "ABSENCE" -> {
                    val spendingNote = if (withSpending) " (مع الصرفة)" else " (بدون صرفة - لا يؤثر على الحساب)"
                    if (amount >= 12.0 || amount <= 0.0) {
                        "تم تسجيل غياب يوم كامل$spendingNote"
                    } else {
                        val hrsDesc = AbsenceUtils.formatAbsenceHoursDescription(amount)
                        "تم تسجيل غياب لمدة $hrsDesc$spendingNote"
                    }
                }
                else -> "تم تسجيل عملية جديدة"
            }
            _userNotice.tryEmit("✅ $announceText")
            speakOutText(announceText)
        }
    }

    /**
     * Records absence for one or more user-defined shifts on [dayTimestampMs]:
     * - Freezes an immutable ShiftAbsenceSnapshot per shift so later shift edits/deletions NEVER alter history.
     * - Deducts shift salary ALWAYS regardless of [withSpending] («بدون صرفة» suppresses ONLY spending, NOT salary deduction).
     * - Prevents duplicate shift absence for (worker + day + shiftUuid) or full-day conflict.
     * - Strictly prevents recording unreceived spending as received in inside-salary mode.
     */
    fun addShiftAbsenceTransactions(
        shiftUuids: List<String>,
        dayTimestampMs: Long,
        note: String? = null,
        withSpending: Boolean = true
    ) {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val uniqueShiftIds = shiftUuids.map { it.trim() }.filter { it.isNotBlank() }.distinct()
            if (uniqueShiftIds.isEmpty()) {
                _userNotice.tryEmit("⚠️ يرجى اختيار وردية واحدة على الأقل.")
                return@launch
            }
            val closures = repository.getAllClosuresDirect().map { com.example.util.AccountClosure.fromEntity(it) }
            val lockCheck = com.example.util.AccountClosureGuard.canInsertTransactionAt(dayTimestampMs, "ABSENCE", closures)
            if (lockCheck is com.example.util.ClosureGuardResult.Blocked) {
                _userNotice.tryEmit("🔒 ${lockCheck.messageAr}")
                return@launch
            }
            val leaves = repository.getAllLeavesDirect()
            val dayMidnight = SalaryCalculationEngine.startOfDayMs(dayTimestampMs)
            if (LeaveUtils.isDayInLeave(dayMidnight, leaves)) {
                _userNotice.tryEmit("🏖️ هذا اليوم ضمن إجازة رسمية — لا يُسجل كغياب وردية.")
                return@launch
            }
            val allActiveShiftsForDay = com.example.util.ShiftCalculator.activeShiftsForDay(dayMidnight, currentWorkShifts())
            val selectedShifts = allActiveShiftsForDay.filter { it.shiftUuid in uniqueShiftIds }
            if (selectedShifts.isEmpty()) {
                _userNotice.tryEmit("⚠️ لا توجد ورديات مفعّلة مطابقة لهذا اليوم.")
                return@launch
            }
            val existingTxs = repository.getAllTransactionsDirect()
            val existingSnaps = currentShiftSnapshots()
            for (shift in selectedShifts) {
                when (val conflict = com.example.util.ShiftCalculator.checkDuplicateShiftAbsence(dayMidnight, shift.shiftUuid, shift.name, existingTxs, existingSnaps)) {
                    is com.example.util.ShiftAbsenceConflict.DuplicateShift -> {
                        _userNotice.tryEmit("⚠️ تم تسجيل غياب وردية «${conflict.shiftName}» مسبقاً في هذا التاريخ.")
                        return@launch
                    }
                    is com.example.util.ShiftAbsenceConflict.FullDayAlreadyRecorded -> {
                        _userNotice.tryEmit("⚠️ يوجد غياب يوم كامل مسجل مسبقاً في هذا التاريخ — لا يمكن تكرار غياب وردية «${conflict.shiftName}».")
                        return@launch
                    }
                    else -> Unit
                }
            }

            val currentSettings = repository.getSalarySettingsDirect() ?: SalarySettings()
            val salaryHistories = repository.getAllSalaryHistoriesDirect()
            val spendingHistories = repository.getAllSpendingHistoriesDirect()
            val dailyRate = SalaryCalculationEngine.resolveDailyRateForDay(dayMidnight, currentSettings, salaryHistories)
            val dailySpending = SalaryCalculationEngine.resolveSpendingAmountForDay(dayMidnight, currentSettings, spendingHistories)
            val distMode = currentShiftDistributionMode()
            val isFullDaySelection = selectedShifts.size == allActiveShiftsForDay.size
            val workerKey = activeUser.value

            val addedNames = mutableListOf<String>()
            var totalSalaryDeducted = 0.0
            for (shift in selectedShifts) {
                val txUuid = UUID.randomUUID().toString()
                val snapshot = com.example.util.ShiftCalculator.buildSnapshot(
                    txClientUuid = txUuid,
                    dayMs = dayMidnight,
                    shift = shift,
                    dayActiveShifts = allActiveShiftsForDay,
                    distributionMode = distMode,
                    dailyRateForDay = dailyRate,
                    dailySpendingForDay = dailySpending,
                    withSpending = withSpending,
                    isSpendingDeductedFromSalary = currentSettings.isSpendingDeductedFromSalary,
                    isFullDayFromShifts = isFullDaySelection
                )
                val shiftTag = com.example.util.ShiftCalculator.formatShiftTag(snapshot)
                val combinedNote = listOfNotNull(note?.trim()?.takeIf { it.isNotBlank() }, shiftTag).joinToString(" • ")
                val tx = Transaction(
                    type = "ABSENCE",
                    amount = shift.durationHours,
                    timestamp = dayTimestampMs,
                    voiceText = combinedNote,
                    clientUuid = txUuid,
                    withSpending = withSpending
                )
                repository.insertTransaction(tx)
                com.example.util.LocalShiftSnapshotStore.put(sharedPrefs, workerKey, snapshot)
                SyncManager.enqueueTransaction(getApplication(), workerKey, tx)
                recordGuestOperationIfNeeded("tx:${tx.clientUuid}")
                addedNames.add(shift.name)
                totalSalaryDeducted += snapshot.salaryDeductionAmount

                val allTxsNow = repository.getAllTransactionsDirect()
                val latestSettings = repository.getSalarySettingsDirect()
                if (latestSettings != null) {
                    val hasSettlements = allTxsNow.any { !it.isDeleted && it.type == "SETTLEMENT" }
                    val adjusted = adjustOpeningBalanceForOldTx(latestSettings, null, tx, salaryHistories, hasSettlements)
                    if (adjusted != latestSettings) {
                        val syncedAdj = adjusted.copy(updatedAt = System.currentTimeMillis(), syncState = "PENDING")
                        repository.insertOrUpdateSalarySettings(syncedAdj)
                        SyncManager.enqueueWorkerSettings(getApplication(), workerKey, syncedAdj)
                    }
                }
            }
            _activeShiftSnapshots.value = com.example.util.LocalShiftSnapshotStore.loadAll(sharedPrefs, workerKey)
            repairSettlementBalancesIfNeeded(repository)

            val cur = currentSettings.currency.ifBlank { "ريال" }
            val spendingModeDesc = when {
                !withSpending -> "بدون صرفة (تم خصم راتب الوردية فقط)"
                !currentSettings.isSpendingDeductedFromSalary -> "مع الصرفة (خارج الراتب)"
                else -> "مع الصرفة (داخل الراتب — لا تُسجل كمستلمة)"
            }
            val msg = "تم تسجيل غياب: ${addedNames.joinToString("، ")} • خصم الراتب: ${formatReportAmount(totalSalaryDeducted)} $cur • $spendingModeDesc"
            _userNotice.tryEmit("✅ $msg")
            speakOutText("تم تسجيل غياب ${addedNames.joinToString(" و ")}")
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
                _errorMessage.value = AppErrorFormatter.withCode("عذراً، لم أستطع فهم المبلغ أو العملية", "VOICE-PARSE-FAIL")
                speakOutText("عذراً، لم أفهم العملية. يرجى تكرار التسجيل بصوت واضح")
            }
        }
    }

    // Voice Notes Player / Recorder
    fun startVoiceRecordingForCommand() {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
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
        refreshCurrentDayIfChanged()
        val m = metrics.value
        val s = settings.value ?: SalarySettings()
        val cur = s.currency
        
        val earnedStr = ArabicNumbersToWords.convert(m.accumulatedEarned.toLong())
        val pendingWords = ArabicNumbersToWords.convert(m.todayPendingEarned.toLong())
        val spendingsStr = ArabicNumbersToWords.convert(m.totalSpendings.toLong())
        val drawsStr = ArabicNumbersToWords.convert(m.totalDraws.toLong())
        
        val balanceSpeech = when {
            m.netBalance > 0.001 -> "لديك في حسابك صافي متبقي لك في ذمة صاحب العمل قدره ${ArabicNumbersToWords.convert(m.netBalance.toLong())} $cur"
            m.netBalance < -0.001 -> "عليك سلف ومسحوبات مستحقة السداد قدرها ${ArabicNumbersToWords.convert(kotlin.math.abs(m.netBalance.toLong()))} $cur"
            else -> "حسابك مصفر ومتطابق تماماً بدون أي متبقي"
        }
        
        val openingStr = if (kotlin.math.abs(s.openingBalance) > 0.001) {
            val opWords = ArabicNumbersToWords.convert(kotlin.math.abs(s.openingBalance.toLong()))
            if (s.openingBalance > 0) "برصيد افتتاحي سابق لك قدره $opWords $cur. " else "برصيد افتتاحي سابق عليك كمسحوبات قدره $opWords $cur. "
        } else {
            ""
        }
        val pendingStr = if (m.todayPendingEarned > 0.001) {
            "ومستحقات اليوم المعلّقة غير المرحّلة هي $pendingWords $cur وتُرحّل تلقائياً بداية اليوم التالي. "
        } else ""
        
        val text = if (s.workMode == "PIECE") {
            val piecesWords = ArabicNumbersToWords.convert(m.totalPiecesProduced.toLong())
            "$balanceSpeech. ${openingStr}ومستحقاتك المتراكمة من الشغل بالقطعة للأيام السابقة هي $earnedStr $cur بإجمالي $piecesWords قطعة. ${pendingStr}وإجمالي مصروفاتك هو $spendingsStr $cur. وإجمالي سحبياتك وسلفياتك هي $drawsStr $cur."
        } else {
            val absenceCountText = if (m.absenceCount % 1.0 == 0.0) {
                ArabicNumbersToWords.convert(m.absenceCount.toLong()) + " أيام"
            } else {
                String.format(Locale.US, "%.1f", m.absenceCount) + " أيام"
            }
            "$balanceSpeech. ${openingStr}ومستحقاتك المتراكمة للأيام السابقة هي $earnedStr $cur. ${pendingStr}وإجمالي مصروفاتك هو $spendingsStr $cur. وإجمالي سحبياتك وسلفياتك هي $drawsStr $cur. وغبت $absenceCountText."
        }
        speakOutText(text)
    }

    fun speakOutText(text: String) {
        if (com.example.util.AppPreferencesStore.isVoiceEnabled(getApplication<Application>())) {
            val cleanForTts = AppErrorFormatter.stripCode(text)
            if (cleanForTts.isNotBlank()) {
                ttsHelper.speak(cleanForTts)
            }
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
            val closures = repository.getAllClosuresDirect().map { com.example.util.AccountClosure.fromEntity(it) }
            val lockCheck = com.example.util.AccountClosureGuard.canMutateTransaction(tx, null, closures)
            if (lockCheck is com.example.util.ClosureGuardResult.Blocked) {
                _userNotice.tryEmit("🔒 ${lockCheck.messageAr}")
                return@launch
            }
            if (tx.type == "SPENDING") {
                val cal = Calendar.getInstance().apply {
                    timeInMillis = tx.timestamp
                }
                val sdf = SimpleDateFormat("yyyy-MM-dd", Locale.ENGLISH)
                val dateStr = sdf.format(cal.time)
                saveDeletedSpendingDate(activeUser.value, dateStr)
            }

            repository.deleteTransaction(tx)
            if (tx.type == "ABSENCE") {
                com.example.util.LocalShiftSnapshotStore.remove(sharedPrefs, activeUser.value, tx.clientUuid)
                _activeShiftSnapshots.value = com.example.util.LocalShiftSnapshotStore.loadAll(sharedPrefs, activeUser.value)
            }
            SyncManager.enqueueTransaction(getApplication(), activeUser.value, tx, "DELETE")
            
            val currentSettings = repository.getSalarySettingsDirect()
            if (currentSettings != null) {
                val allTxs = repository.getAllTransactionsDirect()
                val histories = repository.getAllSalaryHistoriesDirect()
                val hasSettlements = allTxs.any { !it.isDeleted && it.type == "SETTLEMENT" }
                val adjusted = adjustOpeningBalanceForOldTx(currentSettings, tx, null, histories, hasSettlements)
                if (adjusted != currentSettings) {
                    val syncedAdj = adjusted.copy(updatedAt = System.currentTimeMillis(), syncState = "PENDING")
                    repository.insertOrUpdateSalarySettings(syncedAdj)
                    SyncManager.enqueueWorkerSettings(getApplication(), activeUser.value, syncedAdj)
                }
            }
            repairSettlementBalancesIfNeeded(repository)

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
            val closures = repository.getAllClosuresDirect().map { com.example.util.AccountClosure.fromEntity(it) }
            val targetCheck = if (oldTx != null) {
                com.example.util.AccountClosureGuard.canMutateTransaction(oldTx, tx.timestamp, closures)
            } else {
                com.example.util.AccountClosureGuard.canMutateTransaction(tx, tx.timestamp, closures)
            }
            if (targetCheck is com.example.util.ClosureGuardResult.Blocked) {
                _userNotice.tryEmit("🔒 ${targetCheck.messageAr}")
                return@launch
            }
            val updatedTx = tx.copy(
                amount = if (tx.type == "ABSENCE") tx.amount else MoneyUtils.roundMoney2(tx.amount),
                updatedAt = System.currentTimeMillis(),
                syncState = "PENDING"
            )
            repository.insertTransaction(updatedTx)
            if (updatedTx.type == "ABSENCE") {
                val existingSnap = com.example.util.LocalShiftSnapshotStore.loadAll(sharedPrefs, activeUser.value)[updatedTx.clientUuid]
                if (existingSnap != null) {
                    val updatedSnap = existingSnap.copy(
                        withSpending = updatedTx.withSpending,
                        externalSpendingCharge = if (updatedTx.withSpending && !existingSnap.isSpendingDeductedFromSalary) {
                            existingSnap.shiftSpendingAmount
                        } else {
                            0.0
                        }
                    )
                    com.example.util.LocalShiftSnapshotStore.put(sharedPrefs, activeUser.value, updatedSnap)
                    _activeShiftSnapshots.value = com.example.util.LocalShiftSnapshotStore.loadAll(sharedPrefs, activeUser.value)
                }
            }
            SyncManager.enqueueTransaction(getApplication(), activeUser.value, updatedTx)

            val currentSettings = repository.getSalarySettingsDirect()
            if (currentSettings != null && oldTx != null) {
                val histories = repository.getAllSalaryHistoriesDirect()
                val hasSettlements = oldTxList.any { !it.isDeleted && it.type == "SETTLEMENT" }
                val adjusted = adjustOpeningBalanceForOldTx(currentSettings, oldTx, updatedTx, histories, hasSettlements)
                if (adjusted != currentSettings) {
                    val syncedAdj = adjusted.copy(updatedAt = System.currentTimeMillis(), syncState = "PENDING")
                    repository.insertOrUpdateSalarySettings(syncedAdj)
                    SyncManager.enqueueWorkerSettings(getApplication(), activeUser.value, syncedAdj)
                }
            }
            repairSettlementBalancesIfNeeded(repository)

            _userNotice.tryEmit("✏️ تم تحديث العملية بنجاح")
            speakOutText("تم تحديث العملية بنجاح")
        }
    }

    fun resetAllData() {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val user = activeUser.value
            val currentSettings = repository.getSalarySettingsDirect()
            val existingTxs = repository.getAllTransactionsDirect()
            val existingPieces = repository.getAllPieceTypesDirect()
            val existingHistories = repository.getAllSalaryHistoriesDirect()
            val existingSpendingHistories = repository.getAllSpendingHistoriesDirect()
            val existingLeaves = repository.getAllLeavesDirect()

            existingTxs.forEach { tx ->
                SyncManager.enqueueTransaction(getApplication(), user, tx, "DELETE")
            }
            existingPieces.forEach { pt ->
                SyncManager.enqueuePieceType(getApplication(), user, pt, "DELETE")
            }
            existingHistories.forEach { sh ->
                SyncManager.enqueueSalaryHistory(getApplication(), user, sh, "DELETE")
            }
            existingSpendingHistories.forEach { sp ->
                SyncManager.enqueueSpendingHistory(getApplication(), user, sp, "DELETE")
            }
            existingLeaves.forEach { lv ->
                SyncManager.enqueueLeave(getApplication(), user, lv, "DELETE")
            }

            sharedPrefs.edit().remove("deleted_spending_dates_${user ?: "default"}").apply()
            repository.deleteAllTransactions()
            repository.deleteAllPieceTypes()
            repository.deleteAllSalaryHistories()
            repository.deleteAllSpendingHistories()
            repository.deleteAllLeaves()

            val globalPrefsNow = com.example.util.AppPreferencesStore.load(getApplication<Application>())
            val resetSettings = SalarySettings(
                id = 1,
                employeeName = currentSettings?.employeeName?.takeIf { it.isNotBlank() } ?: user.orEmpty(),
                currency = currentSettings?.currency?.takeIf { it.isNotBlank() } ?: "ريال يمني",
                workMode = currentSettings?.workMode ?: "MONTHLY",
                themeMode = globalPrefsNow.themeMode,
                appLanguage = globalPrefsNow.appLanguage,
                voiceEnabled = globalPrefsNow.voiceEnabled,
                updatedAt = System.currentTimeMillis(),
                syncState = "PENDING"
            )
            repository.insertOrUpdateSalarySettings(resetSettings)
            SyncManager.enqueueWorkerSettings(getApplication(), user, resetSettings)
            speakOutText("تم تصفير جميع البيانات والبدء من جديد")
        }
    }

    fun getReportText(): String {
        val m = metrics.value
        val s = settings.value ?: SalarySettings()
        val cur = s.currency
        val sdf = SimpleDateFormat("yyyy/MM/dd", Locale.US)
        val startDateStr = sdf.format(Date(s.startWorkDate))

        val actualWorkedDays = m.workedDays
        val avgSpendingPerDay = if (actualWorkedDays > 0) m.totalSpendings / actualWorkedDays else 0.0
        val avgDrawsPerDay = if (actualWorkedDays > 0) m.totalDraws / actualWorkedDays else 0.0
        val dailySalaryRate = m.dailyRate
        val employeeName = if (s.employeeName.isBlank()) "العامل" else s.employeeName

        val openingBalanceLine = if (kotlin.math.abs(s.openingBalance) > 0.001) {
            "\n            💰 رصيد افتتاحي (حساب سابق): ${formatReportAmount(s.openingBalance)} $cur"
        } else ""

        if (s.workMode == "PIECE") {
            val totalPiecesStr = if (m.totalPiecesProduced % 1.0 == 0.0) m.totalPiecesProduced.toLong().toString() else String.format(Locale.US, "%.1f", m.totalPiecesProduced)
            return """
            📊 *تقرير الحساب المالي (نظام القطعة) للموظف: $employeeName* 📊
            
            📅 تاريخ بدء العمل: $startDateStr
            ✂️ نظام الحساب: بالقطعة (حسب الإنتاج)
            💰 المستحقات المتراكمة (أيام سابقة): ${formatReportAmount(m.accumulatedEarned)} $cur
            ⏳ مستحقات اليوم المعلّقة (تُرحّل غداً): ${formatReportAmount(m.todayPendingEarned)} $cur$openingBalanceLine
            🧵 إجمالي القطع المنتجة: $totalPiecesStr قطعة
            🛠️ أيام الإنتاج المسجلة: ${actualWorkedDays.toInt()} أيام
            
            ------------------------
            💸 *التفاصيل المالية:*
            🍔 إجمالي المصروفات اليومية: ${formatReportAmount(m.totalSpendings)} $cur${if (!s.isSpendingDeductedFromSalary) " (مستبعدة من الخصم)" else ""}
            💸 إجمالي السحبيات (سلفيات): ${formatReportAmount(m.totalDraws)} $cur
            
            ========================
            ${when {
                m.netBalance > 0.001 -> "💵 *المبلغ المتبقي الصافي له: ${formatReportAmount(m.netBalance)} $cur*"
                m.netBalance < -0.001 -> "⚠️ *المبلغ المطلوب سداده عليه (سلف ومسحوبات فائضة): ${formatReportAmount(kotlin.math.abs(m.netBalance))} $cur*"
                else -> "⚖️ *الحساب مصفر ومتطابق تماماً (0 $cur)*"
            }}
            ========================
            
            تم التصدير بواسطة تطبيق حساب العامل الذكي 📱
        """.trimIndent()
        }

        val absenceStr = if (m.absenceCount % 1.0 == 0.0) m.absenceCount.toInt().toString() else String.format(Locale.US, "%.1f", m.absenceCount)
        val workedDaysStr = if (actualWorkedDays % 1.0 == 0.0) actualWorkedDays.toInt().toString() else String.format(Locale.US, "%.1f", actualWorkedDays)

        return """
            📊 *تقرير الحساب المالي للموظف: $employeeName* 📊
            
            📅 تاريخ بدء العمل: $startDateStr
            💵 الراتب الشهري الأساسي: ${formatReportAmount(s.monthlySalary)} $cur
            💰 المستحقات المتراكمة (أيام سابقة): ${formatReportAmount(m.accumulatedEarned)} $cur
            ⏳ مستحقات اليوم المعلّقة (تُرحّل غداً): ${formatReportAmount(m.todayPendingEarned)} $cur$openingBalanceLine
            
            📅 إجمالي أيام المنقضية: ${m.elapsedDays} أيام
            ❌ غيابات غير مدفوعة: $absenceStr أيام
            🛠️ أيام الشغل الفعلية: $workedDaysStr أيام
            
            ------------------------
            💸 *التفاصيل لأيام الشغل كامل:*
            🍔 إجمالي المصروفات اليومية: ${formatReportAmount(m.totalSpendings)} $cur${if (!s.isSpendingDeductedFromSalary) " (مستبعدة من الخصم)" else ""}
            💸 إجمالي السحبيات (سلفيات): ${formatReportAmount(m.totalDraws)} $cur
            
            ------------------------
            📅 *التفاصيل لليوم الواحد:*
            💵 مستحق الراتب لليوم الواحد: ${formatReportAmount(dailySalaryRate)} $cur
            🍔 متوسط الصرفيات لليوم الواحد: ${formatReportAmount(avgSpendingPerDay)} $cur
            💸 متوسط السحبيات لليوم الواحد: ${formatReportAmount(avgDrawsPerDay)} $cur
            
            ========================
            ${when {
                m.netBalance > 0.001 -> "💵 *المبلغ المتبقي الصافي له: ${formatReportAmount(m.netBalance)} $cur*"
                m.netBalance < -0.001 -> "⚠️ *المبلغ المطلوب سداده عليه (سلف ومسحوبات فائضة): ${formatReportAmount(kotlin.math.abs(m.netBalance))} $cur*"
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
        val acc = SyncManager.getAccountDirect(getApplication())
        if (acc != null && !SyncManager.canPerformWriteOperation(getApplication(), acc)) return@withContext
        autoAddMutex.withLock {
            try {
                val allTxIncludingDeleted = uDb.transactionDao().getAllTransactionsIncludingDeletedDirect()
                val txList = allTxIncludingDeleted.filter { !it.isDeleted }
                val leaves = uDb.leaveDao().getAllLeavesDirect()
                val spendingHistories = uDb.spendingHistoryDao().getAllSpendingHistoriesDirect()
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
                
                val existingSpendingDays = allTxIncludingDeleted.filter { it.type == "SPENDING" }.map { tx ->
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
                        val baseDaySpending = SalaryCalculationEngine.resolveSpendingAmountForDay(
                            dayMidnightMs = dayMidnight,
                            settings = settings,
                            spendingHistories = spendingHistories
                        )
                        val daySnaps = com.example.util.LocalShiftSnapshotStore.loadAll(sharedPrefs, workerName)
                        val daySpendingAmount = com.example.util.ShiftCalculator.adjustedAutoDailySpendingForDay(
                            dayMidnightMs = dayMidnight,
                            baseDailySpending = baseDaySpending,
                            isSpendingDeductedFromSalary = settings.isSpendingDeductedFromSalary,
                            dayAbsTxs = txList,
                            snapshots = daySnaps
                        )
                        if (daySpendingAmount > 0.0) {
                            listToInsert.add(
                                Transaction(
                                    type = "SPENDING",
                                    amount = MoneyUtils.roundMoney2(daySpendingAmount),
                                    timestamp = dayMidnight + 12 * 60 * 60 * 1000, // ظهراً
                                    voiceText = if (daySpendingAmount < baseDaySpending - 0.01) {
                                        "صرفة تلقائية (بعد استبعاد الورديات الغائب عنها) 🤖"
                                    } else {
                                        "صرفة يومية تلقائية 🤖"
                                    }
                                )
                            )
                        }
                    }
                    calStart.add(Calendar.DAY_OF_YEAR, 1)
                    daysAdded++
                }

                if (listToInsert.isNotEmpty()) {
                    for (tx in listToInsert) {
                        uDb.transactionDao().insertTransaction(tx)
                        SyncManager.enqueueTransaction(getApplication(), workerName, tx)
                    }
                    if (workerName == activeUser.value && com.example.util.AppPreferencesStore.isVoiceEnabled(getApplication<Application>())) {
                        speakOutText("تمت إضافة الصرفيات التلقائية المتأخرة")
                    }
                }
            } catch (e: Throwable) {
                Log.e("SalaryViewModel", "Error auto-adding spendings for $workerName", e)
            }
        }
    }

    private fun autoAddDailySpendingsIfEnabled(settings: SalarySettings) {
        if (_isBackupRestoreBusy.value || BackupManager.isOperationInProgress()) return
        viewModelScope.launch(Dispatchers.IO) {
            if (_isBackupRestoreBusy.value || BackupManager.isOperationInProgress()) return@launch
            try {
                val user = activeUser.value
                if (user != null) {
                    val uDb = AppDatabase.getDatabaseForUser(getApplication(), user)
                    syncAutoDailySpendingsForWorker(user, uDb, settings)
                }
            } catch (t: Throwable) {
                Log.e("SalaryViewModel", "Error launching auto-add spendings", t)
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
                    connection.setRequestProperty("User-Agent", "AndroidSalaryApp/${BuildConfig.VERSION_NAME}")

                    lastResponseCode = connection.responseCode
                    if (lastResponseCode == 200) {
                        val text = connection.inputStream.bufferedReader().use { it.readText() }
                        val json = org.json.JSONObject(text)
                        
                        val versionCode = if (json.has("versionCode")) {
                            json.optInt("versionCode", json.optString("versionCode", BuildConfig.VERSION_CODE.toString()).toIntOrNull() ?: BuildConfig.VERSION_CODE)
                        } else {
                            json.optInt("version_code", BuildConfig.VERSION_CODE)
                        }
                        
                        val versionName = json.optString("versionName", json.optString("version_name", BuildConfig.VERSION_NAME))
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
                                _userNotice.tryEmit("✅ أنت تستخدم أحدث إصدار من التطبيق (v${BuildConfig.VERSION_NAME})")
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
                        _userNotice.tryEmit(
                            AppErrorFormatter.withCode(
                                "⚠️ تعذر العثور على ملف التحديث في السيرفر (كود $lastResponseCode)",
                                AppErrorFormatter.httpCode("UPDATE", lastResponseCode)
                            )
                        )
                    } else {
                        _userNotice.tryEmit(
                            AppErrorFormatter.withCode(
                                "⚠️ تعذر الاتصال بسيرفر التحديثات. يرجى التأكد من توفر الإنترنت",
                                "UPDATE-NET"
                            )
                        )
                    }
                }
            }
        }
    }

    private fun isRemoteVersionNewer(remoteCode: Int, remoteName: String): Boolean {
        val currentCode = BuildConfig.VERSION_CODE
        val currentName = BuildConfig.VERSION_NAME

        if (remoteCode > currentCode && remoteCode >= 100) {
            return true
        }

        // Compare semantic version names (e.g. "1.3.3" vs "1.4.0")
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
            put("securityPin", "")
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
                put("withSpending", tx.withSpending)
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

        val salaryHistoriesArray = JSONArray()
        for (sh in repository.getAllSalaryHistoriesDirect()) {
            salaryHistoriesArray.put(
                JSONObject().apply {
                    put("clientUuid", sh.clientUuid)
                    put("monthlySalary", sh.monthlySalary)
                    put("dailyRate", sh.dailyRate)
                    put("effectiveStartDate", sh.effectiveStartDate)
                    put("note", sh.note)
                    put("updatedAt", sh.updatedAt)
                }
            )
        }

        val spendingHistoriesArray = JSONArray()
        for (sp in repository.getAllSpendingHistoriesDirect()) {
            spendingHistoriesArray.put(
                JSONObject().apply {
                    put("clientUuid", sp.clientUuid)
                    put("dailyAmount", sp.dailyAmount)
                    put("effectiveStartDate", sp.effectiveStartDate)
                    put("note", sp.note)
                    put("updatedAt", sp.updatedAt)
                }
            )
        }

        val root = JSONObject().apply {
            put("version", 2)
            put("appName", "SmartWorkerAccount")
            put("exportDate", System.currentTimeMillis())
            put("settings", settingsObj)
            put("transactions", txArray)
            put("pieceTypes", pieceArray)
            put("salaryHistories", salaryHistoriesArray)
            put("spendingHistories", spendingHistoriesArray)
        }

        root.toString(2)
    }

    suspend fun restoreBackupJson(jsonString: String): Boolean = withContext(Dispatchers.IO) {
        try {
            if (!enforceWriteAccess()) return@withContext false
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

                val importedLegacyPin = sObj.optString("securityPin", "").trim()
                val importedSecEnabled = sObj.optBoolean("securityEnabled", false)
                val importedBioEnabled = sObj.optBoolean("biometricEnabled", false)
                val localGlobalPrefs = com.example.util.AppPreferencesStore.load(getApplication<Application>())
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
                    voiceEnabled = localGlobalPrefs.voiceEnabled,
                    openingBalance = sObj.optDouble("openingBalance", 0.0),
                    securityEnabled = importedSecEnabled,
                    securityPin = "",
                    biometricEnabled = importedBioEnabled,
                    autoAddDailySpending = sObj.optBoolean("autoAddDailySpending", false),
                    isSpendingDeductedFromSalary = sObj.optBoolean("isSpendingDeductedFromSalary", true),
                    themeMode = localGlobalPrefs.themeMode,
                    appLanguage = localGlobalPrefs.appLanguage,
                    workMode = sObj.optString("workMode", "MONTHLY")
                )
                targetRepo.insertOrUpdateSalarySettings(restoredSettings)
                if (importedSecEnabled && importedLegacyPin.length >= 4 && !appSecurityState.value.hasPinSet) {
                    updateAppSecurity(true, importedLegacyPin, importedBioEnabled)
                }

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
                            pieceUnitPrice = obj.optDouble("pieceUnitPrice", 0.0),
                            withSpending = obj.optBoolean("withSpending", true)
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

                if (root.has("salaryHistories")) {
                    val shArr = root.getJSONArray("salaryHistories")
                    targetRepo.deleteAllSalaryHistories()
                    for (i in 0 until shArr.length()) {
                        val obj = shArr.getJSONObject(i)
                        val monthly = obj.optDouble("monthlySalary", 0.0)
                        if (monthly > 0.0) {
                            targetRepo.insertSalaryHistory(
                                SalaryHistory(
                                    id = 0,
                                    monthlySalary = monthly,
                                    dailyRate = obj.optDouble("dailyRate", monthly / 30.0),
                                    effectiveStartDate = obj.optLong("effectiveStartDate", restoredSettings.startWorkDate),
                                    note = obj.optString("note", ""),
                                    clientUuid = obj.optString("clientUuid", "").trim().ifBlank { UUID.randomUUID().toString() },
                                    updatedAt = obj.optLong("updatedAt", System.currentTimeMillis()),
                                    syncState = "PENDING"
                                )
                            )
                        }
                    }
                }

                if (root.has("spendingHistories")) {
                    val sphArr = root.getJSONArray("spendingHistories")
                    targetRepo.deleteAllSpendingHistories()
                    for (i in 0 until sphArr.length()) {
                        val obj = sphArr.getJSONObject(i)
                        val amount = obj.optDouble("dailyAmount", 0.0)
                        if (amount > 0.0) {
                            targetRepo.insertSpendingHistory(
                                SpendingHistory(
                                    id = 0,
                                    dailyAmount = amount,
                                    effectiveStartDate = obj.optLong("effectiveStartDate", restoredSettings.startWorkDate),
                                    note = obj.optString("note", ""),
                                    clientUuid = obj.optString("clientUuid", "").trim().ifBlank { UUID.randomUUID().toString() },
                                    updatedAt = obj.optLong("updatedAt", System.currentTimeMillis()),
                                    syncState = "PENDING"
                                )
                            )
                        }
                    }
                }
            }

            val restoredMsg = when (
                val r = com.example.util.MessageTemplateCatalog.render(
                    com.example.util.MessageTemplateId.BACKUP_RESTORED,
                    mapOf(
                        "WORKERS_COUNT" to "1",
                        "OPERATIONS_COUNT" to "—",
                        "DATE" to com.example.util.MessageTemplateCatalog.formatDateArabic(System.currentTimeMillis())
                    )
                )
            ) {
                is com.example.util.MessageRenderResult.Success -> r.message.body
                else -> "✅ تم استعادة النسخة الاحتياطية بنجاح لـ ($targetName)!"
            }
            _userNotice.tryEmit(restoredMsg)
            true
        } catch (e: Exception) {
            Log.e("SalaryViewModel", "Error restoring backup JSON", e)
            val errReason = AppErrorFormatter.withCode(
                "صيغة الملف غير صحيحة.",
                AppErrorFormatter.exceptionCode("RESTORE-JSON", e)
            )
            val failMsg = when (
                val r = com.example.util.MessageTemplateCatalog.render(
                    com.example.util.MessageTemplateId.BACKUP_RESTORE_FAILED,
                    mapOf(
                        "REASON" to errReason,
                        "DATE" to com.example.util.MessageTemplateCatalog.formatDateArabic(System.currentTimeMillis())
                    )
                )
            ) {
                is com.example.util.MessageRenderResult.Success -> r.message.body
                else -> "❌ فشلت استعادة النسخة الاحتياطية. $errReason"
            }
            _userNotice.tryEmit(failMsg)
            false
        }
    }

    fun addCustomCurrency(name: String, symbol: String, flag: String = "💱") {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val trimmedName = name.trim()
            val trimmedSymbol = symbol.trim().ifEmpty { trimmedName }
            if (trimmedName.isNotEmpty()) {
                val id = "CUSTOM_${System.currentTimeMillis()}"
                val item = CurrencyItem(
                    id = id,
                    name = trimmedName,
                    symbol = trimmedSymbol,
                    flag = flag.trim().ifEmpty { "💱" },
                    isCustom = true
                )
                repository.insertCurrency(item)
                SyncManager.enqueueCurrency(getApplication(), activeUser.value, item, "UPSERT")
                _userNotice.tryEmit("✅ تم إضافة العملة الجديدة: $trimmedName")
            }
        }
    }

    fun deleteCurrency(currencyItem: CurrencyItem) {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            repository.deleteCurrency(currencyItem)
            SyncManager.enqueueCurrency(getApplication(), activeUser.value, currencyItem, "DELETE")
            _userNotice.tryEmit("🗑️ تم حذف العملة")
        }
    }

    fun addSalaryHistory(monthlySalary: Double, effectiveStartDate: Long, note: String = "") {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            if (monthlySalary <= 0.0) {
                _userNotice.tryEmit("⚠️ يرجى إدخال مبلغ راتب صحيح أكبر من الصفر")
                return@launch
            }
            val currentSettings = repository.getSalarySettingsDirect() ?: SalarySettings()
            val startMidnight = SalaryCalculationEngine.startOfDayMs(currentSettings.startWorkDate)
            val effectiveMidnight = SalaryCalculationEngine.startOfDayMs(effectiveStartDate)
            val todayMidnight = SalaryCalculationEngine.startOfDayMs(System.currentTimeMillis())
            val existingList = repository.getAllSalaryHistoriesDirect()

            // Preserve baseline old salary so previous periods are NEVER recalculated with the new rate
            if (currentSettings.monthlySalary > 0.0 &&
                effectiveMidnight > startMidnight &&
                existingList.none { !it.isDeleted && SalaryCalculationEngine.startOfDayMs(it.effectiveStartDate) <= startMidnight }
            ) {
                val baseline = SalaryHistory(
                    monthlySalary = MoneyUtils.roundMoney2(currentSettings.monthlySalary),
                    dailyRate = MoneyUtils.roundMoney2(currentSettings.monthlySalary / 30.0),
                    effectiveStartDate = startMidnight,
                    note = "الراتب الأساسي السابق"
                )
                repository.insertSalaryHistory(baseline)
                SyncManager.enqueueSalaryHistory(getApplication(), activeUser.value, baseline)
            }

            val existingSameDay = existingList.firstOrNull {
                !it.isDeleted && SalaryCalculationEngine.startOfDayMs(it.effectiveStartDate) == effectiveMidnight
            }
            val roundedSalary = MoneyUtils.roundMoney2(monthlySalary)
            val history = SalaryHistory(
                id = existingSameDay?.id ?: 0,
                monthlySalary = roundedSalary,
                dailyRate = MoneyUtils.roundMoney2(roundedSalary / 30.0),
                effectiveStartDate = effectiveMidnight,
                note = note.trim(),
                clientUuid = existingSameDay?.clientUuid ?: UUID.randomUUID().toString(),
                updatedAt = System.currentTimeMillis(),
                syncState = "PENDING"
            )
            repository.insertSalaryHistory(history)
            SyncManager.enqueueSalaryHistory(getApplication(), activeUser.value, history)

            // Sync settings.monthlySalary to the rate effective TODAY (do not prematurely apply future-dated changes)
            val histories = repository.getAllSalaryHistoriesDirect()
            val effectiveTodaySalary = SalaryCalculationEngine.resolveMonthlySalaryForDay(todayMidnight, currentSettings, histories)
            if (effectiveTodaySalary > 0.0 && kotlin.math.abs(effectiveTodaySalary - currentSettings.monthlySalary) > 0.01) {
                val updatedSettings = currentSettings.copy(
                    monthlySalary = MoneyUtils.roundMoney2(effectiveTodaySalary),
                    updatedAt = System.currentTimeMillis(),
                    syncState = "PENDING"
                )
                repository.insertOrUpdateSalarySettings(updatedSettings)
                SyncManager.enqueueWorkerSettings(getApplication(), activeUser.value, updatedSettings)
            }
            repairSettlementBalancesIfNeeded(repository)
            _userNotice.tryEmit("✅ تم حفظ تحديث الراتب للفترة المحددة دون التأثير على الفترات السابقة")
        }
    }

    fun deleteSalaryHistory(id: Int) {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val existing = repository.getSalaryHistoryByIdDirect(id)
            repository.deleteSalaryHistoryById(id)
            if (existing != null) {
                SyncManager.enqueueSalaryHistory(getApplication(), activeUser.value, existing, "DELETE")
                val currentSettings = repository.getSalarySettingsDirect()
                val remainingHistories = repository.getAllSalaryHistoriesDirect()
                val todayMidnight = SalaryCalculationEngine.startOfDayMs(System.currentTimeMillis())
                val effectiveTodaySalary = currentSettings?.let {
                    SalaryCalculationEngine.resolveMonthlySalaryForDay(todayMidnight, it, remainingHistories)
                }
                if (currentSettings != null && currentSettings.workMode != "PIECE" &&
                    effectiveTodaySalary != null && effectiveTodaySalary > 0.0 &&
                    kotlin.math.abs(effectiveTodaySalary - currentSettings.monthlySalary) > 0.01
                ) {
                    val updatedSettings = currentSettings.copy(
                        monthlySalary = MoneyUtils.roundMoney2(effectiveTodaySalary),
                        updatedAt = System.currentTimeMillis(),
                        syncState = "PENDING"
                    )
                    repository.insertOrUpdateSalarySettings(updatedSettings)
                    SyncManager.enqueueWorkerSettings(getApplication(), activeUser.value, updatedSettings)
                }
            }
            repairSettlementBalancesIfNeeded(repository)
            _userNotice.tryEmit("🗑️ تم حذف سجل الراتب")
        }
    }

    fun addSpendingHistory(dailyAmount: Double, effectiveStartDate: Long, note: String = "", editingId: Int? = null) {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            if (dailyAmount < 0.0) {
                _userNotice.tryEmit("⚠️ يرجى إدخال مبلغ صرفية صحيح (صفر أو أكثر)")
                return@launch
            }
            val currentSettings = repository.getSalarySettingsDirect() ?: SalarySettings()
            val startMidnight = SalaryCalculationEngine.startOfDayMs(currentSettings.startWorkDate)
            val effectiveMidnight = SalaryCalculationEngine.startOfDayMs(effectiveStartDate)
            val todayMidnight = SalaryCalculationEngine.startOfDayMs(System.currentTimeMillis())
            val existingList = repository.getAllSpendingHistoriesDirect()

            // Preserve baseline old spending so previous periods are NEVER recalculated with the new amount
            if (editingId == null &&
                currentSettings.standardSpendingAmount > 0.0 &&
                effectiveMidnight > startMidnight &&
                existingList.none { !it.isDeleted && SalaryCalculationEngine.startOfDayMs(it.effectiveStartDate) <= startMidnight }
            ) {
                val baseline = SpendingHistory(
                    dailyAmount = MoneyUtils.roundMoney2(currentSettings.standardSpendingAmount),
                    effectiveStartDate = startMidnight,
                    note = "الصرفية الأساسية السابقة"
                )
                repository.insertSpendingHistory(baseline)
                SyncManager.enqueueSpendingHistory(getApplication(), activeUser.value, baseline)
            }

            val existingTarget = if (editingId != null) {
                existingList.firstOrNull { !it.isDeleted && it.id == editingId }
            } else {
                existingList.firstOrNull {
                    !it.isDeleted && SalaryCalculationEngine.startOfDayMs(it.effectiveStartDate) == effectiveMidnight
                }
            }
            val roundedAmount = MoneyUtils.roundMoney2(dailyAmount)
            val history = SpendingHistory(
                id = existingTarget?.id ?: 0,
                dailyAmount = roundedAmount,
                effectiveStartDate = effectiveMidnight,
                note = note.trim(),
                clientUuid = existingTarget?.clientUuid ?: UUID.randomUUID().toString(),
                updatedAt = System.currentTimeMillis(),
                syncState = "PENDING"
            )
            repository.insertSpendingHistory(history)
            SyncManager.enqueueSpendingHistory(getApplication(), activeUser.value, history)

            // Sync settings.standardSpendingAmount ONLY to the rate effective TODAY (keep future changes scheduled)
            val histories = repository.getAllSpendingHistoriesDirect()
            val effectiveTodayAmount = SalaryCalculationEngine.resolveSpendingAmountForDay(todayMidnight, currentSettings, histories)
            if (effectiveTodayAmount >= 0.0 && kotlin.math.abs(effectiveTodayAmount - currentSettings.standardSpendingAmount) > 0.01) {
                val updatedSettings = currentSettings.copy(
                    standardSpendingAmount = MoneyUtils.roundMoney2(effectiveTodayAmount),
                    updatedAt = System.currentTimeMillis(),
                    syncState = "PENDING"
                )
                repository.insertOrUpdateSalarySettings(updatedSettings)
                SyncManager.enqueueWorkerSettings(getApplication(), activeUser.value, updatedSettings)
            }
            val msg = if (editingId != null) {
                "✅ تم تعديل سجل الصرفية مع الحفاظ على دقة الفترات الأخرى"
            } else {
                "✅ تم حفظ تحديث الصرفية للفترة المحددة دون التأثير على الفترات السابقة"
            }
            _userNotice.tryEmit(msg)
        }
    }

    fun deleteSpendingHistory(id: Int) {
        viewModelScope.launch {
            if (!enforceWriteAccess()) return@launch
            val existing = repository.getSpendingHistoryByIdDirect(id)
            repository.deleteSpendingHistoryById(id)
            if (existing != null) {
                SyncManager.enqueueSpendingHistory(getApplication(), activeUser.value, existing, "DELETE")
                val currentSettings = repository.getSalarySettingsDirect()
                val remaining = repository.getAllSpendingHistoriesDirect()
                val todayMidnight = SalaryCalculationEngine.startOfDayMs(System.currentTimeMillis())
                val effectiveTodayAmount = currentSettings?.let {
                    SalaryCalculationEngine.resolveSpendingAmountForDay(todayMidnight, it, remaining)
                }
                if (currentSettings != null && effectiveTodayAmount != null && effectiveTodayAmount > 0.0 &&
                    kotlin.math.abs(effectiveTodayAmount - currentSettings.standardSpendingAmount) > 0.01
                ) {
                    val updatedSettings = currentSettings.copy(
                        standardSpendingAmount = MoneyUtils.roundMoney2(effectiveTodayAmount),
                        updatedAt = System.currentTimeMillis(),
                        syncState = "PENDING"
                    )
                    repository.insertOrUpdateSalarySettings(updatedSettings)
                    SyncManager.enqueueWorkerSettings(getApplication(), activeUser.value, updatedSettings)
                }
            }
            _userNotice.tryEmit("🗑️ تم حذف سجل الصرفية")
        }
    }

    private fun checkAndEmitSubscriberActivationNotice(acc: LocalAccountEntity) {
        val nowMs = System.currentTimeMillis()
        val hasRecordedBefore = sharedPrefs.contains("last_known_account_status")
        val prevStatus = sharedPrefs.getString("last_known_account_status", acc.accountStatus).orEmpty()
        val prevAccessUntil = sharedPrefs.getLong("last_known_access_until", acc.accessUntil)
        val statusChanged = prevStatus != acc.accountStatus
        val expiryExtended = acc.accessUntil > prevAccessUntil && acc.accessUntil > nowMs
        val accountKey = acc.localUserId.ifBlank { "default" }
        val appCtx = getApplication<Application>()

        // لا يُرسل إشعار التفعيل أو التجديد إلا إذا كانت حالة الحساب المؤكدة ACTIVE فعلاً
        if (hasRecordedBefore && acc.accountStatus == AccountStatus.ACTIVE && (statusChanged || expiryExtended)) {
            val wasPendingOrLocked = prevStatus == AccountStatus.PENDING_PAYMENT ||
                prevStatus == AccountStatus.EXPIRED ||
                prevStatus == AccountStatus.TRIAL
            val isRenewal = prevStatus == AccountStatus.ACTIVE && expiryExtended
            if (wasPendingOrLocked || isRenewal) {
                val matchedPlan = acc.activePlanName.ifBlank { "الاشتراك المميز" }
                val expiryLabel = if (acc.accessUntil > 0L) {
                    com.example.util.MessageTemplateCatalog.formatDateArabic(acc.accessUntil)
                } else {
                    "مفعّل"
                }
                val templateId = if (isRenewal) {
                    com.example.util.MessageTemplateId.SUBSCRIPTION_RENEWED
                } else {
                    com.example.util.MessageTemplateId.SUBSCRIPTION_ACTIVATED
                }
                val rendered = com.example.util.MessageTemplateCatalog.render(
                    templateId,
                    buildMap {
                        put("PLAN_NAME", matchedPlan)
                        if (expiryLabel.isNotBlank()) put("EXPIRY_DATE", expiryLabel)
                        put("DATE", com.example.util.MessageTemplateCatalog.formatDateArabic(nowMs))
                    }
                )
                val noticeTitle = (rendered as? com.example.util.MessageRenderResult.Success)?.message?.title
                    ?: com.example.util.MessageTemplateCatalog.titleFor(templateId)
                val noticeBody = (rendered as? com.example.util.MessageRenderResult.Success)?.message?.body
                    ?: "تمت الموافقة على اشتراكك وتفعيل باقة ($matchedPlan) بنجاح."
                val eventKey = "SUB_${if (isRenewal) "RENEWED" else "ACTIVATED"}:$accountKey:${acc.accessUntil}"

                _requireSubscriptionPaywall.value = false
                _subscriptionActivatedNotice.value = SubscriptionActivatedNotice(
                    planName = matchedPlan,
                    expiryLabel = expiryLabel,
                    title = noticeTitle,
                    body = noticeBody,
                    isRenewal = isRenewal
                )
                AppNotificationHelper.notifySubscriberActivated(
                    context = appCtx,
                    planName = matchedPlan,
                    expiryDateLabel = expiryLabel,
                    isRenewal = isRenewal,
                    eventKey = eventKey
                )
            }
        }

        // تنسيق تنبيه 3 أيام قبل انتهاء الاشتراك: يُلغى/يُعاد جدولته تلقائيًا عند التجديد أو تغيّر التاريخ ولا يتكرر لنفس الدورة
        val expiryCoordinator = AppNotificationHelper.createExpiryCoordinator(appCtx)
        when (val action = expiryCoordinator.evaluate(accountKey, acc.accountStatus, acc.accessUntil, nowMs)) {
            is com.example.util.SubscriptionExpiryAction.CancelPrevious,
            is com.example.util.SubscriptionExpiryAction.Reschedule -> {
                AppNotificationHelper.cancelSubscriptionExpiryNotification(appCtx)
            }
            is com.example.util.SubscriptionExpiryAction.SendExpiringIn3Days -> {
                val outcome = AppNotificationHelper.notifySubscriptionExpiringSoon(
                    context = appCtx,
                    eventKey = action.eventKey,
                    daysLeft = action.daysLeft,
                    expiryDateLabel = action.expiryLabel,
                    planName = acc.activePlanName
                )
                if (outcome is com.example.util.MessageDispatchOutcome.Dispatched) {
                    _userNotice.tryEmit(outcome.message.title)
                }
            }
            is com.example.util.SubscriptionExpiryAction.SendExpired -> {
                AppNotificationHelper.cancelSubscriptionExpiryNotification(appCtx)
                val outcome = AppNotificationHelper.notifySubscriptionExpired(
                    context = appCtx,
                    eventKey = action.eventKey,
                    expiryDateLabel = action.expiryLabel,
                    planName = acc.activePlanName
                )
                if (outcome is com.example.util.MessageDispatchOutcome.Dispatched) {
                    _userNotice.tryEmit(outcome.message.title)
                }
            }
            com.example.util.SubscriptionExpiryAction.None -> Unit
        }

        if (!hasRecordedBefore || statusChanged || prevAccessUntil != acc.accessUntil) {
            sharedPrefs.edit()
                .putString("last_known_account_status", acc.accountStatus)
                .putLong("last_known_access_until", acc.accessUntil)
                .apply()
        }
    }

    private fun registerNetworkAutoSyncCallback(app: Application) {
        try {
            val cm = app.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    onNetworkBecameAvailable()
                }
            }
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(request, cb)
            connectivityManager = cm
            networkCallback = cb
        } catch (t: Throwable) {
            Log.w("SalaryViewModel", "NetworkCallback registration skipped: ${t.message}")
        }
    }

    private fun onNetworkBecameAvailable() {
        val now = System.currentTimeMillis()
        if (now - lastNetworkTriggerMs < 5_000L) return
        lastNetworkTriggerMs = now
        val app = getApplication<Application>()
        SyncScheduler.scheduleOneTimeSync(app)
        SyncScheduler.triggerOverdueCloudBackupIfNeeded(app)
        refreshSubscriptionStatus(isManual = false)
        viewModelScope.launch(Dispatchers.IO) {
            try {
                com.example.util.MessageTemplateRepository.refreshTemplates(app)
                if (CloudBackupManager.isOverdueForAutoBackup(app)) {
                    CloudBackupManager.performCloudBackup(app, force = false)
                }
                val accNow = SyncManager.getAccountDirect(app)
                if (accNow?.isAdmin == true && accNow.isAuthenticatedUser) {
                    val snapRes = SyncManager.adminLoadDashboardSnapshot(app, paymentsLimit = 25, actionsLimit = 25)
                    if (snapRes is AdminActionResult.Success) {
                        _adminSnapshot.value = snapRes.data
                        updateAdminPendingNotifications(snapRes.data)
                    }
                }
            } catch (t: Throwable) {
                Log.w("SalaryViewModel", "Network reconnect sync error: ${t.message}")
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        try {
            networkCallback?.let { cb ->
                connectivityManager?.unregisterNetworkCallback(cb)
            }
        } catch (_: Throwable) {}
        networkCallback = null
        connectivityManager = null
        ttsHelper.shutdown()
        recorderHelper.stopPlayback()
        speechRecognizerHelper?.destroy()
    }

    internal fun clearForTests() {
        viewModelScope.cancel()
        onCleared()
    }
}
