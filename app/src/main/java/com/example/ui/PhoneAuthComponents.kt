package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.EarnedBlue
import com.example.ui.theme.EmeraldGreen
import com.example.util.AppErrorFormatter
import com.example.util.PhoneCountryAndCarrierHelper
import com.example.util.PhoneCountryOption
import com.example.util.YemenTelecomCarrier
import com.example.viewmodel.PasswordResetStep
import com.example.viewmodel.PasswordResetUiState
import com.example.viewmodel.PhoneLinkStep
import com.example.viewmodel.PhoneLinkUiState
import com.example.viewmodel.PhoneOtpStep
import com.example.viewmodel.PhoneOtpUiState

@Composable
fun PhoneAuthSection(
    isSignInMode: Boolean,
    isBusy: Boolean,
    activeAuthMethod: String?,
    phoneOtpState: PhoneOtpUiState,
    externalError: String?,
    initialDisplayName: String = "",
    initialReferralCode: String = "",
    onReferralCodeEntered: (String) -> Unit = {},
    onSelectCountry: (PhoneCountryOption) -> Unit,
    onUpdatePhoneDigits: (String) -> Unit,
    onSendPhoneOtp: () -> Unit,
    onVerifyPhoneOtp: (otpCode: String) -> Unit,
    onCompletePhoneOtp: (
        displayName: String,
        password: String,
        confirmPassword: String,
        referredByCode: String
    ) -> Unit,
    onResetPhoneOtp: (keepPhoneDigits: Boolean) -> Unit,
    onPhoneSignIn: (phoneE164: String, password: String) -> Unit,
    onForgotPasswordClick: () -> Unit = {}
) {
    var localError by remember { mutableStateOf<String?>(null) }
    var otpCode by remember(phoneOtpState.step) { mutableStateOf("") }
    var signupName by remember(initialDisplayName) { mutableStateOf(initialDisplayName) }
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var newPassVisible by remember { mutableStateOf(false) }
    var confirmPassVisible by remember { mutableStateOf(false) }
    var referralCode by remember(initialReferralCode) { mutableStateOf(initialReferralCode) }
    var signInPassword by remember { mutableStateOf("") }
    var signInPassVisible by remember { mutableStateOf(false) }

    val selectedCountry = phoneOtpState.selectedCountry
    val isYemenActive = selectedCountry.isEnabled &&
        selectedCountry.dialCode == PhoneCountryAndCarrierHelper.YEMEN_DIAL_CODE
    val detectedCarrier = remember(phoneOtpState.localDigits, isYemenActive) {
        if (isYemenActive) PhoneCountryAndCarrierHelper.detectYemenCarrier(phoneOtpState.localDigits) else null
    }
    val combinedError = localError
        ?: if (!isYemenActive) {
            AppErrorFormatter.withCode(
                PhoneCountryAndCarrierHelper.UNSUPPORTED_COUNTRY_MESSAGE,
                "PHONE-COUNTRY-DISABLED"
            )
        } else {
            externalError
        }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (!isSignInMode) {
            PhoneOtpProgressHeader(currentStep = phoneOtpState.step)
        }

        val showPhoneNumberEditor = isSignInMode || phoneOtpState.step == PhoneOtpStep.ENTER_PHONE
        if (showPhoneNumberEditor) {
            CountryDialCodeSelector(
                selectedCountry = selectedCountry,
                enabled = !isBusy,
                onSelectCountry = { option ->
                    localError = null
                    onSelectCountry(option)
                }
            )

            YemenPhoneNineDigitField(
                localDigits = phoneOtpState.localDigits,
                dialCode = selectedCountry.dialCode,
                enabled = !isBusy && isYemenActive,
                carrier = detectedCarrier,
                onDigitsChanged = { raw ->
                    localError = null
                    onUpdatePhoneDigits(raw)
                }
            )

            AnimatedVisibility(
                visible = detectedCarrier != null && isYemenActive,
                enter = fadeIn(),
                exit = fadeOut()
            ) {
                detectedCarrier?.let { carrier ->
                    DetectedCarrierBanner(carrier = carrier)
                }
            }

            if (isYemenActive && phoneOtpState.localDigits.length >= 2 && detectedCarrier == null) {
                Surface(
                    color = CrimsonRed.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "النطاقات اليمنية المعتمدة: 77 / 78 (يمن موبايل)، 71 (سبأفون)، 73 (YOU)، 70 (Y)",
                        style = MaterialTheme.typography.bodySmall,
                        color = CrimsonRed,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
        }

        if (!isSignInMode) {
            when (phoneOtpState.step) {
                PhoneOtpStep.ENTER_PHONE -> {
                    PhoneAuthErrorBanner(message = combinedError)

                    Button(
                        onClick = {
                            val err = PhoneCountryAndCarrierHelper.validateCountryAndYemenPhone(
                                selectedCountry,
                                phoneOtpState.localDigits
                            )
                            if (err != null) {
                                localError = err
                                return@Button
                            }
                            localError = null
                            onSendPhoneOtp()
                        },
                        enabled = !isBusy && isYemenActive,
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("auth_send_otp_button")
                    ) {
                        if (isBusy && activeAuthMethod == "PHONE_OTP") {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "جاري إرسال رمز التحقق...",
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Sms,
                                contentDescription = "إرسال رمز التحقق",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "إرسال رمز التحقق",
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }
                }

                PhoneOtpStep.VERIFY_OTP -> {
                    val targetPhone = phoneOtpState.verifiedPhoneE164.ifBlank {
                        PhoneCountryAndCarrierHelper.toE164YemenPhone(phoneOtpState.localDigits)
                    }
                    Surface(
                        color = EarnedBlue.copy(alpha = 0.1f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "تم إرسال رمز التحقق عبر SMS إلى:",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = LocalAppColors.current.textSub
                                )
                                Text(
                                    text = targetPhone,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = EarnedBlue
                                )
                            }
                            TextButton(
                                onClick = {
                                    localError = null
                                    onResetPhoneOtp(true)
                                },
                                enabled = !isBusy,
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("auth_change_phone_button")
                            ) {
                                Text("تغيير الرقم", fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    detectedCarrier?.let { carrier ->
                        DetectedCarrierBanner(carrier = carrier)
                    }

                    OutlinedTextField(
                        value = otpCode,
                        onValueChange = { raw ->
                            val clean = PhoneCountryAndCarrierHelper.normalizeAsciiDigits(raw).take(6)
                            otpCode = clean
                            localError = null
                        },
                        label = { Text("رمز التحقق (6 أرقام)") },
                        placeholder = { Text("••••••") },
                        leadingIcon = { Icon(Icons.Default.Pin, contentDescription = null) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("auth_otp_code_input")
                    )

                    PhoneAuthErrorBanner(message = combinedError)

                    Button(
                        onClick = {
                            val clean = PhoneCountryAndCarrierHelper.normalizeAsciiDigits(otpCode)
                            if (clean.length < 4) {
                                localError = AppErrorFormatter.withCode(
                                    "يرجى إدخال رمز التحقق المرسل إلى هاتفك",
                                    "AUTH-OTP-LEN"
                                )
                                return@Button
                            }
                            localError = null
                            onVerifyPhoneOtp(clean)
                        },
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("auth_verify_otp_button")
                    ) {
                        if (isBusy && activeAuthMethod == "PHONE_OTP") {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "جاري التحقق من الرمز...",
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Verified,
                                contentDescription = "تأكيد رمز التحقق",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "تأكيد رمز التحقق",
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }

                    val canResend = phoneOtpState.resendCooldownSeconds <= 0 && !isBusy
                    OutlinedButton(
                        onClick = {
                            localError = null
                            onSendPhoneOtp()
                        },
                        enabled = canResend,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("auth_resend_otp_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "إعادة إرسال الرمز",
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        val label = if (phoneOtpState.resendCooldownSeconds > 0) {
                            "إعادة إرسال الرمز (${phoneOtpState.resendCooldownSeconds}ث)"
                        } else {
                            "إعادة إرسال رمز التحقق"
                        }
                        Text(label, fontWeight = FontWeight.SemiBold)
                    }
                }

                PhoneOtpStep.CREATE_PASSWORD -> {
                    Surface(
                        color = EmeraldGreen.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.45f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = EmeraldGreen,
                                modifier = Modifier.size(22.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "تم التحقق من رقم الهاتف بنجاح",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = EmeraldGreen
                                )
                                Text(
                                    text = phoneOtpState.verifiedPhoneE164.ifBlank {
                                        PhoneCountryAndCarrierHelper.toE164YemenPhone(phoneOtpState.localDigits)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LocalAppColors.current.textSub
                                )
                            }
                            detectedCarrier?.let { carrier ->
                                Icon(
                                    imageVector = Icons.Default.SimCard,
                                    contentDescription = carrier.nameAr,
                                    tint = EmeraldGreen,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = signupName,
                        onValueChange = { signupName = it; localError = null },
                        label = { Text("الاسم الكامل") },
                        leadingIcon = { Icon(Icons.Default.Person, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("auth_phone_name_input")
                    )

                    OutlinedTextField(
                        value = newPassword,
                        onValueChange = { newPassword = it; localError = null },
                        label = { Text("إنشاء كلمة المرور (6 أحرف فأكثر)") },
                        leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                        trailingIcon = {
                            IconButton(onClick = { newPassVisible = !newPassVisible }) {
                                Icon(
                                    imageVector = if (newPassVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = "إظهار/إخفاء كلمة المرور"
                                )
                            }
                        },
                        visualTransformation = if (newPassVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("auth_phone_new_password_input")
                    )

                    OutlinedTextField(
                        value = confirmPassword,
                        onValueChange = { confirmPassword = it; localError = null },
                        label = { Text("تأكيد كلمة المرور") },
                        leadingIcon = { Icon(Icons.Default.LockReset, contentDescription = null) },
                        trailingIcon = {
                            IconButton(onClick = { confirmPassVisible = !confirmPassVisible }) {
                                Icon(
                                    imageVector = if (confirmPassVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = "إظهار/إخفاء تأكيد كلمة المرور"
                                )
                            }
                        },
                        visualTransformation = if (confirmPassVisible) VisualTransformation.None else PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("auth_phone_confirm_password_input")
                    )

                    OutlinedTextField(
                        value = referralCode,
                        onValueChange = {
                            referralCode = it
                            onReferralCodeEntered(it.trim())
                            localError = null
                        },
                        label = { Text("كود الدعوة (اختياري)") },
                        placeholder = { Text("مثال: SW-AB12CD") },
                        leadingIcon = { Icon(Icons.Default.CardGiftcard, contentDescription = null) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("auth_phone_referral_input")
                    )

                    PhoneAuthErrorBanner(message = combinedError)

                    Button(
                        onClick = {
                            if (signupName.trim().isBlank()) {
                                localError = AppErrorFormatter.withCode(
                                    "يرجى إدخال الاسم الكامل",
                                    "AUTH-VAL-NAME"
                                )
                                return@Button
                            }
                            if (newPassword.length < 6) {
                                localError = AppErrorFormatter.withCode(
                                    "كلمة المرور يجب أن تكون 6 أحرف على الأقل",
                                    "AUTH-VAL-PASSWORD"
                                )
                                return@Button
                            }
                            if (newPassword != confirmPassword) {
                                localError = AppErrorFormatter.withCode(
                                    "كلمة المرور وتأكيد كلمة المرور غير متطابقتين",
                                    "AUTH-VAL-PASSWORD-MATCH"
                                )
                                return@Button
                            }
                            localError = null
                            onReferralCodeEntered(referralCode.trim())
                            onCompletePhoneOtp(
                                signupName.trim(),
                                newPassword,
                                confirmPassword,
                                referralCode.trim()
                            )
                        },
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .testTag("auth_complete_phone_signup_button")
                    ) {
                        if (isBusy && activeAuthMethod == "PHONE_OTP") {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "جاري إنشاء الحساب...",
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.DoneAll,
                                contentDescription = "إكمال التسجيل والدخول للحساب",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "إكمال التسجيل والدخول للحساب",
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }
                }
            }
        } else {
            // Sign-In with registered Phone Number + Password
            OutlinedTextField(
                value = signInPassword,
                onValueChange = { signInPassword = it; localError = null },
                label = { Text("كلمة المرور (6 أحرف فأكثر)") },
                leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                trailingIcon = {
                    IconButton(onClick = { signInPassVisible = !signInPassVisible }) {
                        Icon(
                            imageVector = if (signInPassVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = "إظهار/إخفاء كلمة المرور"
                        )
                    }
                },
                visualTransformation = if (signInPassVisible) VisualTransformation.None else PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("auth_phone_login_password_input")
            )

            PhoneAuthErrorBanner(message = combinedError)

            Button(
                onClick = {
                    val phoneErr = PhoneCountryAndCarrierHelper.validateCountryAndYemenPhone(
                        selectedCountry,
                        phoneOtpState.localDigits
                    )
                    if (phoneErr != null) {
                        localError = phoneErr
                        return@Button
                    }
                    if (signInPassword.length < 6) {
                        localError = AppErrorFormatter.withCode(
                            "كلمة المرور يجب أن تكون 6 أحرف على الأقل",
                            "AUTH-VAL-PASSWORD"
                        )
                        return@Button
                    }
                    localError = null
                    val e164 = PhoneCountryAndCarrierHelper.toE164YemenPhone(phoneOtpState.localDigits)
                    onPhoneSignIn(e164, signInPassword)
                },
                enabled = !isBusy && isYemenActive,
                colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .testTag("auth_phone_signin_button")
            ) {
                if (isBusy && activeAuthMethod == "PHONE") {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = Color.White
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.PhoneAndroid,
                        contentDescription = "دخول برقم الهاتف",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "دخول برقم الهاتف واستعادة بياناتي",
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(
                    onClick = onForgotPasswordClick,
                    enabled = !isBusy,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("forgot_password_phone_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.LockReset,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = EarnedBlue
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "نسيت كلمة المرور؟ استعادة عبر SMS",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = EarnedBlue
                    )
                }
            }
        }
    }
}

@Composable
private fun PhoneOtpProgressHeader(currentStep: PhoneOtpStep) {
    val stepIndex = when (currentStep) {
        PhoneOtpStep.ENTER_PHONE -> 1
        PhoneOtpStep.VERIFY_OTP -> 2
        PhoneOtpStep.CREATE_PASSWORD -> 3
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        val labels = listOf(1 to "1. الهاتف", 2 to "2. الرمز", 3 to "3. كلمة المرور")
        labels.forEach { (idx, title) ->
            val active = idx == stepIndex
            val completed = idx < stepIndex
            val bgColor = when {
                completed -> EmeraldGreen.copy(alpha = 0.16f)
                active -> EarnedBlue.copy(alpha = 0.16f)
                else -> LocalAppColors.current.bg
            }
            val textColor = when {
                completed -> EmeraldGreen
                active -> EarnedBlue
                else -> LocalAppColors.current.textMuted
            }
            Surface(
                color = bgColor,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(
                    1.dp,
                    if (active || completed) textColor.copy(alpha = 0.45f) else LocalAppColors.current.border
                ),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (active || completed) FontWeight.Bold else FontWeight.Medium,
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 7.dp)
                )
            }
        }
    }
}

@Composable
private fun CountryDialCodeSelector(
    selectedCountry: PhoneCountryOption,
    enabled: Boolean,
    onSelectCountry: (PhoneCountryOption) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }

    Box(modifier = Modifier.fillMaxWidth()) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = LocalAppColors.current.bg,
            border = BorderStroke(
                1.dp,
                if (selectedCountry.isEnabled) LocalAppColors.current.border else CrimsonRed.copy(alpha = 0.65f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(enabled = enabled) { expanded = true }
                .testTag("auth_phone_country_selector")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = selectedCountry.flagEmoji,
                        style = MaterialTheme.typography.titleLarge
                    )
                    Column {
                        Text(
                            text = "${selectedCountry.nameAr} (${selectedCountry.dialCode})",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = LocalAppColors.current.text
                        )
                        Text(
                            text = if (selectedCountry.isEnabled) "الدولة مفعلة لإرسال رمز SMS" else "غير مفعل حالياً",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selectedCountry.isEnabled) EmeraldGreen else CrimsonRed
                        )
                    }
                }
                Icon(
                    imageVector = Icons.Default.ArrowDropDown,
                    contentDescription = "اختر الدولة ومفتاح الاتصال",
                    tint = LocalAppColors.current.textSub
                )
            }
        }

        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.fillMaxWidth(0.84f)
        ) {
            PhoneCountryAndCarrierHelper.SUPPORTED_COUNTRIES.forEach { country ->
                DropdownMenuItem(
                    text = {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${country.flagEmoji} ${country.nameAr} (${country.dialCode})",
                                fontWeight = if (country.isEnabled) FontWeight.Bold else FontWeight.Normal,
                                color = if (country.isEnabled) {
                                    LocalAppColors.current.text
                                } else {
                                    LocalAppColors.current.textMuted
                                }
                            )
                            Text(
                                text = if (country.isEnabled) "مفعل" else "غير مفعل",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (country.isEnabled) EmeraldGreen else CrimsonRed
                            )
                        }
                    },
                    onClick = {
                        expanded = false
                        onSelectCountry(country)
                    },
                    modifier = Modifier.testTag("auth_country_option_${country.isoCode.lowercase()}")
                )
            }
        }
    }
}

@Composable
internal fun YemenPhoneNineDigitField(
    localDigits: String,
    dialCode: String,
    enabled: Boolean,
    carrier: YemenTelecomCarrier?,
    onDigitsChanged: (String) -> Unit
) {
    val digitCount = localDigits.length
    OutlinedTextField(
        value = localDigits,
        onValueChange = onDigitsChanged,
        enabled = enabled,
        label = { Text("رقم الهاتف (9 أرقام)") },
        placeholder = { Text("77XXXXXXX") },
        leadingIcon = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.padding(start = 10.dp)
            ) {
                Surface(
                    color = EarnedBlue.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = dialCode,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = EarnedBlue,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        },
        trailingIcon = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(end = 8.dp)
            ) {
                if (carrier != null) {
                    Icon(
                        imageVector = Icons.Default.SimCard,
                        contentDescription = carrier.nameAr,
                        tint = EarnedBlue,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Text(
                    text = "$digitCount/9",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (digitCount == 9 && carrier != null) EmeraldGreen else LocalAppColors.current.textMuted
                )
            }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
        singleLine = true,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("auth_phone_local_input")
    )
}

@Composable
internal fun DetectedCarrierBanner(carrier: YemenTelecomCarrier) {
    Surface(
        color = EarnedBlue.copy(alpha = 0.08f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.30f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("auth_phone_carrier_badge")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(EarnedBlue.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.SimCard,
                    contentDescription = carrier.nameAr,
                    tint = EarnedBlue,
                    modifier = Modifier.size(18.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = carrier.nameAr,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = LocalAppColors.current.text
                )
                Text(
                    text = "بادئة الرقم: ${carrier.prefixes.joinToString("/")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = LocalAppColors.current.textSub
                )
            }
            Surface(
                color = EmeraldGreen.copy(alpha = 0.14f),
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = "رقم يمني صالح",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = EmeraldGreen,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}

@Composable
fun YemenCarrierLogoBadge(
    carrier: YemenTelecomCarrier,
    modifier: Modifier = Modifier,
    showName: Boolean = true,
    compact: Boolean = false
) {
    val iconSize = if (compact) 14.dp else 16.dp
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = EarnedBlue.copy(alpha = 0.10f),
        border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.28f)),
        modifier = modifier.testTag("carrier_badge_${carrier.name.lowercase()}")
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (compact) 7.dp else 9.dp,
                vertical = if (compact) 3.dp else 4.dp
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = Icons.Default.SimCard,
                contentDescription = carrier.nameAr,
                tint = EarnedBlue,
                modifier = Modifier.size(iconSize)
            )
            if (showName) {
                Text(
                    text = carrier.nameAr,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = LocalAppColors.current.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Clean SIM slot selector populated from Android SubscriptionManager when available,
 * falling back to generic "الشريحة 1" / "الشريحة 2" labels without fake carrier icons.
 */
@Composable
fun SimSlotSelectorCard(
    modifier: Modifier = Modifier,
    onSlotSelected: (com.example.util.DeviceSimSlot) -> Unit = {}
) {
    val context = LocalContext.current
    val colors = LocalAppColors.current
    val slots = remember(context) {
        com.example.util.SimSubscriptionHelper.getAvailableSimSlots(context)
    }
    var selectedSubId by remember(context) {
        mutableIntStateOf(com.example.util.SimSubscriptionHelper.getSelectedSubscriptionId(context))
    }
    val hasSystemInfo = slots.any { it.isFromSystem }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.bg,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier
            .fillMaxWidth()
            .testTag("sim_slot_selector_card")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.SimCard,
                    contentDescription = "اختيار الشريحة",
                    tint = EarnedBlue,
                    modifier = Modifier.size(18.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "الشريحة الافتراضية على الجهاز",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = colors.text
                    )
                    Text(
                        text = if (hasSystemInfo) {
                            "تم قراءة أسماء الشرائح مباشرة من نظام Android"
                        } else {
                            "لم تتوفر تفاصيل الشريحة من النظام؛ يتم عرض أسماء عامة"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textMuted
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                slots.forEach { slot ->
                    val isSelected = selectedSubId == slot.subscriptionId
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isSelected) EarnedBlue.copy(alpha = 0.14f) else colors.surface,
                        border = BorderStroke(
                            width = if (isSelected) 1.5.dp else 1.dp,
                            color = if (isSelected) EarnedBlue else colors.border
                        ),
                        onClick = {
                            selectedSubId = slot.subscriptionId
                            com.example.util.SimSubscriptionHelper.setSelectedSubscriptionId(context, slot.subscriptionId)
                            onSlotSelected(slot)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("sim_slot_option_${slot.slotIndex + 1}")
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = slot.displayLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) EarnedBlue else colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (slot.phoneNumber.isNotBlank()) {
                                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                    Text(
                                        text = slot.phoneNumber,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = colors.textMuted,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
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

@Composable
fun PhoneWithCarrierBadge(
    rawPhone: String,
    modifier: Modifier = Modifier,
    textStyle: TextStyle = MaterialTheme.typography.bodySmall,
    textColor: Color = LocalAppColors.current.textSub,
    compact: Boolean = true,
    showCarrierName: Boolean = true
) {
    val cleanPhone = rawPhone.trim()
    if (cleanPhone.isEmpty()) return
    val carrier = remember(cleanPhone) {
        PhoneCountryAndCarrierHelper.detectYemenCarrierFromAnyPhone(cleanPhone)
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Text(
                text = cleanPhone,
                style = textStyle,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (carrier != null) {
            YemenCarrierLogoBadge(
                carrier = carrier,
                showName = showCarrierName,
                compact = compact
            )
        }
    }
}

@Composable
fun PasswordRecoverySection(
    state: PasswordResetUiState,
    isBusy: Boolean,
    errorMessage: String?,
    onSwitchMode: (isPhoneMode: Boolean) -> Unit,
    onUpdateEmail: (String) -> Unit,
    onUpdatePhoneDigits: (String) -> Unit,
    onSendEmailReset: () -> Unit,
    onSendPhoneOtp: () -> Unit,
    onVerifyPhoneOtp: (String) -> Unit,
    onCompletePhoneReset: (newPassword: String, confirmPassword: String) -> Unit,
    onBackToSignIn: () -> Unit
) {
    val isPhoneMode = state.step == PasswordResetStep.PHONE_ENTER ||
        state.step == PasswordResetStep.PHONE_VERIFY_OTP ||
        state.step == PasswordResetStep.PHONE_NEW_PASSWORD
    var otpCode by remember(state.step) { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var newPassVisible by remember { mutableStateOf(false) }
    var confirmPassVisible by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }
    val detectedCarrier = remember(state.localDigits) {
        PhoneCountryAndCarrierHelper.detectYemenCarrier(state.localDigits)
    }
    val displayError = localError ?: errorMessage

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("password_recovery_section"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Surface(
            color = EarnedBlue.copy(alpha = 0.10f),
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.35f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.LockReset,
                        contentDescription = "استعادة كلمة المرور",
                        tint = EarnedBlue
                    )
                    Column {
                        Text(
                            text = "استعادة كلمة المرور",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = LocalAppColors.current.text
                        )
                        Text(
                            text = if (isPhoneMode) "عبر رمز SMS على رقم الهاتف المرتبط" else "عبر رابط الاستعادة إلى البريد الإلكتروني",
                            style = MaterialTheme.typography.labelSmall,
                            color = LocalAppColors.current.textSub
                        )
                    }
                }
                TextButton(
                    onClick = onBackToSignIn,
                    enabled = !isBusy,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("password_reset_back_button")
                ) {
                    Text("العودة للدخول", fontWeight = FontWeight.Bold)
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = !isPhoneMode,
                onClick = {
                    if (!isBusy) {
                        localError = null
                        onSwitchMode(false)
                    }
                },
                label = { Text("عبر البريد الإلكتروني") },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("password_reset_mode_email")
            )
            FilterChip(
                selected = isPhoneMode,
                onClick = {
                    if (!isBusy) {
                        localError = null
                        onSwitchMode(true)
                    }
                },
                label = { Text("عبر رقم الهاتف SMS") },
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("password_reset_mode_phone")
            )
        }

        when (state.step) {
            PasswordResetStep.IDLE, PasswordResetStep.EMAIL_INPUT -> {
                OutlinedTextField(
                    value = state.email,
                    onValueChange = {
                        localError = null
                        onUpdateEmail(it)
                    },
                    enabled = !isBusy,
                    label = { Text("البريد الإلكتروني المسجل") },
                    placeholder = { Text("name@example.com") },
                    leadingIcon = { Icon(Icons.Default.Email, contentDescription = null) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("password_reset_email_input")
                )
                PhoneAuthErrorBanner(message = displayError)
                Button(
                    onClick = {
                        localError = null
                        onSendEmailReset()
                    },
                    enabled = !isBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = EarnedBlue),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .testTag("password_reset_send_email_button")
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                    } else {
                        Icon(Icons.Default.MarkEmailRead, contentDescription = null, tint = Color.White)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("إرسال رابط استعادة كلمة المرور", fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
            }

            PasswordResetStep.EMAIL_SENT -> {
                Surface(
                    color = EmeraldGreen.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("password_reset_email_sent_banner")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "✅ تم إرسال رابط استعادة كلمة المرور",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = EmeraldGreen
                        )
                        Text(
                            text = "تحقق من البريد (${state.email}) وافتح الرابط لتعيين كلمة مرور جديدة ثم عُد لتسجيل الدخول.",
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalAppColors.current.text
                        )
                    }
                }
                Button(
                    onClick = onBackToSignIn,
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text("العودة لتسجيل الدخول", fontWeight = FontWeight.Bold, color = Color.White)
                }
            }

            PasswordResetStep.PHONE_ENTER -> {
                YemenPhoneNineDigitField(
                    localDigits = state.localDigits,
                    dialCode = PhoneCountryAndCarrierHelper.YEMEN_DIAL_CODE,
                    enabled = !isBusy,
                    carrier = detectedCarrier,
                    onDigitsChanged = { raw ->
                        localError = null
                        onUpdatePhoneDigits(raw)
                    }
                )
                AnimatedVisibility(visible = detectedCarrier != null) {
                    detectedCarrier?.let { DetectedCarrierBanner(carrier = it) }
                }
                PhoneAuthErrorBanner(message = displayError)
                Button(
                    onClick = {
                        val err = PhoneCountryAndCarrierHelper.validateCountryAndYemenPhone(
                            PhoneCountryAndCarrierHelper.DEFAULT_COUNTRY,
                            state.localDigits
                        )
                        if (err != null) {
                            localError = err
                            return@Button
                        }
                        localError = null
                        onSendPhoneOtp()
                    },
                    enabled = !isBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .testTag("password_reset_send_otp_button")
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                    } else {
                        Icon(Icons.Default.Sms, contentDescription = null, tint = Color.White)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("إرسال رمز الاستعادة عبر SMS", fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
            }

            PasswordResetStep.PHONE_VERIFY_OTP -> {
                Surface(
                    color = EarnedBlue.copy(alpha = 0.1f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "تم إرسال رمز التحقق إلى:",
                            style = MaterialTheme.typography.labelSmall,
                            color = LocalAppColors.current.textSub
                        )
                        PhoneWithCarrierBadge(
                            rawPhone = state.pendingPhoneE164,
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
                    },
                    label = { Text("رمز التحقق (6 أرقام)") },
                    leadingIcon = { Icon(Icons.Default.Pin, contentDescription = null) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("password_reset_otp_input")
                )

                PhoneAuthErrorBanner(message = displayError)

                Button(
                    onClick = {
                        val clean = PhoneCountryAndCarrierHelper.normalizeAsciiDigits(otpCode)
                        if (clean.length < 4) {
                            localError = AppErrorFormatter.withCode("يرجى إدخال رمز التحقق المرسل عبر SMS", "AUTH-RESET-OTP-LEN")
                            return@Button
                        }
                        localError = null
                        onVerifyPhoneOtp(clean)
                    },
                    enabled = !isBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .testTag("password_reset_verify_otp_button")
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                    } else {
                        Text("تأكيد الرمز", fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }

                OutlinedButton(
                    onClick = onSendPhoneOtp,
                    enabled = state.resendCooldownSeconds <= 0 && !isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    val label = if (state.resendCooldownSeconds > 0) {
                        "إعادة إرسال الرمز (${state.resendCooldownSeconds}ث)"
                    } else {
                        "إعادة إرسال رمز الاستعادة"
                    }
                    Text(label, fontWeight = FontWeight.SemiBold)
                }
            }

            PasswordResetStep.PHONE_NEW_PASSWORD -> {
                OutlinedTextField(
                    value = newPassword,
                    onValueChange = { newPassword = it; localError = null },
                    label = { Text("كلمة المرور الجديدة (6 أحرف فأكثر)") },
                    leadingIcon = { Icon(Icons.Default.Lock, contentDescription = null) },
                    trailingIcon = {
                        IconButton(onClick = { newPassVisible = !newPassVisible }) {
                            Icon(
                                imageVector = if (newPassVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = "إظهار/إخفاء كلمة المرور"
                            )
                        }
                    },
                    visualTransformation = if (newPassVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("password_reset_new_pass_input")
                )
                OutlinedTextField(
                    value = confirmPassword,
                    onValueChange = { confirmPassword = it; localError = null },
                    label = { Text("تأكيد كلمة المرور الجديدة") },
                    leadingIcon = { Icon(Icons.Default.LockReset, contentDescription = null) },
                    trailingIcon = {
                        IconButton(onClick = { confirmPassVisible = !confirmPassVisible }) {
                            Icon(
                                imageVector = if (confirmPassVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = "إظهار/إخفاء تأكيد كلمة المرور"
                            )
                        }
                    },
                    visualTransformation = if (confirmPassVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("password_reset_confirm_pass_input")
                )
                PhoneAuthErrorBanner(message = displayError)
                Button(
                    onClick = {
                        if (newPassword.length < 6) {
                            localError = AppErrorFormatter.withCode("كلمة المرور يجب أن تكون 6 أحرف على الأقل", "AUTH-VAL-PASSWORD")
                            return@Button
                        }
                        if (newPassword != confirmPassword) {
                            localError = AppErrorFormatter.withCode("كلمة المرور وتأكيدها غير متطابقتين", "AUTH-VAL-PASSWORD-MATCH")
                            return@Button
                        }
                        localError = null
                        onCompletePhoneReset(newPassword, confirmPassword)
                    },
                    enabled = !isBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .testTag("password_reset_complete_button")
                ) {
                    if (isBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = Color.White)
                    } else {
                        Text("حفظ كلمة المرور الجديدة والدخول", fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }
            }
        }
    }
}

@Composable
fun PhoneLinkingSection(
    currentPhone: String,
    isPhoneVerified: Boolean = false,
    phoneLinkState: PhoneLinkUiState,
    isBusy: Boolean,
    errorMessage: String?,
    onStartPhoneLink: (initialPhone: String) -> Unit,
    onUpdatePhoneDigits: (String) -> Unit,
    onSendPhoneLinkOtp: () -> Unit,
    onConfirmPhoneLinkOtp: (String) -> Unit,
    onCancelPhoneLink: () -> Unit
) {
    var otpCode by remember(phoneLinkState.step) { mutableStateOf("") }
    var localError by remember { mutableStateOf<String?>(null) }
    val detectedCarrier = remember(phoneLinkState.localDigits) {
        PhoneCountryAndCarrierHelper.detectYemenCarrier(phoneLinkState.localDigits)
    }
    val displayError = localError ?: errorMessage

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = LocalAppColors.current.bg,
        border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.40f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("account_phone_link_card")
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.PhonelinkLock, contentDescription = null, tint = EmeraldGreen, modifier = Modifier.size(20.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "ربط وتوثيق رقم الهاتف بحسابك السحابي",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = LocalAppColors.current.text
                    )
                    Text(
                        text = "يتيح لك الدخول برقم الهاتف أو بالبريد/Google على نفس الحساب والبيانات.",
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalAppColors.current.textMuted
                    )
                }
            }

            if (currentPhone.isNotBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    PhoneWithCarrierBadge(
                        rawPhone = currentPhone,
                        textStyle = MaterialTheme.typography.bodyMedium,
                        textColor = if (isPhoneVerified) EmeraldGreen else LocalAppColors.current.text
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = if (isPhoneVerified) EmeraldGreen.copy(alpha = 0.14f) else CrimsonRed.copy(alpha = 0.12f),
                        modifier = Modifier.testTag("account_phone_verified_badge")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = if (isPhoneVerified) Icons.Default.Verified else Icons.Default.WarningAmber,
                                contentDescription = if (isPhoneVerified) "رقم هاتف موثق" else "غير موثق",
                                tint = if (isPhoneVerified) EmeraldGreen else CrimsonRed,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = if (isPhoneVerified) "موثق" else "غير موثق",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isPhoneVerified) EmeraldGreen else CrimsonRed
                            )
                        }
                    }
                }
            }

            when (phoneLinkState.step) {
                PhoneLinkStep.IDLE -> {
                    OutlinedButton(
                        onClick = {
                            localError = null
                            onStartPhoneLink(if (isPhoneVerified) "" else currentPhone)
                        },
                        enabled = !isBusy,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("account_sync_start_phone_link_button")
                    ) {
                        Icon(Icons.Default.Sms, contentDescription = null, modifier = Modifier.size(18.dp), tint = EmeraldGreen)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (currentPhone.isBlank() || !isPhoneVerified) {
                                "توثيق رقم هاتف يمني (SMS)"
                            } else {
                                "تغيير رقم الهاتف عبر SMS"
                            },
                            fontWeight = FontWeight.Bold,
                            color = EmeraldGreen,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                PhoneLinkStep.ENTER_PHONE -> {
                    YemenPhoneNineDigitField(
                        localDigits = phoneLinkState.localDigits,
                        dialCode = PhoneCountryAndCarrierHelper.YEMEN_DIAL_CODE,
                        enabled = !isBusy,
                        carrier = detectedCarrier,
                        onDigitsChanged = { raw ->
                            localError = null
                            onUpdatePhoneDigits(raw)
                        }
                    )
                    AnimatedVisibility(visible = detectedCarrier != null) {
                        detectedCarrier?.let { DetectedCarrierBanner(carrier = it) }
                    }
                    PhoneAuthErrorBanner(message = displayError)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                localError = null
                                onCancelPhoneLink()
                            },
                            enabled = !isBusy,
                            modifier = Modifier
                                .weight(0.9f)
                                .heightIn(min = 48.dp)
                                .testTag("phone_link_cancel_button")
                        ) {
                            Text("إلغاء")
                        }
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
                                onSendPhoneLinkOtp()
                            },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                            modifier = Modifier
                                .weight(1.6f)
                                .heightIn(min = 48.dp)
                                .testTag("phone_link_send_otp_button")
                        ) {
                            if (isBusy) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                            } else {
                                Text("إرسال رمز التحقق SMS", fontWeight = FontWeight.Bold, color = Color.White)
                            }
                        }
                    }
                }

                PhoneLinkStep.VERIFY_OTP -> {
                    Surface(
                        color = EarnedBlue.copy(alpha = 0.1f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "أدخل رمز SMS المرسل لربط الرقم بحسابك:",
                                style = MaterialTheme.typography.labelSmall,
                                color = LocalAppColors.current.textSub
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
                        },
                        label = { Text("رمز التحقق (6 أرقام)") },
                        leadingIcon = { Icon(Icons.Default.Pin, contentDescription = null) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("phone_link_otp_input")
                    )

                    PhoneAuthErrorBanner(message = displayError)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                localError = null
                                onCancelPhoneLink()
                            },
                            enabled = !isBusy,
                            modifier = Modifier
                                .weight(0.8f)
                                .heightIn(min = 48.dp)
                                .testTag("phone_link_cancel_button")
                        ) {
                            Text("إلغاء")
                        }
                        Button(
                            onClick = {
                                val clean = PhoneCountryAndCarrierHelper.normalizeAsciiDigits(otpCode)
                                if (clean.length < 4) {
                                    localError = AppErrorFormatter.withCode("يرجى إدخال رمز التحقق", "AUTH-LINK-OTP-LEN")
                                    return@Button
                                }
                                localError = null
                                onConfirmPhoneLinkOtp(clean)
                            },
                            enabled = !isBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                            modifier = Modifier
                                .weight(1.7f)
                                .heightIn(min = 48.dp)
                                .testTag("phone_link_confirm_otp_button")
                        ) {
                            if (isBusy) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                            } else {
                                Text("تأكيد وربط الرقم الآن", fontWeight = FontWeight.Bold, color = Color.White)
                            }
                        }
                    }

                    OutlinedButton(
                        onClick = onSendPhoneLinkOtp,
                        enabled = phoneLinkState.resendCooldownSeconds <= 0 && !isBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                    ) {
                        val label = if (phoneLinkState.resendCooldownSeconds > 0) {
                            "إعادة إرسال الرمز (${phoneLinkState.resendCooldownSeconds}ث)"
                        } else {
                            "إعادة إرسال رمز التحقق"
                        }
                        Text(label, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
internal fun PhoneAuthErrorBanner(message: String?) {
    if (message.isNullOrBlank()) return
    Surface(
        color = CrimsonRed.copy(alpha = 0.14f),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("auth_phone_error_banner")
    ) {
        Text(
            text = message,
            color = CrimsonRed,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(10.dp)
        )
    }
}
