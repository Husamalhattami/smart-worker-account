package com.example.ui

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LockPerson
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.backup.CloudBackupStatus
import com.example.sync.AccountStatus
import com.example.sync.AccountTier
import com.example.sync.LocalAccountEntity
import com.example.sync.SyncManager
import com.example.ui.theme.AmberOrange
import com.example.ui.theme.AppDesignTokens
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.EarnedBlue
import com.example.ui.theme.EmeraldGreen
import com.example.util.InviteReferralHelper
import com.example.viewmodel.PhoneLinkUiState
import com.example.viewmodel.SyncUiStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AccountSyncDialog(
    account: LocalAccountEntity?,
    pendingCount: Int,
    isSyncing: Boolean,
    syncStatus: SyncUiStatus = SyncUiStatus.Idle,
    onSyncNow: () -> Unit,
    onSaveProfile: (String, String) -> Unit,
    isRecovering: Boolean = false,
    onRecoverFromCloud: () -> Unit = {},
    onOpenAuth: () -> Unit = {},
    onOpenPlans: () -> Unit = {},
    onOpenAdminDashboard: () -> Unit = {},
    onSignOut: () -> Unit = {},
    workersCount: Int = 1,
    cloudBackupStatus: CloudBackupStatus? = null,
    myInviteCode: String = "",
    onTriggerCloudBackup: () -> Unit = {},
    onRestoreCloudBackup: () -> Unit = {},
    phoneLinkState: PhoneLinkUiState = PhoneLinkUiState(),
    isPhoneLinkBusy: Boolean = false,
    phoneLinkError: String? = null,
    onStartPhoneLink: (initialPhone: String) -> Unit = {},
    onUpdatePhoneLinkDigits: (String) -> Unit = {},
    onSendPhoneLinkOtp: () -> Unit = {},
    onConfirmPhoneLinkOtp: (String) -> Unit = {},
    onCancelPhoneLink: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val colors = LocalAppColors.current

    val effectiveInviteCode = remember(myInviteCode, account?.localUserId) {
        val currentUid = account?.localUserId.orEmpty()
        val candidate = myInviteCode.ifBlank {
            currentUid.takeIf { it.isNotBlank() }?.let { InviteReferralHelper.codeForUser(it) }.orEmpty()
        }
        if (currentUid.isNotBlank() && InviteReferralHelper.isOwnValidInviteCode(candidate, currentUid)) {
            candidate
        } else {
            ""
        }
    }
    var selectedTab by remember { mutableStateOf(0) } // 0=الحساب, 1=المزامنة, 2=الدعوات
    val tabScrollState = rememberScrollState()
    LaunchedEffect(selectedTab) {
        tabScrollState.scrollTo(0)
    }
    var inviteCopied by remember { mutableStateOf(false) }
    var inviteShareError by remember { mutableStateOf<String?>(null) }
    var showGuide by remember { mutableStateOf(false) }
    var showTechDetails by remember { mutableStateOf(false) }
    var showRestoreConfirm by remember { mutableStateOf(false) }
    var showSignOutConfirm by remember { mutableStateOf(false) }

    val effectiveStatus = remember(account?.accountStatus, account?.accessUntil, account?.graceDays, account?.trialStartedAt) {
        SyncManager.evaluateEffectiveLocalAccess(context, account)
    }
    val remainingDays = remember(account?.accountStatus, account?.accessUntil, account?.graceDays, account?.trialStartedAt) {
        SyncManager.remainingTrialOrAccessDays(context, account)
    }
    val maxWorkers = remember(account?.accountTier, account?.maxWorkers) {
        account?.let { SyncManager.getMaxAllowedWorkers(it) } ?: 1
    }
    val dateFmt = remember { SimpleDateFormat("yyyy/MM/dd - hh:mm a", Locale("ar")) }
    val dayFmt = remember { SimpleDateFormat("yyyy/MM/dd", Locale.US) }

    val primaryEmail = remember(account?.email) {
        InviteReferralHelper.sanitizeRealEmail(account?.email)
    }
    val rawPhoneValue = remember(account?.phone) {
        account?.phone.orEmpty().trim()
    }
    val isPhoneActuallyEmail = rawPhoneValue.contains("@")
    val linkedPhone = remember(rawPhoneValue, isPhoneActuallyEmail) {
        if (isPhoneActuallyEmail) "" else rawPhoneValue
    }
    val secondaryEmail = remember(rawPhoneValue, isPhoneActuallyEmail, primaryEmail) {
        if (isPhoneActuallyEmail && !rawPhoneValue.equals(primaryEmail, ignoreCase = true)) {
            rawPhoneValue
        } else {
            ""
        }
    }
    val referredByCode = remember(account?.displayName) {
        InviteReferralHelper.extractReferredByCode(account?.displayName)
    }

    val cleanedSavedDisplayName = remember(account?.displayName) {
        InviteReferralHelper.cleanDisplayName(account?.displayName.orEmpty())
    }
    var displayNameInput by remember(cleanedSavedDisplayName) {
        mutableStateOf(cleanedSavedDisplayName)
    }
    val isDisplayNameChanged = displayNameInput.trim() != cleanedSavedDisplayName.trim()
    val preservedContact = remember(primaryEmail, linkedPhone, account?.contactInfo) {
        primaryEmail.ifBlank { linkedPhone.ifBlank { account?.contactInfo.orEmpty() } }
    }

    val statusColor = when {
        account == null || (!account.isAuthenticatedUser && !account.accountLinked && effectiveStatus == AccountStatus.TRIAL) -> EarnedBlue
        effectiveStatus == AccountStatus.ACTIVE -> EmeraldGreen
        effectiveStatus == AccountStatus.TRIAL -> EarnedBlue
        effectiveStatus == AccountStatus.GRACE_PERIOD || effectiveStatus == AccountStatus.PENDING_PAYMENT -> AmberOrange
        effectiveStatus == AccountStatus.EXPIRED || effectiveStatus == AccountStatus.SUSPENDED || effectiveStatus == AccountStatus.BLOCKED -> CrimsonRed
        else -> EmeraldGreen
    }

    val statusArabic = when {
        account?.isAuthenticatedUser != true && account?.accountLinked != true && effectiveStatus == AccountStatus.TRIAL ->
            "غير موثق / محلي فقط — فترة تجريبية ($remainingDays يوم متبقي)"
        effectiveStatus == AccountStatus.ACTIVE -> "نشط — اشتراك مفعّل ($remainingDays يوم متبقي)"
        effectiveStatus == AccountStatus.TRIAL -> "تجريبي — فترة مجانية ($remainingDays يوم متبقي)"
        effectiveStatus == AccountStatus.GRACE_PERIOD -> "فترة سماح ($remainingDays يوم متبقي)"
        effectiveStatus == AccountStatus.PENDING_PAYMENT -> "بانتظار مراجعة الدفع / التحقق"
        effectiveStatus == AccountStatus.EXPIRED -> "منتهي الصلاحية"
        effectiveStatus == AccountStatus.SUSPENDED -> "موقوف مؤقتاً"
        effectiveStatus == AccountStatus.BLOCKED -> "محظور"
        else -> effectiveStatus
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthRegular)
                .heightIn(max = 760.dp)
                .imePadding()
                .testTag("account_sync_dialog"),
            shape = AppDesignTokens.ShapeDialog,
            color = colors.surface,
            border = BorderStroke(1.dp, colors.border)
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
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = statusColor.copy(alpha = 0.14f)
                        ) {
                            Icon(
                                imageVector = if (account?.accountLinked == true) Icons.Default.CloudDone else Icons.Default.CloudQueue,
                                contentDescription = "حالة الاتصال بالسحابة",
                                tint = statusColor,
                                modifier = Modifier
                                    .padding(9.dp)
                                    .size(22.dp)
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = "الحساب والمزامنة",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = colors.text
                            )
                            Text(
                                text = when {
                                    account?.isAuthenticatedUser == true -> "متصل بحساب سحابي موثق"
                                    account?.accountLinked == true -> "مرتبط بالسحابة (يعمل بدون إنترنت)"
                                    else -> "وضع محلي على الجهاز فقط"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = statusColor
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("account_sync_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "إغلاق",
                            tint = colors.textSub,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                // Segmented 3-Tab Switcher
                val tabs = listOf(
                    Triple(0, "الحساب", "account_sync_tab_account"),
                    Triple(1, "المزامنة", "account_sync_tab_sync"),
                    Triple(2, "الدعوات", "account_sync_tab_referrals")
                )
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = colors.bg,
                    border = BorderStroke(1.dp, colors.border.copy(alpha = 0.65f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        tabs.forEach { (idx, label, tag) ->
                            val isSelected = selectedTab == idx
                            Surface(
                                onClick = { selectedTab = idx },
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) colors.surface else Color.Transparent,
                                shadowElevation = if (isSelected) 2.dp else 0.dp,
                                border = if (isSelected) BorderStroke(1.dp, colors.border.copy(alpha = 0.8f)) else null,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag(tag)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(horizontal = 6.dp)
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) colors.text else colors.textMuted,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (idx == 1 && pendingCount > 0) {
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .background(AmberOrange, CircleShape)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Scrollable Tab Body
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .verticalScroll(tabScrollState),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                if (selectedTab == 0) {

                // SECTION 1: Subscription & Account Status Summary
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = statusColor.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.42f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("account_status_summary_card")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                Icons.Default.VerifiedUser,
                                contentDescription = null,
                                tint = statusColor,
                                modifier = Modifier.size(20.dp)
                            )
                            Text(
                                text = statusArabic,
                                fontWeight = FontWeight.Bold,
                                color = statusColor,
                                style = MaterialTheme.typography.titleSmall
                            )
                        }

                        if (account != null) {
                            val tierAr = if (account.accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)) {
                                "مؤسسة ($workersCount / $maxWorkers عمال)"
                            } else {
                                "فردي (عامل واحد)"
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                AccountInfoMiniTile(
                                    label = "نوع الباقة",
                                    value = tierAr,
                                    accent = EarnedBlue,
                                    modifier = Modifier.weight(1f)
                                )
                                AccountInfoMiniTile(
                                    label = "صالح حتى",
                                    value = dayFmt.format(Date(account.accessUntil)),
                                    accent = statusColor,
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            if (account.trialOperationsLimit > 0 && effectiveStatus == AccountStatus.TRIAL) {
                                val used = account.trialOperationsUsed.coerceAtMost(account.trialOperationsLimit)
                                Text(
                                    text = "استخدام الفترة التجريبية: $used من ${account.trialOperationsLimit} عملية",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.text
                                )
                                LinearProgressIndicator(
                                    progress = { used.toFloat() / account.trialOperationsLimit.toFloat().coerceAtLeast(1f) },
                                    modifier = Modifier.fillMaxWidth(),
                                    color = statusColor,
                                    trackColor = colors.border.copy(alpha = 0.4f)
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "تاريخ بدء التجربة",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSub
                                )
                                Text(
                                    text = dayFmt.format(Date(account.trialStartedAt)),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.text
                                )
                            }
                        }
                    }
                }

                // SECTION 2: Linked Identity (No Duplicates)
                if (account != null) {
                    SectionCard(
                        title = "الهوية المرتبطة بالحساب",
                        icon = Icons.Default.Person,
                        accent = EarnedBlue
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(
                                    Icons.Default.AlternateEmail,
                                    contentDescription = "البريد الإلكتروني الأساسي",
                                    tint = EarnedBlue,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "البريد الإلكتروني الأساسي",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textMuted
                                    )
                                    Text(
                                        text = primaryEmail.ifBlank { "غير مرتبط ببريد إلكتروني بعد" },
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = if (primaryEmail.isNotBlank()) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (primaryEmail.isNotBlank()) colors.text else colors.textMuted
                                    )
                                }
                            }

                            if (secondaryEmail.isNotBlank()) {
                                HorizontalDivider(color = colors.border.copy(alpha = 0.45f))

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(
                                        Icons.Default.AlternateEmail,
                                        contentDescription = "بريد إضافي مرتبط",
                                        tint = colors.textMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "بريد إضافي مرتبط",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textMuted
                                        )
                                        Text(
                                            text = secondaryEmail,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Medium,
                                            color = colors.text,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }

                            if (account.isAuthenticatedUser) {
                                HorizontalDivider(color = colors.border.copy(alpha = 0.45f))
                                PhoneLinkingSection(
                                    currentPhone = linkedPhone,
                                    isPhoneVerified = account.phoneVerified,
                                    phoneLinkState = phoneLinkState,
                                    isBusy = isPhoneLinkBusy,
                                    errorMessage = phoneLinkError,
                                    onStartPhoneLink = onStartPhoneLink,
                                    onUpdatePhoneDigits = onUpdatePhoneLinkDigits,
                                    onSendPhoneLinkOtp = onSendPhoneLinkOtp,
                                    onConfirmPhoneLinkOtp = onConfirmPhoneLinkOtp,
                                    onCancelPhoneLink = onCancelPhoneLink
                                )
                            } else {
                                HorizontalDivider(color = colors.border.copy(alpha = 0.45f))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(
                                        Icons.Default.PhoneAndroid,
                                        contentDescription = "رقم الهاتف المرتبط",
                                        tint = if (linkedPhone.isNotBlank()) EmeraldGreen else colors.textMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = "رقم الهاتف المرتبط",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textMuted
                                        )
                                        if (linkedPhone.isNotBlank()) {
                                            PhoneWithCarrierBadge(
                                                rawPhone = linkedPhone,
                                                textStyle = MaterialTheme.typography.bodySmall,
                                                textColor = colors.text
                                            )
                                        } else {
                                            Text(
                                                text = "غير مرتبط بعد (مطلوب رقم يمني +967 موثق عبر SMS).",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = colors.textMuted
                                            )
                                        }
                                    }
                                }
                            }

                            HorizontalDivider(color = colors.border.copy(alpha = 0.45f))

                            OutlinedTextField(
                                value = displayNameInput,
                                onValueChange = { displayNameInput = it },
                                label = { Text("الاسم الظاهر في الحساب") },
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("cloud_profile_name_input")
                            )
                            if (isDisplayNameChanged) {
                                Button(
                                    onClick = { onSaveProfile(displayNameInput.trim(), preservedContact) },
                                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("save_cloud_profile_button")
                                ) {
                                    Text("حفظ الاسم الظاهر", fontWeight = FontWeight.Bold, color = Color.White)
                                }
                            } else {
                                OutlinedButton(
                                    onClick = { onSaveProfile(displayNameInput.trim(), preservedContact) },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("save_cloud_profile_button")
                                ) {
                                    Text("حفظ الاسم الظاهر", fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }

                // Account Management Actions (shown in Tab 0: الحساب)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilledTonalButton(
                        onClick = onOpenAuth,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("open_auth_from_sync_button")
                    ) {
                        Icon(Icons.Default.LockPerson, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (account?.isAuthenticatedUser == true) "تبديل الحساب" else "تسجيل الدخول",
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    FilledTonalButton(
                        onClick = onOpenPlans,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("open_plans_from_sync_button")
                    ) {
                        Icon(Icons.Default.WorkspacePremium, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "الباقات والاشتراك",
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (account?.isAdmin == true && account.isAuthenticatedUser) {
                    Button(
                        onClick = onOpenAdminDashboard,
                        colors = ButtonDefaults.buttonColors(containerColor = EarnedBlue),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("account_sync_admin_dashboard_button")
                    ) {
                        Icon(Icons.Default.AdminPanelSettings, contentDescription = null, modifier = Modifier.size(20.dp), tint = Color.White)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("فتح لوحة إدارة النظام", fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }

                if (account?.isAuthenticatedUser == true) {
                    OutlinedButton(
                        onClick = { showSignOutConfirm = true },
                        border = BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.6f)),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("sign_out_cloud_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, tint = CrimsonRed, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("تسجيل الخروج من الحساب السحابي", color = CrimsonRed, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                } // End Tab 0

                if (selectedTab == 1) {
                // SECTION 3: Cloud Sync & Backup (Clear, Non-Technical)
                SectionCard(
                    title = "المزامنة والنسخ الاحتياطي",
                    icon = Icons.Default.Sync,
                    accent = EmeraldGreen
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        // Sync Status (Explicit states: Syncing, Success, Failed, Pending)
                        val syncBannerAccent = when {
                            isSyncing || syncStatus is SyncUiStatus.Syncing -> EarnedBlue
                            syncStatus is SyncUiStatus.Failed -> CrimsonRed
                            pendingCount > 0 -> AmberOrange
                            else -> EmeraldGreen
                        }
                        val syncBannerTitle = when {
                            isSyncing || syncStatus is SyncUiStatus.Syncing -> "جارٍ المزامنة الآن..."
                            syncStatus is SyncUiStatus.Failed -> "فشل المزامنة: ${syncStatus.reason}"
                            syncStatus is SyncUiStatus.Success && pendingCount == 0 ->
                                "تمت المزامنة بنجاح (${syncStatus.syncedCount} عملية)"
                            pendingCount > 0 -> "توجد $pendingCount عملية محفوظة محلياً بانتظار الرفع"
                            else -> "تمت المزامنة بنجاح — جميع عملياتك محدثة"
                        }
                        val syncBannerIcon = when {
                            isSyncing || syncStatus is SyncUiStatus.Syncing -> Icons.Default.Sync
                            syncStatus is SyncUiStatus.Failed || pendingCount > 0 -> Icons.Default.Warning
                            else -> Icons.Default.CheckCircle
                        }
                        val effectiveLastSyncMs = when (syncStatus) {
                            is SyncUiStatus.Success -> syncStatus.timestampMs
                            else -> account?.lastSyncAt
                        }

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = syncBannerAccent.copy(alpha = 0.08f),
                            border = BorderStroke(1.dp, syncBannerAccent.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("sync_status_banner")
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (isSyncing || syncStatus is SyncUiStatus.Syncing) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = EarnedBlue
                                        )
                                    } else {
                                        Icon(
                                            imageVector = syncBannerIcon,
                                            contentDescription = null,
                                            tint = syncBannerAccent,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                    Text(
                                        text = syncBannerTitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold,
                                        color = syncBannerAccent
                                    )
                                }
                                if (syncStatus is SyncUiStatus.Failed && pendingCount > 0) {
                                    Text(
                                        text = "تبقى $pendingCount عملية محفوظة محلياً ولن تُفقد.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textSub
                                    )
                                }
                                Text(
                                    text = "آخر مزامنة: ${effectiveLastSyncMs?.let { dateFmt.format(Date(it)) } ?: "لم تتم بعد"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSub
                                )
                            }
                        }

                        Button(
                            onClick = onSyncNow,
                            enabled = !isSyncing,
                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("manual_sync_now_button")
                        ) {
                            if (isSyncing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = Color.White
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("جاري المزامنة...", color = Color.White, fontWeight = FontWeight.Bold)
                            } else {
                                Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp), tint = Color.White)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("مزامنة الآن", color = Color.White, fontWeight = FontWeight.Bold)
                            }
                        }

                        // Cloud Backup Status
                        if (cloudBackupStatus != null) {
                            val isCloudBackupRunning = cloudBackupStatus.status == "RUNNING" || cloudBackupStatus.status == "IN_PROGRESS"
                            val bColor = when (cloudBackupStatus.status) {
                                "SUCCESS" -> EmeraldGreen
                                "FAILED" -> CrimsonRed
                                "RUNNING", "IN_PROGRESS" -> EarnedBlue
                                else -> colors.textSub
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = colors.bg,
                                border = BorderStroke(1.dp, bColor.copy(alpha = 0.4f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("cloud_backup_status_card")
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "النسخ الاحتياطي السحابي التلقائي (كل 48 ساعة)",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.text
                                    )
                                    val lastAtTxt = cloudBackupStatus.lastBackupAtMs?.let { dateFmt.format(Date(it)) } ?: "لم يُنشأ بعد"
                                    val statusText = when (cloudBackupStatus.status) {
                                        "SUCCESS" -> "نسختك الاحتياطية محفوظة وآمنة"
                                        "FAILED" -> "تعذر آخر نسخ احتياطي: ${cloudBackupStatus.lastError.ifBlank { "تحقق من الإنترنت" }}"
                                        "RUNNING", "IN_PROGRESS" -> "جاري رفع النسخة الآن..."
                                        else -> "بانتظار إنشاء أول نسخة احتياطية"
                                    }
                                    Text(
                                        text = statusText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = bColor,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "آخر نسخة محفوظة: $lastAtTxt",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textSub
                                    )
                                    if (account?.isAuthenticatedUser == true) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedButton(
                                                onClick = onTriggerCloudBackup,
                                                enabled = !isCloudBackupRunning && !isRecovering,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .heightIn(min = 48.dp)
                                                    .testTag("manual_cloud_backup_button")
                                            ) {
                                                Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("نسخ الآن", style = MaterialTheme.typography.labelMedium)
                                            }
                                            OutlinedButton(
                                                onClick = { showRestoreConfirm = true },
                                                enabled = !isCloudBackupRunning && !isRecovering,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .heightIn(min = 48.dp)
                                                    .testTag("restore_cloud_backup_storage_button")
                                            ) {
                                                Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text("استعادة", style = MaterialTheme.typography.labelMedium)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Plain Arabic Explanation Guide (Sync vs Backup vs Restore)
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = EarnedBlue.copy(alpha = 0.08f),
                            border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.28f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showGuide = !showGuide }
                                .testTag("sync_backup_guide_toggle")
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(Icons.Default.Info, contentDescription = null, tint = EarnedBlue, modifier = Modifier.size(18.dp))
                                        Text(
                                            text = "ما الفرق بين المزامنة والنسخ الاحتياطي والاستعادة؟",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = EarnedBlue,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Icon(
                                        imageVector = if (showGuide) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                        contentDescription = if (showGuide) "إخفاء الشرح" else "إظهار الشرح",
                                        tint = EarnedBlue
                                    )
                                }
                                AnimatedVisibility(visible = showGuide) {
                                    Column(
                                        modifier = Modifier.padding(top = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "• المزامنة السحابية: ترفع وتحدّث عملياتك اليومية تلقائياً عند توفر الإنترنت دون تكرار.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textSub
                                        )
                                        Text(
                                            text = "• النسخ الاحتياطي: يحفظ نسخة كاملة وآمنة من كل العمال والحسابات في السحابة كل 48 ساعة.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textSub
                                        )
                                        Text(
                                            text = "• الاستعادة: تسترجع بياناتك المحفوظة في السحابة إلى هذا الجهاز بعد تأكيدك المسبق.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = colors.textSub
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Collapsible Technical Details (in Sync tab)
                if (account != null) {
                    TextButton(
                        onClick = { showTechDetails = !showTechDetails },
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .heightIn(min = 48.dp)
                            .testTag("account_tech_details_toggle")
                    ) {
                        Text(
                            text = if (showTechDetails) "إخفاء التفاصيل التقنية" else "تفاصيل تقنية للدعم الفني",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMuted
                        )
                    }
                    AnimatedVisibility(visible = showTechDetails) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colors.bg,
                            border = BorderStroke(1.dp, colors.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = "إصدار التطبيق: ${account.appVersion.ifBlank { "غير معروف" }}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textMuted
                                )
                                Text(
                                    text = "مرجع الجهاز: ${account.deviceId.take(12)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textMuted
                                )
                                Text(
                                    text = "مرجع الحساب: ${account.localUserId.take(12)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textMuted
                                )
                            }
                        }
                    }
                }
                } // End Tab 1

                if (selectedTab == 2) {
                // SECTION 4: Referrals & Rewards (Clear Rules & Attribution)
                run {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = EarnedBlue.copy(alpha = 0.08f),
                        border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.38f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("user_invite_code_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.CardGiftcard, contentDescription = null, tint = EarnedBlue, modifier = Modifier.size(20.dp))
                                Text(
                                    text = "برنامج الدعوات والمكافآت",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = EarnedBlue
                                )
                            }

                            if (!referredByCode.isNullOrBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = EmeraldGreen.copy(alpha = 0.12f),
                                    border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.35f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "تم تسجيلك عبر رمز دعوة: $referredByCode",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = EmeraldGreen,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                    )
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = colors.surface,
                                border = BorderStroke(1.dp, colors.border.copy(alpha = 0.6f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "المكافأة: ${InviteReferralHelper.REWARD_VALUE_LABEL}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = EmeraldGreen
                                    )
                                    Text(
                                        text = "• لمن تُمنح: ${InviteReferralHelper.REWARD_TARGET_LABEL}.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textSub
                                    )
                                    Text(
                                        text = "• الشروط: ${InviteReferralHelper.REWARD_CONDITION_LABEL}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textMuted
                                    )
                                }
                            }

                            if (effectiveInviteCode.isBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = AmberOrange.copy(alpha = 0.12f),
                                    border = BorderStroke(1.dp, AmberOrange.copy(alpha = 0.4f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("missing_invite_code_message")
                                ) {
                                    Text(
                                        text = InviteReferralHelper.MISSING_REFERRAL_CODE_MESSAGE,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.text,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            } else {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = colors.surface,
                                    border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.45f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = "رمز الدعوة الخاص بك",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textMuted
                                        )
                                        Text(
                                            text = effectiveInviteCode,
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.ExtraBold,
                                            letterSpacing = 1.5.sp,
                                            color = colors.text,
                                            maxLines = 1
                                        )
                                    }
                                }

                                Text(
                                    text = "القناة: ${com.example.util.MessageTemplateId.REFERRAL_INVITATION.channel.arabicLabel}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textMuted
                                )

                                inviteShareError?.let { err ->
                                    Text(
                                        text = err,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = CrimsonRed,
                                        modifier = Modifier.testTag("invite_share_error_text")
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(effectiveInviteCode))
                                            inviteCopied = true
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("copy_invite_code_button")
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = "نسخ رمز الدعوة", modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = if (inviteCopied) "تم النسخ" else "نسخ الرمز",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Button(
                                        onClick = {
                                            inviteShareError = null
                                            val result = InviteReferralHelper.openLocalInvitationSharesheet(
                                                context = context,
                                                referralCode = effectiveInviteCode
                                            )
                                            result.onFailure { err ->
                                                inviteShareError = err.message ?: InviteReferralHelper.MISSING_REFERRAL_CODE_MESSAGE
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = EarnedBlue),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("share_invite_code_button")
                                    ) {
                                        Icon(Icons.Default.Share, contentDescription = "دعوة صديق", modifier = Modifier.size(16.dp), tint = Color.White)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "دعوة صديق",
                                            color = Color.White,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                } // End Tab 2
                } // End Scrollable Tab Body
            }
        }
    }

    if (showRestoreConfirm) {
        AlertDialog(
            onDismissRequest = { showRestoreConfirm = false },
            containerColor = colors.surface,
            titleContentColor = colors.text,
            textContentColor = colors.textSub,
            shape = AppDesignTokens.ShapeDialog,
            icon = {
                Icon(Icons.Default.CloudDownload, contentDescription = null, tint = EarnedBlue)
            },
            title = {
                Text("تأكيد استعادة البيانات من السحابة", fontWeight = FontWeight.Bold)
            },
            text = {
                Text(
                    "سيتم التحقق من هوية مالك النسخة السحابية ثم دمج/استعادة بيانات هذا الحساب على جهازك دون حذف بيانات حسابات أخرى. هل تريد المتابعة؟"
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showRestoreConfirm = false
                        onRestoreCloudBackup()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = EarnedBlue),
                    modifier = Modifier.testTag("confirm_cloud_restore_dialog_button")
                ) {
                    Text("نعم، استعادة الآن", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreConfirm = false }) {
                    Text("إلغاء", color = colors.textSub)
                }
            }
        )
    }

    if (showSignOutConfirm) {
        AlertDialog(
            onDismissRequest = { showSignOutConfirm = false },
            containerColor = colors.surface,
            titleContentColor = colors.text,
            textContentColor = colors.textSub,
            shape = AppDesignTokens.ShapeDialog,
            icon = {
                Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = null, tint = CrimsonRed)
            },
            title = {
                Text("تأكيد تسجيل الخروج", fontWeight = FontWeight.Bold)
            },
            text = {
                Text(
                    if (pendingCount > 0) {
                        "توجد $pendingCount عملية لم تتم مزامنتها بعد. ستبقى بياناتك محفوظة محلياً ولن تُحذف، لكنها لن تُرفع حتى تسجل الدخول مجدداً. هل تريد الخروج؟"
                    } else {
                        "سيتم تسجيل الخروج من الحساب السحابي وفصل بيانات الجلسة الحالية مع بقاء بياناتك المحلية محفوظة على الجهاز. هل تريد المتابعة؟"
                    }
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showSignOutConfirm = false
                        onSignOut()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CrimsonRed),
                    modifier = Modifier.testTag("confirm_sign_out_dialog_button")
                ) {
                    Text("نعم، تسجيل الخروج", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSignOutConfirm = false }) {
                    Text("إلغاء", color = colors.textSub)
                }
            }
        )
    }
}

@Composable
private fun SectionCard(
    title: String,
    icon: ImageVector,
    accent: Color,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalAppColors.current
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = colors.surface,
        border = BorderStroke(1.dp, colors.border),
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
                Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.text
                )
            }
            content()
        }
    }
}

@Composable
private fun AccountInfoMiniTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val colors = LocalAppColors.current
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = colors.surface.copy(alpha = 0.85f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.28f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            horizontalAlignment = Alignment.Start,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Start
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold,
                color = colors.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Start
            )
        }
    }
}
