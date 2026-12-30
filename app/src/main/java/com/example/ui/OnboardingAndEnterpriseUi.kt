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
import com.example.ui.theme.AccentViolet
import com.example.ui.theme.AmberOrange
import com.example.ui.theme.AppDesignTokens
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.EarnedBlue
import com.example.ui.theme.EmeraldGreen
import com.example.util.CompanySettings
import com.example.util.ConfigurableTrialPolicy
import com.example.util.GuestTrialState
import com.example.util.ShiftDistributionMode
import com.example.util.WeeklyWorkSchedule
import com.example.util.WorkScheduleResolver
import com.example.util.WorkShift

@Composable
fun AccountTypeOnboardingScreen(
    selectedTier: String,
    trialPolicy: ConfigurableTrialPolicy,
    isTierLocked: Boolean = false,
    onSelectTier: (String) -> Unit,
    onStartFreeTrial: (String) -> Unit,
    onOpenAuth: (String) -> Unit,
    onOpenEmployees: (() -> Unit)? = null,
    onOpenBackupRestore: (() -> Unit)? = null
) {
    val colors = LocalAppColors.current
    val isDark = com.example.ui.theme.LocalIsDarkTheme.current
    val isEnterpriseSelected = selectedTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)
    val primaryAccent = if (isEnterpriseSelected) EarnedBlue else EmeraldGreen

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
                .widthIn(max = 540.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Spacer(modifier = Modifier.height(6.dp))

            // Hero transparent brand logo with subtle theme-adaptive glow
            com.example.ui.theme.AppOfficialLogo(
                size = 96.dp,
                showSoftGlow = true,
                useSubtleContainer = false,
                contentDescription = "شعار حساب العامل الذكي"
            )

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(horizontal = 8.dp)
            ) {
                Text(
                    text = "حساب العامل الذكي",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.text,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = "اختر نوع حسابك للبدء بتجربة مجانية مباشرة أو سجّل دخولك لمزامنة بياناتك بأمان.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSub,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(modifier = Modifier.height(2.dp))

            // Account Type Selection Cards
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AccountTypeOptionCard(
                    title = "حساب فردي",
                    subtitle = "لإدارة راتب ومصروفات وكشف حساب عامل واحد بسهولة ووضوح.",
                    badgeText = "حتى ${trialPolicy.individualMaxWorkers} موظف",
                    icon = Icons.Default.Person,
                    accentColor = EmeraldGreen,
                    selected = !isEnterpriseSelected,
                    enabled = !isTierLocked || !isEnterpriseSelected,
                    isDark = isDark,
                    testTag = "onboarding_tier_individual",
                    onClick = { if (!isTierLocked || !isEnterpriseSelected) onSelectTier(AccountTier.INDIVIDUAL) }
                )

                AccountTypeOptionCard(
                    title = "حساب مؤسسة",
                    subtitle = "لإدارة عدة موظفين بأرقام وظيفية مستقلة وإعدادات الشركة والتقارير.",
                    badgeText = "حتى ${trialPolicy.enterpriseMaxWorkers} موظفين",
                    icon = Icons.Default.Business,
                    accentColor = EarnedBlue,
                    selected = isEnterpriseSelected,
                    enabled = !isTierLocked || isEnterpriseSelected,
                    isDark = isDark,
                    testTag = "onboarding_tier_enterprise",
                    onClick = { if (!isTierLocked || isEnterpriseSelected) onSelectTier(AccountTier.ENTERPRISE) }
                )
            }

            if (isTierLocked) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = AmberOrange.copy(alpha = if (isDark) 0.14f else 0.10f),
                    border = BorderStroke(1.dp, AmberOrange.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            tint = AmberOrange,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "تم تثبيت نوع الحساب بعد بدء التجربة المجانية لمنع تجاوز الحدود.",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isDark) AmberOrange else colors.text
                        )
                    }
                }
            }

            // Compact Trial Info Pill
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = if (isDark) EarnedBlue.copy(alpha = 0.10f) else EarnedBlue.copy(alpha = 0.06f),
                border = BorderStroke(1.dp, EarnedBlue.copy(alpha = if (isDark) 0.25f else 0.16f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = EarnedBlue,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "التجربة المجانية: ${trialPolicy.trialDurationDays} أيام أو ${trialPolicy.trialOperationsLimit} عملية، ويمكنك الترقية لاحقاً دون فقدان بياناتك.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSub
                    )
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            // Primary CTA
            Button(
                onClick = { onStartFreeTrial(selectedTier) },
                colors = ButtonDefaults.buttonColors(containerColor = primaryAccent),
                shape = RoundedCornerShape(16.dp),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 2.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 54.dp)
                    .testTag("start_free_trial_button")
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "ابدأ التجربة المجانية",
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium
                )
            }

            // Secondary Cloud Auth Action
            OutlinedButton(
                onClick = { onOpenAuth(selectedTier) },
                border = BorderStroke(1.dp, colors.border),
                colors = ButtonDefaults.outlinedButtonColors(containerColor = colors.surface),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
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

            // Compact Utility Row (Employees + Local Backup Restore)
            if (onOpenEmployees != null || onOpenBackupRestore != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (onOpenEmployees != null) {
                        OutlinedButton(
                            onClick = onOpenEmployees,
                            border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.35f)),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = EarnedBlue.copy(alpha = if (isDark) 0.10f else 0.05f)
                            ),
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("onboarding_employees_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Groups,
                                contentDescription = "الموظفين",
                                tint = EarnedBlue,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "الموظفين",
                                color = EarnedBlue,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }

                    if (onOpenBackupRestore != null) {
                        OutlinedButton(
                            onClick = onOpenBackupRestore,
                            border = BorderStroke(1.dp, colors.border),
                            colors = ButtonDefaults.outlinedButtonColors(containerColor = colors.surface),
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier
                                .weight(1f)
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
                                text = "استعادة نسخة",
                                color = colors.textSub,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))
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
    isDark: Boolean = true,
    testTag: String,
    onClick: () -> Unit
) {
    val colors = LocalAppColors.current
    val bgTint = if (selected) {
        accentColor.copy(alpha = if (isDark) 0.12f else 0.08f)
    } else {
        colors.surface
    }
    val borderColor = if (selected) accentColor else colors.border
    val borderWidth = if (selected) 1.75.dp else 1.dp

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = bgTint,
        border = BorderStroke(borderWidth, borderColor),
        shadowElevation = if (selected && !isDark) 2.dp else 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(50.dp)
                    .background(
                        accentColor.copy(alpha = if (selected) 0.20f else 0.12f),
                        RoundedCornerShape(14.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(26.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colors.text
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = accentColor.copy(alpha = if (isDark) 0.18f else 0.12f)
                    ) {
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = accentColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSub
                )
            }

            // Sleek circular selection indicator
            Box(
                modifier = Modifier.size(26.dp),
                contentAlignment = Alignment.Center
            ) {
                if (selected) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "محدد",
                        tint = accentColor,
                        modifier = Modifier.size(26.dp)
                    )
                } else {
                    Surface(
                        modifier = Modifier.size(22.dp),
                        shape = CircleShape,
                        color = Color.Transparent,
                        border = BorderStroke(1.5.dp, colors.textMuted.copy(alpha = 0.6f))
                    ) {}
                }
            }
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
        shape = AppDesignTokens.ShapeCard,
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

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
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
    workShifts: List<WorkShift> = emptyList(),
    shiftDistributionMode: ShiftDistributionMode = ShiftDistributionMode.BY_HOURS,
    onOpenWorkShifts: (() -> Unit)? = null,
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

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            shape = AppDesignTokens.ShapeDialog,
            colors = CardDefaults.cardColors(containerColor = colors.surface),
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthRegular)
                .imePadding()
                .padding(vertical = 12.dp)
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
                    leadingIcon = { Icon(Icons.Default.Business, contentDescription = null) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().testTag("company_name_input"),
                    singleLine = true
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = dailyShiftHours,
                        onValueChange = { dailyShiftHours = it.filter { ch -> ch.isDigit() } },
                        label = { Text("ساعات الدوام") },
                        leadingIcon = { Icon(Icons.Default.Schedule, contentDescription = null) },
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = workDaysPerWeek,
                        onValueChange = { workDaysPerWeek = it.filter { ch -> ch.isDigit() } },
                        label = { Text("أيام العمل/أسبوع") },
                        leadingIcon = { Icon(Icons.Default.CalendarMonth, contentDescription = null) },
                        shape = RoundedCornerShape(14.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                        singleLine = true
                    )
                }
                OutlinedTextField(
                    value = phone,
                    onValueChange = { phone = it },
                    label = { Text("هاتف المؤسسة") },
                    leadingIcon = { Icon(Icons.Default.Phone, contentDescription = null) },
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    label = { Text("البريد الإلكتروني للمؤسسة (إن وجد)") },
                    leadingIcon = { Icon(Icons.Default.Email, contentDescription = null) },
                    shape = RoundedCornerShape(14.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    label = { Text("العنوان") },
                    leadingIcon = { Icon(Icons.Default.LocationOn, contentDescription = null) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("ملاحظات عامة (إن وجدت)") },
                    leadingIcon = { Icon(Icons.Default.Notes, contentDescription = null) },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2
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

                if (onOpenWorkShifts != null) {
                    WorkShiftsEntryCard(
                        title = "نظام الورديات (المؤسسة)",
                        shifts = workShifts,
                        distributionMode = shiftDistributionMode,
                        onOpenManage = onOpenWorkShifts,
                        testTag = "open_enterprise_work_shifts_button"
                    )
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

@OptIn(ExperimentalLayoutApi::class)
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
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .background(EmeraldGreen.copy(alpha = 0.16f), RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Schedule,
                            contentDescription = null,
                            tint = EmeraldGreen,
                            modifier = Modifier.size(20.dp)
                        )
                    }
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
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = EmeraldGreen.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.35f)),
                    onClick = onEditClick,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = if (hasConfigured) "تعديل" else "ضبط",
                            style = MaterialTheme.typography.labelLarge,
                            color = EmeraldGreen,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            if (hasConfigured) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    expanded.forEach { day ->
                        val hrsText = if (!day.isActive) "عطلة"
                        else if (day.hoursPerDay % 1.0 == 0.0) "${day.hoursPerDay.toInt()} س"
                        else "${day.hoursPerDay} س"
                        val pillAccent = if (day.isActive) EmeraldGreen else AmberOrange
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = pillAccent.copy(alpha = 0.12f),
                            border = BorderStroke(0.8.dp, pillAccent.copy(alpha = 0.35f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Text(
                                    text = day.name,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.text,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = hrsText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = pillAccent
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WeeklyWorkScheduleEditorDialog(
    title: String,
    subtitle: String,
    initialSchedules: List<WeeklyWorkSchedule>,
    onDismiss: () -> Unit,
    onSave: (List<WeeklyWorkSchedule>) -> Unit
) {
    val colors = LocalAppColors.current
    var groups by remember(initialSchedules) {
        mutableStateOf(
            WorkScheduleResolver.groupSchedulesByHoursAndState(initialSchedules)
        )
    }
    var showGroupForm by remember { mutableStateOf(false) }
    var editingGroup by remember { mutableStateOf<WeeklyWorkSchedule?>(null) }
    var localError by remember { mutableStateOf<String?>(null) }

    val assignedDays = remember(groups) {
        groups.filter { !it.isDeleted }.flatMap { it.daysOfWeek }.toSet()
    }
    val unassignedDays = remember(assignedDays) {
        WorkScheduleResolver.ARABIC_WEEK_DAYS.map { it.first }.filter { it !in assignedDays }
    }
    val workingDaysCount = remember(groups) {
        groups.filter { !it.isDeleted && it.isActive && it.hoursPerDay > 0.0 }
            .flatMap { it.daysOfWeek }.toSet().size
    }
    val holidayDaysCount = remember(groups) {
        groups.filter { !it.isDeleted && (!it.isActive || it.hoursPerDay <= 0.0) }
            .flatMap { it.daysOfWeek }.toSet().size
    }
    val totalWeeklyHours = remember(groups) {
        groups.filter { !it.isDeleted && it.isActive && it.hoursPerDay > 0.0 }
            .sumOf { it.hoursPerDay * it.daysOfWeek.size }
    }
    val totalLabel = if (totalWeeklyHours % 1.0 == 0.0) {
        "${totalWeeklyHours.toInt()}"
    } else {
        String.format(java.util.Locale.US, "%.1f", totalWeeklyHours)
    }

    if (showGroupForm) {
        val takenByOthers = groups
            .filter { !it.isDeleted && it.clientUuid != editingGroup?.clientUuid }
            .flatMap { it.daysOfWeek }
            .toSet()
        WorkScheduleGroupFormDialog(
            existingGroup = editingGroup,
            takenDaysByOtherGroups = takenByOthers,
            onDismiss = {
                showGroupForm = false
                editingGroup = null
            },
            onConfirm = { savedGroup ->
                groups = if (editingGroup == null) {
                    groups + savedGroup
                } else {
                    groups.map { if (it.clientUuid == editingGroup!!.clientUuid) savedGroup else it }
                }
                showGroupForm = false
                editingGroup = null
                localError = null
            }
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            shape = AppDesignTokens.ShapeDialog,
            colors = CardDefaults.cardColors(containerColor = colors.surface),
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthRegular)
                .imePadding()
                .padding(vertical = 12.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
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
                        text = "$workingDaysCount أيام دوام • $holidayDaysCount عطلة • $totalLabel ساعة/أسبوع",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = EmeraldGreen,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }

                // Quick Preset Chips
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AssistChip(
                        onClick = {
                            val now = System.currentTimeMillis()
                            groups = listOf(
                                WeeklyWorkSchedule(
                                    clientUuid = "grp-sat-thu-12",
                                    name = "دوام 12 ساعة",
                                    hoursPerDay = 12.0,
                                    daysOfWeek = setOf(
                                        java.util.Calendar.SATURDAY,
                                        java.util.Calendar.SUNDAY,
                                        java.util.Calendar.MONDAY,
                                        java.util.Calendar.TUESDAY,
                                        java.util.Calendar.WEDNESDAY,
                                        java.util.Calendar.THURSDAY
                                    ),
                                    isActive = true,
                                    updatedAt = now,
                                    syncState = "LOCAL",
                                    isDeleted = false
                                ),
                                WeeklyWorkSchedule(
                                    clientUuid = "grp-fri-6",
                                    name = "دوام الجمعة 6 ساعات",
                                    hoursPerDay = 6.0,
                                    daysOfWeek = setOf(java.util.Calendar.FRIDAY),
                                    isActive = true,
                                    updatedAt = now,
                                    syncState = "LOCAL",
                                    isDeleted = false
                                )
                            )
                            localError = null
                        },
                        label = { Text("12س السبت-الخميس + 6س الجمعة", maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                    AssistChip(
                        onClick = {
                            val now = System.currentTimeMillis()
                            groups = listOf(
                                WeeklyWorkSchedule(
                                    clientUuid = "grp-sat-thu-8",
                                    name = "دوام 8 ساعات",
                                    hoursPerDay = 8.0,
                                    daysOfWeek = setOf(
                                        java.util.Calendar.SATURDAY,
                                        java.util.Calendar.SUNDAY,
                                        java.util.Calendar.MONDAY,
                                        java.util.Calendar.TUESDAY,
                                        java.util.Calendar.WEDNESDAY,
                                        java.util.Calendar.THURSDAY
                                    ),
                                    isActive = true,
                                    updatedAt = now,
                                    syncState = "LOCAL",
                                    isDeleted = false
                                ),
                                WeeklyWorkSchedule(
                                    clientUuid = "grp-fri-off",
                                    name = "عطلة الجمعة",
                                    hoursPerDay = 0.0,
                                    daysOfWeek = setOf(java.util.Calendar.FRIDAY),
                                    isActive = false,
                                    updatedAt = now,
                                    syncState = "LOCAL",
                                    isDeleted = false
                                )
                            )
                            localError = null
                        },
                        label = { Text("8س السبت-الخميس (الجمعة عطلة)", maxLines = 1, style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }

                // Add Schedule Group Button
                Button(
                    onClick = {
                        editingGroup = null
                        showGroupForm = true
                        localError = null
                    },
                    enabled = unassignedDays.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(containerColor = EarnedBlue),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("add_work_schedule_group_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = "إضافة جدول دوام", tint = Color.White)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (unassignedDays.isNotEmpty()) "إضافة جدول دوام" else "تم تعيين جميع أيام الأسبوع",
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }

                HorizontalDivider(color = colors.border)

                if (groups.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colors.bg,
                        border = BorderStroke(1.dp, colors.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "لا توجد جداول مضافة بعد. اضغط «إضافة جدول دوام» لتحديد ساعات وأيام العمل (أو استخدم نموذجاً سريعاً أعلاه).",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSub,
                            modifier = Modifier.padding(14.dp)
                        )
                    }
                } else {
                    groups.forEach { group ->
                        val isWorking = group.isActive && group.hoursPerDay > 0.0
                        val hrLabel = if (group.hoursPerDay % 1.0 == 0.0) {
                            "${group.hoursPerDay.toInt()}"
                        } else {
                            String.format(java.util.Locale.US, "%.1f", group.hoursPerDay)
                        }
                        val accent = if (isWorking) EmeraldGreen else AmberOrange
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isWorking) colors.bg else AmberOrange.copy(alpha = 0.08f),
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("schedule_group_card_${group.clientUuid}")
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
                                        .background(accent.copy(alpha = 0.14f), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = if (isWorking) Icons.Default.Schedule else Icons.Default.BeachAccess,
                                        contentDescription = null,
                                        tint = accent,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Text(
                                        text = if (group.name.isNotBlank()) group.name else if (isWorking) "دوام $hrLabel ساعة" else "عطلة أسبوعية",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = colors.text
                                    )
                                    Text(
                                        text = WorkScheduleResolver.daysSummaryAr(group.daysOfWeek),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = colors.textSub
                                    )
                                    Text(
                                        text = if (isWorking) "$hrLabel ساعة / يوم" else "عطلة أسبوعية (بدون خصم)",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = accent
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        editingGroup = group
                                        showGroupForm = true
                                        localError = null
                                    },
                                    modifier = Modifier.testTag("edit_schedule_group_${group.clientUuid}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Edit,
                                        contentDescription = "تعديل الجدول",
                                        tint = EarnedBlue
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        groups = groups.filterNot { it.clientUuid == group.clientUuid }
                                        localError = null
                                    },
                                    modifier = Modifier.testTag("delete_schedule_group_${group.clientUuid}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Delete,
                                        contentDescription = "حذف الجدول",
                                        tint = CrimsonRed
                                    )
                                }
                            }
                        }
                    }
                }

                if (unassignedDays.isNotEmpty()) {
                    val unassignedLabel = WorkScheduleResolver.daysSummaryAr(unassignedDays.toSet())
                    Text(
                        text = "أيام غير مخصصة بعد: $unassignedLabel (تُعامل كأيام بدون دوام مجدول حتى إضافتها).",
                        style = MaterialTheme.typography.labelSmall,
                        color = AmberOrange
                    )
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
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Text("إلغاء", color = colors.text)
                    }
                    Button(
                        onClick = {
                            if (groups.isEmpty()) {
                                localError = "يرجى إضافة جدول دوام واحد على الأقل قبل الحفظ."
                                return@Button
                            }
                            val check = WorkScheduleResolver.validateScheduleList(groups)
                            check.onSuccess { onSave(it) }
                                .onFailure { localError = it.message }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                        modifier = Modifier
                            .weight(1.4f)
                            .heightIn(min = 48.dp)
                            .testTag("save_work_schedule_button")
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkScheduleGroupFormDialog(
    existingGroup: WeeklyWorkSchedule?,
    takenDaysByOtherGroups: Set<Int>,
    onDismiss: () -> Unit,
    onConfirm: (WeeklyWorkSchedule) -> Unit
) {
    val colors = LocalAppColors.current
    var isWorkingDay by remember(existingGroup) {
        mutableStateOf(existingGroup?.let { it.isActive && it.hoursPerDay > 0.0 } ?: true)
    }
    var hoursText by remember(existingGroup) {
        val h = existingGroup?.hoursPerDay?.takeIf { it > 0.0 } ?: 12.0
        mutableStateOf(if (h % 1.0 == 0.0) h.toInt().toString() else h.toString())
    }
    var nameInput by remember(existingGroup) {
        mutableStateOf(existingGroup?.name.orEmpty())
    }
    var selectedDays by remember(existingGroup, takenDaysByOtherGroups) {
        val initial = existingGroup?.daysOfWeek ?: WorkScheduleResolver.ARABIC_WEEK_DAYS
            .map { it.first }
            .filter { it !in takenDaysByOtherGroups }
            .toSet()
        mutableStateOf(initial)
    }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            shape = AppDesignTokens.ShapeDialog,
            colors = CardDefaults.cardColors(containerColor = colors.surface),
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthCompact)
                .imePadding()
                .padding(vertical = 12.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = if (existingGroup == null) "إضافة جدول دوام جديد" else "تعديل جدول الدوام",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.text
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(true to "يوم دوام", false to "عطلة أسبوعية").forEach { (working, label) ->
                        val isSel = isWorkingDay == working
                        val accent = if (working) EmeraldGreen else AmberOrange
                        Surface(
                            onClick = {
                                isWorkingDay = working
                                errorMsg = null
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSel) accent else colors.bg,
                            border = BorderStroke(1.dp, if (isSel) accent else colors.border),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag(if (working) "group_type_working" else "group_type_holiday")
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
                                Text(
                                    text = label,
                                    color = if (isSel) Color.White else colors.text,
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }
                    }
                }

                if (isWorkingDay) {
                    OutlinedTextField(
                        value = hoursText,
                        onValueChange = { raw ->
                            val cleaned = raw
                                .replace('٠', '0').replace('١', '1').replace('٢', '2')
                                .replace('٣', '3').replace('٤', '4').replace('٥', '5')
                                .replace('٦', '6').replace('٧', '7').replace('٨', '8').replace('٩', '9')
                                .replace(',', '.')
                                .filter { ch -> ch.isDigit() || ch == '.' }
                            hoursText = cleaned
                            errorMsg = null
                        },
                        label = { Text("عدد ساعات العمل اليومية (0.5 - 24)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("schedule_group_hours_input")
                    )
                }

                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it },
                    label = { Text("اسم المجموعة (اختياري)") },
                    placeholder = { Text(if (isWorkingDay) "مثلاً: دوام السبت - الخميس" else "مثلاً: عطلة الجمعة") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("schedule_group_name_input")
                )

                Text(
                    text = "اختر أيام الأسبوع لهذا الجدول:",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.textSub
                )

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WorkScheduleResolver.ARABIC_WEEK_DAYS.forEach { (dow, label) ->
                        val isTaken = dow in takenDaysByOtherGroups
                        val isSelected = dow in selectedDays
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                if (!isTaken) {
                                    selectedDays = if (isSelected) selectedDays - dow else selectedDays + dow
                                    errorMsg = null
                                }
                            },
                            enabled = !isTaken,
                            label = {
                                Text(
                                    text = if (isTaken) "$label (مُستخدم)" else label,
                                    maxLines = 1
                                )
                            },
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("schedule_group_day_chip_$dow")
                        )
                    }
                }

                errorMsg?.let { err ->
                    Text(
                        text = "⚠️ $err",
                        style = MaterialTheme.typography.bodySmall,
                        color = CrimsonRed
                    )
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Text("إلغاء", color = colors.text)
                    }
                    Button(
                        onClick = {
                            if (selectedDays.isEmpty()) {
                                errorMsg = "يرجى اختيار يوم واحد على الأقل."
                                return@Button
                            }
                            val parsedHours = if (isWorkingDay) {
                                val h = hoursText.toDoubleOrNull() ?: 0.0
                                if (h < 0.5 || h > 24.0) {
                                    errorMsg = "ساعات العمل يجب أن تكون بين 0.5 و 24 ساعة."
                                    return@Button
                                }
                                h
                            } else {
                                0.0
                            }
                            val hrLabel = if (parsedHours % 1.0 == 0.0) {
                                "${parsedHours.toInt()}"
                            } else {
                                String.format(java.util.Locale.US, "%.1f", parsedHours)
                            }
                            val finalName = nameInput.trim().ifBlank {
                                if (isWorkingDay) "دوام $hrLabel ساعة" else "عطلة أسبوعية"
                            }
                            onConfirm(
                                WeeklyWorkSchedule(
                                    clientUuid = existingGroup?.clientUuid ?: "grp-${java.util.UUID.randomUUID().toString().take(8)}",
                                    name = finalName,
                                    hoursPerDay = parsedHours,
                                    daysOfWeek = selectedDays,
                                    isActive = isWorkingDay,
                                    updatedAt = System.currentTimeMillis(),
                                    syncState = "LOCAL",
                                    isDeleted = false
                                )
                            )
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = if (isWorkingDay) EmeraldGreen else AmberOrange),
                        modifier = Modifier
                            .weight(1.3f)
                            .heightIn(min = 48.dp)
                            .testTag("confirm_schedule_group_button")
                    ) {
                        Text(
                            text = if (existingGroup == null) "إضافة" else "حفظ التعديل",
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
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
    onShare: (() -> Unit)? = null,
    onPrint: () -> Unit
) {
    val colors = LocalAppColors.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = colors.surface,
            shape = AppDesignTokens.ShapeDialog,
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthWide)
                .fillMaxHeight(AppDesignTokens.DialogMaxHeightFraction)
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
                        color = colors.text,
                        modifier = Modifier.weight(1f)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (onShare != null) {
                            OutlinedButton(
                                onClick = onShare,
                                border = BorderStroke(1.dp, EarnedBlue),
                                modifier = Modifier.heightIn(min = 48.dp).testTag("preview_share_statement_button")
                            ) {
                                Icon(Icons.Default.Share, contentDescription = "مشاركة كشف الحساب", tint = EarnedBlue, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("مشاركة", color = EarnedBlue, fontWeight = FontWeight.Bold)
                            }
                        }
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
