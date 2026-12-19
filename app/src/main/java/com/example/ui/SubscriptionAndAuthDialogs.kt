package com.example.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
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
    onDismiss: () -> Unit
) {
    var isSignInMode by remember(initialSignInMode) { mutableStateOf(initialSignInMode) }
    var selectedSection by remember {
        mutableStateOf(
            if (phoneOtpState.step != PhoneOtpStep.ENTER_PHONE) {
                CloudAuthMethodSection.PHONE
            } else {
                CloudAuthMethodSection.EMAIL
            }
        )
    }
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

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 520.dp)
                .testTag("cloud_auth_dialog"),
            shape = RoundedCornerShape(24.dp),
            color = LocalAppColors.current.surface,
            border = BorderStroke(1.dp, LocalAppColors.current.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            Icons.Default.VerifiedUser,
                            contentDescription = null,
                            tint = EarnedBlue,
                            modifier = Modifier.size(28.dp)
                        )
                        Column {
                            Text(
                                text = if (isSignInMode) "تسجيل الدخول واستعادة الحساب" else "إنشاء وربط حساب جديد",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = LocalAppColors.current.text
                            )
                            Text(
                                text = "اختر طريقة التسجيل أو الدخول المناسبة لك",
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalAppColors.current.textMuted
                            )
                        }
                    }
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Text("إغلاق", color = LocalAppColors.current.textSub)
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

                // Mode Switcher: Sign Up vs Sign In
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = !isSignInMode,
                        onClick = {
                            if (!isBusy) {
                                isSignInMode = false
                                validationError = null
                                onClearError()
                            }
                        },
                        label = { Text("إنشاء / ربط حساب") },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("auth_mode_signup")
                    )
                    FilterChip(
                        selected = isSignInMode,
                        onClick = {
                            if (!isBusy) {
                                isSignInMode = true
                                validationError = null
                                onClearError()
                            }
                        },
                        label = { Text("لدي حساب مسبق") },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("auth_mode_signin")
                    )
                }

                // METHOD 1 (TOP): Direct Email & Password Sign-In / Sign-Up (no Google picker or browser)
                val emailSelected = selectedSection == CloudAuthMethodSection.EMAIL
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (emailSelected) LocalAppColors.current.bg.copy(alpha = 0.55f) else LocalAppColors.current.bg,
                    border = BorderStroke(
                        width = if (emailSelected) 1.5.dp else 1.dp,
                        color = if (emailSelected) EarnedBlue.copy(alpha = 0.55f) else LocalAppColors.current.border
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("auth_method_email_card")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = !isBusy) {
                                    selectedSection = CloudAuthMethodSection.EMAIL
                                    validationError = null
                                    onClearError()
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AlternateEmail,
                                    contentDescription = "البريد الإلكتروني",
                                    tint = EarnedBlue
                                )
                                Column {
                                    Text(
                                        text = if (isSignInMode) {
                                            "الدخول عبر البريد الإلكتروني"
                                        } else {
                                            "التسجيل عبر البريد الإلكتروني"
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = LocalAppColors.current.text
                                    )
                                    Text(
                                        text = "باستخدام البريد الإلكتروني وكلمة المرور مباشرة",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = LocalAppColors.current.textMuted
                                    )
                                }
                            }
                            RadioButton(
                                selected = emailSelected,
                                onClick = {
                                    if (!isBusy) {
                                        selectedSection = CloudAuthMethodSection.EMAIL
                                        validationError = null
                                        onClearError()
                                    }
                                }
                            )
                        }

                        AnimatedVisibility(visible = emailSelected) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                if (!isSignInMode) {
                                    OutlinedTextField(
                                        value = name,
                                        onValueChange = { name = it; validationError = null },
                                        label = { Text("الاسم الكامل") },
                                        leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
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
                }

                // METHOD 2 (BOTTOM): Phone Registration & Sign-In (+967 Yemen + Carriers + SMS OTP)
                val phoneSelected = selectedSection == CloudAuthMethodSection.PHONE
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (phoneSelected) LocalAppColors.current.bg.copy(alpha = 0.55f) else LocalAppColors.current.bg,
                    border = BorderStroke(
                        width = if (phoneSelected) 1.5.dp else 1.dp,
                        color = if (phoneSelected) EmeraldGreen.copy(alpha = 0.65f) else LocalAppColors.current.border
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("auth_method_phone_card")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = !isBusy) {
                                    selectedSection = CloudAuthMethodSection.PHONE
                                    validationError = null
                                    onClearError()
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PhoneAndroid,
                                    contentDescription = "التسجيل عبر رقم الهاتف",
                                    tint = EmeraldGreen
                                )
                                Column {
                                    Text(
                                        text = if (isSignInMode) {
                                            "الدخول عبر رقم الهاتف"
                                        } else {
                                            "التسجيل عبر رقم الهاتف"
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = LocalAppColors.current.text
                                    )
                                    Text(
                                        text = if (isSignInMode) {
                                            "اليمن (+967) بالرقم وكلمة المرور"
                                        } else {
                                            "التحقق برسالة SMS • اليمن (+967) فقط حالياً"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = LocalAppColors.current.textMuted
                                    )
                                }
                            }
                            RadioButton(
                                selected = phoneSelected,
                                onClick = {
                                    if (!isBusy) {
                                        selectedSection = CloudAuthMethodSection.PHONE
                                        validationError = null
                                        onClearError()
                                    }
                                }
                            )
                        }

                        AnimatedVisibility(visible = phoneSelected) {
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

                // METHOD 3 (SEPARATE): Google Sign-In / Sign-Up (standalone option, decoupled from Email)
                val googleSelected = selectedSection == CloudAuthMethodSection.GOOGLE
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (googleSelected) LocalAppColors.current.bg.copy(alpha = 0.55f) else LocalAppColors.current.bg,
                    border = BorderStroke(
                        width = if (googleSelected) 1.5.dp else 1.dp,
                        color = if (googleSelected) EarnedBlue.copy(alpha = 0.55f) else LocalAppColors.current.border
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("auth_method_google_card")
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = !isBusy) {
                                    selectedSection = CloudAuthMethodSection.GOOGLE
                                    validationError = null
                                    onClearError()
                                },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AccountCircle,
                                    contentDescription = "حساب Google",
                                    tint = EarnedBlue
                                )
                                Column {
                                    Text(
                                        text = if (isSignInMode) {
                                            "الدخول بحساب Google"
                                        } else {
                                            "التسجيل بحساب Google"
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = LocalAppColors.current.text
                                    )
                                    Text(
                                        text = "خيار منفصل عبر حساب Google",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = LocalAppColors.current.textMuted
                                    )
                                }
                            }
                            RadioButton(
                                selected = googleSelected,
                                onClick = {
                                    if (!isBusy) {
                                        selectedSection = CloudAuthMethodSection.GOOGLE
                                        validationError = null
                                        onClearError()
                                    }
                                }
                            )
                        }

                        AnimatedVisibility(visible = googleSelected) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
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

                                OutlinedButton(
                                    onClick = {
                                        validationError = null
                                        activeAuthAction = "GOOGLE"
                                        if (referralCode.isNotBlank()) {
                                            onReferralCodeEntered(referralCode.trim())
                                        }
                                        onGoogleSignIn()
                                    },
                                    enabled = !isBusy,
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, LocalAppColors.current.border),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 50.dp)
                                        .testTag("auth_google_signin_button")
                                ) {
                                    if (isGoogleLoading) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(20.dp),
                                            strokeWidth = 2.dp,
                                            color = EarnedBlue
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "جاري المصادقة عبر Google...",
                                            fontWeight = FontWeight.Bold,
                                            color = LocalAppColors.current.text
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.AccountCircle,
                                            contentDescription = "تسجيل الدخول عبر Google",
                                            tint = EarnedBlue
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = "المتابعة بحساب Google",
                                            fontWeight = FontWeight.Bold,
                                            color = LocalAppColors.current.text
                                        )
                                    }
                                }

                                if (showGoogleBrowserFallback) {
                                    Button(
                                        onClick = {
                                            validationError = null
                                            activeAuthAction = "GOOGLE"
                                            if (referralCode.isNotBlank()) {
                                                onReferralCodeEntered(referralCode.trim())
                                            }
                                            onGoogleBrowserSignIn()
                                        },
                                        enabled = !isBusy,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = EarnedBlue.copy(alpha = 0.14f),
                                            contentColor = EarnedBlue
                                        ),
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.65f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 50.dp)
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
    val effectiveStatus = SyncManager.evaluateEffectiveLocalAccess(context, account)
    val remainingDays = SyncManager.remainingTrialOrAccessDays(context, account)
    val dayFmt = remember { SimpleDateFormat("yyyy/MM/dd", Locale.US) }

    var selectedPlanForTransfer by remember { mutableStateOf<CachedPlanEntity?>(null) }
    var transferReference by remember { mutableStateOf("") }
    var userNote by remember { mutableStateOf("") }
    var lastWhatsAppUrl by remember { mutableStateOf<String?>(null) }
    var lastQueuedOffline by remember { mutableStateOf(false) }
    var whatsappLaunchFailed by remember { mutableStateOf(false) }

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
                .fillMaxWidth(0.95f)
                .widthIn(max = 560.dp)
                .testTag("subscription_paywall_dialog"),
            shape = RoundedCornerShape(24.dp),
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
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "الاشتراك وصلاحيات الحساب",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = LocalAppColors.current.text
                    )
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("paywall_close_button")
                    ) {
                        Text("إغلاق (عرض فقط)", color = LocalAppColors.current.textSub)
                    }
                }

                // Status Hero Box
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            Brush.linearGradient(
                                colors = listOf(bannerColor.copy(alpha = 0.22f), bannerColor.copy(alpha = 0.08f))
                            ),
                            shape = RoundedCornerShape(18.dp)
                        )
                        .padding(16.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.WorkspacePremium, contentDescription = null, tint = bannerColor)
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
                            val tierDesc = if (isEntAcc) "حساب مؤسسة (${account.maxWorkers} عمال)" else "حساب فردي (عامل واحد)"
                            Text(
                                text = "$tierDesc • انتهاء الصلاحية: ${dayFmt.format(Date(account.accessUntil))}",
                                style = MaterialTheme.typography.labelSmall,
                                color = LocalAppColors.current.textMuted
                            )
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
                            text = "اختر باقة الاشتراك (الدفع بالتحويل البنكي / الحوالة)",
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
                            filteredPlans.forEach { plan ->
                                val finalPrice = MoneyUtils.roundMoney2(plan.price * (1.0 - plan.discountPercent / 100.0))
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = LocalAppColors.current.bg,
                                    border = BorderStroke(
                                        1.dp,
                                        if (plan.billingPeriod == "YEARLY") EmeraldGreen.copy(alpha = 0.6f) else LocalAppColors.current.border
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("paywall_plan_card_${plan.code}")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(14.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            val tierLabel = if (plan.accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)) {
                                                "باقة مؤسسة • حتى ${plan.maxWorkers} عمال"
                                            } else {
                                                "باقة فردية • عامل واحد"
                                            }
                                            val opsText = plan.operationsLimit?.let { " • حتى $it عملية" } ?: ""
                                            Text(
                                                text = plan.name,
                                                fontWeight = FontWeight.Bold,
                                                color = LocalAppColors.current.text
                                            )
                                            Text(
                                                text = "$tierLabel$opsText",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (plan.accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)) EarnedBlue else EmeraldGreen
                                            )
                                            if (plan.description.isNotBlank()) {
                                                Text(
                                                    text = plan.description,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = LocalAppColors.current.textMuted
                                                )
                                            }
                                            if (plan.features.isNotBlank()) {
                                                Text(
                                                    text = "المميزات: ${plan.features}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = LocalAppColors.current.textSub
                                                )
                                            }
                                            Text(
                                                text = "${MoneyUtils.formatPlanDisplayPrice(finalPrice, plan.currency, plan.currencyName, plan.currencySymbol)} / ${plan.durationDays} يوم",
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = EmeraldGreen
                                            )
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Button(
                                            onClick = {
                                                selectedPlanForTransfer = plan
                                                lastWhatsAppUrl = null
                                                whatsappLaunchFailed = false
                                            },
                                            enabled = !isBusy && effectiveStatus != AccountStatus.BLOCKED,
                                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("subscribe_plan_button_${plan.code}")
                                        ) {
                                            Text("اشترك الآن", color = Color.White, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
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
}
