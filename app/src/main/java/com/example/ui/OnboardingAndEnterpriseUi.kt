package com.example.ui

import android.webkit.WebView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.sync.AccountTier
import com.example.ui.theme.AmberOrange
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.EarnedBlue
import com.example.ui.theme.EmeraldGreen
import com.example.util.CompanySettings
import com.example.util.ConfigurableTrialPolicy
import com.example.util.GuestTrialState
import com.example.util.WeeklyWorkSchedule
import com.example.util.WorkScheduleResolver

@Composable
fun AccountTypeOnboardingScreen(
    selectedTier: String,
    trialPolicy: ConfigurableTrialPolicy,
    isTierLocked: Boolean = false,
    onSelectTier: (String) -> Unit,
    onStartFreeTrial: (String) -> Unit,
    onOpenAuth: (String) -> Unit,
    onOpenBackupRestore: (() -> Unit)? = null
) {
    val colors = LocalAppColors.current
    val isEnterpriseSelected = selectedTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .statusBarsPadding()
            .navigationBarsPadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            Box(
                modifier = Modifier
                    .size(84.dp)
                    .background(EmeraldGreen.copy(alpha = 0.14f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.AccountBalanceWallet,
                    contentDescription = "شعار حساب العامل الذكي",
                    tint = EmeraldGreen,
                    modifier = Modifier.size(46.dp)
                )
            }

            Text(
                text = "حساب العامل الذكي",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = colors.text,
                textAlign = TextAlign.Center
            )
            Text(
                text = "اختر نوع حسابك للبدء بتجربة مجانية مباشرة أو تسجيل الدخول لحفظ ومزامنة بياناتك.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSub,
                textAlign = TextAlign.Center
            )

            // Account Type Cards
            AccountTypeOptionCard(
                title = "حساب فردي (فرد)",
                subtitle = "إدارة راتب ومصروفات وكشف حساب عامل واحد بواجهة بسيطة وواضحة.",
                badgeText = "حتى ${trialPolicy.individualMaxWorkers} موظف في التجربة",
                icon = Icons.Default.Person,
                accentColor = EmeraldGreen,
                selected = !isEnterpriseSelected,
                enabled = !isTierLocked || !isEnterpriseSelected,
                testTag = "onboarding_tier_individual",
                onClick = { if (!isTierLocked || !isEnterpriseSelected) onSelectTier(AccountTier.INDIVIDUAL) }
            )

            AccountTypeOptionCard(
                title = "حساب مؤسسة (مؤسسة)",
                subtitle = "إدارة عدة موظفين برقم وظيفي مستقل، إعدادات الشركة، الحسابات، والتقارير.",
                badgeText = "حتى ${trialPolicy.enterpriseMaxWorkers} موظفين في التجربة",
                icon = Icons.Default.Business,
                accentColor = EarnedBlue,
                selected = isEnterpriseSelected,
                enabled = !isTierLocked || isEnterpriseSelected,
                testTag = "onboarding_tier_enterprise",
                onClick = { if (!isTierLocked || isEnterpriseSelected) onSelectTier(AccountTier.ENTERPRISE) }
            )
            if (isTierLocked) {
                Text(
                    text = "🔒 تم تثبيت نوع الحساب بعد بدء التجربة المجانية لمنع تجاوز الحدود.",
                    style = MaterialTheme.typography.bodySmall,
                    color = AmberOrange,
                    textAlign = TextAlign.Center
                )
            }

            // Trial Policy Summary Chip
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.surface,
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = EarnedBlue,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "التجربة المجانية: ${trialPolicy.trialDurationDays} أيام أو ${trialPolicy.trialOperationsLimit} عملية، ويمكنك الترقية في أي وقت مع الاحتفاظ بجميع بياناتك.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSub
                    )
                }
            }

            Button(
                onClick = { onStartFreeTrial(selectedTier) },
                colors = ButtonDefaults.buttonColors(containerColor = if (isEnterpriseSelected) EarnedBlue else EmeraldGreen),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .testTag("start_free_trial_button")
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = Color.White
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "ابدأ التجربة المجانية",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium
                )
            }

            OutlinedButton(
                onClick = { onOpenAuth(selectedTier) },
                border = BorderStroke(1.dp, colors.border),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("onboarding_sign_in_button")
            ) {
                Icon(
                    imageVector = Icons.Default.CloudSync,
                    contentDescription = null,
                    tint = EarnedBlue,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "تسجيل الدخول / إنشاء حساب",
                    color = colors.text,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (onOpenBackupRestore != null) {
                TextButton(
                    onClick = onOpenBackupRestore,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("onboarding_restore_backup_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Restore,
                        contentDescription = null,
                        tint = colors.textSub,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "استعادة نسخة احتياطية سابقة",
                        color = colors.textSub
                    )
                }
            }
        }
    }
}

