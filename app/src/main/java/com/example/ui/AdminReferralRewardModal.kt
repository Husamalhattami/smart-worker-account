package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.sync.AccountStatus
import com.example.sync.AccountTier
import com.example.sync.AdminPlanDto
import com.example.sync.AdminReferralDto
import com.example.sync.AdminUserDto
import com.example.sync.GrantReferralRewardRequest
import com.example.ui.theme.AmberOrange
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.EarnedBlue
import com.example.ui.theme.EmeraldGreen
import com.example.util.InviteReferralHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun AdminSmsStatusBadge(
    smsStatus: String,
    attempts: Int = 0,
    maxRetries: Int = 0,
    modifier: Modifier = Modifier
) {
    val norm = smsStatus.trim().uppercase(Locale.US)
    if (norm.isBlank()) return
    val (accent, icon) = when (norm) {
        InviteReferralHelper.SmsRequestStatus.SENT -> EmeraldGreen to Icons.Default.CheckCircle
        InviteReferralHelper.SmsRequestStatus.FAILED,
        InviteReferralHelper.SmsRequestStatus.REJECTED,
        InviteReferralHelper.SmsRequestStatus.CANCELLED -> CrimsonRed to Icons.Default.ErrorOutline
        InviteReferralHelper.SmsRequestStatus.RETRY,
        InviteReferralHelper.SmsRequestStatus.SENDING -> AmberOrange to Icons.Default.Refresh
        InviteReferralHelper.SmsRequestStatus.PROCESSING -> EarnedBlue to Icons.Default.HourglassTop
        else -> EarnedBlue to Icons.Default.HourglassTop
    }
    val label = buildString {
        append("SMS: ")
        append(InviteReferralHelper.smsStatusArabic(norm))
        if (maxRetries > 0) {
            append(" ($attempts/$maxRetries)")
        } else if (attempts > 0) {
            append(" ($attempts)")
        }
    }
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = accent.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(13.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = accent
            )
        }
    }
}

