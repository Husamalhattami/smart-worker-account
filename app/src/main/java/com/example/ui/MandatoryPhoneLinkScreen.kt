package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.sync.LocalAccountEntity
import com.example.ui.theme.AppOfficialLogo
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.EarnedBlue
import com.example.ui.theme.EmeraldGreen
import com.example.util.AppErrorFormatter
import com.example.util.PhoneCountryAndCarrierHelper
import com.example.viewmodel.PhoneLinkStep
import com.example.viewmodel.PhoneLinkUiState

/**
 * شاشة إلزامية غير قابلة للتخطي لربط وتوثيق رقم الهاتف اليمني (+967) عبر SMS OTP
 * لجميع الحسابات المسجلة بالبريد الإلكتروني أو Google قبل الدخول إلى الصفحة الرئيسية.
 */
@Composable
fun MandatoryPhoneLinkScreen(
    account: LocalAccountEntity,
    phoneLinkState: PhoneLinkUiState,
    isBusy: Boolean,
    errorMessage: String?,
    onStartPhoneLink: (String) -> Unit,
    onUpdatePhoneDigits: (String) -> Unit,
    onSendPhoneLinkOtp: () -> Unit,
    onConfirmPhoneLinkOtp: (String) -> Unit,
    onEditPhoneNumber: () -> Unit,
    onSignOut: () -> Unit
) {
    val colors = LocalAppColors.current
    var otpCode by remember(phoneLinkState.step) { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    var backBlockedNotice by remember { mutableStateOf(false) }

    val detectedCarrier = remember(phoneLinkState.localDigits) {
        PhoneCountryAndCarrierHelper.detectYemenCarrier(phoneLinkState.localDigits)
    }

    // بدء الخطوة تلقائياً على شاشة إدخال الرقم عند فتح البوابة
    LaunchedEffect(Unit) {
        if (phoneLinkState.step == PhoneLinkStep.IDLE) {
            onStartPhoneLink(account.phone)
        }
    }

    // منع تخطي الشاشة بزر الرجوع
    BackHandler(enabled = true) {
        backBlockedNotice = true
    }

    val effectiveStep = if (phoneLinkState.step == PhoneLinkStep.IDLE) {
        PhoneLinkStep.ENTER_PHONE
    } else {
        phoneLinkState.step
    }
    val displayError = localError ?: errorMessage
    val connectedIdentity = account.email.ifBlank { account.displayName.ifBlank { "حسابك السحابي" } }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .safeDrawingPadding()
            .testTag("mandatory_phone_link_screen"),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 520.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(modifier = Modifier.height(8.dp))

            AppOfficialLogo(
                size = 84.dp,
                showSoftGlow = true,
                contentDescription = "شعار حساب العامل الذكي"
            )

            Text(
                text = "توثيق رقم الهاتف إلزامي",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.ExtraBold,
                color = colors.text,
                textAlign = TextAlign.Center
            )

            Text(
                text = "لحماية حسابك ومنع تكرار الحسابات، يجب ربط وتوثيق رقم هاتف يمني (+967) عبر رسالة SMS قبل الدخول إلى التطبيق.",
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSub,
                textAlign = TextAlign.Center
            )

            // بطاقة الحساب المرتبط حالياً (البريد أو Google)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = EarnedBlue.copy(alpha = 0.08f),
                border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.25f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.VerifiedUser,
                        contentDescription = null,
                        tint = EarnedBlue,
                        modifier = Modifier.size(22.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "الحساب الجاري توثيقه",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMuted
                        )
                        Text(
                            text = connectedIdentity,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = CrimsonRed.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = "غير موثق",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = CrimsonRed,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            AnimatedVisibility(visible = backBlockedNotice) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = CrimsonRed.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("mandatory_phone_back_blocked_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = null,
                            tint = CrimsonRed,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "لا يمكن تخطي هذه الخطوة قبل توثيق رقم هاتف يمني (+967) لحسابك.",
                            style = MaterialTheme.typography.bodySmall,
                            color = CrimsonRed,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // بطاقة إدخال الرقم وإرسال/تأكيد OTP
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = colors.surface,
                border = BorderStroke(1.dp, colors.border),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // مؤشر الخطوة
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StepPill(
                            label = "1. رقم اليمن (+967)",
                            active = effectiveStep == PhoneLinkStep.ENTER_PHONE,
                            completed = effectiveStep == PhoneLinkStep.VERIFY_OTP,
                            modifier = Modifier.weight(1f)
                        )
                        StepPill(
                            label = "2. رمز التحقق SMS",
                            active = effectiveStep == PhoneLinkStep.VERIFY_OTP,
                            completed = false,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    when (effectiveStep) {
                        PhoneLinkStep.ENTER_PHONE, PhoneLinkStep.IDLE -> {
                            Text(
                                text = "أدخل رقم هاتفك اليمني (9 أرقام تبدأ بـ 77 / 78 / 71 / 73 / 70):",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textSub
                            )

                            YemenPhoneNineDigitField(
                                localDigits = phoneLinkState.localDigits,
                                dialCode = PhoneCountryAndCarrierHelper.YEMEN_DIAL_CODE,
                                enabled = !isBusy,
                                carrier = detectedCarrier,
                                onDigitsChanged = { raw ->
                                    localError = null
                                    backBlockedNotice = false
                                    onUpdatePhoneDigits(raw)
                                }
                            )

                            AnimatedVisibility(
                                visible = detectedCarrier != null,
                                enter = fadeIn(),
                                exit = fadeOut()
                            ) {
                                detectedCarrier?.let { DetectedCarrierBanner(carrier = it) }
                            }

                            PhoneAuthErrorBanner(message = displayError)

                            Button(
                                onClick = {
                                    val err = PhoneCountryAndCarrierHelper.validateCountryAndYemenPhone(
                                        PhoneCountryAndCarrierHelper.DEFAULT_COUNTRY,
                                        phoneLinkState.localDigits
                                    )
                                    if (err != null) {
                                        localError = err
                                        return@Button
                                    }
                                    localError = null
                                    backBlockedNotice = false
                                    onSendPhoneLinkOtp()
                                },
                                enabled = !isBusy,
                                colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .testTag("mandatory_phone_send_otp_button")
                            ) {
                                if (isBusy) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.dp,
                                        color = Color.White
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("جاري إرسال الرمز...", color = Color.White, fontWeight = FontWeight.Bold)
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Sms,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "إرسال رمز التحقق SMS",
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        PhoneLinkStep.VERIFY_OTP -> {
                            Surface(
                                color = EarnedBlue.copy(alpha = 0.08f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "تم إرسال رمز التحقق عبر SMS إلى:",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textSub
                                    )
                                    PhoneWithCarrierBadge(
                                        rawPhone = phoneLinkState.pendingPhoneE164,
                                        textStyle = MaterialTheme.typography.titleSmall,
                                        textColor = EarnedBlue
                                    )
                                }
                            }

                            OutlinedTextField(
                                value = otpCode,
                                onValueChange = { raw ->
                                    otpCode = PhoneCountryAndCarrierHelper.normalizeAsciiDigits(raw).take(6)
                                    localError = null
                                    backBlockedNotice = false
                                },
                                label = { Text("رمز التحقق (6 أرقام)") },
                                leadingIcon = { Icon(Icons.Default.Pin, contentDescription = null) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                enabled = !isBusy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("mandatory_phone_otp_input")
                            )

                            PhoneAuthErrorBanner(message = displayError)

                            Button(
                                onClick = {
                                    val clean = PhoneCountryAndCarrierHelper.normalizeAsciiDigits(otpCode)
                                    if (clean.length < 4) {
                                        localError = AppErrorFormatter.withCode(
                                            "يرجى إدخال رمز التحقق المرسل عبر SMS",
                                            "AUTH-LINK-OTP-LEN"
                                        )
                                        return@Button
                                    }
                                    localError = null
                                    onConfirmPhoneLinkOtp(clean)
                                },
                                enabled = !isBusy,
                                colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .testTag("mandatory_phone_confirm_otp_button")
                            ) {
                                if (isBusy) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(20.dp),
                                        strokeWidth = 2.dp,
                                        color = Color.White
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("جاري التحقق...", color = Color.White, fontWeight = FontWeight.Bold)
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Verified,
                                        contentDescription = null,
                                        tint = Color.White,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "تأكيد الرمز وتفعيل الحساب",
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        otpCode = ""
                                        localError = null
                                        onEditPhoneNumber()
                                    },
                                    enabled = !isBusy,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("mandatory_phone_edit_number_button")
                                ) {
                                    Text("تعديل الرقم", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                OutlinedButton(
                                    onClick = {
                                        localError = null
                                        onSendPhoneLinkOtp()
                                    },
                                    enabled = !isBusy && phoneLinkState.resendCooldownSeconds <= 0,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1.3f)
                                        .heightIn(min = 48.dp)
                                        .testTag("mandatory_phone_resend_otp_button")
                                ) {
                                    val label = if (phoneLinkState.resendCooldownSeconds > 0) {
                                        "إعادة الإرسال (${phoneLinkState.resendCooldownSeconds}ث)"
                                    } else {
                                        "إعادة إرسال الرمز"
                                    }
                                    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }

            // ملاحظة التوحيد وحفظ الحساب عند الخروج
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.surface.copy(alpha = 0.7f),
                border = BorderStroke(1.dp, colors.border.copy(alpha = 0.7f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = null,
                        tint = EarnedBlue,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "سيبقى حسابك محفوظاً إذا أغلقت التطبيق؛ وعند العودة ستُستكمل هذه الخطوة مباشرة دون إنشاء حساب جديد.",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSub,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            TextButton(
                onClick = onSignOut,
                enabled = !isBusy,
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("mandatory_phone_sign_out_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Logout,
                    contentDescription = null,
                    tint = CrimsonRed,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "تسجيل الخروج واستخدام حساب آخر",
                    color = CrimsonRed,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun StepPill(
    label: String,
    active: Boolean,
    completed: Boolean,
    modifier: Modifier = Modifier
) {
    val colors = LocalAppColors.current
    val bgColor = when {
        completed -> EmeraldGreen.copy(alpha = 0.16f)
        active -> EarnedBlue.copy(alpha = 0.14f)
        else -> colors.bg
    }
    val textColor = when {
        completed -> EmeraldGreen
        active -> EarnedBlue
        else -> colors.textMuted
    }
    val borderColor = when {
        completed -> EmeraldGreen.copy(alpha = 0.45f)
        active -> EarnedBlue.copy(alpha = 0.45f)
        else -> colors.border
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
    ) {
        Text(
            text = if (completed) "✓ $label" else label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (active || completed) FontWeight.Bold else FontWeight.Medium,
            color = textColor,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)
        )
    }
}
