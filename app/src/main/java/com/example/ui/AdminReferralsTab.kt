package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PersonAddAlt1
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.sync.AccountStatus
import com.example.sync.AccountTier
import com.example.sync.AdminReferralDto
import com.example.sync.AdminUserDto
import com.example.ui.theme.AmberOrange
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.EarnedBlue
import com.example.ui.theme.EmeraldGreen
import com.example.util.InviteReferralHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun resolveEffectiveReferrals(
    serverReferrals: List<AdminReferralDto>,
    users: List<AdminUserDto>,
    grantedInvitedIds: Set<String>
): List<AdminReferralDto> {
    val usersById = users.associateBy { it.id }
    val byInvited = linkedMapOf<String, AdminReferralDto>()
    serverReferrals.forEach { ref ->
        val invitedUser = usersById[ref.invitedProfileId]
        val effectiveStatus = if (ref.invitedProfileId in grantedInvitedIds) {
            InviteReferralHelper.ReferralStatus.GRANTED
        } else {
            ref.status
        }
        byInvited[ref.invitedProfileId] = ref.copy(
            status = effectiveStatus,
            invitedStatus = ref.invitedStatus.ifBlank { invitedUser?.accountStatus ?: AccountStatus.TRIAL },
            invitedTier = ref.invitedTier.ifBlank { invitedUser?.accountTier ?: AccountTier.INDIVIDUAL },
            invitedAccessUntilMs = ref.invitedAccessUntilMs ?: invitedUser?.accessUntilMs,
            invitedCreatedAtMs = ref.invitedCreatedAtMs ?: invitedUser?.createdAtMs,
            invitedPlanName = ref.invitedPlanName.ifBlank { invitedUser?.latestPlanName.orEmpty() }
        )
    }

    val usersByInviteCode = users.mapNotNull { u ->
        u.localUserId.takeIf { it.isNotBlank() }?.let { InviteReferralHelper.codeForUser(it) to u }
    }.toMap()

    users.forEach { invited ->
        if (invited.id in byInvited) return@forEach
        val refCode = InviteReferralHelper.extractReferredByCode(invited.displayName) ?: return@forEach
        val referrer = usersByInviteCode[refCode] ?: return@forEach
        if (referrer.id == invited.id) return@forEach // Anti self-referral guard
        val status = when {
            invited.id in grantedInvitedIds -> InviteReferralHelper.ReferralStatus.GRANTED
            invited.accountStatus == AccountStatus.ACTIVE -> InviteReferralHelper.ReferralStatus.ELIGIBLE
            else -> InviteReferralHelper.ReferralStatus.PENDING
        }
        byInvited[invited.id] = AdminReferralDto(
            id = "derived_${invited.id}",
            referrerProfileId = referrer.id,
            referrerName = InviteReferralHelper.cleanDisplayName(referrer.displayName).ifBlank { "مستخدم بدون اسم" },
            referrerEmail = InviteReferralHelper.sanitizeRealEmail(referrer.email),
            referrerPhone = referrer.phone,
            invitedProfileId = invited.id,
            invitedName = InviteReferralHelper.cleanDisplayName(invited.displayName).ifBlank { "مستخدم جديد" },
            invitedEmail = InviteReferralHelper.sanitizeRealEmail(invited.email),
            invitedPhone = invited.phone,
            invitedStatus = invited.accountStatus,
            invitedTier = invited.accountTier,
            invitedAccessUntilMs = invited.accessUntilMs,
            invitedCreatedAtMs = invited.createdAtMs,
            invitedPlanName = invited.latestPlanName,
            inviteCode = refCode,
            status = status,
            rewardType = InviteReferralHelper.RewardType.DAYS,
            rewardDays = 0,
            rewardTarget = InviteReferralHelper.RewardTarget.REFERRER,
            createdAtMs = invited.createdAtMs
        )
    }
    return byInvited.values.sortedWith(
        compareBy<AdminReferralDto> {
            when (it.status) {
                InviteReferralHelper.ReferralStatus.ELIGIBLE -> 0
                InviteReferralHelper.ReferralStatus.PENDING -> 1
                InviteReferralHelper.ReferralStatus.GRANTED -> 2
                else -> 3
            }
        }.thenByDescending { it.createdAtMs ?: 0L }
    )
}

