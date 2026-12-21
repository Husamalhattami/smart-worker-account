package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.sync.*
import com.example.ui.theme.AmberOrange
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.EarnedBlue
import com.example.ui.theme.EmeraldGreen
import com.example.util.AppErrorFormatter
import com.example.util.InviteReferralHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class AdminTab(val title: String, val tag: String) {
    USERS("المستخدمون", "admin_tab_users"),
    WORKER_ACCOUNTS("العمال", "admin_tab_worker_accounts"),
    PAYMENTS("المدفوعات", "admin_tab_payments"),
    REFERRALS("الدعوات", "admin_tab_referrals"),
    PLANS("الباقات", "admin_tab_plans"),
    TRIAL("التجربة والدفع", "admin_tab_trial"),
    AUDIT("السجل", "admin_tab_audit")
}

internal fun translateAccountStatus(status: String): String = when (status.uppercase(Locale.US)) {
    AccountStatus.ACTIVE -> "نشط"
    AccountStatus.TRIAL -> "تجريبي"
    AccountStatus.GRACE_PERIOD -> "فترة سماح"
    AccountStatus.EXPIRED -> "منتهي"
    AccountStatus.SUSPENDED -> "موقوف"
    AccountStatus.BLOCKED -> "محظور"
    AccountStatus.PENDING_PAYMENT -> "بانتظار الدفع"
    else -> status
}

internal fun translatePaymentStatus(status: String): String = when (status.uppercase(Locale.US)) {
    PaymentStatus.APPROVED, PaymentStatus.PAID -> "معتمد"
    PaymentStatus.REJECTED, PaymentStatus.FAILED -> "مرفوض"
    PaymentStatus.PENDING_REVIEW, PaymentStatus.PENDING -> "بانتظار المراجعة"
    else -> status
}

internal fun translateBillingPeriod(period: String): String = when (period.uppercase(Locale.US)) {
    "MONTHLY" -> "شهري"
    "YEARLY" -> "سنوي"
    "CUSTOM" -> "مخصص"
    else -> period
}

internal fun translateActionType(actionType: String): String = when (actionType.uppercase(Locale.US)) {
    "UPDATE_USER_ACCESS" -> "تحديث صلاحية مستخدم"
    "MANUAL_ACTIVATE_SUBSCRIPTION", "MANUAL_ACTIVATE" -> "تفعيل اشتراك يدوي"
    "REVIEW_PAYMENT_APPROVE" -> "اعتماد طلب دفع"
    "REVIEW_PAYMENT_REJECT" -> "رفض طلب دفع"
    "REVIEW_PAYMENT" -> "مراجعة طلب دفع"
    "MANAGE_PLAN", "CREATE_PLAN", "UPDATE_PLAN" -> "إدارة باقة اشتراك"
    "UPDATE_TRIAL_CONFIG" -> "تحديث إعدادات التجربة والدفع"
    "SET_WORKER_SUSPENDED" -> "تحديث حالة إيقاف عامل"
    "UPDATE_USER_TIER" -> "تحديث فئة الحساب وحد العمال"
    "GRANT_REFERRAL_REWARD" -> "منح مكافأة دعوة"
    "RETRY_REWARD_SMS" -> "إعادة إرسال رسالة مكافأة"
    else -> actionType
}

