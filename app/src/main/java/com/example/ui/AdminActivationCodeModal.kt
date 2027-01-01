package com.example.ui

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
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.sync.SupabaseClient
import com.example.ui.theme.AppDesignTokens
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.EmeraldGreen
import com.example.ui.theme.LocalBrandColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.launch

@Composable
fun AdminIssueActivationCodeModal(
    isOnline: Boolean,
    onDismiss: () -> Unit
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

    val parsedSeats = seatsInput.trim().toIntOrNull() ?: 0

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthRegular)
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

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = seatsInput,
                        onValueChange = {
                            seatsInput = it.filter { ch -> ch.isDigit() }.take(3)
                            errorText = null
                        },
                        label = { Text("المقاعد") },
                        singleLine = true,
                        enabled = !isSubmitting,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("admin_code_seats_input")
                    )
                    OutlinedTextField(
                        value = durationDaysInput,
                        onValueChange = {
                            durationDaysInput = it.filter { ch -> ch.isDigit() }.take(4)
                            errorText = null
                        },
                        label = { Text("المدة (أيام)") },
                        singleLine = true,
                        enabled = !isSubmitting,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("admin_code_duration_input")
                    )
                    OutlinedTextField(
                        value = expiryDaysInput,
                        onValueChange = {
                            expiryDaysInput = it.filter { ch -> ch.isDigit() }.take(3)
                            errorText = null
                        },
                        label = { Text("صلاحية (أيام)") },
                        singleLine = true,
                        enabled = !isSubmitting,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("admin_code_expiry_days_input")
                    )
                }

                if (parsedSeats > 1) {
                    Text(
                        text = "سيُرقّي هذا الكود الحساب إلى فئة المؤسسة (ENTERPRISE) ويفتح $parsedSeats مقاعد إضافية.",
                        style = MaterialTheme.typography.labelSmall,
                        color = EmeraldGreen
                    )
                }

                OutlinedTextField(
                    value = noteInput,
                    onValueChange = { noteInput = it.take(240) },
                    label = { Text("ملاحظة إدارية (اختياري)") },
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

                issuedResult?.takeIf { it.ok }?.let { issued ->
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = EmeraldGreen.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_issue_code_success")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = issued.messageAr,
                                style = MaterialTheme.typography.bodySmall,
                                color = EmeraldGreen,
                                fontWeight = FontWeight.SemiBold
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = issued.code,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = brand.textPrimary
                                )
                                OutlinedButton(
                                    onClick = {
                                        clipboard.setText(AnnotatedString(issued.code))
                                        copiedNotice = true
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("admin_copy_issued_code_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ContentCopy,
                                        contentDescription = "نسخ الكود",
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (copiedNotice) "تم النسخ" else "نسخ الكود")
                                }
                            }
                        }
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
                    text = if (isSubmitting) "جارٍ الإصدار..." else "إصدار الكود الآن",
                    enabled = !isSubmitting && isOnline,
                    onClick = {
                        val seats = seatsInput.trim().toIntOrNull() ?: 0
                        val duration = durationDaysInput.trim().toIntOrNull() ?: 0
                        val expiryDays = expiryDaysInput.trim().toIntOrNull() ?: 0
                        val cleanCode = codeInput.trim().uppercase(Locale.US)
                        when {
                            !isOnline -> errorText = "لا يوجد اتصال بالإنترنت لإصدار الكود."
                            cleanCode.length < 4 -> errorText = "أدخل كوداً مكوناً من 4 أحرف على الأقل."
                            seats < 1 || duration < 1 || expiryDays < 1 ->
                                errorText = "يجب أن تكون المقاعد والمدة وأيام الصلاحية 1 على الأقل."
                            else -> {
                                val expiresAtIso = formatIsoUtcAfterDays(expiryDays)
                                isSubmitting = true
                                errorText = null
                                issuedResult = null
                                copiedNotice = false
                                scope.launch {
                                    val result = SupabaseClient.issueActivationCode(
                                        context = context,
                                        rawCode = cleanCode,
                                        seatsCount = seats,
                                        durationDays = duration,
                                        expiresAtIso = expiresAtIso,
                                        note = noteInput
                                    )
                                    isSubmitting = false
                                    if (result.ok) {
                                        issuedResult = result
                                        codeInput = SupabaseClient.generateActivationCode()
                                    } else {
                                        errorText = result.messageAr
                                    }
                                }
                            }
                        }
                    },
                    testTag = "admin_submit_issue_code_button"
                )
            }
        }
    }
}

internal fun formatIsoUtcAfterDays(days: Int, nowMs: Long = System.currentTimeMillis()): String {
    val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
    fmt.timeZone = TimeZone.getTimeZone("UTC")
    return fmt.format(Date(nowMs + days.coerceAtLeast(1).toLong() * 86_400_000L))
}
