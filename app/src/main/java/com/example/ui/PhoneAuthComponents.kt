package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.EarnedBlue
import com.example.ui.theme.EmeraldGreen
import com.example.util.AppErrorFormatter
import com.example.util.PhoneCountryAndCarrierHelper
import com.example.util.PhoneCountryOption
import com.example.util.YemenTelecomCarrier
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
    onPhoneSignIn: (phoneE164: String, password: String) -> Unit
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
                                Image(
                                    painter = painterResource(id = carrier.logoResId),
                                    contentDescription = carrier.nameAr,
                                    modifier = Modifier
                                        .size(28.dp)
                                        .clip(RoundedCornerShape(6.dp))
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
private fun YemenPhoneNineDigitField(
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
                    Image(
                        painter = painterResource(id = carrier.logoResId),
                        contentDescription = carrier.nameAr,
                        modifier = Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(6.dp))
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
private fun DetectedCarrierBanner(carrier: YemenTelecomCarrier) {
    Surface(
        color = carrier.brandColor.copy(alpha = 0.10f),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, carrier.brandColor.copy(alpha = 0.40f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("auth_phone_carrier_badge")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(Color.White),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(id = carrier.logoResId),
                    contentDescription = carrier.nameAr,
                    modifier = Modifier.size(32.dp)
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
                    text = "${carrier.nameEn} • ${carrier.prefixes.joinToString("/")}",
                    style = MaterialTheme.typography.labelSmall,
                    color = LocalAppColors.current.textSub
                )
            }
            Surface(
                color = carrier.brandColor,
                shape = RoundedCornerShape(8.dp)
            ) {
                Text(
                    text = "الشبكة",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
        }
    }
}

@Composable
private fun PhoneAuthErrorBanner(message: String?) {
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
