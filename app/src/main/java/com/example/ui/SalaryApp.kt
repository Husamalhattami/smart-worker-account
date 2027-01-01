package com.example.ui

import androidx.activity.compose.BackHandler
import com.example.BuildConfig
import com.example.util.AbsenceUtils
import com.example.util.LeaveUtils
import com.example.data.LeaveRecord
import com.example.data.PieceType

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.InputStream
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import android.app.Activity
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.AppDatabase
import com.example.data.CurrencyItem
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.data.SalaryHistory
import com.example.data.SpendingHistory
import com.example.util.SalaryCalculationEngine
import android.content.ContextWrapper
import java.io.FileInputStream
import java.io.FileOutputStream
import com.example.viewmodel.UpdateInfo
import com.example.ui.theme.*
import com.example.util.AppErrorFormatter
import com.example.util.AppLanguage
import com.example.util.AdMobManager
import com.example.util.AdMobBanner
import com.example.util.LanguageStrings
import com.example.util.PdfPrintHelper
import com.example.viewmodel.PieceProductionSummary
import com.example.viewmodel.SalaryMetrics
import com.example.viewmodel.SalaryViewModel
import com.example.viewmodel.AppSecurityState
import androidx.biometric.BiometricPrompt
import androidx.biometric.BiometricManager
import androidx.fragment.app.FragmentActivity
import androidx.compose.ui.text.input.PasswordVisualTransformation
import java.text.SimpleDateFormat
import java.util.*
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf

data class AppColors(
    val bg: Color = DarkSlateBackground,
    val surface: Color = DarkSlateSurface,
    val text: Color = DarkSlateTextPrimary,
    val textSub: Color = DarkSlateTextSecondary,
    val textMuted: Color = DarkSlateTextMuted,
    val border: Color = DarkSlateOutline.copy(alpha = 0.55f)
)

val LocalAppColors = staticCompositionLocalOf { AppColors() }

private fun launchGoogleOAuthSheet(
    context: Context,
    viewModel: SalaryViewModel
) {
    try {
        val authUrl = com.example.sync.SupabaseClient.buildGoogleOAuthAuthorizeUrl(context)
        val uri = android.net.Uri.parse(authUrl)
        val isNonActivity = context !is android.app.Activity
        val customTabIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            val bundle = android.os.Bundle().apply {
                putBinder("android.support.customtabs.extra.SESSION", null)
            }
            putExtras(bundle)
            putExtra("android.support.customtabs.extra.TITLE_VISIBILITY", 1)
            putExtra("android.support.customtabs.extra.TOOLBAR_COLOR", 0xFF0F172A.toInt())
            putExtra("android.support.customtabs.extra.ENABLE_URLBAR_HIDING", true)
            if (isNonActivity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        val pm = context.packageManager
        val resolvedView = pm.queryIntentActivities(Intent(Intent.ACTION_VIEW, uri), 0)
        val customTabsPackage = resolvedView
            .mapNotNull { it.activityInfo?.packageName }
            .firstOrNull { pkg ->
                val serviceIntent = Intent("android.support.customtabs.action.CustomTabsService").setPackage(pkg)
                pm.resolveService(serviceIntent, 0) != null
            }
        if (!customTabsPackage.isNullOrBlank()) {
            customTabIntent.setPackage(customTabsPackage)
            context.startActivity(customTabIntent)
        } else {
            val browserIntent = Intent(Intent.ACTION_VIEW, uri).apply {
                if (isNonActivity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(browserIntent)
        }
    } catch (e: Exception) {
        viewModel.reportCloudAuthError(
            "تعذر فتح صفحة الدخول الآمن عبر Google. تأكد من وجود متصفح مثبّت على الجهاز.",
            com.example.util.AppErrorFormatter.exceptionCode("OAUTH-BROWSER", e)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SalaryApp(viewModel: SalaryViewModel, isSplashVisible: Boolean = false) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val settingsState by viewModel.settings.collectAsState()
    val appSecurityState by viewModel.appSecurityState.collectAsStateWithLifecycle()
    val appPreferencesState by viewModel.appPreferences.collectAsStateWithLifecycle()
    val transactionsState by viewModel.transactions.collectAsState()
    val metricsState by viewModel.metrics.collectAsState()
    val activeUser by viewModel.activeUser.collectAsState()
    val registeredUsers by viewModel.registeredUsers.collectAsState()
    val alwaysOpenDefaultAccount by viewModel.alwaysOpenDefaultAccount.collectAsState()
    val currenciesState by viewModel.currenciesState.collectAsStateWithLifecycle()

    val isListening by viewModel.isListening.collectAsState()
    val isRecordingVoice by viewModel.isRecordingVoice.collectAsState()
    val isPlayingAudioId by viewModel.isPlayingAudioId.collectAsState()
    val errorMessage by viewModel.errorMessage.collectAsState()
    val speechInputText by viewModel.speechInputText.collectAsState()
    val updateInfoState by viewModel.updateInfo.collectAsState()
    val salaryHistoriesState by viewModel.salaryHistoriesState.collectAsState()
    val spendingHistoriesState by viewModel.spendingHistoriesState.collectAsState()
    val leavesState by viewModel.leavesState.collectAsState()
    val pieceTypesState by viewModel.pieceTypesState.collectAsState()
    val accountClosuresState by viewModel.accountClosuresState.collectAsStateWithLifecycle()
    val localAccountState by viewModel.localAccountState.collectAsStateWithLifecycle()
    val companySettingsState by viewModel.companySettings.collectAsStateWithLifecycle()
    val individualWorkSchedulesState by viewModel.individualWorkSchedules.collectAsStateWithLifecycle()
    val enterpriseWorkSchedulesState by viewModel.enterpriseWorkSchedules.collectAsStateWithLifecycle()
    val individualWorkShiftsState by viewModel.individualWorkShifts.collectAsStateWithLifecycle()
    val enterpriseWorkShiftsState by viewModel.enterpriseWorkShifts.collectAsStateWithLifecycle()
    val individualShiftDistributionModeState by viewModel.individualShiftDistributionMode.collectAsStateWithLifecycle()
    val enterpriseShiftDistributionModeState by viewModel.enterpriseShiftDistributionMode.collectAsStateWithLifecycle()
    val activeShiftSnapshotsState by viewModel.activeShiftSnapshots.collectAsStateWithLifecycle()
    val guestTrialState by viewModel.guestTrialState.collectAsStateWithLifecycle()
    val trialPolicyState by viewModel.trialPolicy.collectAsStateWithLifecycle()
    val employeeNumbersState by viewModel.employeeNumbers.collectAsStateWithLifecycle()
    val isEnterpriseMode = localAccountState?.let {
        if (it.isAuthenticatedUser) it.accountTier.equals(com.example.sync.AccountTier.ENTERPRISE, ignoreCase = true)
        else guestTrialState.selectedAccountTier.equals(com.example.sync.AccountTier.ENTERPRISE, ignoreCase = true)
    } ?: guestTrialState.selectedAccountTier.equals(com.example.sync.AccountTier.ENTERPRISE, ignoreCase = true)
    val activeWeeklySchedules = if (isEnterpriseMode) enterpriseWorkSchedulesState else individualWorkSchedulesState
    val activeWorkShifts = if (isEnterpriseMode) enterpriseWorkShiftsState else individualWorkShiftsState
    val activeShiftDistributionMode = if (isEnterpriseMode) enterpriseShiftDistributionModeState else individualShiftDistributionModeState
    val activeWorkScope = if (isEnterpriseMode) com.example.util.WorkScheduleScope.ENTERPRISE else com.example.util.WorkScheduleScope.INDIVIDUAL
    val effectiveMaxWorkers = viewModel.effectiveMaxAllowedWorkers()
    val pendingSyncCount by viewModel.pendingSyncCount.collectAsStateWithLifecycle()
    val isSyncingNow by viewModel.isSyncingNow.collectAsStateWithLifecycle()
    val lastSyncStatus by viewModel.lastSyncStatus.collectAsStateWithLifecycle()
    val cachedPlansState by viewModel.cachedPlansState.collectAsStateWithLifecycle()
    val cachedPaymentsState by viewModel.cachedPaymentsState.collectAsStateWithLifecycle()
    val requireSubscriptionPaywall by viewModel.requireSubscriptionPaywall.collectAsStateWithLifecycle()
    val cloudAuthBusy by viewModel.cloudAuthBusy.collectAsStateWithLifecycle()
    val activeAuthMethod by viewModel.activeAuthMethod.collectAsStateWithLifecycle()
    val cloudAuthError by viewModel.cloudAuthError.collectAsStateWithLifecycle()
    val offerGoogleBrowserFallback by viewModel.offerGoogleBrowserFallback.collectAsStateWithLifecycle()
    val phoneOtpState by viewModel.phoneOtpState.collectAsStateWithLifecycle()
    val phoneLinkState by viewModel.phoneLinkState.collectAsStateWithLifecycle()
    val passwordResetState by viewModel.passwordResetState.collectAsStateWithLifecycle()
    val isCloudRecoveryBusy by viewModel.isCloudRecoveryBusy.collectAsStateWithLifecycle()
    val isPlansRefreshing by viewModel.isPlansRefreshing.collectAsStateWithLifecycle()
    val plansSyncError by viewModel.plansSyncError.collectAsStateWithLifecycle()
    val isBackupRestoreBusy by viewModel.isBackupRestoreBusy.collectAsStateWithLifecycle()
    val lastBackupFileInfo by viewModel.lastBackupFileInfo.collectAsStateWithLifecycle()
    val pendingBackupInspection by viewModel.pendingBackupInspection.collectAsStateWithLifecycle()
    val backupOperationResult by viewModel.backupOperationResult.collectAsStateWithLifecycle()
    val savedBackupFiles by viewModel.savedBackupFiles.collectAsStateWithLifecycle()
    val adminSnapshot by viewModel.adminSnapshot.collectAsStateWithLifecycle()
    val isAdminLoading by viewModel.isAdminLoading.collectAsStateWithLifecycle()
    val adminError by viewModel.adminError.collectAsStateWithLifecycle()
    val adminIsOfflineError by viewModel.adminIsOfflineError.collectAsStateWithLifecycle()
    val hasActiveFinancialTransactions by viewModel.hasActiveFinancialTransactions.collectAsStateWithLifecycle()
    val cloudBackupStatus by viewModel.cloudBackupStatus.collectAsStateWithLifecycle()
    val archivedWorkers by viewModel.archivedWorkers.collectAsStateWithLifecycle()
    val canWriteOperations by viewModel.canWriteOperations.collectAsStateWithLifecycle()
    val cloudLinkedWorkerName by viewModel.cloudLinkedWorkerName.collectAsStateWithLifecycle()
    val isIndividualCloudSwitchLocked by viewModel.isIndividualCloudSwitchLocked.collectAsStateWithLifecycle()
    val myInviteCode by viewModel.myInviteCode.collectAsStateWithLifecycle()
    val subscriptionActivatedNotice by viewModel.subscriptionActivatedNotice.collectAsStateWithLifecycle()
    val adminPendingPaymentsCount by viewModel.adminPendingPaymentsCount.collectAsStateWithLifecycle()
    val isAdFree = com.example.sync.SyncManager.isAdFreeAccount(context, localAccountState)
    val isExpiringSoon = com.example.sync.SyncManager.isExpiringSoon(context, localAccountState)

    // Phase 5: Automatically preserve & migrate guest trial records when signing in (idempotent)
    LaunchedEffect(localAccountState?.isAuthenticatedUser, localAccountState?.supabaseUserId, guestTrialState.isGuestTrialActive) {
        val acc = localAccountState
        val uid = acc?.supabaseUserId?.trim().orEmpty()
        if (acc?.isAuthenticatedUser == true && uid.isNotBlank() && guestTrialState.isGuestTrialActive) {
            viewModel.migrateGuestTrialDataToAuthenticatedUser(uid)
        }
    }

    var showMainMenuDialog by remember { mutableStateOf(false) }
    var showAccountSyncDialog by remember { mutableStateOf(false) }
    var showCloudAuthDialog by remember { mutableStateOf(false) }
    var showAdminDashboardDialog by remember { mutableStateOf(false) }
    var operationFeedback by remember { mutableStateOf<OperationFeedbackState?>(null) }
    val isCloudAuthOpen by rememberUpdatedState(showCloudAuthDialog)

    LaunchedEffect(isAdFree) {
        AdMobManager.setAdsDisabled(isAdFree)
    }
    LaunchedEffect(cloudAuthError) {
        val err = cloudAuthError?.trim().orEmpty()
        if (err.isNotBlank()) {
            operationFeedback = OperationFeedbackState(
                type = OperationFeedbackType.FAILURE,
                title = "تعذر إتمام العملية",
                message = err
            )
        }
    }
    LaunchedEffect(Unit) {
        viewModel.refreshSubscriptionStatus()
        viewModel.userNotice.collect { notice ->
            val isImportant = AppErrorFormatter.containsCode(notice) ||
                notice.startsWith("❌") ||
                notice.startsWith("⚠️") ||
                notice.startsWith("⛔") ||
                notice.startsWith("🚫")
            classifyNoticeFeedback(notice)?.let { fb ->
                operationFeedback = fb
            }
            if (isCloudAuthOpen && isImportant) {
                return@collect
            }
            Toast.makeText(
                context,
                notice,
                if (isImportant) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
            ).show()
        }
    }
    var showDeveloperInfoDialog by remember { mutableStateOf(false) }
    var showBackupDialog by rememberSaveable { mutableStateOf(false) }
    var fileOpNotification by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    LaunchedEffect(backupOperationResult) {
        backupOperationResult?.let { result ->
            fileOpNotification = result
            operationFeedback = OperationFeedbackState(
                type = if (result.first) OperationFeedbackType.SUCCESS else OperationFeedbackType.FAILURE,
                title = if (result.first) "تمت العملية بنجاح" else "تعذر إتمام العملية",
                message = result.second
            )
            if (result.first) {
                showBackupDialog = false
            }
            viewModel.clearBackupOperationResult()
        }
    }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showUserSettingsDialog by remember { mutableStateOf(false) }
    var showSalaryHistoryDialog by remember { mutableStateOf(false) }
    var showSpendingHistoryDialog by remember { mutableStateOf(false) }
    var showLeaveManagementDialog by remember { mutableStateOf(false) }
    var activeLeaveToPickEndDate by remember { mutableStateOf<LeaveRecord?>(null) }
    var showPieceTypesDialog by remember { mutableStateOf(false) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var showGuideDialog by remember { mutableStateOf(false) }
    var showAddTxDialog by remember { mutableStateOf(false) }
    var addTxInitialType by remember { mutableStateOf<String?>(null) }
    var showPdfOptionsDialog by remember { mutableStateOf(false) }
    var statementPreviewHtml by remember { mutableStateOf<String?>(null) }
    var showCompanySettingsDialog by remember { mutableStateOf(false) }
    var showWorkShiftsDialog by remember { mutableStateOf(false) }
    var showSettleConfirmDialog by remember { mutableStateOf(false) }
    var showWorkerAccountsDialog by remember { mutableStateOf(false) }
    var showOperationsScreen by remember { mutableStateOf(false) }
    var showPrintWorkersOptionsDialog by remember { mutableStateOf(false) }
    var editingTransaction by remember { mutableStateOf<Transaction?>(null) }
    var isAppUnlocked by remember { mutableStateOf(false) }
    var userRequestedAccountSwitch by remember { mutableStateOf(false) }
    var showEmployeesFromHub by remember { mutableStateOf(false) }
    var hasRecordPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }
    var hasNotificationPermission by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
        )
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshCurrentDayIfChanged()
                viewModel.refreshSubscriptionStatus()
                hasRecordPermission = ContextCompat.checkSelfPermission(
                    context, Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    hasNotificationPermission = ContextCompat.checkSelfPermission(
                        context, Manifest.permission.POST_NOTIFICATIONS
                    ) == PackageManager.PERMISSION_GRANTED
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val activity = context.findActivity() ?: (context as? Activity)

    fun requestPermissionsSafely(permissions: Array<String>) {
        if (activity != null && permissions.isNotEmpty()) {
            try {
                ActivityCompat.requestPermissions(activity, permissions, 101)
            } catch (e: Exception) {
                Log.e("SalaryApp", "Failed to request permissions safely", e)
            }
        }
    }

    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/gzip")
    ) { uri ->
        if (uri != null) {
            viewModel.exportFullBackupToUri(uri)
        } else {
            val msg = "⚠️ تم إلغاء عملية التصدير وحفظ النسخة الاحتياطية؛ بياناتك الحالية محفوظة."
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            fileOpNotification = Pair(false, msg)
        }
    }

    val handleRestoreUri: (android.net.Uri?) -> Unit = { uri ->
        if (uri != null) {
            viewModel.inspectBackupFromUri(uri)
        } else {
            val msg = "⚠️ تم إلغاء اختيار ملف النسخة الاحتياطية؛ تم الإبقاء على البيانات الحالية."
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            fileOpNotification = Pair(false, msg)
        }
    }

    val universalFilePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val clipUri = result.data?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            val uri = result.data?.data ?: clipUri
            if (uri != null) {
                handleRestoreUri(uri)
            } else {
                val msg = "⚠️ تم إلغاء اختيار ملف النسخة الاحتياطية؛ تم الإبقاء على البيانات الحالية."
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                fileOpNotification = Pair(false, msg)
            }
        } else {
            val msg = "⚠️ تم إلغاء اختيار الملف؛ تم الإبقاء على البيانات الحالية."
            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
        }
    }

    var hasGreeted by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.cloudAuthCompleted.collect {
            showCloudAuthDialog = false
            userRequestedAccountSwitch = false
            hasGreeted = false
        }
    }

    var hasRequestedNotificationPermissionOnce by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.checkForUpdates(isManual = false)
    }

    // Owner spec (Section 3.9): notification permission NEVER appears over launch splash.
    // Request calmly once AFTER the first screen is visible.
    LaunchedEffect(isSplashVisible) {
        if (!isSplashVisible && !hasRequestedNotificationPermissionOnce) {
            hasRequestedNotificationPermissionOnce = true
            kotlinx.coroutines.delay(500)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotificationPermission) {
                requestPermissionsSafely(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            }
        }
    }

    LaunchedEffect(updateInfoState.hasUpdate) {
        if (updateInfoState.hasUpdate) {
            showUpdateDialog = true
        }
    }

    LaunchedEffect(settingsState) {
        val name = settingsState?.employeeName ?: ""
        if (name.isNotBlank() && !hasGreeted) {
            hasGreeted = true
            val nameToCall = name.trim().split(" ").firstOrNull() ?: ""
            viewModel.speakOutText("مرحباً بك يا $nameToCall")
        }
    }

    LaunchedEffect(registeredUsers, activeUser) {
        if (registeredUsers.size == 1 && (activeUser.isNullOrBlank() || settingsState?.employeeName.isNullOrBlank()) && !userRequestedAccountSwitch) {
            viewModel.loginUser(registeredUsers.first())
        }
    }

    val systemInDark = isSystemInDarkTheme()
    val isDark = when (appPreferencesState.themeMode) {
        "LIGHT" -> false
        "DARK" -> true
        "SYSTEM" -> systemInDark
        else -> systemInDark
    }

    val appColors = AppColors(
        bg = if (isDark) com.example.ui.theme.NightBg else com.example.ui.theme.DayBg,
        surface = if (isDark) com.example.ui.theme.NightCard else com.example.ui.theme.DayCard,
        text = if (isDark) com.example.ui.theme.NightText else com.example.ui.theme.DayText,
        textSub = if (isDark) com.example.ui.theme.NightTextSecondary else com.example.ui.theme.DayTextSecondary,
        textMuted = if (isDark) com.example.ui.theme.NightTextSecondary else com.example.ui.theme.DayTextSecondary,
        border = if (isDark) com.example.ui.theme.NightDivider else com.example.ui.theme.DayDivider
    )

    val langCode = "ar"
    val appLang = AppLanguage.ARABIC
    val layoutDirection = LayoutDirection.Rtl

    com.example.ui.theme.MyApplicationTheme(darkTheme = isDark) {
    CompositionLocalProvider(
        LocalAppColors provides appColors,
        LocalIsDarkTheme provides isDark,
        LocalLayoutDirection provides layoutDirection
    ) {
    Box(modifier = Modifier.fillMaxSize()) {
    val currentLocalAccount = localAccountState
    val requiresMandatoryPhoneLink = currentLocalAccount != null &&
        currentLocalAccount.isAuthenticatedUser &&
        !currentLocalAccount.phoneVerified

    LaunchedEffect(requiresMandatoryPhoneLink) {
        if (requiresMandatoryPhoneLink) {
            showCloudAuthDialog = false
            showAccountSyncDialog = false
        }
    }

    if (appSecurityState.isEnabled && !isAppUnlocked) {
        AppLockScreen(
            onVerifyPin = { entered -> viewModel.verifyAppPin(entered) },
            biometricEnabled = appSecurityState.isBiometricEnabled,
            onUnlockSuccess = { isAppUnlocked = true }
        )
    } else if (requiresMandatoryPhoneLink && currentLocalAccount != null) {
        MandatoryPhoneLinkScreen(
            account = currentLocalAccount,
            phoneLinkState = phoneLinkState,
            isBusy = cloudAuthBusy && activeAuthMethod == "PHONE_LINK",
            errorMessage = cloudAuthError,
            onStartPhoneLink = { initialPhone -> viewModel.startPhoneLinkFlow(initialPhone) },
            onUpdatePhoneDigits = { raw -> viewModel.updatePhoneLinkDigits(raw) },
            onSendPhoneLinkOtp = { viewModel.sendPhoneLinkOtp() },
            onConfirmPhoneLinkOtp = { otp -> viewModel.confirmPhoneLinkOtp(otp) },
            onEditPhoneNumber = {
                viewModel.startPhoneLinkFlow(phoneLinkState.localDigits)
            },
            onSignOut = {
                viewModel.resetPhoneLinkFlow()
                viewModel.signOutCloudAccount()
            }
        )
    } else if (settingsState == null && activeUser != null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(LocalAppColors.current.bg),
            contentAlignment = Alignment.Center
        ) {
            CircularProgressIndicator(color = EmeraldGreen)
        }
    } else if (!guestTrialState.hasConfirmedOnboarding && registeredUsers.isEmpty() && localAccountState?.isAuthenticatedUser != true && !showEmployeesFromHub) {
        AccountTypeOnboardingScreen(
            selectedTier = guestTrialState.selectedAccountTier,
            trialPolicy = trialPolicyState,
            isTierLocked = guestTrialState.isTrialTierLocked,
            onSelectTier = { tier -> viewModel.selectOnboardingAccountType(tier) },
            onStartFreeTrial = { tier ->
                showEmployeesFromHub = false
                viewModel.startFreeGuestTrial(tier)
            },
            onOpenAuth = { tier ->
                showEmployeesFromHub = false
                viewModel.confirmOnboardingForAuth(tier)
                viewModel.clearCloudAuthError()
                showCloudAuthDialog = true
            },
            onOpenEmployees = {
                showEmployeesFromHub = true
            },
            onOpenBackupRestore = {
                viewModel.refreshSavedBackupFiles()
                showBackupDialog = true
            }
        )
    } else if (showEmployeesFromHub || userRequestedAccountSwitch || activeUser.isNullOrBlank() || settingsState?.employeeName.isNullOrBlank() || registeredUsers.isEmpty()) {
        WelcomeLoginScreen(
            registeredUsers = registeredUsers,
            alwaysOpenDefaultAccount = alwaysOpenDefaultAccount,
            cloudAccount = localAccountState,
            onBackToHub = if (showEmployeesFromHub && !guestTrialState.hasConfirmedOnboarding && registeredUsers.isEmpty() && localAccountState?.isAuthenticatedUser != true) {
                { showEmployeesFromHub = false }
            } else null,
            onToggleAlwaysOpen = { enabled, targetUser ->
                viewModel.setAlwaysOpenDefaultAccount(enabled, targetUser)
            },
            onLogin = { userName, rememberAlways ->
                showEmployeesFromHub = false
                userRequestedAccountSwitch = false
                hasGreeted = false
                if (rememberAlways) {
                    viewModel.setAlwaysOpenDefaultAccount(true, userName)
                } else {
                    viewModel.setAlwaysOpenDefaultAccount(false)
                }
                viewModel.loginUser(userName)
            },
            onRegister = { name, salary, startDate, currency, standardSpending, dailyReminderEnabled, dailyReminderHour, dailyReminderMinute, openingBalance, rememberAlways, workMode, initialPieces ->
                showEmployeesFromHub = false
                userRequestedAccountSwitch = false
                hasGreeted = false
                if (rememberAlways) {
                    viewModel.setAlwaysOpenDefaultAccount(true, name)
                } else {
                    viewModel.setAlwaysOpenDefaultAccount(false)
                }
                viewModel.registerNewUserAccount(
                    name = name,
                    salary = salary,
                    startDate = startDate,
                    currency = currency,
                    standardSpending = standardSpending,
                    dailyReminderEnabled = dailyReminderEnabled,
                    dailyReminderHour = dailyReminderHour,
                    dailyReminderMinute = dailyReminderMinute,
                    openingBalance = openingBalance,
                    workMode = workMode,
                    initialPieces = initialPieces
                )
            },
            onDeleteUser = { userName ->
                viewModel.deleteUser(userName)
            },
            onPrintBalancesReport = {
                showPrintWorkersOptionsDialog = true
            },
            onOpenCloudAuth = {
                viewModel.clearCloudAuthError()
                showCloudAuthDialog = true
            },
            onOpenAccountSync = {
                showAccountSyncDialog = true
            },
            onOpenAdminDashboard = if (localAccountState?.isAdmin == true && localAccountState?.isAuthenticatedUser == true) {
                {
                    viewModel.clearAdminError()
                    showAdminDashboardDialog = true
                    viewModel.loadAdminDashboard()
                }
            } else null,
            onOpenLocalBackupRestore = {
                viewModel.refreshSavedBackupFiles()
                showBackupDialog = true
            }
        )
    } else if (showOperationsScreen) {
        OperationsListScreen(
            transactions = transactionsState,
            currency = (settingsState ?: SalarySettings()).currency,
            shiftSnapshots = activeShiftSnapshotsState,
            isDark = isDark,
            onToggleTheme = {
                val nextMode = if (isDark) "LIGHT" else "DARK"
                val curSettings = settingsState ?: SalarySettings()
                viewModel.updateAppPreferences(
                    voiceEnabled = appPreferencesState.voiceEnabled,
                    dailyReminderEnabled = curSettings.dailyReminderEnabled,
                    dailyReminderHour = curSettings.dailyReminderHour,
                    dailyReminderMinute = curSettings.dailyReminderMinute,
                    themeMode = nextMode,
                    appLanguage = appPreferencesState.appLanguage,
                    payRestDay = appPreferencesState.payRestDay
                )
            },
            onTransactionClick = { tx ->
                if (!canWriteOperations) {
                    viewModel.openSubscriptionPaywall()
                } else {
                    editingTransaction = tx
                }
            },
            onSelectTab = { tab ->
                when (tab) {
                    BrandTab.HOME -> showOperationsScreen = false
                    BrandTab.OPERATIONS -> Unit
                    BrandTab.REPORTS -> {
                        showOperationsScreen = false
                        showPdfOptionsDialog = true
                    }
                    BrandTab.MORE -> {
                        showOperationsScreen = false
                        showMainMenuDialog = true
                    }
                }
            },
            onBack = { showOperationsScreen = false }
        )
    } else {
        Scaffold(
        topBar = {
            val brandColors = com.example.ui.theme.LocalBrandColors.current
            val showAdminDot = localAccountState?.isAdmin == true &&
                localAccountState?.isAuthenticatedUser == true &&
                adminPendingPaymentsCount > 0
            TopAppBar(
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = "الرئيسية",
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 21.sp
                            ),
                            color = brandColors.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "تطبيق حساب العامل الذكي",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                            color = brandColors.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                actions = {
                    // Quick Theme Toggle Circle (matches Screen 01 sun/moon icon)
                    BrandCircleIconButton(
                        onClick = {
                            val nextMode = if (isDark) "LIGHT" else "DARK"
                            val curSettings = settingsState ?: SalarySettings()
                            viewModel.updateAppPreferences(
                                voiceEnabled = appPreferencesState.voiceEnabled,
                                dailyReminderEnabled = curSettings.dailyReminderEnabled,
                                dailyReminderHour = curSettings.dailyReminderHour,
                                dailyReminderMinute = curSettings.dailyReminderMinute,
                                themeMode = nextMode,
                                appLanguage = appPreferencesState.appLanguage,
                                payRestDay = appPreferencesState.payRestDay
                            )
                        },
                        contentDescription = if (isDark) "التبديل إلى الوضع النهاري" else "التبديل إلى الوضع الليلي",
                        testTag = "top_app_bar_theme_toggle"
                    ) {
                        Icon(
                            imageVector = if (isDark) Icons.Default.LightMode else Icons.Default.DarkMode,
                            contentDescription = if (isDark) "الوضع النهاري" else "الوضع الليلي",
                            tint = brandColors.textPrimary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    // Switch Worker / Accounts Circle (preserved testTag)
                    BrandCircleIconButton(
                        onClick = {
                            if (isCloudRecoveryBusy) {
                                Toast.makeText(context, "جاري استعادة الحسابات من السحابة...", Toast.LENGTH_SHORT).show()
                            } else {
                                showWorkerAccountsDialog = true
                            }
                        },
                        contentDescription = "تبديل العامل / الحسابات",
                        testTag = "top_app_bar_switch_worker"
                    ) {
                        if (isCloudRecoveryBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = brandColors.primary
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Group,
                                contentDescription = "تبديل العامل / الحسابات",
                                tint = brandColors.textPrimary,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    // Menu Circle Button
                    BadgedBox(
                        badge = {
                            if (showAdminDot) {
                                Badge(
                                    containerColor = brandColors.danger,
                                    contentColor = Color.White,
                                    modifier = Modifier.testTag("top_bar_menu_admin_badge")
                                ) {
                                    Text(
                                        text = adminPendingPaymentsCount.toString(),
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                        }
                    ) {
                        BrandCircleIconButton(
                            onClick = { showMainMenuDialog = true },
                            contentDescription = "القائمة الرئيسية",
                            testTag = "top_app_bar_menu"
                        ) {
                            Icon(
                                imageVector = Icons.Default.Menu,
                                contentDescription = "القائمة الرئيسية",
                                tint = brandColors.textPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = brandColors.background
                )
            )
        },
        floatingActionButtonPosition = FabPosition.End,
        floatingActionButton = {
            FloatingActionButton(
                onClick = {
                    if (!canWriteOperations) {
                        viewModel.openSubscriptionPaywall()
                    } else {
                        addTxInitialType = null
                        showAddTxDialog = true
                    }
                },
                containerColor = if (canWriteOperations) EmeraldGreen else AmberOrange,
                contentColor = if (canWriteOperations) Color.White else Color.Black,
                shape = CircleShape,
                modifier = Modifier.padding(bottom = 12.dp, end = 12.dp)
            ) {
                Icon(
                    imageVector = if (canWriteOperations) Icons.Default.Add else Icons.Default.Lock,
                    contentDescription = if (canWriteOperations) "إضافة عملية مخصصة" else "الاشتراك منتهي — اضغط للتجديد",
                    modifier = Modifier.size(28.dp)
                )
            }
        },
        bottomBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (!isAdFree) {
                    Surface(
                        color = com.example.ui.theme.LocalBrandColors.current.background,
                        tonalElevation = 0.dp
                    ) {
                        AdMobBanner()
                    }
                }
                BrandBottomNavBar(
                    selectedTab = BrandTab.HOME,
                    onSelectTab = { tab ->
                        when (tab) {
                            BrandTab.HOME -> Unit
                            BrandTab.OPERATIONS -> showOperationsScreen = true
                            BrandTab.REPORTS -> showPdfOptionsDialog = true
                            BrandTab.MORE -> showMainMenuDialog = true
                        }
                    }
                )
            }
        },
        containerColor = LocalAppColors.current.bg
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            
            if (!canWriteOperations) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("expired_readonly_banner"),
                    colors = CardDefaults.cardColors(containerColor = CrimsonRed.copy(alpha = 0.14f)),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.2.dp, CrimsonRed.copy(alpha = 0.7f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = null,
                                tint = CrimsonRed,
                                modifier = Modifier.size(24.dp)
                            )
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "🔒 وضع القراءة فقط — الاشتراك مطلوب",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = CrimsonRed
                                )
                                Text(
                                    text = com.example.sync.SyncManager.TRIAL_EXPIRED_MESSAGE,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LocalAppColors.current.text
                                )
                            }
                        }
                        Button(
                            onClick = { viewModel.openSubscriptionPaywall() },
                            colors = ButtonDefaults.buttonColors(containerColor = CrimsonRed),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("expired_readonly_subscribe_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.WorkspacePremium,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("اشترك / جدد الاشتراك الآن", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // --- PHASE 5: Guest Trial Status Banner ---
            if (guestTrialState.isGuestTrialActive || guestTrialState.migrationStatus == com.example.util.GuestMigrationStatus.FAILED_RETRYABLE) {
                GuestTrialStatusBanner(
                    guestState = guestTrialState,
                    trialPolicy = trialPolicyState,
                    onUpgradeClick = {
                        viewModel.clearCloudAuthError()
                        showCloudAuthDialog = true
                    },
                    onRetryMigration = {
                        val uid = localAccountState?.supabaseUserId?.trim().orEmpty()
                        if (uid.isNotBlank()) {
                            viewModel.migrateGuestTrialDataToAuthenticatedUser(uid)
                        }
                    }
                )
            }

            // --- PHASE 5: Enterprise Hub (STRICTLY hidden in Individual mode) ---
            if (isEnterpriseMode) {
                val activeEmployeesCount = registeredUsers.count { w ->
                    archivedWorkers.none { it.equals(w, ignoreCase = true) }
                }
                EnterpriseHubSection(
                    companySettings = companySettingsState,
                    workersCount = activeEmployeesCount,
                    maxWorkers = effectiveMaxWorkers,
                    onOpenEmployees = { showWorkerAccountsDialog = true },
                    onOpenCompanySettings = { showCompanySettingsDialog = true },
                    onOpenAccounts = { showPdfOptionsDialog = true },
                    onOpenSystemSettings = { showSettingsDialog = true }
                )
            }

            // --- HEADER: Welcome & Date info ---
            WelcomeSection(
                settings = settingsState ?: SalarySettings(),
                onPrintPdfClick = { showPdfOptionsDialog = true },
                onManageLeavesClick = { showLeaveManagementDialog = true },
                onManagePiecesClick = { showPieceTypesDialog = true },
                onAddPieceWorkClick = {
                    if (!canWriteOperations) {
                        viewModel.openSubscriptionPaywall()
                    } else {
                        addTxInitialType = "PIECE_WORK"
                        showAddTxDialog = true
                    }
                }
            )

            if (canWriteOperations && isExpiringSoon) {
                val remDays = com.example.sync.SyncManager.remainingTrialOrAccessDays(context, localAccountState)
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("expiring_soon_banner"),
                    colors = CardDefaults.cardColors(containerColor = AmberOrange.copy(alpha = 0.14f)),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, AmberOrange.copy(alpha = 0.65f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "تنبيه: صلاحية الحساب على وشك الانتهاء",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = AmberOrange
                            )
                            Text(
                                text = "متبقي $remDays يوم تقريباً. جدد اشتراكك الآن للحفاظ على المزايا دون انقطاع.",
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalAppColors.current.text
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = { viewModel.openSubscriptionPaywall() },
                            colors = ButtonDefaults.buttonColors(containerColor = AmberOrange),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("تجديد", color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // --- ACTIVE LEAVE / WORK PAUSED BANNER ---
            val activeLeave = LeaveUtils.getCurrentlyActiveLeave(leavesState)
            if (activeLeave != null) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = AmberOrange.copy(alpha = 0.15f)),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.2.dp, AmberOrange)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .background(AmberOrange.copy(alpha = 0.2f), shape = CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.BeachAccess,
                                    contentDescription = null,
                                    tint = AmberOrange,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "🏖️ العامل في فترة إجازة حالياً",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = LocalAppColors.current.text
                                )
                                val endTxt = if (activeLeave.endDate != null) "حتى ${LeaveUtils.formatLeaveDate(activeLeave.endDate)}" else "مفتوحة حتى الآن"
                                Text(
                                    text = "بدأت من: ${LeaveUtils.formatLeaveDate(activeLeave.startDate)} ($endTxt) - ${activeLeave.reason}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LocalAppColors.current.textSub,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        Text(
                            text = "💡 الأجر اليومي والصرفيات التلقائية متوقفة خلال الإجازة. يمكنك تسجيل السحبيات أو الحوالات أو صرفة يوم السفر بصورة طبيعية.",
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalAppColors.current.textMuted
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (activeLeave.endDate == null) {
                                Button(
                                    onClick = {
                                        if (!canWriteOperations) {
                                            viewModel.openSubscriptionPaywall()
                                        } else {
                                            activeLeaveToPickEndDate = activeLeave
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = if (canWriteOperations) EmeraldGreen else CrimsonRed),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier
                                        .weight(1.2f)
                                        .heightIn(min = 48.dp)
                                        .testTag("active_leave_end_button_${activeLeave.id}")
                                ) {
                                    Text(
                                        text = if (canWriteOperations) "إنهاء الإجازة والعودة ◀️" else "مغلق — اشترك للتعديل 🔒",
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                            OutlinedButton(
                                onClick = { showLeaveManagementDialog = true },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                            ) {
                                Text("إدارة الإجازات ⚙️", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            } else if (settingsState?.isWorkPaused == true) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = AmberOrange.copy(alpha = 0.15f)),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, AmberOrange)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .background(AmberOrange.copy(alpha = 0.2f), shape = CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Pause,
                                contentDescription = null,
                                tint = AmberOrange,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "⏸️ احتساب العمل متوقف مؤقتاً",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = LocalAppColors.current.text
                            )
                            Text(
                                text = "تراكم الأجر اليومي متوقف حالياً.",
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalAppColors.current.textSub
                            )
                        }
                        Button(
                            onClick = {
                                if (!canWriteOperations) {
                                    viewModel.openSubscriptionPaywall()
                                } else {
                                    viewModel.toggleWorkPause(false)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = if (canWriteOperations) EmeraldGreen else CrimsonRed),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (canWriteOperations) "استئناف ◀️" else "اشترك للتعديل 🔒",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }

            val currentCurrency = (settingsState ?: SalarySettings()).currency

            // --- HERO BALANCE & 5 ANALYTICS BARS (Screen 01) ---
            BalanceDial(
                metrics = metricsState,
                currency = currentCurrency,
                onSpeakClick = { viewModel.announceFinancialStatus() }
            )

            // --- SECONDARY SUMMARY CARDS (رصيد سابق + آخر راتب / الغياب) ---
            StatsSection(metrics = metricsState, currency = currentCurrency)

            // --- QUICK ADD TILES (صرفة / سحبية / إيداع / غياب) ---
            QuickActionsSection(
                settings = settingsState ?: SalarySettings(),
                spendingHistories = spendingHistoriesState,
                onSpendingClick = { _ ->
                    if (!canWriteOperations) {
                        viewModel.openSubscriptionPaywall()
                    } else {
                        addTxInitialType = "SPENDING"
                        showAddTxDialog = true
                    }
                },
                onDrawClick = {
                    if (!canWriteOperations) {
                        viewModel.openSubscriptionPaywall()
                    } else {
                        addTxInitialType = "DRAW"
                        showAddTxDialog = true
                    }
                },
                onDepositClick = {
                    if (!canWriteOperations) {
                        viewModel.openSubscriptionPaywall()
                    } else {
                        addTxInitialType = "DEPOSIT"
                        showAddTxDialog = true
                    }
                },
                onAbsenceClick = {
                    if (!canWriteOperations) {
                        viewModel.openSubscriptionPaywall()
                    } else {
                        addTxInitialType = "ABSENCE"
                        showAddTxDialog = true
                    }
                },
                onPieceWorkClick = {
                    if (!canWriteOperations) {
                        viewModel.openSubscriptionPaywall()
                    } else {
                        addTxInitialType = "PIECE_WORK"
                        showAddTxDialog = true
                    }
                }
            )

            // --- VOICE INPUT CARD (Screen 01) ---
            VoiceInputSection(
                isListening = isListening,
                isRecording = isRecordingVoice,
                speechInput = speechInputText,
                isPieceMode = settingsState?.workMode == "PIECE",
                onRecordClick = {
                    if (!canWriteOperations) {
                        viewModel.openSubscriptionPaywall()
                    } else if (hasRecordPermission) {
                        if (isRecordingVoice) {
                            viewModel.stopVoiceRecordingForCommand()
                        } else {
                            viewModel.startVoiceRecordingForCommand()
                        }
                    } else {
                        requestPermissionsSafely(arrayOf(Manifest.permission.RECORD_AUDIO))
                    }
                }
            )

            // Error or Status banner
            AnimatedVisibility(visible = errorMessage != null) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = com.example.ui.theme.LocalBrandColors.current.danger.copy(alpha = 0.14f)),
                    border = BorderStroke(1.dp, com.example.ui.theme.LocalBrandColors.current.danger.copy(alpha = 0.45f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = errorMessage ?: "",
                        color = com.example.ui.theme.LocalBrandColors.current.danger,
                        modifier = Modifier.padding(12.dp),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // --- RECENT TRANSACTIONS FEED (Screen 01) ---
            TransactionsFeedSection(
                transactions = transactionsState,
                currency = currentCurrency,
                isPlayingId = isPlayingAudioId,
                shiftSnapshots = activeShiftSnapshotsState,
                onPlayVoice = { tx -> viewModel.playTransactionVoiceNote(tx) },
                onStopAudio = { viewModel.stopAudioPlayback() },
                onViewAllClick = { showOperationsScreen = true },
                onCardClick = { tx ->
                    if (!canWriteOperations) {
                        viewModel.openSubscriptionPaywall()
                    } else {
                        editingTransaction = tx
                    }
                }
            )

            Spacer(modifier = Modifier.height(80.dp))
        }
    }
    }

    // --- PDF OPTIONS DIALOG ---
    if (showPdfOptionsDialog) {
        val pdfCompanyName = if (isEnterpriseMode) companySettingsState.companyName else ""
        val pdfCompanyAddress = if (isEnterpriseMode) companySettingsState.address else ""
        val pdfCompanyPhone = if (isEnterpriseMode) companySettingsState.phone else ""
        val pdfCompanyContact = if (isEnterpriseMode) {
            listOf(companySettingsState.phone, companySettingsState.address).filter { it.isNotBlank() }.joinToString(" • ")
        } else ""
        val pdfWeeklySchedules = activeWeeklySchedules
        PdfOptionsDialog(
            settings = settingsState ?: SalarySettings(),
            onDismiss = { showPdfOptionsDialog = false },
            onShare = { startDate, endDate, _, _, _ ->
                val settings = settingsState ?: SalarySettings()
                PdfPrintHelper.shareStatement(
                    context = context,
                    settings = settings,
                    transactions = transactionsState,
                    metrics = metricsState,
                    startDateFilter = startDate,
                    endDateFilter = endDate,
                    companyName = pdfCompanyName,
                    companyAddress = pdfCompanyAddress,
                    companyPhone = pdfCompanyPhone
                )
            },
            onPreview = { startDate, endDate, showSummary, balanceMode, typeFilter ->
                val settings = settingsState ?: SalarySettings()
                statementPreviewHtml = PdfPrintHelper.buildSalaryReportHtml(
                    settings = settings,
                    transactions = transactionsState,
                    metrics = metricsState,
                    startDateFilter = startDate,
                    endDateFilter = endDate,
                    showTotalSummary = showSummary,
                    balanceDisplayMode = balanceMode,
                    transactionTypeFilter = typeFilter,
                    salaryHistories = salaryHistoriesState,
                    leaves = leavesState,
                    companyName = pdfCompanyName,
                    companyContact = pdfCompanyContact,
                    companyAddress = pdfCompanyAddress,
                    companyPhone = pdfCompanyPhone,
                    weeklySchedules = pdfWeeklySchedules,
                    shiftSnapshots = activeShiftSnapshotsState,
                    workShifts = activeWorkShifts,
                    payRestDay = appPreferencesState.payRestDay
                )
            },
            onPrint = { startDate, endDate, showSummary, balanceMode, typeFilter ->
                showPdfOptionsDialog = false
                val settings = settingsState ?: SalarySettings()
                val txList = transactionsState
                val metrics = metricsState
                PdfPrintHelper.printSalaryReport(
                    context = context,
                    settings = settings,
                    transactions = txList,
                    metrics = metrics,
                    startDateFilter = startDate,
                    endDateFilter = endDate,
                    showTotalSummary = showSummary,
                    balanceDisplayMode = balanceMode,
                    transactionTypeFilter = typeFilter,
                    salaryHistories = salaryHistoriesState,
                    leaves = leavesState,
                    companyName = pdfCompanyName,
                    companyContact = pdfCompanyContact,
                    companyAddress = pdfCompanyAddress,
                    companyPhone = pdfCompanyPhone,
                    weeklySchedules = pdfWeeklySchedules,
                    shiftSnapshots = activeShiftSnapshotsState,
                    workShifts = activeWorkShifts,
                    payRestDay = appPreferencesState.payRestDay,
                    onSuccess = {
                        AdMobManager.showInterstitialAd(activity)
                    }
                )
            }
        )
    }

    // --- PHASE 4: RTL STATEMENT PREVIEW DIALOG ---
    statementPreviewHtml?.let { previewHtml ->
        StatementPreviewDialog(
            htmlContent = previewHtml,
            onDismiss = { statementPreviewHtml = null },
            onShare = {
                val settings = settingsState ?: SalarySettings()
                PdfPrintHelper.shareStatement(
                    context = context,
                    settings = settings,
                    transactions = transactionsState,
                    metrics = metricsState,
                    companyName = if (isEnterpriseMode) companySettingsState.companyName else "",
                    companyAddress = if (isEnterpriseMode) companySettingsState.address else "",
                    companyPhone = if (isEnterpriseMode) companySettingsState.phone else ""
                )
            },
            onPrint = {
                statementPreviewHtml = null
                showPdfOptionsDialog = false
                val settings = settingsState ?: SalarySettings()
                PdfPrintHelper.printSalaryReport(
                    context = context,
                    settings = settings,
                    transactions = transactionsState,
                    metrics = metricsState,
                    startDateFilter = null,
                    endDateFilter = null,
                    showTotalSummary = true,
                    balanceDisplayMode = "AFTER_EACH_TX",
                    transactionTypeFilter = "ALL",
                    salaryHistories = salaryHistoriesState,
                    leaves = leavesState,
                    companyName = if (isEnterpriseMode) companySettingsState.companyName else "",
                    companyContact = if (isEnterpriseMode) listOf(companySettingsState.phone, companySettingsState.address).filter { it.isNotBlank() }.joinToString(" • ") else "",
                    companyAddress = if (isEnterpriseMode) companySettingsState.address else "",
                    companyPhone = if (isEnterpriseMode) companySettingsState.phone else "",
                    weeklySchedules = activeWeeklySchedules,
                    shiftSnapshots = activeShiftSnapshotsState,
                    workShifts = activeWorkShifts,
                    payRestDay = appPreferencesState.payRestDay,
                    onSuccess = { AdMobManager.showInterstitialAd(activity) }
                )
            }
        )
    }

    // --- PHASE 5: COMPANY SETTINGS DIALOG (Separate from Employee Settings) ---
    if (showCompanySettingsDialog) {
        CompanySettingsDialog(
            currentSettings = companySettingsState.withWorkSchedules(enterpriseWorkSchedulesState),
            workShifts = enterpriseWorkShiftsState,
            shiftDistributionMode = enterpriseShiftDistributionModeState,
            onOpenWorkShifts = { showWorkShiftsDialog = true },
            onDismiss = { showCompanySettingsDialog = false },
            onSave = { updatedCompany ->
                viewModel.saveCompanySettings(updatedCompany)
                showCompanySettingsDialog = false
            }
        )
    }

    // --- WORK SHIFTS MANAGEMENT DIALOG (Strictly local storage, included in backups) ---
    if (showWorkShiftsDialog) {
        WorkShiftManagementDialog(
            title = if (isEnterpriseMode) "إدارة ورديات المؤسسة" else "إدارة الورديات",
            shifts = activeWorkShifts,
            distributionMode = activeShiftDistributionMode,
            onSaveShift = { shift -> viewModel.saveWorkShift(activeWorkScope, shift) },
            onToggleActive = { uuid, active -> viewModel.toggleWorkShiftActive(activeWorkScope, uuid, active) },
            onDeleteShift = { uuid -> viewModel.deleteWorkShift(activeWorkScope, uuid) },
            onChangeDistributionMode = { mode -> viewModel.saveShiftDistributionMode(activeWorkScope, mode) },
            onDismiss = { showWorkShiftsDialog = false }
        )
    }

    // --- MAIN MENU DIALOG ---
    if (showMainMenuDialog) {
        MainMenuDialog(
            appLanguage = appPreferencesState.appLanguage,
            isAdmin = localAccountState?.isAdmin == true && localAccountState?.isAuthenticatedUser == true,
            adminPendingPaymentsCount = adminPendingPaymentsCount,
            workMode = settingsState?.workMode ?: "MONTHLY",
            onDismiss = { showMainMenuDialog = false },
            onOpenAppSettings = {
                showMainMenuDialog = false
                AdMobManager.showInterstitial(activity) {
                    showSettingsDialog = true
                }
            },
            onOpenUserSettings = {
                showMainMenuDialog = false
                AdMobManager.showInterstitial(activity) {
                    showUserSettingsDialog = true
                }
            },
            onOpenBackup = {
                showMainMenuDialog = false
                viewModel.refreshSavedBackupFiles()
                AdMobManager.showInterstitial(activity) {
                    showBackupDialog = true
                }
            },
            onCheckUpdate = {
                showMainMenuDialog = false
                showUpdateDialog = true
                viewModel.checkForUpdates(isManual = true)
            },
            onOpenGuide = {
                showMainMenuDialog = false
                AdMobManager.showInterstitial(activity) {
                    showGuideDialog = true
                }
            },
            onOpenDeveloperInfo = {
                showMainMenuDialog = false
                AdMobManager.showInterstitial(activity) {
                    showDeveloperInfoDialog = true
                }
            },
            onSwitchWorker = {
                showMainMenuDialog = false
                if (isCloudRecoveryBusy) {
                    Toast.makeText(context, "⏳ جاري استعادة الحسابات من السحابة...", Toast.LENGTH_SHORT).show()
                } else {
                    AdMobManager.showInterstitial(activity) {
                        showWorkerAccountsDialog = true
                    }
                }
            },
            onPrintBalancesReport = {
                showMainMenuDialog = false
                showPrintWorkersOptionsDialog = true
            },
            onSettleAccount = {
                showMainMenuDialog = false
                showSettleConfirmDialog = true
            },
            onManageLeaves = {
                showMainMenuDialog = false
                showLeaveManagementDialog = true
            },
            onOpenPieceTypes = {
                showMainMenuDialog = false
                AdMobManager.showInterstitial(activity) {
                    showPieceTypesDialog = true
                }
            },
            onOpenAccountSync = {
                showMainMenuDialog = false
                showAccountSyncDialog = true
            },
            onOpenSubscription = {
                showMainMenuDialog = false
                viewModel.openSubscriptionPaywall()
            },
            onOpenAdminDashboard = {
                showMainMenuDialog = false
                if (localAccountState?.isAdmin == true && localAccountState?.isAuthenticatedUser == true) {
                    viewModel.clearAdminError()
                    showAdminDashboardDialog = true
                    viewModel.loadAdminDashboard()
                }
            }
        )
    }

    // --- LEAVE MANAGEMENT DIALOG ---
    if (showLeaveManagementDialog) {
        LeaveManagementDialog(
            leaves = leavesState,
            currency = (settingsState ?: SalarySettings()).currency,
            canWriteOperations = canWriteOperations,
            onRequireSubscription = {
                showLeaveManagementDialog = false
                viewModel.openSubscriptionPaywall()
            },
            onDismiss = { showLeaveManagementDialog = false },
            onAddLeave = { startDate, endDate, reason ->
                viewModel.addLeavePeriod(startDate, endDate, reason)
            },
            onEndOngoingLeave = { leaveId, endDate ->
                viewModel.endOngoingLeave(leaveId, endDate)
            },
            onDeleteLeave = { leaveId ->
                viewModel.deleteLeavePeriod(leaveId)
            }
        )
    }

    // --- UNIFIED MANUAL END DATE PICKER FOR ACTIVE LEAVE BANNER ---
    activeLeaveToPickEndDate?.let { targetLeave ->
        LeaveEndDatePickerDialog(
            leave = targetLeave,
            onConfirm = { pickedEndMs ->
                viewModel.endOngoingLeave(targetLeave.id, pickedEndMs)
                activeLeaveToPickEndDate = null
            },
            onDismiss = {
                activeLeaveToPickEndDate = null
            }
        )
    }

    // --- WORKER ACCOUNTS & SWITCH WORKER DIALOG ---
    if (showWorkerAccountsDialog) {
        val maxAllowed = effectiveMaxWorkers
        val isEnt = isEnterpriseMode
        WorkerAccountsDialog(
            currentActiveUser = activeUser,
            registeredUsers = registeredUsers,
            alwaysOpenDefaultAccount = alwaysOpenDefaultAccount,
            isRecovering = isCloudRecoveryBusy,
            maxAllowedWorkers = maxAllowed,
            isEnterpriseTier = isEnt,
            archivedWorkers = archivedWorkers,
            cloudLinkedWorker = cloudLinkedWorkerName,
            isIndividualSwitchLocked = isIndividualCloudSwitchLocked,
            canWriteOperations = canWriteOperations,
            nextEmployeeNumber = viewModel.peekNextEmployeeNumber(),
            employeeNumbers = employeeNumbersState,
            onRequireSubscription = {
                showWorkerAccountsDialog = false
                viewModel.openSubscriptionPaywall()
            },
            onArchiveWorker = { name -> viewModel.archiveWorker(name) },
            onUnarchiveWorker = { name -> viewModel.unarchiveWorker(name) },
            onRenameWorker = { oldName, newName -> viewModel.renameWorker(oldName, newName) },
            onUpgradeEnterprise = {
                showWorkerAccountsDialog = false
                viewModel.openSubscriptionPaywall()
            },
            onToggleAlwaysOpen = { enabled ->
                viewModel.setAlwaysOpenDefaultAccount(enabled, activeUser)
            },
            onDismiss = { showWorkerAccountsDialog = false },
            onLogin = { userName ->
                showWorkerAccountsDialog = false
                hasGreeted = false
                viewModel.loginUser(userName)
            },
            onRegister = { name, salary, startDate, currency, standardSpending, dailyReminderEnabled, dailyReminderHour, dailyReminderMinute, openingBalance, workMode, initialPieces ->
                showWorkerAccountsDialog = false
                hasGreeted = false
                viewModel.registerNewUserAccount(
                    name = name,
                    salary = salary,
                    startDate = startDate,
                    currency = currency,
                    standardSpending = standardSpending,
                    dailyReminderEnabled = dailyReminderEnabled,
                    dailyReminderHour = dailyReminderHour,
                    dailyReminderMinute = dailyReminderMinute,
                    openingBalance = openingBalance,
                    workMode = workMode,
                    initialPieces = initialPieces
                )
            },
            onRegisterWithDetails = { name, salary, startDate, currency, standardSpending, dailyReminderEnabled, dailyReminderHour, dailyReminderMinute, openingBalance, workMode, initialPieces, empNum, phone, email, notes ->
                showWorkerAccountsDialog = false
                hasGreeted = false
                viewModel.registerNewUserAccount(
                    name = name,
                    salary = salary,
                    startDate = startDate,
                    currency = currency,
                    standardSpending = standardSpending,
                    dailyReminderEnabled = dailyReminderEnabled,
                    dailyReminderHour = dailyReminderHour,
                    dailyReminderMinute = dailyReminderMinute,
                    openingBalance = openingBalance,
                    workMode = workMode,
                    initialPieces = initialPieces,
                    requestedEmployeeNumber = empNum,
                    contactPhone = phone,
                    contactEmail = email,
                    employeeNotes = notes
                )
            },
            onDeleteUser = { userName ->
                viewModel.deleteUser(userName)
            },
            onPrintBalancesReport = {
                showWorkerAccountsDialog = false
                showPrintWorkersOptionsDialog = true
            },
            onRecoverFromCloud = {
                if (localAccountState?.isAuthenticatedUser == true) {
                    viewModel.recoverAccountsFromCloud()
                } else {
                    showWorkerAccountsDialog = false
                    viewModel.clearCloudAuthError()
                    showCloudAuthDialog = true
                }
            }
        )
    }

    // --- SETTLE AND CLOSE PERIOD CONFIRMATION DIALOG ---
    if (showSettleConfirmDialog) {
        val cur = settingsState?.currency ?: "ريال يمني"
        var cutOffDateMs by remember { mutableStateOf(System.currentTimeMillis()) }
        var showCutoffDatePicker by remember { mutableStateOf(false) }

        val sdfCutoff = SimpleDateFormat("yyyy/MM/dd", Locale.US)
        val cutoffFormatted = sdfCutoff.format(Date(cutOffDateMs))

        if (showCutoffDatePicker) {
            val cal = Calendar.getInstance().apply { timeInMillis = cutOffDateMs }
            themedDatePickerDialog(
                context,
                isDark,
                { _, yr, mo, dy ->
                    val selectedCal = Calendar.getInstance().apply {
                        set(Calendar.YEAR, yr)
                        set(Calendar.MONTH, mo)
                        set(Calendar.DAY_OF_MONTH, dy)
                    }
                    cutOffDateMs = selectedCal.timeInMillis
                    showCutoffDatePicker = false
                },
                cal.get(Calendar.YEAR),
                cal.get(Calendar.MONTH),
                cal.get(Calendar.DAY_OF_MONTH)
            ).show()
        }

        AlertDialog(
            onDismissRequest = { showSettleConfirmDialog = false },
            containerColor = LocalAppColors.current.surface,
            titleContentColor = LocalAppColors.current.text,
            textContentColor = LocalAppColors.current.textSub,
            shape = AppDesignTokens.ShapeDialog,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = CrimsonRed,
                        modifier = Modifier.size(24.dp)
                    )
                    Text(
                        text = "إقفال وتصفية حساب الفترة 🔒",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = LocalAppColors.current.text
                    )
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "تاريخ الإقفال والتصفية:",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = LocalAppColors.current.textSub
                    )

                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showCutoffDatePicker = true },
                        colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.bg),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.5f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(Icons.Default.CalendarToday, contentDescription = null, tint = EmeraldGreen, modifier = Modifier.size(20.dp))
                                Text(
                                    text = "حتى تاريخ: $cutoffFormatted",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = LocalAppColors.current.text
                                )
                            }
                            Text("تغيير 📅", color = EmeraldGreen, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                        }
                    }

                    Surface(
                        color = LocalAppColors.current.bg,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "1. يتم تدوير المبلغ الصافي المستحق حتى تاريخ ($cutoffFormatted) ليكون رصيداً افتتاحياً جديداً للفترة التالية.",
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalAppColors.current.text
                            )
                            Text(
                                text = "2. تشمل التصفية كافة الصرفيات، السحبيات، والغيابات المسجلة حتى هذا اليوم.",
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalAppColors.current.text
                            )
                            Text(
                                text = "3. تبدأ الفترة الجديدة من اليوم التالي لتاريخ الإقفال تلقائياً، مع الاحتفاظ التام بكافة السجلات السابقة.",
                                style = MaterialTheme.typography.bodySmall,
                                color = EmeraldGreen,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "4. تصبح الفترة المقفلة سجلاً مالياً ثابتاً محمياً ضد الإضافة أو التعديل أو الحذف (منفصل تماماً عن اعتماد التقرير اليومي).",
                                style = MaterialTheme.typography.bodySmall,
                                color = CrimsonRed,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    val latestClosedCutoff = accountClosuresState.filter { it.isLocked }.maxOfOrNull { it.periodEndMs }
                    val isOverlappingClosed = latestClosedCutoff != null &&
                        SalaryCalculationEngine.endOfDayMs(cutOffDateMs) <= latestClosedCutoff
                    if (isOverlappingClosed) {
                        Text(
                            text = "⚠️ يوجد إقفال سابق يشمل هذا التاريخ. اختر تاريخاً بعد ${sdfCutoff.format(Date(latestClosedCutoff!!))}.",
                            style = MaterialTheme.typography.bodySmall,
                            color = CrimsonRed,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    if (accountClosuresState.isNotEmpty()) {
                        var closureToReopen by remember { mutableStateOf<com.example.util.AccountClosure?>(null) }
                        var reopenReason by remember { mutableStateOf("") }
                        var reopenReasonError by remember { mutableStateOf<String?>(null) }

                        HorizontalDivider(color = LocalAppColors.current.border)
                        Text(
                            text = "الفترات المقفلة سابقاً (${accountClosuresState.size}):",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = LocalAppColors.current.text
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            accountClosuresState.take(5).forEach { closure ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = LocalAppColors.current.surface,
                                    border = BorderStroke(1.dp, LocalAppColors.current.border),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "${if (closure.isLocked) "🔒" else "🔓"} ${sdfCutoff.format(Date(closure.periodStartMs))} ← ${sdfCutoff.format(Date(closure.periodEndMs))}",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = LocalAppColors.current.text
                                            )
                                            Text(
                                                text = "الرصيد المدوّر: ${com.example.sync.MoneyUtils.formatNumber2(closure.netBalanceCarriedForward)} $cur",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = EmeraldGreen
                                            )
                                        }
                                        if (closure.isLocked) {
                                            TextButton(
                                                onClick = {
                                                    closureToReopen = com.example.util.AccountClosure.fromEntity(closure)
                                                    reopenReason = ""
                                                    reopenReasonError = null
                                                },
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("reopen_closure_button")
                                            ) {
                                                Text(
                                                    text = "فتح الإقفال",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = CrimsonRed
                                                )
                                            }
                                        } else {
                                            Text(
                                                text = "مفتوح",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = EmeraldGreen
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        closureToReopen?.let { targetClosure ->
                            AlertDialog(
                                onDismissRequest = { closureToReopen = null },
                                containerColor = LocalAppColors.current.surface,
                                title = {
                                    Text(
                                        text = "فتح الإقفال 🔓",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = LocalAppColors.current.text
                                    )
                                },
                                text = {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            text = "يرجى إدخال سبب فتح الإقفال (4 أحرف على الأقل):",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = LocalAppColors.current.textSub
                                        )
                                        OutlinedTextField(
                                            value = reopenReason,
                                            onValueChange = {
                                                reopenReason = it
                                                reopenReasonError = null
                                            },
                                            placeholder = { Text("مثال: تصحيح معاملة مفقودة") },
                                            singleLine = false,
                                            minLines = 2,
                                            isError = reopenReasonError != null,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("reopen_closure_reason_input")
                                        )
                                        reopenReasonError?.let { err ->
                                            Text(
                                                text = err,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = CrimsonRed,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                },
                                confirmButton = {
                                    Button(
                                        onClick = {
                                            if (reopenReason.trim().length < 4) {
                                                reopenReasonError = "يجب إدخال سبب لا يقل عن 4 أحرف."
                                            } else {
                                                val chosen = targetClosure
                                                val reasonText = reopenReason.trim()
                                                closureToReopen = null
                                                viewModel.reopenAccountClosure(chosen, reasonText)
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = CrimsonRed),
                                        modifier = Modifier.testTag("confirm_reopen_closure_button")
                                    ) {
                                        Text("تأكيد فتح الإقفال", color = Color.White, fontWeight = FontWeight.Bold)
                                    }
                                },
                                dismissButton = {
                                    OutlinedButton(onClick = { closureToReopen = null }) {
                                        Text("إلغاء", color = LocalAppColors.current.text)
                                    }
                                }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                val latestClosedCutoff = accountClosuresState.filter { it.isLocked }.maxOfOrNull { it.periodEndMs }
                val canConfirmClosure = !canWriteOperations || latestClosedCutoff == null ||
                    SalaryCalculationEngine.endOfDayMs(cutOffDateMs) > latestClosedCutoff
                Button(
                    onClick = {
                        showSettleConfirmDialog = false
                        if (!canWriteOperations) {
                            viewModel.openSubscriptionPaywall()
                        } else {
                            AdMobManager.showInterstitial(activity) {
                                viewModel.settleAndLockAccount(cutOffDateMs)
                            }
                        }
                    },
                    enabled = canConfirmClosure,
                    colors = ButtonDefaults.buttonColors(containerColor = CrimsonRed),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.testTag("confirm_account_closure_button")
                ) {
                    Text(
                        text = if (canWriteOperations) "تأكيد التصفية والإقفال 🔒" else "اشترك لتأكيد التصفية 🔒",
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { showSettleConfirmDialog = false },
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("إلغاء", color = LocalAppColors.current.text)
                }
            }
        )
    }

    // --- BACKUP DIALOG ---
    if (showBackupDialog) {
        BackupDialog(
            appLanguage = appPreferencesState.appLanguage,
            isBusy = isBackupRestoreBusy,
            canCreateBackup = registeredUsers.isNotEmpty() || !activeUser.isNullOrBlank(),
            lastBackupInfo = lastBackupFileInfo,
            savedBackups = savedBackupFiles,
            cloudBackupStatus = cloudBackupStatus,
            onCloudBackupNow = if (localAccountState?.isAuthenticatedUser == true) {
                { viewModel.triggerManualCloudBackup() }
            } else null,
            onRestoreCloudBackup = if (localAccountState?.isAuthenticatedUser == true) {
                { viewModel.restoreLatestCloudBackupFromStorage() }
            } else null,
            onDismiss = { showBackupDialog = false },
            onSaveToPhone = {
                viewModel.exportFullBackupToPhone()
            },
            onExportSafBackup = {
                createDocumentLauncher.launch(com.example.backup.BackupManager.getSuggestedFullBackupFileName())
            },
            onShareBackup = {
                viewModel.prepareFullBackupForShare(
                    onReady = { cacheFile, summary ->
                        try {
                            val uri = androidx.core.content.FileProvider.getUriForFile(
                                context,
                                "${context.packageName}.fileprovider",
                                cacheFile
                            )
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "application/gzip"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                putExtra(Intent.EXTRA_SUBJECT, "النسخة الاحتياطية الشاملة - تطبيق حساب العامل الذكي")
                                putExtra(
                                    Intent.EXTRA_TEXT,
                                    "ملف النسخة الاحتياطية (${summary.fileName}) يشمل ${summary.workersCount} عمال و${summary.operationsCount} عملية."
                                )
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "مشاركة ملف النسخة الاحتياطية:"))
                        } catch (e: Exception) {
                            fileOpNotification = Pair(
                                false,
                                AppErrorFormatter.withCode(
                                    "❌ تعذر فتح نافذة المشاركة: ${e.localizedMessage ?: "خطأ غير متوقع"}",
                                    AppErrorFormatter.exceptionCode("SHARE-OPEN", e)
                                )
                            )
                        }
                    },
                    onFailure = { err ->
                        fileOpNotification = Pair(false, err)
                    }
                )
            },
            onRestoreFromFile = { file ->
                viewModel.inspectBackupFromFile(file)
            },
            onBrowseExternalFile = {
                launchUniversalFilePicker(context, universalFilePickerLauncher) { errMsg ->
                    Toast.makeText(context, errMsg, Toast.LENGTH_LONG).show()
                    fileOpNotification = Pair(false, errMsg)
                }
            }
        )
    }

    pendingBackupInspection?.let { inspected ->
        BackupSelectionDialog(
            inspected = inspected,
            isBusy = isBackupRestoreBusy,
            isAuthenticatedUser = localAccountState?.isAuthenticatedUser == true,
            currentActiveWorker = activeUser,
            onConfirmRestore = { selectedWorkers ->
                viewModel.confirmPendingBackupRestore(selectedWorkers) { success, _ ->
                    if (success) {
                        hasGreeted = false
                        showBackupDialog = false
                    }
                }
            },
            onConfirmLegacyImport = { targetWorkerName ->
                viewModel.confirmLegacyLocalBackupImport(
                    targetWorkerName = targetWorkerName,
                    userConfirmed = true
                ) { success, _ ->
                    if (success) {
                        hasGreeted = false
                        showBackupDialog = false
                    }
                }
            },
            onCancel = {
                viewModel.cancelPendingBackupRestore()
            }
        )
    }

    // --- FILE OPERATION STATUS DIALOG ---
    if (fileOpNotification != null) {
        val (isSuccess, msg) = fileOpNotification!!
        AlertDialog(
            onDismissRequest = { fileOpNotification = null },
            containerColor = LocalAppColors.current.surface,
            titleContentColor = LocalAppColors.current.text,
            textContentColor = LocalAppColors.current.textSub,
            shape = AppDesignTokens.ShapeDialog,
            icon = {
                Icon(
                    imageVector = if (isSuccess) Icons.Default.CheckCircle else Icons.Default.Info,
                    contentDescription = null,
                    tint = if (isSuccess) EmeraldGreen else Color.Red,
                    modifier = Modifier.size(36.dp)
                )
            },
            title = {
                Text(
                    text = if (isSuccess) "نجاح العملية" else "تنبيه حالة العملية",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = LocalAppColors.current.text
                )
            },
            text = {
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalAppColors.current.textSub,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = { fileOpNotification = null },
                    colors = ButtonDefaults.buttonColors(containerColor = if (isSuccess) EmeraldGreen else EarnedBlue),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("حسناً", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    // --- APP GUIDE DIALOG ---
    if (showGuideDialog) {
        AppGuideDialog(
            onDismiss = { showGuideDialog = false }
        )
    }

    // --- APP UPDATE DIALOG ---
    if (showUpdateDialog) {
        AppUpdateDialog(
            updateInfoState = updateInfoState,
            onCheckUpdate = { viewModel.checkForUpdates(isManual = true) },
            onDismiss = { showUpdateDialog = false }
        )
    }

    // --- DEVELOPER INFO DIALOG ---
    if (showDeveloperInfoDialog) {
        DeveloperInfoDialog(
            appLanguage = appPreferencesState.appLanguage,
            onDismiss = { showDeveloperInfoDialog = false }
        )
    }

    // --- USER SETTINGS DIALOG ---
    if (showUserSettingsDialog) {
        UserSettingsDialog(
            currentSettings = settingsState ?: SalarySettings(),
            currencies = currenciesState,
            hasActiveFinancialTransactions = hasActiveFinancialTransactions,
            canWriteOperations = canWriteOperations,
            onRequireSubscription = {
                showUserSettingsDialog = false
                viewModel.openSubscriptionPaywall()
            },
            onAddCustomCurrency = { name, symbol, flag ->
                viewModel.addCustomCurrency(name, symbol, flag)
            },
            onDeleteCurrency = { item ->
                viewModel.deleteCurrency(item)
            },
            onOpenSalaryHistory = {
                showSalaryHistoryDialog = true
            },
            onOpenSpendingHistory = {
                showSpendingHistoryDialog = true
            },
            onOpenPieceTypes = {
                showPieceTypesDialog = true
            },
            onDismiss = { showUserSettingsDialog = false },
            onSave = { employeeName, salary, currency, standardSpending, startDate, autoAddDailySpending, isSpendingDeductedFromSalary, isWorkPaused, openingBalance, priorAbsences, priorSpendings, priorDraws, workMode, confirmCurrencyChange, contactPhone ->
                AdMobManager.showInterstitial(activity) {
                    val curr = settingsState ?: SalarySettings()
                    viewModel.updateSalarySettings(
                        salary = salary,
                        startDate = startDate,
                        currency = currency,
                        standardSpending = standardSpending,
                        priorAbsences = priorAbsences,
                        priorSpendings = priorSpendings,
                        priorDraws = priorDraws,
                        dailyReminderEnabled = curr.dailyReminderEnabled,
                        dailyReminderHour = curr.dailyReminderHour,
                        dailyReminderMinute = curr.dailyReminderMinute,
                        employeeName = employeeName,
                        voiceEnabled = appPreferencesState.voiceEnabled,
                        openingBalance = openingBalance,
                        securityEnabled = appSecurityState.isEnabled,
                        securityPin = "",
                        biometricEnabled = appSecurityState.isBiometricEnabled,
                        autoAddDailySpending = autoAddDailySpending,
                        isSpendingDeductedFromSalary = isSpendingDeductedFromSalary,
                        isWorkPaused = isWorkPaused,
                        themeMode = appPreferencesState.themeMode,
                        appLanguage = appPreferencesState.appLanguage,
                        workMode = workMode,
                        confirmCurrencyChangeWithSettlement = confirmCurrencyChange,
                        contactPhone = contactPhone
                    )
                }
                showUserSettingsDialog = false
            }
        )
    }

    // --- SALARY HISTORY DIALOG ---
    if (showSalaryHistoryDialog) {
        SalaryHistoryDialog(
            salaryHistories = salaryHistoriesState,
            currency = settingsState?.currency ?: "ريال",
            canWriteOperations = canWriteOperations,
            onRequireSubscription = {
                showSalaryHistoryDialog = false
                viewModel.openSubscriptionPaywall()
            },
            onAddHistory = { monthlySalary, effectiveStartDate, note ->
                viewModel.addSalaryHistory(monthlySalary, effectiveStartDate, note)
            },
            onDeleteHistory = { id ->
                viewModel.deleteSalaryHistory(id)
            },
            onDismiss = { showSalaryHistoryDialog = false }
        )
    }

    // --- SPENDING HISTORY DIALOG ---
    if (showSpendingHistoryDialog) {
        SpendingHistoryDialog(
            spendingHistories = spendingHistoriesState,
            currency = settingsState?.currency ?: "ريال",
            canWriteOperations = canWriteOperations,
            onRequireSubscription = {
                showSpendingHistoryDialog = false
                viewModel.openSubscriptionPaywall()
            },
            onAddHistory = { dailyAmount, effectiveStartDate, note, editingId ->
                viewModel.addSpendingHistory(dailyAmount, effectiveStartDate, note, editingId)
            },
            onDeleteHistory = { id ->
                viewModel.deleteSpendingHistory(id)
            },
            onDismiss = { showSpendingHistoryDialog = false }
        )
    }

    // --- APP SETTINGS DIALOG ---
    if (showSettingsDialog) {
        SettingsDialog(
            currentSettings = settingsState ?: SalarySettings(),
            currentAppSecurity = appSecurityState,
            currentAppPreferences = appPreferencesState,
            showIndividualWorkSchedules = !isEnterpriseMode,
            individualWorkSchedules = individualWorkSchedulesState,
            onSaveIndividualWorkSchedules = { updated ->
                viewModel.saveWorkSchedules(com.example.util.WorkScheduleScope.INDIVIDUAL, updated)
            },
            individualWorkShifts = individualWorkShiftsState,
            individualShiftDistributionMode = individualShiftDistributionModeState,
            onOpenIndividualWorkShifts = { showWorkShiftsDialog = true },
            onDismiss = { showSettingsDialog = false },
            onSave = { voiceEnabled, dailyReminderEnabled, dailyReminderHour, dailyReminderMinute, securityEnabled, securityPin, biometricEnabled, themeMode, appLanguage, payRestDay ->
                AdMobManager.showInterstitial(activity) {
                    viewModel.updateAppSecurity(securityEnabled, securityPin, biometricEnabled)
                    viewModel.updateAppPreferences(
                        voiceEnabled = voiceEnabled,
                        dailyReminderEnabled = dailyReminderEnabled,
                        dailyReminderHour = dailyReminderHour,
                        dailyReminderMinute = dailyReminderMinute,
                        themeMode = themeMode,
                        appLanguage = appLanguage,
                        payRestDay = payRestDay
                    )
                }
                showSettingsDialog = false
            }
        )
    }

    // Update dialog handled above by AppUpdateDialog

    // --- ADD TRANSACTION DIALOG ---
    if (showAddTxDialog) {
        AddTransactionDialog(
            settings = settingsState ?: SalarySettings(),
            pieceTypes = pieceTypesState,
            spendingHistories = spendingHistoriesState,
            salaryHistories = salaryHistoriesState,
            weeklySchedules = activeWeeklySchedules,
            workShifts = activeWorkShifts,
            shiftDistributionMode = activeShiftDistributionMode,
            existingTransactions = transactionsState,
            shiftSnapshots = activeShiftSnapshotsState,
            currentBalance = metricsState.netBalance,
            initialType = addTxInitialType,
            onDismiss = { showAddTxDialog = false },
            onSave = { type, amount, note, timestamp, withSpending ->
                AdMobManager.showInterstitial(activity) {
                    viewModel.addTransaction(type, amount, null, note, timestamp, withSpending)
                }
                showAddTxDialog = false
            },
            onSaveShiftAbsence = { shiftUuids, dayMs, note, withSpending ->
                AdMobManager.showInterstitial(activity) {
                    viewModel.addShiftAbsenceTransactions(shiftUuids, dayMs, note, withSpending)
                }
                showAddTxDialog = false
            },
            onSavePieceWork = { pieceType, quantity, note, timestamp ->
                AdMobManager.showInterstitial(activity) {
                    viewModel.addPieceWorkTransaction(pieceType, quantity, note, timestamp)
                }
                showAddTxDialog = false
            },
            onOpenManagePieces = {
                showAddTxDialog = false
                showPieceTypesDialog = true
            },
            onOpenSpendingHistory = {
                showAddTxDialog = false
                showSpendingHistoryDialog = true
            }
        )
    }

    // --- PIECE TYPES MANAGEMENT DIALOG ---
    if (showPieceTypesDialog) {
        PieceTypesDialog(
            pieceTypes = pieceTypesState,
            currency = (settingsState ?: SalarySettings()).currency,
            canWriteOperations = canWriteOperations,
            onRequireSubscription = {
                showPieceTypesDialog = false
                viewModel.openSubscriptionPaywall()
            },
            onDismiss = { showPieceTypesDialog = false },
            onAddPieceType = { name, unitPrice ->
                viewModel.addPieceType(name, unitPrice)
            },
            onUpdatePieceType = { pieceType ->
                viewModel.updatePieceType(pieceType)
            },
            onDeletePieceType = { id ->
                viewModel.deletePieceType(id)
            }
        )
    }

    // --- EDIT TRANSACTION DIALOG ---
    editingTransaction?.let { tx ->
        EditTransactionDialog(
            transaction = tx,
            currency = settingsState?.currency ?: "ريال يمني",
            weeklySchedules = activeWeeklySchedules,
            onDismiss = { editingTransaction = null },
            onSave = { updatedTx ->
                AdMobManager.showInterstitial(activity) {
                    viewModel.updateTransaction(updatedTx)
                }
            },
            onDelete = { txToDelete ->
                viewModel.deleteTransaction(txToDelete)
            }
        )
    }

    if (showAccountSyncDialog) {
        AccountSyncDialog(
            account = localAccountState,
            pendingCount = pendingSyncCount,
            isSyncing = isSyncingNow,
            syncStatus = lastSyncStatus,
            onSyncNow = { viewModel.triggerManualSync() },
            onSaveProfile = { name, contact -> viewModel.updateCloudProfileIdentity(name, contact) },
            isRecovering = isCloudRecoveryBusy,
            onRecoverFromCloud = {
                if (localAccountState?.isAuthenticatedUser == true) {
                    viewModel.recoverAccountsFromCloud()
                } else {
                    showAccountSyncDialog = false
                    viewModel.clearCloudAuthError()
                    showCloudAuthDialog = true
                }
            },
            onOpenAuth = {
                showAccountSyncDialog = false
                viewModel.clearCloudAuthError()
                showCloudAuthDialog = true
            },
            onOpenPlans = {
                showAccountSyncDialog = false
                viewModel.openSubscriptionPaywall()
            },
            onOpenAdminDashboard = {
                showAccountSyncDialog = false
                if (localAccountState?.isAdmin == true && localAccountState?.isAuthenticatedUser == true) {
                    viewModel.clearAdminError()
                    showAdminDashboardDialog = true
                    viewModel.loadAdminDashboard()
                }
            },
            onSignOut = {
                showAdminDashboardDialog = false
                viewModel.signOutCloudAccount()
            },
            workersCount = registeredUsers.count { !viewModel.isWorkerArchived(it) }.coerceAtLeast(1),
            cloudBackupStatus = cloudBackupStatus,
            myInviteCode = myInviteCode,
            onTriggerCloudBackup = { viewModel.triggerManualCloudBackup() },
            onRestoreCloudBackup = { viewModel.restoreLatestCloudBackupFromStorage() },
            phoneLinkState = phoneLinkState,
            isPhoneLinkBusy = cloudAuthBusy && activeAuthMethod == "PHONE_LINK",
            phoneLinkError = cloudAuthError,
            onStartPhoneLink = { initialPhone -> viewModel.startPhoneLinkFlow(initialPhone) },
            onUpdatePhoneLinkDigits = { raw -> viewModel.updatePhoneLinkDigits(raw) },
            onSendPhoneLinkOtp = { viewModel.sendPhoneLinkOtp() },
            onConfirmPhoneLinkOtp = { otp -> viewModel.confirmPhoneLinkOtp(otp) },
            onCancelPhoneLink = { viewModel.resetPhoneLinkFlow() },
            onDismiss = {
                viewModel.resetPhoneLinkFlow()
                showAccountSyncDialog = false
            }
        )
    }

    if (showAdminDashboardDialog && localAccountState?.isAdmin == true && localAccountState?.isAuthenticatedUser == true) {
        AdminDashboardDialog(
            account = localAccountState,
            snapshot = adminSnapshot,
            isLoading = isAdminLoading,
            errorMessage = adminError,
            isOfflineError = adminIsOfflineError,
            onRefresh = { viewModel.loadAdminDashboard() },
            onUpdateUserAccess = { uid, st, until, ops, grace, note, rsn, onOk ->
                viewModel.adminUpdateUserAccess(uid, st, until, ops, grace, note, rsn, onOk)
            },
            onManualActivate = { uid, planId, days, rsn, onOk ->
                viewModel.adminManualActivateSubscription(uid, planId, days, rsn, onOk)
            },
            onManagePlan = { id, code, name, desc, period, price, curr, days, disc, active, currName, currSymbol, onOk ->
                viewModel.adminManagePlan(id, code, name, desc, period, price, curr, days, disc, active, currName, currSymbol, onOk)
            },
            onUpdateTrialConfig = { mode, days, ops, trigger, grace, support, wa, instructions, onOk ->
                viewModel.adminUpdateTrialConfig(mode, days, ops, trigger, grace, support, wa, instructions, onOk)
            },
            onReviewPayment = { pid, decision, days, exp, rsn, onOk ->
                viewModel.adminReviewPayment(pid, decision, days, exp, rsn, onOk)
            },
            onLoadMorePayments = { viewModel.loadMoreAdminPayments() },
            onLoadMoreActions = { viewModel.loadMoreAdminActions() },
            onSetWorkerSuspended = { workerAccountId, suspend, reason, onOk ->
                viewModel.adminSetWorkerSuspended(workerAccountId, suspend, reason, onOk)
            },
            onUpdateUserTier = { uid, tier, maxW, rsn, onOk ->
                viewModel.adminUpdateUserTier(uid, tier, maxW, rsn, onOk)
            },
            onManagePlanExtended = { id, code, name, desc, period, price, curr, days, disc, active, currName, currSymbol, tier, maxW, opsLim, feats, onOk ->
                viewModel.adminManagePlanExtended(id, code, name, desc, period, price, curr, days, disc, active, currName, currSymbol, tier, maxW, opsLim, feats, onOk)
            },
            onGrantReferralReward = { req, onOk ->
                viewModel.adminGrantReferralReward(req, onOk)
            },
            onRetryRewardSms = { smsId, reason, onOk ->
                viewModel.adminRetryRewardSms(smsId, reason, onOk)
            },
            onDismiss = { showAdminDashboardDialog = false }
        )
    }

    if (showCloudAuthDialog && !requiresMandatoryPhoneLink) {
        CloudAuthDialog(
            account = localAccountState,
            isBusy = cloudAuthBusy,
            activeAuthMethod = activeAuthMethod,
            errorMessage = cloudAuthError,
            phoneOtpState = phoneOtpState,
            initialReferralCode = com.example.sync.SyncManager.getPendingReferralCode(context).orEmpty(),
            onReferralCodeEntered = { code ->
                com.example.sync.SyncManager.setPendingReferralCode(context, code)
            },
            onRegister = { name, contact, pass ->
                viewModel.registerCloudAccount(name, contact, pass) {
                    showCloudAuthDialog = false
                }
            },
            onSignIn = { contact, pass ->
                viewModel.signInCloudAccount(contact, pass) {
                    showCloudAuthDialog = false
                    userRequestedAccountSwitch = false
                    hasGreeted = false
                }
            },
            onGoogleSignIn = {
                viewModel.signInWithGoogleNative(activity ?: context)
            },
            showGoogleBrowserFallback = offerGoogleBrowserFallback,
            onGoogleBrowserSignIn = {
                viewModel.launchGoogleBrowserSignIn {
                    launchGoogleOAuthSheet(activity ?: context, viewModel)
                }
            },
            onSelectPhoneCountry = { country ->
                viewModel.selectPhoneCountry(country)
            },
            onUpdatePhoneDigits = { rawDigits ->
                viewModel.updatePhoneLocalDigits(rawDigits)
            },
            onSendPhoneOtp = {
                viewModel.sendPhoneSignupOtp()
            },
            onVerifyPhoneOtp = { otpCode ->
                viewModel.verifyPhoneSignupOtp(otpCode)
            },
            onCompletePhoneOtp = { displayName, password, confirmPassword, refCode ->
                viewModel.completePhoneOtpSignup(
                    displayName = displayName,
                    password = password,
                    confirmPassword = confirmPassword,
                    referredByCode = refCode
                ) {
                    showCloudAuthDialog = false
                    userRequestedAccountSwitch = false
                    hasGreeted = false
                }
            },
            onResetPhoneOtp = { keepDigits ->
                viewModel.resetPhoneOtpFlow(keepPhoneDigits = keepDigits)
            },
            onPhoneSignIn = { phoneE164, pass ->
                viewModel.signInCloudAccount(phoneE164, pass) {
                    showCloudAuthDialog = false
                    userRequestedAccountSwitch = false
                    hasGreeted = false
                }
            },
            onClearError = {
                viewModel.clearCloudAuthError()
            },
            passwordResetState = passwordResetState,
            onOpenPasswordReset = { isPhoneMode, prefillEmail, prefillPhone ->
                viewModel.resetPasswordRecoveryState(isPhoneMode, prefillEmail, prefillPhone)
            },
            onCancelPasswordReset = {
                viewModel.closePasswordRecovery()
            },
            onUpdatePasswordResetEmail = { email ->
                viewModel.updatePasswordResetEmail(email)
            },
            onUpdatePasswordResetPhoneDigits = { raw ->
                viewModel.updatePasswordResetPhoneDigits(raw)
            },
            onSendPasswordResetEmail = {
                viewModel.sendEmailPasswordReset()
            },
            onSendPasswordResetPhoneOtp = {
                viewModel.sendPhonePasswordResetOtp()
            },
            onVerifyPasswordResetPhoneOtp = { otp ->
                viewModel.verifyPhonePasswordResetOtp(otp)
            },
            onCompletePasswordResetPhone = { newPass, confirmPass ->
                viewModel.completePhonePasswordReset(newPass, confirmPass) {
                    showCloudAuthDialog = false
                    userRequestedAccountSwitch = false
                    hasGreeted = false
                }
            },
            operationFeedback = operationFeedback,
            onDismissFeedback = { operationFeedback = null },
            onDismiss = {
                viewModel.clearCloudAuthError()
                viewModel.closePasswordRecovery()
                showCloudAuthDialog = false
            }
        )
    }

    if (requireSubscriptionPaywall) {
        SubscriptionPaywallDialog(
            account = localAccountState,
            plans = cachedPlansState,
            payments = cachedPaymentsState,
            isBusy = cloudAuthBusy || isPlansRefreshing,
            plansSyncError = plansSyncError,
            onSubmitManualPayment = { plan, ref, note, onPrepared ->
                viewModel.submitManualTransferPayment(plan, ref, note, onPrepared)
            },
            onRefreshStatus = { viewModel.refreshSubscriptionStatus(isManual = true) },
            onOpenAuth = {
                viewModel.dismissSubscriptionPaywall()
                viewModel.clearCloudAuthError()
                showCloudAuthDialog = true
            },
            onExportBackup = {
                viewModel.dismissSubscriptionPaywall()
                viewModel.refreshSavedBackupFiles()
                showBackupDialog = true
            },
            onDismiss = { viewModel.dismissSubscriptionPaywall() }
        )
    }

    subscriptionActivatedNotice?.let { notice ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissSubscriptionActivatedNotice() },
            modifier = Modifier.testTag("subscription_activated_dialog"),
            containerColor = LocalAppColors.current.surface,
            titleContentColor = LocalAppColors.current.text,
            textContentColor = LocalAppColors.current.textSub,
            shape = AppDesignTokens.ShapeDialog,
            icon = {
                Icon(
                    imageVector = Icons.Default.Verified,
                    contentDescription = null,
                    tint = EmeraldGreen,
                    modifier = Modifier.size(38.dp)
                )
            },
            title = {
                Text(
                    text = notice.title.ifBlank { com.example.util.MessageTemplateId.SUBSCRIPTION_ACTIVATED.titleArabic },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = LocalAppColors.current.text,
                    textAlign = TextAlign.Center
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = notice.body.ifBlank {
                            "تمت الموافقة على اشتراكك وتفعيل باقة (${notice.planName}) بنجاح."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalAppColors.current.text
                    )
                    if (notice.expiryLabel.isNotBlank()) {
                        Surface(
                            color = EmeraldGreen.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "صلاحية الباقة حتى: ${notice.expiryLabel}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = EmeraldGreen,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.dismissSubscriptionActivatedNotice() },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("subscription_activated_dismiss_button")
                ) {
                    Text("رائع، متابعة", color = Color.White, fontWeight = FontWeight.Bold)
                }
            }
        )
    }

    // --- PRINT WORKERS OPTIONS DIALOG (DATE & PERSON SELECTION) ---
    if (showPrintWorkersOptionsDialog) {
        val usersList = if (registeredUsers.isEmpty()) {
            activeUser?.let { listOf(it) } ?: emptyList()
        } else {
            registeredUsers
        }
        PrintWorkersOptionsDialog(
            registeredUsers = usersList,
            activeUser = activeUser,
            onDismiss = { showPrintWorkersOptionsDialog = false },
            onConfirmPrint = { cutoffDateMs, selectedWorkers ->
                showPrintWorkersOptionsDialog = false
                coroutineScope.launch {
                    val balances = viewModel.getAllWorkersBalances(
                        cutoffDateMs = cutoffDateMs,
                        selectedWorkerNames = selectedWorkers
                    )
                    if (balances.isEmpty()) {
                        Toast.makeText(
                            context,
                            AppErrorFormatter.withCode("لم يتم العثور على بيانات للعمال المحددين", "PDF-NO-WORKERS"),
                            Toast.LENGTH_LONG
                        ).show()
                    } else {
                        val act = context.findActivity()
                        if (act != null) {
                            AdMobManager.showInterstitialAd(act) {
                                PdfPrintHelper.printWorkerBalancesReport(context, balances, cutoffDateMs)
                            }
                        } else {
                            PdfPrintHelper.printWorkerBalancesReport(context, balances, cutoffDateMs)
                        }
                    }
                }
            }
        )
    }
    if (!showCloudAuthDialog) {
        OperationStatusFeedbackOverlay(
            feedback = operationFeedback,
            onDismiss = { operationFeedback = null }
        )
    }
    }
    }
    }
}

@Composable
fun WelcomeSection(
    settings: SalarySettings,
    onPrintPdfClick: () -> Unit = {},
    onManageLeavesClick: () -> Unit = {},
    onManagePiecesClick: () -> Unit = {},
    onAddPieceWorkClick: () -> Unit = {}
) {
    val dateString = BrandFormat.formatDate(System.currentTimeMillis())
    val isPieceMode = settings.workMode == "PIECE"

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.surface),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, LocalAppColors.current.border),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CalendarToday,
                        contentDescription = null,
                        tint = EmeraldGreen,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = dateString,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = LocalAppColors.current.text
                    )
                }

                Surface(
                    color = (if (isPieceMode) EmeraldGreen else EarnedBlue).copy(alpha = 0.14f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, (if (isPieceMode) EmeraldGreen else EarnedBlue).copy(alpha = 0.45f))
                ) {
                    Text(
                        text = if (isPieceMode) "🧵 بالقطعة" else "📅 بالشهر",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (isPieceMode) EmeraldGreen else EarnedBlue,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isPieceMode) {
                    Button(
                        onClick = onAddPieceWorkClick,
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier
                            .weight(1.2f)
                            .heightIn(min = 48.dp)
                            .testTag("add_piece_work_button")
                    ) {
                        Text(
                            text = "➕ تسجيل إنتاج اليوم",
                            color = Color.White,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }

                    OutlinedButton(
                        onClick = onManagePiecesClick,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = EmeraldGreen),
                        border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.6f)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("manage_piece_prices_button")
                    ) {
                        Text(
                            text = "✂️ أسعار القطع",
                            color = EmeraldGreen,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                } else {
                    OutlinedButton(
                        onClick = onManageLeavesClick,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = AmberOrange),
                        border = BorderStroke(1.dp, AmberOrange.copy(alpha = 0.5f)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("manage_leaves_button")
                    ) {
                        Icon(Icons.Default.BeachAccess, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("سجل الإجازات 🏖️", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
fun ImageBannerSection() {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .height(140.dp)
            .clip(RoundedCornerShape(16.dp)),
        elevation = CardDefaults.cardElevation(defaultElevation = 4.dp)
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Image(
                painter = painterResource(id = R.drawable.financial_safe_banner),
                contentDescription = "الخزنة المالية",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
            // Gentle overlay for luxury finish
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f))
                        )
                    )
            )
            Text(
                text = "حافظ على فلوسك وراتبك بأمان",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp)
            )
        }
    }
}

@Composable
fun BalanceDial(
    metrics: SalaryMetrics,
    currency: String,
    onSpeakClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val brand = com.example.ui.theme.LocalBrandColors.current
    val isNegative = metrics.netBalance < -0.001
    val amountColor = if (isNegative) brand.danger else brand.textPrimary
    val formattedNet = BrandFormat.signedIntAmount(metrics.netBalance).removePrefix("+")
    val updatedDate = remember { BrandFormat.formatDate(System.currentTimeMillis()) }

    val totalScale = maxOf(
        metrics.accumulatedEarned + metrics.todayPendingEarned + metrics.totalDeposits,
        metrics.totalSpendings + metrics.totalDraws,
        1.0
    )
    val absenceBarRef = maxOf(metrics.absenceCount, 30.0)

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("balance_analytics_card"),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = brand.card),
        border = BorderStroke(1.dp, brand.divider),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "صافي المستحق لك",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.5.sp),
                        color = brand.textSecondary
                    )
                    Text(
                        text = formattedNet,
                        style = MaterialTheme.typography.displayLarge.copy(
                            fontSize = 38.sp,
                            lineHeight = 44.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        color = amountColor,
                        maxLines = 1
                    )
                    Text(
                        text = currency,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                        color = brand.textSecondary
                    )
                    Text(
                        text = "آخر تحديث: $updatedDate",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                        color = brand.textSecondary
                    )
                }
                IconButton(
                    onClick = onSpeakClick,
                    modifier = Modifier
                        .size(48.dp)
                        .background(brand.cardAlt, CircleShape)
                        .testTag("speak_balance_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.VolumeUp,
                        contentDescription = "استمع للرصيد المالي",
                        tint = brand.primary,
                        modifier = Modifier.size(21.dp)
                    )
                }
            }

            HorizontalDivider(color = brand.divider)

            // 5 fixed-order horizontal analytics bars matching Screen 01
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                HorizontalAnalyticsBarRow(
                    label = "المستحقات المتراكمة",
                    valueText = BrandFormat.intAmount(metrics.accumulatedEarned),
                    fraction = (metrics.accumulatedEarned.coerceAtLeast(0.0) / totalScale).toFloat(),
                    color = brand.deposit,
                    testTag = "accumulated_dues_card"
                )
                HorizontalAnalyticsBarRow(
                    label = "المصروفات اليومية",
                    valueText = BrandFormat.intAmount(metrics.totalSpendings),
                    fraction = (metrics.totalSpendings.coerceAtLeast(0.0) / totalScale).toFloat(),
                    color = brand.spending
                )
                HorizontalAnalyticsBarRow(
                    label = "السحوبات والسلف",
                    valueText = BrandFormat.intAmount(metrics.totalDraws),
                    fraction = (metrics.totalDraws.coerceAtLeast(0.0) / totalScale).toFloat(),
                    color = brand.draw
                )
                val absDaysInt = metrics.absenceCount.toInt()
                HorizontalAnalyticsBarRow(
                    label = "أيام الغياب",
                    valueText = "$absDaysInt يوم",
                    fraction = (metrics.absenceCount.coerceAtLeast(0.0) / absenceBarRef).toFloat(),
                    color = brand.absence
                )
                HorizontalAnalyticsBarRow(
                    label = "مستحقات معلقة",
                    valueText = BrandFormat.intAmount(metrics.todayPendingEarned),
                    fraction = (metrics.todayPendingEarned.coerceAtLeast(0.0) / totalScale).toFloat(),
                    color = brand.pending,
                    testTag = "today_pending_dues_card"
                )
            }
        }
    }
}

@Composable
private fun HorizontalAnalyticsBarRow(
    label: String,
    valueText: String,
    fraction: Float,
    color: Color,
    testTag: String? = null
) {
    val brand = com.example.ui.theme.LocalBrandColors.current
    val targetFraction = fraction.coerceIn(0f, 1f)
    val animatedFraction by androidx.compose.animation.core.animateFloatAsState(
        targetValue = targetFraction,
        animationSpec = androidx.compose.animation.core.tween(durationMillis = 480),
        label = "analytics_bar_$label"
    )

    Column(
        modifier = (if (testTag != null) Modifier.testTag(testTag) else Modifier).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(color, CircleShape)
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                    fontWeight = FontWeight.Medium,
                    color = brand.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = valueText,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.5.sp),
                fontWeight = FontWeight.SemiBold,
                color = brand.textPrimary,
                maxLines = 1
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(brand.cardAlt)
        ) {
            if (animatedFraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animatedFraction.coerceAtLeast(0.025f))
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(999.dp))
                        .background(color)
                )
            }
        }
    }
}

@Composable
fun StatsSection(metrics: SalaryMetrics, currency: String) {
    val brand = com.example.ui.theme.LocalBrandColors.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Two side-by-side summary cards matching Screen 01
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                color = brand.card,
                border = BorderStroke(1.dp, brand.divider)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .background(brand.deposit, CircleShape)
                        )
                        Text(
                            text = "رصيد سابق",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                            color = brand.textSecondary,
                            maxLines = 1
                        )
                    }
                    Text(
                        text = "${BrandFormat.intAmount(metrics.openingBalance)} ريال",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 16.sp
                        ),
                        color = brand.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Surface(
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(12.dp),
                color = brand.card,
                border = BorderStroke(1.dp, brand.divider)
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .background(brand.deposit, CircleShape)
                        )
                        Text(
                            text = if (metrics.workMode == "PIECE") "إجمالي القطع" else "آخر راتب",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                            color = brand.textSecondary,
                            maxLines = 1
                        )
                    }
                    val rightValue = if (metrics.workMode == "PIECE") {
                        "${metrics.totalPiecesProduced.toInt()} قطعة"
                    } else {
                        "${BrandFormat.intAmount(metrics.earnedSalary)} ريال"
                    }
                    Text(
                        text = rightValue,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 16.sp
                        ),
                        color = brand.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (metrics.workMode == "PIECE" && metrics.pieceTypeSummaries.isNotEmpty()) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("piece_type_breakdown_card"),
                colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.surface),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.4f))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val totalPiecesFormatted = if (metrics.totalPiecesProduced % 1.0 == 0.0) {
                            metrics.totalPiecesProduced.toInt().toString()
                        } else {
                            String.format(Locale.US, "%.1f", metrics.totalPiecesProduced)
                        }
                        Text(
                            text = "🧵 تقرير الإنتاج حسب نوع القطعة",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = EmeraldGreen
                        )
                        Surface(
                            color = EmeraldGreen.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text(
                                text = "$totalPiecesFormatted قطعة",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = EmeraldGreen,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    HorizontalDivider(color = LocalAppColors.current.border.copy(alpha = 0.5f))

                    metrics.pieceTypeSummaries.forEach { item: PieceProductionSummary ->
                        val qtyStr = if (item.totalQuantity % 1.0 == 0.0) {
                            item.totalQuantity.toInt().toString()
                        } else {
                            String.format(Locale.US, "%.1f", item.totalQuantity)
                        }
                        val priceStr = if (item.unitPrice > 0.0) "${String.format(Locale.US, "%,d", item.unitPrice.toInt())} $currency" else "-"
                        val earnedStr = "+${String.format(Locale.US, "%,d", item.totalEarned.toInt())} $currency"
                        Surface(
                            color = LocalAppColors.current.bg,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(0.5.dp, LocalAppColors.current.border.copy(alpha = 0.6f))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.pieceName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = LocalAppColors.current.text
                                    )
                                    Text(
                                        text = "الكمية: $qtyStr قطعة × السعر: $priceStr",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = LocalAppColors.current.textSub
                                    )
                                }
                                Text(
                                    text = earnedStr,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = EmeraldGreen
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun StatCard(
    title: String,
    value: String,
    unit: String,
    color: Color,
    icon: ImageVector,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.surface),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, color.copy(alpha = 0.3f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = LocalAppColors.current.textSub,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = color,
                    modifier = Modifier.size(20.dp)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Start,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = color,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (unit.isNotEmpty()) {
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = unit,
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalAppColors.current.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun VoiceInputSection(
    isListening: Boolean,
    isRecording: Boolean,
    speechInput: String,
    isPieceMode: Boolean = false,
    onRecordClick: () -> Unit
) {
    val brand = com.example.ui.theme.LocalBrandColors.current
    val accent = if (isRecording) brand.danger else brand.primary

    Surface(
        onClick = onRecordClick,
        shape = RoundedCornerShape(12.dp),
        color = if (isRecording) brand.danger.copy(alpha = 0.12f) else brand.cardAlt,
        border = BorderStroke(1.dp, if (isRecording) brand.danger else brand.divider),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("voice_input_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(44.dp)
                        .background(accent, CircleShape)
                ) {
                    Icon(
                        imageVector = if (isRecording) Icons.Default.Stop else Icons.Default.Mic,
                        contentDescription = "تسجيل بالصوت",
                        tint = if (brand.isDark && !isRecording) Color(0xFF032317) else Color.White,
                        modifier = Modifier.size(21.dp)
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = if (isRecording) "جاري التسجيل... اضغط للإيقاف" else "تسجيل بالصوت",
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.5.sp
                        ),
                        color = if (isRecording) brand.danger else brand.textPrimary
                    )
                    Text(
                        text = if (isRecording) "تكلم الآن لتسجيل العملية مباشرة" else "قل: صرفة 1,500 — ويُسجَّل فوراً",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                        color = brand.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            AnimatedVisibility(visible = speechInput.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = brand.card,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "سمعتك تقول: \"$speechInput\"",
                        style = MaterialTheme.typography.bodySmall,
                        color = brand.textSecondary,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun QuickActionsSection(
    settings: SalarySettings,
    spendingHistories: List<SpendingHistory> = emptyList(),
    onSpendingClick: (Double) -> Unit,
    onDrawClick: () -> Unit = {},
    onDepositClick: () -> Unit = {},
    onAbsenceClick: () -> Unit,
    onPieceWorkClick: () -> Unit = {}
) {
    val brand = com.example.ui.theme.LocalBrandColors.current
    val standardSpending = SalaryCalculationEngine.resolveSpendingAmountForDay(
        System.currentTimeMillis(),
        settings,
        spendingHistories
    )
    val isPieceMode = settings.workMode == "PIECE"

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "إضافة سريعة",
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.5.sp
            ),
            color = brand.textPrimary
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            QuickTileCard(
                label = "صرفة",
                accent = brand.spending,
                icon = Icons.Default.ReceiptLong,
                onClick = { onSpendingClick(standardSpending) },
                testTag = "quick_add_spending",
                modifier = Modifier.weight(1f)
            )
            QuickTileCard(
                label = "سحبية",
                accent = brand.draw,
                icon = Icons.Default.NorthEast,
                onClick = onDrawClick,
                testTag = "quick_add_draw",
                modifier = Modifier.weight(1f)
            )
            QuickTileCard(
                label = "إيداع",
                accent = brand.deposit,
                icon = Icons.Default.BarChart,
                onClick = onDepositClick,
                testTag = "quick_add_deposit",
                modifier = Modifier.weight(1f)
            )
            if (isPieceMode) {
                QuickTileCard(
                    label = "قطع",
                    accent = brand.absence,
                    icon = Icons.Default.ContentCut,
                    onClick = onPieceWorkClick,
                    testTag = "quick_add_piece",
                    modifier = Modifier.weight(1f)
                )
            } else {
                QuickTileCard(
                    label = "غياب",
                    accent = brand.absence,
                    icon = Icons.Default.EventBusy,
                    onClick = onAbsenceClick,
                    testTag = "quick_add_absence",
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun QuickTileCard(
    label: String,
    accent: Color,
    icon: ImageVector,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier
) {
    val brand = com.example.ui.theme.LocalBrandColors.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = brand.card,
        border = BorderStroke(1.dp, brand.divider),
        modifier = modifier
            .height(82.dp)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .background(accent.copy(alpha = 0.14f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = accent,
                    modifier = Modifier.size(18.dp)
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.5.sp
                ),
                color = brand.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun QuickActionCard(
    title: String,
    amountText: String,
    accentColor: Color,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    QuickTileCard(
        label = title,
        accent = accentColor,
        icon = icon,
        onClick = onClick,
        testTag = "quick_action_card",
        modifier = modifier
    )
}

@Composable
fun TransactionsFeedSection(
    transactions: List<Transaction>,
    currency: String,
    isPlayingId: Int?,
    shiftSnapshots: Map<String, com.example.util.ShiftAbsenceSnapshot> = emptyMap(),
    onPlayVoice: (Transaction) -> Unit,
    onStopAudio: () -> Unit,
    onViewAllClick: () -> Unit = {},
    onCardClick: (Transaction) -> Unit
) {
    val brand = com.example.ui.theme.LocalBrandColors.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "آخر العمليات",
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.5.sp
                ),
                color = brand.textPrimary
            )
            Text(
                text = "عرض الكل",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp
                ),
                color = brand.primary,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clickable(onClick = onViewAllClick)
                    .padding(horizontal = 6.dp, vertical = 4.dp)
                    .testTag("home_view_all_operations")
            )
        }

        if (transactions.isEmpty()) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = brand.card,
                border = BorderStroke(1.dp, brand.divider)
            ) {
                Text(
                    text = "لا توجد عمليات مسجلة حتى الآن",
                    color = brand.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        } else {
            val recentTxs = remember(transactions) {
                transactions.filter { !it.isDeleted }.sortedByDescending { it.timestamp }.take(6)
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                recentTxs.forEach { tx ->
                    TransactionItem(
                        transaction = tx,
                        currency = currency,
                        isPlaying = isPlayingId == tx.id,
                        shiftSnapshot = shiftSnapshots[tx.clientUuid],
                        onPlayVoice = { onPlayVoice(tx) },
                        onStopAudio = onStopAudio,
                        onCardClick = { onCardClick(tx) }
                    )
                }
            }
        }
    }
}

@Composable
fun TransactionItem(
    transaction: Transaction,
    currency: String,
    isPlaying: Boolean,
    shiftSnapshot: com.example.util.ShiftAbsenceSnapshot? = null,
    onPlayVoice: () -> Unit,
    onStopAudio: () -> Unit,
    onCardClick: () -> Unit
) {
    val brand = com.example.ui.theme.LocalBrandColors.current
    val dateStr = BrandFormat.formatDate(transaction.timestamp)

    val color = when (transaction.type) {
        "SPENDING" -> brand.spending
        "DRAW" -> brand.draw
        "ABSENCE" -> brand.absence
        "DEPOSIT", "PIECE_WORK" -> brand.deposit
        "OPENING_BALANCE", "SETTLEMENT" -> if (transaction.amount >= 0) brand.deposit else brand.danger
        else -> brand.pending
    }

    val icon = when (transaction.type) {
        "SPENDING" -> Icons.Default.ReceiptLong
        "DRAW" -> Icons.Default.AccountBalanceWallet
        "ABSENCE" -> Icons.Default.EventBusy
        "DEPOSIT" -> Icons.Default.Paid
        "PIECE_WORK" -> Icons.Default.ContentCut
        "OPENING_BALANCE" -> Icons.Default.AccountBalance
        "SETTLEMENT" -> Icons.Default.Lock
        else -> Icons.Default.CheckCircle
    }

    val typeLabel = when (transaction.type) {
        "SPENDING" -> "صرفة"
        "DRAW" -> "سحبية"
        "ABSENCE" -> if (shiftSnapshot != null) "غياب وردية: ${shiftSnapshot.shiftName}" else "غياب"
        "DEPOSIT" -> "إيداع"
        "PIECE_WORK" -> if (!transaction.pieceName.isNullOrBlank()) "إنتاج: ${transaction.pieceName}" else "إنتاج بالقطعة"
        "OPENING_BALANCE" -> if (transaction.amount >= 0) "رصيد افتتاحي (له)" else "رصيد افتتاحي (عليه)"
        "SETTLEMENT" -> "تصفية حساب"
        else -> "عملية"
    }

    val amountLabel = when (transaction.type) {
        "ABSENCE" -> {
            val ded = shiftSnapshot?.salaryDeductionAmount ?: 0.0
            if (ded > 0.0) "\u2212${BrandFormat.intAmount(ded)} $currency" else "بلا خصم"
        }
        "SPENDING", "DRAW" -> "\u2212${BrandFormat.intAmount(transaction.amount)} $currency"
        "DEPOSIT", "PIECE_WORK" -> "+${BrandFormat.intAmount(transaction.amount)} $currency"
        else -> "${BrandFormat.signedIntAmount(transaction.amount)} $currency"
    }
    val amountColor = when (transaction.type) {
        "DEPOSIT", "PIECE_WORK" -> brand.deposit
        "SPENDING", "DRAW" -> brand.danger
        "ABSENCE" -> if ((shiftSnapshot?.salaryDeductionAmount ?: 0.0) > 0.0) brand.absence else brand.textSecondary
        else -> if (transaction.amount >= 0) brand.deposit else brand.danger
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCardClick() },
        color = brand.card,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, brand.divider)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(color.copy(alpha = 0.14f), shape = RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = typeLabel,
                    tint = color,
                    modifier = Modifier.size(19.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = typeLabel,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.5.sp
                    ),
                    color = brand.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = dateStr,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                    color = brand.textSecondary
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (transaction.voiceNotePath != null) {
                    IconButton(
                        onClick = { if (isPlaying) onStopAudio() else onPlayVoice() },
                        modifier = Modifier.size(48.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .background(
                                    if (isPlaying) brand.danger.copy(alpha = 0.16f) else brand.primary.copy(alpha = 0.14f),
                                    CircleShape
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                                contentDescription = "تشغيل المذكرة الصوتية",
                                tint = if (isPlaying) brand.danger else brand.primary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }

                Text(
                    text = amountLabel,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp
                    ),
                    color = amountColor,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun ReportActionSection(
    onShareClick: () -> Unit,
    onPrintClick: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Core print & export PDF action (full width, premium design)
        Button(
            onClick = onPrintClick,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .testTag("print_pdf_button"),
            colors = ButtonDefaults.buttonColors(
                containerColor = EmeraldGreen,
                contentColor = Color.White
            ),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.2f))
        ) {
            Icon(
                imageVector = Icons.Default.Print,
                contentDescription = "طباعة الكشف كـ PDF",
                tint = Color.White,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "طباعة وتصدير الكشف كـ PDF",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }

        // Export/Share button (now full-width)
        Button(
            onClick = onShareClick,
            modifier = Modifier
                .fillMaxWidth()
                .height(50.dp)
                .testTag("share_button"),
            colors = ButtonDefaults.buttonColors(containerColor = EarnedBlue),
            shape = RoundedCornerShape(12.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Share,
                contentDescription = null,
                tint = Color.White
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "مشاركة نصية",
                fontWeight = FontWeight.Bold,
                color = Color.White
            )
        }
    }
}

@Composable
fun AddTransactionDialog(
    settings: SalarySettings,
    pieceTypes: List<PieceType> = emptyList(),
    spendingHistories: List<SpendingHistory> = emptyList(),
    salaryHistories: List<SalaryHistory> = emptyList(),
    weeklySchedules: List<com.example.util.WeeklyWorkSchedule> = emptyList(),
    workShifts: List<com.example.util.WorkShift> = emptyList(),
    shiftDistributionMode: com.example.util.ShiftDistributionMode = com.example.util.ShiftDistributionMode.BY_HOURS,
    existingTransactions: List<Transaction> = emptyList(),
    shiftSnapshots: Map<String, com.example.util.ShiftAbsenceSnapshot> = emptyMap(),
    currentBalance: Double = 0.0,
    initialType: String? = null,
    onDismiss: () -> Unit,
    onSave: (type: String, amount: Double, note: String, timestamp: Long, withSpending: Boolean) -> Unit,
    onSaveShiftAbsence: (shiftUuids: List<String>, dayMs: Long, note: String, withSpending: Boolean) -> Unit = { _, _, _, _ -> },
    onSavePieceWork: (pieceType: PieceType, quantity: Double, note: String, timestamp: Long) -> Unit = { _, _, _, _ -> },
    onOpenManagePieces: () -> Unit = {},
    onOpenSpendingHistory: (() -> Unit)? = null
) {
    val isPieceMode = settings.workMode == "PIECE"
    val calendar = remember { Calendar.getInstance() }
    var transactionDate by remember { mutableStateOf(calendar.timeInMillis) }
    val dateSdf = remember { SimpleDateFormat("dd/MM/yyyy", Locale.US) }
    var isSavingTx by remember { mutableStateOf(false) }

    val effectiveSpendingForDate = remember(transactionDate, settings, spendingHistories) {
        SalaryCalculationEngine.resolveSpendingAmountForDay(transactionDate, settings, spendingHistories)
    }
    val formatSpendingAmount: (Double) -> String = { v ->
        val r = com.example.sync.MoneyUtils.roundMoney2(v)
        if (r % 1.0 == 0.0) r.toLong().toString() else r.toString()
    }

    var selectedType by remember(isPieceMode, initialType) {
        mutableStateOf(
            when {
                initialType != null -> initialType
                isPieceMode -> "PIECE_WORK"
                else -> "DRAW"
            }
        )
    }
    var userEditedSpendingAmount by remember { mutableStateOf(false) }
    var amountInput by remember(selectedType) {
        mutableStateOf(
            if (selectedType == "SPENDING") formatSpendingAmount(effectiveSpendingForDate) else ""
        )
    }
    var noteInput by remember { mutableStateOf("") }
    var selectedPieceType by remember(pieceTypes) {
        mutableStateOf(pieceTypes.firstOrNull())
    }
    var pieceQuantityInput by remember { mutableStateOf("") }

    // Auto-reset note so user can type directly; default label is applied on save if blank
    LaunchedEffect(selectedType) {
        userEditedSpendingAmount = false
        noteInput = ""
        if (selectedType == "SPENDING") {
            amountInput = formatSpendingAmount(effectiveSpendingForDate)
        }
    }
    LaunchedEffect(transactionDate, effectiveSpendingForDate) {
        if (selectedType == "SPENDING" && !userEditedSpendingAmount) {
            amountInput = formatSpendingAmount(effectiveSpendingForDate)
        }
    }

    // Absence variables
    var absenceIsFullDay by remember { mutableStateOf(true) }
    var absenceHoursInput by remember { mutableStateOf("2") } // Default 2 hours
    var absenceWithSpending by remember { mutableStateOf(true) } // Default: مع الصرفة
    var useShiftAbsenceMode by remember { mutableStateOf(false) }
    var selectedShiftUuids by remember { mutableStateOf<Set<String>>(emptySet()) }
    val dayActiveShifts = remember(transactionDate, workShifts) {
        com.example.util.ShiftCalculator.activeShiftsForDay(transactionDate, workShifts)
    }
    LaunchedEffect(dayActiveShifts) {
        if (dayActiveShifts.isEmpty()) {
            useShiftAbsenceMode = false
            selectedShiftUuids = emptySet()
        } else {
            selectedShiftUuids = selectedShiftUuids.filter { id -> dayActiveShifts.any { it.shiftUuid == id } }.toSet()
        }
    }

    // Speech recognition for Note input
    val context = LocalContext.current
    var isListeningForNote by remember { mutableStateOf(false) }
    val dialogSpeechHelper = remember {
        com.example.util.SpeechRecognizerHelper(
            context = context,
            onResult = { result ->
                noteInput = result
                isListeningForNote = false
            },
            onError = { _ ->
                isListeningForNote = false
            },
            onListeningStateChange = { listening ->
                isListeningForNote = listening
            }
        )
    }

    DisposableEffect(Unit) {
        onDispose {
            dialogSpeechHelper.destroy()
        }
    }

    // Date picker state for backdating (e.g. adding tasks for past days)

    val isDarkPicker = LocalIsDarkTheme.current
    val datePickerDialog = remember(isDarkPicker) {
        themedDatePickerDialog(
            context,
            isDarkPicker,
            { _, year, month, dayOfMonth ->
                val selectedCal = Calendar.getInstance()
                selectedCal.set(Calendar.YEAR, year)
                selectedCal.set(Calendar.MONTH, month)
                selectedCal.set(Calendar.DAY_OF_MONTH, dayOfMonth)
                transactionDate = selectedCal.timeInMillis
            },
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH),
            calendar.get(Calendar.DAY_OF_MONTH)
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val txColors = LocalAppColors.current
        val brand = com.example.ui.theme.LocalBrandColors.current
        val activeTypeAccent = when (selectedType) {
            "SPENDING" -> brand.spending
            "DRAW" -> brand.draw
            "DEPOSIT" -> brand.deposit
            "PIECE_WORK" -> brand.deposit
            else -> brand.absence
        }
        val activeTypeTitle = when (selectedType) {
            "SPENDING" -> "تسجيل صرفة"
            "DRAW" -> "تسجيل سحبية"
            "DEPOSIT" -> "تسجيل إيداع"
            "PIECE_WORK" -> "تسجيل إنتاج قطع"
            else -> "تسجيل غياب"
        }
        val activeTypeIcon = when (selectedType) {
            "SPENDING" -> Icons.Default.Payments
            "DRAW" -> Icons.Default.AccountBalanceWallet
            "DEPOSIT" -> Icons.Default.Savings
            "PIECE_WORK" -> Icons.Default.ContentCut
            else -> Icons.Default.EventBusy
        }

        Card(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthRegular)
                .heightIn(max = 760.dp)
                .imePadding()
                .padding(vertical = 12.dp),
            colors = CardDefaults.cardColors(containerColor = txColors.surface),
            shape = AppDesignTokens.ShapeDialog,
            border = BorderStroke(1.dp, txColors.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .background(activeTypeAccent.copy(alpha = 0.14f), RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = activeTypeIcon,
                                contentDescription = null,
                                tint = activeTypeAccent,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = "تسجيل عملية جديدة",
                                style = MaterialTheme.typography.titleMedium,
                                color = txColors.text,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = activeTypeTitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = activeTypeAccent
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "إغلاق",
                            tint = txColors.textSub,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                // Segmented Type Selector
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = txColors.bg,
                    border = BorderStroke(1.dp, txColors.border.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val types = if (isPieceMode) {
                            listOf(
                                Triple("DEPOSIT", "إيداع", brand.primary),
                                Triple("SPENDING", "صرفة", brand.primary),
                                Triple("DRAW", "سحبية", brand.primary),
                                Triple("PIECE_WORK", "قطع", brand.primary)
                            )
                        } else {
                            listOf(
                                Triple("DEPOSIT", "إيداع", brand.primary),
                                Triple("ABSENCE", "غياب", brand.primary),
                                Triple("SPENDING", "صرفة", brand.primary),
                                Triple("DRAW", "سحبية", brand.primary)
                            )
                        }
                        types.forEach { (type, label, color) ->
                            val isSelected = selectedType == type
                            Surface(
                                onClick = { selectedType = type },
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) color else Color.Transparent,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 4.dp)
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) Color.White else txColors.textSub,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                // Scrollable Form Body
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.Start,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (selectedType == "PIECE_WORK") {
                        if (pieceTypes.isEmpty()) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                color = AmberOrange.copy(alpha = 0.10f),
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, AmberOrange.copy(alpha = 0.45f))
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text(
                                        text = "لم يتم إضافة أي أصناف أو أسعار قطع بعد.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = txColors.text,
                                        textAlign = TextAlign.Center
                                    )
                                    Button(
                                        onClick = onOpenManagePieces,
                                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("إضافة أصناف وأسعار القطع", color = Color.White, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "اختر صنف القطعة",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = txColors.text,
                                    fontWeight = FontWeight.Bold
                                )
                                TextButton(
                                    onClick = onOpenManagePieces,
                                    modifier = Modifier.heightIn(min = 48.dp)
                                ) {
                                    Icon(Icons.Default.Tune, contentDescription = null, tint = EarnedBlue, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("تعديل الأسعار", color = EarnedBlue, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium)
                                }
                            }

                            @OptIn(ExperimentalLayoutApi::class)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                pieceTypes.forEach { piece ->
                                    val isSel = selectedPieceType?.id == piece.id
                                    Surface(
                                        onClick = { selectedPieceType = piece },
                                        shape = RoundedCornerShape(12.dp),
                                        color = if (isSel) EmeraldGreen else txColors.bg,
                                        border = BorderStroke(1.dp, if (isSel) EmeraldGreen else txColors.border),
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = piece.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = if (isSel) Color.White else txColors.text
                                            )
                                            Text(
                                                text = "${piece.unitPrice.toInt()} ${settings.currency}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (isSel) Color.White.copy(alpha = 0.9f) else EmeraldGreen,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = pieceQuantityInput,
                                onValueChange = { pieceQuantityInput = it },
                                label = { Text("عدد القطع المنتجة") },
                                placeholder = { Text("مثال: 25", color = txColors.textMuted) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                textStyle = MaterialTheme.typography.titleMedium.copy(color = txColors.text, fontWeight = FontWeight.Bold),
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = EmeraldGreen,
                                    unfocusedBorderColor = txColors.border,
                                    focusedTextColor = txColors.text,
                                    unfocusedTextColor = txColors.text
                                )
                            )

                            val activePiece = selectedPieceType
                            val parsedQty = pieceQuantityInput.toDoubleOrNull() ?: 0.0
                            val calculatedTotal = if (activePiece != null && parsedQty > 0) parsedQty * activePiece.unitPrice else 0.0
                            if (activePiece != null) {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    color = EmeraldGreen.copy(alpha = 0.12f),
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.5f))
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        val qtyShow = if (parsedQty % 1.0 == 0.0) parsedQty.toInt().toString() else String.format(Locale.US, "%.1f", parsedQty)
                                        Text(
                                            text = "$qtyShow × ${activePiece.unitPrice.toInt()} ${settings.currency}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = txColors.textSub,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = "+${calculatedTotal.toInt()} ${settings.currency}",
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = EmeraldGreen
                                        )
                                    }
                                }
                            }

                            OutlinedTextField(
                                value = noteInput,
                                onValueChange = { noteInput = it },
                                label = { Text("البيان / ملاحظة (اختياري)") },
                                placeholder = { Text("مثال: طلبية زبون، إنتاج مسائي...", color = txColors.textMuted) },
                                shape = RoundedCornerShape(12.dp),
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = txColors.text),
                                trailingIcon = {
                                    IconButton(
                                        onClick = {
                                            if (isListeningForNote) dialogSpeechHelper.stopListening() else dialogSpeechHelper.startListening()
                                        }
                                    ) {
                                        Icon(
                                            imageVector = if (isListeningForNote) Icons.Default.Mic else Icons.Default.MicNone,
                                            contentDescription = "تحدث لكتابة الملاحظة",
                                            tint = if (isListeningForNote) CrimsonRed else txColors.textSub,
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = EmeraldGreen,
                                    unfocusedBorderColor = txColors.border,
                                    focusedTextColor = txColors.text,
                                    unfocusedTextColor = txColors.text
                                )
                            )
                        }
                    } else if (selectedType != "ABSENCE") {
                        // Amount Card
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = txColors.bg,
                            border = BorderStroke(1.dp, txColors.border.copy(alpha = 0.7f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = amountInput,
                                    onValueChange = {
                                        amountInput = it
                                        if (selectedType == "SPENDING") userEditedSpendingAmount = true
                                    },
                                    label = {
                                        Text(
                                            when (selectedType) {
                                                "DRAW" -> "مبلغ السحبية / السلفة"
                                                "DEPOSIT" -> "مبلغ الإيداع للحساب"
                                                else -> "مبلغ الصرفة"
                                            }
                                        )
                                    },
                                    suffix = {
                                        Text(
                                            text = settings.currency,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = activeTypeAccent,
                                            fontWeight = FontWeight.Bold
                                        )
                                    },
                                    placeholder = {
                                        Text(
                                            text = when (selectedType) {
                                                "SPENDING" -> formatSpendingAmount(effectiveSpendingForDate)
                                                else -> "0"
                                            },
                                            style = MaterialTheme.typography.titleMedium,
                                            color = txColors.textMuted
                                        )
                                    },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    textStyle = MaterialTheme.typography.titleLarge.copy(
                                        color = txColors.text,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("add_tx_amount_input"),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = activeTypeAccent,
                                        unfocusedBorderColor = txColors.border,
                                        focusedTextColor = txColors.text,
                                        unfocusedTextColor = txColors.text,
                                        focusedContainerColor = txColors.surface,
                                        unfocusedContainerColor = txColors.surface
                                    )
                                )

                                if (selectedType == "SPENDING") {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "الصرفة المعتمدة لهذا التاريخ",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = txColors.textMuted
                                        )
                                        Text(
                                            text = "${formatSpendingAmount(effectiveSpendingForDate)} ${settings.currency}",
                                            style = MaterialTheme.typography.labelLarge,
                                            color = CrimsonRed,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    if (onOpenSpendingHistory != null) {
                                        OutlinedButton(
                                            onClick = onOpenSpendingHistory,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 48.dp)
                                                .testTag("add_tx_open_spending_history_button"),
                                            shape = RoundedCornerShape(12.dp),
                                            border = BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.55f)),
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = CrimsonRed)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.History,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = "تعديل مبلغ الصرفية / سجل التحديثات",
                                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Note Field
                        OutlinedTextField(
                            value = noteInput,
                            onValueChange = { noteInput = it },
                            label = {
                                Text(
                                    when (selectedType) {
                                        "DEPOSIT" -> "البيان / تفاصيل الدفعة (اختياري)"
                                        else -> "البيان / ملاحظة (اختياري)"
                                    }
                                )
                            },
                            placeholder = {
                                Text(
                                    text = when (selectedType) {
                                        "SPENDING" -> "اكتب بيان الصرفة هنا..."
                                        "DEPOSIT" -> "مثال: تسليم دفعة، فوق الحساب..."
                                        else -> "مثال: سلفة لمصاريف شخصية..."
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = txColors.textMuted
                                )
                            },
                            shape = RoundedCornerShape(12.dp),
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = txColors.text),
                            trailingIcon = {
                                IconButton(
                                    onClick = {
                                        if (isListeningForNote) dialogSpeechHelper.stopListening() else dialogSpeechHelper.startListening()
                                    }
                                ) {
                                    Icon(
                                        imageVector = if (isListeningForNote) Icons.Default.Mic else Icons.Default.MicNone,
                                        contentDescription = "تحدث لكتابة الملاحظة",
                                        tint = if (isListeningForNote) CrimsonRed else txColors.textSub,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = activeTypeAccent,
                                unfocusedBorderColor = txColors.border,
                                focusedTextColor = txColors.text,
                                unfocusedTextColor = txColors.text
                            )
                        )

                        AnimatedVisibility(visible = isListeningForNote) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Default.Mic, contentDescription = null, tint = CrimsonRed, modifier = Modifier.size(16.dp))
                                Text(
                                    text = "جاري الاستماع... تكلم الآن",
                                    color = CrimsonRed,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    } else {
                        // ABSENCE MODE — Single unified selector (no duplicated "يوم كامل"!)
                        val absDayRes = remember(transactionDate, weeklySchedules) {
                            com.example.util.WorkScheduleResolver.resolveForDay(transactionDate, weeklySchedules)
                        }
                        val absDayName = remember(transactionDate) {
                            com.example.util.WorkScheduleResolver.dayLabelAr(
                                com.example.util.WorkScheduleResolver.dayOfWeekForMs(transactionDate)
                            )
                        }
                        val dailyWageForDate = remember(transactionDate, settings, salaryHistories) {
                            SalaryCalculationEngine.resolveDailyRateForDay(transactionDate, settings, salaryHistories)
                        }
                        val hLabel = if (absDayRes.effectiveHours % 1.0 == 0.0) "${absDayRes.effectiveHours.toInt()}" else "${absDayRes.effectiveHours}"

                        // Absence Mode Card
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = txColors.bg,
                            border = BorderStroke(1.dp, txColors.border.copy(alpha = 0.7f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "نوع الغياب",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = txColors.text,
                                    fontWeight = FontWeight.Bold
                                )

                                // Unified 2- or 3-option segmented selector
                                data class AbsenceChoice(val id: String, val label: String, val tag: String, val selected: Boolean, val onClick: () -> Unit)
                                val absenceChoices = buildList {
                                    add(
                                        AbsenceChoice(
                                            id = "FULL",
                                            label = "يوم كامل",
                                            tag = "absence_scope_full_day_button",
                                            selected = !useShiftAbsenceMode && absenceIsFullDay,
                                            onClick = {
                                                useShiftAbsenceMode = false
                                                absenceIsFullDay = true
                                            }
                                        )
                                    )
                                    add(
                                        AbsenceChoice(
                                            id = "HOURS",
                                            label = "ساعات",
                                            tag = "absence_scope_hours_button",
                                            selected = !useShiftAbsenceMode && !absenceIsFullDay,
                                            onClick = {
                                                useShiftAbsenceMode = false
                                                absenceIsFullDay = false
                                            }
                                        )
                                    )
                                    if (dayActiveShifts.isNotEmpty()) {
                                        add(
                                            AbsenceChoice(
                                                id = "SHIFT",
                                                label = "وردية محددة",
                                                tag = "absence_scope_shift_button",
                                                selected = useShiftAbsenceMode,
                                                onClick = {
                                                    useShiftAbsenceMode = true
                                                }
                                            )
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    absenceChoices.forEach { choice ->
                                        Surface(
                                            onClick = choice.onClick,
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (choice.selected) EarnedBlue else txColors.surface,
                                            border = BorderStroke(
                                                1.dp,
                                                if (choice.selected) EarnedBlue else txColors.border
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                                .testTag(choice.tag)
                                        ) {
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier.padding(horizontal = 6.dp)
                                            ) {
                                                Text(
                                                    text = choice.label,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (choice.selected) Color.White else txColors.textSub,
                                                    textAlign = TextAlign.Center,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }

                                // Day schedule status pill
                                if (absDayRes.isHoliday) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = AmberOrange.copy(alpha = 0.12f),
                                        border = BorderStroke(1.dp, AmberOrange.copy(alpha = 0.4f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(Icons.Default.BeachAccess, contentDescription = null, tint = AmberOrange, modifier = Modifier.size(18.dp))
                                            Text(
                                                text = "يوم $absDayName عطلة أسبوعية — لا يُحسب غياباً ولا تُخصم مستحقات.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = AmberOrange,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                } else if (absDayRes is com.example.util.DayScheduleResolution.UnscheduledDay) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = AmberOrange.copy(alpha = 0.12f),
                                        border = BorderStroke(1.dp, AmberOrange.copy(alpha = 0.4f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(Icons.Default.Warning, contentDescription = null, tint = AmberOrange, modifier = Modifier.size(18.dp))
                                            Text(
                                                text = "يوم $absDayName غير محدد في جدول الدوام — يمكنك ضبط ساعاته من إعدادات الدوام.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = AmberOrange
                                            )
                                        }
                                    }
                                } else if (absDayRes.effectiveHours > 0.0) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(Icons.Default.Schedule, contentDescription = null, tint = EmeraldGreen, modifier = Modifier.size(16.dp))
                                        Text(
                                            text = "ساعات دوام يوم $absDayName: $hLabel ساعة",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = EmeraldGreen,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }

                                // Shift selection list when "وردية محددة" is active
                                if (useShiftAbsenceMode && dayActiveShifts.isNotEmpty()) {
                                    Text(
                                        text = "اختر الوردية المتغيب عنها (${shiftDistributionMode.labelAr()})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = txColors.textSub,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        dayActiveShifts.forEach { shift ->
                                            val isChecked = shift.shiftUuid in selectedShiftUuids
                                            val conflict = remember(transactionDate, shift.shiftUuid, existingTransactions, shiftSnapshots) {
                                                com.example.util.ShiftCalculator.checkDuplicateShiftAbsence(
                                                    dayMs = transactionDate,
                                                    shiftUuid = shift.shiftUuid,
                                                    shiftName = shift.name,
                                                    existingTxs = existingTransactions,
                                                    snapshots = shiftSnapshots
                                                )
                                            }
                                            val isBlocked = conflict !is com.example.util.ShiftAbsenceConflict.None
                                            val previewDed = remember(dailyWageForDate, shift, dayActiveShifts, shiftDistributionMode) {
                                                com.example.util.ShiftCalculator.computeShiftValue(
                                                    dailyWageForDate, shift, dayActiveShifts, shiftDistributionMode
                                                )
                                            }
                                            val previewSpending = remember(effectiveSpendingForDate, shift, dayActiveShifts, shiftDistributionMode) {
                                                com.example.util.ShiftCalculator.computeShiftValue(
                                                    effectiveSpendingForDate, shift, dayActiveShifts, shiftDistributionMode
                                                )
                                            }
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = when {
                                                    isBlocked -> CrimsonRed.copy(alpha = 0.08f)
                                                    isChecked -> EarnedBlue.copy(alpha = 0.14f)
                                                    else -> txColors.surface
                                                },
                                                border = BorderStroke(
                                                    1.dp,
                                                    when {
                                                        isBlocked -> CrimsonRed.copy(alpha = 0.45f)
                                                        isChecked -> EarnedBlue
                                                        else -> txColors.border
                                                    }
                                                ),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(min = 48.dp)
                                                    .clickable(enabled = !isBlocked) {
                                                        selectedShiftUuids = if (isChecked) selectedShiftUuids - shift.shiftUuid else selectedShiftUuids + shift.shiftUuid
                                                    }
                                                    .testTag("select_shift_absence_${shift.shiftUuid}")
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Checkbox(
                                                        checked = isChecked,
                                                        enabled = !isBlocked,
                                                        onCheckedChange = { checked ->
                                                            if (!isBlocked) {
                                                                selectedShiftUuids = if (checked) selectedShiftUuids + shift.shiftUuid else selectedShiftUuids - shift.shiftUuid
                                                            }
                                                        }
                                                    )
                                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                        Text(
                                                            text = "${shift.name} (${shift.timeRangeLabel} • ${com.example.util.ShiftCalculator.formatHours(shift.durationHours)} س)",
                                                            style = MaterialTheme.typography.bodySmall,
                                                            fontWeight = FontWeight.Bold,
                                                            color = if (isBlocked) CrimsonRed else txColors.text
                                                        )
                                                        Text(
                                                            text = when (conflict) {
                                                                is com.example.util.ShiftAbsenceConflict.DuplicateShift -> "مسجل مسبقاً في هذا اليوم"
                                                                is com.example.util.ShiftAbsenceConflict.FullDayAlreadyRecorded -> "يوجد غياب يوم كامل مسجل"
                                                                else -> "خصم الراتب: ${formatSpendingAmount(previewDed)} ${settings.currency}" +
                                                                    if (previewSpending > 0.0) " • الصرفة: ${formatSpendingAmount(previewSpending)} ${settings.currency}" else ""
                                                            },
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = if (isBlocked) CrimsonRed else txColors.textSub
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                } else if (!absenceIsFullDay) {
                                    OutlinedTextField(
                                        value = absenceHoursInput,
                                        onValueChange = { absenceHoursInput = it },
                                        label = { Text("عدد ساعات الغياب") },
                                        placeholder = { Text("مثال: 1.50 أو 1:30", color = txColors.textMuted) },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                                        singleLine = true,
                                        shape = RoundedCornerShape(12.dp),
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = txColors.text, fontWeight = FontWeight.Bold),
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedBorderColor = EarnedBlue,
                                            unfocusedBorderColor = txColors.border,
                                            focusedTextColor = txColors.text,
                                            unfocusedTextColor = txColors.text,
                                            focusedContainerColor = txColors.surface,
                                            unfocusedContainerColor = txColors.surface
                                        )
                                    )
                                    if (absenceHoursInput.isNotBlank()) {
                                        val dayCap = if (absDayRes.effectiveHours > 0.0) absDayRes.effectiveHours else 12.0
                                        val calcHrs = AbsenceUtils.parseAbsenceHours(absenceHoursInput, maxHours = dayCap)
                                        if (calcHrs > 0) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = EmeraldGreen, modifier = Modifier.size(16.dp))
                                                Text(
                                                    text = "المدة المحسوبة: ${AbsenceUtils.formatAbsenceHoursDescription(calcHrs, dayCap)}",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = EmeraldGreen,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Spending Calculation Card
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = txColors.bg,
                            border = BorderStroke(1.dp, txColors.border.copy(alpha = 0.7f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "احتساب الصرفة للغياب",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = txColors.text,
                                    fontWeight = FontWeight.Bold
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    val spendingOptions = listOf(
                                        Triple(true, "مع الصرفة", "absence_with_spending_option"),
                                        Triple(false, "بدون صرفة", "absence_without_spending_option")
                                    )
                                    spendingOptions.forEach { (isWith, label, tag) ->
                                        val isSel = absenceWithSpending == isWith
                                        val activeColor = if (isWith) AmberOrange else EarnedBlue
                                        Surface(
                                            onClick = { absenceWithSpending = isWith },
                                            shape = RoundedCornerShape(10.dp),
                                            color = if (isSel) activeColor else txColors.surface,
                                            border = BorderStroke(
                                                1.dp,
                                                if (isSel) activeColor else txColors.border
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                                .testTag(tag)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text(
                                                    text = label,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (isSel) Color.White else txColors.textSub
                                                )
                                            }
                                        }
                                    }
                                }
                                Text(
                                    text = if (useShiftAbsenceMode && dayActiveShifts.isNotEmpty()) {
                                        when {
                                            !absenceWithSpending -> "يُخصم راتب الوردية من المستحقات، ولا تُسجل أي صرفة عنها."
                                            !settings.isSpendingDeductedFromSalary -> "يُخصم راتب الوردية وتُسجل حصة الصرفة في السجل المستقل."
                                            else -> "يُخصم راتب الوردية من المستحقات دون خصم مزدوج للصرفة."
                                        }
                                    } else if (absenceWithSpending) {
                                        "يُحسب ضمن أيام الغياب ويؤثر على المستحقات والرصيد وكشف الحساب."
                                    } else {
                                        "يُحفظ في سجل الغياب فقط ولا يؤثر على المستحقات أو الرصيد."
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (absenceWithSpending) AmberOrange else EarnedBlue
                                )
                            }
                        }

                        // Absence Note Field
                        OutlinedTextField(
                            value = noteInput,
                            onValueChange = { noteInput = it },
                            label = { Text("سبب الغياب / ملاحظة (اختياري)") },
                            placeholder = { Text("مثال: عذر مرضي، ظروف خاصة...", color = txColors.textMuted) },
                            shape = RoundedCornerShape(12.dp),
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = txColors.text),
                            trailingIcon = {
                                IconButton(
                                    onClick = {
                                        if (isListeningForNote) dialogSpeechHelper.stopListening() else dialogSpeechHelper.startListening()
                                    }
                                ) {
                                    Icon(
                                        imageVector = if (isListeningForNote) Icons.Default.Mic else Icons.Default.MicNone,
                                        contentDescription = "تحدث لكتابة الملاحظة",
                                        tint = if (isListeningForNote) CrimsonRed else txColors.textSub,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = EarnedBlue,
                                unfocusedBorderColor = txColors.border,
                                focusedTextColor = txColors.text,
                                unfocusedTextColor = txColors.text
                            )
                        )

                        AnimatedVisibility(visible = isListeningForNote) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Default.Mic, contentDescription = null, tint = CrimsonRed, modifier = Modifier.size(16.dp))
                                Text(
                                    text = "جاري الاستماع... تكلم الآن",
                                    color = CrimsonRed,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    // Date Picker Row (inside scroll body)
                    Surface(
                        onClick = { datePickerDialog.show() },
                        shape = RoundedCornerShape(12.dp),
                        color = txColors.bg,
                        border = BorderStroke(1.dp, txColors.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CalendarToday,
                                    contentDescription = "تحديد التاريخ",
                                    tint = EmeraldGreen,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = "تاريخ العملية",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = txColors.textSub
                                )
                            }
                            Text(
                                text = dateSdf.format(Date(transactionDate)),
                                style = MaterialTheme.typography.titleSmall,
                                color = txColors.text,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // Live "الرصيد بعد الحفظ" preview card (matches 04_dialog_unified.png)
                val previewCurrency = settings.currency.ifBlank { "ريال يمني" }
                val effectiveEnteredAmount = when (selectedType) {
                    "ABSENCE" -> if (absenceWithSpending) SalaryCalculationEngine.resolveDailyRateForDay(transactionDate, settings, salaryHistories) else 0.0
                    "PIECE_WORK" -> {
                        val qty = pieceQuantityInput.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                        (selectedPieceType?.unitPrice ?: 0.0) * qty
                    }
                    else -> amountInput.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                }
                val previewDelta = when (selectedType) {
                    "DEPOSIT", "PIECE_WORK" -> effectiveEnteredAmount
                    "SPENDING" -> if (settings.isSpendingDeductedFromSalary) -effectiveEnteredAmount else 0.0
                    "DRAW", "ABSENCE" -> -effectiveEnteredAmount
                    else -> 0.0
                }
                val previewAfterBalance = currentBalance + previewDelta
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = brand.cardAlt,
                    border = BorderStroke(1.dp, brand.divider),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("tx_balance_after_save_card")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = "الرصيد بعد الحفظ",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                                color = brand.textSecondary
                            )
                            Text(
                                text = "${BrandFormat.intAmount(previewAfterBalance)} $previewCurrency",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 17.sp
                                ),
                                color = if (previewAfterBalance < -0.001) brand.danger else brand.textPrimary
                            )
                        }
                        if (kotlin.math.abs(previewDelta) > 0.001) {
                            val isUp = previewDelta > 0.0
                            val deltaColor = if (isUp) brand.deposit else brand.danger
                            val deltaLabel = if (isUp) "يرتفع ${BrandFormat.intAmount(previewDelta)}" else "ينخفض ${BrandFormat.intAmount(previewDelta)}"
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .background(deltaColor, CircleShape)
                                )
                                Text(
                                    text = deltaLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 12.5.sp
                                    ),
                                    color = deltaColor
                                )
                            }
                        }
                    }
                }

                // Pinned Footer Actions (always visible without scrolling!)
                HorizontalDivider(color = brand.divider)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        enabled = !isSavingTx,
                        onClick = {
                            if (isSavingTx) return@Button
                            if (selectedType == "PIECE_WORK") {
                                val piece = selectedPieceType
                                val qty = pieceQuantityInput.toDoubleOrNull() ?: 0.0
                                if (piece == null) {
                                    Toast.makeText(context, "الرجاء اختيار أو إضافة صنف القطعة أولاً", Toast.LENGTH_SHORT).show()
                                } else if (qty <= 0.0) {
                                    Toast.makeText(context, "الرجاء إدخال عدد قطع صحيح أكبر من الصفر", Toast.LENGTH_SHORT).show()
                                } else {
                                    isSavingTx = true
                                    onSavePieceWork(piece, qty, noteInput, transactionDate)
                                }
                            } else if (selectedType == "ABSENCE") {
                                if (useShiftAbsenceMode && dayActiveShifts.isNotEmpty()) {
                                    if (selectedShiftUuids.isEmpty()) {
                                        Toast.makeText(
                                            context,
                                            "يرجى اختيار وردية واحدة على الأقل لتسجيل الغياب.",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                        return@Button
                                    }
                                    isSavingTx = true
                                    onSaveShiftAbsence(
                                        selectedShiftUuids.toList(),
                                        transactionDate,
                                        noteInput,
                                        absenceWithSpending
                                    )
                                    return@Button
                                }
                                val dayRes = com.example.util.WorkScheduleResolver.resolveForDay(transactionDate, weeklySchedules)
                                if (dayRes.isHoliday && absenceWithSpending) {
                                    Toast.makeText(
                                        context,
                                        "هذا اليوم عطلة أسبوعية — لا يُحسب غياباً ولا تُخصم مستحقات.",
                                        Toast.LENGTH_LONG
                                    ).show()
                                    return@Button
                                }
                                if (dayRes is com.example.util.DayScheduleResolution.UnscheduledDay && absenceWithSpending) {
                                    Toast.makeText(
                                        context,
                                        "هذا اليوم غير محدد في جدول الدوام — حدد ساعاته أولاً من إعدادات الدوام.",
                                        Toast.LENGTH_LONG
                                    ).show()
                                    return@Button
                                }
                                val dayCap = if (dayRes.effectiveHours > 0.0) dayRes.effectiveHours else 12.0
                                val hrs = if (absenceIsFullDay) dayCap else AbsenceUtils.parseAbsenceHours(absenceHoursInput, maxHours = dayCap)
                                val descText = AbsenceUtils.formatAbsenceHoursDescription(hrs, dayCap)
                                val note = if (noteInput.isBlank()) {
                                    if (absenceIsFullDay) "غياب يوم كامل" else "غياب جزئي ($descText)"
                                } else noteInput
                                if (hrs > 0.0) {
                                    isSavingTx = true
                                    onSave("ABSENCE", hrs, note, transactionDate, absenceWithSpending)
                                }
                            } else {
                                val rawAmt = amountInput.trim()
                                val hasDecimal = rawAmt.contains('.') || rawAmt.contains(',')
                                val amt = rawAmt.toDoubleOrNull() ?: 0.0
                                if (hasDecimal || amt <= 0.0) {
                                    Toast.makeText(context, "أدخل مبلغاً صحيحاً أكبر من الصفر وبدون كسور عشرية", Toast.LENGTH_SHORT).show()
                                    return@Button
                                }
                                val defaultNote = when (selectedType) {
                                    "SPENDING" -> "صرفة"
                                    "DRAW" -> "سحبية / سلفة"
                                    "DEPOSIT" -> "إيداع للحساب"
                                    else -> "عملية"
                                }
                                val note = if (noteInput.isBlank()) defaultNote else noteInput
                                isSavingTx = true
                                onSave(selectedType, amt, note, transactionDate, true)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = brand.primary,
                            contentColor = if (brand.isDark) Color(0xFF032317) else Color.White
                        ),
                        shape = RoundedCornerShape(48.dp),
                        modifier = Modifier
                            .weight(1.6f)
                            .heightIn(min = 50.dp)
                            .testTag("tx_save_button")
                    ) {
                        Text(
                            text = if (isSavingTx) "جاري الحفظ..." else if (selectedType == "PIECE_WORK") "حفظ الإنتاج" else "حفظ العملية",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 15.sp
                        )
                    }

                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(48.dp),
                        border = BorderStroke(1.dp, brand.divider),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp)
                    ) {
                        Text("إلغاء", color = brand.textPrimary, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsDialog(
    currentSettings: SalarySettings,
    currentAppSecurity: AppSecurityState,
    currentAppPreferences: com.example.util.AppGlobalPreferences = com.example.util.AppGlobalPreferences(),
    showIndividualWorkSchedules: Boolean = false,
    individualWorkSchedules: List<com.example.util.WeeklyWorkSchedule> = emptyList(),
    onSaveIndividualWorkSchedules: (List<com.example.util.WeeklyWorkSchedule>) -> Unit = {},
    individualWorkShifts: List<com.example.util.WorkShift> = emptyList(),
    individualShiftDistributionMode: com.example.util.ShiftDistributionMode = com.example.util.ShiftDistributionMode.BY_HOURS,
    onOpenIndividualWorkShifts: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onSave: (
        voiceEnabled: Boolean,
        dailyReminderEnabled: Boolean,
        dailyReminderHour: Int,
        dailyReminderMinute: Int,
        securityEnabled: Boolean,
        securityPin: String,
        biometricEnabled: Boolean,
        themeMode: String,
        appLanguage: String,
        payRestDay: Boolean
    ) -> Unit
) {
    val context = LocalContext.current
    var showIndividualScheduleEditor by remember { mutableStateOf(false) }

    // Voice & Calculation States (Global App-Level Preferences)
    var voiceEnabled by remember(currentAppPreferences) { mutableStateOf(currentAppPreferences.voiceEnabled) }
    var payRestDay by remember(currentAppPreferences) { mutableStateOf(currentAppPreferences.payRestDay) }

    // Reminder States
    var dailyReminderEnabled by remember(currentSettings) { mutableStateOf(currentSettings.dailyReminderEnabled) }
    var dailyReminderHour by remember(currentSettings) { mutableStateOf(currentSettings.dailyReminderHour) }
    var dailyReminderMinute by remember(currentSettings) { mutableStateOf(currentSettings.dailyReminderMinute) }

    // Security States (Global App-Level Security)
    var securityEnabled by remember(currentAppSecurity) { mutableStateOf(currentAppSecurity.isEnabled) }
    var securityPinInput by remember(currentAppSecurity) { mutableStateOf("") }
    var securityPinError by remember(currentAppSecurity) { mutableStateOf<String?>(null) }
    var biometricEnabled by remember(currentAppSecurity) { mutableStateOf(currentAppSecurity.isBiometricEnabled) }

    // Theme Mode State (Global App-Level Preferences — Arabic only)
    var themeMode by remember(currentAppPreferences) { mutableStateOf(currentAppPreferences.themeMode) }

    val isDarkPicker = LocalIsDarkTheme.current
    val timePickerDialog = remember(isDarkPicker) {
        themedTimePickerDialog(
            context,
            isDarkPicker,
            { _, hourOfDay, minuteOfHour ->
                dailyReminderHour = hourOfDay
                dailyReminderMinute = minuteOfHour
            },
            dailyReminderHour,
            dailyReminderMinute,
            false
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        val stColors = LocalAppColors.current
        Card(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthRegular)
                .heightIn(max = 760.dp)
                .imePadding()
                .padding(vertical = 12.dp),
            colors = CardDefaults.cardColors(containerColor = stColors.surface),
            shape = AppDesignTokens.ShapeDialog,
            border = BorderStroke(1.dp, stColors.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .background(EmeraldGreen.copy(alpha = 0.14f), RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Settings,
                                contentDescription = null,
                                tint = EmeraldGreen,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = "الإعدادات والتحكم",
                                style = MaterialTheme.typography.titleMedium,
                                color = stColors.text,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "تخصيص المظهر والتنبيهات والحماية",
                                style = MaterialTheme.typography.labelSmall,
                                color = stColors.textMuted
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "إغلاق",
                            tint = stColors.textSub,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                // Scrollable Grouped Cards
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Card 1: Appearance (Theme Mode)
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = stColors.bg,
                        border = BorderStroke(1.dp, stColors.border.copy(alpha = 0.7f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.Palette, contentDescription = null, tint = EarnedBlue, modifier = Modifier.size(18.dp))
                                Text(
                                    text = "مظهر التطبيق",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = stColors.text,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = stColors.surface,
                                border = BorderStroke(1.dp, stColors.border.copy(alpha = 0.6f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    val themes = listOf(
                                        Triple("SYSTEM", "تلقائي", Icons.Default.BrightnessAuto),
                                        Triple("LIGHT", "نهاري", Icons.Default.LightMode),
                                        Triple("DARK", "ليلي", Icons.Default.DarkMode)
                                    )
                                    themes.forEach { (mode, label, icon) ->
                                        val isSelected = themeMode == mode
                                        Surface(
                                            onClick = { themeMode = mode },
                                            shape = RoundedCornerShape(9.dp),
                                            color = if (isSelected) EmeraldGreen else Color.Transparent,
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 48.dp)
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.Center,
                                                modifier = Modifier.padding(horizontal = 6.dp)
                                            ) {
                                                Icon(
                                                    imageVector = icon,
                                                    contentDescription = null,
                                                    tint = if (isSelected) Color.White else stColors.textMuted,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                                Spacer(modifier = Modifier.width(5.dp))
                                                Text(
                                                    text = label,
                                                    color = if (isSelected) Color.White else stColors.textSub,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Card 2: Notifications & Voice
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = stColors.bg,
                        border = BorderStroke(1.dp, stColors.border.copy(alpha = 0.7f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.Notifications, contentDescription = null, tint = AmberOrange, modifier = Modifier.size(18.dp))
                                Text(
                                    text = "الصوت والتنبيهات اليومية",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = stColors.text,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = "التوجيهات الصوتية",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = stColors.text
                                    )
                                    Text(
                                        text = "نطق المعاملات صوتياً عند الإضافة والتحكم",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = stColors.textMuted
                                    )
                                }
                                Switch(
                                    checked = voiceEnabled,
                                    onCheckedChange = { voiceEnabled = it },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.White,
                                        checkedTrackColor = EmeraldGreen
                                    )
                                )
                            }

                            HorizontalDivider(color = stColors.border.copy(alpha = 0.45f))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = "احتساب أجر يوم الراحة",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = stColors.text
                                    )
                                    Text(
                                        text = "عند الإيقاف يُخصم يوم الراحة كيوم غياب",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = stColors.textMuted
                                    )
                                }
                                Switch(
                                    checked = payRestDay,
                                    onCheckedChange = { payRestDay = it },
                                    modifier = Modifier.testTag("pay_rest_day_switch"),
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.White,
                                        checkedTrackColor = EmeraldGreen
                                    )
                                )
                            }

                            HorizontalDivider(color = stColors.border.copy(alpha = 0.45f))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = "التذكير اليومي",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = stColors.text
                                    )
                                    Text(
                                        text = "تنبيه لتسجيل الصرفة أو السحبية أو الغياب",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = stColors.textMuted
                                    )
                                }
                                Switch(
                                    checked = dailyReminderEnabled,
                                    onCheckedChange = { dailyReminderEnabled = it },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.White,
                                        checkedTrackColor = EmeraldGreen
                                    )
                                )
                            }

                            AnimatedVisibility(visible = dailyReminderEnabled) {
                                Surface(
                                    onClick = { timePickerDialog.show() },
                                    shape = RoundedCornerShape(12.dp),
                                    color = stColors.surface,
                                    border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.45f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 50.dp)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.AccessTime,
                                                contentDescription = "تحديد وقت التنبيه اليومي",
                                                tint = EmeraldGreen,
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Text(
                                                text = "وقت التنبيه",
                                                style = MaterialTheme.typography.labelLarge,
                                                color = stColors.textSub
                                            )
                                        }
                                        val formattedTime = String.format(
                                            Locale("ar"), "%02d:%02d %s",
                                            if (dailyReminderHour % 12 == 0) 12 else dailyReminderHour % 12,
                                            dailyReminderMinute,
                                            if (dailyReminderHour >= 12) "م" else "ص"
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = EmeraldGreen.copy(alpha = 0.14f)
                                        ) {
                                            Text(
                                                text = formattedTime,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = EmeraldGreen,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Card 3: Security & App Lock
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = stColors.bg,
                        border = BorderStroke(1.dp, stColors.border.copy(alpha = 0.7f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.Lock, contentDescription = null, tint = EmeraldGreen, modifier = Modifier.size(18.dp))
                                Text(
                                    text = "الأمان وحماية التطبيق",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = stColors.text,
                                    fontWeight = FontWeight.Bold
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = "قفل التطبيق برمز PIN",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = stColors.text
                                    )
                                    Text(
                                        text = "حماية حساباتك وبياناتك عند فتح التطبيق",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = stColors.textMuted
                                    )
                                }
                                Switch(
                                    checked = securityEnabled,
                                    onCheckedChange = { securityEnabled = it },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.White,
                                        checkedTrackColor = EmeraldGreen
                                    )
                                )
                            }

                            AnimatedVisibility(visible = securityEnabled) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedTextField(
                                        value = securityPinInput,
                                        onValueChange = { input ->
                                            if (input.length <= 4 && input.all { char -> char.isDigit() }) {
                                                securityPinInput = input
                                                securityPinError = null
                                            }
                                        },
                                        label = {
                                            Text(
                                                if (currentAppSecurity.hasPinSet) "رمز PIN جديد (اختياري)"
                                                else "رمز PIN (4 أرقام)"
                                            )
                                        },
                                        placeholder = {
                                            Text(
                                                if (currentAppSecurity.hasPinSet) "اتركه فارغاً للإبقاء على الحالي"
                                                else "••••",
                                                color = stColors.textMuted
                                            )
                                        },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                                        shape = RoundedCornerShape(12.dp),
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = stColors.text, fontWeight = FontWeight.Bold),
                                        modifier = Modifier.fillMaxWidth(),
                                        singleLine = true,
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedBorderColor = EmeraldGreen,
                                            unfocusedBorderColor = stColors.border,
                                            focusedTextColor = stColors.text,
                                            unfocusedTextColor = stColors.text,
                                            focusedContainerColor = stColors.surface,
                                            unfocusedContainerColor = stColors.surface
                                        )
                                    )
                                    if (securityPinError != null) {
                                        Text(
                                            text = securityPinError.orEmpty(),
                                            color = CrimsonRed,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    val biometricManager = BiometricManager.from(context)
                                    val isBiometricAvailable = biometricManager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
                                    if (isBiometricAvailable) {
                                        HorizontalDivider(color = stColors.border.copy(alpha = 0.45f))
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(
                                                modifier = Modifier.weight(1f).padding(end = 10.dp),
                                                verticalArrangement = Arrangement.spacedBy(2.dp)
                                            ) {
                                                Text(
                                                    text = "البصمة للفتح السريع",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = stColors.text
                                                )
                                                Text(
                                                    text = "استخدام بصمة الإصبع بدلاً من كتابة الرمز",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = stColors.textMuted
                                                )
                                            }
                                            Switch(
                                                checked = biometricEnabled,
                                                onCheckedChange = { biometricEnabled = it },
                                                colors = SwitchDefaults.colors(
                                                    checkedThumbColor = Color.White,
                                                    checkedTrackColor = EmeraldGreen
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (showIndividualWorkSchedules) {
                        WeeklyWorkSchedulesEntryCard(
                            title = "ساعات العمل وأيام الأسبوع",
                            schedules = individualWorkSchedules,
                            onEditClick = { showIndividualScheduleEditor = true },
                            testTag = "open_individual_work_schedules_button"
                        )
                        if (onOpenIndividualWorkShifts != null) {
                            WorkShiftsEntryCard(
                                title = "نظام الورديات",
                                shifts = individualWorkShifts,
                                distributionMode = individualShiftDistributionMode,
                                onOpenManage = onOpenIndividualWorkShifts,
                                testTag = "open_individual_work_shifts_button"
                            )
                        }
                    }
                }

                // Pinned Footer Actions
                HorizontalDivider(color = stColors.border.copy(alpha = 0.6f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = {
                            val needsNewPin = securityEnabled && !currentAppSecurity.hasPinSet && securityPinInput.length < 4
                            val partialNewPin = securityEnabled && securityPinInput.isNotEmpty() && securityPinInput.length < 4
                            if (needsNewPin || partialNewPin) {
                                securityPinError = "يرجى إدخال رمز PIN مكون من 4 أرقام"
                            } else {
                                onSave(
                                    voiceEnabled,
                                    dailyReminderEnabled,
                                    dailyReminderHour,
                                    dailyReminderMinute,
                                    securityEnabled,
                                    securityPinInput,
                                    biometricEnabled,
                                    themeMode,
                                    "ar",
                                    payRestDay
                                )
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1.5f)
                            .heightIn(min = 48.dp)
                    ) {
                        Text("حفظ التغييرات", color = Color.White, fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, stColors.border),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Text("إلغاء", color = stColors.textSub, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }

    if (showIndividualScheduleEditor) {
        WeeklyWorkScheduleEditorDialog(
            title = "ساعات الدوام الأسبوعية",
            subtitle = "إعداد خاص بحسابك الفردي: حدّد ساعات كل يوم أو عطّله كعطلة أسبوعية (حفظ محلي بالكامل).",
            initialSchedules = individualWorkSchedules,
            onDismiss = { showIndividualScheduleEditor = false },
            onSave = { updated ->
                onSaveIndividualWorkSchedules(updated)
                showIndividualScheduleEditor = false
            }
        )
    }
}

@Composable
fun PdfOptionsDialog(
    settings: SalarySettings,
    onDismiss: () -> Unit,
    onShare: ((startDate: Long?, endDate: Long?, showTotalSummary: Boolean, balanceDisplayMode: String, transactionTypeFilter: String) -> Unit)? = null,
    onPreview: ((startDate: Long?, endDate: Long?, showTotalSummary: Boolean, balanceDisplayMode: String, transactionTypeFilter: String) -> Unit)? = null,
    onPrint: (startDate: Long?, endDate: Long?, showTotalSummary: Boolean, balanceDisplayMode: String, transactionTypeFilter: String) -> Unit
) {
    val sdf = SimpleDateFormat("yyyy/MM/dd", Locale.US)
    val startOfMonthMs = remember {
        Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
    val lastMonthRange = remember {
        val cStart = Calendar.getInstance().apply {
            add(Calendar.MONTH, -1)
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val cEnd = Calendar.getInstance().apply {
            timeInMillis = cStart.timeInMillis
            set(Calendar.DAY_OF_MONTH, getActualMaximum(Calendar.DAY_OF_MONTH))
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }
        Pair(cStart.timeInMillis, cEnd.timeInMillis)
    }
    val last30DaysMs = remember { System.currentTimeMillis() - (29L * 24L * 60L * 60L * 1000L) }
    val last90DaysMs = remember { System.currentTimeMillis() - (89L * 24L * 60L * 60L * 1000L) }

    // Phase 4: Default strictly to FULL statement from the very first day of work (null = no settlement truncation)
    var startDateFilter by remember { mutableStateOf<Long?>(null) }
    var endDateFilter by remember { mutableStateOf<Long?>(System.currentTimeMillis()) }
    var showStartDatePicker by remember { mutableStateOf(false) }
    var showEndDatePicker by remember { mutableStateOf(false) }

    var showTotalSummary by remember { mutableStateOf(true) }
    var balanceDisplayMode by remember { mutableStateOf("AFTER_EACH_TX") } // "SUMMARY_ONLY", "AFTER_EACH_TX", "END_OF_MONTH", "END_OF_REPORT"
    var transactionTypeFilter by remember { mutableStateOf("ALL") } // "ALL", "SPENDING", "DRAW", "ABSENCE", "SETTLEMENT"

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthRegular)
                .imePadding()
                .padding(vertical = 12.dp),
            colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.surface),
            shape = AppDesignTokens.ShapeDialog,
            border = BorderStroke(1.dp, LocalAppColors.current.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val colors = LocalAppColors.current

                // Header (Single crisp Material icon, no duplicate emoji)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .background(EmeraldGreen.copy(alpha = 0.14f), RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Print,
                                contentDescription = null,
                                tint = EmeraldGreen,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "طباعة وتصدير كشف PDF",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = colors.text
                            )
                            Text(
                                text = "خصّص الفترة والمحتوى قبل الطباعة أو المشاركة",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted
                            )
                        }
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, contentDescription = "إغلاق", tint = colors.textSub)
                    }
                }

                HorizontalDivider(color = colors.border.copy(alpha = 0.7f))

                // 1. Date Range Options (Wrapped FlowRow — zero horizontal clipping!)
                Text(
                    text = "1. الفترة الزمنية",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.text
                )

                val isFromStartSelected = startDateFilter == null
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = isFromStartSelected,
                        onClick = { startDateFilter = null },
                        label = { Text("كامل (من البداية)") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                    FilterChip(
                        selected = startDateFilter == startOfMonthMs,
                        onClick = {
                            startDateFilter = startOfMonthMs
                            endDateFilter = System.currentTimeMillis()
                        },
                        label = { Text("هذا الشهر") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                    FilterChip(
                        selected = startDateFilter == lastMonthRange.first && endDateFilter == lastMonthRange.second,
                        onClick = {
                            startDateFilter = lastMonthRange.first
                            endDateFilter = lastMonthRange.second
                        },
                        label = { Text("الشهر الماضي") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                    FilterChip(
                        selected = startDateFilter == last30DaysMs,
                        onClick = {
                            startDateFilter = last30DaysMs
                            endDateFilter = System.currentTimeMillis()
                        },
                        label = { Text("آخر 30 يوم") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                    FilterChip(
                        selected = startDateFilter == last90DaysMs,
                        onClick = {
                            startDateFilter = last90DaysMs
                            endDateFilter = System.currentTimeMillis()
                        },
                        label = { Text("آخر 90 يوم") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("من تاريخ", style = MaterialTheme.typography.labelSmall, color = colors.textSub)
                        OutlinedButton(
                            onClick = { showStartDatePicker = true },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            border = BorderStroke(
                                width = if (!isFromStartSelected) 1.4.dp else 1.dp,
                                color = if (!isFromStartSelected) EmeraldGreen else colors.border
                            ),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = startDateFilter?.let { sdf.format(Date(it)) } ?: "أول يوم عمل",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (!isFromStartSelected) EmeraldGreen else colors.text,
                                maxLines = 1
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("إلى تاريخ", style = MaterialTheme.typography.labelSmall, color = colors.textSub)
                        OutlinedButton(
                            onClick = { showEndDatePicker = true },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            border = BorderStroke(1.dp, colors.border),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text(
                                text = endDateFilter?.let { sdf.format(Date(it)) } ?: "اليوم",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.text,
                                maxLines = 1
                            )
                        }
                    }
                }

                // 2. Transaction Type Filter (Compact 2-column grid instead of 6 tall stacked boxes)
                HorizontalDivider(color = colors.border.copy(alpha = 0.6f))
                Text(
                    text = "2. نوع العمليات",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.text
                )

                val filterOptions = if (settings.workMode == "PIECE") {
                    listOf(
                        "ALL" to "الكل (شامل)",
                        "PIECE_WORK" to "إنتاج القطع",
                        "SPENDING" to "الصرفيات",
                        "DRAW" to "السحبيات",
                        "DEPOSIT" to "الإيداعات",
                        "SETTLEMENT" to "التصفيات"
                    )
                } else {
                    listOf(
                        "ALL" to "الكل (شامل)",
                        "SPENDING" to "الصرفيات",
                        "DRAW" to "السحبيات",
                        "DEPOSIT" to "الإيداعات",
                        "ABSENCE" to "الغيابات",
                        "SETTLEMENT" to "التصفيات"
                    )
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    filterOptions.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            pair.forEach { (typeKey, label) ->
                                val isSelected = transactionTypeFilter == typeKey
                                Surface(
                                    onClick = { transactionTypeFilter = typeKey },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp),
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (isSelected) EmeraldGreen.copy(alpha = 0.14f) else colors.bg.copy(alpha = 0.6f),
                                    border = BorderStroke(
                                        width = if (isSelected) 1.4.dp else 0.8.dp,
                                        color = if (isSelected) EmeraldGreen else colors.border.copy(alpha = 0.7f)
                                    )
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                                            contentDescription = null,
                                            tint = if (isSelected) EmeraldGreen else colors.textMuted,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isSelected) EmeraldGreen else colors.text,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 3. Balance Display Mode (Clean 2x2 grid preserving pdf_balance_mode_* testTags)
                HorizontalDivider(color = colors.border.copy(alpha = 0.6f))
                Text(
                    text = "3. صيغة الكشف والرصيد",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.text
                )

                val balanceModes = listOf(
                    "AFTER_EACH_TX" to "متتابع بعد كل عملية",
                    "SUMMARY_ONLY" to "ملخص إجمالي مختصر",
                    "END_OF_MONTH" to "إقفال نهاية كل شهر",
                    "END_OF_REPORT" to "صافي أسفل التقرير"
                )

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    balanceModes.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            pair.forEach { (modeKey, modeLabel) ->
                                val isModeSelected = balanceDisplayMode == modeKey
                                Surface(
                                    onClick = { balanceDisplayMode = modeKey },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("pdf_balance_mode_${modeKey.lowercase()}"),
                                    shape = RoundedCornerShape(12.dp),
                                    color = if (isModeSelected) EarnedBlue.copy(alpha = 0.14f) else colors.bg.copy(alpha = 0.6f),
                                    border = BorderStroke(
                                        width = if (isModeSelected) 1.4.dp else 0.8.dp,
                                        color = if (isModeSelected) EarnedBlue else colors.border.copy(alpha = 0.7f)
                                    )
                                ) {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp)
                                    ) {
                                        Text(
                                            text = modeLabel,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = if (isModeSelected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isModeSelected) EarnedBlue else colors.text,
                                            textAlign = TextAlign.Center,
                                            maxLines = 2
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 4. Compact Summary Card Toggle
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.bg.copy(alpha = 0.6f),
                    border = BorderStroke(0.8.dp, colors.border.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "إظهار كرت الملخص المالي العلوي",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.text,
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = showTotalSummary,
                            onCheckedChange = { showTotalSummary = it },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = EmeraldGreen)
                        )
                    }
                }

                // Clean Action Hierarchy: Primary Print -> Secondary Preview + Share
                Button(
                    onClick = {
                        onPrint(startDateFilter, endDateFilter, showTotalSummary, balanceDisplayMode, transactionTypeFilter)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(imageVector = Icons.Default.Print, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("طباعة / حفظ كـ PDF", color = Color.White, fontWeight = FontWeight.Bold)
                }

                if (onPreview != null || onShare != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (onPreview != null) {
                            OutlinedButton(
                                onClick = {
                                    onPreview(startDateFilter, endDateFilter, showTotalSummary, balanceDisplayMode, transactionTypeFilter)
                                },
                                border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.7f)),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("pdf_preview_button"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(imageVector = Icons.Default.Visibility, contentDescription = null, tint = EarnedBlue, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("معاينة", color = EarnedBlue, fontWeight = FontWeight.Bold)
                            }
                        }
                        if (onShare != null) {
                            OutlinedButton(
                                onClick = {
                                    onShare(startDateFilter, endDateFilter, showTotalSummary, balanceDisplayMode, transactionTypeFilter)
                                },
                                border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.7f)),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("pdf_share_statement_button"),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Icon(imageVector = Icons.Default.Share, contentDescription = "مشاركة كشف الحساب", tint = EmeraldGreen, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("مشاركة", color = EmeraldGreen, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showStartDatePicker) {
        val calendar = Calendar.getInstance()
        startDateFilter?.let { calendar.timeInMillis = it }
        themedDatePickerDialog(
            LocalContext.current,
            LocalIsDarkTheme.current,
            { _, year, month, dayOfMonth ->
                val c = Calendar.getInstance().apply {
                    set(year, month, dayOfMonth, 0, 0, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                startDateFilter = c.timeInMillis
                showStartDatePicker = false
            },
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH),
            calendar.get(Calendar.DAY_OF_MONTH)
        ).apply {
            setOnCancelListener { showStartDatePicker = false }
            show()
        }
    }

    if (showEndDatePicker) {
        val calendar = Calendar.getInstance()
        endDateFilter?.let { calendar.timeInMillis = it }
        themedDatePickerDialog(
            LocalContext.current,
            LocalIsDarkTheme.current,
            { _, year, month, dayOfMonth ->
                val c = Calendar.getInstance().apply {
                    set(year, month, dayOfMonth, 23, 59, 59)
                    set(Calendar.MILLISECOND, 999)
                }
                endDateFilter = c.timeInMillis
                showEndDatePicker = false
            },
            calendar.get(Calendar.YEAR),
            calendar.get(Calendar.MONTH),
            calendar.get(Calendar.DAY_OF_MONTH)
        ).apply {
            setOnCancelListener { showEndDatePicker = false }
            show()
        }
    }
}

@Composable
fun UserSettingsDialog(
    currentSettings: SalarySettings,
    currencies: List<CurrencyItem> = emptyList(),
    hasActiveFinancialTransactions: Boolean = false,
    canWriteOperations: Boolean = true,
    onRequireSubscription: () -> Unit = {},
    onAddCustomCurrency: (String, String, String) -> Unit = { _, _, _ -> },
    onDeleteCurrency: ((CurrencyItem) -> Unit)? = null,
    onOpenSalaryHistory: (() -> Unit)? = null,
    onOpenSpendingHistory: (() -> Unit)? = null,
    onOpenPieceTypes: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onSave: (
        employeeName: String,
        salary: Double,
        currency: String,
        standardSpending: Double,
        startDate: Long,
        autoAddDailySpending: Boolean,
        isSpendingDeductedFromSalary: Boolean,
        isWorkPaused: Boolean,
        openingBalance: Double,
        priorAbsences: Int,
        priorSpendings: Double,
        priorDraws: Double,
        workMode: String,
        confirmCurrencyChangeWithSettlement: Boolean,
        contactPhone: String
    ) -> Unit
) {
    val formatMoneyInput: (Double) -> String = { amount ->
        val rounded = com.example.sync.MoneyUtils.roundMoney2(amount)
        if (rounded % 1.0 == 0.0) rounded.toLong().toString() else rounded.toString()
    }
    var workMode by remember(currentSettings) { mutableStateOf(currentSettings.workMode) }
    var employeeNameInput by remember(currentSettings) { mutableStateOf(currentSettings.employeeName) }
    var contactPhoneInput by remember(currentSettings) { mutableStateOf(currentSettings.contactPhone) }
    var salaryInput by remember(currentSettings) {
        mutableStateOf(if (currentSettings.monthlySalary == 0.0) "" else formatMoneyInput(currentSettings.monthlySalary))
    }
    var currencyInput by remember(currentSettings) { mutableStateOf(currentSettings.currency) }
    var confirmCurrencyChange by remember(currentSettings) { mutableStateOf(false) }
    var showCurrencyChangeDialog by remember { mutableStateOf(false) }
    var pendingCurrencySave by remember { mutableStateOf<(() -> Unit)?>(null) }
    var currencyWarningError by remember(currentSettings) { mutableStateOf<String?>(null) }
    var showCurrencyPicker by remember { mutableStateOf(false) }
    var standardSpendingInput by remember(currentSettings) { mutableStateOf(formatMoneyInput(currentSettings.standardSpendingAmount)) }
    var autoAddDailySpending by remember(currentSettings) { mutableStateOf(currentSettings.autoAddDailySpending) }
    var isSpendingDeductedFromSalary by remember(currentSettings) { mutableStateOf(currentSettings.isSpendingDeductedFromSalary) }
    var isWorkPaused by remember(currentSettings) { mutableStateOf(currentSettings.isWorkPaused) }
    var isOpeningBalanceCredit by remember(currentSettings) { mutableStateOf(currentSettings.openingBalance >= 0) }
    var openingBalanceInput by remember(currentSettings) { mutableStateOf(formatMoneyInput(Math.abs(currentSettings.openingBalance))) }
    var priorAbsencesInput by remember(currentSettings) { mutableStateOf(currentSettings.priorAbsenceCount.toString()) }
    var priorSpendingsInput by remember(currentSettings) { mutableStateOf(formatMoneyInput(currentSettings.priorSpendingsAmount)) }
    var priorDrawsInput by remember(currentSettings) { mutableStateOf(formatMoneyInput(currentSettings.priorDrawsAmount)) }

    val sdf = SimpleDateFormat("yyyy/MM/dd", Locale.US)
    var showDatePicker by remember { mutableStateOf(false) }
    var selectedDateInMillis by remember(currentSettings) { mutableStateOf(currentSettings.startWorkDate) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthRegular)
                .imePadding()
                .padding(vertical = 12.dp),
            colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.surface),
            shape = AppDesignTokens.ShapeDialog,
            border = BorderStroke(1.dp, LocalAppColors.current.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "👤 إعدادات الموظف والراتب",
                    style = MaterialTheme.typography.titleLarge,
                    color = LocalAppColors.current.text,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center
                )
                if (currentSettings.employeeNumber >= com.example.util.EmployeeRegistryManager.FIRST_EMPLOYEE_NUMBER) {
                    Surface(
                        color = EmeraldGreen.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = null, tint = EmeraldGreen, modifier = Modifier.size(16.dp))
                            Text(
                                text = "الرقم الوظيفي (ثابت): #${currentSettings.employeeNumber}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = EmeraldGreen
                            )
                        }
                    }
                }

                HorizontalDivider(color = LocalAppColors.current.border, thickness = 1.dp)

                if (!canWriteOperations) {
                    Surface(
                        color = CrimsonRed.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "🔒 وضع القراءة فقط: لا يمكن تعديل البيانات المالية أو الإعدادات إلا بعد تفعيل الاشتراك.",
                            style = MaterialTheme.typography.bodySmall,
                            color = CrimsonRed,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                // Work Mode Selection
                Text(
                    text = "نظام حساب العمل:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalAppColors.current.textSub,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = workMode == "MONTHLY",
                        onClick = { workMode = "MONTHLY" },
                        label = { Text("📅 راتب شهري", fontWeight = if (workMode == "MONTHLY") FontWeight.Bold else FontWeight.Normal) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = EarnedBlue,
                            selectedLabelColor = Color.White
                        ),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    )
                    FilterChip(
                        selected = workMode == "PIECE",
                        onClick = { workMode = "PIECE" },
                        label = { Text("🧵 بالقطعة / الإنتاج", fontWeight = if (workMode == "PIECE") FontWeight.Bold else FontWeight.Normal) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = EmeraldGreen,
                            selectedLabelColor = Color.White
                        ),
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    )
                }

                // Employee Name
                Text(
                    text = "اسم الموظف:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalAppColors.current.textSub
                )
                OutlinedTextField(
                    value = employeeNameInput,
                    onValueChange = { employeeNameInput = it },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                    placeholder = { Text("مثلاً: حسام الحطامي", color = Color.Gray) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = EmeraldGreen,
                        unfocusedBorderColor = LocalAppColors.current.border,
                        focusedTextColor = LocalAppColors.current.text,
                        unfocusedTextColor = LocalAppColors.current.text
                    )
                )

                // Employee Phone Number (persisted in existing Room SalarySettings.contactPhone)
                Text(
                    text = "رقم هاتف الموظف (اختياري - يُعرض في الكشف):",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalAppColors.current.textSub
                )
                OutlinedTextField(
                    value = contactPhoneInput,
                    onValueChange = { contactPhoneInput = it },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                    placeholder = { Text("مثال: 777123456", color = Color.Gray) },
                    leadingIcon = { Icon(Icons.Default.Phone, contentDescription = null, tint = EarnedBlue) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("settings_employee_phone_input"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = EarnedBlue,
                        unfocusedBorderColor = LocalAppColors.current.border,
                        focusedTextColor = LocalAppColors.current.text,
                        unfocusedTextColor = LocalAppColors.current.text
                    )
                )

                if (workMode == "PIECE") {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = EmeraldGreen.copy(alpha = 0.1f)),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.4f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalAlignment = Alignment.End
                        ) {
                            Text(
                                text = "🧵 نظام القطعة مفعل: الأجر يُحسب حسب عدد القطع المنتجة وسعر كل صنف، ولا يُحسب راتب شهري أو غياب.",
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalAppColors.current.textSub
                            )
                            if (onOpenPieceTypes != null) {
                                OutlinedButton(
                                    onClick = { onOpenPieceTypes.invoke() },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, EmeraldGreen),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = EmeraldGreen)
                                ) {
                                    Text(
                                        text = "✂️ إدارة أصناف وأسعار القطع",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold)
                                    )
                                }
                            }
                        }
                    }
                } else {
                    // Salary Field
                    Text(
                        text = "الراتب الشهري الأساسي:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalAppColors.current.textSub
                    )
                    OutlinedTextField(
                        value = salaryInput,
                        onValueChange = { salaryInput = it },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        placeholder = { Text("ادخل الراتب الشهري", color = Color.Gray) },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = EmeraldGreen,
                            unfocusedBorderColor = LocalAppColors.current.border,
                            focusedTextColor = LocalAppColors.current.text,
                            unfocusedTextColor = LocalAppColors.current.text
                        )
                    )

                    if (onOpenSalaryHistory != null) {
                        OutlinedButton(
                            onClick = { onOpenSalaryHistory.invoke() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("open_salary_history_button"),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, EmeraldGreen),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = EmeraldGreen)
                        ) {
                            Text(
                                text = "📅 سجل التحديثات للراتب الشهري",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold)
                            )
                        }
                    }
                }

                // Toggle: Is allowance/spending deducted from salary or net salary?
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.bg),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, LocalAppColors.current.border)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Switch(
                            checked = isSpendingDeductedFromSalary,
                            onCheckedChange = { isSpendingDeductedFromSalary = it },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = EmeraldGreen
                            )
                        )
                        Column(
                            horizontalAlignment = Alignment.End,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 8.dp)
                        ) {
                            Text(
                                text = "وضع احتساب الصرفة:",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = LocalAppColors.current.text
                            )
                            Text(
                                text = if (isSpendingDeductedFromSalary) {
                                    "الصرفة من داخل الراتب (تُصرف مقدماً وتُخصم عند التسوية)"
                                } else {
                                    "الصرفة من خارج الراتب (حساب مستقل عن الراتب)"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isSpendingDeductedFromSalary) EmeraldGreen else LocalAppColors.current.textSub
                            )
                        }
                    }
                }

                // Currency Symbol Field
                Text(
                    text = "اختر العملة الرئيسية للراتب والحسابات 💱:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalAppColors.current.textSub,
                    fontWeight = FontWeight.Bold
                )

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showCurrencyPicker = true },
                    colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.bg),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, LocalAppColors.current.border)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = { showCurrencyPicker = true },
                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen.copy(alpha = 0.15f)),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "اختيار من القائمة 💱",
                                style = MaterialTheme.typography.bodySmall,
                                color = EmeraldGreen,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val activeCurrencyObj = currencies.find {
                                it.name.trim() == currencyInput.trim() || it.symbol.trim() == currencyInput.trim()
                            }
                            if (activeCurrencyObj != null && activeCurrencyObj.flag.isNotBlank()) {
                                Text(text = activeCurrencyObj.flag, style = MaterialTheme.typography.titleMedium)
                            }
                            Text(
                                text = if (currencyInput.isBlank()) "ريال يمني" else currencyInput,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Bold,
                                color = LocalAppColors.current.text
                            )
                        }
                    }
                }

                // Quick Currency Chips loaded from Room DB
                val displayCurrencies = if (currencies.isNotEmpty()) currencies else listOf(
                    CurrencyItem("YER", "ريال يمني", "ر.ي", "🇾🇪"),
                    CurrencyItem("SAR", "ريال سعودي", "ر.س", "🇸🇦"),
                    CurrencyItem("USD", "دولار أمريكي", "$", "💵"),
                    CurrencyItem("EGP", "جنيه مصري", "ج.م", "🇪🇬"),
                    CurrencyItem("AED", "درهم إماراتي", "د.إ", "🇦🇪")
                )

                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    displayCurrencies.take(12).forEach { currItem ->
                        val isSelected = currencyInput.trim() == currItem.name.trim() || currencyInput.trim() == currItem.symbol.trim()
                        Box(
                            modifier = Modifier
                                .background(
                                    if (isSelected) EmeraldGreen else LocalAppColors.current.surface.copy(alpha = 0.6f),
                                    shape = RoundedCornerShape(8.dp)
                                )
                                .border(
                                    1.dp,
                                    if (isSelected) Color.Transparent else LocalAppColors.current.border,
                                    shape = RoundedCornerShape(8.dp)
                                )
                                .clickable {
                                    currencyInput = currItem.name
                                    confirmCurrencyChange = false
                                    currencyWarningError = null
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "${currItem.flag} ${currItem.name}".trim(),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isSelected) Color.White else LocalAppColors.current.text,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }

                val isCurrencyChangedWithHistory = hasActiveFinancialTransactions &&
                    currentSettings.currency.isNotBlank() &&
                    currencyInput.trim().isNotBlank() &&
                    currencyInput.trim() != currentSettings.currency.trim()

                if (isCurrencyChangedWithHistory) {
                    Surface(
                        color = AmberOrange.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, AmberOrange.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("currency_change_warning_box")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "⚠️ تنبيه مالي: هذا الحساب يحتوي على معاملات مسجلة بعملة (${currentSettings.currency}). تغيير العملة بدون تصفية سيغيّر رمز العرض دون تحويل القيم السابقة تلقائياً.",
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalAppColors.current.text
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        confirmCurrencyChange = !confirmCurrencyChange
                                        currencyWarningError = null
                                    }
                            ) {
                                Checkbox(
                                    checked = confirmCurrencyChange,
                                    onCheckedChange = {
                                        confirmCurrencyChange = it
                                        currencyWarningError = null
                                    },
                                    modifier = Modifier.testTag("confirm_currency_change_checkbox")
                                )
                                Text(
                                    text = "أؤكد تغيير العملة مع تحمّل مسؤولية عدم تحويل الأرصدة السابقة",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = LocalAppColors.current.text
                                )
                            }
                            currencyWarningError?.let { err ->
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = CrimsonRed,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                // Standard Daily Spending Field
                Text(
                    text = "قيمة الصرفة اليومية المعتادة:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalAppColors.current.textSub
                )
                OutlinedTextField(
                    value = standardSpendingInput,
                    onValueChange = { standardSpendingInput = it },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_standard_spending_input"),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = EmeraldGreen,
                        unfocusedBorderColor = LocalAppColors.current.border,
                        focusedTextColor = LocalAppColors.current.text,
                        unfocusedTextColor = LocalAppColors.current.text
                    )
                )
                Text(
                    text = "أي تعديل يطبق على الفترة الجديدة فقط دون تغيير الأشهر السابقة.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalAppColors.current.textMuted,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Right
                )
                if (onOpenSpendingHistory != null) {
                    OutlinedButton(
                        onClick = { onOpenSpendingHistory.invoke() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("open_spending_history_button"),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.75f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = CrimsonRed)
                    ) {
                        Text(
                            text = "📅 سجل التحديثات للصرفيات",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold)
                        )
                    }
                }

                // Start Work Date Field
                Text(
                    text = "تاريخ بدء العمل الفعلي:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalAppColors.current.textSub
                )
                Button(
                    onClick = { showDatePicker = true },
                    colors = ButtonDefaults.buttonColors(containerColor = LocalAppColors.current.text.copy(alpha = 0.1f)),
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = sdf.format(Date(selectedDateInMillis)),
                        color = LocalAppColors.current.text,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                HorizontalDivider(color = LocalAppColors.current.border, thickness = 1.dp)

                // Auto Add Daily Spendings Toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Switch(
                        checked = autoAddDailySpending,
                        onCheckedChange = { autoAddDailySpending = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = EmeraldGreen
                        )
                    )
                    Text(
                        text = "تمكين إضافة الصرفة تلقائياً:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalAppColors.current.textSub
                    )
                }

                HorizontalDivider(color = LocalAppColors.current.border, thickness = 1.dp)

                // Work Pause Toggle Switch
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Switch(
                        checked = isWorkPaused,
                        onCheckedChange = { isWorkPaused = it },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = AmberOrange
                        )
                    )
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "⏸️ إيقاف العمل مؤقتاً (إجازة / سفر):",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = LocalAppColors.current.text
                        )
                        Text(
                            text = "تجميد احتساب الأجر اليومي والتنبيهات عند الإجازة.",
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalAppColors.current.textSub
                        )
                    }
                }

                HorizontalDivider(color = LocalAppColors.current.border, thickness = 1.dp)

                Text(
                    text = "📜 بيانات سابقة (لمطابقة الكشف القديم):",
                    style = MaterialTheme.typography.titleMedium,
                    color = LocalAppColors.current.text,
                    fontWeight = FontWeight.Bold
                )

                // Opening Balance / Previous Balance
                Text(
                    text = "رصيد سابق / حساب افتتاحي (حالة الرصيد القديم):",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalAppColors.current.textSub
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = isOpeningBalanceCredit,
                        onClick = { isOpeningBalanceCredit = true },
                        label = { Text("له دائن (+)", fontWeight = if (isOpeningBalanceCredit) FontWeight.Bold else FontWeight.Normal) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = EmeraldGreen,
                            selectedLabelColor = Color.White
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = !isOpeningBalanceCredit,
                        onClick = { isOpeningBalanceCredit = false },
                        label = { Text("عليه سلف/مدين (-)", fontWeight = if (!isOpeningBalanceCredit) FontWeight.Bold else FontWeight.Normal) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = CrimsonRed,
                            selectedLabelColor = Color.White
                        ),
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = openingBalanceInput,
                    onValueChange = { openingBalanceInput = it },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    placeholder = { Text("مثلاً: 50000 أو 0 إذا لا يوجد", color = Color.Gray) },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = if (isOpeningBalanceCredit) EmeraldGreen else CrimsonRed,
                        unfocusedBorderColor = LocalAppColors.current.border,
                        focusedTextColor = LocalAppColors.current.text,
                        unfocusedTextColor = LocalAppColors.current.text
                    )
                )

                if (workMode != "PIECE") {
                    // Prior Absence count
                    Text(
                        text = "عدد أيام الغياب السابقة (أيام):",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalAppColors.current.textSub
                    )
                    OutlinedTextField(
                        value = priorAbsencesInput,
                        onValueChange = { priorAbsencesInput = it },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = EmeraldGreen,
                            unfocusedBorderColor = LocalAppColors.current.border,
                            focusedTextColor = LocalAppColors.current.text,
                            unfocusedTextColor = LocalAppColors.current.text
                        )
                    )
                }

                // Prior Spendings amount
                Text(
                    text = "مجموع صرفيات سابقة مخصومة:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalAppColors.current.textSub
                )
                OutlinedTextField(
                    value = priorSpendingsInput,
                    onValueChange = { priorSpendingsInput = it },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = EmeraldGreen,
                        unfocusedBorderColor = LocalAppColors.current.border,
                        focusedTextColor = LocalAppColors.current.text,
                        unfocusedTextColor = LocalAppColors.current.text
                    )
                )

                // Prior Draws amount
                Text(
                    text = "مجموع سحبيات سلف سابقة مخصومة:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalAppColors.current.textSub
                )
                OutlinedTextField(
                    value = priorDrawsInput,
                    onValueChange = { priorDrawsInput = it },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = EmeraldGreen,
                        unfocusedBorderColor = LocalAppColors.current.border,
                        focusedTextColor = LocalAppColors.current.text,
                        unfocusedTextColor = LocalAppColors.current.text
                    )
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.buttonColors(containerColor = Color.Gray),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("إلغاء", color = Color.White)
                    }

                    Button(
                        onClick = {
                            if (!canWriteOperations) {
                                onRequireSubscription()
                                return@Button
                            }
                            val parseLocalizedDouble: (String) -> Double? = { raw ->
                                com.example.sync.SupabaseClient.normalizeDigitsAndStripBidi(raw)
                                    .replace(',', '.')
                                    .toDoubleOrNull()
                            }
                            val parseLocalizedInt: (String) -> Int? = { raw ->
                                com.example.sync.SupabaseClient.normalizeDigitsAndStripBidi(raw)
                                    .toIntOrNull()
                            }
                            val salary = if (workMode == "PIECE") 0.0 else (parseLocalizedDouble(salaryInput) ?: currentSettings.monthlySalary)
                            val standardSpending = parseLocalizedDouble(standardSpendingInput) ?: currentSettings.standardSpendingAmount
                            val priorAbsences = if (workMode == "PIECE") 0 else (parseLocalizedInt(priorAbsencesInput) ?: currentSettings.priorAbsenceCount)
                            val priorSpendings = parseLocalizedDouble(priorSpendingsInput) ?: currentSettings.priorSpendingsAmount
                            val priorDraws = parseLocalizedDouble(priorDrawsInput) ?: currentSettings.priorDrawsAmount
                            val currencyVal = if (currencyInput.isBlank()) "ريال يمني" else currencyInput.trim()
                            val employeeNameVal = if (employeeNameInput.isBlank()) "العامل" else employeeNameInput.trim()
                            val rawOpBal = parseLocalizedDouble(openingBalanceInput) ?: Math.abs(currentSettings.openingBalance)
                            val openingBalance = if (isOpeningBalanceCredit) Math.abs(rawOpBal) else -Math.abs(rawOpBal)

                            val doSave: (Boolean) -> Unit = { confirmed ->
                                onSave(
                                    employeeNameVal,
                                    salary,
                                    currencyVal,
                                    standardSpending,
                                    selectedDateInMillis,
                                    autoAddDailySpending,
                                    isSpendingDeductedFromSalary,
                                    isWorkPaused,
                                    openingBalance,
                                    priorAbsences,
                                    priorSpendings,
                                    priorDraws,
                                    workMode,
                                    confirmed,
                                    contactPhoneInput.trim()
                                )
                            }

                            val needsConfirm = hasActiveFinancialTransactions &&
                                currentSettings.currency.isNotBlank() &&
                                currencyVal != currentSettings.currency.trim()
                            if (needsConfirm && !confirmCurrencyChange) {
                                // V-019: Mandatory warning confirmation dialog (not a block)
                                pendingCurrencySave = { doSave(true) }
                                showCurrencyChangeDialog = true
                                return@Button
                            }

                            doSave(confirmCurrencyChange)
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (canWriteOperations) EmeraldGreen else CrimsonRed
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("save_user_settings_button")
                    ) {
                        Text(
                            text = if (canWriteOperations) "حفظ البيانات" else "اشترك للحفظ 🔒",
                            color = Color.White
                        )
                    }
                }
            }
        }
    }

    if (showDatePicker) {
        DatePickerDialogHelper(
            initialTime = selectedDateInMillis,
            onDismiss = { showDatePicker = false },
            onDateSelected = { date ->
                val cal = Calendar.getInstance().apply {
                    timeInMillis = date
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                selectedDateInMillis = cal.timeInMillis
                showDatePicker = false
            }
        )
    }

    if (showCurrencyChangeDialog) {
        AlertDialog(
            onDismissRequest = {
                showCurrencyChangeDialog = false
                pendingCurrencySave = null
            },
            containerColor = LocalAppColors.current.surface,
            title = {
                Text(
                    text = "تنبيه تغيير العملة ⚠️",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = LocalAppColors.current.text
                )
            },
            text = {
                Text(
                    text = "تغيير العملة يعيد تسمية الأرقام القديمة دون تحويلها. متابعة؟",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalAppColors.current.textSub
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showCurrencyChangeDialog = false
                        val action = pendingCurrencySave
                        pendingCurrencySave = null
                        confirmCurrencyChange = true
                        action?.invoke()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = AmberOrange),
                    modifier = Modifier.testTag("confirm_currency_change_dialog_button")
                ) {
                    Text("متابعة", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = {
                        showCurrencyChangeDialog = false
                        pendingCurrencySave = null
                    }
                ) {
                    Text("إلغاء", color = LocalAppColors.current.text)
                }
            }
        )
    }

    if (showCurrencyPicker) {
        CurrencySelectionDialog(
            currencies = currencies,
            selectedCurrency = currencyInput,
            onSelectCurrency = { selected -> currencyInput = selected },
            onAddCustomCurrency = { name, sym, flag ->
                if (!canWriteOperations) {
                    showCurrencyPicker = false
                    onRequireSubscription()
                } else {
                    onAddCustomCurrency(name, sym, flag)
                }
            },
            onDeleteCurrency = onDeleteCurrency?.let { del ->
                { item ->
                    if (!canWriteOperations) {
                        showCurrencyPicker = false
                        onRequireSubscription()
                    } else {
                        del(item)
                    }
                }
            },
            onDismiss = { showCurrencyPicker = false }
        )
    }
}

@Composable
fun CurrencySelectionDialog(
    currencies: List<CurrencyItem>,
    selectedCurrency: String,
    onSelectCurrency: (String) -> Unit,
    onAddCustomCurrency: (name: String, symbol: String, flag: String) -> Unit,
    onDeleteCurrency: ((CurrencyItem) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    var searchQuery by remember { mutableStateOf("") }
    var showAddDialog by remember { mutableStateOf(false) }

    val filteredCurrencies = remember(currencies, searchQuery) {
        if (searchQuery.isBlank()) {
            currencies
        } else {
            currencies.filter {
                it.name.contains(searchQuery, ignoreCase = true) ||
                it.symbol.contains(searchQuery, ignoreCase = true) ||
                it.id.contains(searchQuery, ignoreCase = true)
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthCompact)
                .imePadding()
                .padding(vertical = 12.dp),
            colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.surface),
            shape = AppDesignTokens.ShapeDialog,
            border = BorderStroke(1.dp, LocalAppColors.current.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "إغلاق",
                            tint = LocalAppColors.current.textSub
                        )
                    }
                    Text(
                        text = "💱 قائمة العملات المتاحة (Room)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = LocalAppColors.current.text
                    )
                }

                HorizontalDivider(color = LocalAppColors.current.border, thickness = 1.dp)

                // Search Field
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("بحث في العملات...", color = Color.Gray) },
                    leadingIcon = {
                        Icon(imageVector = Icons.Default.Search, contentDescription = null, tint = EmeraldGreen)
                    },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(imageVector = Icons.Default.Close, contentDescription = null)
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = EmeraldGreen,
                        unfocusedBorderColor = LocalAppColors.current.border,
                        focusedTextColor = LocalAppColors.current.text,
                        unfocusedTextColor = LocalAppColors.current.text
                    )
                )

                // Add Custom Currency Button
                Button(
                    onClick = { showAddDialog = true },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen.copy(alpha = 0.15f)),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.4f))
                ) {
                    Icon(imageVector = Icons.Default.Add, contentDescription = null, tint = EmeraldGreen)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "➕ إضافة عملة جديدة لقاعدة البيانات",
                        color = EmeraldGreen,
                        fontWeight = FontWeight.Bold
                    )
                }

                // Currencies list from Room DB
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (filteredCurrencies.isEmpty()) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "لا توجد نتائج مطابقة لـ \"$searchQuery\"",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = LocalAppColors.current.textSub
                                )
                            }
                        }
                    } else {
                        items(filteredCurrencies, key = { it.id }) { currencyItem ->
                            val isSelected = selectedCurrency.trim() == currencyItem.name.trim() ||
                                             selectedCurrency.trim() == currencyItem.symbol.trim()

                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onSelectCurrency(currencyItem.name)
                                        onDismiss()
                                    },
                                colors = CardDefaults.cardColors(
                                    containerColor = if (isSelected) EmeraldGreen.copy(alpha = 0.15f) else LocalAppColors.current.bg
                                ),
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(
                                    if (isSelected) 2.dp else 1.dp,
                                    if (isSelected) EmeraldGreen else LocalAppColors.current.border
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        if (isSelected) {
                                            Icon(
                                                imageVector = Icons.Default.Check,
                                                contentDescription = null,
                                                tint = EmeraldGreen,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                        if (currencyItem.isCustom && onDeleteCurrency != null) {
                                            IconButton(
                                                onClick = { onDeleteCurrency(currencyItem) }
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Delete,
                                                    contentDescription = "حذف العملة",
                                                    tint = Color.Red.copy(alpha = 0.7f),
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }

                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Column(horizontalAlignment = Alignment.End) {
                                            Text(
                                                text = currencyItem.name,
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontWeight = FontWeight.Bold,
                                                color = LocalAppColors.current.text
                                            )
                                            Text(
                                                text = "الرمز: ${currencyItem.symbol}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = LocalAppColors.current.textSub
                                            )
                                        }
                                        if (currencyItem.flag.isNotBlank()) {
                                            Text(
                                                text = currencyItem.flag,
                                                style = MaterialTheme.typography.titleMedium
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddCustomCurrencyDialog(
            onAdd = { name, symbol, flag ->
                onAddCustomCurrency(name, symbol, flag)
                onSelectCurrency(name)
                showAddDialog = false
                onDismiss()
            },
            onDismiss = { showAddDialog = false }
        )
    }
}

@Composable
fun AddCustomCurrencyDialog(
    onAdd: (name: String, symbol: String, flag: String) -> Unit,
    onDismiss: () -> Unit
) {
    var nameInput by remember { mutableStateOf("") }
    var symbolInput by remember { mutableStateOf("") }
    var flagInput by remember { mutableStateOf("💱") }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthCompact)
                .imePadding()
                .padding(vertical = 12.dp),
            colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.surface),
            shape = AppDesignTokens.ShapeDialog,
            border = BorderStroke(1.dp, LocalAppColors.current.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "➕ إضافة عملة جديدة إلى Room",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = LocalAppColors.current.text,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center
                )

                HorizontalDivider(color = LocalAppColors.current.border, thickness = 1.dp)

                Text("اسم العملة (مثلاً: ليرة تركية):", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textSub)
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    placeholder = { Text("اسم العملة", color = Color.Gray) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = EmeraldGreen,
                        unfocusedBorderColor = LocalAppColors.current.border,
                        focusedTextColor = LocalAppColors.current.text,
                        unfocusedTextColor = LocalAppColors.current.text
                    )
                )

                Text("رمز العملة (مثلاً: TL أو ₺):", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textSub)
                OutlinedTextField(
                    value = symbolInput,
                    onValueChange = { symbolInput = it },
                    placeholder = { Text("رمز العملة", color = Color.Gray) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = EmeraldGreen,
                        unfocusedBorderColor = LocalAppColors.current.border,
                        focusedTextColor = LocalAppColors.current.text,
                        unfocusedTextColor = LocalAppColors.current.text
                    )
                )

                Text("الرمز التعبيري / العلم (اختياري):", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textSub)
                OutlinedTextField(
                    value = flagInput,
                    onValueChange = { flagInput = it },
                    placeholder = { Text("🇹🇷", color = Color.Gray) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = EmeraldGreen,
                        unfocusedBorderColor = LocalAppColors.current.border,
                        focusedTextColor = LocalAppColors.current.text,
                        unfocusedTextColor = LocalAppColors.current.text
                    )
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("إلغاء", color = Color.Gray)
                    }

                    Button(
                        onClick = {
                            if (nameInput.isNotBlank()) {
                                onAdd(nameInput, symbolInput, flagInput)
                            }
                        },
                        enabled = nameInput.isNotBlank(),
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Text("حفظ العملة", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DatePickerDialogHelper(
    initialTime: Long,
    onDismiss: () -> Unit,
    onDateSelected: (Long) -> Unit
) {
    val datePickerState = rememberDatePickerState(
        initialSelectedDateMillis = initialTime
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        shape = AppDesignTokens.ShapeDialog,
        colors = DatePickerDefaults.colors(containerColor = LocalAppColors.current.surface),
        confirmButton = {
            TextButton(
                onClick = {
                    val date = datePickerState.selectedDateMillis ?: System.currentTimeMillis()
                    onDateSelected(date)
                }
            ) {
                Text("تأكيد", color = EmeraldGreen, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("إلغاء", color = Color.Gray)
            }
        }
    ) {
        DatePicker(state = datePickerState)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditTransactionDialog(
    transaction: Transaction,
    currency: String,
    weeklySchedules: List<com.example.util.WeeklyWorkSchedule> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (Transaction) -> Unit,
    onDelete: (Transaction) -> Unit
) {
    val fullDayHours = remember(transaction.timestamp, weeklySchedules) {
        val scheduled = com.example.util.WorkScheduleResolver
            .resolveForDay(transaction.timestamp, weeklySchedules)
            .effectiveHours
        if (scheduled > 0.0) scheduled else 12.0
    }
    val fullDayHoursLabel = remember(fullDayHours) {
        if (fullDayHours % 1.0 == 0.0) fullDayHours.toInt().toString()
        else String.format(Locale.US, "%.1f", fullDayHours)
    }
    var amountInput by remember(transaction.id, fullDayHours) {
        mutableStateOf(
            if (transaction.type == "ABSENCE") {
                if (transaction.amount >= fullDayHours || transaction.amount <= 0.0) fullDayHoursLabel
                else AbsenceUtils.formatAbsenceHoursForInput(transaction.amount)
            } else {
                transaction.amount.toInt().toString()
            }
        )
    }
    var editAbsenceIsFullDay by remember(transaction.id, fullDayHours) {
        mutableStateOf(transaction.type == "ABSENCE" && (transaction.amount >= fullDayHours || transaction.amount <= 0.0))
    }
    var editAbsenceWithSpending by remember(transaction.id) {
        mutableStateOf(transaction.withSpending)
    }
    val isStructuredPieceTx = transaction.type == "PIECE_WORK" && (transaction.pieceQuantity > 0.0 || transaction.pieceUnitPrice > 0.0)
    var pieceQtyInput by remember {
        mutableStateOf(
            if (transaction.pieceQuantity % 1.0 == 0.0) transaction.pieceQuantity.toInt().toString()
            else String.format(Locale.US, "%.1f", transaction.pieceQuantity)
        )
    }
    var piecePriceInput by remember {
        mutableStateOf(
            if (transaction.pieceUnitPrice % 1.0 == 0.0) transaction.pieceUnitPrice.toInt().toString()
            else String.format(Locale.US, "%.1f", transaction.pieceUnitPrice)
        )
    }
    var voiceTextInput by remember { mutableStateOf(transaction.voiceText ?: "") }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val dateFormater = SimpleDateFormat("yyyy/MM/dd", Locale.US)
    val formattedDate = dateFormater.format(Date(transaction.timestamp))

    val typeLabel = when (transaction.type) {
        "SPENDING" -> "صرفة مصروف"
        "DRAW" -> "سحبية / سلفة"
        "ABSENCE" -> "تسجيل غياب"
        "DEPOSIT" -> "إيداع / دفعة للحساب"
        "PIECE_WORK" -> "إنتاج بالقطعة (${transaction.pieceName ?: ""})"
        "OPENING_BALANCE" -> if (transaction.amount >= 0) "رصيد افتتاحي سابق (له)" else "رصيد افتتاحي سابق (عليه سلف)"
        "SETTLEMENT" -> if (transaction.amount >= 0) "تصفية وإقفال حساب (تدوير له)" else "تصفية وإقفال حساب (تدوير عليه)"
        else -> "عملية"
    }

    val typeColor = when (transaction.type) {
        "SPENDING" -> CrimsonRed
        "DRAW" -> AmberOrange
        "ABSENCE" -> Color.Gray
        "DEPOSIT" -> DepositBlue
        "PIECE_WORK" -> EmeraldGreen
        "OPENING_BALANCE" -> if (transaction.amount >= 0) EmeraldGreen else CrimsonRed
        "SETTLEMENT" -> if (transaction.amount >= 0) EmeraldGreen else CrimsonRed
        else -> EarnedBlue
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = LocalAppColors.current.surface,
            titleContentColor = LocalAppColors.current.text,
            textContentColor = LocalAppColors.current.textSub,
            shape = AppDesignTokens.ShapeDialog,
            title = {
                Text(
                    text = "تأكيد الحذف ⚠️",
                    color = LocalAppColors.current.text,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Right,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            text = {
                Text(
                    text = "هل أنت متأكد من رغبتك في حذف هذه العملية نهائياً؟ لا يمكن استرجاع البيانات بعد الحذف.",
                    color = LocalAppColors.current.textSub,
                    textAlign = TextAlign.Right,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDelete(transaction)
                        showDeleteConfirm = false
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CrimsonRed)
                ) {
                    Text("نعم، احذف", color = Color.White)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("إلغاء", color = LocalAppColors.current.textSub)
                }
            }
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = LocalAppColors.current.surface,
        titleContentColor = LocalAppColors.current.text,
        textContentColor = LocalAppColors.current.textSub,
        shape = AppDesignTokens.ShapeDialog,
        title = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.End
            ) {
                Text(
                    text = "تعديل العملية 📝",
                    color = LocalAppColors.current.text,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Right
                )
                Text(
                    text = "$typeLabel - $formattedDate",
                    color = typeColor,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Right
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.End
            ) {
                if (isStructuredPieceTx) {
                    Text(
                        text = "عدد القطع المنتجة:",
                        color = LocalAppColors.current.textSub,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Right,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = pieceQtyInput,
                        onValueChange = { pieceQtyInput = it },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = typeColor,
                            unfocusedBorderColor = LocalAppColors.current.border,
                            focusedTextColor = LocalAppColors.current.text,
                            unfocusedTextColor = LocalAppColors.current.text
                        )
                    )
                    Text(
                        text = "سعر القطعة الواحدة ($currency):",
                        color = LocalAppColors.current.textSub,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Right,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = piecePriceInput,
                        onValueChange = { piecePriceInput = it },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                        modifier = Modifier.fillMaxWidth(),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = typeColor,
                            unfocusedBorderColor = LocalAppColors.current.border,
                            focusedTextColor = LocalAppColors.current.text,
                            unfocusedTextColor = LocalAppColors.current.text
                        )
                    )
                    val newQty = pieceQtyInput.toDoubleOrNull() ?: transaction.pieceQuantity
                    val newPrice = piecePriceInput.toDoubleOrNull() ?: transaction.pieceUnitPrice
                    Text(
                        text = "💡 الإجمالي الجديد: ${(newQty * newPrice).toInt()} $currency",
                        style = MaterialTheme.typography.bodySmall,
                        color = EmeraldGreen,
                        fontWeight = FontWeight.Bold
                    )
                } else {
                    if (transaction.type == "ABSENCE") {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(Pair(true, "يوم كامل ($fullDayHoursLabel ساعة)"), Pair(false, "ساعات محددة")).forEach { (isFull, label) ->
                                val isSel = editAbsenceIsFullDay == isFull
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .background(
                                            if (isSel) Color.Gray else LocalAppColors.current.text.copy(alpha = 0.08f),
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                        .border(
                                            width = 1.dp,
                                            color = if (isSel) LocalAppColors.current.text else Color.Transparent,
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                        .clickable {
                                            editAbsenceIsFullDay = isFull
                                            if (isFull) amountInput = fullDayHoursLabel
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isSel) Color.White else LocalAppColors.current.textSub
                                    )
                                }
                            }
                        }
                        if (!editAbsenceIsFullDay) {
                            Text(
                                text = "مدة الغياب بالساعات والدقائق (مثال: 1.50 = ساعه ونص، 1.25 = ساعه وربع، 1.45 = ساعه و45 دقيقة):",
                                color = LocalAppColors.current.textSub,
                                style = MaterialTheme.typography.bodyMedium,
                                textAlign = TextAlign.Right,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = amountInput,
                                onValueChange = { amountInput = it },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                                placeholder = {
                                    Text("مثال: 1.50 أو 1.25 أو 1.45", color = LocalAppColors.current.textMuted)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = typeColor,
                                    unfocusedBorderColor = LocalAppColors.current.border,
                                    focusedTextColor = LocalAppColors.current.text,
                                    unfocusedTextColor = LocalAppColors.current.text
                                )
                            )
                            if (amountInput.isNotBlank()) {
                                val calcHrs = AbsenceUtils.parseAbsenceHours(amountInput)
                                if (calcHrs > 0) {
                                    Text(
                                        text = "💡 المدة المحسوبة: ${AbsenceUtils.formatAbsenceHoursDescription(calcHrs)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = EmeraldGreen,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(top = 2.dp)
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(Pair(true, "مع الصرفة"), Pair(false, "بدون صرفة")).forEach { (isWith, label) ->
                                val isSel = editAbsenceWithSpending == isWith
                                val activeColor = if (isWith) AmberOrange else EarnedBlue
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .background(
                                            if (isSel) activeColor else LocalAppColors.current.text.copy(alpha = 0.08f),
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                        .border(
                                            width = 1.dp,
                                            color = if (isSel) activeColor else LocalAppColors.current.border,
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                        .clickable { editAbsenceWithSpending = isWith },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isSel) Color.White else LocalAppColors.current.textSub
                                    )
                                }
                            }
                        }
                        Text(
                            text = if (editAbsenceWithSpending) {
                                "يؤثر على المستحقات والرصيد وكشف الحساب."
                            } else {
                                "يُحفظ في سجل الغياب فقط ولا يؤثر على الحساب أو الكشف."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (editAbsenceWithSpending) AmberOrange else EarnedBlue,
                            textAlign = TextAlign.Right,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        // Input label
                        val inputLabel = when (transaction.type) {
                            "DEPOSIT" -> "مبلغ الإيداع / الدفعة للحساب ($currency):"
                            else -> "المبلغ ($currency):"
                        }

                        Text(
                            text = inputLabel,
                            color = LocalAppColors.current.textSub,
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Right,
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = amountInput,
                            onValueChange = { amountInput = it },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = typeColor,
                                unfocusedBorderColor = LocalAppColors.current.border,
                                focusedTextColor = LocalAppColors.current.text,
                                unfocusedTextColor = LocalAppColors.current.text
                            )
                        )
                    }
                }

                // Optional voice text / details
                Text(
                    text = "التفاصيل / الملاحظات:",
                    color = LocalAppColors.current.textSub,
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Right,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = voiceTextInput,
                    onValueChange = { voiceTextInput = it },
                    placeholder = { Text("مثلاً: غداء، سلفة طارئة، إلخ", color = LocalAppColors.current.textMuted) },
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = typeColor,
                        unfocusedBorderColor = LocalAppColors.current.border,
                        focusedTextColor = LocalAppColors.current.text,
                        unfocusedTextColor = LocalAppColors.current.text
                    )
                )
            }
        },
        confirmButton = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Save Button
                Button(
                    onClick = {
                        val updatedTx = if (isStructuredPieceTx) {
                            val newQty = pieceQtyInput.toDoubleOrNull() ?: transaction.pieceQuantity
                            val newPrice = piecePriceInput.toDoubleOrNull() ?: transaction.pieceUnitPrice
                            transaction.copy(
                                amount = newQty * newPrice,
                                pieceQuantity = newQty,
                                pieceUnitPrice = newPrice,
                                voiceText = voiceTextInput.ifBlank { null }
                            )
                        } else {
                            val parsedVal = if (transaction.type == "ABSENCE") {
                                if (editAbsenceIsFullDay) fullDayHours else AbsenceUtils.parseAbsenceHours(amountInput)
                            } else {
                                amountInput.toDoubleOrNull() ?: transaction.amount
                            }
                            transaction.copy(
                                amount = if (transaction.type == "ABSENCE" && parsedVal <= 0.0) transaction.amount else parsedVal,
                                voiceText = voiceTextInput.ifBlank { null },
                                withSpending = if (transaction.type == "ABSENCE") editAbsenceWithSpending else transaction.withSpending
                            )
                        }
                        onSave(updatedTx)
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("حفظ", color = Color.White)
                }

                // Delete Button
                Button(
                    onClick = { showDeleteConfirm = true },
                    colors = ButtonDefaults.buttonColors(containerColor = CrimsonRed),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Delete,
                        contentDescription = "حذف",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("حذف", color = Color.White)
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("إلغاء", color = LocalAppColors.current.textSub)
            }
        }
    )
}

fun showBiometricPrompt(
    activity: FragmentActivity,
    onSuccess: () -> Unit,
    onFailure: (String) -> Unit
) {
    val executor = ContextCompat.getMainExecutor(activity)
    val biometricPrompt = BiometricPrompt(
        activity,
        executor,
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                onFailure(errString.toString())
            }

            override fun onAuthenticationFailed() {
                super.onAuthenticationFailed()
                onFailure("فشلت مصادقة بصمة الإصبع")
            }
        }
    )

    val promptInfo = BiometricPrompt.PromptInfo.Builder()
        .setTitle("تسجيل الدخول بالبصمة")
        .setSubtitle("استخدم بصمة إصبعك لفتح التطبيق")
        .setNegativeButtonText("إلغاء")
        .build()

    try {
        biometricPrompt.authenticate(promptInfo)
    } catch (e: Exception) {
        onFailure("الجهاز لا يدعم أو غير مهيأ للبصمة")
    }
}

@Composable
fun AppLockScreen(
    onVerifyPin: (String) -> Boolean,
    biometricEnabled: Boolean,
    onUnlockSuccess: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? FragmentActivity
    var pinEntered by remember { mutableStateOf("") }
    var statusMessage by remember { mutableStateOf("الرجاء إدخال الرمز السري للدخول") }
    var isError by remember { mutableStateOf(false) }

    fun tryUnlockWithBiometrics() {
        if (activity != null && biometricEnabled) {
            showBiometricPrompt(
                activity = activity,
                onSuccess = {
                    onUnlockSuccess()
                },
                onFailure = { err ->
                    statusMessage = err
                    isError = true
                }
            )
        }
    }

    LaunchedEffect(Unit) {
        if (biometricEnabled) {
            tryUnlockWithBiometrics()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(LocalAppColors.current.bg),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(32.dp)
        ) {
            com.example.ui.theme.AppOfficialLogo(
                size = 86.dp,
                showSoftGlow = true,
                contentDescription = "شعار حساب العامل الذكي"
            )

            Text(
                text = "حساب العامل الذكي",
                style = MaterialTheme.typography.headlineMedium,
                color = LocalAppColors.current.text,
                fontWeight = FontWeight.Bold
            )

            Text(
                text = statusMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = if (isError) CrimsonRed else LocalAppColors.current.textSub,
                textAlign = TextAlign.Center
            )

            Row(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                for (i in 1..4) {
                    val isFilled = pinEntered.length >= i
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .background(
                                if (isFilled) EmeraldGreen else Color.Gray.copy(alpha = 0.3f),
                                shape = CircleShape
                            )
                            .border(
                                width = 1.5.dp,
                                color = if (isFilled) EmeraldGreen else Color.Gray,
                                shape = CircleShape
                            )
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                val buttonRows = listOf(
                    listOf("1", "2", "3"),
                    listOf("4", "5", "6"),
                    listOf("7", "8", "9"),
                    listOf("BIO", "0", "DEL")
                )

                for (row in buttonRows) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        for (key in row) {
                            if (key == "BIO") {
                                if (biometricEnabled) {
                                    IconButton(
                                        onClick = { tryUnlockWithBiometrics() },
                                        modifier = Modifier
                                            .size(64.dp)
                                            .background(EmeraldGreen.copy(alpha = 0.2f), shape = CircleShape)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Fingerprint,
                                            contentDescription = "فتح بالبصمة",
                                            tint = EmeraldGreen,
                                            modifier = Modifier.size(28.dp)
                                        )
                                    }
                                } else {
                                    Spacer(modifier = Modifier.size(64.dp))
                                }
                            } else if (key == "DEL") {
                                IconButton(
                                    onClick = {
                                        if (pinEntered.isNotEmpty()) {
                                            pinEntered = pinEntered.dropLast(1)
                                            isError = false
                                            statusMessage = "الرجاء إدخال الرمز السري للدخول"
                                        }
                                    },
                                    modifier = Modifier
                                        .size(64.dp)
                                        .background(LocalAppColors.current.text.copy(alpha = 0.05f), shape = CircleShape)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = "مسح",
                                        tint = LocalAppColors.current.text,
                                        modifier = Modifier.size(24.dp)
                                    )
                                }
                            } else {
                                Button(
                                    onClick = {
                                        if (pinEntered.length < 4) {
                                            pinEntered += key
                                            isError = false
                                            statusMessage = "الرجاء إدخال الرمز السري للدخول"
                                            
                                            if (pinEntered.length == 4) {
                                                if (onVerifyPin(pinEntered)) {
                                                    onUnlockSuccess()
                                                } else {
                                                    pinEntered = ""
                                                    isError = true
                                                    statusMessage = "الرمز السري غير صحيح! حاول مجدداً"
                                                }
                                            }
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = LocalAppColors.current.text.copy(alpha = 0.05f)),
                                    shape = CircleShape,
                                    modifier = Modifier.size(64.dp)
                                ) {
                                    Text(
                                        text = key,
                                        style = MaterialTheme.typography.titleLarge,
                                        color = LocalAppColors.current.text,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WorkerAccountsDialog(
    currentActiveUser: String?,
    registeredUsers: List<String>,
    alwaysOpenDefaultAccount: Boolean = false,
    onToggleAlwaysOpen: (Boolean) -> Unit = {},
    onDismiss: () -> Unit,
    onLogin: (String) -> Unit,
    onRegister: (String, Double, Long, String, Double, Boolean, Int, Int, Double, String, List<Pair<String, Double>>) -> Unit,
    onDeleteUser: (String) -> Unit,
    onPrintBalancesReport: () -> Unit = {},
    isRecovering: Boolean = false,
    onRecoverFromCloud: (() -> Unit)? = null,
    maxAllowedWorkers: Int = 1,
    isEnterpriseTier: Boolean = false,
    archivedWorkers: Set<String> = emptySet(),
    cloudLinkedWorker: String? = null,
    isIndividualSwitchLocked: Boolean = false,
    canWriteOperations: Boolean = true,
    onRequireSubscription: () -> Unit = {},
    onArchiveWorker: (String) -> Unit = {},
    onUnarchiveWorker: (String) -> Unit = {},
    onRenameWorker: (String, String) -> Unit = { _, _ -> },
    onUpgradeEnterprise: () -> Unit = {},
    nextEmployeeNumber: Int = com.example.util.EmployeeRegistryManager.FIRST_EMPLOYEE_NUMBER,
    employeeNumbers: Map<String, Int> = emptyMap(),
    onRegisterWithDetails: ((String, Double, Long, String, Double, Boolean, Int, Int, Double, String, List<Pair<String, Double>>, Int?, String, String, String) -> Unit)? = null
) {
    val context = LocalContext.current
    val activeWorkersList = registeredUsers.filterNot { w -> archivedWorkers.any { it.equals(w, ignoreCase = true) } }
    val archivedWorkersList = registeredUsers.filter { w -> archivedWorkers.any { it.equals(w, ignoreCase = true) } }
    val canAddMoreWorkers = canWriteOperations && activeWorkersList.size < maxAllowedWorkers
    var showCreateForm by remember { mutableStateOf(canWriteOperations && registeredUsers.isEmpty()) }
    var userToDelete by remember { mutableStateOf<String?>(null) }
    var workerToRename by remember { mutableStateOf<String?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var renameError by remember { mutableStateOf<String?>(null) }

    var nameInput by remember { mutableStateOf("") }
    var employeeNumberInput by remember(nextEmployeeNumber) { mutableStateOf(nextEmployeeNumber.toString()) }
    var contactPhoneInput by remember { mutableStateOf("") }
    var contactEmailInput by remember { mutableStateOf("") }
    var employeeNotesInput by remember { mutableStateOf("") }
    var workMode by remember { mutableStateOf("MONTHLY") }
    var salaryInput by remember { mutableStateOf("") }
    var pieceNameInput by remember { mutableStateOf("") }
    var piecePriceInput by remember { mutableStateOf("") }
    val initialPieces = remember { mutableStateListOf<Pair<String, Double>>() }
    var currencyInput by remember { mutableStateOf("ريال يمني") }
    var standardSpendingInput by remember { mutableStateOf("2000") }
    var isOpeningBalanceCredit by remember { mutableStateOf(true) }
    var openingBalanceInput by remember { mutableStateOf("0") }
    
    var dailyReminderEnabled by remember { mutableStateOf(true) }
    var dailyReminderHour by remember { mutableStateOf(5) }
    var dailyReminderMinute by remember { mutableStateOf(0) }
    
    var selectedDateInMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var showDatePicker by remember { mutableStateOf(false) }
    
    val sdf = SimpleDateFormat("yyyy/MM/dd", Locale.US)
    
    val isDarkPicker = LocalIsDarkTheme.current
    val timePickerDialog = remember(isDarkPicker) {
        themedTimePickerDialog(
            context,
            isDarkPicker,
            { _, hourOfDay, minuteOfHour ->
                dailyReminderHour = hourOfDay
                dailyReminderMinute = minuteOfHour
            },
            dailyReminderHour,
            dailyReminderMinute,
            false
        )
    }

    if (showDatePicker) {
        val datePickerState = rememberDatePickerState(initialSelectedDateMillis = selectedDateInMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            shape = AppDesignTokens.ShapeDialog,
            colors = DatePickerDefaults.colors(containerColor = LocalAppColors.current.surface),
            confirmButton = {
                TextButton(onClick = {
                    datePickerState.selectedDateMillis?.let { selectedDateInMillis = it }
                    showDatePicker = false
                }) {
                    Text("موافق", fontWeight = FontWeight.Bold, color = EmeraldGreen)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("إلغاء", color = CrimsonRed)
                }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    if (userToDelete != null) {
        AlertDialog(
            onDismissRequest = { userToDelete = null },
            containerColor = LocalAppColors.current.surface,
            titleContentColor = LocalAppColors.current.text,
            textContentColor = LocalAppColors.current.textSub,
            shape = AppDesignTokens.ShapeDialog,
            title = {
                Text("حذف حساب العامل ⚠️", fontWeight = FontWeight.Bold, color = CrimsonRed)
            },
            text = {
                Text(
                    "هل أنت متأكد من حذف حساب (${userToDelete}) بجميع بياناته وعملياته المالية؟ لا يمكن التراجع عن هذا الإجراء.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalAppColors.current.text
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        val name = userToDelete!!
                        userToDelete = null
                        if (!canWriteOperations) {
                            onRequireSubscription()
                        } else {
                            onDeleteUser(name)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CrimsonRed)
                ) {
                    Text(
                        text = if (canWriteOperations) "نعم، حذف الحساب" else "اشترك للحذف 🔒",
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { userToDelete = null }) {
                    Text("إلغاء", color = LocalAppColors.current.textSub)
                }
            }
        )
    }

    if (workerToRename != null) {
        val currentOldName = workerToRename!!
        val empNo = employeeNumbers[currentOldName]
        AlertDialog(
            onDismissRequest = {
                workerToRename = null
                renameError = null
            },
            containerColor = LocalAppColors.current.surface,
            titleContentColor = LocalAppColors.current.text,
            textContentColor = LocalAppColors.current.textSub,
            shape = AppDesignTokens.ShapeDialog,
            title = {
                Text(
                    text = "تعديل اسم الموظف",
                    color = LocalAppColors.current.text,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = if (empNo != null) {
                            "سيتم تحديث اسم الموظف (رقم وظيفي #$empNo) مع الحفاظ على جميع السجلات والعمليات المالية."
                        } else {
                            "سيتم تحديث اسم الموظف مع الحفاظ على الرقم الوظيفي وجميع السجلات والعمليات المالية."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalAppColors.current.textSub
                    )
                    OutlinedTextField(
                        value = renameInput,
                        onValueChange = {
                            renameInput = it
                            renameError = null
                        },
                        label = { Text("الاسم الجديد") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("rename_worker_input")
                    )
                    renameError?.let { err ->
                        Text(
                            text = "⚠️ $err",
                            style = MaterialTheme.typography.bodySmall,
                            color = CrimsonRed
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = renameInput.trim()
                        when {
                            trimmed.isEmpty() -> renameError = "يرجى إدخال اسم صحيح."
                            trimmed.equals(currentOldName, ignoreCase = false) -> {
                                workerToRename = null
                                renameError = null
                            }
                            registeredUsers.any { !it.equals(currentOldName, ignoreCase = false) && it.equals(trimmed, ignoreCase = true) } -> {
                                renameError = "يوجد موظف آخر مسجل بهذا الاسم بالفعل."
                            }
                            else -> {
                                onRenameWorker(currentOldName, trimmed)
                                workerToRename = null
                                renameError = null
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                    modifier = Modifier.testTag("confirm_rename_worker_button")
                ) {
                    Text("حفظ الاسم", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        workerToRename = null
                        renameError = null
                    }
                ) {
                    Text("إلغاء", color = LocalAppColors.current.textSub)
                }
            }
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthRegular)
                .imePadding()
                .padding(vertical = 12.dp),
            colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.surface),
            shape = AppDesignTokens.ShapeDialog,
            border = BorderStroke(1.dp, LocalAppColors.current.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .background(EmeraldGreen.copy(alpha = 0.15f), CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Group,
                                contentDescription = null,
                                tint = EmeraldGreen,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "حسابات العمال",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = LocalAppColors.current.text
                            )
                            Text(
                                text = "التبديل بين الحسابات أو إضافة عامل جديد",
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalAppColors.current.textSub
                            )
                        }
                    }

                    IconButton(onClick = onDismiss) {
                        Icon(imageVector = Icons.Default.Close, contentDescription = "إغلاق", tint = LocalAppColors.current.textSub)
                    }
                }

                HorizontalDivider(color = LocalAppColors.current.border, thickness = 1.dp)

                if (isRecovering) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("worker_dialog_recovery_progress"),
                        colors = CardDefaults.cardColors(containerColor = EarnedBlue.copy(alpha = 0.10f)),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.35f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = EarnedBlue
                            )
                            Text(
                                text = "جاري استرجاع حسابات العمال وعملياتهم من السحابة...",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = EarnedBlue
                            )
                        }
                    }
                }

                if (onRecoverFromCloud != null) {
                    OutlinedButton(
                        onClick = onRecoverFromCloud,
                        enabled = !isRecovering,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.6f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("worker_dialog_recover_cloud_button")
                    ) {
                        if (isRecovering) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = EarnedBlue
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "جاري الاسترجاع من السحابة...",
                                color = EarnedBlue,
                                fontWeight = FontWeight.Bold
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.CloudDownload,
                                contentDescription = null,
                                tint = EarnedBlue
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "استعادة الحسابات من السحابة",
                                color = EarnedBlue,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                if (!currentActiveUser.isNullOrBlank()) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = EmeraldGreen.copy(alpha = 0.12f)),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.3f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = EmeraldGreen,
                                modifier = Modifier.size(22.dp)
                            )
                            Column {
                                Text(
                                    text = "الحساب النشط حالياً:",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = EmeraldGreen,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = currentActiveUser,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = LocalAppColors.current.text
                                )
                            }
                        }
                    }
                }

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = EarnedBlue.copy(alpha = 0.08f)),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.3f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (isEnterpriseTier) "باقة المؤسسة (متعددة العمال)" else "حساب فردي (عامل واحد)",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = EarnedBlue
                            )
                            Text(
                                text = "العمال النشطون: ${activeWorkersList.size} من $maxAllowedWorkers",
                                style = MaterialTheme.typography.labelSmall,
                                color = LocalAppColors.current.textSub
                            )
                        }
                        if (!canAddMoreWorkers) {
                            OutlinedButton(onClick = onUpgradeEnterprise) {
                                Text("ترقية", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = AmberOrange)
                            }
                        }
                    }
                }

                if (isIndividualSwitchLocked && !cloudLinkedWorker.isNullOrBlank()) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("individual_switch_lock_banner"),
                        colors = CardDefaults.cardColors(containerColor = AmberOrange.copy(alpha = 0.14f)),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, AmberOrange.copy(alpha = 0.65f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "🔒 الحساب الفردي مقفل على ($cloudLinkedWorker) بعد الاستعادة السحابية.",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = AmberOrange
                            )
                            Text(
                                text = "الحسابات المحلية الأخرى ظاهرة للمعاينة فقط ولا يمكن التبديل إليها في الباقة الفردية.",
                                style = MaterialTheme.typography.labelSmall,
                                color = LocalAppColors.current.textSub
                            )
                            OutlinedButton(
                                onClick = onUpgradeEnterprise,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, AmberOrange),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                            ) {
                                Text("ترقية لباقة المؤسسات للتبديل بحرية", color = AmberOrange, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                if (registeredUsers.isNotEmpty()) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "اختر حساب العامل للتبديل مباشرة:",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = LocalAppColors.current.text
                        )

                        activeWorkersList.forEach { user ->
                            val isActive = (user == currentActiveUser)
                            val isLockedForSwitch = isIndividualSwitchLocked &&
                                !cloudLinkedWorker.isNullOrBlank() &&
                                !user.equals(cloudLinkedWorker, ignoreCase = true)
                            val accent = when {
                                isActive -> EmeraldGreen
                                isLockedForSwitch -> AmberOrange
                                else -> EarnedBlue
                            }
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                color = if (isActive) EmeraldGreen.copy(alpha = 0.08f) else LocalAppColors.current.bg.copy(alpha = 0.65f),
                                shape = RoundedCornerShape(16.dp),
                                border = BorderStroke(
                                    width = if (isActive) 1.4.dp else 0.8.dp,
                                    color = when {
                                        isActive -> EmeraldGreen.copy(alpha = 0.7f)
                                        isLockedForSwitch -> AmberOrange.copy(alpha = 0.45f)
                                        else -> LocalAppColors.current.border.copy(alpha = 0.8f)
                                    }
                                )
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        // Avatar badge
                                        Box(
                                            modifier = Modifier
                                                .size(40.dp)
                                                .background(accent.copy(alpha = 0.16f), CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            if (isLockedForSwitch) {
                                                Icon(
                                                    imageVector = Icons.Default.Lock,
                                                    contentDescription = null,
                                                    tint = AmberOrange,
                                                    modifier = Modifier.size(19.dp)
                                                )
                                            } else if (isActive) {
                                                Icon(
                                                    imageVector = Icons.Default.Check,
                                                    contentDescription = null,
                                                    tint = EmeraldGreen,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            } else {
                                                Text(
                                                    text = user.trim().take(1).ifBlank { "ع" },
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = accent
                                                )
                                            }
                                        }

                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            Text(
                                                text = user,
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontWeight = FontWeight.Bold,
                                                color = if (isLockedForSwitch) LocalAppColors.current.textSub else LocalAppColors.current.text,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (isActive) {
                                                Text(
                                                    text = "نشط الآن",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = EmeraldGreen,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            } else if (isLockedForSwitch) {
                                                Text(
                                                    text = "مقفل (حساب فردي)",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = AmberOrange,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.testTag("worker_locked_badge_$user")
                                                )
                                            }
                                        }

                                        if (!isActive) {
                                            Button(
                                                onClick = { onLogin(user) },
                                                enabled = !isLockedForSwitch,
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = EmeraldGreen,
                                                    disabledContainerColor = LocalAppColors.current.border
                                                ),
                                                shape = RoundedCornerShape(10.dp),
                                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                                modifier = Modifier
                                                    .padding(end = 6.dp)
                                                    .heightIn(min = 48.dp)
                                                    .testTag("switch_worker_button_$user")
                                            ) {
                                                Text(
                                                    text = if (isLockedForSwitch) "مقفل" else "تبديل",
                                                    color = if (isLockedForSwitch) LocalAppColors.current.textMuted else Color.White,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        IconButton(
                                            onClick = {
                                                if (!canWriteOperations) {
                                                    onRequireSubscription()
                                                } else {
                                                    workerToRename = user
                                                    renameInput = user
                                                    renameError = null
                                                }
                                            },
                                            modifier = Modifier.testTag("rename_worker_button_$user")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Edit,
                                                contentDescription = "تعديل اسم الموظف",
                                                tint = EarnedBlue,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }

                                        if (activeWorkersList.size > 1 && !isLockedForSwitch) {
                                            IconButton(onClick = {
                                                if (!canWriteOperations) onRequireSubscription() else onArchiveWorker(user)
                                            }) {
                                                Icon(
                                                    imageVector = Icons.Default.Archive,
                                                    contentDescription = "أرشفة العامل",
                                                    tint = AmberOrange,
                                                    modifier = Modifier.size(20.dp)
                                                )
                                            }
                                        }

                                        IconButton(onClick = {
                                            if (!canWriteOperations) onRequireSubscription() else userToDelete = user
                                        }) {
                                            Icon(
                                                imageVector = Icons.Default.Delete,
                                                contentDescription = "حذف العامل",
                                                tint = CrimsonRed,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (archivedWorkersList.isNotEmpty()) {
                            Text(
                                text = "عمال مؤرشفون (البيانات محفوظة):",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = AmberOrange
                            )
                            archivedWorkersList.forEach { archivedUser ->
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.bg.copy(alpha = 0.45f)),
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, AmberOrange.copy(alpha = 0.4f))
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = archivedUser,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = LocalAppColors.current.textSub,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            TextButton(onClick = {
                                                if (!canWriteOperations) onRequireSubscription() else onUnarchiveWorker(archivedUser)
                                            }) {
                                                Text("استعادة", color = EmeraldGreen, fontWeight = FontWeight.Bold)
                                            }
                                            IconButton(onClick = {
                                                if (!canWriteOperations) onRequireSubscription() else userToDelete = archivedUser
                                            }) {
                                                Icon(imageVector = Icons.Default.Delete, contentDescription = "حذف العامل", tint = CrimsonRed)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (registeredUsers.isNotEmpty()) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleAlwaysOpen(!alwaysOpenDefaultAccount) },
                        colors = CardDefaults.cardColors(
                            containerColor = if (alwaysOpenDefaultAccount) EmeraldGreen.copy(alpha = 0.12f) else LocalAppColors.current.bg
                        ),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, if (alwaysOpenDefaultAccount) EmeraldGreen else LocalAppColors.current.border)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.VpnKey,
                                    contentDescription = null,
                                    tint = if (alwaysOpenDefaultAccount) EmeraldGreen else LocalAppColors.current.textMuted
                                )
                                Column {
                                    Text(
                                        text = "الدخول التلقائي دائماً بهذا الحساب عند الفتح",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = LocalAppColors.current.text
                                    )
                                    Text(
                                        text = if (alwaysOpenDefaultAccount)
                                            "مفعل: يتم فتح حساب (${currentActiveUser ?: ""}) مباشرة عند تشغيل التطبيق."
                                            else "معطل: تظهر قائمة اختيار الحسابات في كل مرة تفتح فيها التطبيق.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (alwaysOpenDefaultAccount) EmeraldGreen else LocalAppColors.current.textMuted
                                    )
                                }
                            }
                            Switch(
                                checked = alwaysOpenDefaultAccount,
                                onCheckedChange = { onToggleAlwaysOpen(it) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = EmeraldGreen
                                )
                            )
                        }
                    }

                    Button(
                        onClick = onPrintBalancesReport,
                        colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Default.Print,
                            contentDescription = null,
                            tint = Color.White
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "📄 طباعة كشف أرصدة جميع العمال (PDF)",
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                if (canAddMoreWorkers) {
                    Button(
                        onClick = { showCreateForm = !showCreateForm },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (showCreateForm) LocalAppColors.current.border else EarnedBlue
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = if (showCreateForm) Icons.Default.ExpandLess else Icons.Default.Add,
                            contentDescription = null,
                            tint = Color.White
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (showCreateForm) "إخفاء نموذج الإضافة" else "عمل / إضافة حساب عامل جديد",
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else if (!canWriteOperations) {
                    Button(
                        onClick = onRequireSubscription,
                        colors = ButtonDefaults.buttonColors(containerColor = CrimsonRed),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("readonly_add_worker_subscribe_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            tint = Color.White
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "وضع القراءة فقط • اشترك لإضافة أو حذف عمال",
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                } else {
                    Button(
                        onClick = onUpgradeEnterprise,
                        colors = ButtonDefaults.buttonColors(containerColor = AmberOrange),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("upgrade_enterprise_workers_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.WorkspacePremium,
                            contentDescription = null,
                            tint = Color.Black
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "تم بلوغ حد العمال ($maxAllowedWorkers) • ترقية لحساب مؤسسة",
                            color = Color.Black,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                AnimatedVisibility(visible = showCreateForm) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.bg),
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.4f))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            horizontalAlignment = Alignment.End,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "📝 بيانات العامل الجديد:",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = EarnedBlue
                            )

                            Text("اسم العامل / الموظف:", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textSub)
                            OutlinedTextField(
                                value = nameInput,
                                onValueChange = { nameInput = it },
                                placeholder = { Text("مثلاً: أخي علي / حسام", color = LocalAppColors.current.textMuted) },
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = EmeraldGreen,
                                    unfocusedBorderColor = LocalAppColors.current.border
                                )
                            )

                            // Auto-generated independent employee number (starts at 1, editable before save ONLY)
                            Text("رقم الموظف (يبدأ من 1 - قابل للتعديل قبل الحفظ فقط):", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textSub)
                            OutlinedTextField(
                                value = employeeNumberInput,
                                onValueChange = { employeeNumberInput = it.filter { ch -> ch.isDigit() } },
                                placeholder = { Text(nextEmployeeNumber.toString(), color = LocalAppColors.current.textMuted) },
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("new_employee_number_input"),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = EarnedBlue,
                                    unfocusedBorderColor = LocalAppColors.current.border
                                )
                            )
                            OutlinedTextField(
                                value = contactPhoneInput,
                                onValueChange = { contactPhoneInput = it },
                                placeholder = { Text("رقم التواصل (اختياري)", color = LocalAppColors.current.textMuted) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = contactEmailInput,
                                onValueChange = { contactEmailInput = it },
                                placeholder = { Text("البريد الإلكتروني (اختياري)", color = LocalAppColors.current.textMuted) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = employeeNotesInput,
                                onValueChange = { employeeNotesInput = it },
                                placeholder = { Text("ملاحظات عن الموظف (اختياري)", color = LocalAppColors.current.textMuted) },
                                modifier = Modifier.fillMaxWidth()
                            )

                            Text("نظام العمل:", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textSub)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = workMode == "MONTHLY",
                                    onClick = { workMode = "MONTHLY" },
                                    label = { Text("📅 بالشهر", fontWeight = if (workMode == "MONTHLY") FontWeight.Bold else FontWeight.Normal) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = EarnedBlue,
                                        selectedLabelColor = Color.White
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                                FilterChip(
                                    selected = workMode == "PIECE",
                                    onClick = { workMode = "PIECE" },
                                    label = { Text("🧵 بالقطعة", fontWeight = if (workMode == "PIECE") FontWeight.Bold else FontWeight.Normal) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = EmeraldGreen,
                                        selectedLabelColor = Color.White
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            if (workMode == "PIECE") {
                                Text("أصناف وأسعار القطع (اختياري - يمكن إضافتها لاحقاً):", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textSub)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = piecePriceInput,
                                        onValueChange = { piecePriceInput = it },
                                        placeholder = { Text("السعر", color = LocalAppColors.current.textMuted) },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        textStyle = MaterialTheme.typography.bodySmall.copy(color = LocalAppColors.current.text),
                                        singleLine = true,
                                        modifier = Modifier.weight(0.9f)
                                    )
                                    OutlinedTextField(
                                        value = pieceNameInput,
                                        onValueChange = { pieceNameInput = it },
                                        placeholder = { Text("اسم القطعة", color = LocalAppColors.current.textMuted) },
                                        textStyle = MaterialTheme.typography.bodySmall.copy(color = LocalAppColors.current.text),
                                        singleLine = true,
                                        modifier = Modifier.weight(1.3f)
                                    )
                                    IconButton(
                                        onClick = {
                                            val pPrice = piecePriceInput.toDoubleOrNull() ?: 0.0
                                            if (pieceNameInput.isNotBlank() && pPrice > 0.0) {
                                                initialPieces.add(pieceNameInput.trim() to pPrice)
                                                pieceNameInput = ""
                                                piecePriceInput = ""
                                            }
                                        },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .background(EmeraldGreen, RoundedCornerShape(10.dp))
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = "إضافة قطعة", tint = Color.White)
                                    }
                                }
                                initialPieces.forEachIndexed { idx, (pName, pPrice) ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(EmeraldGreen.copy(alpha = 0.1f), RoundedCornerShape(8.dp))
                                            .padding(horizontal = 10.dp, vertical = 4.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        IconButton(
                                            onClick = { initialPieces.removeAt(idx) }
                                        ) {
                                            Icon(Icons.Default.Delete, contentDescription = "حذف", tint = CrimsonRed, modifier = Modifier.size(18.dp))
                                        }
                                        Text(
                                            text = "$pName — ${pPrice.toInt()} $currencyInput",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Bold,
                                            color = LocalAppColors.current.text
                                        )
                                    }
                                }
                            } else {
                                Text("الراتب الشهري الأساسي:", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textSub)
                                OutlinedTextField(
                                    value = salaryInput,
                                    onValueChange = { salaryInput = it },
                                    placeholder = { Text("ادخل الراتب الشهري", color = LocalAppColors.current.textMuted) },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = EmeraldGreen,
                                        unfocusedBorderColor = LocalAppColors.current.border
                                    )
                                )
                            }

                            Text("العملة الرئيسية:", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textSub)
                            OutlinedTextField(
                                value = currencyInput,
                                onValueChange = { currencyInput = it },
                                placeholder = { Text("مثلاً: ريال يمني", color = LocalAppColors.current.textMuted) },
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = EmeraldGreen,
                                    unfocusedBorderColor = LocalAppColors.current.border
                                )
                            )

                            val popularCurrenciesList = listOf(
                                "ريال يمني 🇾🇪", "ريال سعودي 🇸🇦", "دولار أمريكي 💵", "درهم إماراتي 🇦🇪", "جنيه مصري 🇪🇬", "دينار كويتي 🇰🇼"
                            )

                            @OptIn(ExperimentalLayoutApi::class)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                popularCurrenciesList.forEach { currItem ->
                                    val cleanCurr = currItem.split(" ")[0]
                                    val isSelected = currencyInput.trim() == currItem.trim() || currencyInput.trim() == cleanCurr
                                    FilterChip(
                                        selected = isSelected,
                                        onClick = { currencyInput = cleanCurr },
                                        label = { Text(currItem, style = MaterialTheme.typography.bodySmall) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = EmeraldGreen,
                                            selectedLabelColor = Color.White
                                        )
                                    )
                                }
                            }

                            Text("رصيد سابق / افتتاحي (حالة الرصيد القديم):", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textSub)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = isOpeningBalanceCredit,
                                    onClick = { isOpeningBalanceCredit = true },
                                    label = { Text("له دائن (+)", fontWeight = if (isOpeningBalanceCredit) FontWeight.Bold else FontWeight.Normal) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = EmeraldGreen,
                                        selectedLabelColor = Color.White
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                                FilterChip(
                                    selected = !isOpeningBalanceCredit,
                                    onClick = { isOpeningBalanceCredit = false },
                                    label = { Text("عليه سلف/مدين (-)", fontWeight = if (!isOpeningBalanceCredit) FontWeight.Bold else FontWeight.Normal) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = CrimsonRed,
                                        selectedLabelColor = Color.White
                                    ),
                                    modifier = Modifier.weight(1f)
                                )
                            }
                            OutlinedTextField(
                                value = openingBalanceInput,
                                onValueChange = { openingBalanceInput = it },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                placeholder = { Text("0 إذا لا يوجد", color = LocalAppColors.current.textMuted) },
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = if (isOpeningBalanceCredit) EmeraldGreen else CrimsonRed,
                                    unfocusedBorderColor = LocalAppColors.current.border
                                )
                            )

                            Text("تاريخ بدء العمل:", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textSub)
                            Button(
                                onClick = { showDatePicker = true },
                                colors = ButtonDefaults.buttonColors(containerColor = LocalAppColors.current.surface),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.fillMaxWidth().height(44.dp),
                                border = BorderStroke(1.dp, LocalAppColors.current.border)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(imageVector = Icons.Default.CalendarToday, contentDescription = null, tint = EmeraldGreen)
                                    Text(
                                        text = sdf.format(Date(selectedDateInMillis)),
                                        color = LocalAppColors.current.text,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Switch(
                                    checked = dailyReminderEnabled,
                                    onCheckedChange = { dailyReminderEnabled = it },
                                    colors = SwitchDefaults.colors(checkedThumbColor = EmeraldGreen)
                                )
                                Text("تأكيد التنبيه الصوتي اليومي", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.text)
                            }

                            Button(
                                onClick = {
                                    if (!canWriteOperations) {
                                        onRequireSubscription()
                                        return@Button
                                    }
                                    if (nameInput.isBlank()) {
                                        Toast.makeText(context, "الرجاء إدخال اسم العامل", Toast.LENGTH_SHORT).show()
                                        return@Button
                                    }
                                    val sal = if (workMode == "PIECE") 0.0 else (salaryInput.toDoubleOrNull() ?: 0.0)
                                    val stdSpend = standardSpendingInput.toDoubleOrNull() ?: 2000.0
                                    val rawOpBal = openingBalanceInput.toDoubleOrNull() ?: 0.0
                                    val opBal = if (isOpeningBalanceCredit) Math.abs(rawOpBal) else -Math.abs(rawOpBal)

                                    val parsedEmpNum = employeeNumberInput.trim().toIntOrNull()
                                    if (onRegisterWithDetails != null) {
                                        onRegisterWithDetails(
                                            nameInput.trim(),
                                            sal,
                                            selectedDateInMillis,
                                            currencyInput.trim().ifBlank { "ريال يمني" },
                                            stdSpend,
                                            dailyReminderEnabled,
                                            dailyReminderHour,
                                            dailyReminderMinute,
                                            opBal,
                                            workMode,
                                            initialPieces.toList(),
                                            parsedEmpNum,
                                            contactPhoneInput.trim(),
                                            contactEmailInput.trim(),
                                            employeeNotesInput.trim()
                                        )
                                    } else {
                                        onRegister(
                                            nameInput.trim(),
                                            sal,
                                            selectedDateInMillis,
                                            currencyInput.trim().ifBlank { "ريال يمني" },
                                            stdSpend,
                                            dailyReminderEnabled,
                                            dailyReminderHour,
                                            dailyReminderMinute,
                                            opBal,
                                            workMode,
                                            initialPieces.toList()
                                        )
                                    }
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth().height(48.dp)
                            ) {
                                Icon(imageVector = Icons.Default.Check, contentDescription = null, tint = Color.White)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("حفظ وإنشاء الحساب والدخول مباشرة 🚀", color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = LocalAppColors.current.border),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("إغلاق", color = LocalAppColors.current.text, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrintWorkersOptionsDialog(
    registeredUsers: List<String>,
    activeUser: String?,
    onDismiss: () -> Unit,
    onConfirmPrint: (cutoffDateMs: Long?, selectedWorkers: Set<String>) -> Unit
) {
    val context = LocalContext.current
    var selectedWorkers by remember(registeredUsers) { mutableStateOf(registeredUsers.toSet()) }

    // Date selection mode:
    // 0 = حتى اليوم (الرصيد الفعلي الحالي)
    // 1 = نهاية الشهر السابق (تلقائياً)
    // 2 = تاريخ مخصص
    var dateMode by remember { mutableIntStateOf(0) }

    // Calculate end of previous month (e.g., in September, gives August 31st at 23:59:59)
    val lastDayOfPreviousMonthMs = remember {
        Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1)
            add(Calendar.DAY_OF_MONTH, -1)
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }.timeInMillis
    }

    val prevMonthName = remember {
        val cal = Calendar.getInstance().apply { timeInMillis = lastDayOfPreviousMonthMs }
        SimpleDateFormat("MMMM", Locale("ar")).format(cal.time)
    }
    val prevMonthDateStr = remember {
        SimpleDateFormat("yyyy/MM/dd", Locale.US).format(Date(lastDayOfPreviousMonthMs))
    }

    var customDateMs by remember { mutableStateOf(lastDayOfPreviousMonthMs) }
    var showCustomDatePicker by remember { mutableStateOf(false) }

    val dateSdf = remember { SimpleDateFormat("yyyy/MM/dd", Locale.US) }

    val effectiveCutoffMs: Long? = when (dateMode) {
        0 -> null
        1 -> lastDayOfPreviousMonthMs
        2 -> customDateMs
        else -> null
    }

    if (showCustomDatePicker) {
        val cal = Calendar.getInstance().apply { timeInMillis = customDateMs }
        themedDatePickerDialog(
            context,
            LocalIsDarkTheme.current,
            { _, yr, mo, dy ->
                val chosenCal = Calendar.getInstance().apply {
                    set(Calendar.YEAR, yr)
                    set(Calendar.MONTH, mo)
                    set(Calendar.DAY_OF_MONTH, dy)
                    set(Calendar.HOUR_OF_DAY, 23)
                    set(Calendar.MINUTE, 59)
                    set(Calendar.SECOND, 59)
                    set(Calendar.MILLISECOND, 999)
                }
                customDateMs = chosenCal.timeInMillis
                dateMode = 2
                showCustomDatePicker = false
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).apply {
            setOnCancelListener { showCustomDatePicker = false }
            show()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthWide)
                .fillMaxHeight(AppDesignTokens.DialogMaxHeightFraction)
                .imePadding()
                .padding(vertical = 12.dp),
            shape = AppDesignTokens.ShapeDialog,
            colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.surface),
            border = BorderStroke(1.dp, LocalAppColors.current.border),
            elevation = CardDefaults.cardElevation(defaultElevation = 8.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(20.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(ForestGreen.copy(alpha = 0.15f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Print,
                                contentDescription = null,
                                tint = ForestGreen,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "خيارات طباعة كشف الأرصدة",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = LocalAppColors.current.text
                            )
                            Text(
                                text = "تخصيص تاريخ الاحتساب والعمال المشمولين",
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalAppColors.current.textMuted
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(CircleShape)
                            .background(LocalAppColors.current.surface)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "إغلاق",
                            tint = LocalAppColors.current.textMuted
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = LocalAppColors.current.border)
                Spacer(modifier = Modifier.height(14.dp))

                // Scrollable Content
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // --- SECTION 1: DATE SELECTION ---
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.surface),
                        border = BorderStroke(1.dp, LocalAppColors.current.border)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    imageVector = Icons.Default.CalendarToday,
                                    contentDescription = null,
                                    tint = EarnedBlue,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "تاريخ احتساب الأرصدة:",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = LocalAppColors.current.text
                                )
                            }
                            Spacer(modifier = Modifier.height(10.dp))

                            // Option 0: حتى اليوم (الرصيد الفعلي الحالي)
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { dateMode = 0 },
                                color = if (dateMode == 0) EarnedBlue.copy(alpha = 0.12f) else LocalAppColors.current.bg,
                                border = BorderStroke(
                                    width = if (dateMode == 0) 1.5.dp else 1.dp,
                                    color = if (dateMode == 0) EarnedBlue else LocalAppColors.current.border
                                ),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = dateMode == 0,
                                        onClick = { dateMode = 0 },
                                        colors = RadioButtonDefaults.colors(selectedColor = EarnedBlue)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column {
                                        Text(
                                            text = "حتى اليوم (الرصيد الفعلي الحالي)",
                                            fontWeight = if (dateMode == 0) FontWeight.Bold else FontWeight.Normal,
                                            color = LocalAppColors.current.text,
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                        Text(
                                            text = "احتساب جميع الساعات والأيام والعمليات حتى اللحظة",
                                            color = LocalAppColors.current.textMuted,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            // Option 1: نهاية الشهر السابق (مثلاً 31/08 لنهاية شهر 8)
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { dateMode = 1 },
                                color = if (dateMode == 1) EmeraldGreenDeep.copy(alpha = 0.12f) else LocalAppColors.current.bg,
                                border = BorderStroke(
                                    width = if (dateMode == 1) 1.5.dp else 1.dp,
                                    color = if (dateMode == 1) EmeraldGreenDeep else LocalAppColors.current.border
                                ),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = dateMode == 1,
                                        onClick = { dateMode = 1 },
                                        colors = RadioButtonDefaults.colors(selectedColor = EmeraldGreenDeep)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column {
                                        Text(
                                            text = "نهاية الشهر السابق ($prevMonthDateStr)",
                                            fontWeight = if (dateMode == 1) FontWeight.Bold else FontWeight.Normal,
                                            color = LocalAppColors.current.text,
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                        Text(
                                            text = "مطابقة كشف صاحب الشغل لنهاية شهر $prevMonthName",
                                            color = LocalAppColors.current.textMuted,
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            // Option 2: تاريخ مخصص يحدده المستخدم
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable {
                                        dateMode = 2
                                        showCustomDatePicker = true
                                    },
                                color = if (dateMode == 2) AmberOrangeDeep.copy(alpha = 0.12f) else LocalAppColors.current.bg,
                                border = BorderStroke(
                                    width = if (dateMode == 2) 1.5.dp else 1.dp,
                                    color = if (dateMode == 2) AmberOrangeDeep else LocalAppColors.current.border
                                ),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    RadioButton(
                                        selected = dateMode == 2,
                                        onClick = {
                                            dateMode = 2
                                            showCustomDatePicker = true
                                        },
                                        colors = RadioButtonDefaults.colors(selectedColor = AmberOrangeDeep)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "تحديد تاريخ كشف مخصص 📅",
                                            fontWeight = if (dateMode == 2) FontWeight.Bold else FontWeight.Normal,
                                            color = LocalAppColors.current.text,
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                        Text(
                                            text = if (dateMode == 2) "التاريخ المعتمد: ${dateSdf.format(Date(customDateMs))}" else "اختر أي تاريخ كشف تريده (مثلاً 31/08)",
                                            color = if (dateMode == 2) AmberOrangeDeep else LocalAppColors.current.textMuted,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = if (dateMode == 2) FontWeight.Bold else FontWeight.Normal
                                        )
                                    }
                                    FilledTonalButton(
                                        onClick = {
                                            dateMode = 2
                                            showCustomDatePicker = true
                                        },
                                        shape = RoundedCornerShape(8.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                    ) {
                                        Text("تغيير 📅", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }

                            // Notice Banner
                            Spacer(modifier = Modifier.height(10.dp))
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = LocalAppColors.current.bg,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Info,
                                        contentDescription = null,
                                        tint = if (effectiveCutoffMs != null) EmeraldGreenDeep else EarnedBlue,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (effectiveCutoffMs != null) {
                                            "⏳ سيتم احتساب الأرصدة وساعات العمل والمسحوبات حتى نهاية يوم ${dateSdf.format(Date(effectiveCutoffMs))} فقط."
                                        } else {
                                            "⏳ سيتم احتساب الأرصدة الفعلية حتى تاريخ ولحظة اليوم."
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = LocalAppColors.current.text
                                    )
                                }
                            }
                        }
                    }

                    // --- SECTION 2: WORKERS SELECTION ---
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.surface),
                        border = BorderStroke(1.dp, LocalAppColors.current.border)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.People,
                                        contentDescription = null,
                                        tint = EmeraldGreen,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "تحديد العمال المشمولين (${selectedWorkers.size} من ${registeredUsers.size}):",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = LocalAppColors.current.text
                                    )
                                }

                                TextButton(
                                    onClick = {
                                        selectedWorkers = if (selectedWorkers.size == registeredUsers.size) {
                                            emptySet()
                                        } else {
                                            registeredUsers.toSet()
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = if (selectedWorkers.size == registeredUsers.size) "إلغاء التحديد" else "تحديد الكل",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = EmeraldGreen,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            // Workers List
                            Column(
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                registeredUsers.forEach { workerName ->
                                    val isSelected = selectedWorkers.contains(workerName)
                                    val isCurrentActive = workerName == activeUser

                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable {
                                                selectedWorkers = if (isSelected) {
                                                    selectedWorkers - workerName
                                                } else {
                                                    selectedWorkers + workerName
                                                }
                                            },
                                        color = if (isSelected) EmeraldGreen.copy(alpha = 0.08f) else LocalAppColors.current.bg,
                                        border = BorderStroke(
                                            width = if (isSelected) 1.2.dp else 1.dp,
                                            color = if (isSelected) EmeraldGreen.copy(alpha = 0.6f) else LocalAppColors.current.border
                                        ),
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Checkbox(
                                                checked = isSelected,
                                                onCheckedChange = { checked ->
                                                    selectedWorkers = if (checked) {
                                                        selectedWorkers + workerName
                                                    } else {
                                                        selectedWorkers - workerName
                                                    }
                                                },
                                                colors = CheckboxDefaults.colors(checkedColor = EmeraldGreen)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Icon(
                                                imageVector = Icons.Default.Person,
                                                contentDescription = null,
                                                tint = if (isSelected) EmeraldGreen else LocalAppColors.current.textMuted,
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = workerName,
                                                fontWeight = FontWeight.SemiBold,
                                                color = LocalAppColors.current.text,
                                                style = MaterialTheme.typography.bodyMedium,
                                                modifier = Modifier.weight(1f)
                                            )
                                            if (isCurrentActive) {
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = EmeraldGreen.copy(alpha = 0.15f)
                                                ) {
                                                    Text(
                                                        text = "الحساب الحالي",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = EmeraldGreen,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            if (selectedWorkers.isEmpty()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = "⚠️ يجب تحديد عامل واحد على الأقل لطباعة الكشف",
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = LocalAppColors.current.border)
                Spacer(modifier = Modifier.height(14.dp))

                // Action Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("إلغاء", color = LocalAppColors.current.text)
                    }

                    Button(
                        onClick = {
                            if (selectedWorkers.isNotEmpty()) {
                                onConfirmPrint(effectiveCutoffMs, selectedWorkers)
                            }
                        },
                        enabled = selectedWorkers.isNotEmpty(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = ForestGreen,
                            disabledContainerColor = LocalAppColors.current.border
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(2f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Print,
                            contentDescription = null,
                            tint = Color.White
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (selectedWorkers.isEmpty()) "حدد عمال للطباعة" else "📄 طباعة (${selectedWorkers.size} عمال)",
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WelcomeLoginScreen(
    registeredUsers: List<String>,
    alwaysOpenDefaultAccount: Boolean = false,
    onToggleAlwaysOpen: ((Boolean, String?) -> Unit)? = null,
    onLogin: (String, Boolean) -> Unit,
    onRegister: (String, Double, Long, String, Double, Boolean, Int, Int, Double, Boolean, String, List<Pair<String, Double>>) -> Unit,
    onDeleteUser: (String) -> Unit,
    onPrintBalancesReport: (() -> Unit)? = null,
    onOpenCloudAuth: (() -> Unit)? = null,
    onOpenLocalBackupRestore: (() -> Unit)? = null,
    cloudAccount: com.example.sync.LocalAccountEntity? = null,
    onOpenAccountSync: (() -> Unit)? = null,
    onOpenAdminDashboard: (() -> Unit)? = null,
    onBackToHub: (() -> Unit)? = null
) {
    if (onBackToHub != null) {
        BackHandler { onBackToHub() }
    }
    val context = LocalContext.current
    var rememberChoice by remember(alwaysOpenDefaultAccount) { mutableStateOf(alwaysOpenDefaultAccount) }
    var nameInput by remember { mutableStateOf("") }
    var workMode by remember { mutableStateOf("MONTHLY") }
    var salaryInput by remember { mutableStateOf("") }
    var pieceNameInput by remember { mutableStateOf("") }
    var piecePriceInput by remember { mutableStateOf("") }
    val initialPieces = remember { mutableStateListOf<Pair<String, Double>>() }
    var currencyInput by remember { mutableStateOf("ريال يمني") }
    var standardSpendingInput by remember { mutableStateOf("2000") }
    var isOpeningBalanceCredit by remember { mutableStateOf(true) }
    var openingBalanceInput by remember { mutableStateOf("0") }
    
    var dailyReminderEnabled by remember { mutableStateOf(true) }
    var dailyReminderHour by remember { mutableStateOf(5) }
    var dailyReminderMinute by remember { mutableStateOf(0) }
    
    var selectedDateInMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var showDatePicker by remember { mutableStateOf(false) }
    
    val sdf = SimpleDateFormat("yyyy/MM/dd", Locale.US)
    
    val isDarkPicker = LocalIsDarkTheme.current
    val timePickerDialog = remember(isDarkPicker) {
        themedTimePickerDialog(
            context,
            isDarkPicker,
            { _, hourOfDay, minuteOfHour ->
                dailyReminderHour = hourOfDay
                dailyReminderMinute = minuteOfHour
            },
            dailyReminderHour,
            dailyReminderMinute,
            false
        )
    }

    val colors = LocalAppColors.current
    val isDark = LocalIsDarkTheme.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (onBackToHub != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Start
                ) {
                    TextButton(
                        onClick = onBackToHub,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("employees_back_to_hub_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "العودة لأنواع الحسابات",
                            tint = EarnedBlue
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = "أنواع الحسابات",
                            color = EarnedBlue,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            } else {
                Spacer(modifier = Modifier.height(6.dp))
            }

            // Hero 3-bar emerald brand mark matching Screen 13 reference
            BrandLogoMark(
                width = 76.dp,
                height = 46.dp
            )

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(horizontal = 8.dp)
            ) {
                Text(
                    text = "تطبيق حساب العامل الذكي",
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.text,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = if (registeredUsers.isEmpty()) {
                        "سجّل دخولك لمتابعة رصيدك"
                    } else {
                        "سجّل دخولك أو اختر حساباً مسجلاً"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSub,
                    textAlign = TextAlign.Center
                )
            }

            if (cloudAccount?.isAuthenticatedUser == true) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = EmeraldGreen.copy(alpha = if (isDark) 0.12f else 0.08f),
                    border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.4f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("welcome_signed_in_card")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = EmeraldGreen, modifier = Modifier.size(20.dp))
                            Text(
                                text = "متصل بالسحابة: ${cloudAccount.email.ifBlank { cloudAccount.displayName.ifBlank { cloudAccount.contactInfo } }}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = colors.text
                            )
                        }
                        if (cloudAccount.isAdmin && cloudAccount.isAuthenticatedUser && onOpenAdminDashboard != null) {
                            Button(
                                onClick = onOpenAdminDashboard,
                                colors = ButtonDefaults.buttonColors(containerColor = EarnedBlue),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("welcome_admin_dashboard_button")
                            ) {
                                Icon(Icons.Default.AdminPanelSettings, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("فتح لوحة إدارة النظام", color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        }
                        if (onOpenAccountSync != null) {
                            OutlinedButton(
                                onClick = onOpenAccountSync,
                                border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.55f)),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("welcome_account_sync_button")
                            ) {
                                Icon(Icons.Default.CloudSync, contentDescription = null, tint = EmeraldGreen, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("حساب السحابة والمزامنة", color = EmeraldGreen, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            } else if (onOpenCloudAuth != null || onOpenLocalBackupRestore != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (onOpenCloudAuth != null) {
                        OutlinedButton(
                            onClick = onOpenCloudAuth,
                            border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.45f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = EarnedBlue.copy(alpha = if (isDark) 0.10f else 0.05f)
                            ),
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("welcome_cloud_auth_button")
                        ) {
                            Icon(Icons.Default.CloudSync, contentDescription = null, tint = EarnedBlue, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "تسجيل الدخول",
                                color = EarnedBlue,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (onOpenLocalBackupRestore != null) {
                        OutlinedButton(
                            onClick = onOpenLocalBackupRestore,
                            border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.45f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = EmeraldGreen.copy(alpha = if (isDark) 0.10f else 0.05f)
                            ),
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("welcome_local_backup_restore_button")
                        ) {
                            Icon(Icons.Default.RestorePage, contentDescription = null, tint = EmeraldGreen, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "استعادة نسخة",
                                color = EmeraldGreen,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Multi-Worker Accounts Card (If registered workers exist)
            if (registeredUsers.isNotEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = colors.surface),
                    shape = RoundedCornerShape(20.dp),
                    border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.35f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(imageVector = Icons.Default.Group, contentDescription = null, tint = EmeraldGreen)
                            Text(
                                text = "حسابات العمال المسجلة:",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = colors.text
                            )
                        }

                        HorizontalDivider(color = colors.border, thickness = 1.dp)

                        registeredUsers.forEach { user ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(colors.bg, RoundedCornerShape(12.dp))
                                    .clickable { onLogin(user, rememberChoice) }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(imageVector = Icons.Default.Person, contentDescription = null, tint = EarnedBlue)
                                    Text(
                                        text = user,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.text
                                    )
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Button(
                                        onClick = { onLogin(user, rememberChoice) },
                                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                    ) {
                                        Text("دخول", color = Color.White, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                                    }

                                    IconButton(onClick = { onDeleteUser(user) }) {
                                        Icon(imageVector = Icons.Default.Delete, contentDescription = "حذف العامل", tint = CrimsonRed)
                                    }
                                }
                            }
                        }

                        HorizontalDivider(color = colors.border, thickness = 1.dp)

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { rememberChoice = !rememberChoice },
                            colors = CardDefaults.cardColors(
                                containerColor = if (rememberChoice) EmeraldGreen.copy(alpha = 0.12f) else colors.bg
                            ),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, if (rememberChoice) EmeraldGreen else colors.border)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "تحديد كحساب دائم (الدخول به دائماً)",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.text
                                    )
                                    Text(
                                        text = if (rememberChoice)
                                            "سيتم فتح الحساب المختار تلقائياً في كل مرة تفتح فيها التطبيق."
                                            else "ستظهر هذه القائمة لاختيار الحساب في كل مرة.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (rememberChoice) EmeraldGreen else colors.textMuted
                                    )
                                }
                                Switch(
                                    checked = rememberChoice,
                                    onCheckedChange = { rememberChoice = it },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = Color.White,
                                        checkedTrackColor = EmeraldGreen
                                    )
                                )
                            }
                        }

                        if (onPrintBalancesReport != null) {
                            Button(
                                onClick = onPrintBalancesReport,
                                colors = ButtonDefaults.buttonColors(containerColor = ForestGreen),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                            ) {
                                Icon(imageVector = Icons.Default.Print, contentDescription = null, tint = Color.White)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("طباعة كشف أرصدة جميع العمال (PDF)", color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }

            // Main Setup Form Card
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = colors.surface,
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, colors.border.copy(alpha = if (isDark) 0.7f else 0.9f)),
                shadowElevation = if (isDark) 0.dp else 2.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    horizontalAlignment = Alignment.Start,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Section 1: Worker Name
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Person,
                                contentDescription = null,
                                tint = EmeraldGreen,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "اسم المستخدم",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = colors.text
                            )
                        }
                        OutlinedTextField(
                            value = nameInput,
                            onValueChange = { nameInput = it },
                            placeholder = { Text("مثلاً: حسام الحطامي", color = colors.textMuted) },
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.text),
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("onboarding_name_input"),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = EmeraldGreen,
                                unfocusedBorderColor = colors.border,
                                focusedContainerColor = colors.bg.copy(alpha = 0.45f),
                                unfocusedContainerColor = colors.bg.copy(alpha = 0.30f),
                                focusedTextColor = colors.text,
                                unfocusedTextColor = colors.text
                            )
                        )
                    }

                    HorizontalDivider(color = colors.border.copy(alpha = 0.45f), thickness = 1.dp)

                    // Section 2: Work Mode Segmented Switch
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.WorkOutline,
                                contentDescription = null,
                                tint = EarnedBlue,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "نظام حساب العامل",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = colors.text
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = colors.bg,
                            border = BorderStroke(1.dp, colors.border.copy(alpha = 0.6f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                val monthlySelected = workMode == "MONTHLY"
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (monthlySelected) EarnedBlue else Color.Transparent,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .clickable { workMode = "MONTHLY" }
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.CalendarMonth,
                                            contentDescription = null,
                                            tint = if (monthlySelected) Color.White else colors.textSub,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "راتب شهري",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (monthlySelected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (monthlySelected) Color.White else colors.textSub,
                                            maxLines = 1
                                        )
                                    }
                                }

                                val pieceSelected = workMode == "PIECE"
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (pieceSelected) EmeraldGreen else Color.Transparent,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .clickable { workMode = "PIECE" }
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Inventory2,
                                            contentDescription = null,
                                            tint = if (pieceSelected) Color.White else colors.textSub,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "بالقطعة / الإنتاج",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (pieceSelected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (pieceSelected) Color.White else colors.textSub,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }

                        if (workMode == "PIECE") {
                            // Spacious, clean Piece-Work setup container
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = EmeraldGreen.copy(alpha = if (isDark) 0.08f else 0.05f),
                                border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = if (isDark) 0.28f else 0.22f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "أصناف وأسعار القطع",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = colors.text
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = EmeraldGreen.copy(alpha = 0.16f)
                                        ) {
                                            Text(
                                                text = "اختياري",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = EmeraldGreen,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                            )
                                        }
                                    }

                                    Text(
                                        text = "يمكنك إضافة الأصناف الآن أو تعديلها لاحقاً من الإعدادات.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textMuted
                                    )

                                    OutlinedTextField(
                                        value = pieceNameInput,
                                        onValueChange = { pieceNameInput = it },
                                        label = { Text("اسم القطعة") },
                                        placeholder = { Text("مثال: ثوب، قميص، بدلة...", color = colors.textMuted) },
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.text),
                                        singleLine = true,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedBorderColor = EmeraldGreen,
                                            unfocusedBorderColor = colors.border,
                                            focusedContainerColor = colors.surface,
                                            unfocusedContainerColor = colors.surface,
                                            focusedTextColor = colors.text,
                                            unfocusedTextColor = colors.text
                                        )
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        OutlinedTextField(
                                            value = piecePriceInput,
                                            onValueChange = { piecePriceInput = it },
                                            label = { Text("السعر") },
                                            placeholder = { Text("0", color = colors.textMuted) },
                                            suffix = {
                                                Text(
                                                    text = currencyInput.split(" ").firstOrNull().orEmpty(),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.textMuted
                                                )
                                            },
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.text),
                                            singleLine = true,
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.weight(1f),
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedBorderColor = EmeraldGreen,
                                                unfocusedBorderColor = colors.border,
                                                focusedContainerColor = colors.surface,
                                                unfocusedContainerColor = colors.surface,
                                                focusedTextColor = colors.text,
                                                unfocusedTextColor = colors.text
                                            )
                                        )
                                        Button(
                                            onClick = {
                                                val pPrice = piecePriceInput.toDoubleOrNull() ?: 0.0
                                                if (pieceNameInput.isNotBlank() && pPrice > 0.0) {
                                                    initialPieces.add(pieceNameInput.trim() to pPrice)
                                                    pieceNameInput = ""
                                                    piecePriceInput = ""
                                                } else {
                                                    Toast.makeText(context, "أدخل اسم القطعة وسعراً صحيحاً", Toast.LENGTH_SHORT).show()
                                                }
                                            },
                                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                                            shape = RoundedCornerShape(12.dp),
                                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 0.dp),
                                            modifier = Modifier
                                                .padding(top = 6.dp)
                                                .heightIn(min = 52.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Add,
                                                contentDescription = "إضافة قطعة",
                                                tint = Color.White,
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = "إضافة",
                                                color = Color.White,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }

                                    if (initialPieces.isNotEmpty()) {
                                        HorizontalDivider(color = EmeraldGreen.copy(alpha = 0.2f), thickness = 1.dp)
                                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            initialPieces.forEachIndexed { idx, (pName, pPrice) ->
                                                Surface(
                                                    shape = RoundedCornerShape(12.dp),
                                                    color = colors.surface,
                                                    border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.25f)),
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Column(modifier = Modifier.weight(1f)) {
                                                            Text(
                                                                text = pName,
                                                                style = MaterialTheme.typography.bodyMedium,
                                                                fontWeight = FontWeight.Bold,
                                                                color = colors.text
                                                            )
                                                            val formattedPrice = if (pPrice % 1.0 == 0.0) {
                                                                pPrice.toInt().toString()
                                                            } else {
                                                                pPrice.toString()
                                                            }
                                                            Text(
                                                                text = "$formattedPrice $currencyInput",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                fontWeight = FontWeight.SemiBold,
                                                                color = EmeraldGreen
                                                            )
                                                        }
                                                        IconButton(
                                                            onClick = { initialPieces.removeAt(idx) }
                                                        ) {
                                                            Icon(
                                                                imageVector = Icons.Default.Delete,
                                                                contentDescription = "حذف",
                                                                tint = CrimsonRed,
                                                                modifier = Modifier.size(20.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            // Monthly Salary Input
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "الراتب الشهري الأساسي",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.textSub
                                )
                                OutlinedTextField(
                                    value = salaryInput,
                                    onValueChange = { salaryInput = it },
                                    placeholder = { Text("أدخل الراتب الشهري", color = colors.textMuted) },
                                    suffix = {
                                        Text(
                                            text = currencyInput,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textMuted
                                        )
                                    },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.text),
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = EmeraldGreen,
                                        unfocusedBorderColor = colors.border,
                                        focusedContainerColor = colors.bg.copy(alpha = 0.45f),
                                        unfocusedContainerColor = colors.bg.copy(alpha = 0.30f),
                                        focusedTextColor = colors.text,
                                        unfocusedTextColor = colors.text
                                    )
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = colors.border.copy(alpha = 0.45f), thickness = 1.dp)

                    // Section 3: Currency Selector (Clean Symmetrical 3-Column Grid)
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Payments,
                                contentDescription = null,
                                tint = EmeraldGreen,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "العملة الرئيسية",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = colors.text
                            )
                        }

                        OutlinedTextField(
                            value = currencyInput,
                            onValueChange = { currencyInput = it },
                            placeholder = { Text("مثلاً: ريال يمني", color = colors.textMuted) },
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.text),
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = EmeraldGreen,
                                unfocusedBorderColor = colors.border,
                                focusedContainerColor = colors.bg.copy(alpha = 0.45f),
                                unfocusedContainerColor = colors.bg.copy(alpha = 0.30f),
                                focusedTextColor = colors.text,
                                unfocusedTextColor = colors.text
                            )
                        )

                        // Symmetrical 4 × 3 Currency Grid (equal width & height, zero chaotic wrapping)
                        val popularCurrenciesGrid = listOf(
                            listOf("🇾🇪" to "ريال يمني", "🇸🇦" to "ريال سعودي", "💵" to "دولار أمريكي"),
                            listOf("🇦🇪" to "درهم إماراتي", "🇪🇬" to "جنيه مصري", "🇰🇼" to "دينار كويتي"),
                            listOf("🇶🇦" to "ريال قطري", "🇴🇲" to "ريال عماني", "🇧🇭" to "دينار بحريني"),
                            listOf("🇪🇺" to "يورو", "🇯🇴" to "دينار أردني", "🇮🇶" to "دينار عراقي")
                        )

                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            popularCurrenciesGrid.forEach { rowItems ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    rowItems.forEach { (flag, name) ->
                                        val isSelected = currencyInput.trim() == name ||
                                            currencyInput.trim() == "$name $flag" ||
                                            currencyInput.trim() == "$flag $name"
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = if (isSelected) {
                                                EmeraldGreen.copy(alpha = if (isDark) 0.18f else 0.12f)
                                            } else {
                                                colors.bg.copy(alpha = if (isDark) 0.65f else 0.75f)
                                            },
                                            border = BorderStroke(
                                                width = if (isSelected) 1.5.dp else 1.dp,
                                                color = if (isSelected) EmeraldGreen else colors.border.copy(alpha = 0.65f)
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .heightIn(min = 52.dp)
                                                .clickable { currencyInput = name }
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 4.dp, vertical = 7.dp),
                                                horizontalAlignment = Alignment.CenterHorizontally,
                                                verticalArrangement = Arrangement.Center
                                            ) {
                                                Text(
                                                    text = flag,
                                                    style = MaterialTheme.typography.bodyMedium
                                                )
                                                Text(
                                                    text = name,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                    color = if (isSelected) EmeraldGreen else colors.text,
                                                    textAlign = TextAlign.Center,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = colors.border.copy(alpha = 0.45f), thickness = 1.dp)

                    // Section 4: Opening Balance
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AccountBalanceWallet,
                                contentDescription = null,
                                tint = if (isOpeningBalanceCredit) EmeraldGreen else CrimsonRed,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "رصيد سابق / حساب افتتاحي",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = colors.text
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = colors.bg,
                            border = BorderStroke(1.dp, colors.border.copy(alpha = 0.6f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isOpeningBalanceCredit) EmeraldGreen else Color.Transparent,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .clickable { isOpeningBalanceCredit = true }
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = "له دائن (+)",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (isOpeningBalanceCredit) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isOpeningBalanceCredit) Color.White else colors.textSub
                                        )
                                    }
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (!isOpeningBalanceCredit) CrimsonRed else Color.Transparent,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .clickable { isOpeningBalanceCredit = false }
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = "عليه سلف (-)",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (!isOpeningBalanceCredit) FontWeight.Bold else FontWeight.Medium,
                                            color = if (!isOpeningBalanceCredit) Color.White else colors.textSub
                                        )
                                    }
                                }
                            }
                        }

                        OutlinedTextField(
                            value = openingBalanceInput,
                            onValueChange = { openingBalanceInput = it },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            placeholder = { Text("مثلاً: 50000 أو 0 إذا لا يوجد", color = colors.textMuted) },
                            suffix = {
                                Text(
                                    text = currencyInput,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textMuted
                                )
                            },
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = colors.text),
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth(),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = if (isOpeningBalanceCredit) EmeraldGreen else CrimsonRed,
                                unfocusedBorderColor = colors.border,
                                focusedContainerColor = colors.bg.copy(alpha = 0.45f),
                                unfocusedContainerColor = colors.bg.copy(alpha = 0.30f),
                                focusedTextColor = colors.text,
                                unfocusedTextColor = colors.text
                            )
                        )
                    }

                    HorizontalDivider(color = colors.border.copy(alpha = 0.45f), thickness = 1.dp)

                    // Section 5: Work Start Date
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "تاريخ بدء العمل",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.text
                        )
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = colors.bg.copy(alpha = if (isDark) 0.65f else 0.75f),
                            border = BorderStroke(1.dp, colors.border.copy(alpha = 0.7f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .clickable { showDatePicker = true }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.CalendarToday,
                                        contentDescription = null,
                                        tint = EmeraldGreen,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Text(
                                        text = sdf.format(Date(selectedDateInMillis)),
                                        color = colors.text,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Text(
                                    text = "تغيير",
                                    color = EmeraldGreen,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = colors.border.copy(alpha = 0.45f), thickness = 1.dp)

                    // Section 6: Daily Reminder (Proper RTL: label at Start/Right, Switch at End/Left)
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.NotificationsActive,
                                    contentDescription = null,
                                    tint = if (dailyReminderEnabled) EmeraldGreen else colors.textMuted,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = "تفعيل التنبيه الصوتي اليومي",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.text
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(
                                checked = dailyReminderEnabled,
                                onCheckedChange = { dailyReminderEnabled = it },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = EmeraldGreen
                                )
                            )
                        }

                        if (dailyReminderEnabled) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = colors.bg.copy(alpha = if (isDark) 0.65f else 0.75f),
                                border = BorderStroke(1.dp, colors.border.copy(alpha = 0.7f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 50.dp)
                                    .clickable { timePickerDialog.show() }
                            ) {
                                val timeText = String.format(
                                    Locale.US,
                                    "%02d:%02d %s",
                                    if (dailyReminderHour % 12 == 0) 12 else dailyReminderHour % 12,
                                    dailyReminderMinute,
                                    if (dailyReminderHour < 12) "ص" else "م"
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.AccessTime,
                                            contentDescription = null,
                                            tint = EmeraldGreen,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = "وقت التنبيه: $timeText",
                                            color = colors.text,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Text(
                                        text = "تعديل",
                                        color = EmeraldGreen,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Save & Start Primary CTA
            Button(
                onClick = {
                    if (nameInput.trim().isBlank()) {
                        Toast.makeText(context, "الرجاء إدخال اسم المستخدم للبدء", Toast.LENGTH_LONG).show()
                    } else if (workMode != "PIECE" && (salaryInput.trim().isBlank() || salaryInput.toDoubleOrNull() == null)) {
                        Toast.makeText(context, "الرجاء إدخال الراتب الشهري الأساسي", Toast.LENGTH_LONG).show()
                    } else {
                        val salary = if (workMode == "PIECE") 0.0 else (salaryInput.toDoubleOrNull() ?: 0.0)
                        val standardSpending = standardSpendingInput.toDoubleOrNull() ?: 2000.0
                        val currency = if (currencyInput.isBlank()) "ريال يمني" else currencyInput.trim()
                        val rawOpBal = openingBalanceInput.toDoubleOrNull() ?: 0.0
                        val openingBalance = if (isOpeningBalanceCredit) Math.abs(rawOpBal) else -Math.abs(rawOpBal)

                        onRegister(
                            nameInput.trim(),
                            salary,
                            selectedDateInMillis,
                            currency,
                            standardSpending,
                            dailyReminderEnabled,
                            dailyReminderHour,
                            dailyReminderMinute,
                            openingBalance,
                            rememberChoice,
                            workMode,
                            initialPieces.toList()
                        )
                    }
                },
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                shape = RoundedCornerShape(16.dp),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 2.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 54.dp)
                    .testTag("onboarding_save_button")
            ) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "حفظ والبدء في التطبيق",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
        }
    }
    
    if (showDatePicker) {
        DatePickerDialogHelper(
            initialTime = selectedDateInMillis,
            onDismiss = { showDatePicker = false },
            onDateSelected = { date ->
                selectedDateInMillis = date
                showDatePicker = false
            }
        )
    }
}

private fun shareReport(context: Context, reportText: String, employeeName: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, "تقرير حساب $employeeName")
        putExtra(Intent.EXTRA_TEXT, reportText)
    }
    context.startActivity(Intent.createChooser(intent, "تصدير التقرير عبر:"))
}

private fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun launchUniversalFilePicker(context: Context, launcher: androidx.activity.result.ActivityResultLauncher<Intent>, onFail: (String) -> Unit) {
    val openDocIntent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "*/*"
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val getContentIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
        addCategory(Intent.CATEGORY_OPENABLE)
        type = "*/*"
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val intentsToTry = listOf(
        openDocIntent,
        getContentIntent,
        Intent.createChooser(getContentIntent, "اختر ملف النسخة الاحتياطية")
    )

    for (intent in intentsToTry) {
        try {
            launcher.launch(intent)
            return
        } catch (e: Throwable) {
            Log.w("BackupPicker", "Intent launch failed: ${intent.action}", e)
        }
    }

    onFail(AppErrorFormatter.withCode("⚠️ تعذر فتح منتقي الملفات في النظام على هذا الجهاز.", "BACKUP-PICKER-ERR"))
}

@Composable
fun MainMenuDialog(
    appLanguage: String = "ar",
    isAdmin: Boolean = false,
    adminPendingPaymentsCount: Int = 0,
    workMode: String = "MONTHLY",
    onDismiss: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenUserSettings: () -> Unit,
    onOpenBackup: () -> Unit,
    onCheckUpdate: () -> Unit,
    onOpenGuide: () -> Unit,
    onOpenDeveloperInfo: () -> Unit,
    onSwitchWorker: () -> Unit = {},
    onPrintBalancesReport: () -> Unit = {},
    onSettleAccount: () -> Unit = {},
    onManageLeaves: () -> Unit = {},
    onOpenPieceTypes: () -> Unit = {},
    onOpenAccountSync: () -> Unit = {},
    onOpenSubscription: () -> Unit = {},
    onOpenAdminDashboard: () -> Unit = {}
) {
    val appLang = AppLanguage.fromCode(appLanguage)
    val strings = LanguageStrings(appLang)

    var isVisible by remember { mutableStateOf(false) }
    val coroutineScope = rememberCoroutineScope()

    fun dismissWithAnimation() {
        isVisible = false
        coroutineScope.launch {
            delay(280)
            onDismiss()
        }
    }

    LaunchedEffect(Unit) {
        isVisible = true
    }

    Dialog(
        onDismissRequest = { dismissWithAnimation() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = true,
            dismissOnClickOutside = true
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = if (isVisible) 0.55f else 0.0f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { dismissWithAnimation() },
            contentAlignment = Alignment.BottomCenter
        ) {
            AnimatedVisibility(
                visible = isVisible,
                enter = slideInVertically(
                    animationSpec = tween(durationMillis = 350, easing = FastOutSlowInEasing),
                    initialOffsetY = { it }
                ) + fadeIn(animationSpec = tween(350)),
                exit = slideOutVertically(
                    animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
                    targetOffsetY = { it }
                ) + fadeOut(animationSpec = tween(280)),
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = false) {},
                    color = LocalAppColors.current.surface,
                    shape = RoundedCornerShape(topStart = AppDesignTokens.RadiusDialog, topEnd = AppDesignTokens.RadiusDialog),
                    tonalElevation = 8.dp,
                    shadowElevation = 24.dp
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Drag Handle Pill
                        Box(
                            modifier = Modifier
                                .width(40.dp)
                                .height(4.dp)
                                .background(LocalAppColors.current.border.copy(alpha = 0.85f), CircleShape)
                        )

                        // Sheet Header
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                com.example.ui.theme.AppOfficialLogo(
                                    size = 42.dp,
                                    cornerRadius = 10.dp,
                                    useSubtleContainer = false,
                                    contentDescription = "شعار حساب العامل الذكي"
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(
                                        text = "حساب العامل الذكي",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = LocalAppColors.current.text
                                    )
                                    Text(
                                        text = "إدارة الإعدادات والخدمات والحساب",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = LocalAppColors.current.textMuted
                                    )
                                }
                            }

                            IconButton(
                                onClick = { dismissWithAnimation() }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "إغلاق",
                                    tint = LocalAppColors.current.textSub,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }

                        HorizontalDivider(color = LocalAppColors.current.border.copy(alpha = 0.5f), thickness = 1.dp)

                        // Section 0: Cloud Account, Sync & Subscription
                        MenuSectionGroup(title = "الحساب والاشتراك") {
                            MenuOptionCard(
                                title = "الحساب السحابي والمزامنة",
                                subtitle = "النسخ التلقائي، التوثيق، واستعادة البيانات",
                                icon = Icons.Default.CloudSync,
                                color = EarnedBlue,
                                onClick = { dismissWithAnimation(); onOpenAccountSync() }
                            )
                            HorizontalDivider(color = LocalAppColors.current.border.copy(alpha = 0.35f), thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 14.dp))
                            MenuOptionCard(
                                title = "الباقات والاشتراك",
                                subtitle = "حالة التجربة المجانية والترقية الشهرية أو السنوية",
                                icon = Icons.Default.WorkspacePremium,
                                color = AmberOrange,
                                onClick = { dismissWithAnimation(); onOpenSubscription() }
                            )
                            if (isAdmin) {
                                HorizontalDivider(color = LocalAppColors.current.border.copy(alpha = 0.35f), thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 14.dp))
                                MenuOptionCard(
                                    title = if (adminPendingPaymentsCount > 0) "إدارة النظام ($adminPendingPaymentsCount طلب جديد)" else "إدارة النظام",
                                    subtitle = if (adminPendingPaymentsCount > 0) {
                                        "طلبات اشتراك بانتظار المراجعة • المستخدمون والباقات"
                                    } else {
                                        "المستخدمون، الباقات، مراجعة الحوالات، وسجل الإجراءات"
                                    },
                                    icon = Icons.Default.AdminPanelSettings,
                                    color = if (adminPendingPaymentsCount > 0) CrimsonRed else EmeraldGreen,
                                    modifier = Modifier.testTag("open_admin_dashboard_button"),
                                    onClick = { dismissWithAnimation(); onOpenAdminDashboard() }
                                )
                            }
                        }

                        // Section 1: Settings & Operations
                        MenuSectionGroup(title = "الإدارة والإعدادات") {
                            MenuOptionCard(
                                title = "إعدادات التطبيق",
                                subtitle = "المظهر، التنبيهات، الصوت، والحماية",
                                icon = Icons.Default.Settings,
                                color = EmeraldGreen,
                                onClick = { dismissWithAnimation(); onOpenAppSettings() }
                            )
                            HorizontalDivider(color = LocalAppColors.current.border.copy(alpha = 0.35f), thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 14.dp))
                            MenuOptionCard(
                                title = "إعدادات الموظف",
                                subtitle = "البيانات، الراتب الشهري، وساعات العمل",
                                icon = Icons.Default.Person,
                                color = EarnedBlue,
                                onClick = { dismissWithAnimation(); onOpenUserSettings() }
                            )
                            HorizontalDivider(color = LocalAppColors.current.border.copy(alpha = 0.35f), thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 14.dp))
                            MenuOptionCard(
                                title = "حسابات العمال",
                                subtitle = "التبديل بين العمال أو إضافة عامل جديد",
                                icon = Icons.Default.Group,
                                color = AccentTeal,
                                onClick = { dismissWithAnimation(); onSwitchWorker() }
                            )
                            HorizontalDivider(color = LocalAppColors.current.border.copy(alpha = 0.35f), thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 14.dp))
                            MenuOptionCard(
                                title = "إدارة الإجازات",
                                subtitle = "تسجيل إجازة مفتوحة أو محددة وإيقاف المستحقات",
                                icon = Icons.Default.BeachAccess,
                                color = AmberOrange,
                                onClick = { dismissWithAnimation(); onManageLeaves() }
                            )
                            if (workMode.equals("PIECE", ignoreCase = true)) {
                                HorizontalDivider(color = LocalAppColors.current.border.copy(alpha = 0.35f), thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 14.dp))
                                MenuOptionCard(
                                    title = "أصناف وأسعار القطع",
                                    subtitle = "إدارة أسعار القطع لنظام الشغل بالقطعة",
                                    icon = Icons.Default.ContentCut,
                                    color = EmeraldGreen,
                                    onClick = { dismissWithAnimation(); onOpenPieceTypes() }
                                )
                            }
                            HorizontalDivider(color = LocalAppColors.current.border.copy(alpha = 0.35f), thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 14.dp))
                            MenuOptionCard(
                                title = "تصفية وإقفال الفترة",
                                subtitle = "تدوير الصافي المتبقي كرصيد افتتاحي للفترة القادمة",
                                icon = Icons.Default.Lock,
                                color = CrimsonRed,
                                onClick = { dismissWithAnimation(); onSettleAccount() }
                            )
                        }

                        // Section 2: Reports & Backups
                        MenuSectionGroup(title = "التقارير والبيانات") {
                            MenuOptionCard(
                                title = "كشف أرصدة جميع العمال (PDF)",
                                subtitle = "تصدير تقرير شامل لجميع العمال وأرصدتهم الحالية",
                                icon = Icons.Default.Print,
                                color = EmeraldGreen,
                                onClick = { dismissWithAnimation(); onPrintBalancesReport() }
                            )
                            HorizontalDivider(color = LocalAppColors.current.border.copy(alpha = 0.35f), thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 14.dp))
                            MenuOptionCard(
                                title = "النسخ الاحتياطي المحلي",
                                subtitle = "حفظ واسترجاع ملف قاعدة البيانات بأمان",
                                icon = Icons.Default.FolderCopy,
                                color = AccentPurple,
                                onClick = { dismissWithAnimation(); onOpenBackup() }
                            )
                            HorizontalDivider(color = LocalAppColors.current.border.copy(alpha = 0.35f), thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 14.dp))
                            MenuOptionCard(
                                title = "تحديثات التطبيق",
                                subtitle = "التحقق من أحدث الإصدارات والمميزات",
                                icon = Icons.Default.Refresh,
                                color = AccentCyan,
                                onClick = { dismissWithAnimation(); onCheckUpdate() }
                            )
                        }

                        // Section 3: Help & About
                        MenuSectionGroup(title = "المساعدة والدعم") {
                            MenuOptionCard(
                                title = "دليل الاستخدام",
                                subtitle = "شرح طريقة عمل الحسابات والتقارير المالية",
                                icon = Icons.Default.Book,
                                color = WarmOrange,
                                onClick = { dismissWithAnimation(); onOpenGuide() }
                            )
                            HorizontalDivider(color = LocalAppColors.current.border.copy(alpha = 0.35f), thickness = 0.5.dp, modifier = Modifier.padding(horizontal = 14.dp))
                            MenuOptionCard(
                                title = "معلومات المطور",
                                subtitle = "التواصل مع مطور التطبيق للدعم والمقترحات",
                                icon = Icons.Default.Info,
                                color = AmberOrange,
                                onClick = { dismissWithAnimation(); onOpenDeveloperInfo() }
                            )
                        }

                        OutlinedButton(
                            onClick = { dismissWithAnimation() },
                            border = BorderStroke(1.dp, LocalAppColors.current.border),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                        ) {
                            Text(
                                text = "إغلاق",
                                color = LocalAppColors.current.textSub,
                                fontWeight = FontWeight.SemiBold,
                                style = MaterialTheme.typography.labelLarge
                            )
                        }

                        Spacer(modifier = Modifier.height(4.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun MenuSectionGroup(
    title: String,
    content: @Composable () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            color = LocalAppColors.current.textMuted,
            modifier = Modifier.padding(horizontal = 6.dp)
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = LocalAppColors.current.bg.copy(alpha = 0.72f),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, LocalAppColors.current.border.copy(alpha = 0.65f))
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                content()
            }
        }
    }
}

@Composable
fun MenuOptionCard(
    title: String,
    subtitle: String? = null,
    icon: ImageVector,
    color: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .background(color.copy(alpha = 0.14f), shape = RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = color,
                modifier = Modifier.size(20.dp)
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = LocalAppColors.current.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = LocalAppColors.current.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Icon(
            imageVector = Icons.Default.ChevronLeft,
            contentDescription = null,
            tint = LocalAppColors.current.textMuted.copy(alpha = 0.7f),
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
fun AppGuideDialog(
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthRegular)
                .imePadding()
                .padding(vertical = 12.dp),
            colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.surface),
            shape = AppDesignTokens.ShapeDialog,
            border = BorderStroke(1.dp, LocalAppColors.current.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Book,
                        contentDescription = null,
                        tint = WarmOrange,
                        modifier = Modifier.size(28.dp)
                    )
                    Text(
                        text = "لمحة ودليل استخدام التطبيق",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = LocalAppColors.current.text
                    )
                }

                HorizontalDivider(color = LocalAppColors.current.border, thickness = 1.dp)

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = EmeraldGreen.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.4f))
                ) {
                    Text(
                        text = "الإصدار الحالي: v${BuildConfig.VERSION_NAME} (رقم البناء ${BuildConfig.VERSION_CODE})",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = EmeraldGreen,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                    )
                }

                // Overview card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.bg),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, LocalAppColors.current.border)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        horizontalAlignment = Alignment.Start
                    ) {
                        Text(
                            text = "💡 لمحة عن التطبيق:",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = EmeraldGreen
                        )
                        Text(
                            text = "تطبيق (حساب العامل الذكي) هو نظامك المتكامل لإدارة الرواتب والسحبيات (السلف) والصرفيات والغيابات والإجازات والعمل بالقطعة بدقة، مع عمل كامل بدون إنترنت ومزامنة سحابية آمنة.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = LocalAppColors.current.text
                        )
                    }
                }

                // Guide steps card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.bg),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, LocalAppColors.current.border)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        horizontalAlignment = Alignment.Start
                    ) {
                        Text(
                            text = "🛠️ المميزات ودليل الاستخدام:",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = EarnedBlue
                        )

                        val steps = listOf(
                            "1️⃣ ضبط الحساب والموظفين" to "من (إعدادات الموظف) اختر نظام العمل (راتب شهري أو بالقطعة)، العملة، وتاريخ بدء العمل. كما تدعم باقات المؤسسات إدارة عدة موظفين برقم وظيفي مستقل والتبديل بينهم بسهولة.",
                            "2️⃣ نظام الشغل بالقطعة" to "أضف أنواع القطع وأسعارها، وعند الإنتاج أدخل العدد ليُحتسب الأجر المستحق فورًا دون غيابات.",
                            "3️⃣ التسجيل اليدوي والصوتي" to "استخدم زر (+) لإضافة صرفية أو سحبية أو غياب أو إيداع أو إنتاج، أو استخدم الميكروفون للتسجيل الصوتي السريع.",
                            "4️⃣ الإجازات وتصفية الحساب" to "سجّل الإجازات المفتوحة أو المحددة مع إيقاف احتساب الأجر تلقائيًا خلال فترة الإجازة، ونفّذ تصفية الحساب وتدوير الرصيد الافتتاحي عند الحاجة.",
                            "5️⃣ التقارير وكشوفات PDF" to "اطبع أو عاين كشف حساب تفصيلي أو ملخص بصيغة PDF (فردي أو لجميع العمال) أو شاركه نصيًا عبر واتساب.",
                            "6️⃣ الحساب السحابي والمزامنة" to "أنشئ حسابًا أو سجّل الدخول داخل التطبيق بالبريد أو رقم الهاتف أو Google لحفظ بياناتك ومزامنتها تلقائيًا واستعادتها عبر النسخ الاحتياطي، مع قفل PIN أو البصمة.",
                            "7️⃣ الباقات والدعوات والمكافآت" to "استعرض باقات الأفراد والمؤسسات بالضغط على أي باقة لعرض مميزاتها. كما يمكنك مشاركة رمز الدعوة الخاص بك، وتتم مراجعة الدعوات ومنح المكافآت يدويًا من إدارة النظام."
                        )

                        steps.forEach { (title, desc) ->
                            Column(
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                                horizontalAlignment = Alignment.Start
                            ) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = LocalAppColors.current.text
                                )
                                Text(
                                    text = desc,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LocalAppColors.current.textSub
                                )
                            }
                        }
                    }
                }

                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = LocalAppColors.current.border),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("إغلاق", color = LocalAppColors.current.text, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun AppUpdateDialog(
    updateInfoState: UpdateInfo,
    onCheckUpdate: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val isMandatoryUpdate = updateInfoState.hasUpdate && updateInfoState.isMandatory
    Dialog(
        onDismissRequest = {
            if (!isMandatoryUpdate) {
                onDismiss()
            }
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !isMandatoryUpdate,
            dismissOnClickOutside = !isMandatoryUpdate
        )
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthCompact)
                .imePadding()
                .padding(vertical = 12.dp),
            colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.surface),
            shape = AppDesignTokens.ShapeDialog,
            border = BorderStroke(1.dp, LocalAppColors.current.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        tint = AccentCyan,
                        modifier = Modifier.size(28.dp)
                    )
                    Text(
                        text = "تحديثات التطبيق",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = LocalAppColors.current.text
                    )
                }

                HorizontalDivider(color = LocalAppColors.current.border, thickness = 1.dp)

                if (updateInfoState.hasUpdate) {
                    Text(
                        text = if (isMandatoryUpdate) "🚨 تحديث إجباري ضروري!" else "📢 يتوفر تحديث جديد للتطبيق!",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (isMandatoryUpdate) CrimsonRed else EmeraldGreen
                    )
                    Text(
                        text = "الإصدار المتاح: ${updateInfoState.versionName}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalAppColors.current.text,
                        fontWeight = FontWeight.Bold
                    )
                    if (updateInfoState.changelog.isNotBlank()) {
                        Text(
                            text = updateInfoState.changelog,
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalAppColors.current.textSub,
                            textAlign = TextAlign.Center
                        )
                    }
                    Button(
                        onClick = {
                            try {
                                val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(updateInfoState.updateUrl))
                                context.startActivity(intent)
                            } catch (e: Exception) {
                                Toast.makeText(
                                    context,
                                    AppErrorFormatter.withCode("تعذر فتح رابط التحميل", AppErrorFormatter.exceptionCode("UPDATE-URL", e)),
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                            if (!isMandatoryUpdate) {
                                onDismiss()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = if (isMandatoryUpdate) CrimsonRed else EmeraldGreen),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text("تحميل التحديث الجديد", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(LocalAppColors.current.bg, RoundedCornerShape(16.dp))
                            .padding(16.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "✅ أنت تستخدم أحدث إصدار من التطبيق",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Bold,
                                color = EmeraldGreen,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = "لا توجد تحديثات جديدة متاحة حالياً.\nإصدارك الحالي: v${BuildConfig.VERSION_NAME} (رقم البناء ${BuildConfig.VERSION_CODE})",
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalAppColors.current.textSub,
                                textAlign = TextAlign.Center
                            )
                        }
                    }

                    Button(
                        onClick = onCheckUpdate,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = EarnedBlue),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(imageVector = Icons.Default.Refresh, contentDescription = null, tint = Color.White)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("البحث عن تحديثات الآن", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }

                if (!isMandatoryUpdate) {
                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.buttonColors(containerColor = LocalAppColors.current.border),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("إغلاق", color = LocalAppColors.current.text, fontWeight = FontWeight.Bold)
                    }
                } else {
                    Text(
                        text = "⚠️ هذا التحديث إجباري ولا يمكن استخدام التطبيق حتى يتم التحديث.",
                        style = MaterialTheme.typography.bodySmall,
                        color = CrimsonRed,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun DeveloperInfoDialog(
    appLanguage: String = "ar",
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthCompact)
                .imePadding()
                .padding(vertical = 12.dp),
            colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.surface),
            shape = AppDesignTokens.ShapeDialog,
            border = BorderStroke(1.dp, LocalAppColors.current.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    com.example.ui.theme.AppOfficialLogo(
                        size = 44.dp,
                        cornerRadius = 12.dp,
                        useSubtleContainer = true,
                        contentDescription = "شعار حساب العامل الذكي"
                    )
                    Text(
                        text = "معلومات المطور",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = LocalAppColors.current.text
                    )
                }

                HorizontalDivider(color = LocalAppColors.current.border, thickness = 1.dp)

                // Developer Details Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.bg),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, LocalAppColors.current.border)
                ) {
                    Column(
                        modifier = Modifier
                            .padding(16.dp)
                            .fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        horizontalAlignment = Alignment.Start
                    ) {
                        Text(
                            text = "📱 تطبيق حساب العامل الذكي v${BuildConfig.VERSION_NAME}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = EmeraldGreen
                        )
                        Text(
                            text = "رقم الإصدار: ${BuildConfig.VERSION_NAME} • رقم البناء: ${BuildConfig.VERSION_CODE}",
                            style = MaterialTheme.typography.labelSmall,
                            color = LocalAppColors.current.textMuted
                        )

                        HorizontalDivider(color = LocalAppColors.current.border, thickness = 0.5.dp)

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(imageVector = Icons.Default.Person, contentDescription = null, tint = EarnedBlue)
                            Text(
                                text = "المطوّر: حسام الدين الحطامي",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Bold,
                                color = LocalAppColors.current.text
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(imageVector = Icons.Default.Email, contentDescription = null, tint = EmeraldGreen)
                            Text(
                                text = "husamalhattami100@gmail.com",
                                style = MaterialTheme.typography.bodyMedium,
                                color = LocalAppColors.current.text
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(imageVector = Icons.Default.Phone, contentDescription = null, tint = AmberOrange)
                            Text(
                                text = "+967778383570",
                                style = MaterialTheme.typography.bodyMedium,
                                color = LocalAppColors.current.text,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // Centered Callout Message
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = EmeraldGreen.copy(alpha = 0.1f)),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.3f))
                ) {
                    Column(
                        modifier = Modifier
                            .padding(16.dp)
                            .fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "نستقبل ملاحظاتك وأعطالك",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = EmeraldGreen,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "فريق تطبيق حساب العامل الذكي — شاركونا ملاحظاتكم لتحسين التطبيق باستمرار.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = LocalAppColors.current.text,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = LocalAppColors.current.border),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("إغلاق", color = LocalAppColors.current.text, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

private fun startOfDayMillis(timeMs: Long): Long {
    return Calendar.getInstance().apply {
        timeInMillis = timeMs
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}

private fun formatHistoryMoney(amount: Double, currency: String): String {
    val rounded = com.example.sync.MoneyUtils.roundMoney2(amount)
    val numText = if (rounded % 1.0 == 0.0) rounded.toLong().toString() else rounded.toString()
    return "$numText $currency"
}

private fun startOfCurrentMonthMs(): Long {
    return Calendar.getInstance().apply {
        set(Calendar.DAY_OF_MONTH, 1)
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}

private fun startOfNextMonthMs(): Long {
    return Calendar.getInstance().apply {
        set(Calendar.DAY_OF_MONTH, 1)
        add(Calendar.MONTH, 1)
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}

private fun startOfTodayMs(): Long {
    return Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}

@Composable
fun SalaryHistoryDialog(
    salaryHistories: List<SalaryHistory>,
    currency: String,
    canWriteOperations: Boolean = true,
    onRequireSubscription: () -> Unit = {},
    onAddHistory: (monthlySalary: Double, effectiveStartDate: Long, note: String) -> Unit,
    onDeleteHistory: (id: Int) -> Unit,
    onDismiss: () -> Unit
) {
    var monthlySalaryInput by remember { mutableStateOf("") }
    var noteInput by remember { mutableStateOf("") }
    var showDatePicker by remember { mutableStateOf(false) }
    var selectedDateMs by remember { mutableStateOf(startOfTodayMs()) }

    val sdf = remember { SimpleDateFormat("yyyy/MM/dd", Locale.US) }
    val todayStartMs = remember { startOfTodayMs() }

    val activeHistories = remember(salaryHistories) {
        salaryHistories.filter { !it.isDeleted }
    }
    val chronological = remember(activeHistories) {
        activeHistories.sortedWith(
            compareBy<SalaryHistory>({ it.effectiveStartDate }, { it.updatedAt }, { it.id })
        )
    }
    val previousAmountById = remember(chronological) {
        buildMap<Int, Double?> {
            var prev: Double? = null
            chronological.forEach { entry ->
                put(entry.id, prev)
                prev = entry.monthlySalary
            }
        }
    }
    val currentActiveId = remember(chronological, todayStartMs) {
        chronological.lastOrNull { it.effectiveStartDate <= todayStartMs }?.id
    }
    val displayList = remember(chronological) { chronological.asReversed() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthRegular)
                .imePadding()
                .padding(vertical = 12.dp),
            colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.surface),
            shape = AppDesignTokens.ShapeDialog,
            border = BorderStroke(1.dp, LocalAppColors.current.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "📅 سجل التحديثات - الراتب الشهري الأساسي",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = LocalAppColors.current.text,
                    textAlign = TextAlign.Center
                )

                Text(
                    text = "كل مبلغ يُطبّق على فترته فقط. لن تتغير حسابات الأشهر السابقة عند تعديل الراتب.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalAppColors.current.textSub,
                    textAlign = TextAlign.Center
                )

                HorizontalDivider(color = LocalAppColors.current.border, thickness = 1.dp)

                if (!canWriteOperations) {
                    Surface(
                        color = CrimsonRed.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "🔒 وضع القراءة فقط: يمكنك استعراض سجل التحديثات، أما الإضافة والحذف فيتطلبان تفعيل الاشتراك.",
                            style = MaterialTheme.typography.bodySmall,
                            color = CrimsonRed,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                // Input section for new rate
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(LocalAppColors.current.bg, RoundedCornerShape(16.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    Text(
                        text = "إضافة تحديث راتب جديد:",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = EmeraldGreen
                    )

                    OutlinedTextField(
                        value = monthlySalaryInput,
                        onValueChange = { monthlySalaryInput = it },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        placeholder = { Text("المبلغ الجديد (مثلاً 120000 أو 150000)", color = Color.Gray) },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("salary_history_amount_input"),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = EmeraldGreen,
                            unfocusedBorderColor = LocalAppColors.current.border,
                            focusedTextColor = LocalAppColors.current.text,
                            unfocusedTextColor = LocalAppColors.current.text
                        )
                    )

                    // Quick effective start chips
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val todayOpt = startOfTodayMs()
                        val monthStartOpt = startOfCurrentMonthMs()
                        val nextMonthOpt = startOfNextMonthMs()
                        listOf(
                            Triple("اليوم", todayOpt, "salary_history_today_chip"),
                            Triple("بداية الشهر", monthStartOpt, "salary_history_month_start_chip"),
                            Triple("الشهر القادم", nextMonthOpt, "salary_history_next_month_chip")
                        ).forEach { (label, dateMs, tag) ->
                            val isSel = startOfDayMillis(selectedDateMs) == startOfDayMillis(dateMs)
                            Surface(
                                onClick = { selectedDateMs = dateMs },
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSel) EmeraldGreen else LocalAppColors.current.surface,
                                border = BorderStroke(
                                    1.dp,
                                    if (isSel) EmeraldGreen else LocalAppColors.current.border
                                ),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag(tag)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isSel) Color.White else LocalAppColors.current.text
                                    )
                                }
                            }
                        }
                    }

                    // Manual date selector button
                    OutlinedButton(
                        onClick = { showDatePicker = true },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, LocalAppColors.current.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("salary_history_date_button")
                    ) {
                        Text(
                            text = "📅 تاريخ سريان التغيير: ${sdf.format(Date(selectedDateMs))}",
                            color = LocalAppColors.current.text
                        )
                    }

                    OutlinedTextField(
                        value = noteInput,
                        onValueChange = { noteInput = it },
                        placeholder = { Text("ملاحظة (اختياري، مثلاً: زيادة بداية السنة)", color = Color.Gray) },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("salary_history_note_input"),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = EmeraldGreen,
                            unfocusedBorderColor = LocalAppColors.current.border,
                            focusedTextColor = LocalAppColors.current.text,
                            unfocusedTextColor = LocalAppColors.current.text
                        )
                    )

                    Button(
                        onClick = {
                            if (!canWriteOperations) {
                                onRequireSubscription()
                                return@Button
                            }
                            val sal = monthlySalaryInput.toDoubleOrNull()
                            if (sal != null && sal > 0) {
                                onAddHistory(sal, selectedDateMs, noteInput)
                                monthlySalaryInput = ""
                                noteInput = ""
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("salary_history_save_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (canWriteOperations) EmeraldGreen else CrimsonRed
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = if (canWriteOperations) "➕ حفظ تحديث الراتب" else "اشترك للإضافة 🔒",
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                }

                HorizontalDivider(color = LocalAppColors.current.border, thickness = 1.dp)

                // List of existing histories
                Text(
                    text = "سجل التحديثات (${displayList.size}):",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = LocalAppColors.current.text,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Right
                )

                if (displayList.isEmpty()) {
                    Text(
                        text = "لا توجد تحديثات مسجلة للراتب بعد.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalAppColors.current.textSub
                    )
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        displayList.forEach { hist ->
                            val previousAmount = previousAmountById[hist.id]
                            val statusLabel = when {
                                hist.id == currentActiveId -> "الحالي"
                                hist.effectiveStartDate > todayStartMs -> "مجدول"
                                else -> "سابق"
                            }
                            val statusColor = when (statusLabel) {
                                "الحالي" -> EmeraldGreen
                                "مجدول" -> EarnedBlue
                                else -> LocalAppColors.current.textMuted
                            }
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.bg),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (statusLabel == "الحالي") EmeraldGreen.copy(alpha = 0.6f) else LocalAppColors.current.border
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (activeHistories.size > 1) {
                                        IconButton(
                                            onClick = {
                                                if (!canWriteOperations) onRequireSubscription() else onDeleteHistory(hist.id)
                                            }
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.DeleteOutline,
                                                contentDescription = "حذف تحديث الراتب",
                                                tint = CrimsonRed
                                            )
                                        }
                                    }
                                    Column(
                                        horizontalAlignment = Alignment.End,
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = statusColor.copy(alpha = 0.16f)
                                            ) {
                                                Text(
                                                    text = statusLabel,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = statusColor,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                                )
                                            }
                                            Text(
                                                text = if (previousAmount != null) {
                                                    "${formatHistoryMoney(previousAmount, currency)} ← ${formatHistoryMoney(hist.monthlySalary, currency)}"
                                                } else {
                                                    "المبلغ الابتدائي: ${formatHistoryMoney(hist.monthlySalary, currency)}"
                                                },
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = LocalAppColors.current.text
                                            )
                                        }
                                        Text(
                                            text = "اليومي: ${formatHistoryMoney(hist.dailyRate, currency)} • يسري من: ${sdf.format(Date(hist.effectiveStartDate))}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = LocalAppColors.current.textSub
                                        )
                                        if (hist.note.isNotBlank()) {
                                            Text(
                                                text = hist.note,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = LocalAppColors.current.textMuted
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = LocalAppColors.current.border),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text("إغلاق", color = LocalAppColors.current.text, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (showDatePicker) {
        val cal = Calendar.getInstance().apply { timeInMillis = selectedDateMs }
        val context = LocalContext.current
        themedDatePickerDialog(
            context,
            LocalIsDarkTheme.current,
            { _, year, month, dayOfMonth ->
                val newCal = Calendar.getInstance().apply {
                    set(year, month, dayOfMonth, 0, 0, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                selectedDateMs = newCal.timeInMillis
                showDatePicker = false
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).apply {
            setOnCancelListener { showDatePicker = false }
            setOnDismissListener { showDatePicker = false }
            show()
        }
    }
}

@Composable
fun SpendingHistoryDialog(
    spendingHistories: List<SpendingHistory>,
    currency: String,
    canWriteOperations: Boolean = true,
    onRequireSubscription: () -> Unit = {},
    onAddHistory: (dailyAmount: Double, effectiveStartDate: Long, note: String, editingId: Int?) -> Unit,
    onDeleteHistory: (id: Int) -> Unit,
    onDismiss: () -> Unit
) {
    var amountInput by remember { mutableStateOf("") }
    var noteInput by remember { mutableStateOf("") }
    var showDatePicker by remember { mutableStateOf(false) }
    var selectedDateMs by remember { mutableStateOf(startOfTodayMs()) }
    var editingHistoryId by remember { mutableStateOf<Int?>(null) }

    val sdf = remember { SimpleDateFormat("yyyy/MM/dd", Locale.US) }
    val todayStartMs = remember { startOfTodayMs() }

    val activeHistories = remember(spendingHistories) {
        spendingHistories.filter { !it.isDeleted }
    }
    val chronological = remember(activeHistories) {
        activeHistories.sortedWith(
            compareBy<SpendingHistory>({ it.effectiveStartDate }, { it.updatedAt }, { it.id })
        )
    }
    val previousAmountById = remember(chronological) {
        buildMap<Int, Double?> {
            var prev: Double? = null
            chronological.forEach { entry ->
                put(entry.id, prev)
                prev = entry.dailyAmount
            }
        }
    }
    val currentActiveId = remember(chronological, todayStartMs) {
        chronological.lastOrNull { it.effectiveStartDate <= todayStartMs }?.id
    }
    val displayList = remember(chronological) { chronological.asReversed() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthRegular)
                .imePadding()
                .padding(vertical = 12.dp),
            colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.surface),
            shape = AppDesignTokens.ShapeDialog,
            border = BorderStroke(1.dp, LocalAppColors.current.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "📅 سجل التحديثات - الصرفيات",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = LocalAppColors.current.text,
                    textAlign = TextAlign.Center
                )

                Text(
                    text = "كل مبلغ صرفية يُطبّق على فترته فقط. لن تتغير حسابات الأشهر السابقة عند التعديل.",
                    style = MaterialTheme.typography.bodySmall,
                    color = LocalAppColors.current.textSub,
                    textAlign = TextAlign.Center
                )

                HorizontalDivider(color = LocalAppColors.current.border, thickness = 1.dp)

                if (!canWriteOperations) {
                    Surface(
                        color = CrimsonRed.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "🔒 وضع القراءة فقط: يمكنك استعراض سجل التحديثات، أما الإضافة والحذف فيتطلبان تفعيل الاشتراك.",
                            style = MaterialTheme.typography.bodySmall,
                            color = CrimsonRed,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                // Input section for new spending amount
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(LocalAppColors.current.bg, RoundedCornerShape(16.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    if (editingHistoryId != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            TextButton(
                                onClick = {
                                    editingHistoryId = null
                                    amountInput = ""
                                    noteInput = ""
                                    selectedDateMs = startOfTodayMs()
                                },
                                modifier = Modifier.testTag("spending_history_cancel_edit_button")
                            ) {
                                Text("إلغاء التعديل", color = LocalAppColors.current.textSub)
                            }
                            Text(
                                text = "✏️ تعديل سجل بتاريخ ${sdf.format(Date(selectedDateMs))}:",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = EarnedBlue
                            )
                        }
                    } else {
                        Text(
                            text = "إضافة تحديث صرفية جديد:",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = CrimsonRed
                        )
                    }

                    OutlinedTextField(
                        value = amountInput,
                        onValueChange = { amountInput = it },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        placeholder = { Text("مبلغ الصرفية الجديدة (مثلاً 10000 أو 15000)", color = Color.Gray) },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("spending_history_amount_input"),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = CrimsonRed,
                            unfocusedBorderColor = LocalAppColors.current.border,
                            focusedTextColor = LocalAppColors.current.text,
                            unfocusedTextColor = LocalAppColors.current.text
                        )
                    )

                    // Quick effective start chips
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val todayOpt = startOfTodayMs()
                        val monthStartOpt = startOfCurrentMonthMs()
                        val nextMonthOpt = startOfNextMonthMs()
                        listOf(
                            Triple("اليوم", todayOpt, "spending_history_today_chip"),
                            Triple("بداية الشهر", monthStartOpt, "spending_history_month_start_chip"),
                            Triple("الشهر القادم", nextMonthOpt, "spending_history_next_month_chip")
                        ).forEach { (label, dateMs, tag) ->
                            val isSel = startOfDayMillis(selectedDateMs) == startOfDayMillis(dateMs)
                            Surface(
                                onClick = { selectedDateMs = dateMs },
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSel) CrimsonRed else LocalAppColors.current.surface,
                                border = BorderStroke(
                                    1.dp,
                                    if (isSel) CrimsonRed else LocalAppColors.current.border
                                ),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag(tag)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isSel) Color.White else LocalAppColors.current.text
                                    )
                                }
                            }
                        }
                    }

                    // Manual date selector button
                    OutlinedButton(
                        onClick = { showDatePicker = true },
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, LocalAppColors.current.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("spending_history_date_button")
                    ) {
                        Text(
                            text = "📅 تاريخ سريان التغيير: ${sdf.format(Date(selectedDateMs))}",
                            color = LocalAppColors.current.text
                        )
                    }

                    OutlinedTextField(
                        value = noteInput,
                        onValueChange = { noteInput = it },
                        placeholder = { Text("ملاحظة (اختياري، مثلاً: تعديل صرفية بداية الشهر)", color = Color.Gray) },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("spending_history_note_input"),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = CrimsonRed,
                            unfocusedBorderColor = LocalAppColors.current.border,
                            focusedTextColor = LocalAppColors.current.text,
                            unfocusedTextColor = LocalAppColors.current.text
                        )
                    )

                    Button(
                        onClick = {
                            if (!canWriteOperations) {
                                onRequireSubscription()
                                return@Button
                            }
                            val amt = amountInput.toDoubleOrNull()
                            if (amt != null && amt >= 0) {
                                onAddHistory(amt, selectedDateMs, noteInput, editingHistoryId)
                                editingHistoryId = null
                                amountInput = ""
                                noteInput = ""
                                selectedDateMs = startOfTodayMs()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("spending_history_save_button"),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = when {
                                !canWriteOperations -> CrimsonRed.copy(alpha = 0.7f)
                                editingHistoryId != null -> EarnedBlue
                                else -> CrimsonRed
                            }
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Text(
                            text = when {
                                !canWriteOperations -> "اشترك للإضافة 🔒"
                                editingHistoryId != null -> "💾 حفظ التعديل"
                                else -> "➕ حفظ تحديث الصرفية"
                            },
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                }

                HorizontalDivider(color = LocalAppColors.current.border, thickness = 1.dp)

                // List of existing spending histories
                Text(
                    text = "سجل التحديثات (${displayList.size}):",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = LocalAppColors.current.text,
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Right
                )

                if (displayList.isEmpty()) {
                    Text(
                        text = "لا توجد تحديثات مسجلة للصرفيات بعد.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalAppColors.current.textSub
                    )
                } else {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        displayList.forEach { hist ->
                            val previousAmount = previousAmountById[hist.id]
                            val statusLabel = when {
                                hist.id == currentActiveId -> "الحالي"
                                hist.effectiveStartDate > todayStartMs -> "مجدول"
                                else -> "سابق"
                            }
                            val statusColor = when (statusLabel) {
                                "الحالي" -> EmeraldGreen
                                "مجدول" -> EarnedBlue
                                else -> LocalAppColors.current.textMuted
                            }
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.bg),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (statusLabel == "الحالي") CrimsonRed.copy(alpha = 0.6f) else LocalAppColors.current.border
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        IconButton(
                                            onClick = {
                                                if (!canWriteOperations) {
                                                    onRequireSubscription()
                                                } else {
                                                    editingHistoryId = hist.id
                                                    amountInput = if (hist.dailyAmount % 1.0 == 0.0) {
                                                        hist.dailyAmount.toInt().toString()
                                                    } else {
                                                        hist.dailyAmount.toString()
                                                    }
                                                    selectedDateMs = hist.effectiveStartDate
                                                    noteInput = hist.note
                                                }
                                            },
                                            modifier = Modifier.testTag("edit_spending_history_${hist.id}")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Edit,
                                                contentDescription = "تعديل سجل الصرفية",
                                                tint = EarnedBlue
                                            )
                                        }
                                        if (activeHistories.size > 1) {
                                            IconButton(
                                                onClick = {
                                                    if (!canWriteOperations) {
                                                        onRequireSubscription()
                                                    } else {
                                                        if (editingHistoryId == hist.id) {
                                                            editingHistoryId = null
                                                            amountInput = ""
                                                            noteInput = ""
                                                        }
                                                        onDeleteHistory(hist.id)
                                                    }
                                                }
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.DeleteOutline,
                                                    contentDescription = "حذف تحديث الصرفية",
                                                    tint = CrimsonRed
                                                )
                                            }
                                        }
                                    }
                                    Column(
                                        horizontalAlignment = Alignment.End,
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = statusColor.copy(alpha = 0.16f)
                                            ) {
                                                Text(
                                                    text = statusLabel,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = statusColor,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                                )
                                            }
                                            Text(
                                                text = if (previousAmount != null) {
                                                    "${formatHistoryMoney(previousAmount, currency)} ← ${formatHistoryMoney(hist.dailyAmount, currency)}"
                                                } else {
                                                    "المبلغ الابتدائي: ${formatHistoryMoney(hist.dailyAmount, currency)}"
                                                },
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = LocalAppColors.current.text
                                            )
                                        }
                                        Text(
                                            text = "تاريخ سريان التغيير: ${sdf.format(Date(hist.effectiveStartDate))}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = LocalAppColors.current.textSub
                                        )
                                        if (hist.note.isNotBlank()) {
                                            Text(
                                                text = hist.note,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = LocalAppColors.current.textMuted
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = LocalAppColors.current.border),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text("إغلاق", color = LocalAppColors.current.text, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (showDatePicker) {
        val cal = Calendar.getInstance().apply { timeInMillis = selectedDateMs }
        val context = LocalContext.current
        themedDatePickerDialog(
            context,
            LocalIsDarkTheme.current,
            { _, year, month, dayOfMonth ->
                val newCal = Calendar.getInstance().apply {
                    set(year, month, dayOfMonth, 0, 0, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                selectedDateMs = newCal.timeInMillis
                showDatePicker = false
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).apply {
            setOnCancelListener { showDatePicker = false }
            setOnDismissListener { showDatePicker = false }
            show()
        }
    }
}

@Composable
fun LeaveManagementDialog(
    leaves: List<LeaveRecord>,
    currency: String,
    canWriteOperations: Boolean = true,
    onRequireSubscription: () -> Unit = {},
    onAddLeave: (startDate: Long, endDate: Long?, reason: String) -> Unit,
    onEndOngoingLeave: (leaveId: Int, endDate: Long) -> Unit,
    onDeleteLeave: (leaveId: Int) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sdf = SimpleDateFormat("yyyy/MM/dd", Locale.US)

    var startDateMs by remember {
        mutableStateOf(Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis)
    }

    var isOngoing by remember { mutableStateOf(false) }

    var endDateMs by remember {
        mutableStateOf(Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, 7)
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }.timeInMillis)
    }

    var reasonText by remember { mutableStateOf("سفر") }

    var showStartDatePicker by remember { mutableStateOf(false) }
    var showEndDatePicker by remember { mutableStateOf(false) }
    var leaveToPickEndDate by remember { mutableStateOf<LeaveRecord?>(null) }
    var leaveToDeleteId by remember { mutableStateOf<Int?>(null) }
    var activeTab by remember { mutableStateOf(if (canWriteOperations) 0 else 1) } // 0 = Add new leave, 1 = History

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthRegular)
                .imePadding()
                .padding(vertical = 12.dp),
            colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.surface),
            shape = AppDesignTokens.ShapeDialog,
            border = BorderStroke(1.dp, LocalAppColors.current.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .background(AmberOrange.copy(alpha = 0.2f), shape = CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.BeachAccess,
                                contentDescription = null,
                                tint = AmberOrange,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Column {
                            Text(
                                text = "🏖️ إدارة وسجل الإجازات",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = LocalAppColors.current.text
                            )
                            Text(
                                text = "تحديد أوقات الإجازة وإيقاف الرواتب التلقائية",
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalAppColors.current.textSub
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "إغلاق",
                            tint = LocalAppColors.current.textSub
                        )
                    }
                }

                HorizontalDivider(color = LocalAppColors.current.border, thickness = 1.dp)

                // Tab Switcher (إضافة إجازة / سجل الإجازات)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(LocalAppColors.current.bg, RoundedCornerShape(12.dp))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Button(
                        onClick = { activeTab = 0 },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (activeTab == 0) EmeraldGreen else Color.Transparent
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 8.dp)
                    ) {
                        Text(
                            text = "➕ تسجيل إجازة",
                            fontWeight = FontWeight.Bold,
                            color = if (activeTab == 0) Color.White else LocalAppColors.current.textSub,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }

                    Button(
                        onClick = { activeTab = 1 },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (activeTab == 1) AmberOrange else Color.Transparent
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 8.dp)
                    ) {
                        Text(
                            text = "📋 السجل (${leaves.size})",
                            fontWeight = FontWeight.Bold,
                            color = if (activeTab == 1) Color.White else LocalAppColors.current.textSub,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

                if (activeTab == 0) {
                    // --- TAB 0: ADD NEW LEAVE FORM ---
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(LocalAppColors.current.bg, RoundedCornerShape(16.dp))
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "تحديد تاريخ بدء الإجازة ونوعها:",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = LocalAppColors.current.text
                        )

                        // Start Date Selector
                        OutlinedCard(
                            onClick = { showStartDatePicker = true },
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.outlinedCardColors(containerColor = LocalAppColors.current.surface),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Event,
                                        contentDescription = null,
                                        tint = EmeraldGreen,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Text("تاريخ بدء الإجازة:", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textSub)
                                }
                                Text(
                                    text = sdf.format(Date(startDateMs)),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = EmeraldGreen
                                )
                            }
                        }

                        // Ongoing Leave Switch (عدها لم تنتهي بعد / مفتوحة)
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(
                                containerColor = if (isOngoing) AmberOrange.copy(alpha = 0.12f) else LocalAppColors.current.surface
                            ),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, if (isOngoing) AmberOrange else LocalAppColors.current.border)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "إجازة مفتوحة (عدها لم تنتهي بعد)",
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = LocalAppColors.current.text
                                    )
                                    Text(
                                        text = if (isOngoing) "الإجازة مستمرة وسارية حتى عودة العامل واستئناف العمل" else "تحديد موعد انتهاء محدد للإجازة",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = LocalAppColors.current.textSub
                                    )
                                }
                                Switch(
                                    checked = isOngoing,
                                    onCheckedChange = { isOngoing = it },
                                    colors = SwitchDefaults.colors(checkedThumbColor = AmberOrange, checkedTrackColor = AmberOrange.copy(alpha = 0.5f))
                                )
                            }
                        }

                        // End Date Selector (if not ongoing)
                        if (!isOngoing) {
                            OutlinedCard(
                                onClick = { showEndDatePicker = true },
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.outlinedCardColors(containerColor = LocalAppColors.current.surface),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.EventAvailable,
                                            contentDescription = null,
                                            tint = EarnedBlue,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Text("تاريخ انتهاء الإجازة:", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textSub)
                                    }
                                    Text(
                                        text = sdf.format(Date(endDateMs)),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = EarnedBlue
                                    )
                                }
                            }
                        }

                        // Reason / Note
                        OutlinedTextField(
                            value = reasonText,
                            onValueChange = { reasonText = it },
                            label = { Text("سبب الإجازة أو ملاحظة (سفر، عيد، خاصة)") },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            singleLine = true
                        )

                        // Accounting explanation note
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.surface),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, LocalAppColors.current.border)
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "💡 معلومات الحساب أثناء الإجازة:",
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = EmeraldGreen
                                )
                                Text(
                                    text = "• يتوقف تراكم الأجر اليومي تماماً في أيام الإجازة.\n• تتوقف الصرفيات التلقائية.\n• إذا استلم صرفة يوم سفره أو حولت له سحبية، يمكنك إضافتها وستخصم من رصيده بصورة طبيعية دون احتساب أجر عمل.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LocalAppColors.current.textSub,
                                    lineHeight = MaterialTheme.typography.bodySmall.lineHeight
                                )
                            }
                        }

                        // Save Button
                        Button(
                            onClick = {
                                if (!canWriteOperations) {
                                    onRequireSubscription()
                                    return@Button
                                }
                                if (!isOngoing && endDateMs < startDateMs) {
                                    Toast.makeText(context, "تاريخ الانتهاء يجب أن يكون بعد تاريخ البدء", Toast.LENGTH_SHORT).show()
                                    return@Button
                                }
                                onAddLeave(
                                    startDateMs,
                                    if (isOngoing) null else endDateMs,
                                    reasonText
                                )
                                activeTab = 1
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (canWriteOperations) EmeraldGreen else CrimsonRed
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (canWriteOperations) "حفظ وتسجيل الإجازة 💾" else "اشترك لإضافة إجازة 🔒",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                    }
                } else {
                    // --- TAB 1: LEAVE HISTORY ---
                    if (leaves.isEmpty()) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.bg),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text("🏖️", style = MaterialTheme.typography.headlineMedium)
                                Text(
                                    text = "لا توجد إجازات مسجلة لهذا العامل",
                                    fontWeight = FontWeight.Bold,
                                    color = LocalAppColors.current.text,
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Text(
                                    text = "اضغط على زر (تسجيل إجازة) بالأعلى لإضافة إجازة جديدة.",
                                    color = LocalAppColors.current.textSub,
                                    style = MaterialTheme.typography.bodySmall,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            leaves.forEach { leave ->
                                val isCurrentlyOpen = leave.endDate == null
                                val daysCount = LeaveUtils.calculateLeaveDays(leave)

                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = CardDefaults.cardColors(
                                        containerColor = if (isCurrentlyOpen) AmberOrange.copy(alpha = 0.12f) else LocalAppColors.current.bg
                                    ),
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, if (isCurrentlyOpen) AmberOrange else LocalAppColors.current.border)
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(8.dp)
                                                        .background(if (isCurrentlyOpen) EmeraldGreen else Color.Gray, CircleShape)
                                                )
                                                Text(
                                                    text = if (isCurrentlyOpen) "🟢 إجازة جارية حالياً (مفتوحة)" else "⚪ إجازة منتهية",
                                                    fontWeight = FontWeight.Bold,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = if (isCurrentlyOpen) EmeraldGreen else LocalAppColors.current.textSub
                                                )
                                            }

                                            IconButton(
                                                onClick = {
                                                    if (!canWriteOperations) onRequireSubscription() else leaveToDeleteId = leave.id
                                                },
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Delete,
                                                    contentDescription = "حذف الإجازة",
                                                    tint = CrimsonRed,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column {
                                                Text(
                                                    text = "من: ${sdf.format(Date(leave.startDate))} ${if (leave.endDate != null) "إلى: " + sdf.format(Date(leave.endDate)) else "(مستمرة حتى الآن)"}",
                                                    fontWeight = FontWeight.Bold,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = LocalAppColors.current.text
                                                )
                                                Text(
                                                    text = "المدة: $daysCount يوم ${if (leave.reason.isNotBlank()) "• " + leave.reason else ""}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = LocalAppColors.current.textSub
                                                )
                                            }
                                        }

                                        if (isCurrentlyOpen) {
                                            Button(
                                                onClick = {
                                                    if (!canWriteOperations) {
                                                        onRequireSubscription()
                                                    } else {
                                                        leaveToPickEndDate = leave
                                                    }
                                                },
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = if (canWriteOperations) EmeraldGreen else CrimsonRed
                                                ),
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(min = 48.dp)
                                                    .testTag("pick_leave_end_date_button_${leave.id}"),
                                                contentPadding = PaddingValues(vertical = 8.dp)
                                            ) {
                                                Icon(Icons.Default.EventAvailable, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text(
                                                    text = if (canWriteOperations) "تحديد تاريخ انتهاء الإجازة يدوياً" else "اشترك لتعديل الإجازة 🔒",
                                                    color = Color.White,
                                                    fontWeight = FontWeight.Bold,
                                                    style = MaterialTheme.typography.bodySmall
                                                )
                                            }
                                        } else {
                                            OutlinedButton(
                                                onClick = {
                                                    if (!canWriteOperations) {
                                                        onRequireSubscription()
                                                    } else {
                                                        leaveToPickEndDate = leave
                                                    }
                                                },
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(min = 48.dp)
                                                    .testTag("edit_leave_end_date_button_${leave.id}"),
                                                contentPadding = PaddingValues(vertical = 8.dp)
                                            ) {
                                                Icon(Icons.Default.EventAvailable, contentDescription = null, tint = EarnedBlue, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text(
                                                    text = if (canWriteOperations) "تعديل تاريخ انتهاء الإجازة" else "اشترك لتعديل الإجازة 🔒",
                                                    color = if (canWriteOperations) EarnedBlue else CrimsonRed,
                                                    fontWeight = FontWeight.Bold,
                                                    style = MaterialTheme.typography.bodySmall
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Close Button
                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = LocalAppColors.current.border),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("إغلاق", color = LocalAppColors.current.text, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    // Start Date Picker Dialog
    if (showStartDatePicker) {
        val cal = Calendar.getInstance().apply { timeInMillis = startDateMs }
        themedDatePickerDialog(
            context,
            LocalIsDarkTheme.current,
            { _, year, month, dayOfMonth ->
                val newCal = Calendar.getInstance().apply {
                    set(year, month, dayOfMonth, 0, 0, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                startDateMs = newCal.timeInMillis
                if (endDateMs < startDateMs) {
                    endDateMs = Calendar.getInstance().apply {
                        set(year, month, dayOfMonth, 23, 59, 59)
                        set(Calendar.MILLISECOND, 999)
                    }.timeInMillis
                }
                showStartDatePicker = false
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).apply {
            setOnCancelListener { showStartDatePicker = false }
            show()
        }
    }

    // End Date Picker Dialog
    if (showEndDatePicker) {
        val cal = Calendar.getInstance().apply { timeInMillis = maxOf(endDateMs, startDateMs) }
        themedDatePickerDialog(
            context,
            LocalIsDarkTheme.current,
            { _, year, month, dayOfMonth ->
                val newCal = Calendar.getInstance().apply {
                    set(year, month, dayOfMonth, 23, 59, 59)
                    set(Calendar.MILLISECOND, 999)
                }
                endDateMs = newCal.timeInMillis
                showEndDatePicker = false
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).apply {
            datePicker.minDate = startDateMs
            setOnCancelListener { showEndDatePicker = false }
            show()
        }
    }

    // Manual End Date Picker Dialog for an existing leave in history (ongoing or finished)
    leaveToPickEndDate?.let { targetLeave ->
        LeaveEndDatePickerDialog(
            leave = targetLeave,
            onConfirm = { pickedEndMs ->
                onEndOngoingLeave(targetLeave.id, pickedEndMs)
                leaveToPickEndDate = null
            },
            onDismiss = {
                leaveToPickEndDate = null
            }
        )
    }

    // Delete Confirmation Dialog
    if (leaveToDeleteId != null) {
        AlertDialog(
            onDismissRequest = { leaveToDeleteId = null },
            containerColor = LocalAppColors.current.surface,
            titleContentColor = LocalAppColors.current.text,
            textContentColor = LocalAppColors.current.textSub,
            shape = AppDesignTokens.ShapeDialog,
            title = { Text("تأكيد حذف الإجازة", fontWeight = FontWeight.Bold) },
            text = { Text("هل أنت متأكد من حذف فترة الإجازة هذه؟ سيتم استئناف احتساب الأيام التابعة لها كأيام عمل.") },
            confirmButton = {
                Button(
                    onClick = {
                        leaveToDeleteId?.let { onDeleteLeave(it) }
                        leaveToDeleteId = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CrimsonRed)
                ) {
                    Text("حذف", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { leaveToDeleteId = null }) {
                    Text("إلغاء", color = LocalAppColors.current.textSub)
                }
            }
        )
    }
}

@Composable
fun LeaveEndDatePickerDialog(
    leave: LeaveRecord,
    onConfirm: (Long) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val sdf = remember { SimpleDateFormat("yyyy/MM/dd", Locale.US) }
    val currentOnConfirm by rememberUpdatedState(onConfirm)
    val currentOnDismiss by rememberUpdatedState(onDismiss)

    val isDarkPicker = LocalIsDarkTheme.current
    DisposableEffect(leave.id, leave.startDate, leave.endDate, isDarkPicker) {
        val startMinMs = com.example.util.SalaryCalculationEngine.startOfDayMs(leave.startDate)
        val initialMs = maxOf(leave.endDate ?: System.currentTimeMillis(), startMinMs)
        val cal = Calendar.getInstance().apply { timeInMillis = initialMs }
        var confirmed = false

        val dialog = themedDatePickerDialog(
            context,
            isDarkPicker,
            { _, year, month, dayOfMonth ->
                val pickedEndMs = Calendar.getInstance().apply {
                    set(year, month, dayOfMonth, 23, 59, 59)
                    set(Calendar.MILLISECOND, 999)
                }.timeInMillis
                if (pickedEndMs < startMinMs) {
                    Toast.makeText(
                        context,
                        "⚠️ تاريخ انتهاء الإجازة يجب أن يكون في نفس يوم البدء أو بعده",
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    confirmed = true
                    currentOnConfirm(pickedEndMs)
                    Toast.makeText(
                        context,
                        "تم اعتماد تاريخ انتهاء الإجازة: ${sdf.format(Date(pickedEndMs))}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).apply {
            setTitle("اختر تاريخ انتهاء الإجازة")
            datePicker.minDate = startMinMs
            setOnCancelListener {
                if (!confirmed) currentOnDismiss()
            }
            setOnDismissListener {
                if (!confirmed) currentOnDismiss()
            }
            show()
        }

        onDispose {
            if (dialog.isShowing) {
                dialog.dismiss()
            }
        }
    }
}

@Composable
fun PieceTypesDialog(
    pieceTypes: List<PieceType>,
    currency: String,
    canWriteOperations: Boolean = true,
    onRequireSubscription: () -> Unit = {},
    onDismiss: () -> Unit,
    onAddPieceType: (name: String, unitPrice: Double) -> Unit,
    onUpdatePieceType: (PieceType) -> Unit,
    onDeletePieceType: (Int) -> Unit
) {
    val context = LocalContext.current
    var newName by remember { mutableStateOf("") }
    var newPrice by remember { mutableStateOf("") }
    var editingPiece by remember { mutableStateOf<PieceType?>(null) }
    var editName by remember { mutableStateOf("") }
    var editPrice by remember { mutableStateOf("") }

    if (editingPiece != null) {
        val target = editingPiece!!
        AlertDialog(
            onDismissRequest = { editingPiece = null },
            containerColor = LocalAppColors.current.surface,
            titleContentColor = LocalAppColors.current.text,
            textContentColor = LocalAppColors.current.textSub,
            shape = AppDesignTokens.ShapeDialog,
            title = {
                Text("✏️ تعديل صنف القطعة", fontWeight = FontWeight.Bold, color = LocalAppColors.current.text)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.End) {
                    Text("اسم القطعة:", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textSub)
                    OutlinedTextField(
                        value = editName,
                        onValueChange = { editName = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("سعر القطعة ($currency):", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textSub)
                    OutlinedTextField(
                        value = editPrice,
                        onValueChange = { editPrice = it },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (!canWriteOperations) {
                            editingPiece = null
                            onRequireSubscription()
                            return@Button
                        }
                        val parsed = editPrice.toDoubleOrNull() ?: 0.0
                        if (editName.isNotBlank() && parsed > 0.0) {
                            onUpdatePieceType(target.copy(name = editName.trim(), unitPrice = parsed))
                            editingPiece = null
                        } else {
                            Toast.makeText(context, "الرجاء إدخال اسم وسعر صحيح", Toast.LENGTH_SHORT).show()
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen)
                ) {
                    Text("حفظ التعديل", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { editingPiece = null }) {
                    Text("إلغاء", color = LocalAppColors.current.textSub)
                }
            }
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthRegular)
                .imePadding()
                .padding(vertical = 12.dp),
            colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.surface),
            shape = AppDesignTokens.ShapeDialog,
            border = BorderStroke(1.dp, LocalAppColors.current.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.ContentCut, contentDescription = null, tint = EmeraldGreen)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "✂️ أصناف وأسعار القطع",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = LocalAppColors.current.text
                    )
                }

                HorizontalDivider(color = LocalAppColors.current.border, thickness = 1.dp)

                if (!canWriteOperations) {
                    Surface(
                        color = CrimsonRed.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "🔒 وضع القراءة فقط: يمكنك استعراض أصناف القطع، أما الإضافة والتعديل والحذف فتتطلب الاشتراك.",
                            style = MaterialTheme.typography.bodySmall,
                            color = CrimsonRed,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                Text(
                    text = "إضافة قطعة جديدة للنظام:",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = EmeraldGreen
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newPrice,
                        onValueChange = { newPrice = it },
                        placeholder = { Text("السعر ($currency)", color = LocalAppColors.current.textMuted) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        placeholder = { Text("اسم القطعة (مثال: ثوب)", color = LocalAppColors.current.textMuted) },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = LocalAppColors.current.text),
                        modifier = Modifier.weight(1.4f)
                    )
                }

                Button(
                    onClick = {
                        if (!canWriteOperations) {
                            onRequireSubscription()
                            return@Button
                        }
                        val priceVal = newPrice.toDoubleOrNull() ?: 0.0
                        if (newName.isBlank() || priceVal <= 0.0) {
                            Toast.makeText(context, "أدخل اسم القطعة وسعرها بشكل صحيح", Toast.LENGTH_SHORT).show()
                        } else {
                            onAddPieceType(newName.trim(), priceVal)
                            newName = ""
                            newPrice = ""
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (canWriteOperations) EmeraldGreen else CrimsonRed
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Icon(if (canWriteOperations) Icons.Default.Add else Icons.Default.Lock, contentDescription = null, tint = Color.White)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (canWriteOperations) "إضافة الصنف للقائمة" else "اشترك لإضافة أصناف 🔒",
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }

                HorizontalDivider(color = LocalAppColors.current.border, thickness = 0.5.dp)

                Text(
                    text = "الأصناف المسجلة (${pieceTypes.size}):",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = LocalAppColors.current.text
                )

                if (pieceTypes.isEmpty()) {
                    Text(
                        text = "لا توجد قطع مسجلة حتى الآن.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalAppColors.current.textMuted,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        pieceTypes.forEach { piece ->
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.bg),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, LocalAppColors.current.border)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        IconButton(
                                            onClick = {
                                                if (!canWriteOperations) onRequireSubscription() else onDeletePieceType(piece.id)
                                            },
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Icon(Icons.Default.Delete, contentDescription = "حذف الصنف", tint = CrimsonRed)
                                        }
                                        IconButton(
                                            onClick = {
                                                if (!canWriteOperations) {
                                                    onRequireSubscription()
                                                } else {
                                                    editingPiece = piece
                                                    editName = piece.name
                                                    editPrice = if (piece.unitPrice % 1.0 == 0.0) piece.unitPrice.toInt().toString() else piece.unitPrice.toString()
                                                }
                                            },
                                            modifier = Modifier.size(48.dp)
                                        ) {
                                            Icon(Icons.Default.Edit, contentDescription = "تعديل السعر", tint = EarnedBlue)
                                        }
                                    }
                                    Column(horizontalAlignment = Alignment.End, modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = piece.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = LocalAppColors.current.text
                                        )
                                        Text(
                                            text = "سعر القطعة: ${piece.unitPrice.toInt()} $currency",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = EmeraldGreen,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(containerColor = LocalAppColors.current.border),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text("إغلاق", color = LocalAppColors.current.text, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
