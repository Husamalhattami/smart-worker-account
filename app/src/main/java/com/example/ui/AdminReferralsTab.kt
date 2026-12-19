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
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PersonAddAlt1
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
    val byInvited = linkedMapOf<String, AdminReferralDto>()
    serverReferrals.forEach { ref ->
        val effectiveStatus = if (ref.invitedProfileId in grantedInvitedIds) {
            InviteReferralHelper.ReferralStatus.GRANTED
        } else {
            ref.status
        }
        byInvited[ref.invitedProfileId] = ref.copy(status = effectiveStatus)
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
            inviteCode = refCode,
            status = status,
            rewardDays = InviteReferralHelper.DEFAULT_REWARD_DAYS,
            rewardTarget = "REFERRER",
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
    onGrantReward: (referral: AdminReferralDto) -> Unit
) {
    val colors = LocalAppColors.current
    val dayFmt = remember { SimpleDateFormat("yyyy/MM/dd", Locale.US) }
    var query by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("ALL") }

    val totalCount = referrals.size
    val pendingCount = referrals.count { it.status == InviteReferralHelper.ReferralStatus.PENDING }
    val eligibleCount = referrals.count { it.status == InviteReferralHelper.ReferralStatus.ELIGIBLE }
    val grantedCount = referrals.count { it.status == InviteReferralHelper.ReferralStatus.GRANTED }

    val filtered = remember(referrals, query, statusFilter) {
        val q = query.trim().lowercase(Locale.US)
        referrals.filter { ref ->
            if (statusFilter != "ALL" && ref.status != statusFilter) return@filter false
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

    val filterChoices = listOf(
        "ALL" to "الكل ($totalCount)",
        InviteReferralHelper.ReferralStatus.ELIGIBLE to "مستحقة ($eligibleCount)",
        InviteReferralHelper.ReferralStatus.PENDING to "معلقة ($pendingCount)",
        InviteReferralHelper.ReferralStatus.GRANTED to "ممنوحة ($grantedCount)"
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("admin_referrals_list"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(key = "policy") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = EarnedBlue.copy(alpha = 0.10f),
                border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_referral_policy_card")
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(Icons.Default.Info, contentDescription = null, tint = EarnedBlue, modifier = Modifier.size(18.dp))
                        Text(
                            text = "آلية وقواعد برنامج الدعوات والمكافآت",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = EarnedBlue
                        )
                    }
                    Text(
                        text = "• المكافأة: ${InviteReferralHelper.REWARD_VALUE_LABEL} — ${InviteReferralHelper.REWARD_TARGET_LABEL}.",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.text
                    )
                    Text(
                        text = "• منع التكرار: تُمنح المكافأة مرة واحدة فقط لكل حساب مدعو، وتُمنع دعوة النفس تلقائياً.",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSub
                    )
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
                            labelColor = colors.textSub,
                            selectedContainerColor = EmeraldGreen.copy(alpha = 0.22f),
                            selectedLabelColor = EmeraldGreen
                        )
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
                    val stColor = when (ref.status) {
                        InviteReferralHelper.ReferralStatus.GRANTED -> EmeraldGreen
                        InviteReferralHelper.ReferralStatus.ELIGIBLE -> AmberOrange
                        InviteReferralHelper.ReferralStatus.REJECTED -> CrimsonRed
                        else -> EarnedBlue
                    }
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
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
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
                                text = "الداعي (المستحق للمكافأة): ${ref.referrerName.ifBlank { "—" }}" +
                                    (ref.referrerPhone.ifBlank { ref.referrerEmail }.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.text
                            )
                            Text(
                                text = "المستخدم المدعو: ${ref.invitedName.ifBlank { "—" }}" +
                                    (ref.invitedPhone.ifBlank { ref.invitedEmail }.takeIf { it.isNotBlank() }?.let { " • $it" }.orEmpty()),
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSub
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "قيمة المكافأة: +${ref.rewardDays} يوم اشتراك مجاني",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = EmeraldGreen
                                    )
                                    val dateText = ref.rewardedAtMs?.let { "تاريخ المنح: ${dayFmt.format(Date(it))}" }
                                        ?: ref.createdAtMs?.let { "تاريخ الدعوة: ${dayFmt.format(Date(it))}" }
                                        ?: ""
                                    if (dateText.isNotBlank()) {
                                        Text(
                                            text = dateText,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textMuted
                                        )
                                    }
                                }

                                if (isGranted) {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = EmeraldGreen.copy(alpha = 0.14f),
                                        modifier = Modifier.testTag("admin_referral_granted_badge_${ref.invitedProfileId}")
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = EmeraldGreen, modifier = Modifier.size(14.dp))
                                            Text("تم المنح", color = EmeraldGreen, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                } else if (!isRejected) {
                                    Button(
                                        onClick = { onGrantReward(ref) },
                                        enabled = !isBusy && isOnline,
                                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("admin_grant_referral_btn_${ref.invitedProfileId}")
                                    ) {
                                        Text("منح +${ref.rewardDays} يوم", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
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
