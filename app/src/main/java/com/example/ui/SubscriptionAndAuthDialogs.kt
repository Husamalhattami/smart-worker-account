package com.example.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.sync.AccountStatus
import com.example.sync.AccountTier
import com.example.sync.CachedPaymentEntity
import com.example.sync.CachedPlanEntity
import com.example.sync.LocalAccountEntity
import com.example.sync.MoneyUtils
import com.example.sync.SupabaseClient
import com.example.sync.SyncManager
import com.example.ui.theme.AmberOrange
import com.example.ui.theme.AppDesignTokens
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.EarnedBlue
import com.example.ui.theme.EmeraldGreen
import com.example.util.AppErrorFormatter
import com.example.util.PhoneCountryOption
import com.example.viewmodel.PasswordResetStep
import com.example.viewmodel.PasswordResetUiState
import com.example.viewmodel.PhoneOtpStep
import com.example.viewmodel.PhoneOtpUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

private enum class CloudAuthMethodSection {
    EMAIL,
    PHONE,
    GOOGLE
}

@Composable
fun CloudAuthDialog(
    account: LocalAccountEntity?,
    isBusy: Boolean,
    errorMessage: String?,
    onRegister: (name: String, emailOrPhone: String, password: String) -> Unit,
    onSignIn: (emailOrPhone: String, password: String) -> Unit,
    onGoogleSignIn: () -> Unit = {},
    showGoogleBrowserFallback: Boolean = false,
    onGoogleBrowserSignIn: () -> Unit = {},
    activeAuthMethod: String? = null,
    phoneOtpState: PhoneOtpUiState = PhoneOtpUiState(),
    onSelectPhoneCountry: (PhoneCountryOption) -> Unit = {},
    onUpdatePhoneDigits: (String) -> Unit = {},
    onSendPhoneOtp: () -> Unit = {},
    onVerifyPhoneOtp: (String) -> Unit = {},
    onCompletePhoneOtp: (
        displayName: String,
        password: String,
        confirmPassword: String,
        referredByCode: String
    ) -> Unit = { _, _, _, _ -> },
    onResetPhoneOtp: (keepPhoneDigits: Boolean) -> Unit = {},
    onPhoneSignIn: (phoneE164: String, password: String) -> Unit = { _, _ -> },
    onClearError: () -> Unit = {},
    passwordResetState: PasswordResetUiState = PasswordResetUiState(),
    onOpenPasswordReset: (isPhoneMode: Boolean, prefillEmail: String, prefillPhone: String) -> Unit = { _, _, _ -> },
    onCancelPasswordReset: () -> Unit = {},
    onUpdatePasswordResetEmail: (String) -> Unit = {},
    onUpdatePasswordResetPhoneDigits: (String) -> Unit = {},
    onSendPasswordResetEmail: () -> Unit = {},
    onSendPasswordResetPhoneOtp: () -> Unit = {},
    onVerifyPasswordResetPhoneOtp: (String) -> Unit = {},
    onCompletePasswordResetPhone: (newPassword: String, confirmPassword: String) -> Unit = { _, _ -> },
    initialSignInMode: Boolean = true,
    initialReferralCode: String = "",
    onReferralCodeEntered: (String) -> Unit = {},
    operationFeedback: OperationFeedbackState? = null,
    onDismissFeedback: () -> Unit = {},
    onDismiss: () -> Unit
) {
    var isSignInMode by remember(initialSignInMode) { mutableStateOf(initialSignInMode) }
    // Batch 2 Section 4.1 & Screen 15: Email + Password (and Google) only — NO phone OTP tab.
    var selectedSection by remember { mutableStateOf(CloudAuthMethodSection.EMAIL) }
    var name by remember(account?.displayName) { mutableStateOf(account?.displayName.orEmpty()) }
    var emailOrPhone by remember(account?.email) {
        mutableStateOf(account?.email.orEmpty())
    }
    var password by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var referralCode by remember(initialReferralCode) { mutableStateOf(initialReferralCode) }
    var validationError by remember { mutableStateOf<String?>(null) }
    var activeAuthAction by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(isBusy, activeAuthMethod) {
        if (!isBusy) {
            activeAuthAction = null
        } else if (activeAuthMethod != null) {
            activeAuthAction = activeAuthMethod
            if (activeAuthMethod == "PHONE" || activeAuthMethod == "PHONE_OTP") {
                selectedSection = CloudAuthMethodSection.PHONE
            } else if (activeAuthMethod == "GOOGLE") {
                selectedSection = CloudAuthMethodSection.GOOGLE
            } else if (activeAuthMethod == "EMAIL") {
                selectedSection = CloudAuthMethodSection.EMAIL
            }
        }
    }

    val isEmailLoading = isBusy && (
        activeAuthMethod == "EMAIL" ||
            (activeAuthMethod == null && activeAuthAction == "SUBMIT")
        )
    val isGoogleLoading = isBusy && (
        activeAuthMethod == "GOOGLE" ||
            (activeAuthMethod == null && activeAuthAction == "GOOGLE")
        )

    val dialogColors = LocalAppColors.current
    val isDark = com.example.ui.theme.LocalIsDarkTheme.current

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthRegular)
                .imePadding()
                .testTag("cloud_auth_dialog"),
            shape = RoundedCornerShape(26.dp),
            color = dialogColors.surface,
            tonalElevation = 2.dp,
            shadowElevation = if (isDark) 0.dp else 10.dp,
            border = BorderStroke(1.dp, dialogColors.border.copy(alpha = if (isDark) 0.85f else 0.7f))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        com.example.ui.theme.AppOfficialLogo(
                            size = 50.dp,
                            showSoftGlow = true,
                            useSubtleContainer = false,
                            contentDescription = "شعار حساب العامل الذكي"
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = if (isSignInMode) "تسجيل الدخول" else "إنشاء حساب جديد",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = dialogColors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (isSignInMode) "استعد بياناتك ومزامنتك بأمان" else "اختر طريقة التسجيل المناسبة لك",
                                style = MaterialTheme.typography.bodySmall,
                                color = dialogColors.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("cloud_auth_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "إغلاق",
                            tint = dialogColors.textSub,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                if (passwordResetState.step != PasswordResetStep.IDLE) {
                    val isPhoneRecovery = passwordResetState.step == PasswordResetStep.PHONE_ENTER ||
                        passwordResetState.step == PasswordResetStep.PHONE_VERIFY_OTP ||
                        passwordResetState.step == PasswordResetStep.PHONE_NEW_PASSWORD
                    PasswordRecoverySection(
                        state = passwordResetState,
                        isBusy = isBusy,
                        errorMessage = errorMessage,
                        onSwitchMode = { phoneMode ->
                            onOpenPasswordReset(phoneMode, emailOrPhone, phoneOtpState.localDigits)
                        },
                        onUpdateEmail = onUpdatePasswordResetEmail,
                        onUpdatePhoneDigits = onUpdatePasswordResetPhoneDigits,
                        onSendEmailReset = onSendPasswordResetEmail,
                        onSendPhoneOtp = onSendPasswordResetPhoneOtp,
                        onVerifyPhoneOtp = onVerifyPasswordResetPhoneOtp,
                        onCompletePhoneReset = onCompletePasswordResetPhone,
                        onBackToSignIn = {
                            if (isPhoneRecovery) {
                                selectedSection = CloudAuthMethodSection.PHONE
                            }
                            validationError = null
                            onCancelPasswordReset()
                        }
                    )
                    return@Column
                }

                // Cohesive Segmented Mode Switcher: Sign Up vs Sign In
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = dialogColors.bg,
                    border = BorderStroke(1.dp, dialogColors.border.copy(alpha = 0.7f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val modeItems = listOf(
                            Triple(false, "إنشاء / ربط حساب", "auth_mode_signup"),
                            Triple(true, "لدي حساب مسبق", "auth_mode_signin")
                        )
                        modeItems.forEach { (targetSignIn, label, tag) ->
                            val selected = isSignInMode == targetSignIn
                            Surface(
                                shape = RoundedCornerShape(11.dp),
                                color = if (selected) {
                                    if (targetSignIn) EarnedBlue else EmeraldGreen
                                } else {
                                    Color.Transparent
                                },
                                shadowElevation = if (selected) 2.dp else 0.dp,
                                onClick = {
                                    if (!isBusy && isSignInMode != targetSignIn) {
                                        isSignInMode = targetSignIn
                                        validationError = null
                                        onClearError()
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag(tag)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp)
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (selected) Color.White else dialogColors.textSub,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                val colors = LocalAppColors.current
                val methodTabs = listOf(
                    Triple(CloudAuthMethodSection.EMAIL, "البريد الإلكتروني", Icons.Default.AlternateEmail),
                    Triple(CloudAuthMethodSection.GOOGLE, "Google", Icons.Default.AccountCircle)
                )
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = colors.bg,
                    border = BorderStroke(1.dp, colors.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        methodTabs.forEach { (section, label, icon) ->
                            val isSelected = selectedSection == section
                            val accent = EmeraldGreen
                            val tag = when (section) {
                                CloudAuthMethodSection.EMAIL -> "auth_method_email_card"
                                CloudAuthMethodSection.PHONE -> "auth_method_phone_card"
                                CloudAuthMethodSection.GOOGLE -> "auth_method_google_card"
                            }
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isSelected) accent.copy(alpha = 0.16f) else Color.Transparent,
                                border = if (isSelected) BorderStroke(1.dp, accent.copy(alpha = 0.65f)) else null,
                                onClick = {
                                    if (!isBusy && selectedSection != section) {
                                        selectedSection = section
                                        validationError = null
                                        onClearError()
                                    }
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag(tag)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 6.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = label,
                                        tint = if (isSelected) accent else colors.textMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) accent else colors.textSub,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                // Sequential non-overlapping transition prevents ghosting/overlapping forms when switching Email / Phone / Google
                AnimatedContent(
                    targetState = selectedSection,
                    transitionSpec = {
                        (fadeIn(animationSpec = tween(durationMillis = 90, delayMillis = 60)) togetherWith
                            fadeOut(animationSpec = tween(durationMillis = 60)))
                            .using(SizeTransform(clip = true) { _, _ -> tween(durationMillis = 120) })
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .clipToBounds(),
                    label = "cloud_auth_section_transition"
                ) { activeSection ->
                    when (activeSection) {
                        CloudAuthMethodSection.EMAIL -> {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = colors.bg.copy(alpha = 0.6f),
                                border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.4f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = if (isSignInMode) "الدخول عبر البريد الإلكتروني" else "التسجيل عبر البريد الإلكتروني",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = colors.text
                                        )
                                        Text(
                                            text = "مباشرة داخل التطبيق بكلمة المرور — لا يفتح المتصفح",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = EmeraldGreen,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }

                                    if (!isSignInMode) {
                                        OutlinedTextField(
                                            value = name,
                                            onValueChange = { name = it; validationError = null },
                                            label = { Text("الاسم الكامل") },
                                            leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
                                            shape = RoundedCornerShape(14.dp),
                                            singleLine = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("auth_name_input")
                                        )
                                    }

                                    OutlinedTextField(
                                        value = emailOrPhone,
                                        onValueChange = { emailOrPhone = it; validationError = null },
                                        label = { Text("البريد الإلكتروني") },
                                        placeholder = { Text("name@example.com") },
                                        leadingIcon = { Icon(Icons.Default.Email, contentDescription = null) },
                                        shape = RoundedCornerShape(14.dp),
                                        singleLine = true,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("auth_contact_input")
                                    )

                                    OutlinedTextField(
                                        value = password,
                                        onValueChange = { password = it; validationError = null },
                                        label = { Text("كلمة المرور (6 أحرف فأكثر)") },
                                        leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                                        trailingIcon = {
                                            IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                                Icon(
                                                    imageVector = if (passwordVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                                    contentDescription = "إظهار/إخفاء كلمة المرور"
                                                )
                                            }
                                        },
                                        shape = RoundedCornerShape(14.dp),
                                        visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                        singleLine = true,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("auth_password_input")
                                    )

                                    if (!isSignInMode) {
                                        OutlinedTextField(
                                            value = referralCode,
                                            onValueChange = {
                                                referralCode = it
                                                onReferralCodeEntered(it.trim())
                                                validationError = null
                                            },
                                            label = { Text("كود الدعوة (اختياري)") },
                                            placeholder = { Text("مثال: SW-AB12CD") },
                                            leadingIcon = { Icon(Icons.Default.CardGiftcard, contentDescription = null) },
                                            singleLine = true,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("auth_referral_code_input")
                                        )

                                        val ctx = androidx.compose.ui.platform.LocalContext.current
                                        val authPrefs = remember {
                                            ctx.getSharedPreferences("salary_app_prefs", android.content.Context.MODE_PRIVATE)
                                        }
                                        var marketingConsent by remember {
                                            mutableStateOf(authPrefs.getBoolean("comm_marketing_consent", false))
                                        }
                                        Surface(
                                            color = EarnedBlue.copy(alpha = 0.08f),
                                            shape = RoundedCornerShape(10.dp),
                                            border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.25f)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = "📱 بعد إنشاء الحساب، يمكنك ربط رقم هاتفك وتوثيقه برمز OTP من شاشة الحساب والمزامنة (لا يُعد الرقم موثقاً إلا بعد نجاح التحقق، ويستمر الدخول بالبريد بشكل طبيعي).",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.textSub,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                            )
                                        }
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Checkbox(
                                                checked = marketingConsent,
                                                onCheckedChange = { checked ->
                                                    marketingConsent = checked
                                                    authPrefs.edit()
                                                        .putBoolean("comm_marketing_consent", checked)
                                                        .putLong("comm_consent_updated_at", System.currentTimeMillis())
                                                        .apply()
                                                },
                                                modifier = Modifier.testTag("auth_marketing_consent_checkbox")
                                            )
                                            Text(
                                                text = "أوافق (اختيارياً) على استلام إشعارات التحديثات والعروض وتنبيهات تجديد الاشتراك.",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = colors.textSub,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }

                                    val displayError = validationError ?: errorMessage
                                    if (!displayError.isNullOrBlank()) {
                                        Surface(
                                            color = CrimsonRed.copy(alpha = 0.14f),
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = displayError,
                                                color = CrimsonRed,
                                                style = MaterialTheme.typography.bodySmall,
                                                modifier = Modifier.padding(10.dp)
                                            )
                                        }
                                    }

                                    Button(
                                        onClick = {
                                            val contactTrim = SupabaseClient.normalizeDigitsAndStripBidi(emailOrPhone)
                                            if (!isSignInMode && name.trim().isBlank()) {
                                                validationError = AppErrorFormatter.withCode(
                                                    "يرجى إدخال الاسم الكامل",
                                                    "AUTH-VAL-NAME"
                                                )
                                                return@Button
                                            }
                                            if (!SupabaseClient.isValidAuthContact(contactTrim)) {
                                                validationError = AppErrorFormatter.withCode(
                                                    "يرجى إدخال بريد إلكتروني صحيح",
                                                    "AUTH-VAL-EMAIL"
                                                )
                                                return@Button
                                            }
                                            if (password.length < 6) {
                                                validationError = AppErrorFormatter.withCode(
                                                    "كلمة المرور يجب أن تكون 6 أحرف على الأقل",
                                                    "AUTH-VAL-PASSWORD"
                                                )
                                                return@Button
                                            }
                                            validationError = null
                                            activeAuthAction = "SUBMIT"
                                            onReferralCodeEntered(referralCode.trim())
                                            if (isSignInMode) {
                                                onSignIn(contactTrim, password)
                                            } else {
                                                onRegister(name.trim(), contactTrim, password)
                                            }
                                        },
                                        enabled = !isBusy,
                                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 50.dp)
                                            .testTag("auth_submit_button")
                                    ) {
                                        if (isEmailLoading) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(20.dp),
                                                strokeWidth = 2.dp,
                                                color = Color.White
                                            )
                                        } else {
                                            Text(
                                                text = if (isSignInMode) "دخول واستعادة بياناتي" else "حفظ وربط الحساب",
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White
                                            )
                                        }
                                    }

                                    if (isSignInMode) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.End
                                        ) {
                                            TextButton(
                                                onClick = {
                                                    validationError = null
                                                    onClearError()
                                                    onOpenPasswordReset(
                                                        false,
                                                        emailOrPhone,
                                                        phoneOtpState.localDigits
                                                    )
                                                },
                                                enabled = !isBusy,
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .testTag("forgot_password_email_button")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.LockReset,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(16.dp),
                                                    tint = EarnedBlue
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = "نسيت كلمة المرور؟",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = EarnedBlue
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        CloudAuthMethodSection.PHONE -> {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = colors.bg.copy(alpha = 0.6f),
                                border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.45f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = if (isSignInMode) "الدخول عبر رقم الهاتف" else "التسجيل عبر رقم الهاتف",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = colors.text
                                        )
                                        Text(
                                            text = if (isSignInMode) {
                                                "اليمن (+967) بالرقم وكلمة المرور"
                                            } else {
                                                "التحقق برسالة SMS • اليمن (+967) فقط حالياً"
                                            },
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textMuted
                                        )
                                    }

                                    PhoneAuthSection(
                                        isSignInMode = isSignInMode,
                                        isBusy = isBusy,
                                        activeAuthMethod = activeAuthMethod ?: activeAuthAction,
                                        phoneOtpState = phoneOtpState,
                                        externalError = errorMessage,
                                        initialDisplayName = account?.displayName.orEmpty(),
                                        initialReferralCode = referralCode,
                                        onReferralCodeEntered = { code ->
                                            referralCode = code
                                            onReferralCodeEntered(code)
                                        },
                                        onSelectCountry = onSelectPhoneCountry,
                                        onUpdatePhoneDigits = onUpdatePhoneDigits,
                                        onSendPhoneOtp = onSendPhoneOtp,
                                        onVerifyPhoneOtp = onVerifyPhoneOtp,
                                        onCompletePhoneOtp = onCompletePhoneOtp,
                                        onResetPhoneOtp = onResetPhoneOtp,
                                        onPhoneSignIn = { e164, pass ->
                                            activeAuthAction = "PHONE"
                                            onPhoneSignIn(e164, pass)
                                        },
                                        onForgotPasswordClick = {
                                            validationError = null
                                            onClearError()
                                            onOpenPasswordReset(true, emailOrPhone, phoneOtpState.localDigits)
                                        }
                                    )
                                }
                            }
                        }

                        CloudAuthMethodSection.GOOGLE -> {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = colors.bg.copy(alpha = 0.6f),
                                border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.4f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = if (isSignInMode) "الدخول بحساب Google" else "التسجيل بحساب Google",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            color = colors.text
                                        )
                                        Text(
                                            text = "مصادقة مدمجة عبر نافذة Google في النظام (منفصلة عن البريد وكلمة المرور)",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = colors.textMuted
                                        )
                                    }

                                    if (!errorMessage.isNullOrBlank()) {
                                        Surface(
                                            color = CrimsonRed.copy(alpha = 0.14f),
                                            shape = RoundedCornerShape(12.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = errorMessage,
                                                color = CrimsonRed,
                                                style = MaterialTheme.typography.bodySmall,
                                                modifier = Modifier.padding(10.dp)
                                            )
                                        }
                                    }

                                    Button(
                                        onClick = {
                                            validationError = null
                                            activeAuthAction = "GOOGLE"
                                            if (referralCode.isNotBlank()) {
                                                onReferralCodeEntered(referralCode.trim())
                                            }
                                            onGoogleSignIn()
                                        },
                                        enabled = !isBusy,
                                        colors = ButtonDefaults.buttonColors(containerColor = EarnedBlue),
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 50.dp)
                                            .testTag("auth_google_signin_button")
                                    ) {
                                        if (isGoogleLoading) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(20.dp),
                                                strokeWidth = 2.dp,
                                                color = Color.White
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "جاري المصادقة عبر Google...",
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Default.AccountCircle,
                                                contentDescription = "تسجيل الدخول عبر Google",
                                                tint = Color.White
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "المتابعة بحساب Google",
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White
                                            )
                                        }
                                    }

                                    if (showGoogleBrowserFallback) {
                                        OutlinedButton(
                                            onClick = {
                                                validationError = null
                                                activeAuthAction = "GOOGLE"
                                                if (referralCode.isNotBlank()) {
                                                    onReferralCodeEntered(referralCode.trim())
                                                }
                                                onGoogleBrowserSignIn()
                                            },
                                            enabled = !isBusy,
                                            shape = RoundedCornerShape(14.dp),
                                            border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.65f)),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 48.dp)
                                                .testTag("auth_google_browser_fallback_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.OpenInBrowser,
                                                contentDescription = "الدخول الآمن عبر صفحة Google",
                                                tint = EarnedBlue
                                            )
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "الدخول الآمن عبر صفحة Google (بديل)",
                                                fontWeight = FontWeight.Bold,
                                                color = EarnedBlue
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        OperationStatusFeedbackOverlay(
            feedback = operationFeedback,
            onDismiss = onDismissFeedback
        )
        }
    }
}