@Composable
internal fun AdminReferralsTab(
    referrals: List<AdminReferralDto>,
    isBusy: Boolean,
    isOnline: Boolean,
    onGrantReward: (referral: AdminReferralDto) -> Unit,
    onRetryRewardSms: (smsRequestId: String, reason: String) -> Unit = { _, _ -> },
    onViewReferrerInvites: (referrerProfileId: String) -> Unit = {}
) {
    val colors = LocalAppColors.current
    val dayFmt = remember { SimpleDateFormat("yyyy/MM/dd", Locale.US) }
    var query by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("ALL") }
    var showPolicyDetails by remember { mutableStateOf(false) }

    val referralStats = remember(referrals) {
        val pending = referrals.count { it.status == InviteReferralHelper.ReferralStatus.PENDING }
        val eligible = referrals.count { it.status == InviteReferralHelper.ReferralStatus.ELIGIBLE }
        val granted = referrals.count { it.status == InviteReferralHelper.ReferralStatus.GRANTED }
        val failedSms = referrals.count { it.smsStatus == InviteReferralHelper.SmsRequestStatus.FAILED }
        listOf(referrals.size, pending, eligible, granted, failedSms)
    }
    val totalCount = referralStats[0]
    val pendingCount = referralStats[1]
    val eligibleCount = referralStats[2]
    val grantedCount = referralStats[3]
    val failedSmsCount = referralStats[4]

    val filtered = remember(referrals, query, statusFilter) {
        val q = query.trim().lowercase(Locale.US)
        referrals.filter { ref ->
            when (statusFilter) {
                "ALL" -> true
                "SMS_FAILED" -> ref.smsStatus == InviteReferralHelper.SmsRequestStatus.FAILED
                else -> ref.status == statusFilter
            }
        }.filter { ref ->
            if (q.isBlank()) return@filter true
            ref.referrerName.lowercase(Locale.US).contains(q) ||
                ref.invitedName.lowercase(Locale.US).contains(q) ||
                ref.inviteCode.lowercase(Locale.US).contains(q) ||
                ref.referrerPhone.contains(q) ||
                ref.invitedPhone.contains(q) ||
                ref.referrerEmail.lowercase(Locale.US).contains(q) ||
                ref.invitedEmail.lowercase(Locale.US).contains(q)
        }
    }

    val filterChoices = remember(totalCount, eligibleCount, pendingCount, grantedCount, failedSmsCount) {
        buildList {
            add("ALL" to "الكل ($totalCount)")
            add(InviteReferralHelper.ReferralStatus.ELIGIBLE to "مستحقة ($eligibleCount)")
            add(InviteReferralHelper.ReferralStatus.PENDING to "معلقة ($pendingCount)")
            add(InviteReferralHelper.ReferralStatus.GRANTED to "ممنوحة ($grantedCount)")
            if (failedSmsCount > 0) {
                add("SMS_FAILED" to "SMS فشل ($failedSmsCount)")
            }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("admin_referrals_list"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "policy") {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = EarnedBlue.copy(alpha = 0.10f),
                border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.35f)),
                onClick = { showPolicyDetails = !showPolicyDetails },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_referral_policy_card")
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Info, contentDescription = null, tint = EarnedBlue, modifier = Modifier.size(16.dp))
                            Text(
                                text = "آلية المراجعة اليدوية للدعوات والمكافآت",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = EarnedBlue
                            )
                        }
                        Icon(
                            imageVector = if (showPolicyDetails) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = if (showPolicyDetails) "إخفاء التفاصيل" else "عرض التفاصيل",
                            tint = EarnedBlue,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    if (showPolicyDetails) {
                        Text(
                            text = "• المكافأة: ${InviteReferralHelper.REWARD_VALUE_LABEL}.",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.text
                        )
                        Text(
                            text = "• يحدد المدير المستفيد (الداعي أو المدعو)، وتُمنع دعوة النفس وتكرار المكافأة لنفس الدعوة.",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSub
                        )
                        Text(
                            text = "• رسائل SMS تُسجَّل كطلبات في قاعدة البيانات لتتولى بوابة Smart SMS Gateway الخارجية إرسالها؛ إعادة المحاولة لا تكرر المكافأة.",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMuted
                        )
                    }
                }
            }
        }

        item(key = "kpis") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ReferralKpiChip("إجمالي", totalCount.toString(), EarnedBlue, Modifier.weight(1f))
                ReferralKpiChip("مستحقة", eligibleCount.toString(), AmberOrange, Modifier.weight(1f))
                ReferralKpiChip("معلقة", pendingCount.toString(), colors.textSub, Modifier.weight(1f))
                ReferralKpiChip("ممنوحة", grantedCount.toString(), EmeraldGreen, Modifier.weight(1f))
            }
        }

        item(key = "search") {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("ابحث باسم الداعي، المدعو، الهاتف أو رمز الدعوة...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(
                            onClick = { query = "" },
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "مسح البحث")
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_referrals_search")
            )
        }

        item(key = "filters") {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(filterChoices) { (code, label) ->
                    FilterChip(
                        selected = statusFilter == code,
                        onClick = { statusFilter = code },
                        label = { Text(label) },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = colors.bg,
                            labelColor = if (code == "SMS_FAILED") CrimsonRed else colors.textSub,
                            selectedContainerColor = if (code == "SMS_FAILED") CrimsonRed.copy(alpha = 0.2f) else EmeraldGreen.copy(alpha = 0.22f),
                            selectedLabelColor = if (code == "SMS_FAILED") CrimsonRed else EmeraldGreen
                        ),
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item(key = "empty") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.PersonAddAlt1, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(36.dp))
                        Text(
                            text = if (referrals.isEmpty()) {
                                "لا توجد دعوات مسجلة حتى الآن"
                            } else {
                                "لا توجد دعوات مطابقة للبحث"
                            },
                            color = colors.textMuted,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        } else {
            items(filtered, key = { it.invitedProfileId.ifBlank { it.id } }) { ref ->
                val isGranted = ref.status == InviteReferralHelper.ReferralStatus.GRANTED
                val isRejected = ref.status == InviteReferralHelper.ReferralStatus.REJECTED
                val isSelfReferral = ref.referrerProfileId.isNotBlank() && ref.referrerProfileId == ref.invitedProfileId
                val stColor = when (ref.status) {
                    InviteReferralHelper.ReferralStatus.GRANTED -> EmeraldGreen
                    InviteReferralHelper.ReferralStatus.ELIGIBLE -> AmberOrange
                    InviteReferralHelper.ReferralStatus.REJECTED -> CrimsonRed
                    else -> EarnedBlue
                }
                val tierLabel = if (ref.invitedTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)) "مؤسسة" else "فردي"
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colors.bg,
                    border = BorderStroke(1.dp, stColor.copy(alpha = 0.38f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_referral_card_${ref.invitedProfileId}")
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
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.CardGiftcard, contentDescription = null, tint = stColor, modifier = Modifier.size(18.dp))
                                Text(
                                    text = "رمز الدعوة: ${ref.inviteCode}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.text
                                )
                            }
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = stColor.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = InviteReferralHelper.statusArabic(ref.status),
                                    color = stColor,
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Text(
                            text = "الداعي: ${ref.referrerName.ifBlank { "—" }}" +
                                (ref.referrerPhone.ifBlank { ref.referrerEmail }.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()),
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.text
                        )
                        Text(
                            text = "المدعو: ${ref.invitedName.ifBlank { "—" }}" +
                                (ref.invitedPhone.ifBlank { ref.invitedEmail }.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSub
                        )

                        // Invitee registration, account status, tier, plan & expiry
                        val regDate = (ref.invitedCreatedAtMs ?: ref.createdAtMs)?.let { dayFmt.format(Date(it)) } ?: "—"
                        val planPart = ref.invitedPlanName.takeIf { it.isNotBlank() }?.let { " • الباقة: $it" }.orEmpty()
                        val expPart = ref.invitedAccessUntilMs?.let { " • ينتهي: ${dayFmt.format(Date(it))}" }.orEmpty()
                        Text(
                            text = "التسجيل: $regDate • الحالة: ${translateAccountStatus(ref.invitedStatus)} • النوع: $tierLabel$planPart$expPart",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMuted
                        )

                        if (isGranted) {
                            val summary = InviteReferralHelper.formatRewardSummary(
                                rewardType = ref.rewardType,
                                rewardValue = ref.rewardValue,
                                rewardDays = ref.rewardDays,
                                rewardPlanName = ref.rewardPlanName,
                                pointsGranted = ref.pointsGranted
                            )
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = EmeraldGreen.copy(alpha = 0.10f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("admin_referral_granted_details_${ref.invitedProfileId}")
                            ) {
                                Column(
                                    modifier = Modifier.padding(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = "المكافأة المعتمدة: $summary (${InviteReferralHelper.rewardTypeArabic(ref.rewardType)})",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = EmeraldGreen
                                    )
                                    Text(
                                        text = "المستفيد: ${ref.beneficiaryName.ifBlank { InviteReferralHelper.rewardTargetArabic(ref.rewardTarget) }}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textSub
                                    )
                                    if (ref.rewardReason.isNotBlank()) {
                                        Text(
                                            text = "السبب: ${ref.rewardReason}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textMuted
                                        )
                                    }
                                    ref.rewardedAtMs?.let { rMs ->
                                        Text(
                                            text = "تاريخ المنح: ${dayFmt.format(Date(rMs))}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textMuted
                                        )
                                    }
                                }
                            }
                        }

                        if (ref.smsStatus.isNotBlank()) {
                            val canRetry = InviteReferralHelper.canRetrySms(
                                status = ref.smsStatus,
                                isAuthorized = ref.smsIsAuthorized,
                                sourceApp = ref.smsSourceApp,
                                phone = InviteReferralHelper.resolveSmsRetryPhone(
                                    storedPhone = ref.smsRecipientPhone,
                                    rewardTarget = ref.rewardTarget,
                                    referrerPhone = ref.referrerPhone,
                                    invitedPhone = ref.invitedPhone
                                ),
                                retryCount = ref.smsAttempts,
                                maxRetries = ref.smsMaxRetries
                            )
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                AdminSmsStatusBadge(
                                    smsStatus = ref.smsStatus,
                                    attempts = ref.smsAttempts,
                                    maxRetries = ref.smsMaxRetries,
                                    modifier = Modifier.testTag("admin_referral_sms_badge_${ref.invitedProfileId}")
                                )
                                if (ref.smsRequestKey.isNotBlank()) {
                                    Text(
                                        text = "معرّف الطلب: ${ref.smsRequestKey}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textMuted
                                    )
                                }
                                val currentSmsPhone = InviteReferralHelper.resolveSmsRetryPhone(
                                    storedPhone = ref.smsRecipientPhone,
                                    rewardTarget = ref.rewardTarget,
                                    referrerPhone = ref.referrerPhone,
                                    invitedPhone = ref.invitedPhone
                                )
                                if (currentSmsPhone.isNotBlank()) {
                                    Text(
                                        text = "هاتف الإشعار: $currentSmsPhone",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textMuted
                                    )
                                }
                                if (ref.smsGatewayId.isNotBlank() || ref.smsSimInfo.isNotBlank()) {
                                    val gwText = listOfNotNull(
                                        ref.smsGatewayId.takeIf { it.isNotBlank() }?.let { "البوابة: $it" },
                                        ref.smsSimInfo.takeIf { it.isNotBlank() }?.let { "الشريحة: $it" }
                                    ).joinToString(" • ")
                                    Text(
                                        text = gwText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textMuted
                                    )
                                }
                                if (ref.smsLastError.isNotBlank() && ref.smsStatus == InviteReferralHelper.SmsRequestStatus.FAILED) {
                                    Text(
                                        text = "سبب الفشل: ${ref.smsLastError}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = CrimsonRed
                                    )
                                }
                                if (!ref.smsIsAuthorized && ref.smsStatus != InviteReferralHelper.SmsRequestStatus.SENT) {
                                    Text(
                                        text = "طلب غير مصرح به للإرسال — لا يمكن إعادة المحاولة.",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = CrimsonRed,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.testTag("admin_sms_unauthorized_note_${ref.invitedProfileId}")
                                    )
                                } else if (ref.smsStatus == InviteReferralHelper.SmsRequestStatus.FAILED && ref.smsMaxRetries > 0 && ref.smsAttempts >= ref.smsMaxRetries) {
                                    Text(
                                        text = "تم الوصول إلى الحد الأقصى لمحاولات الإرسال (${ref.smsAttempts}/${ref.smsMaxRetries}).",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = CrimsonRed
                                    )
                                } else if (canRetry && ref.smsRequestId.isNotBlank()) {
                                    OutlinedButton(
                                        onClick = { onRetryRewardSms(ref.smsRequestId, "إعادة محاولة إرسال رسالة المكافأة") },
                                        enabled = !isBusy && isOnline,
                                        border = BorderStroke(1.dp, AmberOrange),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 48.dp)
                                            .testTag("admin_retry_sms_btn_${ref.smsRequestId}")
                                    ) {
                                        Icon(Icons.Default.Refresh, contentDescription = null, tint = AmberOrange, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("إعادة إرسال SMS", color = AmberOrange, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = { onViewReferrerInvites(ref.referrerProfileId) },
                                enabled = ref.referrerProfileId.isNotBlank(),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("admin_view_referrer_invites_${ref.invitedProfileId}")
                            ) {
                                Icon(Icons.Default.Group, contentDescription = null, tint = EarnedBlue, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("دعوات الداعي", color = EarnedBlue, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            }

                            if (isGranted) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = EmeraldGreen.copy(alpha = 0.14f),
                                    modifier = Modifier.testTag("admin_referral_granted_badge_${ref.invitedProfileId}")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = EmeraldGreen, modifier = Modifier.size(15.dp))
                                        Text("تم المنح", color = EmeraldGreen, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                    }
                                }
                            } else if (!isRejected && !isSelfReferral) {
                                Button(
                                    onClick = { onGrantReward(ref) },
                                    enabled = !isBusy && isOnline,
                                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("admin_grant_referral_btn_${ref.invitedProfileId}")
                                ) {
                                    Icon(Icons.Default.CardGiftcard, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("منح مكافأة", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReferralKpiChip(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val colors = LocalAppColors.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = colors.bg,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = colors.textMuted)
            Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = accent)
        }
    }
}