@Composable
fun AdminDashboardDialog(
    account: LocalAccountEntity?,
    snapshot: AdminDashboardSnapshot?,
    isLoading: Boolean,
    errorMessage: String?,
    isOfflineError: Boolean,
    onRefresh: () -> Unit,
    onUpdateUserAccess: (
        userId: String,
        accountStatus: String,
        accessUntilMs: Long?,
        trialOperationsLimit: Int?,
        graceDays: Int,
        adminNote: String,
        reason: String,
        onSuccess: () -> Unit
    ) -> Unit,
    onManualActivate: (
        userId: String,
        planId: String?,
        customDays: Int?,
        reason: String,
        onSuccess: () -> Unit
    ) -> Unit,
    onManagePlan: (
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
        currencyName: String,
        currencySymbol: String,
        onSuccess: () -> Unit
    ) -> Unit,
    onUpdateTrialConfig: (
        trialMode: String,
        defaultTrialDays: Int,
        defaultOperationsLimit: Int,
        startTrigger: String,
        defaultGraceDays: Int,
        supportContact: String,
        adminWhatsappNumber: String,
        transferInstructions: String,
        onSuccess: () -> Unit
    ) -> Unit,
    onReviewPayment: (
        paymentId: String,
        decision: String,
        customDays: Int?,
        customExpiresAtMs: Long?,
        rejectionReason: String,
        onSuccess: () -> Unit
    ) -> Unit,
    onLoadMorePayments: () -> Unit = {},
    onLoadMoreActions: () -> Unit = {},
    onSetWorkerSuspended: (workerAccountId: String, suspend: Boolean, reason: String, onSuccess: () -> Unit) -> Unit = { _, _, _, _ -> },
    onUpdateUserTier: (userId: String, accountTier: String, maxWorkers: Int, reason: String, onSuccess: () -> Unit) -> Unit = { _, _, _, _, _ -> },
    onManagePlanExtended: ((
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
        currencyName: String,
        currencySymbol: String,
        accountTier: String,
        maxWorkers: Int,
        operationsLimit: Int?,
        features: String,
        onSuccess: () -> Unit
    ) -> Unit)? = null,
    onGrantReferralReward: (request: GrantReferralRewardRequest, onSuccess: () -> Unit) -> Unit = { _, _ -> },
    onRetryRewardSms: (smsRequestId: String, reason: String, onSuccess: () -> Unit) -> Unit = { _, _, _ -> },
    onDismiss: () -> Unit
) {
    BackHandler { onDismiss() }

    val context = LocalContext.current
    val isOnline = SyncManager.isInternetAvailable(context) && !isOfflineError
    val isAuthorizedAdmin = account?.isAdmin == true && account.isAuthenticatedUser

    var selectedTab by remember { mutableStateOf(AdminTab.USERS) }
    var editingUser by remember { mutableStateOf<AdminUserDto?>(null) }
    var editingPlan by remember { mutableStateOf<AdminPlanDto?>(null) }
    var showNewPlanModal by remember { mutableStateOf(false) }
    var reviewingPayment by remember { mutableStateOf<AdminPaymentDto?>(null) }
    var viewingReferralsForUser by remember { mutableStateOf<AdminUserDto?>(null) }
    var grantingRewardForReferral by remember { mutableStateOf<AdminReferralDto?>(null) }
    val locallyRewardedInvitedIds = remember { mutableStateListOf<String>() }

    val grantedInvitedIds = remember(snapshot?.referrals, snapshot?.adminActions, locallyRewardedInvitedIds.size) {
        val invitedIdRegex = Regex("invited_profile_id\"\\s*:\\s*\"([^\"]+)\"")
        buildSet {
            addAll(locallyRewardedInvitedIds)
            snapshot?.referrals.orEmpty()
                .filter { it.status == InviteReferralHelper.ReferralStatus.GRANTED }
                .forEach { add(it.invitedProfileId) }
            snapshot?.adminActions.orEmpty().forEach { act ->
                if (act.actionType.equals("GRANT_REFERRAL_REWARD", ignoreCase = true) ||
                    act.reason.contains("مكافأة دعوة")
                ) {
                    val match = invitedIdRegex.find(act.newValueJson)
                    match?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }
    }
    val effectiveReferrals = remember(snapshot?.referrals, snapshot?.users, grantedInvitedIds) {
        resolveEffectiveReferrals(
            serverReferrals = snapshot?.referrals.orEmpty(),
            users = snapshot?.users.orEmpty(),
            grantedInvitedIds = grantedInvitedIds
        )
    }

    LaunchedEffect(isAuthorizedAdmin) {
        if (isAuthorizedAdmin && snapshot == null) {
            onRefresh()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val isCompactHeight = maxHeight < 520.dp
            val pad = if (isCompactHeight) 8.dp else 16.dp
            val gap = if (isCompactHeight) 4.dp else 10.dp
            Surface(
                modifier = Modifier
                    .fillMaxWidth(if (isCompactHeight) 0.98f else 0.96f)
                    .fillMaxHeight(if (isCompactHeight) 0.97f else 0.92f)
                    .widthIn(max = 760.dp)
                    .testTag("admin_dashboard_dialog"),
                shape = RoundedCornerShape(24.dp),
                color = LocalAppColors.current.surface,
                border = BorderStroke(1.dp, LocalAppColors.current.border)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(pad),
                    verticalArrangement = Arrangement.spacedBy(gap)
                ) {
                    // Header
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
                            Box(
                                modifier = Modifier
                                    .size(if (isCompactHeight) 32.dp else 44.dp)
                                    .background(EmeraldGreen.copy(alpha = 0.16f), RoundedCornerShape(12.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AdminPanelSettings,
                                    contentDescription = "إدارة النظام",
                                    tint = EmeraldGreen,
                                    modifier = Modifier.size(if (isCompactHeight) 20.dp else 26.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = "إدارة النظام",
                                    style = if (isCompactHeight) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = LocalAppColors.current.text
                                )
                                Text(
                                    text = if (isOnline) "متصل بالخادم المركزي • التحكم بالصلاحيات والاشتراكات" else "لا يوجد اتصال بالإنترنت",
                                    style = if (isCompactHeight) MaterialTheme.typography.labelSmall else MaterialTheme.typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = if (isOnline) EmeraldGreen else CrimsonRed
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = onRefresh,
                                enabled = !isLoading,
                                modifier = Modifier
                                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("admin_refresh_button")
                            ) {
                                if (isLoading) {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Default.Refresh, contentDescription = "تحديث البيانات", tint = EarnedBlue)
                                }
                            }
                            TextButton(
                                onClick = onDismiss,
                                modifier = Modifier.testTag("admin_close_button")
                            ) {
                                Text("إغلاق", color = LocalAppColors.current.textSub)
                            }
                        }
                    }

                if (!isAuthorizedAdmin) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = CrimsonRed.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(Icons.Default.GppBad, contentDescription = null, tint = CrimsonRed, modifier = Modifier.size(40.dp))
                            Text(
                                text = "غير مصرح بالوصول إلى إدارة النظام",
                                fontWeight = FontWeight.Bold,
                                color = CrimsonRed,
                                style = MaterialTheme.typography.titleSmall
                            )
                            Text(
                                text = "هذا القسم متاح فقط لحسابات الأدمن المعتمدة في الخادم.",
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalAppColors.current.textSub
                            )
                        }
                    }
                    return@Column
                }

                // Offline / Error Banner
                if (!isOnline || !errorMessage.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = (if (!isOnline) AmberOrange else CrimsonRed).copy(alpha = 0.15f),
                        border = BorderStroke(1.dp, (if (!isOnline) AmberOrange else CrimsonRed).copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_status_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = if (isCompactHeight) 4.dp else 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (!isOnline) Icons.Default.WifiOff else Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = if (!isOnline) AmberOrange else CrimsonRed
                                )
                                Text(
                                    text = errorMessage ?: AppErrorFormatter.withCode(
                                        "عمليات إدارة النظام تتطلب اتصالاً نشطاً بالإنترنت.",
                                        "ADMIN-OFFLINE"
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = if (isCompactHeight) 1 else 3,
                                    overflow = TextOverflow.Ellipsis,
                                    color = LocalAppColors.current.text
                                )
                            }
                            TextButton(
                                onClick = onRefresh,
                                modifier = Modifier.testTag("admin_retry_online_button")
                            ) {
                                Text("إعادة المحاولة", color = EmeraldGreen, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                // Pending Payments Count & Urgent Alert Banner
                val pendingPayCount = snapshot?.payments?.count {
                    it.status == PaymentStatus.PENDING_REVIEW || it.status == PaymentStatus.PENDING
                } ?: 0

                if (pendingPayCount > 0) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = AmberOrange.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, AmberOrange.copy(alpha = 0.55f)),
                        onClick = { selectedTab = AdminTab.PAYMENTS },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_pending_alert_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.NotificationsActive, contentDescription = null, tint = AmberOrange, modifier = Modifier.size(18.dp))
                                Text(
                                    text = "يوجد $pendingPayCount طلب اشتراك بانتظار مراجعتك",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = LocalAppColors.current.text
                                )
                            }
                            Text(
                                text = "مراجعة الآن",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = AmberOrange
                            )
                        }
                    }
                }

                // Stats Bar (includes admin_collection_card as first card so it stays composed without shrinking vertical list space)
                snapshot?.let { snap ->
                    AdminStatsStrip(snap, compact = isCompactHeight)
                }

                // Navigation Tabs
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_tabs_row")
                ) {
                    items(AdminTab.entries) { tab ->
                        val isPaymentsWithBadge = tab == AdminTab.PAYMENTS && pendingPayCount > 0
                        val label = if (isPaymentsWithBadge) {
                            "${tab.title} ($pendingPayCount)"
                        } else {
                            tab.title
                        }
                        val tabIcon = when (tab) {
                            AdminTab.USERS -> Icons.Default.People
                            AdminTab.WORKER_ACCOUNTS -> Icons.Default.Badge
                            AdminTab.PAYMENTS -> Icons.Default.Payments
                            AdminTab.REFERRALS -> Icons.Default.CardGiftcard
                            AdminTab.PLANS -> Icons.Default.WorkspacePremium
                            AdminTab.TRIAL -> Icons.Default.Tune
                            AdminTab.AUDIT -> Icons.Default.History
                        }
                        val colors = LocalAppColors.current
                        FilterChip(
                            selected = selectedTab == tab,
                            onClick = { selectedTab = tab },
                            leadingIcon = {
                                Icon(
                                    imageVector = tabIcon,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = when {
                                        selectedTab == tab -> EmeraldGreen
                                        isPaymentsWithBadge -> AmberOrange
                                        else -> colors.textSub
                                    }
                                )
                            },
                            label = {
                                Text(
                                    text = label,
                                    fontWeight = if (selectedTab == tab || isPaymentsWithBadge) FontWeight.Bold else FontWeight.Medium
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = colors.bg,
                                labelColor = if (isPaymentsWithBadge) AmberOrange else colors.textSub,
                                selectedContainerColor = EmeraldGreen.copy(alpha = 0.22f),
                                selectedLabelColor = EmeraldGreen
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selectedTab == tab,
                                borderColor = colors.border,
                                selectedBorderColor = EmeraldGreen.copy(alpha = 0.7f)
                            ),
                            modifier = Modifier.testTag(tab.tag)
                        )
                    }
                }

                // Content Body
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) {
                    if (snapshot == null && isLoading) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(color = EmeraldGreen)
                                Text("جاري تحميل بيانات الإدارة من الخادم...", color = LocalAppColors.current.textMuted)
                            }
                        }
                    } else if (snapshot == null) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Button(
                                onClick = onRefresh,
                                colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Text("تحميل لوحة الإدارة")
                            }
                        }
                    } else {
                        when (selectedTab) {
                            AdminTab.USERS -> AdminUsersTab(
                                users = snapshot.users,
                                isBusy = isLoading,
                                isOnline = isOnline,
                                onManageUser = { editingUser = it },
                                onQuickStatusChange = { user, targetStatus, reason ->
                                    val targetAccessMs = if (targetStatus == AccountStatus.EXPIRED) {
                                        System.currentTimeMillis() - 1000L
                                    } else {
                                        user.accessUntilMs ?: (System.currentTimeMillis() + 15L * 86_400_000L)
                                    }
                                    onUpdateUserAccess(
                                        user.id,
                                        targetStatus,
                                        targetAccessMs,
                                        if (targetStatus == AccountStatus.EXPIRED) 0 else user.trialOperationsLimit,
                                        if (targetStatus == AccountStatus.EXPIRED) 0 else user.graceDays,
                                        user.adminNote,
                                        reason
                                    ) {}
                                },
                                onQuickActivate = { user, days ->
                                    onManualActivate(
                                        user.id,
                                        null,
                                        days,
                                        "تفعيل يدوي سريع ($days يوم)"
                                    ) {}
                                },
                                grantedInvitedIds = grantedInvitedIds,
                                onRewardReferrer = { referrer, invitedUser ->
                                    if (invitedUser.id !in grantedInvitedIds && referrer.id != invitedUser.id) {
                                        val existingRef = effectiveReferrals.firstOrNull { it.invitedProfileId == invitedUser.id }
                                        grantingRewardForReferral = existingRef ?: AdminReferralDto(
                                            id = "derived_${invitedUser.id}",
                                            referrerProfileId = referrer.id,
                                            referrerName = InviteReferralHelper.cleanDisplayName(referrer.displayName).ifBlank { "الداعي" },
                                            referrerEmail = InviteReferralHelper.sanitizeRealEmail(referrer.email),
                                            referrerPhone = referrer.phone,
                                            invitedProfileId = invitedUser.id,
                                            invitedName = InviteReferralHelper.cleanDisplayName(invitedUser.displayName).ifBlank { "مستخدم جديد" },
                                            invitedEmail = InviteReferralHelper.sanitizeRealEmail(invitedUser.email),
                                            invitedPhone = invitedUser.phone,
                                            invitedStatus = invitedUser.accountStatus,
                                            invitedTier = invitedUser.accountTier,
                                            invitedAccessUntilMs = invitedUser.accessUntilMs,
                                            invitedCreatedAtMs = invitedUser.createdAtMs,
                                            invitedPlanName = invitedUser.latestPlanName,
                                            inviteCode = referrer.localUserId.takeIf { it.isNotBlank() }?.let(InviteReferralHelper::codeForUser).orEmpty(),
                                            status = InviteReferralHelper.ReferralStatus.PENDING,
                                            rewardDays = 0,
                                            rewardTarget = InviteReferralHelper.RewardTarget.REFERRER,
                                            createdAtMs = invitedUser.createdAtMs
                                        )
                                    }
                                },
                                onViewUserReferrals = { user ->
                                    viewingReferralsForUser = user
                                }
                            )
                            AdminTab.WORKER_ACCOUNTS -> AdminWorkerAccountsTab(
                                workerAccounts = snapshot.workerAccounts,
                                isBusy = isLoading,
                                isOnline = isOnline,
                                onSetWorkerSuspended = { workerAccountId, suspend, reason ->
                                    onSetWorkerSuspended(workerAccountId, suspend, reason) {}
                                }
                            )
                            AdminTab.PAYMENTS -> AdminPaymentsTab(
                                payments = snapshot.payments,
                                totalCount = snapshot.paymentsTotal.coerceAtLeast(snapshot.payments.size),
                                isLoading = isLoading,
                                onLoadMore = onLoadMorePayments,
                                onOpenReview = { reviewingPayment = it }
                            )
                            AdminTab.REFERRALS -> AdminReferralsTab(
                                referrals = effectiveReferrals,
                                isBusy = isLoading,
                                isOnline = isOnline,
                                onGrantReward = { ref ->
                                    if (ref.invitedProfileId !in grantedInvitedIds && ref.referrerProfileId != ref.invitedProfileId) {
                                        grantingRewardForReferral = ref
                                    }
                                },
                                onRetryRewardSms = { smsId, reason ->
                                    onRetryRewardSms(smsId, reason) {}
                                },
                                onViewReferrerInvites = { referrerId ->
                                    viewingReferralsForUser = snapshot.users.firstOrNull { it.id == referrerId }
                                }
                            )
                            AdminTab.PLANS -> AdminPlansTab(
                                plans = snapshot.plans,
                                isBusy = isLoading,
                                isOnline = isOnline,
                                onAddPlan = { showNewPlanModal = true },
                                onEditPlan = { editingPlan = it },
                                onTogglePlanActive = { plan, nextActive ->
                                    if (onManagePlanExtended != null) {
                                        onManagePlanExtended(
                                            plan.id,
                                            plan.code,
                                            plan.name,
                                            plan.description,
                                            plan.billingPeriod,
                                            plan.price,
                                            plan.currency,
                                            plan.durationDays,
                                            plan.discountPercent,
                                            nextActive,
                                            plan.currencyName,
                                            plan.currencySymbol,
                                            plan.accountTier,
                                            plan.maxWorkers,
                                            plan.operationsLimit,
                                            plan.features
                                        ) {}
                                    } else {
                                        onManagePlan(
                                            plan.id,
                                            plan.code,
                                            plan.name,
                                            plan.description,
                                            plan.billingPeriod,
                                            plan.price,
                                            plan.currency,
                                            plan.durationDays,
                                            plan.discountPercent,
                                            nextActive,
                                            plan.currencyName,
                                            plan.currencySymbol
                                        ) {}
                                    }
                                }
                            )
                            AdminTab.TRIAL -> AdminTrialConfigTab(
                                config = snapshot.trialConfig,
                                isBusy = isLoading,
                                isOnline = isOnline,
                                onSaveConfig = { mode, days, ops, trigger, grace, support, wa, instructions ->
                                    onUpdateTrialConfig(
                                        mode, days, ops, trigger, grace, support, wa, instructions
                                    ) {}
                                }
                            )
                            AdminTab.AUDIT -> AdminAuditTab(
                                actions = snapshot.adminActions,
                                totalCount = snapshot.actionsTotal.coerceAtLeast(snapshot.adminActions.size),
                                isLoading = isLoading,
                                onLoadMore = onLoadMoreActions
                            )
                        }
                    }
                }
            }
            }
        }
    }

    editingUser?.let { target ->
        AdminUserManageModal(
            user = target,
            plans = snapshot?.plans.orEmpty(),
            isBusy = isLoading,
            isOnline = isOnline,
            onUpdateUserAccess = { uid, st, until, ops, grace, note, rsn ->
                onUpdateUserAccess(uid, st, until, ops, grace, note, rsn) {
                    editingUser = null
                }
            },
            onManualActivate = { uid, planId, days, rsn ->
                onManualActivate(uid, planId, days, rsn) {
                    editingUser = null
                }
            },
            onUpdateUserTier = { uid, tier, maxW, rsn ->
                onUpdateUserTier(uid, tier, maxW, rsn) {
                    editingUser = null
                }
            },
            onDismiss = { editingUser = null }
        )
    }

    if (showNewPlanModal || editingPlan != null) {
        AdminPlanEditorModal(
            existingPlan = editingPlan,
            isBusy = isLoading,
            isOnline = isOnline,
            onSavePlan = { id, code, name, desc, period, price, curr, days, disc, active, currName, currSymbol ->
                onManagePlan(id, code, name, desc, period, price, curr, days, disc, active, currName, currSymbol) {
                    showNewPlanModal = false
                    editingPlan = null
                }
            },
            onSavePlanExtended = if (onManagePlanExtended != null) {
                { id, code, name, desc, period, price, curr, days, disc, active, currName, currSymbol, tier, maxW, opsLim, feats ->
                    onManagePlanExtended(id, code, name, desc, period, price, curr, days, disc, active, currName, currSymbol, tier, maxW, opsLim, feats) {
                        showNewPlanModal = false
                        editingPlan = null
                    }
                }
            } else null,
            onDismiss = {
                showNewPlanModal = false
                editingPlan = null
            }
        )
    }

    reviewingPayment?.let { pay ->
        AdminPaymentReviewModal(
            payment = pay,
            isBusy = isLoading,
            isOnline = isOnline,
            onReviewDecision = { pid, decision, days, exp, reason ->
                onReviewPayment(pid, decision, days, exp, reason) {
                    reviewingPayment = null
                }
            },
            onDismiss = { reviewingPayment = null }
        )
    }

    viewingReferralsForUser?.let { referrerUser ->
        val userReferrals = remember(effectiveReferrals, referrerUser.id) {
            effectiveReferrals.filter { it.referrerProfileId == referrerUser.id }
        }
        AdminUserReferralsModal(
            referrer = referrerUser,
            referrals = userReferrals,
            isBusy = isLoading,
            isOnline = isOnline,
            onOpenGrantReward = { ref ->
                if (ref.invitedProfileId !in grantedInvitedIds && ref.referrerProfileId != ref.invitedProfileId) {
                    grantingRewardForReferral = ref
                }
            },
            onRetryRewardSms = { smsId, reason ->
                onRetryRewardSms(smsId, reason) {}
            },
            onDismiss = { viewingReferralsForUser = null }
        )
    }

    grantingRewardForReferral?.let { targetRef ->
        AdminGrantRewardModal(
            referral = targetRef,
            plans = snapshot?.plans.orEmpty(),
            isBusy = isLoading,
            isOnline = isOnline,
            onConfirmGrant = { req ->
                if (req.invitedProfileId !in grantedInvitedIds) {
                    onGrantReferralReward(req) {
                        locallyRewardedInvitedIds.add(req.invitedProfileId)
                        grantingRewardForReferral = null
                    }
                }
            },
            onDismiss = { grantingRewardForReferral = null }
        )
    }
}