@Composable
fun SubscriptionPaywallDialog(
    account: LocalAccountEntity?,
    plans: List<CachedPlanEntity>,
    payments: List<CachedPaymentEntity>,
    isBusy: Boolean,
    plansSyncError: String? = null,
    onSubmitManualPayment: (
        plan: CachedPlanEntity,
        transferReference: String,
        userNote: String,
        onPreparedWhatsApp: (whatsAppUrl: String, queuedOffline: Boolean) -> Unit
    ) -> Unit,
    onRefreshStatus: () -> Unit,
    onOpenAuth: () -> Unit,
    onExportBackup: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val effectiveStatus = remember(account?.accountStatus, account?.accessUntil, account?.trialEndsAt, account?.graceDays) {
        SyncManager.evaluateEffectiveLocalAccess(context, account)
    }
    val remainingDays = remember(account?.accountStatus, account?.accessUntil, account?.trialEndsAt, account?.graceDays) {
        SyncManager.remainingTrialOrAccessDays(context, account)
    }
    val dayFmt = remember { SimpleDateFormat("dd/MM/yyyy", Locale.US) }

    var selectedPlanForTransfer by remember { mutableStateOf<CachedPlanEntity?>(null) }
    var transferReference by remember { mutableStateOf("") }
    var userNote by remember { mutableStateOf("") }
    var lastWhatsAppUrl by remember { mutableStateOf<String?>(null) }
    var lastQueuedOffline by remember { mutableStateOf(false) }
    var whatsappLaunchFailed by remember { mutableStateOf(false) }
    var showCustomEnterpriseDialog by remember { mutableStateOf(false) }
    val redeemScope = rememberCoroutineScope()
    var isRedeemingCode by remember { mutableStateOf(false) }
    var activationCodeSucceeded by remember { mutableStateOf(false) }

    fun openWhatsAppUrl(url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            context.startActivity(intent)
            whatsappLaunchFailed = false
        } catch (_: Exception) {
            whatsappLaunchFailed = true
        }
    }

    val (bannerColor, statusTitle, statusSubtitle) = when (effectiveStatus) {
        AccountStatus.ACTIVE -> Triple(
            EmeraldGreen,
            "اشتراكك نشط (${account?.activePlanName?.ifBlank { "مدفوع" } ?: "مدفوع"})",
            "صالح لمدة $remainingDays يوم"
        )
        AccountStatus.TRIAL -> Triple(
            EarnedBlue,
            "الفترة التجريبية المجانية نشطة",
            "متبقي $remainingDays يوم • العمليات: ${account?.trialOperationsUsed ?: 0}/${account?.trialOperationsLimit ?: 150}"
        )
        AccountStatus.GRACE_PERIOD -> Triple(
            AmberOrange,
            "فترة السماح المؤقتة ($remainingDays يوم)",
            "انتهت الفترة الأساسية؛ يرجى تجديد الاشتراك لتجنب إيقاف الإضافة والتعديل."
        )
        AccountStatus.SUSPENDED -> Triple(
            CrimsonRed,
            "الحساب موقوف مؤقتاً من الإدارة",
            account?.adminNote?.ifBlank { "تواصل مع الإدارة لإعادة التفعيل. جميع بياناتك محفوظة." }
                ?: "تواصل مع الإدارة لإعادة التفعيل."
        )
        AccountStatus.BLOCKED -> Triple(
            CrimsonRed,
            "تم حظر الحساب من قِبل الإدارة",
            account?.adminNote?.ifBlank { "تواصل مع الدعم الفني لمراجعة حالة الحساب." }
                ?: "تواصل مع الدعم الفني."
        )
        AccountStatus.PENDING_PAYMENT -> Triple(
            AmberOrange,
            "بانتظار مراجعة وتفعيل الاشتراك",
            "بمجرد مراجعة الأدمن لإيصال الدفع سيتفعل حسابك عند التحديث."
        )
        else -> Triple(
            CrimsonRed,
            "انتهت الفترة التجريبية المجانية / الاشتراك",
            SyncManager.TRIAL_EXPIRED_MESSAGE
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthRegular)
                .imePadding()
                .testTag("subscription_paywall_dialog"),
            shape = AppDesignTokens.ShapeDialog,
            color = LocalAppColors.current.surface,
            border = BorderStroke(1.dp, LocalAppColors.current.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Batch 2 Section 5: Three equal-weight doors (NO "مساعدة" link, NO hardcoded prices!)
                var activeDoor by remember { mutableStateOf(0) } // 0 = Play, 1 = Code, 2 = Request
                var activationCodeInput by remember { mutableStateOf("") }
                var activationCodeMsg by remember { mutableStateOf<String?>(null) }
                var requestName by remember(account?.displayName) { mutableStateOf(account?.displayName.orEmpty()) }
                var requestNote by remember { mutableStateOf("") }

                BrandModalSheetHeader(
                    title = "الباقات والاشتراك",
                    subtitle = "اختر طريقة التفعيل المناسبة لك",
                    onDismiss = onDismiss,
                    showHandle = true,
                    closeTestTag = "paywall_close_button"
                )

                // Status Hero Card
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = com.example.ui.theme.LocalBrandColors.current.card,
                    border = BorderStroke(1.dp, bannerColor.copy(alpha = 0.65f))
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.WorkspacePremium, contentDescription = null, tint = bannerColor, modifier = Modifier.size(20.dp))
                            Text(
                                text = statusTitle,
                                fontWeight = FontWeight.Bold,
                                color = bannerColor,
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                        Text(
                            text = statusSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalAppColors.current.text
                        )
                        if (account != null) {
                            val isEntAcc = account.accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)
                            val tierDesc = if (isEntAcc) "حساب مؤسسة (${account.maxWorkers} مقاعد)" else "حساب فردي"
                            Text(
                                text = "$tierDesc · حتى ${BrandFormat.formatDate(account.accessUntil)}",
                                style = MaterialTheme.typography.labelSmall,
                                color = LocalAppColors.current.textMuted
                            )
                        }
                    }
                }

                // Three Equal-Weight Doors (Section 5)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("subscription_three_doors_row"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        Triple(0, "Google Play", Icons.Default.Shop),
                        Triple(1, "كود تفعيل", Icons.Default.VpnKey),
                        Triple(2, "طلب تفعيل", Icons.Default.Chat)
                    ).forEach { (doorIdx, doorLabel, doorIcon) ->
                        val selected = activeDoor == doorIdx
                        val brand = com.example.ui.theme.LocalBrandColors.current
                        Surface(
                            onClick = { activeDoor = doorIdx },
                            shape = RoundedCornerShape(12.dp),
                            color = if (selected) brand.primary.copy(alpha = 0.14f) else brand.cardAlt,
                            border = BorderStroke(1.dp, if (selected) brand.primary else brand.divider),
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 66.dp)
                                .testTag("subscription_door_$doorIdx")
                        ) {
                            Column(
                                modifier = Modifier.padding(vertical = 10.dp, horizontal = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = doorIcon,
                                    contentDescription = doorLabel,
                                    tint = if (selected) brand.primary else brand.textSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                                Text(
                                    text = doorLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) brand.primary else brand.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                when (activeDoor) {
                    0 -> {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = com.example.ui.theme.LocalBrandColors.current.cardAlt,
                            border = BorderStroke(1.dp, com.example.ui.theme.LocalBrandColors.current.divider)
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "اشترك عبر Google Play",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = LocalAppColors.current.text
                                )
                                Text(
                                    text = "الأسعار تُعرض مباشرة من متجر Google Play فور توفر الفوترة.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LocalAppColors.current.textSub
                                )
                                BrandPrimaryPillButton(
                                    text = "قريباً عبر Google Play",
                                    onClick = {},
                                    enabled = false,
                                    testTag = "play_billing_coming_soon_button"
                                )
                            }
                        }
                    }
                    1 -> {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = com.example.ui.theme.LocalBrandColors.current.cardAlt,
                            border = BorderStroke(1.dp, com.example.ui.theme.LocalBrandColors.current.divider)
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "لدي كود تفعيل (اليمن فقط)",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = LocalAppColors.current.text
                                )
                                Text(
                                    text = "يحمل الكود عدد المقاعد والمدة (مثال: +3 مقاعد لمدة 4 أشهر)، ويُستخدم مرة واحدة.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LocalAppColors.current.textSub
                                )
                                OutlinedTextField(
                                    value = activationCodeInput,
                                    onValueChange = {
                                        activationCodeInput = it.uppercase(Locale.US)
                                        activationCodeMsg = null
                                        activationCodeSucceeded = false
                                    },
                                    label = { Text("كود التفعيل") },
                                    singleLine = true,
                                    enabled = !isRedeemingCode,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("activation_code_input")
                                )
                                if (!activationCodeMsg.isNullOrBlank()) {
                                    Text(
                                        text = activationCodeMsg!!,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (activationCodeSucceeded) EmeraldGreen else CrimsonRed,
                                        modifier = Modifier.testTag("activation_code_status_message")
                                    )
                                }
                                if (isRedeemingCode) {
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
                                            text = "جارٍ التحقق من كود التفعيل...",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = LocalAppColors.current.textSub
                                        )
                                    }
                                }
                                BrandPrimaryPillButton(
                                    text = if (isRedeemingCode) "جارٍ التطبيق..." else "تطبيق الكود",
                                    enabled = !isRedeemingCode,
                                    onClick = {
                                        val codeToRedeem = activationCodeInput.trim()
                                        if (codeToRedeem.isBlank()) {
                                            activationCodeSucceeded = false
                                            activationCodeMsg = "أدخل كود التفعيل الصادر من الإدارة أولاً."
                                        } else {
                                            isRedeemingCode = true
                                            activationCodeMsg = null
                                            redeemScope.launch {
                                                val result = SupabaseClient.redeemActivationCode(context, codeToRedeem)
                                                isRedeemingCode = false
                                                activationCodeSucceeded = result.ok
                                                activationCodeMsg = result.messageAr
                                                if (result.ok) {
                                                    activationCodeInput = ""
                                                    onRefreshStatus()
                                                }
                                            }
                                        }
                                    },
                                    testTag = "apply_activation_code_button"
                                )
                            }
                        }
                    }
                    else -> {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = com.example.ui.theme.LocalBrandColors.current.cardAlt,
                            border = BorderStroke(1.dp, com.example.ui.theme.LocalBrandColors.current.divider)
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "اطلب تفعيل حسابك",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = LocalAppColors.current.text
                                )
                                OutlinedTextField(
                                    value = requestName,
                                    onValueChange = { requestName = it },
                                    label = { Text("الاسم أو اسم المؤسسة") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                OutlinedTextField(
                                    value = requestNote,
                                    onValueChange = { requestNote = it },
                                    label = { Text("نوع الباقة أو عدد المقاعد المطلوبة") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                BrandPrimaryPillButton(
                                    text = "إرسال الطلب عبر واتساب الإدارة",
                                    onClick = {
                                        val msg = Uri.encode("طلب تفعيل اشتراك — الاسم: ${requestName.ifBlank { "عميل" }} — التفاصيل: ${requestNote.ifBlank { "باقة فردية/مؤسسة" }}")
                                        val waNum = SyncManager.normalizeWhatsappDigits(account?.adminWhatsappNumber)
                                        openWhatsAppUrl("https://wa.me/$waNum?text=$msg")
                                    },
                                    testTag = "request_activation_whatsapp_button"
                                )
                            }
                        }
                    }
                }

                // Section 5 Plan Matrix (NO hardcoded prices!)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "مقارنة الباقات",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = LocalAppColors.current.text
                    )
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = com.example.ui.theme.LocalBrandColors.current.cardAlt,
                        border = BorderStroke(1.dp, com.example.ui.theme.LocalBrandColors.current.divider)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("المجاني — الفرد (بلا نهاية · بلا بطاقة)", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge, color = LocalAppColors.current.text)
                            Text("يعمل بلا إنترنت · إعلانات ظاهرة · كشف بعلامة مائية بلا رقم نسخة · بلا نسخة سحابية أو إقفال فترة أو راتب متغير أو صرفية تلقائية.", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textSub)
                        }
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = com.example.ui.theme.LocalBrandColors.current.cardAlt,
                        border = BorderStroke(1.dp, com.example.ui.theme.LocalBrandColors.current.primary.copy(alpha = 0.6f))
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("المشترك — الفرد", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge, color = com.example.ui.theme.LocalBrandColors.current.primary)
                            Text("بلا إعلانات · كشف بلا علامة مائية مع تاريخ الطباعة ورقم النسخة · إقفال الفترة · نسخة سحابية واستعادة · دعم استعادة الحساب · راتب متغير · صرفية تلقائية · مقعدان إضافيان.", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textSub)
                        }
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = com.example.ui.theme.LocalBrandColors.current.cardAlt,
                        border = BorderStroke(1.dp, com.example.ui.theme.LocalBrandColors.current.divider)
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("المؤسسات (5 / 10 / 20 / بلا حدود)", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge, color = LocalAppColors.current.text)
                            Text("جميع مميزات الفرد المشترك + إدارة العمال. باقة «بلا حدود» بالأكواد فقط مع دعم فني. لا شراء مقاعد داخل التطبيق — تُفتح المقاعد الإضافية عبر الإدارة (+1/+2 لباقتي 5 و10، حتى +5 لباقة 20).", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textSub)
                        }
                    }
                }

                val activeTransferPlan = selectedPlanForTransfer
                if (activeTransferPlan == null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "الباقات المتاحة من الخادم",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = LocalAppColors.current.text,
                            modifier = Modifier.weight(1f)
                        )
                        if (plans.isNotEmpty()) {
                            TextButton(
                                onClick = onRefreshStatus,
                                enabled = !isBusy,
                                modifier = Modifier.testTag("refresh_plans_now_button")
                            ) {
                                if (isBusy) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("تحديث الباقات الآن", fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    if (!plansSyncError.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = CrimsonRed.copy(alpha = 0.12f),
                            border = BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.4f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("plans_sync_error_banner")
                        ) {
                            Text(
                                text = plansSyncError,
                                style = MaterialTheme.typography.bodySmall,
                                color = CrimsonRed,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }

                    if (plans.isEmpty()) {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = LocalAppColors.current.bg,
                            border = BorderStroke(1.dp, AmberOrange.copy(alpha = 0.5f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("empty_plans_notice")
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = "لم يتم تحميل باقات الاشتراك من الخادم بعد.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = LocalAppColors.current.text
                                )
                                Text(
                                    text = "يرجى الاتصال بالإنترنت والضغط على زر تحديث الباقات لجلب الأسعار المعتمدة من الإدارة.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LocalAppColors.current.textMuted
                                )
                                OutlinedButton(
                                    onClick = onRefreshStatus,
                                    enabled = !isBusy,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("refresh_plans_empty_button")
                                ) {
                                    if (isBusy) {
                                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("جاري تحديث الباقات...")
                                    } else {
                                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("تحديث الباقات الآن")
                                    }
                                }
                            }
                        }
                    } else {
                        val defaultTier = if (account?.accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)) {
                            AccountTier.ENTERPRISE
                        } else {
                            AccountTier.INDIVIDUAL
                        }
                        var selectedTierTab by remember(account?.accountTier) { mutableStateOf(defaultTier) }
                        var expandedPlanCode by remember(selectedTierTab) { mutableStateOf<String?>(null) }
                        val individualPlans = remember(plans) {
                            plans.filter { !it.accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true) }
                        }
                        val enterprisePlans = remember(plans) {
                            plans.filter { it.accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true) }
                        }
                        val filteredPlans = if (selectedTierTab == AccountTier.ENTERPRISE) enterprisePlans else individualPlans

                        // Clean 2-tab selector separating Individual vs Enterprise plans
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = LocalAppColors.current.bg,
                            border = BorderStroke(1.dp, LocalAppColors.current.border),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("paywall_tier_tabs_container")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                val isIndivSelected = selectedTierTab == AccountTier.INDIVIDUAL
                                Button(
                                    onClick = { selectedTierTab = AccountTier.INDIVIDUAL },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isIndivSelected) EmeraldGreen else Color.Transparent,
                                        contentColor = if (isIndivSelected) Color.White else LocalAppColors.current.textSub
                                    ),
                                    elevation = null,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("paywall_tier_individual_tab")
                                ) {
                                    Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "الباقات الفردية (${individualPlans.size})",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                val isEntSelected = selectedTierTab == AccountTier.ENTERPRISE
                                Button(
                                    onClick = { selectedTierTab = AccountTier.ENTERPRISE },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isEntSelected) EarnedBlue else Color.Transparent,
                                        contentColor = if (isEntSelected) Color.White else LocalAppColors.current.textSub
                                    ),
                                    elevation = null,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("paywall_tier_enterprise_tab")
                                ) {
                                    Icon(Icons.Default.Business, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "باقات المؤسسات (${enterprisePlans.size})",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = (if (selectedTierTab == AccountTier.ENTERPRISE) EarnedBlue else EmeraldGreen).copy(alpha = 0.08f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (selectedTierTab == AccountTier.ENTERPRISE) {
                                    "🏢 باقات المؤسسات مخصصة لإدارة عدة عمال وحسابات متعددة في جهاز واحد."
                                } else {
                                    "👤 الباقات الفردية مخصصة لإدارة حساب عامل واحد فقط بتكلفة اقتصادية."
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selectedTierTab == AccountTier.ENTERPRISE) EarnedBlue else EmeraldGreen,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(10.dp)
                            )
                        }

                        if (filteredPlans.isEmpty()) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = LocalAppColors.current.bg,
                                border = BorderStroke(1.dp, LocalAppColors.current.border),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("paywall_tier_empty_notice")
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = if (selectedTierTab == AccountTier.ENTERPRISE) {
                                            "لا توجد باقات مؤسسات مضافة حالياً."
                                        } else {
                                            "لا توجد باقات فردية مضافة حالياً."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = LocalAppColors.current.textSub
                                    )
                                    val otherTab = if (selectedTierTab == AccountTier.ENTERPRISE) AccountTier.INDIVIDUAL else AccountTier.ENTERPRISE
                                    val otherPlansCount = if (otherTab == AccountTier.ENTERPRISE) enterprisePlans.size else individualPlans.size
                                    if (otherPlansCount > 0) {
                                        OutlinedButton(
                                            onClick = { selectedTierTab = otherTab },
                                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                        ) {
                                            Text(
                                                if (otherTab == AccountTier.ENTERPRISE) "عرض باقات المؤسسات ($otherPlansCount)"
                                                else "عرض الباقات الفردية ($otherPlansCount)"
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            val colors = LocalAppColors.current
                            val currentPlanName = account?.activePlanName.orEmpty().trim()
                            val currentTier = account?.accountTier.orEmpty().trim()
                            filteredPlans.forEach { plan ->
                                val isEnterprisePlan = plan.accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)
                                val accent = if (isEnterprisePlan) EarnedBlue else EmeraldGreen
                                val finalPrice = remember(plan.price, plan.discountPercent) {
                                    MoneyUtils.roundMoney2(plan.price * (1.0 - plan.discountPercent / 100.0))
                                }
                                val isCurrentPlan = effectiveStatus == AccountStatus.ACTIVE &&
                                    currentPlanName.isNotBlank() &&
                                    currentPlanName.equals(plan.name.trim(), ignoreCase = true)
                                val isUpgradePlan = effectiveStatus == AccountStatus.ACTIVE &&
                                    !isCurrentPlan &&
                                    ((isEnterprisePlan && !currentTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)) ||
                                        plan.maxWorkers > (account?.maxWorkers ?: 1))
                                val periodLabel = when (plan.billingPeriod.uppercase(Locale.US)) {
                                    "YEARLY" -> "سنوية"
                                    "MONTHLY" -> "شهرية"
                                    else -> "${plan.durationDays} يوم"
                                }
                                val featureBullets = remember(plan.features) {
                                    com.example.sync.SupabaseClient.parsePlanFeatureBullets(plan.features)
                                }

                                val hasDetails = plan.description.isNotBlank() || featureBullets.isNotEmpty()
                                val isExpanded = expandedPlanCode == plan.code

                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = if (isCurrentPlan || isExpanded) accent.copy(alpha = 0.08f) else colors.bg,
                                    border = BorderStroke(
                                        width = if (isCurrentPlan || isExpanded || plan.billingPeriod.equals("YEARLY", true)) 1.5.dp else 1.dp,
                                        color = when {
                                            isCurrentPlan || isExpanded -> accent
                                            plan.billingPeriod.equals("YEARLY", true) -> accent.copy(alpha = 0.65f)
                                            else -> colors.border
                                        }
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("paywall_plan_card_${plan.code}")
                                ) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        // Tappable Compact Summary Header (opening one plan closes any other)
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable(enabled = hasDetails) {
                                                    expandedPlanCode = if (isExpanded) null else plan.code
                                                }
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(
                                                    modifier = Modifier.weight(1f),
                                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                                ) {
                                                    Text(
                                                        text = plan.name,
                                                        style = MaterialTheme.typography.titleSmall,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        color = colors.text,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = buildString {
                                                            append(if (isEnterprisePlan) "مؤسسات • حتى ${plan.maxWorkers} عمال" else "فردية • عامل واحد")
                                                            append(" • ")
                                                            append(periodLabel)
                                                            plan.operationsLimit?.let { append(" • حتى $it عملية") }
                                                        },
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = accent,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    if (plan.discountPercent > 0.0) {
                                                        Surface(
                                                            shape = RoundedCornerShape(999.dp),
                                                            color = AmberOrange.copy(alpha = 0.16f)
                                                        ) {
                                                            Text(
                                                                text = "خصم ${plan.discountPercent.toInt()}%",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                fontWeight = FontWeight.Bold,
                                                                color = AmberOrange,
                                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                                            )
                                                        }
                                                    }
                                                    if (isCurrentPlan) {
                                                        Surface(
                                                            shape = RoundedCornerShape(999.dp),
                                                            color = EmeraldGreen.copy(alpha = 0.16f)
                                                        ) {
                                                            Text(
                                                                text = "الحالية",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                fontWeight = FontWeight.Bold,
                                                                color = EmeraldGreen,
                                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                                            )
                                                        }
                                                    } else if (isUpgradePlan) {
                                                        Surface(
                                                            shape = RoundedCornerShape(999.dp),
                                                            color = EarnedBlue.copy(alpha = 0.16f)
                                                        ) {
                                                            Text(
                                                                text = "ترقية",
                                                                style = MaterialTheme.typography.labelSmall,
                                                                fontWeight = FontWeight.Bold,
                                                                color = EarnedBlue,
                                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                                            )
                                                        }
                                                    }
                                                    if (hasDetails) {
                                                        Icon(
                                                            imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                                            contentDescription = if (isExpanded) "إخفاء المميزات" else "عرض المميزات",
                                                            tint = accent,
                                                            modifier = Modifier.size(20.dp)
                                                        )
                                                    }
                                                }
                                            }

                                            // Compact Price + Duration + Expand Hint
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.Bottom,
                                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                                ) {
                                                    Text(
                                                        text = MoneyUtils.formatPlanDisplayPrice(finalPrice, plan.currency, plan.currencyName, plan.currencySymbol),
                                                        style = MaterialTheme.typography.titleMedium,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        color = accent
                                                    )
                                                    if (plan.discountPercent > 0.0) {
                                                        Text(
                                                            text = MoneyUtils.formatPlanDisplayPrice(plan.price, plan.currency, plan.currencyName, plan.currencySymbol),
                                                            style = MaterialTheme.typography.labelSmall.copy(textDecoration = TextDecoration.LineThrough),
                                                            color = colors.textMuted
                                                        )
                                                    }
                                                }
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    if (hasDetails) {
                                                        Text(
                                                            text = if (isExpanded) "إخفاء المميزات" else "المميزات",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = colors.textMuted,
                                                            fontWeight = FontWeight.Medium
                                                        )
                                                    }
                                                    Surface(
                                                        shape = RoundedCornerShape(8.dp),
                                                        color = accent.copy(alpha = 0.12f)
                                                    ) {
                                                        Text(
                                                            text = "${plan.durationDays} يوم",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = accent,
                                                            fontWeight = FontWeight.Bold,
                                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        // Expandable Description & Features (Accordion: only one open at a time)
                                        AnimatedVisibility(
                                            visible = isExpanded && hasDetails,
                                            enter = expandVertically(tween(180)) + fadeIn(tween(140)),
                                            exit = shrinkVertically(tween(150)) + fadeOut(tween(100))
                                        ) {
                                            Column(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 12.dp)
                                                    .padding(bottom = 8.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                HorizontalDivider(color = colors.border.copy(alpha = 0.45f))
                                                if (plan.description.isNotBlank()) {
                                                    Text(
                                                        text = plan.description,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = colors.textMuted
                                                    )
                                                }
                                                if (featureBullets.isNotEmpty()) {
                                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                        featureBullets.forEach { feature ->
                                                            Row(
                                                                modifier = Modifier.fillMaxWidth(),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                            ) {
                                                                Icon(
                                                                    imageVector = Icons.Default.CheckCircle,
                                                                    contentDescription = null,
                                                                    tint = accent,
                                                                    modifier = Modifier.size(14.dp)
                                                                )
                                                                Text(
                                                                    text = feature,
                                                                    style = MaterialTheme.typography.bodySmall,
                                                                    color = colors.textSub
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }

                                        // Always-accessible Subscribe / Renew / Upgrade Button
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp)
                                                .padding(bottom = 10.dp)
                                        ) {
                                            Button(
                                                onClick = {
                                                    selectedPlanForTransfer = plan
                                                    lastWhatsAppUrl = null
                                                    whatsappLaunchFailed = false
                                                },
                                                enabled = !isBusy && effectiveStatus != AccountStatus.BLOCKED,
                                                colors = ButtonDefaults.buttonColors(containerColor = accent),
                                                shape = RoundedCornerShape(10.dp),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .heightIn(min = 48.dp)
                                                    .testTag("subscribe_plan_button_${plan.code}")
                                            ) {
                                                Text(
                                                    text = when {
                                                        isCurrentPlan -> "تجديد هذه الباقة"
                                                        isUpgradePlan -> "ترقية إلى هذه الباقة"
                                                        else -> "اشترك الآن"
                                                    },
                                                    color = Color.White,
                                                    fontWeight = FontWeight.Bold,
                                                    style = MaterialTheme.typography.labelLarge
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Compact, distinct "باقة مخصصة للمؤسسات" card (visible in Enterprise tab)
                        if (selectedTierTab == AccountTier.ENTERPRISE) {
                            Spacer(modifier = Modifier.height(2.dp))
                            CustomEnterprisePlanCard(
                                onClick = { showCustomEnterpriseDialog = true }
                            )
                        }
                    }
                } else {
                    // Manual Bank Transfer & WhatsApp Receipt Screen
                    val finalPrice = MoneyUtils.roundMoney2(activeTransferPlan.price * (1.0 - activeTransferPlan.discountPercent / 100.0))
                    val periodAr = if (activeTransferPlan.billingPeriod.equals("YEARLY", true)) "سنوي" else "شهري"
                    val waNumber = SyncManager.normalizeWhatsappDigits(account?.adminWhatsappNumber)
                    val transferInfo = account?.transferInstructions?.ifBlank {
                        SyncManager.DEFAULT_TRANSFER_INSTRUCTIONS
                    } ?: SyncManager.DEFAULT_TRANSFER_INSTRUCTIONS

                    Surface(
                        shape = RoundedCornerShape(18.dp),
                        color = LocalAppColors.current.bg,
                        border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("manual_transfer_panel")
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "تفاصيل التحويل وإرسال الإيصال",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = EmeraldGreen
                                )
                                TextButton(onClick = { selectedPlanForTransfer = null }) {
                                    Text("تغيير الباقة")
                                }
                            }

                            HorizontalDivider(color = LocalAppColors.current.border)

                            Text(
                                text = "• نوع الاشتراك: $periodAr (${activeTransferPlan.name})\n• قيمة الاشتراك: ${MoneyUtils.formatPlanDisplayPrice(finalPrice, activeTransferPlan.currency, activeTransferPlan.currencyName, activeTransferPlan.currencySymbol)} / ${activeTransferPlan.durationDays} يوم",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = LocalAppColors.current.text
                            )

                            Surface(
                                color = EarnedBlue.copy(alpha = 0.1f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "بيانات التحويل البنكي / الحوالة:",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = EarnedBlue
                                    )
                                    Text(
                                        text = transferInfo,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = LocalAppColors.current.text
                                    )
                                    Text(
                                        text = "رقم واتساب الإدارة: +$waNumber",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = EmeraldGreen
                                    )
                                }
                            }

                            OutlinedTextField(
                                value = transferReference,
                                onValueChange = { transferReference = it },
                                label = { Text("رقم الحوالة / المرجع البنكي") },
                                leadingIcon = { Icon(Icons.Default.ReceiptLong, contentDescription = null) },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("transfer_reference_input")
                            )

                            OutlinedTextField(
                                value = userNote,
                                onValueChange = { userNote = it },
                                label = { Text("ملاحظة للإدارة (اختياري)") },
                                leadingIcon = { Icon(Icons.Default.EditNote, contentDescription = null) },
                                singleLine = false,
                                maxLines = 2,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("transfer_note_input")
                            )

                            Surface(
                                color = AmberOrange.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "📌 أرسل صورة إيصال الدفع في محادثة الواتساب، وانتظر تأكيد الأدمن.",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = AmberOrange,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }

                            Button(
                                onClick = {
                                    onSubmitManualPayment(activeTransferPlan, transferReference, userNote) { waUrl, queuedOffline ->
                                        lastWhatsAppUrl = waUrl
                                        lastQueuedOffline = queuedOffline
                                        openWhatsAppUrl(waUrl)
                                    }
                                },
                                enabled = !isBusy,
                                colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .testTag("send_whatsapp_receipt_button")
                            ) {
                                if (isBusy) {
                                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                                } else {
                                    Icon(Icons.Default.Send, contentDescription = null, tint = Color.White)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "إرسال إيصال الدفع عبر واتساب",
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            if (lastWhatsAppUrl != null) {
                                Surface(
                                    color = EmeraldGreen.copy(alpha = 0.12f),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = if (lastQueuedOffline) {
                                                "تم حفظ الطلب محلياً بحالة (بانتظار المراجعة) وسيُرسل تلقائياً عند توفر الإنترنت."
                                            } else {
                                                "تم تسجيل طلبك بحالة (بانتظار المراجعة). بعد إرسال صورة الإيصال في واتساب سيتم التفعيل فور موافقة الأدمن."
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = LocalAppColors.current.text
                                        )
                                        if (whatsappLaunchFailed || lastQueuedOffline) {
                                            OutlinedButton(
                                                onClick = { lastWhatsAppUrl?.let { openWhatsAppUrl(it) } },
                                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                            ) {
                                                Text("فتح محادثة واتساب الآن")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Utility & Recovery Actions
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onRefreshStatus,
                        enabled = !isBusy,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("refresh_subscription_status_button")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("تحديث الحالة")
                    }

                    OutlinedButton(
                        onClick = onOpenAuth,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("open_cloud_auth_from_paywall")
                    ) {
                        Icon(Icons.Default.Person, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("الحساب / الاستعادة")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onExportBackup,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("export_backup_from_paywall")
                    ) {
                        Icon(Icons.Default.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("تصدير نسخة")
                    }

                    OutlinedButton(
                        onClick = {
                            account?.localUserId?.let { clipboard.setText(AnnotatedString(it)) }
                            val waSupportUrl = SyncManager.buildWhatsAppSupportUrl(account)
                            openWhatsAppUrl(waSupportUrl)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("contact_support_button")
                    ) {
                        Icon(Icons.Default.SupportAgent, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("تواصل واتساب")
                    }
                }

                if (payments.isNotEmpty()) {
                    HorizontalDivider(color = LocalAppColors.current.border)
                    Text(
                        text = "سجل طلبات الاشتراك والمدفوعات",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = LocalAppColors.current.text
                    )
                    payments.take(6).forEach { pay ->
                        val (statusAr, statusColor) = when (pay.status) {
                            com.example.sync.PaymentStatus.APPROVED, com.example.sync.PaymentStatus.PAID -> "مقبول ومفعّل" to EmeraldGreen
                            com.example.sync.PaymentStatus.REJECTED, com.example.sync.PaymentStatus.FAILED -> "مرفوض" to CrimsonRed
                            else -> "بانتظار المراجعة" to AmberOrange
                        }
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = LocalAppColors.current.bg,
                            border = BorderStroke(1.dp, LocalAppColors.current.border),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${pay.planName.ifBlank { translateBillingPeriod(pay.billingPeriod) }} • ${MoneyUtils.formatPlanDisplayPrice(pay.amount, pay.currency, pay.currencyName, pay.currencySymbol)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold,
                                        color = LocalAppColors.current.text
                                    )
                                    Text(
                                        text = statusAr,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = statusColor
                                    )
                                }
                                if (pay.transferReference.isNotBlank()) {
                                    Text(
                                        text = "رقم الحوالة: ${pay.transferReference}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = LocalAppColors.current.textSub
                                    )
                                }
                                if (!pay.isSyncedToServer) {
                                    Text(
                                        text = "⏳ محفوظ محلياً — سيُرسل للخادم تلقائياً عند توفر الإنترنت",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = EarnedBlue
                                    )
                                }
                                if (pay.failureReason.isNotBlank()) {
                                    Text(
                                        text = "سبب الرفض / ملاحظة الإدارة: ${pay.failureReason}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = CrimsonRed
                                    )
                                }
                                if (pay.status == com.example.sync.PaymentStatus.PENDING_REVIEW || pay.status == com.example.sync.PaymentStatus.PENDING) {
                                    TextButton(
                                        onClick = {
                                            val waUrl = SyncManager.buildWhatsAppPaymentUrl(
                                                account = account,
                                                planName = pay.planName.ifBlank { pay.billingPeriod },
                                                billingPeriod = pay.billingPeriod,
                                                amount = pay.amount,
                                                currency = pay.currency,
                                                transferReference = pay.transferReference,
                                                userNote = pay.userNote,
                                                timestampMs = pay.createdAt
                                            )
                                            openWhatsAppUrl(waUrl)
                                        },
                                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)
                                    ) {
                                        Text("فتح واتساب لإرسال الإيصال", color = EmeraldGreen)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCustomEnterpriseDialog) {
        CustomEnterprisePlanDialog(
            account = account,
            onDismiss = { showCustomEnterpriseDialog = false }
        )
    }
}

@Composable
private fun CustomEnterprisePlanCard(
    onClick: () -> Unit
) {
    val colors = LocalAppColors.current
    val customAccent = AmberOrange
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = customAccent.copy(alpha = 0.08f),
        border = BorderStroke(1.25.dp, customAccent.copy(alpha = 0.55f)),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag("custom_enterprise_plan_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = customAccent.copy(alpha = 0.16f)
            ) {
                Icon(
                    imageVector = Icons.Default.AddBusiness,
                    contentDescription = null,
                    tint = customAccent,
                    modifier = Modifier
                        .padding(8.dp)
                        .size(20.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "باقة مخصصة للمؤسسات",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "لطلب زيادة عدد العمال أو تخصيص الاشتراك عبر الإدارة",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textSub,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                contentDescription = "فتح تفاصيل الباقة المخصصة",
                tint = customAccent
            )
        }
    }
}

@Composable
private fun CustomEnterprisePlanDialog(
    account: LocalAccountEntity?,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val colors = LocalAppColors.current

    var enterpriseName by remember { mutableStateOf("") }
    var extraWorkersText by remember { mutableStateOf("") }
    var errorNotice by remember { mutableStateOf<String?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthCompact)
                .imePadding()
                .testTag("custom_enterprise_plan_dialog"),
            shape = AppDesignTokens.ShapeDialog,
            color = colors.surface,
            border = BorderStroke(1.dp, AmberOrange.copy(alpha = 0.45f))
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
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.AddBusiness,
                        contentDescription = null,
                        tint = AmberOrange,
                        modifier = Modifier.size(28.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "باقة مخصصة للمؤسسات",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = colors.text
                        )
                        Text(
                            text = "زيادة عدد العمال أو تخصيص الاشتراك",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMuted
                        )
                    }
                }

                Text(
                    text = "هذه الباقة مخصصة لطلبات زيادة عدد العمال المسموح بهم أو تخصيص اشتراك مؤسستك. أرسل طلبك عبر واتساب ليتم الاتفاق وتفعيل الزيادة يدوياً من لوحة الإدارة.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSub
                )

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.bg,
                    border = BorderStroke(1.dp, colors.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val currentPlan = account?.activePlanName?.takeIf { it.isNotBlank() } ?: "غير محددة"
                        val currentWorkers = account?.maxWorkers?.takeIf { it > 0 }?.toString() ?: "غير محدد"
                        Text(
                            text = "• الباقة الحالية: $currentPlan\n• عدد العمال المسموح به حالياً: $currentWorkers",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.text
                        )
                    }
                }

                OutlinedTextField(
                    value = enterpriseName,
                    onValueChange = { enterpriseName = it },
                    label = { Text("اسم المؤسسة (اختياري)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_enterprise_name_input")
                )

                OutlinedTextField(
                    value = extraWorkersText,
                    onValueChange = { value ->
                        if (value.all { it.isDigit() } && value.length <= 4) {
                            extraWorkersText = value
                        }
                    },
                    label = { Text("عدد العمال الإضافيين المطلوب (مثال: 5)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_enterprise_extra_workers_input")
                )

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = EarnedBlue.copy(alpha = 0.08f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "تنبيه: لا يتم فتح العمال الإضافيين أو تغيير الباقة تلقائياً من هذه الصفحة. تتم المراجعة والتفعيل يدوياً عبر الإدارة بعد الاتفاق.",
                        style = MaterialTheme.typography.labelSmall,
                        color = EarnedBlue,
                        modifier = Modifier.padding(9.dp)
                    )
                }

                if (!errorNotice.isNullOrBlank()) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = CrimsonRed.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, CrimsonRed.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("custom_enterprise_whatsapp_error")
                    ) {
                        Text(
                            text = errorNotice!!,
                            style = MaterialTheme.typography.labelSmall,
                            color = CrimsonRed,
                            modifier = Modifier.padding(9.dp)
                        )
                    }
                }

                Button(
                    onClick = {
                        val extraCount = extraWorkersText.toIntOrNull()?.takeIf { it > 0 }
                        val waUrl = SyncManager.buildEnterpriseCustomWhatsAppUrl(
                            account = account,
                            enterpriseName = enterpriseName,
                            requestedExtraWorkers = extraCount
                        )
                        if (waUrl == null) {
                            errorNotice = "رقم واتساب الإدارة غير مضبوط حالياً في إعدادات التطبيق. يرجى المحاولة لاحقاً."
                        } else {
                            try {
                                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(waUrl))
                                context.startActivity(intent)
                                errorNotice = null
                            } catch (_: Exception) {
                                val msg = SyncManager.buildEnterpriseCustomWhatsAppMessage(
                                    account = account,
                                    enterpriseName = enterpriseName,
                                    requestedExtraWorkers = extraCount
                                )
                                clipboard.setText(AnnotatedString(msg))
                                errorNotice = "تعذر فتح تطبيق واتساب مباشرة، تم نسخ نص الطلب للحافظة لتتمكن من إرساله للإدارة."
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("custom_enterprise_whatsapp_button")
                ) {
                    Icon(Icons.Default.Chat, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "تواصل مع الإدارة عبر واتساب",
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }

                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("custom_enterprise_close_button")
                ) {
                    Text("إغلاق", color = colors.textSub)
                }
            }
        }
    }
}
