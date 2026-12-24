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
    var showScheduleEditor by remember { mutableStateOf(false) }
    var scheduleError by remember { mutableStateOf<String?>(null) }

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

                // --- Local Weekly Work Hours Section (Enterprise scope, strictly local) ---
                HorizontalDivider(color = colors.border)
                WeeklyWorkSchedulesEntryCard(
                    title = "ساعات العمل وأيام الأسبوع (المؤسسة)",
                    schedules = schedules,
                    onEditClick = {
                        scheduleError = null
                        showScheduleEditor = true
                    },
                    testTag = "open_enterprise_work_schedules_button"
                )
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
        WeeklyWorkScheduleEditorDialog(
            title = "ساعات الدوام الأسبوعية للمؤسسة",
            subtitle = "حدّد ساعات كل يوم بشكل مستقل أو عطّله كعطلة أسبوعية (حفظ محلي بالكامل).",
            initialSchedules = schedules,
            onDismiss = { showScheduleEditor = false },
            onSave = { updated ->
                val check = WorkScheduleResolver.validateScheduleList(updated)
                check.onSuccess { valid ->
                    schedules = valid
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
fun WeeklyWorkSchedulesEntryCard(
    title: String,
    schedules: List<WeeklyWorkSchedule>,
    onEditClick: () -> Unit,
    testTag: String = "edit_work_schedules_button",
    modifier: Modifier = Modifier
) {
    val colors = LocalAppColors.current
    val summary = remember(schedules) { WorkScheduleResolver.summaryArabic(schedules) }
    val expanded = remember(schedules) {
        if (schedules.isEmpty()) emptyList() else WorkScheduleResolver.expandToSevenDayEntries(schedules)
    }
    val hasConfigured = expanded.isNotEmpty()
    val holidaysCount = expanded.count { !it.isActive }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = EmeraldGreen.copy(alpha = if (hasConfigured) 0.08f else 0.05f),
        border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = if (hasConfigured) 0.35f else 0.22f)),
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onEditClick)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Schedule,
                        contentDescription = null,
                        tint = EmeraldGreen,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.text
                        )
                        Text(
                            text = summary,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (hasConfigured) EmeraldGreen else colors.textSub
                        )
                    }
                }
                TextButton(
                    onClick = onEditClick,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(
                        text = if (hasConfigured) "تعديل" else "ضبط",
                        color = EmeraldGreen,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            if (hasConfigured) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    expanded.forEach { day ->
                        val label = day.name.take(3)
                        val hrsText = if (!day.isActive) "عطلة"
                        else if (day.hoursPerDay % 1.0 == 0.0) "${day.hoursPerDay.toInt()}س"
                        else "${day.hoursPerDay}س"
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (day.isActive) EmeraldGreen.copy(alpha = 0.14f) else AmberOrange.copy(alpha = 0.16f),
                            modifier = Modifier.weight(1f)
                        ) {
                            Column(
                                modifier = Modifier.padding(vertical = 5.dp, horizontal = 2.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.text,
                                    maxLines = 1
                                )
                                Text(
                                    text = hrsText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = if (day.isActive) EmeraldGreen else AmberOrange,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
                if (holidaysCount > 0) {
                    Text(
                        text = "الأيام المعطّلة تُعامل كعطلة أسبوعية ولا يُخصم بسببها غياب.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSub
                    )
                }
            } else {
                Text(
                    text = "اضغط لضبط ساعات كل يوم بشكل مستقل أو تعطيل أيام العطلة الأسبوعية.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSub
                )
            }
        }
    }
}

@Composable
fun WeeklyWorkScheduleEditorDialog(
    title: String,
    subtitle: String,
    initialSchedules: List<WeeklyWorkSchedule>,
    onDismiss: () -> Unit,
    onSave: (List<WeeklyWorkSchedule>) -> Unit
) {
    val colors = LocalAppColors.current
    val initialExpanded = remember(initialSchedules) {
        WorkScheduleResolver.expandToSevenDayEntries(initialSchedules)
    }
    var enabledMap by remember(initialSchedules) {
        mutableStateOf(initialExpanded.associate { it.daysOfWeek.first() to it.isActive })
    }
    var hoursTextMap by remember(initialSchedules) {
        mutableStateOf(
            initialExpanded.associate { entry ->
                val formatted = if (entry.hoursPerDay % 1.0 == 0.0) {
                    entry.hoursPerDay.toInt().toString()
                } else {
                    entry.hoursPerDay.toString()
                }
                entry.daysOfWeek.first() to formatted
            }
        )
    }
    var localError by remember { mutableStateOf<String?>(null) }

    val workingCount = enabledMap.values.count { it }
    val holidayCount = 7 - workingCount
    val totalWeeklyHours = WorkScheduleResolver.ARABIC_WEEK_DAYS.sumOf { (dow, _) ->
        if (enabledMap[dow] == true) hoursTextMap[dow]?.toDoubleOrNull()?.coerceIn(0.0, 24.0) ?: 0.0 else 0.0
    }
    val totalLabel = if (totalWeeklyHours % 1.0 == 0.0) "${totalWeeklyHours.toInt()}" else String.format(java.util.Locale.US, "%.1f", totalWeeklyHours)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = colors.surface),
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Schedule, contentDescription = null, tint = EmeraldGreen)
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.text
                    )
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSub
                )

                // Live Weekly Summary Banner
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = EmeraldGreen.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.30f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "$workingCount أيام دوام • $holidayCount عطلة أسبوعية • $totalLabel ساعة/أسبوع",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = EmeraldGreen,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }

                // Quick Preset Chips
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AssistChip(
                        onClick = {
                            enabledMap = WorkScheduleResolver.ARABIC_WEEK_DAYS.associate { it.first to true }
                            hoursTextMap = WorkScheduleResolver.ARABIC_WEEK_DAYS.associate { (dow, _) ->
                                dow to if (dow == java.util.Calendar.FRIDAY) "6" else "12"
                            }
                            localError = null
                        },
                        label = { Text("12س / الجمعة 6س", maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                    AssistChip(
                        onClick = {
                            enabledMap = WorkScheduleResolver.ARABIC_WEEK_DAYS.associate { (dow, _) ->
                                dow to (dow != java.util.Calendar.FRIDAY)
                            }
                            hoursTextMap = WorkScheduleResolver.ARABIC_WEEK_DAYS.associate { it.first to "8" }
                            localError = null
                        },
                        label = { Text("8س (الجمعة عطلة)", maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }

                HorizontalDivider(color = colors.border)

                // 7 Independent Day Rows
                WorkScheduleResolver.ARABIC_WEEK_DAYS.forEach { (dow, label) ->
                    val isEnabled = enabledMap[dow] == true
                    val hrsText = hoursTextMap[dow].orEmpty()
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isEnabled) colors.bg else AmberOrange.copy(alpha = 0.08f),
                        border = BorderStroke(
                            1.dp,
                            if (isEnabled) colors.border else AmberOrange.copy(alpha = 0.35f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Switch(
                                checked = isEnabled,
                                onCheckedChange = { checked ->
                                    enabledMap = enabledMap + (dow to checked)
                                    if (checked && (hoursTextMap[dow]?.toDoubleOrNull() ?: 0.0) <= 0.0) {
                                        hoursTextMap = hoursTextMap + (dow to if (dow == java.util.Calendar.FRIDAY) "6" else "12")
                                    }
                                    localError = null
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = EmeraldGreen
                                ),
                                modifier = Modifier.testTag("day_switch_$dow")
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = colors.text
                                )
                                Text(
                                    text = if (isEnabled) "يوم دوام" else "عطلة أسبوعية",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isEnabled) EmeraldGreen else AmberOrange
                                )
                            }
                            if (isEnabled) {
                                OutlinedTextField(
                                    value = hrsText,
                                    onValueChange = { raw ->
                                        val cleaned = raw
                                            .replace('٠', '0').replace('١', '1').replace('٢', '2')
                                            .replace('٣', '3').replace('٤', '4').replace('٥', '5')
                                            .replace('٦', '6').replace('٧', '7').replace('٨', '8').replace('٩', '9')
                                            .replace(',', '.')
                                            .filter { ch -> ch.isDigit() || ch == '.' }
                                        hoursTextMap = hoursTextMap + (dow to cleaned)
                                        localError = null
                                    },
                                    label = { Text("ساعات") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    modifier = Modifier.width(104.dp).testTag("day_hours_input_$dow")
                                )
                            } else {
                                Text(
                                    text = "بدون خصم",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = AmberOrange,
                                    modifier = Modifier.padding(end = 8.dp)
                                )
                            }
                        }
                    }
                }

                localError?.let { err ->
                    Text(
                        text = "⚠️ $err",
                        style = MaterialTheme.typography.bodySmall,
                        color = CrimsonRed
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) {
                        Text("إلغاء", color = colors.text)
                    }
                    Button(
                        onClick = {
                            val now = System.currentTimeMillis()
                            val built = mutableListOf<WeeklyWorkSchedule>()
                            for ((dow, label) in WorkScheduleResolver.ARABIC_WEEK_DAYS) {
                                val isEnabled = enabledMap[dow] == true
                                if (isEnabled) {
                                    val parsed = hoursTextMap[dow]?.toDoubleOrNull() ?: 0.0
                                    if (parsed < 0.5 || parsed > 24.0) {
                                        localError = "ساعات يوم $label يجب أن تكون بين 0.5 و 24 ساعة."
                                        return@Button
                                    }
                                    built.add(
                                        WeeklyWorkSchedule(
                                            clientUuid = "day-$dow",
                                            name = label,
                                            hoursPerDay = parsed,
                                            daysOfWeek = setOf(dow),
                                            isActive = true,
                                            updatedAt = now,
                                            syncState = "LOCAL",
                                            isDeleted = false
                                        )
                                    )
                                } else {
                                    built.add(
                                        WeeklyWorkSchedule(
                                            clientUuid = "day-$dow",
                                            name = label,
                                            hoursPerDay = 0.0,
                                            daysOfWeek = setOf(dow),
                                            isActive = false,
                                            updatedAt = now,
                                            syncState = "LOCAL",
                                            isDeleted = false
                                        )
                                    )
                                }
                            }
                            val check = WorkScheduleResolver.validateScheduleList(built)
                            check.onSuccess { onSave(it) }
                                .onFailure { localError = it.message }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                        modifier = Modifier.weight(1.4f).heightIn(min = 48.dp).testTag("save_work_schedule_button")
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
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
