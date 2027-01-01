package com.example.ui

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.sync.SupabaseClient
import com.example.ui.theme.AmberOrange
import com.example.ui.theme.AppDesignTokens
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.EmeraldGreen
import com.example.ui.theme.LocalBrandColors
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.launch

internal const val ADMIN_CODE_WHATSAPP_NUMBER = "967778383570"
private val SEAT_PRESETS = listOf(1, 3, 5)
private val DURATION_PRESETS = listOf(30, 90, 180, 365)

internal fun validateAdminCodeParams(
    rawCode: String,
    seatsCount: Int,
    durationDays: Int,
    expiryDays: Int
): String? {
    val cleanCode = rawCode.trim().uppercase(Locale.US)
    return when {
        cleanCode.length < 4 -> "أدخل كوداً مكوناً من 4 أحرف على الأقل."
        seatsCount !in 1..50 -> "عدد المقاعد يجب أن يكون بين 1 و 50."
        durationDays < 1 -> "مدة الاشتراك بالأيام يجب أن تكون 1 على الأقل."
        expiryDays < 1 -> "صلاحية الكود يجب أن تكون في المستقبل (يوم واحد على الأقل)."
        else -> null
    }
}

internal suspend fun issueActivationCodeWithRetry(
    initialCode: String,
    generateNextCode: () -> String = { SupabaseClient.generateActivationCode() },
    issueCall: suspend (code: String) -> SupabaseClient.ActivationCodeIssueResult
): SupabaseClient.ActivationCodeIssueResult {
    val first = issueCall(initialCode)
    if (first.ok || !first.errorCode.equals("CODE_EXISTS", ignoreCase = true)) {
        return first
    }
    val retryCode = generateNextCode()
    return issueCall(retryCode)
}

internal fun formatActivationCodeShareText(
    code: String,
    seatsCount: Int,
    durationDays: Int
): String = buildString {
    append("كود تفعيل تطبيق حساب العامل الذكي:\n")
    append(code.trim().uppercase(Locale.US))
    append("\n")
    append("المقاعد: $seatsCount • المدة: $durationDays يوماً")
    if (seatsCount > 1) append(" (فئة المؤسسة)")
}

internal fun buildActivationCodeWhatsAppUrl(
    code: String,
    seatsCount: Int,
    durationDays: Int,
    phoneNumber: String = ADMIN_CODE_WHATSAPP_NUMBER
): String {
    val text = formatActivationCodeShareText(code, seatsCount, durationDays)
    val encoded = URLEncoder.encode(text, "UTF-8")
    return "https://wa.me/$phoneNumber?text=$encoded"
}

internal fun formatIsoDateDdMmYyyy(rawIso: String): String {
    val trimmed = rawIso.trim()
    if (trimmed.isBlank()) return "—"
    val datePart = trimmed.take(10)
    val parts = datePart.split("-")
    return if (parts.size == 3 && parts[0].length == 4) {
        "${parts[2]}/${parts[1]}/${parts[0]}"
    } else {
        datePart
    }
}

internal fun formatActivationCodeUsageStatus(item: SupabaseClient.AdminActivationCodeItemDto): String {
    if (item.redeemedAt.isBlank()) return "غير مستعمل"
    val who = item.redeemedByEmail.ifBlank { "مستخدم" }
    val whenText = formatIsoDateDdMmYyyy(item.redeemedAt)
    return "مستعمل — بواسطة $who بتاريخ $whenText"
}

internal fun formatIsoUtcAfterDays(days: Int, nowMs: Long = System.currentTimeMillis()): String {
    val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
    fmt.timeZone = TimeZone.getTimeZone("UTC")
    return fmt.format(Date(nowMs + days.coerceAtLeast(1).toLong() * 86_400_000L))
}