@Composable
private fun AccountTypeOptionCard(
    title: String,
    subtitle: String,
    badgeText: String,
    icon: ImageVector,
    accentColor: Color,
    selected: Boolean,
    enabled: Boolean = true,
    testTag: String,
    onClick: () -> Unit
) {
    val colors = LocalAppColors.current
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = if (selected) accentColor.copy(alpha = 0.10f) else colors.surface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) accentColor else colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .background(accentColor.copy(alpha = 0.16f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(26.dp))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.text
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSub
                )
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = accentColor.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = accentColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            RadioButton(
                selected = selected,
                onClick = onClick,
                colors = RadioButtonDefaults.colors(selectedColor = accentColor)
            )
        }
    }
}

@Composable
fun GuestTrialStatusBanner(
    guestState: GuestTrialState,
    trialPolicy: ConfigurableTrialPolicy,
    onUpgradeClick: () -> Unit,
    onRetryMigration: (() -> Unit)? = null
) {
    if (!guestState.isGuestTrialActive && guestState.migrationStatus != com.example.util.GuestMigrationStatus.FAILED_RETRYABLE) return
    val colors = LocalAppColors.current
    val nowMs = System.currentTimeMillis()
    val isMigrationFailed = guestState.migrationStatus == com.example.util.GuestMigrationStatus.FAILED_RETRYABLE
    val isMigrationPending = guestState.migrationStatus == com.example.util.GuestMigrationStatus.PENDING_SYNC
    val isExpired = guestState.isExpired(nowMs, trialPolicy)
    val remDays = guestState.remainingDays(nowMs, trialPolicy)
    val remOps = guestState.remainingOperations(trialPolicy)
    val accent = if (isExpired || isMigrationFailed) CrimsonRed else EarnedBlue

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = accent.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("guest_trial_status_banner")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (isExpired) Icons.Default.Lock else if (isMigrationFailed) Icons.Default.SyncProblem else Icons.Default.Timer,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = when {
                        isMigrationFailed -> "تعذر نقل بيانات التجربة مؤقتاً"
                        isMigrationPending -> "جارٍ نقل بيانات التجربة ومزامنتها..."
                        isExpired -> "انتهت التجربة المجانية"
                        else -> "تجربة مجانية نشطة (بدون تسجيل)"
                    },
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = accent
                )
                Text(
                    text = when {
                        isMigrationFailed -> guestState.lastMigrationError ?: "بياناتك محفوظة محلياً؛ أعد المحاولة عند توفر الاتصال."
                        isMigrationPending -> "لن تُغلق التجربة حتى يتأكد رفع جميع البيانات للخادم."
                        isExpired -> "سجّل الدخول أو اشترك للمتابعة مع حفظ جميع بياناتك."
                        else -> "المتبقي: $remDays يوم • $remOps عملية"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSub
                )
            }
            TextButton(
                onClick = {
                    if (isMigrationFailed && onRetryMigration != null) onRetryMigration() else onUpgradeClick()
                },
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(
                    text = when {
                        isMigrationFailed -> "إعادة المحاولة"
                        isExpired -> "ترقية"
                        else -> "حفظ الحساب"
                    },
                    color = accent,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
fun EnterpriseHubSection(
    companySettings: CompanySettings,
    workersCount: Int,
    maxWorkers: Int,
    onOpenEmployees: () -> Unit,
    onOpenCompanySettings: () -> Unit,
    onOpenAccounts: () -> Unit,
    onOpenSystemSettings: () -> Unit
) {
    val colors = LocalAppColors.current
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = colors.surface),
        border = BorderStroke(1.dp, colors.border),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("enterprise_hub_section")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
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
                        imageVector = Icons.Default.Business,
                        contentDescription = null,
                        tint = EarnedBlue,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = companySettings.companyName.ifBlank { "لوحة المؤسسة" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.text
                    )
                }
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = EarnedBlue.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = "$workersCount / $maxWorkers موظف",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = EarnedBlue,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EnterpriseHubTile(
                    title = "الموظفون",
                    subtitle = "الترقيم والملفات",
                    icon = Icons.Default.Groups,
                    accent = EmeraldGreen,
                    testTag = "enterprise_hub_employees",
                    modifier = Modifier.weight(1f),
                    onClick = onOpenEmployees
                )
                EnterpriseHubTile(
                    title = "إعدادات الشركة",
                    subtitle = "الدوام والتواصل",
                    icon = Icons.Default.Domain,
                    accent = EarnedBlue,
                    testTag = "enterprise_hub_company",
                    modifier = Modifier.weight(1f),
                    onClick = onOpenCompanySettings
                )
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EnterpriseHubTile(
                    title = "الحسابات",
                    subtitle = "كشوف وتقارير PDF",
                    icon = Icons.Default.Assessment,
                    accent = AmberOrange,
                    testTag = "enterprise_hub_accounts",
                    modifier = Modifier.weight(1f),
                    onClick = onOpenAccounts
                )
                EnterpriseHubTile(
                    title = "إعدادات النظام",
                    subtitle = "المظهر والمزامنة",
                    icon = Icons.Default.Settings,
                    accent = Color(0xFF7C3AED),
                    testTag = "enterprise_hub_system",
                    modifier = Modifier.weight(1f),
                    onClick = onOpenSystemSettings
                )
            }
        }
    }
}