@Composable
private fun AdminStatsStrip(snapshot: AdminDashboardSnapshot, compact: Boolean = false) {
    val users = snapshot.users
    val activeCount = users.count { it.accountStatus == AccountStatus.ACTIVE }
    val trialCount = users.count { it.accountStatus == AccountStatus.TRIAL }
    val restrictedCount = users.count {
        it.accountStatus == AccountStatus.EXPIRED ||
            it.accountStatus == AccountStatus.SUSPENDED ||
            it.accountStatus == AccountStatus.BLOCKED
    }
    val activeWorkersCount = snapshot.workerAccounts.count { !it.isDeleted && !it.isArchived }
    val approvedPaymentsFallback = snapshot.payments.count {
        it.status == PaymentStatus.APPROVED || it.status == PaymentStatus.PAID
    }
    val approvedCount = maxOf(snapshot.approvedPaymentsCount, approvedPaymentsFallback)
    val pendingRev = snapshot.payments.count {
        it.status == PaymentStatus.PENDING_REVIEW || it.status == PaymentStatus.PENDING
    }
    val revenueByCurrency = if (snapshot.revenueByCurrency.isNotEmpty()) {
        snapshot.revenueByCurrency
    } else {
        snapshot.payments
            .filter { it.status == PaymentStatus.APPROVED || it.status == PaymentStatus.PAID }
            .groupBy { MoneyUtils.normalizePlanCurrency(it.currency) }
            .mapValues { (_, items) -> MoneyUtils.roundMoney2(items.sumOf { it.amount }) }
    }
    val revenueSummaryText = if (revenueByCurrency.isEmpty()) {
        MoneyUtils.formatMoney2(0.0, MoneyUtils.DEFAULT_CURRENCY_CODE)
    } else {
        revenueByCurrency.entries
            .sortedBy { it.key }
            .joinToString(" • ") { (curr, total) -> MoneyUtils.formatMoney2(total, curr) }
    }

    val cards = listOf(
        Triple("إجمالي المستخدمين", "${users.size}", EarnedBlue),
        Triple("العمال النشطون", "$activeWorkersCount", EmeraldGreen),
        Triple("مشترك نشط", "$activeCount", EmeraldGreen),
        Triple("فترة مجانية", "$trialCount", EarnedBlue),
        Triple("بانتظار المراجعة", "$pendingRev", AmberOrange),
        Triple("موقوف/محظور/منتهي", "$restrictedCount", CrimsonRed)
    )

    if (compact) {
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.testTag("admin_stats_strip")
        ) {
            item(key = "collection_summary") {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = EmeraldGreen.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.45f)),
                    modifier = Modifier.testTag("admin_collection_card")
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        Text("واجهة التحصيل المالي", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = EmeraldGreen)
                        Text("الحسابات/المدفوعات المعتمدة: $approvedCount", style = MaterialTheme.typography.labelSmall, color = LocalAppColors.current.text)
                        Text(
                            revenueSummaryText,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            color = EmeraldGreen
                        )
                    }
                }
            }
            items(cards) { (title, value, color) ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = LocalAppColors.current.bg,
                    border = BorderStroke(1.dp, color.copy(alpha = 0.35f))
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(1.dp)
                    ) {
                        Text(title, style = MaterialTheme.typography.labelSmall, color = LocalAppColors.current.textMuted)
                        Text(
                            value,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = color
                        )
                    }
                }
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("admin_stats_strip"),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = EmeraldGreen.copy(alpha = 0.10f),
                border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_collection_card")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                        Text("واجهة التحصيل المالي", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = EmeraldGreen)
                        Text("الحسابات/المدفوعات المعتمدة: $approvedCount", style = MaterialTheme.typography.labelSmall, color = LocalAppColors.current.textSub)
                    }
                    Text(
                        revenueSummaryText,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.ExtraBold,
                        color = EmeraldGreen
                    )
                }
            }

            cards.chunked(3).forEach { rowCards ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowCards.forEach { (title, value, color) ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = LocalAppColors.current.bg,
                            border = BorderStroke(1.dp, color.copy(alpha = 0.35f)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = LocalAppColors.current.textMuted
                                )
                                Text(
                                    text = value,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = color
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun userPriorityRank(user: AdminUserDto, nowMs: Long): Int {
    val soonMs = 3L * 86_400_000L
    val isExpiringSoon = (user.accountStatus == AccountStatus.ACTIVE || user.accountStatus == AccountStatus.TRIAL) &&
        user.accessUntilMs != null && user.accessUntilMs > nowMs && (user.accessUntilMs - nowMs) <= soonMs
    return when {
        user.accountStatus == AccountStatus.PENDING_PAYMENT -> 0
        isExpiringSoon -> 1
        user.accountStatus == AccountStatus.EXPIRED -> 2
        user.accountStatus == AccountStatus.GRACE_PERIOD -> 3
        user.accountStatus == AccountStatus.SUSPENDED || user.accountStatus == AccountStatus.BLOCKED -> 4
        user.accountStatus == AccountStatus.ACTIVE -> 5
        else -> 6
    }
}

@Composable
private fun AdminUsersTab(
    users: List<AdminUserDto>,
    isBusy: Boolean,
    isOnline: Boolean,
    onManageUser: (AdminUserDto) -> Unit,
    onQuickStatusChange: (AdminUserDto, String, String) -> Unit,
    onQuickActivate: (AdminUserDto, Int) -> Unit,
    grantedInvitedIds: Set<String> = emptySet(),
    onRewardReferrer: (referrer: AdminUserDto, invitedUser: AdminUserDto) -> Unit = { _, _ -> },
    onViewUserReferrals: (referrer: AdminUserDto) -> Unit = {}
) {
    val dayFmt = remember { SimpleDateFormat("yyyy/MM/dd", Locale.US) }
    var query by remember { mutableStateOf("") }
    var filterStatus by remember { mutableStateOf("ALL") }
    var pendingQuickAction by remember { mutableStateOf<Triple<AdminUserDto, String, String>?>(null) }
    val nowMs = remember { System.currentTimeMillis() }

    val usersByInviteCode = remember(users) {
        users.mapNotNull { u ->
            u.localUserId.takeIf { it.isNotBlank() }?.let { InviteReferralHelper.codeForUser(it) to u }
        }.toMap()
    }
    val invitedCountsByUserId = remember(users, usersByInviteCode) {
        val counts = mutableMapOf<String, Int>()
        users.forEach { u ->
            val refCode = InviteReferralHelper.extractReferredByCode(u.displayName)
            val referrer: AdminUserDto? = refCode?.let { usersByInviteCode[it] }
            if (referrer != null && referrer.id != u.id) {
                counts[referrer.id] = (counts[referrer.id] ?: 0) + 1
            }
        }
        counts
    }

    val filtered = remember(users, query, filterStatus) {
        val q = query.trim().lowercase()
        users.filter { u ->
            if (filterStatus == "EXPIRING_SOON") {
                val until = u.accessUntilMs ?: return@filter false
                if (until <= nowMs || (until - nowMs) > 3L * 86_400_000L) return@filter false
            } else if (filterStatus != "ALL" && u.accountStatus != filterStatus) {
                return@filter false
            }
            if (q.isBlank()) return@filter true
            val inviteCode = if (u.localUserId.isNotBlank()) InviteReferralHelper.codeForUser(u.localUserId).lowercase() else ""
            u.displayName.lowercase().contains(q) ||
                u.email.lowercase().contains(q) ||
                u.phone.lowercase().contains(q) ||
                u.localUserId.lowercase().contains(q) ||
                inviteCode.contains(q)
        }.sortedWith(compareBy<AdminUserDto> { userPriorityRank(it, nowMs) }.thenByDescending { it.lastSyncAtMs ?: it.createdAtMs ?: 0L })
    }

    val statusFilters = listOf(
        "ALL" to "الكل",
        AccountStatus.PENDING_PAYMENT to "قيد المراجعة",
        "EXPIRING_SOON" to "قارب الانتهاء",
        AccountStatus.EXPIRED to "منتهي",
        AccountStatus.SUSPENDED to "موقوف",
        AccountStatus.BLOCKED to "محظور",
        AccountStatus.ACTIVE to "نشط",
        AccountStatus.TRIAL to "تجريبي",
        AccountStatus.GRACE_PERIOD to "سماح"
    )

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("ابحث بالاسم، الهاتف، البريد، المعرف أو كود الدعوة...") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = if (query.isNotBlank()) {
                {
                    IconButton(
                        onClick = { query = "" },
                        modifier = Modifier.testTag("admin_users_search_clear")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "مسح البحث")
                    }
                }
            } else null,
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("admin_users_search")
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "عرض ${filtered.size} من ${users.size} مستخدم",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = LocalAppColors.current.textMuted,
                modifier = Modifier.testTag("admin_users_result_count")
            )
            if (filterStatus != "ALL" || query.isNotBlank()) {
                TextButton(
                    onClick = {
                        query = ""
                        filterStatus = "ALL"
                    },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("إعادة ضبط الفلتر", style = MaterialTheme.typography.labelSmall, color = EarnedBlue)
                }
            }
        }

        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(statusFilters) { (code, label) ->
                val colors = LocalAppColors.current
                FilterChip(
                    selected = filterStatus == code,
                    onClick = { filterStatus = code },
                    label = { Text(label) },
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = colors.bg,
                        labelColor = colors.textSub,
                        selectedContainerColor = EmeraldGreen.copy(alpha = 0.22f),
                        selectedLabelColor = EmeraldGreen
                    )
                )
            }
        }

        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("لا يوجد مستخدمون مطابقون للبحث", color = LocalAppColors.current.textMuted)
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("admin_users_list"),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(filtered, key = { it.id }) { user ->
                    val badgeColor = when (user.accountStatus) {
                        AccountStatus.ACTIVE -> EmeraldGreen
                        AccountStatus.TRIAL -> EarnedBlue
                        AccountStatus.GRACE_PERIOD, AccountStatus.PENDING_PAYMENT -> AmberOrange
                        else -> CrimsonRed
                    }
                    val cleanName = InviteReferralHelper.cleanDisplayName(user.displayName).ifBlank { "بدون اسم" }
                    val refCodeDisplay = InviteReferralHelper.extractReferredByCode(user.displayName)
                    val referrer: AdminUserDto? = refCodeDisplay?.let { usersByInviteCode[it] }
                    val myCode = user.localUserId.takeIf { it.isNotBlank() }?.let { InviteReferralHelper.codeForUser(it) }
                    val invitedCount = invitedCountsByUserId[user.id] ?: 0
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = LocalAppColors.current.bg,
                        border = BorderStroke(1.dp, LocalAppColors.current.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_user_card_${user.id}")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = cleanName,
                                        fontWeight = FontWeight.Bold,
                                        color = LocalAppColors.current.text
                                    )
                                    val realEmail = InviteReferralHelper.sanitizeRealEmail(user.email)
                                    if (user.phone.isNotBlank()) {
                                        PhoneWithCarrierBadge(
                                            rawPhone = user.phone,
                                            textStyle = MaterialTheme.typography.bodySmall,
                                            textColor = LocalAppColors.current.textMuted,
                                            compact = true
                                        )
                                    }
                                    if (realEmail.isNotBlank()) {
                                        Text(
                                            text = realEmail,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = LocalAppColors.current.textMuted
                                        )
                                    } else if (user.phone.isBlank()) {
                                        Text(
                                            text = user.localUserId.take(16),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = LocalAppColors.current.textMuted
                                        )
                                    }
                                }
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = badgeColor.copy(alpha = 0.16f)
                                ) {
                                    Text(
                                        text = translateAccountStatus(user.accountStatus),
                                        color = badgeColor,
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                val opsText = "${user.trialOperationsUsed} / ${user.trialOperationsLimit?.toString() ?: "∞"}"
                                Text(
                                    text = "العمليات: $opsText • الأجهزة: ${user.devices.size}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LocalAppColors.current.textSub
                                )
                                Text(
                                    text = "حتى: ${user.accessUntilMs?.let { dayFmt.format(Date(it)) } ?: "—"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LocalAppColors.current.textSub
                                )
                            }

                            if (user.trialStartedAtMs != null || user.trialEndsAtMs != null) {
                                val tStart = user.trialStartedAtMs?.let { dayFmt.format(Date(it)) } ?: "—"
                                val tEnd = user.trialEndsAtMs?.let { dayFmt.format(Date(it)) } ?: "—"
                                Text(
                                    text = "التجربة: من $tStart إلى $tEnd",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LocalAppColors.current.textMuted
                                )
                            }

                            if (user.devices.isNotEmpty()) {
                                val deviceSummary = user.devices.take(2).joinToString(" | ") { d ->
                                    val model = d.deviceModel.ifBlank { d.deviceId.take(10) }
                                    val os = d.osVersion.takeIf { it.isNotBlank() }?.let { " (Android $it)" }.orEmpty()
                                    "$model$os"
                                }
                                Text(
                                    text = "📱 $deviceSummary",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LocalAppColors.current.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            val isEnt = user.accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)
                            val tierLabel = if (isEnt) "مؤسسة (${user.maxWorkers} عمال)" else "فردي (عامل واحد)"
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = (if (isEnt) EarnedBlue else EmeraldGreen).copy(alpha = 0.14f)
                                ) {
                                    Text(
                                        text = tierLabel,
                                        color = if (isEnt) EarnedBlue else EmeraldGreen,
                                        fontWeight = FontWeight.SemiBold,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = LocalAppColors.current.surface
                                ) {
                                    Text(
                                        text = "العمال: ${user.workersCount}/${user.maxWorkers}",
                                        color = LocalAppColors.current.text,
                                        fontWeight = FontWeight.SemiBold,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                                if (invitedCount > 0) {
                                    Surface(
                                        shape = RoundedCornerShape(999.dp),
                                        color = AmberOrange.copy(alpha = 0.16f),
                                        onClick = { onViewUserReferrals(user) },
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("admin_view_user_referrals_${user.id}")
                                    ) {
                                        Text(
                                            text = "عرض الدعوات ($invitedCount)",
                                            color = AmberOrange,
                                            fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }

                            if (!myCode.isNullOrBlank()) {
                                Text(
                                    text = "كود الدعوة: $myCode",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LocalAppColors.current.textMuted
                                )
                            }

                            if (!refCodeDisplay.isNullOrBlank()) {
                                val referrerName = referrer?.let { refUser ->
                                    InviteReferralHelper.cleanDisplayName(refUser.displayName)
                                        .ifBlank { refUser.phone.ifBlank { refUser.email.ifBlank { refCodeDisplay } } }
                                }
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = EarnedBlue.copy(alpha = 0.10f),
                                    border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.35f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("admin_user_referral_badge_${user.id}")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = if (referrerName != null) {
                                                "🎁 دُعي بواسطة: $referrerName ($refCodeDisplay)"
                                            } else {
                                                "🎁 سجل بكود الدعوة: $refCodeDisplay"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = EarnedBlue,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (referrer != null && referrer.id != user.id) {
                                            if (user.id in grantedInvitedIds) {
                                                Surface(
                                                    shape = RoundedCornerShape(8.dp),
                                                    color = EmeraldGreen.copy(alpha = 0.14f),
                                                    modifier = Modifier.testTag("admin_reward_granted_${user.id}")
                                                ) {
                                                    Text(
                                                        text = "تم منح المكافأة ✓",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        color = EmeraldGreen,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                    )
                                                }
                                            } else {
                                                TextButton(
                                                    onClick = { onRewardReferrer(referrer, user) },
                                                    enabled = !isBusy && isOnline,
                                                    modifier = Modifier
                                                        .heightIn(min = 48.dp)
                                                        .testTag("admin_reward_referrer_${user.id}")
                                                ) {
                                                    Text(
                                                        text = "منح مكافأة",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        color = EmeraldGreen
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            if (user.lastBackupAtMs != null || user.lastBackupStatus.isNotBlank()) {
                                val backupDate = user.lastBackupAtMs?.let { dayFmt.format(Date(it)) } ?: "—"
                                Text(
                                    text = "النسخ السحابي: ${user.lastBackupStatus.ifBlank { "مكتمل" }} ($backupDate)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LocalAppColors.current.textMuted
                                )
                            }

                            if (user.adminNote.isNotBlank()) {
                                Text(
                                    text = "ملاحظة: ${user.adminNote}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = AmberOrange
                                )
                            }

                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                item {
                                    FilledTonalButton(
                                        onClick = { onManageUser(user) },
                                        enabled = !isBusy && isOnline,
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Text("إدارة كاملة")
                                    }
                                }
                                item {
                                    OutlinedButton(
                                        onClick = { onQuickActivate(user, 30) },
                                        enabled = !isBusy && isOnline,
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Text("تفعيل شهر", color = EmeraldGreen)
                                    }
                                }
                                item {
                                    OutlinedButton(
                                        onClick = { onQuickActivate(user, 365) },
                                        enabled = !isBusy && isOnline,
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Text("تفعيل سنة", color = EarnedBlue)
                                    }
                                }
                                if (user.accountStatus == AccountStatus.SUSPENDED || user.accountStatus == AccountStatus.BLOCKED) {
                                    item {
                                        OutlinedButton(
                                            onClick = { onQuickStatusChange(user, AccountStatus.ACTIVE, "فتح الحساب من الإدارة") },
                                            enabled = !isBusy && isOnline,
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) {
                                            Text("فتح", color = EmeraldGreen)
                                        }
                                    }
                                } else {
                                    item {
                                        OutlinedButton(
                                            onClick = {
                                                pendingQuickAction = Triple(user, AccountStatus.SUSPENDED, "إيقاف مؤقت من الإدارة")
                                            },
                                            enabled = !isBusy && isOnline,
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) {
                                            Text("إيقاف", color = AmberOrange)
                                        }
                                    }
                                    item {
                                        OutlinedButton(
                                            onClick = {
                                                pendingQuickAction = Triple(user, AccountStatus.BLOCKED, "حظر الحساب من الإدارة")
                                            },
                                            enabled = !isBusy && isOnline,
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) {
                                            Text("حظر", color = CrimsonRed)
                                        }
                                    }
                                }
                                if (user.accountStatus != AccountStatus.EXPIRED) {
                                    item {
                                        OutlinedButton(
                                            onClick = {
                                                pendingQuickAction = Triple(user, AccountStatus.EXPIRED, "إلغاء الترخيص من الإدارة")
                                            },
                                            enabled = !isBusy && isOnline,
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("admin_quick_revoke_${user.id}")
                                        ) {
                                            Text("إلغاء الترخيص", color = CrimsonRed)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                item(key = "admin_users_profiles_notice") {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = EarnedBlue.copy(alpha = 0.08f),
                        border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.25f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_users_profiles_notice")
                    ) {
                        Text(
                            text = "مستخدمو التطبيق المستقلون (profiles): أصحاب الحسابات والاشتراكات المستقلة. حسابات العمال التابعة لهم معروضة في تبويب «حسابات العمال داخل المستخدمين» ولا يُنشأ لهم مستخدمون مستقلون تلقائياً.",
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalAppColors.current.textSub,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }
    }

    pendingQuickAction?.let { (targetUser, targetStatus, reason) ->
        val colors = LocalAppColors.current
        val displayName = InviteReferralHelper.cleanDisplayName(targetUser.displayName)
            .ifBlank { targetUser.phone.ifBlank { targetUser.email.ifBlank { targetUser.id.take(8) } } }
        val actionTitle = when (targetStatus) {
            AccountStatus.SUSPENDED -> "تأكيد إيقاف الحساب"
            AccountStatus.BLOCKED -> "تأكيد حظر الحساب"
            AccountStatus.EXPIRED -> "تأكيد إلغاء الترخيص"
            else -> "تأكيد تغيير حالة الحساب"
        }
        val actionBody = when (targetStatus) {
            AccountStatus.SUSPENDED -> "هل تريد بالتأكيد إيقاف حساب «$displayName» مؤقتاً؟ لن يتمكن المستخدم من المزامنة أو التعديل حتى إعادة فتح الحساب."
            AccountStatus.BLOCKED -> "هل تريد بالتأكيد حظر حساب «$displayName»؟ هذا إجراء حساس يمنع المستخدم من الوصول إلى الخدمات السحابية."
            AccountStatus.EXPIRED -> "هل تريد بالتأكيد إلغاء ترخيص «$displayName» وجعل اشتراكه منتهياً الآن؟"
            else -> "هل تريد تنفيذ هذا الإجراء على حساب «$displayName»؟"
        }
        val confirmAccent = if (targetStatus == AccountStatus.SUSPENDED) AmberOrange else CrimsonRed

        AlertDialog(
            onDismissRequest = { pendingQuickAction = null },
            containerColor = colors.surface,
            titleContentColor = colors.text,
            textContentColor = colors.textSub,
            icon = {
                Icon(Icons.Default.Warning, contentDescription = null, tint = confirmAccent)
            },
            title = {
                Text(actionTitle, fontWeight = FontWeight.Bold)
            },
            text = {
                Text(actionBody)
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingQuickAction = null
                        onQuickStatusChange(targetUser, targetStatus, reason)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = confirmAccent),
                    modifier = Modifier.testTag("admin_confirm_quick_action_button")
                ) {
                    Text("نعم، تنفيذ الإجراء", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingQuickAction = null }) {
                    Text("إلغاء", color = colors.textSub)
                }
            }
        )
    }
}

@Composable
private fun AdminPaymentsTab(
    payments: List<AdminPaymentDto>,
    totalCount: Int = payments.size,
    isLoading: Boolean = false,
    onLoadMore: () -> Unit = {},
    onOpenReview: (AdminPaymentDto) -> Unit
) {
    val dateFmt = remember { SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US) }
    var filter by remember { mutableStateOf("ALL") }

    val filtered = remember(payments, filter) {
        when (filter) {
            "PENDING" -> payments.filter { it.status == PaymentStatus.PENDING_REVIEW || it.status == PaymentStatus.PENDING }
            "APPROVED" -> payments.filter { it.status == PaymentStatus.APPROVED || it.status == PaymentStatus.PAID }
            "REJECTED" -> payments.filter { it.status == PaymentStatus.REJECTED || it.status == PaymentStatus.FAILED }
            else -> payments
        }
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(listOf("ALL" to "الكل", "PENDING" to "بانتظار المراجعة", "APPROVED" to "معتمد", "REJECTED" to "مرفوض")) { (k, label) ->
                FilterChip(selected = filter == k, onClick = { filter = k }, label = { Text(label) })
            }
        }

        if (filtered.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("لا توجد طلبات دفع مطابقة", color = LocalAppColors.current.textMuted)
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("admin_payments_list"),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(filtered, key = { it.id }) { pay ->
                    val statusColor = when (pay.status) {
                        PaymentStatus.APPROVED, PaymentStatus.PAID -> EmeraldGreen
                        PaymentStatus.REJECTED, PaymentStatus.FAILED -> CrimsonRed
                        else -> AmberOrange
                    }
                    val isPendingReview = pay.status == PaymentStatus.PENDING_REVIEW || pay.status == PaymentStatus.PENDING
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = LocalAppColors.current.bg,
                        border = BorderStroke(1.dp, LocalAppColors.current.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_payment_card_${pay.id}")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    val cleanPayUser = InviteReferralHelper.cleanDisplayName(pay.userName)
                                    Text(
                                        text = cleanPayUser.ifBlank { pay.userPhone.ifBlank { pay.userEmail.ifBlank { "مستخدم" } } },
                                        fontWeight = FontWeight.Bold,
                                        color = LocalAppColors.current.text
                                    )
                                    if (pay.userPhone.isNotBlank()) {
                                        PhoneWithCarrierBadge(
                                            rawPhone = pay.userPhone,
                                            textStyle = MaterialTheme.typography.labelSmall,
                                            textColor = LocalAppColors.current.textMuted,
                                            compact = true
                                        )
                                    }
                                    Text(
                                        text = "${pay.planName.ifBlank { translateBillingPeriod(pay.billingPeriod) }} • ${MoneyUtils.formatPlanDisplayPrice(pay.amount, pay.currency, pay.currencyName, pay.currencySymbol)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = EmeraldGreen,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                                Surface(shape = RoundedCornerShape(999.dp), color = statusColor.copy(alpha = 0.16f)) {
                                    Text(
                                        text = translatePaymentStatus(pay.status),
                                        color = statusColor,
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            Text(
                                text = "رقم الحوالة: ${pay.transferReference.ifBlank { "—" }} • التاريخ: ${pay.createdAtMs?.let { dateFmt.format(Date(it)) } ?: "—"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalAppColors.current.textSub
                            )
                            if (pay.userNote.isNotBlank()) {
                                Text("ملاحظة: ${pay.userNote}", style = MaterialTheme.typography.labelSmall, color = LocalAppColors.current.textMuted)
                            }
                            if (pay.adminRejectionReason.isNotBlank()) {
                                Text("سبب الرفض: ${pay.adminRejectionReason}", style = MaterialTheme.typography.labelSmall, color = CrimsonRed)
                            }

                            if (isPendingReview) {
                                Button(
                                    onClick = { onOpenReview(pay) },
                                    colors = ButtonDefaults.buttonColors(containerColor = EarnedBlue),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("admin_open_review_btn_${pay.id}")
                                ) {
                                    Text("مراجعة / اتخاذ قرار", color = Color.White, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                if (payments.size < totalCount) {
                    item {
                        OutlinedButton(
                            onClick = onLoadMore,
                            enabled = !isLoading,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("admin_load_more_payments")
                        ) {
                            Text("عرض المزيد (${payments.size} / $totalCount)", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminPlansTab(
    plans: List<AdminPlanDto>,
    isBusy: Boolean,
    isOnline: Boolean,
    onAddPlan: () -> Unit,
    onEditPlan: (AdminPlanDto) -> Unit,
    onTogglePlanActive: (AdminPlanDto, Boolean) -> Unit
) {
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(
            onClick = onAddPlan,
            enabled = !isBusy && isOnline,
            colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("admin_add_plan_button")
        ) {
            Icon(Icons.Default.Add, contentDescription = null)
            Spacer(modifier = Modifier.width(6.dp))
            Text("إضافة باقة اشتراك جديدة", fontWeight = FontWeight.Bold)
        }

        LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(plans, key = { it.id }) { plan ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = LocalAppColors.current.bg,
                    border = BorderStroke(1.dp, if (plan.isActive) EmeraldGreen.copy(alpha = 0.45f) else LocalAppColors.current.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(plan.name, fontWeight = FontWeight.Bold, color = LocalAppColors.current.text)
                                Text(
                                    text = "${plan.code} • ${translateBillingPeriod(plan.billingPeriod)} • ${plan.durationDays} يوم",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LocalAppColors.current.textMuted
                                )
                            }
                            Text(
                                text = MoneyUtils.formatPlanDisplayPrice(plan.price, plan.currency, plan.currencyName, plan.currencySymbol),
                                fontWeight = FontWeight.Bold,
                                color = EmeraldGreen
                            )
                        }
                        if (plan.description.isNotBlank()) {
                            Text(plan.description, style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textSub)
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Switch(
                                    checked = plan.isActive,
                                    onCheckedChange = { onTogglePlanActive(plan, it) },
                                    enabled = !isBusy && isOnline
                                )
                                Text(
                                    text = if (plan.isActive) "فعالة" else "معطلة",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (plan.isActive) EmeraldGreen else CrimsonRed
                                )
                            }
                            OutlinedButton(
                                onClick = { onEditPlan(plan) },
                                enabled = !isBusy && isOnline,
                                modifier = Modifier.heightIn(min = 48.dp)
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("تعديل")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdminTrialConfigTab(
    config: AdminTrialConfigDto,
    isBusy: Boolean,
    isOnline: Boolean,
    onSaveConfig: (
        trialMode: String,
        defaultTrialDays: Int,
        defaultOperationsLimit: Int,
        startTrigger: String,
        defaultGraceDays: Int,
        supportContact: String,
        adminWhatsappNumber: String,
        transferInstructions: String
    ) -> Unit
) {
    var trialMode by remember(config) { mutableStateOf(config.trialMode) }
    var daysText by remember(config) { mutableStateOf(config.defaultTrialDays.toString()) }
    var opsText by remember(config) { mutableStateOf(config.defaultOperationsLimit.toString()) }
    var startTrigger by remember(config) { mutableStateOf(config.startTrigger) }
    var graceText by remember(config) { mutableStateOf(config.defaultGraceDays.toString()) }
    var supportContact by remember(config) { mutableStateOf(config.supportContact) }
    var whatsappNumber by remember(config) { mutableStateOf(config.adminWhatsappNumber) }
    var transferInstructions by remember(config) { mutableStateOf(config.transferInstructions) }
    var validationError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("نظام الفترة المجانية", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = LocalAppColors.current.text)
        Text(
            text = "المدة الافتراضية القياسية للمستخدمين الجدد هي 15 يوماً ويمكنك تعديلها هنا في أي وقت.",
            style = MaterialTheme.typography.bodySmall,
            color = LocalAppColors.current.textMuted
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                "BOTH_FIRST_EXPIRES" to "الأيام + العمليات (أيهما ينتهي أولاً)",
                "DAYS" to "بعدَد الأيام فقط",
                "OPERATIONS" to "بعدَد العمليات فقط"
            ).forEach { (modeCode, label) ->
                FilterChip(
                    selected = trialMode == modeCode,
                    onClick = { trialMode = modeCode },
                    label = { Text(label) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = daysText,
                onValueChange = { daysText = it.filter(Char::isDigit) },
                label = { Text("أيام التجربة") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("admin_trial_days_input")
            )
            OutlinedTextField(
                value = opsText,
                onValueChange = { opsText = it.filter(Char::isDigit) },
                label = { Text("حد العمليات") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("admin_trial_ops_input")
            )
            OutlinedTextField(
                value = graceText,
                onValueChange = { graceText = it.filter(Char::isDigit) },
                label = { Text("أيام السماح") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .testTag("admin_grace_days_input")
            )
        }

        Text("بداية احتساب التجربة", style = MaterialTheme.typography.labelLarge, color = LocalAppColors.current.text)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = startTrigger == "REGISTRATION",
                onClick = { startTrigger = "REGISTRATION" },
                label = { Text("من إنشاء الحساب") },
                modifier = Modifier.weight(1f)
            )
            FilterChip(
                selected = startTrigger == "FIRST_USAGE",
                onClick = { startTrigger = "FIRST_USAGE" },
                label = { Text("من أول استخدام") },
                modifier = Modifier.weight(1f)
            )
        }

        OutlinedTextField(
            value = whatsappNumber,
            onValueChange = { whatsappNumber = it },
            label = { Text("رقم واتساب الأدمن لاستلام الإيصالات") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = supportContact,
            onValueChange = { supportContact = it },
            label = { Text("رابط / رقم الدعم الفني") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = transferInstructions,
            onValueChange = { transferInstructions = it },
            label = { Text("بيانات وتعليمات التحويل البنكي / الحوالة") },
            singleLine = false,
            maxLines = 4,
            modifier = Modifier.fillMaxWidth()
        )

        validationError?.let { err ->
            Text(err, color = CrimsonRed, style = MaterialTheme.typography.bodySmall)
        }

        Button(
            onClick = {
                val days = daysText.toIntOrNull()
                val ops = opsText.toIntOrNull()
                val grace = graceText.toIntOrNull()
                if (days == null || ops == null || grace == null) {
                    validationError = "يرجى إدخال أرقام صحيحة للأيام والعمليات وفترة السماح"
                } else {
                    validationError = null
                    onSaveConfig(
                        trialMode,
                        days,
                        ops,
                        startTrigger,
                        grace,
                        supportContact,
                        whatsappNumber,
                        transferInstructions
                    )
                }
            },
            enabled = !isBusy && isOnline,
            colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("admin_save_trial_config_button")
        ) {
            Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("حفظ سياسة التجربة وبيانات الدفع", fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun AdminAuditTab(
    actions: List<AdminActionLogDto>,
    totalCount: Int = actions.size,
    isLoading: Boolean = false,
    onLoadMore: () -> Unit = {}
) {
    val dateFmt = remember { SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US) }
    if (actions.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("لا توجد إجراءات مسجلة في السجل بعد", color = LocalAppColors.current.textMuted)
        }
        return
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("admin_audit_list"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(actions, key = { it.id }) { act ->
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = LocalAppColors.current.bg,
                border = BorderStroke(1.dp, LocalAppColors.current.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(translateActionType(act.actionType), fontWeight = FontWeight.Bold, color = EarnedBlue, style = MaterialTheme.typography.labelLarge)
                        Text(act.createdAtMs?.let { dateFmt.format(Date(it)) } ?: "—", style = MaterialTheme.typography.labelSmall, color = LocalAppColors.current.textMuted)
                    }
                    val cleanAuditUser = InviteReferralHelper.cleanDisplayName(act.userName)
                    Text(
                        text = "المستخدم: ${cleanAuditUser.ifBlank { act.userId ?: "إعداد عام" }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalAppColors.current.text
                    )
                    if (act.reason.isNotBlank()) {
                        Text("السبب: ${act.reason}", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textSub)
                    }
                    if (act.newValueJson.isNotBlank()) {
                        Text("التفاصيل: ${act.newValueJson}", style = MaterialTheme.typography.labelSmall, color = LocalAppColors.current.textMuted)
                    }
                }
            }
        }
        if (actions.size < totalCount) {
            item {
                OutlinedButton(
                    onClick = onLoadMore,
                    enabled = !isLoading,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("admin_load_more_actions")
                ) {
                    Text("عرض المزيد (${actions.size} / $totalCount)", fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