@Composable
fun AdminIssueActivationCodeModal(
    isOnline: Boolean,
    onDismiss: () -> Unit
) {
    val colors = LocalAppColors.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = 600.dp)
                .imePadding()
                .testTag("admin_issue_activation_code_modal"),
            shape = AppDesignTokens.ShapeDialog,
            color = colors.surface,
            border = BorderStroke(1.dp, colors.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                BrandModalSheetHeader(
                    title = "إصدار كود تفعيل",
                    subtitle = "كود يستخدم مرة واحدة مع عدد مقاعد ومدة وصلاحية",
                    onDismiss = onDismiss,
                    showHandle = true,
                    closeTestTag = "admin_issue_code_close_button"
                )
                AdminActivationCodesPanel(isOnline = isOnline)
            }
        }
    }
}

@Composable
fun AdminActivationCodesPanel(
    isOnline: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val colors = LocalAppColors.current
    val brand = LocalBrandColors.current

    var codeInput by remember { mutableStateOf(SupabaseClient.generateActivationCode()) }
    var seatsInput by remember { mutableStateOf("1") }
    var durationDaysInput by remember { mutableStateOf("30") }
    var expiryDaysInput by remember { mutableStateOf("30") }
    var noteInput by remember { mutableStateOf("") }

    var isSubmitting by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var issuedResult by remember { mutableStateOf<SupabaseClient.ActivationCodeIssueResult?>(null) }
    var copiedNotice by remember { mutableStateOf(false) }

    var codesList by remember { mutableStateOf<List<SupabaseClient.AdminActivationCodeItemDto>>(emptyList()) }
    var isLoadingList by remember { mutableStateOf(false) }
    var listError by remember { mutableStateOf<String?>(null) }

    val parsedSeats = seatsInput.trim().toIntOrNull() ?: 0
    val parsedDuration = durationDaysInput.trim().toIntOrNull() ?: 0
    val parsedExpiryDays = expiryDaysInput.trim().toIntOrNull() ?: 0
    val expiryPreview = remember(parsedExpiryDays) {
        if (parsedExpiryDays >= 1) formatIsoDateDdMmYyyy(formatIsoUtcAfterDays(parsedExpiryDays)) else "غير صالح"
    }

    fun refreshCodesList() {
        if (!isOnline) {
            listError = "لا يوجد اتصال بالإنترنت لجلب قائمة الأكواد."
            return
        }
        isLoadingList = true
        listError = null
        scope.launch {
            val res = SupabaseClient.listAdminActivationCodes(context, limit = 100)
            isLoadingList = false
            if (res.ok) {
                codesList = res.items
            } else {
                listError = res.messageAr
            }
        }
    }

    LaunchedEffect(isOnline) {
        if (isOnline) refreshCodesList()
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Code input + Generate
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = codeInput,
                onValueChange = {
                    codeInput = it.uppercase(Locale.US).take(32)
                    errorText = null
                    copiedNotice = false
                },
                label = { Text("الكود") },
                singleLine = true,
                enabled = !isSubmitting,
                leadingIcon = { Icon(Icons.Default.VpnKey, contentDescription = null) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("admin_code_input")
            )
            OutlinedButton(
                onClick = {
                    codeInput = SupabaseClient.generateActivationCode()
                    errorText = null
                    copiedNotice = false
                },
                enabled = !isSubmitting,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .heightIn(min = 52.dp)
                    .testTag("admin_generate_code_button")
            ) {
                Icon(
                    imageVector = Icons.Default.AutoFixHigh,
                    contentDescription = "توليد كود تلقائي",
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("توليد")
            }
        }

        // Seats presets (1 / 3 / 5) + free input (1..50)
        Text(
            text = "عدد المقاعد (1 – 50)",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = brand.textPrimary
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SEAT_PRESETS.forEach { preset ->
                FilterChip(
                    selected = parsedSeats == preset,
                    onClick = {
                        seatsInput = preset.toString()
                        errorText = null
                    },
                    label = { Text("$preset", fontWeight = FontWeight.Bold) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = EmeraldGreen.copy(alpha = 0.2f),
                        selectedLabelColor = EmeraldGreen
                    ),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("admin_seats_preset_$preset")
                )
            }
            OutlinedTextField(
                value = seatsInput,
                onValueChange = {
                    seatsInput = it.filter { ch -> ch.isDigit() }.take(2)
                    errorText = null
                },
                label = { Text("حر") },
                singleLine = true,
                enabled = !isSubmitting,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .weight(1f)
                    .testTag("admin_code_seats_input")
            )
        }
        if (parsedSeats > 1) {
            Text(
                text = "سيُرقّي هذا الكود الحساب إلى فئة المؤسسة (ENTERPRISE) ويفتح $parsedSeats مقاعد إضافية.",
                style = MaterialTheme.typography.labelSmall,
                color = EmeraldGreen
            )
        }

        // Duration presets (30 / 90 / 180 / 365) + free input
        Text(
            text = "مدة الاشتراك بالأيام",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = brand.textPrimary
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DURATION_PRESETS.forEach { preset ->
                FilterChip(
                    selected = parsedDuration == preset,
                    onClick = {
                        durationDaysInput = preset.toString()
                        errorText = null
                    },
                    label = { Text("$preset", maxLines = 1) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = EmeraldGreen.copy(alpha = 0.2f),
                        selectedLabelColor = EmeraldGreen
                    ),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("admin_duration_preset_$preset")
                )
            }
        }
        OutlinedTextField(
            value = durationDaysInput,
            onValueChange = {
                durationDaysInput = it.filter { ch -> ch.isDigit() }.take(4)
                errorText = null
            },
            label = { Text("مدة الاشتراك (أيام)") },
            singleLine = true,
            enabled = !isSubmitting,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("admin_code_duration_input")
        )

        // Separate Code Expiry (use-by window, distinct from subscription duration)
        OutlinedTextField(
            value = expiryDaysInput,
            onValueChange = {
                expiryDaysInput = it.filter { ch -> ch.isDigit() }.take(3)
                errorText = null
            },
            label = { Text("صلاحية الكود (يُستخدم قبل — بالأيام من اليوم)") },
            supportingText = { Text("ينتهي قبول الكود في: $expiryPreview") },
            singleLine = true,
            enabled = !isSubmitting,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("admin_code_expiry_days_input")
        )

        OutlinedTextField(
            value = noteInput,
            onValueChange = { noteInput = it.take(240) },
            label = { Text("ملاحظة (اسم الزبون أو الجهة — اختياري)") },
            singleLine = false,
            maxLines = 2,
            enabled = !isSubmitting,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("admin_code_note_input")
        )

        if (!errorText.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = CrimsonRed.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_issue_code_error")
            ) {
                Text(
                    text = errorText!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = CrimsonRed,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        if (isSubmitting) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = EmeraldGreen
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "جارٍ إصدار الكود على الخادم...",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSub
                )
            }
        }

        BrandPrimaryPillButton(
            text = if (isSubmitting) "جارٍ الإصدار..." else "إصدار الكود",
            enabled = !isSubmitting && isOnline,
            onClick = {
                val cleanCode = codeInput.trim().uppercase(Locale.US)
                val validationErr = when {
                    !isOnline -> "لا يوجد اتصال بالإنترنت لإصدار الكود."
                    else -> validateAdminCodeParams(cleanCode, parsedSeats, parsedDuration, parsedExpiryDays)
                }
                if (validationErr != null) {
                    errorText = validationErr
                } else {
                    val expiresAtIso = formatIsoUtcAfterDays(parsedExpiryDays)
                    isSubmitting = true
                    errorText = null
                    issuedResult = null
                    copiedNotice = false
                    scope.launch {
                        val result = issueActivationCodeWithRetry(
                            initialCode = cleanCode,
                            generateNextCode = { SupabaseClient.generateActivationCode() },
                            issueCall = { attemptCode ->
                                SupabaseClient.issueActivationCode(
                                    context = context,
                                    rawCode = attemptCode,
                                    seatsCount = parsedSeats,
                                    durationDays = parsedDuration,
                                    expiresAtIso = expiresAtIso,
                                    note = noteInput
                                )
                            }
                        )
                        isSubmitting = false
                        if (result.ok) {
                            issuedResult = result
                            codeInput = SupabaseClient.generateActivationCode()
                            refreshCodesList()
                        } else {
                            errorText = result.messageAr
                        }
                    }
                }
            },
            testTag = "admin_submit_issue_code_button"
        )

        // Large issued code success card with Copy + WhatsApp + Share
        issuedResult?.takeIf { it.ok }?.let { issued ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = EmeraldGreen.copy(alpha = 0.12f),
                border = BorderStroke(1.5.dp, EmeraldGreen.copy(alpha = 0.6f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_issue_code_success")
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = issued.messageAr,
                        style = MaterialTheme.typography.bodySmall,
                        color = EmeraldGreen,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = issued.code,
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.5.sp
                        ),
                        color = brand.textPrimary,
                        modifier = Modifier.testTag("admin_issued_code_value")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                clipboard.setText(AnnotatedString(issued.code))
                                copiedNotice = true
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("admin_copy_issued_code_button")
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "نسخ", modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (copiedNotice) "تم" else "نسخ", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = {
                                val waUrl = buildActivationCodeWhatsAppUrl(
                                    code = issued.code,
                                    seatsCount = issued.seatsCount,
                                    durationDays = issued.durationDays
                                )
                                try {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(waUrl)))
                                } catch (_: Exception) {
                                    Toast.makeText(context, "تعذر فتح واتساب على هذا الجهاز.", Toast.LENGTH_SHORT).show()
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1.2f)
                                .heightIn(min = 48.dp)
                                .testTag("admin_whatsapp_issued_code_button")
                        ) {
                            Icon(Icons.Default.Chat, contentDescription = "إرسال واتساب", modifier = Modifier.size(16.dp), tint = EmeraldGreen)
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("إرسال واتساب", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = {
                                val shareText = formatActivationCodeShareText(
                                    code = issued.code,
                                    seatsCount = issued.seatsCount,
                                    durationDays = issued.durationDays
                                )
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, shareText)
                                }
                                try {
                                    context.startActivity(Intent.createChooser(sendIntent, "مشاركة كود التفعيل"))
                                } catch (_: Exception) {
                                    Toast.makeText(context, "تعذر فتح نافذة المشاركة.", Toast.LENGTH_SHORT).show()
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("admin_share_issued_code_button")
                        ) {
                            Icon(Icons.Default.Share, contentDescription = "مشاركة", modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("مشاركة", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = colors.border.copy(alpha = 0.7f))

        // Issued codes list section
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "الأكواد الصادرة (${codesList.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = brand.textPrimary
            )
            IconButton(
                onClick = { refreshCodesList() },
                enabled = !isLoadingList,
                modifier = Modifier.testTag("admin_refresh_codes_list_button")
            ) {
                if (isLoadingList) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = EmeraldGreen)
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = "تحديث قائمة الأكواد", tint = brand.textPrimary)
                }
            }
        }

        if (!listError.isNullOrBlank()) {
            Text(
                text = listError!!,
                style = MaterialTheme.typography.bodySmall,
                color = AmberOrange,
                modifier = Modifier.testTag("admin_codes_list_error")
            )
        } else if (codesList.isEmpty() && !isLoadingList) {
            Text(
                text = "لا توجد أكواد صادرة بعد.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMuted,
                modifier = Modifier.testTag("admin_codes_list_empty")
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_codes_list"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                codesList.forEach { item ->
                    val isUsed = item.redeemedAt.isNotBlank()
                    val statusColor = if (isUsed) AmberOrange else EmeraldGreen
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = colors.bg,
                        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = item.code,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = brand.textPrimary
                                )
                                Text(
                                    text = "${item.seatsCount} مقاعد • ${item.durationDays} يوماً",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.textSub
                                )
                            }
                            Text(
                                text = formatActivationCodeUsageStatus(item),
                                style = MaterialTheme.typography.labelSmall,
                                color = statusColor,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "يُستخدم قبل: ${formatIsoDateDdMmYyyy(item.expiresAt)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.textMuted
                            )
                            if (item.note.isNotBlank()) {
                                Text(
                                    text = "ملاحظة: ${item.note}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.textSub
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