@Composable
internal fun AdminUserReferralsModal(
    referrer: AdminUserDto,
    referrals: List<AdminReferralDto>,
    isBusy: Boolean,
    isOnline: Boolean,
    onOpenGrantReward: (AdminReferralDto) -> Unit,
    onRetryRewardSms: (smsRequestId: String, reason: String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalAppColors.current
    val dayFmt = remember { SimpleDateFormat("yyyy/MM/dd", Locale.US) }
    val referrerCleanName = InviteReferralHelper.cleanDisplayName(referrer.displayName).ifBlank { "مستخدم" }
    val inviteCode = referrer.localUserId.takeIf { it.isNotBlank() }?.let(InviteReferralHelper::codeForUser).orEmpty()

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.86f)
                .widthIn(max = 620.dp)
                .testTag("admin_user_referrals_modal"),
            shape = RoundedCornerShape(22.dp),
            color = colors.surface,
            border = BorderStroke(1.dp, colors.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.Group, contentDescription = null, tint = EarnedBlue)
                        Column {
                            Text(
                                text = "دعوات المستخدم: $referrerCleanName",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = colors.text
                            )
                            Text(
                                text = if (inviteCode.isNotBlank()) "رمز الدعوة: $inviteCode • العدد: ${referrals.size}" else "عدد المدعوين: ${referrals.size}",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textMuted
                            )
                        }
                    }
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("admin_user_referrals_close_button")
                    ) {
                        Text("إغلاق", color = colors.textSub)
                    }
                }

                if (referrals.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "لم يقم هذا المستخدم بدعوة أي حساب بعد",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textMuted
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("admin_user_referrals_list"),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(referrals, key = { it.invitedProfileId.ifBlank { it.id } }) { ref ->
                            val isGranted = ref.status == InviteReferralHelper.ReferralStatus.GRANTED
                            val isRejected = ref.status == InviteReferralHelper.ReferralStatus.REJECTED
                            val invitedIsActive = ref.invitedStatus.equals(AccountStatus.ACTIVE, ignoreCase = true)
                            val subStatusColor = when (ref.invitedStatus.uppercase(Locale.US)) {
                                AccountStatus.ACTIVE -> EmeraldGreen
                                AccountStatus.TRIAL -> EarnedBlue
                                AccountStatus.GRACE_PERIOD, AccountStatus.PENDING_PAYMENT -> AmberOrange
                                else -> CrimsonRed
                            }
                            val tierLabel = if (ref.invitedTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)) {
                                "مؤسسة"
                            } else {
                                "فردي"
                            }
                            val realEmail = InviteReferralHelper.sanitizeRealEmail(ref.invitedEmail)

                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = colors.bg,
                                border = BorderStroke(1.dp, (if (isGranted) EmeraldGreen else colors.border).copy(alpha = if (isGranted) 0.45f else 1f)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("admin_user_referral_item_${ref.invitedProfileId}")
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = ref.invitedName.ifBlank { "مستخدم جديد" },
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = colors.text,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Surface(
                                            shape = RoundedCornerShape(999.dp),
                                            color = subStatusColor.copy(alpha = 0.14f)
                                        ) {
                                            Text(
                                                text = translateAccountStatus(ref.invitedStatus),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = subStatusColor,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }
                                    }

                                    if (ref.invitedPhone.isNotBlank()) {
                                        PhoneWithCarrierBadge(
                                            rawPhone = ref.invitedPhone,
                                            textStyle = MaterialTheme.typography.labelSmall,
                                            textColor = colors.textSub,
                                            compact = true
                                        )
                                    }
                                    if (realEmail.isNotBlank()) {
                                        Text(
                                            text = "البريد: $realEmail",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textSub
                                        )
                                    }

                                    val regDateMs = ref.invitedCreatedAtMs ?: ref.createdAtMs
                                    if (regDateMs != null) {
                                        Text(
                                            text = "تاريخ التسجيل: ${dayFmt.format(Date(regDateMs))}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textMuted
                                        )
                                    }

                                    Text(
                                        text = "حالة الحساب: ${if (invitedIsActive) "نشط باشتراك" else translateAccountStatus(ref.invitedStatus)} • النوع: $tierLabel" +
                                            ref.invitedPlanName.takeIf { it.isNotBlank() }?.let { " • الباقة: $it" }.orEmpty(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textSub
                                    )

                                    ref.invitedAccessUntilMs?.let { expMs ->
                                        Text(
                                            text = "ينتهي الاشتراك في: ${dayFmt.format(Date(expMs))}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textMuted
                                        )
                                    }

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
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(8.dp),
                                                verticalArrangement = Arrangement.spacedBy(2.dp)
                                            ) {
                                                Text(
                                                    text = "✓ المكافأة: $summary (${InviteReferralHelper.rewardTypeArabic(ref.rewardType)})",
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
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        if (ref.smsStatus.isNotBlank()) {
                                            AdminSmsStatusBadge(
                                                smsStatus = ref.smsStatus,
                                                attempts = ref.smsAttempts,
                                                maxRetries = ref.smsMaxRetries
                                            )
                                        }
                                        if (ref.smsRequestKey.isNotBlank()) {
                                            Text(
                                                text = "معرّف الطلب: ${ref.smsRequestKey}",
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
                                        if (ref.smsStatus.isNotBlank() && !ref.smsIsAuthorized && ref.smsStatus != InviteReferralHelper.SmsRequestStatus.SENT) {
                                            Text(
                                                text = "طلب غير مصرح به للإرسال — لا يمكن إعادة المحاولة.",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = CrimsonRed,
                                                fontWeight = FontWeight.SemiBold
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
                                                    .testTag("admin_user_referral_retry_sms_${ref.smsRequestId}")
                                            ) {
                                                Icon(Icons.Default.Refresh, contentDescription = null, tint = AmberOrange, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text("إعادة إرسال SMS", color = AmberOrange, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                            }
                                        } else if (!isGranted && !isRejected && ref.referrerProfileId != ref.invitedProfileId) {
                                            Button(
                                                onClick = { onOpenGrantReward(ref) },
                                                enabled = !isBusy && isOnline,
                                                colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(min = 48.dp)
                                                    .testTag("admin_user_referral_grant_${ref.invitedProfileId}")
                                            ) {
                                                Icon(Icons.Default.CardGiftcard, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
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
        }
    }
}

@Composable
internal fun AdminGrantRewardModal(
    referral: AdminReferralDto,
    plans: List<AdminPlanDto>,
    isBusy: Boolean,
    isOnline: Boolean,
    onConfirmGrant: (GrantReferralRewardRequest) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalAppColors.current
    val activePlans = remember(plans) { plans.filter { it.isActive } }

    var selectedType by remember { mutableStateOf(InviteReferralHelper.RewardType.DAYS) }
    var selectedTarget by remember { mutableStateOf(InviteReferralHelper.RewardTarget.REFERRER) }
    var daysInput by remember { mutableStateOf("") }
    var pointsInput by remember { mutableStateOf("") }
    var otherValueInput by remember { mutableStateOf("") }
    var selectedPlanId by remember(activePlans) { mutableStateOf(activePlans.firstOrNull()?.id) }
    var reasonInput by remember { mutableStateOf("") }
    var queueSms by remember { mutableStateOf(true) }
    var validationError by remember { mutableStateOf<String?>(null) }

    val selectedPlan = activePlans.firstOrNull { it.id == selectedPlanId }
    val beneficiaryName = if (selectedTarget == InviteReferralHelper.RewardTarget.INVITED) {
        referral.invitedName.ifBlank { "المستخدم الجديد" }
    } else {
        referral.referrerName.ifBlank { "الداعي" }
    }
    val beneficiaryPhone = if (selectedTarget == InviteReferralHelper.RewardTarget.INVITED) {
        referral.invitedPhone.trim()
    } else {
        referral.referrerPhone.trim()
    }
    val hasPhone = InviteReferralHelper.isValidYemeniSmsPhone(beneficiaryPhone)

    val previewDays = when (selectedType) {
        InviteReferralHelper.RewardType.DAYS -> daysInput.trim().toIntOrNull() ?: 0
        InviteReferralHelper.RewardType.PLAN -> daysInput.trim().toIntOrNull() ?: selectedPlan?.durationDays ?: 0
        else -> 0
    }
    val previewPoints = if (selectedType == InviteReferralHelper.RewardType.POINTS) {
        pointsInput.trim().toIntOrNull() ?: 0
    } else {
        0
    }
    val previewValue = when (selectedType) {
        InviteReferralHelper.RewardType.DAYS -> if (previewDays > 0) "$previewDays يوم" else ""
        InviteReferralHelper.RewardType.PLAN -> selectedPlan?.name.orEmpty()
        InviteReferralHelper.RewardType.POINTS -> if (previewPoints > 0) "$previewPoints نقطة" else ""
        InviteReferralHelper.RewardType.OTHER -> otherValueInput.trim()
        else -> ""
    }
    val previewSummary = InviteReferralHelper.formatRewardSummary(
        rewardType = selectedType,
        rewardValue = previewValue,
        rewardDays = previewDays,
        rewardPlanName = selectedPlan?.name.orEmpty(),
        pointsGranted = previewPoints
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 560.dp)
                .testTag("admin_grant_reward_modal"),
            shape = RoundedCornerShape(22.dp),
            color = colors.surface,
            border = BorderStroke(1.dp, colors.border)
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Default.CardGiftcard, contentDescription = null, tint = EmeraldGreen)
                        Text(
                            text = "منح مكافأة دعوة يدوياً",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.text
                        )
                    }
                    TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("إلغاء", color = colors.textSub)
                    }
                }

                // Referral context card
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.bg,
                    border = BorderStroke(1.dp, colors.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "الداعي: ${referral.referrerName.ifBlank { "—" }} • رمز: ${referral.inviteCode}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.text
                        )
                        Text(
                            text = "المدعو: ${referral.invitedName.ifBlank { "—" }}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textSub
                        )
                    }
                }

                // Beneficiary selection
                Text(
                    text = "المستفيد من المكافأة",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.text
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val targets = listOf(
                        InviteReferralHelper.RewardTarget.REFERRER to "الداعي",
                        InviteReferralHelper.RewardTarget.INVITED to "المدعو"
                    )
                    targets.forEach { (code, label) ->
                        FilterChip(
                            selected = selectedTarget == code,
                            onClick = {
                                selectedTarget = code
                                validationError = null
                            },
                            label = { Text(label, fontWeight = FontWeight.Bold) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = colors.bg,
                                labelColor = colors.textSub,
                                selectedContainerColor = EarnedBlue.copy(alpha = 0.22f),
                                selectedLabelColor = EarnedBlue
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("reward_target_chip_${code.lowercase(Locale.US)}")
                        )
                    }
                }

                // Reward type selection
                Text(
                    text = "نوع المكافأة",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.text
                )
                val rewardTypes = listOf(
                    InviteReferralHelper.RewardType.DAYS to "أيام اشتراك",
                    InviteReferralHelper.RewardType.PLAN to "باقة اشتراك",
                    InviteReferralHelper.RewardType.POINTS to "نقاط",
                    InviteReferralHelper.RewardType.OTHER to "مكافأة أخرى"
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(rewardTypes) { (code, label) ->
                        FilterChip(
                            selected = selectedType == code,
                            onClick = {
                                selectedType = code
                                validationError = null
                            },
                            label = { Text(label, fontWeight = FontWeight.Bold) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = colors.bg,
                                labelColor = colors.textSub,
                                selectedContainerColor = EmeraldGreen.copy(alpha = 0.22f),
                                selectedLabelColor = EmeraldGreen
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("reward_type_chip_${code.lowercase(Locale.US)}")
                        )
                    }
                }

                // Dynamic value inputs
                when (selectedType) {
                    InviteReferralHelper.RewardType.DAYS -> {
                        OutlinedTextField(
                            value = daysInput,
                            onValueChange = {
                                daysInput = it.filter(Char::isDigit).take(4)
                                validationError = null
                            },
                            label = { Text("عدد أيام الاشتراك المجاني") },
                            placeholder = { Text("مثال: 7 أو 15 أو 30") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("reward_days_input")
                        )
                    }
                    InviteReferralHelper.RewardType.PLAN -> {
                        if (activePlans.isEmpty()) {
                            Text(
                                text = "لا توجد باقات مفعلة حالياً — أضف باقة من تبويب الباقات أولاً.",
                                style = MaterialTheme.typography.bodySmall,
                                color = CrimsonRed
                            )
                        } else {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(activePlans, key = { it.id }) { plan ->
                                    FilterChip(
                                        selected = selectedPlanId == plan.id,
                                        onClick = {
                                            selectedPlanId = plan.id
                                            validationError = null
                                        },
                                        label = { Text("${plan.name} (${plan.durationDays} يوم)") },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("reward_plan_chip_${plan.id}")
                                    )
                                }
                            }
                            OutlinedTextField(
                                value = daysInput,
                                onValueChange = {
                                    daysInput = it.filter(Char::isDigit).take(4)
                                    validationError = null
                                },
                                label = { Text("عدد الأيام (اختياري — الافتراضي مدة الباقة)") },
                                placeholder = { Text("${selectedPlan?.durationDays ?: 30}") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("reward_plan_days_input")
                            )
                        }
                    }
                    InviteReferralHelper.RewardType.POINTS -> {
                        OutlinedTextField(
                            value = pointsInput,
                            onValueChange = {
                                pointsInput = it.filter(Char::isDigit).take(6)
                                validationError = null
                            },
                            label = { Text("عدد النقاط المراد إضافتها") },
                            placeholder = { Text("مثال: 100") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("reward_points_input")
                        )
                    }
                    InviteReferralHelper.RewardType.OTHER -> {
                        OutlinedTextField(
                            value = otherValueInput,
                            onValueChange = {
                                otherValueInput = it.take(120)
                                validationError = null
                            },
                            label = { Text("وصف المكافأة الأخرى") },
                            placeholder = { Text("مثال: قسيمة خصم 50% أو تفعيل ميزة خاصة") },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("reward_other_input")
                        )
                    }
                }

                // Reason (required)
                OutlinedTextField(
                    value = reasonInput,
                    onValueChange = {
                        reasonInput = it.take(240)
                        validationError = null
                    },
                    label = { Text("سبب منح المكافأة (إلزامي)") },
                    placeholder = { Text("مثال: مكافأة دعوة مستخدم نشط بعد التحقق") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("reward_reason_input")
                )

                // SMS request queue toggle (NO direct SMS sending)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = EarnedBlue.copy(alpha = 0.08f),
                    border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.3f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Default.Sms, contentDescription = null, tint = EarnedBlue, modifier = Modifier.size(18.dp))
                                Text(
                                    text = "تسجيل طلب إرسال SMS للمستفيد",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.text
                                )
                            }
                            Switch(
                                checked = queueSms && hasPhone,
                                onCheckedChange = { queueSms = it },
                                enabled = hasPhone,
                                modifier = Modifier.testTag("reward_queue_sms_switch")
                            )
                        }
                        if (hasPhone) {
                            Text(
                                text = "سيُسجَّل طلب الإرسال في قاعدة البيانات فقط للمستفيد ($beneficiaryName • $beneficiaryPhone) لتقوم بوابة Smart SMS Gateway الخارجية بإرساله.",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textSub
                            )
                            if (queueSms) {
                                val rewardTypeLabel = InviteReferralHelper.rewardTypeArabic(selectedType)
                                val durationLabel = if (previewDays > 0) "$previewDays يوم" else ""
                                Text(
                                    text = com.example.util.MessageTemplateCatalog.channelHeader(
                                        com.example.util.MessageTemplateId.REFERRAL_REWARD_GRANTED
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = EarnedBlue
                                )
                                Text(
                                    text = InviteReferralHelper.buildRewardSmsPreview(
                                        summary = previewSummary,
                                        reason = reasonInput,
                                        beneficiaryName = beneficiaryName,
                                        rewardTypeLabel = rewardTypeLabel,
                                        durationLabel = durationLabel
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textMuted
                                )
                            }
                        } else if (beneficiaryPhone.isNotBlank()) {
                            Text(
                                text = "رقم الهاتف المرتبط بالمستفيد غير صالح لإرسال رسائل اليمن (+9677XXXXXXXX)، لذا لن يُسجَّل طلب SMS. صحّح رقم الهاتف أولاً.",
                                style = MaterialTheme.typography.labelSmall,
                                color = AmberOrange
                            )
                        } else {
                            Text(
                                text = "لا يوجد رقم هاتف مرتبط بالمستفيد ($beneficiaryName)، لذا لن يُسجَّل طلب SMS.",
                                style = MaterialTheme.typography.labelSmall,
                                color = AmberOrange
                            )
                        }
                    }
                }

                validationError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = CrimsonRed,
                        modifier = Modifier.testTag("reward_validation_error")
                    )
                }

                Button(
                    onClick = {
                        val trimmedReason = reasonInput.trim()
                        val error = when {
                            selectedType == InviteReferralHelper.RewardType.DAYS && previewDays !in 1..3650 ->
                                "أدخل عدد أيام صحيح بين 1 و 3650"
                            selectedType == InviteReferralHelper.RewardType.PLAN && selectedPlan == null ->
                                "اختر باقة اشتراك صالحة"
                            selectedType == InviteReferralHelper.RewardType.POINTS && previewPoints !in 1..1_000_000 ->
                                "أدخل عدد نقاط صحيح أكبر من صفر"
                            selectedType == InviteReferralHelper.RewardType.OTHER && otherValueInput.trim().isBlank() ->
                                "اكتب وصف المكافأة الأخرى"
                            trimmedReason.isBlank() ->
                                "يرجى كتابة سبب منح المكافأة لتوثيقه في السجل"
                            else -> null
                        }
                        if (error != null) {
                            validationError = error
                        } else {
                            onConfirmGrant(
                                GrantReferralRewardRequest(
                                    invitedProfileId = referral.invitedProfileId,
                                    rewardType = selectedType,
                                    rewardValue = previewValue,
                                    rewardDays = previewDays,
                                    rewardPlanId = if (selectedType == InviteReferralHelper.RewardType.PLAN) selectedPlan?.id else null,
                                    rewardPoints = previewPoints,
                                    rewardTarget = selectedTarget,
                                    reason = trimmedReason,
                                    queueSms = queueSms && hasPhone
                                )
                            )
                        }
                    },
                    enabled = !isBusy && isOnline,
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("admin_confirm_grant_reward_button")
                ) {
                    Text(
                        text = "تأكيد ومنح المكافأة",
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
