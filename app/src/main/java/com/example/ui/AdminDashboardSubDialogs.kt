package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import com.example.sync.AccountStatus
import com.example.sync.AccountTier
import com.example.sync.AdminPaymentDto
import com.example.sync.AdminPlanDto
import com.example.sync.AdminUserDto
import com.example.sync.MoneyUtils
import com.example.ui.theme.AmberOrange
import com.example.ui.theme.AppDesignTokens
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.EarnedBlue
import com.example.ui.theme.EmeraldGreen
import com.example.util.InviteReferralHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun AdminUserManageModal(
    user: AdminUserDto,
    plans: List<AdminPlanDto>,
    isBusy: Boolean,
    isOnline: Boolean,
    onUpdateUserAccess: (
        userId: String,
        accountStatus: String,
        accessUntilMs: Long?,
        trialOperationsLimit: Int?,
        graceDays: Int,
        adminNote: String,
        reason: String
    ) -> Unit,
    onManualActivate: (
        userId: String,
        planId: String?,
        customDays: Int?,
        reason: String
    ) -> Unit,
    onUpdateUserTier: ((
        userId: String,
        accountTier: String,
        maxWorkers: Int,
        reason: String
    ) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val dateFmt = remember { SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US) }
    val oneDayMs = 86_400_000L

    var selectedStatus by remember(user.id) { mutableStateOf(user.rawStatus.ifBlank { user.accountStatus }) }
    var selectedTier by remember(user.id) {
        mutableStateOf(if (user.accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)) AccountTier.ENTERPRISE else AccountTier.INDIVIDUAL)
    }
    var maxWorkersText by remember(user.id) { mutableStateOf(user.maxWorkers.coerceAtLeast(1).toString()) }
    var daysFromNowText by remember(user.id) {
        val remDays = user.accessUntilMs?.let { ((it - System.currentTimeMillis()) / oneDayMs).coerceAtLeast(0L) } ?: 15L
        mutableStateOf(remDays.toString())
    }
    var opsLimitText by remember(user.id) { mutableStateOf(user.trialOperationsLimit?.toString().orEmpty()) }
    var graceDaysText by remember(user.id) { mutableStateOf(user.graceDays.toString()) }
    var adminNote by remember(user.id) { mutableStateOf(user.adminNote) }
    var reason by remember(user.id) { mutableStateOf("تحديث من إدارة التطبيق") }
    var validationError by remember { mutableStateOf<String?>(null) }

    val statusChoices = listOf(
        AccountStatus.ACTIVE to "نشط",
        AccountStatus.TRIAL to "تجريبي",
        AccountStatus.GRACE_PERIOD to "فترة سماح",
        AccountStatus.EXPIRED to "منتهي",
        AccountStatus.SUSPENDED to "موقوف",
        AccountStatus.BLOCKED to "محظور"
    )

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthRegular)
                .imePadding()
                .testTag("admin_user_manage_dialog"),
            shape = AppDesignTokens.ShapeDialog,
            color = LocalAppColors.current.surface,
            border = BorderStroke(1.dp, LocalAppColors.current.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "إدارة صلاحية المستخدم",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = LocalAppColors.current.text
                        )
                        Text(
                            text = InviteReferralHelper.cleanDisplayName(user.displayName)
                                .ifBlank { user.email.ifBlank { user.phone.ifBlank { user.localUserId } } },
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalAppColors.current.textMuted
                        )
                    }
                    TextButton(onClick = onDismiss) {
                        Text("إغلاق", color = LocalAppColors.current.textSub)
                    }
                }

                // Trial, License & Linked Devices Info Box
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = LocalAppColors.current.bg,
                    border = BorderStroke(1.dp, LocalAppColors.current.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_user_license_details_card")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "تفاصيل التجربة والترخيص والأجهزة (${user.devices.size})",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = EarnedBlue
                        )
                        Text(
                            text = "بدء التجربة: ${user.trialStartedAtMs?.let { dateFmt.format(Date(it)) } ?: "—"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalAppColors.current.textSub
                        )
                        Text(
                            text = "نهاية التجربة: ${user.trialEndsAtMs?.let { dateFmt.format(Date(it)) } ?: "—"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalAppColors.current.textSub
                        )
                        Text(
                            text = "الصلاحية الحالية حتى: ${user.accessUntilMs?.let { dateFmt.format(Date(it)) } ?: "—"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalAppColors.current.text
                        )
                        Text(
                            text = "آخر مزامنة: ${user.lastSyncAtMs?.let { dateFmt.format(Date(it)) } ?: "—"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = LocalAppColors.current.textMuted
                        )
                        if (user.devices.isNotEmpty()) {
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 4.dp),
                                color = LocalAppColors.current.border.copy(alpha = 0.4f)
                            )
                            user.devices.forEach { dev ->
                                val model = dev.deviceModel.ifBlank { "جهاز غير مسمى" }
                                val os = dev.osVersion.ifBlank { "—" }
                                val seen = dev.lastSeenAtMs?.let { dateFmt.format(Date(it)) } ?: "—"
                                Text(
                                    text = "📱 $model • Android $os • ${dev.deviceId.take(12)} • آخر ظهور: $seen",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LocalAppColors.current.textSub
                                )
                            }
                        } else {
                            Text(
                                text = "📱 لا توجد أجهزة مرتبطة مسجلة بعد",
                                style = MaterialTheme.typography.labelSmall,
                                color = LocalAppColors.current.textMuted
                            )
                        }
                    }
                }

                // Quick manual activation buttons (Monthly / Yearly / Plans)
                Text(
                    text = "تفعيل اشتراك يدوي سريع",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = EmeraldGreen
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            val monthlyPlan = plans.firstOrNull { it.billingPeriod.equals("MONTHLY", ignoreCase = true) }
                            onManualActivate(
                                user.id,
                                monthlyPlan?.id,
                                30,
                                reason.ifBlank { "تفعيل يدوي شهري (30 يوم)" }
                            )
                        },
                        enabled = !isBusy && isOnline,
                        colors = ButtonDefaults.buttonColors(containerColor = EarnedBlue),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("admin_activate_monthly_button")
                    ) {
                        Text("تفعيل شهري (30 يوم)", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = {
                            val yearlyPlan = plans.firstOrNull { it.billingPeriod.equals("YEARLY", ignoreCase = true) }
                            onManualActivate(
                                user.id,
                                yearlyPlan?.id,
                                365,
                                reason.ifBlank { "تفعيل يدوي سنوي (365 يوم)" }
                            )
                        },
                        enabled = !isBusy && isOnline,
                        colors = ButtonDefaults.buttonColors(containerColor = AmberOrange),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("admin_activate_yearly_button")
                    ) {
                        Text("تفعيل سنوي (365 يوم)", color = Color.Black, fontWeight = FontWeight.Bold)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val baseMs = maxOf(System.currentTimeMillis(), user.accessUntilMs ?: 0L)
                            val opsLimit = opsLimitText.trim().takeIf { it.isNotBlank() }?.toIntOrNull()
                            val grace = graceDaysText.trim().toIntOrNull() ?: user.graceDays
                            onUpdateUserAccess(
                                user.id,
                                AccountStatus.ACTIVE,
                                baseMs + 15L * oneDayMs,
                                opsLimit,
                                grace,
                                adminNote.trim(),
                                reason.trim().ifBlank { "تمديد الترخيص 15 يوماً إضافية" }
                            )
                        },
                        enabled = !isBusy && isOnline,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("admin_extend_15_days_button")
                    ) {
                        Text("تمديد +15 يوم", color = EmeraldGreen, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = {
                            onUpdateUserAccess(
                                user.id,
                                AccountStatus.EXPIRED,
                                System.currentTimeMillis() - 1000L,
                                0,
                                0,
                                adminNote.trim(),
                                reason.trim().ifBlank { "إلغاء الترخيص فوراً من لوحة الإدارة" }
                            )
                        },
                        enabled = !isBusy && isOnline,
                        border = BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("admin_revoke_license_button")
                    ) {
                        Text("إلغاء الترخيص فوراً", color = CrimsonRed, fontWeight = FontWeight.Bold)
                    }
                }

                HorizontalDivider(color = LocalAppColors.current.border.copy(alpha = 0.4f))

                Text(
                    text = "تعديل الحالة والصلاحية",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = LocalAppColors.current.text
                )
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    statusChoices.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            pair.forEach { (code, label) ->
                                FilterChip(
                                    selected = selectedStatus == code,
                                    onClick = { selectedStatus = code },
                                    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("admin_status_chip_$code")
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = daysFromNowText,
                    onValueChange = { daysFromNowText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("مدة الصلاحية بالأيام من الآن (الحالي حتى: ${user.accessUntilMs?.let { dateFmt.format(Date(it)) } ?: "—"})") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_user_days_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = opsLimitText,
                        onValueChange = { opsLimitText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("حد العمليات (فارغ=مفتوح)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = graceDaysText,
                        onValueChange = { graceDaysText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("أيام السماح") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                OutlinedTextField(
                    value = adminNote,
                    onValueChange = { adminNote = it },
                    label = { Text("ملاحظة تظهر للمستخدم") },
                    singleLine = false,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )

                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it },
                    label = { Text("سبب الإجراء (يُحفظ في سجل الأدمن)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                validationError?.let { err ->
                    Text(err, color = CrimsonRed, style = MaterialTheme.typography.bodySmall)
                }

                Button(
                    onClick = {
                        val days = daysFromNowText.toLongOrNull()
                        val targetAccessMs = if (days != null) {
                            System.currentTimeMillis() + days * oneDayMs
                        } else {
                            user.accessUntilMs ?: (System.currentTimeMillis() + 30L * oneDayMs)
                        }
                        val opsLimit = opsLimitText.trim().takeIf { it.isNotBlank() }?.toIntOrNull()
                        val grace = graceDaysText.trim().toIntOrNull() ?: user.graceDays
                        onUpdateUserAccess(
                            user.id,
                            selectedStatus,
                            targetAccessMs,
                            opsLimit,
                            grace,
                            adminNote.trim(),
                            reason.trim().ifBlank { "تحديث من لوحة الإدارة" }
                        )
                    },
                    enabled = !isBusy && isOnline,
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("admin_save_user_access_button")
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                    } else {
                        Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("حفظ التغييرات", fontWeight = FontWeight.Bold)
                    }
                }

                if (onUpdateUserTier != null) {
                    HorizontalDivider(color = LocalAppColors.current.border.copy(alpha = 0.4f))
                    Text(
                        text = "نوع الحساب والحد الأقصى للعمال",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = EarnedBlue
                    )
                    Text(
                        text = "العمال المسجلون حالياً: ${user.workersCount} من ${user.maxWorkers}",
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalAppColors.current.textSub
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = selectedTier == AccountTier.INDIVIDUAL,
                            onClick = {
                                selectedTier = AccountTier.INDIVIDUAL
                                maxWorkersText = "1"
                            },
                            label = { Text("فردي (عامل واحد)") },
                            modifier = Modifier.weight(1f).testTag("admin_user_tier_individual")
                        )
                        FilterChip(
                            selected = selectedTier == AccountTier.ENTERPRISE,
                            onClick = {
                                selectedTier = AccountTier.ENTERPRISE
                                if ((maxWorkersText.toIntOrNull() ?: 1) <= 1) {
                                    maxWorkersText = "5"
                                }
                            },
                            label = { Text("مؤسسة (متعدد)") },
                            modifier = Modifier.weight(1f).testTag("admin_user_tier_enterprise")
                        )
                    }
                    OutlinedTextField(
                        value = maxWorkersText,
                        onValueChange = { maxWorkersText = it.filter { ch -> ch.isDigit() } },
                        enabled = selectedTier == AccountTier.ENTERPRISE,
                        label = { Text("الحد الأقصى للعمال") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("admin_user_max_workers_input")
                    )
                    OutlinedButton(
                        onClick = {
                            val resolvedMax = if (selectedTier == AccountTier.ENTERPRISE) {
                                (maxWorkersText.toIntOrNull() ?: 5).coerceAtLeast(1)
                            } else {
                                1
                            }
                            onUpdateUserTier(
                                user.id,
                                selectedTier,
                                resolvedMax,
                                reason.trim().ifBlank { "تحديث نوع الحساب من لوحة الإدارة" }
                            )
                        },
                        enabled = !isBusy && isOnline,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("admin_save_user_tier_button")
                    ) {
                        Text("تحديث نوع الحساب وحد العمال", fontWeight = FontWeight.Bold, color = EarnedBlue)
                    }
                }
            }
        }
    }
}

@Composable
internal fun AdminPlanEditorModal(
    existingPlan: AdminPlanDto?,
    isBusy: Boolean,
    isOnline: Boolean,
    onSavePlan: (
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
        currencySymbol: String
    ) -> Unit,
    onSavePlanExtended: ((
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
        features: String
    ) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    var code by remember(existingPlan?.id) { mutableStateOf(existingPlan?.code.orEmpty()) }
    var name by remember(existingPlan?.id) { mutableStateOf(existingPlan?.name.orEmpty()) }
    var description by remember(existingPlan?.id) { mutableStateOf(existingPlan?.description.orEmpty()) }
    var billingPeriod by remember(existingPlan?.id) { mutableStateOf(existingPlan?.billingPeriod ?: "MONTHLY") }
    var priceText by remember(existingPlan?.id) {
        mutableStateOf(existingPlan?.price?.let { MoneyUtils.formatNumber2(it) } ?: "3000.00")
    }
    var currency by remember(existingPlan?.id) {
        mutableStateOf(existingPlan?.currency?.let { MoneyUtils.normalizePlanCurrency(it) } ?: MoneyUtils.DEFAULT_CURRENCY_CODE)
    }
    var currencyName by remember(existingPlan?.id) {
        val meta = MoneyUtils.getCurrencyMetadata(currency, existingPlan?.currencyName, existingPlan?.currencySymbol)
        mutableStateOf(meta.name)
    }
    var currencySymbol by remember(existingPlan?.id) {
        val meta = MoneyUtils.getCurrencyMetadata(currency, existingPlan?.currencyName, existingPlan?.currencySymbol)
        mutableStateOf(meta.symbol)
    }
    var durationDaysText by remember(existingPlan?.id) { mutableStateOf(existingPlan?.durationDays?.toString() ?: "30") }
    var discountText by remember(existingPlan?.id) { mutableStateOf(existingPlan?.discountPercent?.toString() ?: "0") }
    var accountTier by remember(existingPlan?.id) {
        mutableStateOf(if (existingPlan?.accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)) AccountTier.ENTERPRISE else AccountTier.INDIVIDUAL)
    }
    var maxWorkersText by remember(existingPlan?.id) {
        mutableStateOf((existingPlan?.maxWorkers ?: 1).coerceAtLeast(1).toString())
    }
    var operationsLimitText by remember(existingPlan?.id) {
        mutableStateOf(existingPlan?.operationsLimit?.toString().orEmpty())
    }
    var featuresText by remember(existingPlan?.id) { mutableStateOf(existingPlan?.features.orEmpty()) }
    var isActive by remember(existingPlan?.id) { mutableStateOf(existingPlan?.isActive ?: true) }
    var validationError by remember { mutableStateOf<String?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthRegular)
                .imePadding()
                .testTag("admin_plan_editor_dialog"),
            shape = AppDesignTokens.ShapeDialog,
            color = LocalAppColors.current.surface,
            border = BorderStroke(1.dp, LocalAppColors.current.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (existingPlan == null) "إضافة باقة اشتراك جديدة" else "تعديل الباقة: ${existingPlan.name}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = LocalAppColors.current.text
                    )
                    TextButton(onClick = onDismiss) {
                        Text("إغلاق", color = LocalAppColors.current.textSub)
                    }
                }

                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    enabled = existingPlan == null,
                    label = { Text("الكود الفريد (مثال: monthly_pro)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_plan_code_input")
                )

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("اسم الباقة") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_plan_name_input")
                )

                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("وصف المزايا") },
                    singleLine = false,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )

                Text("دورة الاشتراك", style = MaterialTheme.typography.labelLarge, color = LocalAppColors.current.text)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("MONTHLY" to "شهري", "YEARLY" to "سنوي", "CUSTOM" to "مخصص").forEach { (periodCode, periodLabel) ->
                        FilterChip(
                            selected = billingPeriod == periodCode,
                            onClick = { billingPeriod = periodCode },
                            label = { Text(periodLabel) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                OutlinedTextField(
                    value = priceText,
                    onValueChange = { priceText = it },
                    label = { Text("السعر") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_plan_price_input")
                )

                Text("العملة المعتمدة", style = MaterialTheme.typography.labelLarge, color = LocalAppColors.current.text)
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_plan_currency_row")
                ) {
                    items(MoneyUtils.APPROVED_PLAN_CURRENCIES.toList()) { currCode ->
                        val meta = MoneyUtils.getCurrencyMetadata(currCode)
                        FilterChip(
                            selected = currency.equals(currCode, ignoreCase = true),
                            onClick = {
                                currency = currCode
                                currencyName = meta.name
                                currencySymbol = meta.symbol
                            },
                            label = { Text("$currCode (${meta.symbol})") },
                            modifier = Modifier.testTag("admin_plan_currency_chip_$currCode")
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = currencyName,
                        onValueChange = { currencyName = it },
                        label = { Text("اسم العملة") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1.4f)
                            .testTag("admin_plan_currency_name_input")
                    )
                    OutlinedTextField(
                        value = currencySymbol,
                        onValueChange = { currencySymbol = it },
                        label = { Text("رمز العملة") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("admin_plan_currency_symbol_input")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = durationDaysText,
                        onValueChange = { durationDaysText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("المدة (أيام)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("admin_plan_days_input")
                    )
                    OutlinedTextField(
                        value = discountText,
                        onValueChange = { discountText = it },
                        label = { Text("الخصم %") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                Text("الفئة وحدود الباقة", style = MaterialTheme.typography.labelLarge, color = LocalAppColors.current.text)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = accountTier == AccountTier.INDIVIDUAL,
                        onClick = {
                            accountTier = AccountTier.INDIVIDUAL
                            maxWorkersText = "1"
                        },
                        label = { Text("فردي (عامل واحد)") },
                        modifier = Modifier.weight(1f).testTag("admin_plan_tier_individual")
                    )
                    FilterChip(
                        selected = accountTier == AccountTier.ENTERPRISE,
                        onClick = {
                            accountTier = AccountTier.ENTERPRISE
                            if ((maxWorkersText.toIntOrNull() ?: 1) <= 1) {
                                maxWorkersText = "10"
                            }
                        },
                        label = { Text("مؤسسة (متعدد)") },
                        modifier = Modifier.weight(1f).testTag("admin_plan_tier_enterprise")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = maxWorkersText,
                        onValueChange = { maxWorkersText = it.filter { ch -> ch.isDigit() } },
                        enabled = accountTier == AccountTier.ENTERPRISE,
                        label = { Text("عدد العمال المسموح") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("admin_plan_max_workers_input")
                    )
                    OutlinedTextField(
                        value = operationsLimitText,
                        onValueChange = { operationsLimitText = it.filter { ch -> ch.isDigit() } },
                        label = { Text("حد العمليات (فارغ=مفتوح)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f).testTag("admin_plan_ops_limit_input")
                    )
                }

                OutlinedTextField(
                    value = featuresText,
                    onValueChange = { featuresText = it },
                    label = { Text("مميزات الباقة (تفصل بفاصلة أو سطر)") },
                    singleLine = false,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth().testTag("admin_plan_features_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isActive) "حالة الباقة: فعّالة وتظهر للمستخدمين" else "حالة الباقة: معطّلة",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isActive) EmeraldGreen else CrimsonRed,
                        fontWeight = FontWeight.SemiBold
                    )
                    Switch(
                        checked = isActive,
                        onCheckedChange = { isActive = it },
                        modifier = Modifier.testTag("admin_plan_active_switch")
                    )
                }

                validationError?.let { err ->
                    Text(err, color = CrimsonRed, style = MaterialTheme.typography.bodySmall)
                }

                Button(
                    onClick = {
                        val cleanCode = code.trim()
                        val cleanName = name.trim()
                        val priceVal = priceText.trim().toDoubleOrNull()
                        val daysVal = durationDaysText.trim().toIntOrNull()
                        val discountVal = discountText.trim().toDoubleOrNull() ?: 0.0
                        val normalizedCurr = currency.trim().uppercase(Locale.US)
                        val resolvedMaxWorkers = if (accountTier == AccountTier.ENTERPRISE) {
                            (maxWorkersText.trim().toIntOrNull() ?: 10).coerceAtLeast(1)
                        } else {
                            1
                        }
                        val resolvedOpsLimit = operationsLimitText.trim().takeIf { it.isNotBlank() }?.toIntOrNull()
                        when {
                            cleanCode.isBlank() || cleanName.isBlank() -> {
                                validationError = "يرجى إدخال الكود واسم الباقة"
                            }
                            priceVal == null || priceVal < 0.0 -> {
                                validationError = "يرجى إدخال سعر صحيح"
                            }
                            !MoneyUtils.isApprovedPlanCurrency(normalizedCurr) -> {
                                validationError = "العملة غير معتمدة؛ يرجى اختيار عملة من القائمة"
                            }
                            daysVal == null || daysVal <= 0 -> {
                                validationError = "يرجى إدخال عدد أيام أكبر من صفر"
                            }
                            discountVal < 0.0 || discountVal > 100.0 -> {
                                validationError = "نسبة الخصم يجب أن تكون بين 0 و 100"
                            }
                            else -> {
                                validationError = null
                                val resolvedMeta = MoneyUtils.getCurrencyMetadata(normalizedCurr, currencyName, currencySymbol)
                                if (onSavePlanExtended != null) {
                                    onSavePlanExtended(
                                        existingPlan?.id,
                                        cleanCode,
                                        cleanName,
                                        description.trim(),
                                        billingPeriod,
                                        MoneyUtils.roundMoney2(priceVal),
                                        normalizedCurr,
                                        daysVal,
                                        MoneyUtils.roundMoney2(discountVal),
                                        isActive,
                                        resolvedMeta.name,
                                        resolvedMeta.symbol,
                                        accountTier,
                                        resolvedMaxWorkers,
                                        resolvedOpsLimit,
                                        featuresText.trim()
                                    )
                                } else {
                                    onSavePlan(
                                        existingPlan?.id,
                                        cleanCode,
                                        cleanName,
                                        description.trim(),
                                        billingPeriod,
                                        MoneyUtils.roundMoney2(priceVal),
                                        normalizedCurr,
                                        daysVal,
                                        MoneyUtils.roundMoney2(discountVal),
                                        isActive,
                                        resolvedMeta.name,
                                        resolvedMeta.symbol
                                    )
                                }
                            }
                        }
                    },
                    enabled = !isBusy && isOnline,
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("admin_save_plan_button")
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                    } else {
                        Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("حفظ الباقة", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

@Composable
internal fun AdminPaymentReviewModal(
    payment: AdminPaymentDto,
    isBusy: Boolean,
    isOnline: Boolean,
    onReviewDecision: (
        paymentId: String,
        decision: String,
        customDays: Int?,
        customExpiresAtMs: Long?,
        rejectionReason: String
    ) -> Unit,
    onDismiss: () -> Unit
) {
    var customDaysText by remember(payment.id) { mutableStateOf("") }
    var rejectionReason by remember(payment.id) { mutableStateOf(payment.adminRejectionReason) }
    var validationError by remember { mutableStateOf<String?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthRegular)
                .imePadding()
                .testTag("admin_review_payment_dialog"),
            shape = AppDesignTokens.ShapeDialog,
            color = LocalAppColors.current.surface,
            border = BorderStroke(1.dp, LocalAppColors.current.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "مراجعة طلب دفع / حوالة",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = LocalAppColors.current.text
                    )
                    TextButton(onClick = onDismiss) {
                        Text("إغلاق", color = LocalAppColors.current.textSub)
                    }
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = LocalAppColors.current.bg,
                    border = BorderStroke(1.dp, LocalAppColors.current.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "المستخدم: ${InviteReferralHelper.cleanDisplayName(payment.userName).ifBlank { payment.userPhone.ifBlank { payment.userEmail } }}",
                            fontWeight = FontWeight.Bold,
                            color = LocalAppColors.current.text
                        )
                        if (payment.userPhone.isNotBlank()) {
                            PhoneWithCarrierBadge(
                                rawPhone = payment.userPhone,
                                textStyle = MaterialTheme.typography.bodySmall,
                                textColor = LocalAppColors.current.textSub,
                                compact = true
                            )
                        }
                        Text(
                            text = "الباقة: ${payment.planName.ifBlank { translateBillingPeriod(payment.billingPeriod) }} • المبلغ: ${MoneyUtils.formatPlanDisplayPrice(payment.amount, payment.currency, payment.currencyName, payment.currencySymbol)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = EmeraldGreen,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "رقم الحوالة / المرجع: ${payment.transferReference.ifBlank { "غير مدخل" }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalAppColors.current.text
                        )
                        if (payment.userNote.isNotBlank()) {
                            Text(
                                text = "ملاحظة المستخدم: ${payment.userNote}",
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalAppColors.current.textSub
                            )
                        }
                        Text(
                            text = "الحالة الحالية: ${translatePaymentStatus(payment.status)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = AmberOrange
                        )
                    }
                }

                OutlinedTextField(
                    value = customDaysText,
                    onValueChange = { customDaysText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("مدة مخصصة بالأيام عند الموافقة (اختياري - افتراضي حسب الباقة)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_review_custom_days_input")
                )

                OutlinedTextField(
                    value = rejectionReason,
                    onValueChange = { rejectionReason = it },
                    label = { Text("سبب الرفض (مطلوب عند رفض الحوالة - يظهر للمستخدم)") },
                    singleLine = false,
                    maxLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("admin_review_reject_reason_input")
                )

                validationError?.let { err ->
                    Text(err, color = CrimsonRed, style = MaterialTheme.typography.bodySmall)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            validationError = null
                            val daysOverride = customDaysText.trim().toIntOrNull()
                            onReviewDecision(payment.id, "APPROVE", daysOverride, null, "")
                        },
                        enabled = !isBusy && isOnline,
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("admin_approve_payment_button")
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("موافقة وتفعيل", fontWeight = FontWeight.Bold)
                    }

                    Button(
                        onClick = {
                            val cleanReason = rejectionReason.trim()
                            if (cleanReason.isBlank()) {
                                validationError = "يرجى كتابة سبب الرفض ليظهر للمستخدم"
                            } else {
                                validationError = null
                                onReviewDecision(payment.id, "REJECT", null, null, cleanReason)
                            }
                        },
                        enabled = !isBusy && isOnline,
                        colors = ButtonDefaults.buttonColors(containerColor = CrimsonRed),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("admin_reject_payment_button")
                    ) {
                        Icon(Icons.Default.Cancel, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("رفض الطلب", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