@Composable
private fun EnterpriseHubTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    testTag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val colors = LocalAppColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = accent.copy(alpha = 0.08f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.30f)),
        modifier = modifier
            .heightIn(min = 68.dp)
            .testTag(testTag)
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .background(accent.copy(alpha = 0.16f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = accent, modifier = Modifier.size(20.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.text,
                    maxLines = 1
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSub,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun CompanySettingsDialog(
    currentSettings: CompanySettings,
    onDismiss: () -> Unit,
    onSave: (CompanySettings) -> Unit
) {
    val colors = LocalAppColors.current
    var companyName by remember(currentSettings) { mutableStateOf(currentSettings.companyName) }
    var workStartTime by remember(currentSettings) { mutableStateOf(currentSettings.workStartTime) }
    var workEndTime by remember(currentSettings) { mutableStateOf(currentSettings.workEndTime) }
    var dailyShiftHours by remember(currentSettings) { mutableStateOf(currentSettings.dailyShiftHours.toString()) }
    var workDaysPerWeek by remember(currentSettings) { mutableStateOf(currentSettings.workDaysPerWeek.toString()) }
    var address by remember(currentSettings) { mutableStateOf(currentSettings.address) }
    var phone by remember(currentSettings) { mutableStateOf(currentSettings.phone) }
    var email by remember(currentSettings) { mutableStateOf(currentSettings.email) }
    var notes by remember(currentSettings) { mutableStateOf(currentSettings.notes) }
    var schedules by remember(currentSettings) { mutableStateOf(currentSettings.workSchedules.filter { !it.isDeleted }) }
    var editingSchedule by remember { mutableStateOf<WeeklyWorkSchedule?>(null) }
    var showScheduleEditor by remember { mutableStateOf(false) }
    var scheduleError by remember { mutableStateOf<String?>(null) }
    val unscheduledDays = remember(schedules) { WorkScheduleResolver.findUnscheduledDays(schedules) }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surface),
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Domain, contentDescription = null, tint = EarnedBlue)
                    Text(
                        text = "إعدادات الشركة / المؤسسة",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.text
                    )
                }
                Text(
                    text = "منفصلة عن إعدادات الموظف: تظهر بيانات المنشأة في ترويسة كشوف الحساب والتقارير.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSub
                )
                HorizontalDivider(color = colors.border)

                OutlinedTextField(
                    value = companyName,
                    onValueChange = { companyName = it },
                    label = { Text("اسم الشركة / المؤسسة") },
                    modifier = Modifier.fillMaxWidth().testTag("company_name_input"),
                    singleLine = true
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = workStartTime,
                        onValueChange = { workStartTime = it },
                        label = { Text("بداية الدوام") },
                        placeholder = { Text("08:00") },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = workEndTime,
                        onValueChange = { workEndTime = it },
                        label = { Text("نهاية الدوام") },
                        placeholder = { Text("17:00") },
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = dailyShiftHours,
                        onValueChange = { dailyShiftHours = it.filter { ch -> ch.isDigit() } },
                        label = { Text("ساعات الوردية") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = workDaysPerWeek,
                        onValueChange = { workDaysPerWeek = it.filter { ch -> ch.isDigit() } },
                        label = { Text("أيام العمل/أسبوع") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                }
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("هاتف المؤسسة") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("البريد الإلكتروني للمؤسسة") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text("العنوان") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("ملاحظات عامة") },
                    modifier = Modifier.fillMaxWidth()
                )

                // --- Phase 6: Weekly Work Hours Section (Enterprise Only) ---
                HorizontalDivider(color = colors.border)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Default.Schedule, contentDescription = null, tint = EmeraldGreen, modifier = Modifier.size(18.dp))
                        Text(
                            text = "ساعات العمل وأيام الأسبوع",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.text
                        )
                    }
                    TextButton(
                        onClick = {
                            scheduleError = null
                            editingSchedule = null
                            showScheduleEditor = true
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("add_work_schedule_button")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, tint = EmeraldGreen, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("إضافة دوام", color = EmeraldGreen, fontWeight = FontWeight.Bold)
                    }
                }
                if (schedules.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = colors.bg,
                        border = BorderStroke(1.dp, colors.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "لم يتم تحديد جداول دوام أسبوعية بعد (يُستخدم الافتراضي 12 ساعة لاحتساب الغياب بالساعات حتى يتم إضافة دوام).",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSub,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                } else {
                    schedules.forEach { sched ->
                        val daysText = WorkScheduleResolver.ARABIC_WEEK_DAYS
                            .filter { it.first in sched.daysOfWeek }
                            .joinToString("، ") { it.second }
                        val hoursLabel = if (sched.hoursPerDay % 1.0 == 0.0) "${sched.hoursPerDay.toInt()}" else "${sched.hoursPerDay}"
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = EmeraldGreen.copy(alpha = 0.07f),
                            border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.30f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "${sched.name.ifBlank { "جدول دوام" }} • $hoursLabel ساعة/يوم",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.text
                                    )
                                    Text(
                                        text = daysText.ifBlank { "لا توجد أيام محددة" },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSub
                                    )
                                }
                                Row {
                                    IconButton(
                                        onClick = {
                                            scheduleError = null
                                            editingSchedule = sched
                                            showScheduleEditor = true
                                        }
                                    ) {
                                        Icon(Icons.Default.Edit, contentDescription = "تعديل جدول الدوام", tint = EarnedBlue, modifier = Modifier.size(18.dp))
                                    }
                                    IconButton(
                                        onClick = {
                                            schedules = schedules.filterNot { it.clientUuid == sched.clientUuid }
                                        }
                                    ) {
                                        Icon(Icons.Default.Delete, contentDescription = "حذف جدول الدوام", tint = CrimsonRed, modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                    if (unscheduledDays.isNotEmpty()) {
                        val missingNames = WorkScheduleResolver.ARABIC_WEEK_DAYS
                            .filter { it.first in unscheduledDays }
                            .joinToString("، ") { it.second }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = AmberOrange.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, AmberOrange.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "⚠️ أيام غير محددة في جدول الدوام: $missingNames — لا تُفترض عطلة تلقائياً وتستخدم الافتراضي 12 ساعة حتى تحدد دوامها.",
                                style = MaterialTheme.typography.bodySmall,
                                color = AmberOrange,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
                scheduleError?.let { err ->
                    Text(text = "⚠️ $err", style = MaterialTheme.typography.bodySmall, color = CrimsonRed)
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) {
                        Text("إلغاء", color = colors.text)
                    }
                    Button(
                        onClick = {
                            onSave(
                                currentSettings.copy(
                                    companyName = companyName.trim(),
                                    workStartTime = workStartTime.trim().ifBlank { "08:00" },
                                    workEndTime = workEndTime.trim().ifBlank { "17:00" },
                                    dailyShiftHours = (dailyShiftHours.toIntOrNull() ?: 8).coerceIn(1, 24),
                                    workDaysPerWeek = (workDaysPerWeek.toIntOrNull() ?: 6).coerceIn(1, 7),
                                    phone = phone.trim(),
                                    email = email.trim(),
                                    address = address.trim(),
                                    notes = notes.trim()
                                ).withWorkSchedules(schedules)
                            )
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = EarnedBlue),
                        modifier = Modifier.weight(1.4f).heightIn(min = 48.dp).testTag("save_company_settings_button")
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("حفظ إعدادات الشركة", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }

    if (showScheduleEditor) {
        WorkScheduleEditorDialog(
            initial = editingSchedule,
            existingSchedules = schedules,
            onDismiss = { showScheduleEditor = false },
            onSave = { saved ->
                val check = WorkScheduleResolver.validateSchedule(schedules, saved)
                check.onSuccess { valid ->
                    schedules = schedules.filterNot { it.clientUuid == valid.clientUuid } + valid
                    scheduleError = null
                    showScheduleEditor = false
                }.onFailure { err ->
                    scheduleError = err.message
                }
            }
        )
    }
}

@Composable
private fun WorkScheduleEditorDialog(
    initial: WeeklyWorkSchedule?,
    existingSchedules: List<WeeklyWorkSchedule>,
    onDismiss: () -> Unit,
    onSave: (WeeklyWorkSchedule) -> Unit
) {
    val colors = LocalAppColors.current
    var name by remember(initial) { mutableStateOf(initial?.name ?: "") }
    var hoursText by remember(initial) {
        mutableStateOf(
            initial?.hoursPerDay?.let { if (it % 1.0 == 0.0) "${it.toInt()}" else "$it" } ?: "12"
        )
    }
    var selectedDays by remember(initial) { mutableStateOf(initial?.daysOfWeek ?: emptySet()) }
    var localError by remember { mutableStateOf<String?>(null) }

    Dialog(onDismissRequest = onDismiss) {
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surface),
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = if (initial == null) "إضافة جدول دوام" else "تعديل جدول الدوام",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.text
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("اسم الجدول (اختياري)") },
                    placeholder = { Text("مثال: دوام الأيام العادية / دوام الجمعة") },
                    modifier = Modifier.fillMaxWidth().testTag("schedule_name_input"),
                    singleLine = true
                )
                OutlinedTextField(
                    value = hoursText,
                    onValueChange = { hoursText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                    label = { Text("عدد ساعات العمل في اليوم") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth().testTag("schedule_hours_input"),
                    singleLine = true
                )
                Text(
                    text = "اختر أيام الأسبوع:",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = colors.text
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    WorkScheduleResolver.ARABIC_WEEK_DAYS.chunked(3).forEach { rowDays ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            rowDays.forEach { (dow, label) ->
                                val isSelected = dow in selectedDays
                                FilterChip(
                                    selected = isSelected,
                                    onClick = {
                                        selectedDays = if (isSelected) selectedDays - dow else selectedDays + dow
                                        localError = null
                                    },
                                    label = { Text(label, maxLines = 1) },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                )
                            }
                        }
                    }
                }
                localError?.let {
                    Text(text = "⚠️ $it", style = MaterialTheme.typography.bodySmall, color = CrimsonRed)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                        Text("إلغاء", color = colors.text)
                    }
                    Button(
                        onClick = {
                            val parsedHours = hoursText.toDoubleOrNull() ?: 0.0
                            val candidate = (initial ?: WeeklyWorkSchedule()).copy(
                                name = name.trim(),
                                hoursPerDay = parsedHours,
                                daysOfWeek = selectedDays,
                                isActive = true,
                                isDeleted = false,
                                updatedAt = System.currentTimeMillis(),
                                syncState = "PENDING"
                            )
                            val check = WorkScheduleResolver.validateSchedule(existingSchedules, candidate)
                            check.onSuccess { onSave(it) }
                                .onFailure { localError = it.message }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                        modifier = Modifier.weight(1.3f).heightIn(min = 48.dp).testTag("save_work_schedule_button")
                    ) {
                        Text("حفظ الدوام", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
fun StatementPreviewDialog(
    htmlContent: String,
    title: String = "معاينة كشف الحساب (PDF)",
    onDismiss: () -> Unit,
    onPrint: () -> Unit
) {
    val colors = LocalAppColors.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = colors.surface,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier
                .fillMaxWidth(0.96f)
                .fillMaxHeight(0.90f)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.text
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Button(
                            onClick = onPrint,
                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("preview_print_pdf_button")
                        ) {
                            Icon(Icons.Default.Print, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("طباعة / تصدير PDF", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                        IconButton(onClick = onDismiss) {
                            Icon(Icons.Default.Close, contentDescription = "إغلاق المعاينة", tint = colors.text)
                        }
                    }
                }
                HorizontalDivider(color = colors.border)
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            loadDataWithBaseURL(null, htmlContent, "text/html", "utf-8", null)
                        }
                    },
                    update = { webView ->
                        webView.loadDataWithBaseURL(null, htmlContent, "text/html", "utf-8", null)
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth()
                )
            }
        }
    }
}
