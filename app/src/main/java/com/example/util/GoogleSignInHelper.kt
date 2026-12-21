package com.example.util

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.GetCredentialProviderConfigurationException
import androidx.credentials.exceptions.GetCredentialUnsupportedException
import androidx.credentials.exceptions.NoCredentialException
import com.example.BuildConfig
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

sealed class GoogleIdTokenResult {
    data class Success(
        val idToken: String,
        val rawNonce: String,
        val email: String = "",
        val displayName: String = ""
    ) : GoogleIdTokenResult()

    data class Error(
        val message: String,
        val isCancelled: Boolean = false,
        val suggestBrowserFallback: Boolean = false,
        val errorCode: String = "",
        val isTechnicalFailure: Boolean = false
    ) : GoogleIdTokenResult()
}

object GoogleSignInHelper {
    private const val TAG = "GoogleSignInHelper"

    private fun generateNoncePair(): Pair<String, String> {
        val rawNonce = UUID.randomUUID().toString()
        val digest = MessageDigest.getInstance("SHA-256").digest(rawNonce.toByteArray(Charsets.UTF_8))
        val hashedNonce = digest.joinToString("") { "%02x".format(Locale.US, it) }
        return rawNonce to hashedNonce
    }

    private tailrec fun findActivity(context: Context): Activity? = when (context) {
        is Activity -> context
        is ContextWrapper -> findActivity(context.baseContext)
        else -> null
    }

    internal fun resolveCredentialContext(context: Context): Context {
        return findActivity(context) ?: context
    }

    internal fun isLikelyTechnicalCancellation(type: String?, errorMessage: String?): Boolean {
        val combined = "${type.orEmpty()} ${errorMessage.orEmpty()}".lowercase(Locale.US)
        if (combined.isBlank()) return false
        return listOf(
            "developer",
            "console",
            "reauth",
            "sha",
            "28444",
            "12500",
            "12501",
            "10:",
            "16:",
            "[16]",
            "statuscode=16",
            "caller",
            "not configured",
            "unable to get sync account",
            "internal error",
            "network",
            "play services",
            "api not connected",
            "signature"
        ).any { combined.contains(it) } ||
            Regex("""(^|\D)16(\D|$)""").containsMatchIn(errorMessage.orEmpty())
    }

    fun isConfigured(): Boolean {
        val clientId = BuildConfig.GOOGLE_WEB_CLIENT_ID.trim()
        return clientId.isNotBlank() &&
            !clientId.contains("YOUR_GOOGLE", ignoreCase = true) &&
            clientId.endsWith(".googleusercontent.com", ignoreCase = true)
    }

    suspend fun signIn(context: Context): GoogleIdTokenResult {
        val webClientId = BuildConfig.GOOGLE_WEB_CLIENT_ID.trim()
        if (!isConfigured()) {
            Log.w(TAG, "GOOGLE_WEB_CLIENT_ID is missing or placeholder; offering browser OAuth fallback.")
            val code = "GSI-CFG-MISSING"
            return GoogleIdTokenResult.Error(
                message = AppErrorFormatter.withCode(
                    "لم يتم ضبط معرف عميل الويب (GOOGLE_WEB_CLIENT_ID) للدخول المباشر؛ يمكنك استخدام الدخول الآمن عبر صفحة Google أدناه.",
                    code
                ),
                suggestBrowserFallback = true,
                errorCode = code,
                isTechnicalFailure = true
            )
        }

        val credentialContext = resolveCredentialContext(context)
        val gmsAvailability = GoogleApiAvailability.getInstance()
        val gmsStatus = try {
            gmsAvailability.isGooglePlayServicesAvailable(credentialContext)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to query Google Play Services availability", e)
            ConnectionResult.SUCCESS
        }
        if (gmsStatus != ConnectionResult.SUCCESS && gmsStatus != ConnectionResult.SERVICE_UPDATING) {
            val statusName = gmsAvailability.getErrorString(gmsStatus)
            Log.w(TAG, "Play Services unavailable for CredentialManager: status=$gmsStatus ($statusName), pkg=${credentialContext.packageName}")
            val code = "GSI-GMS-$gmsStatus"
            return GoogleIdTokenResult.Error(
                message = AppErrorFormatter.withCode(
                    "خدمات Google Play غير جاهزة على الجهاز ($statusName)؛ يمكنك استخدام الدخول الآمن عبر صفحة Google أدناه.",
                    code
                ),
                suggestBrowserFallback = true,
                errorCode = code,
                isTechnicalFailure = true
            )
        }

        val credentialManager = CredentialManager.create(credentialContext)
        Log.d(TAG, "Initiating CredentialManager Google Sign-In for pkg=${credentialContext.packageName}")

        // 1) Official button-tap flow: GetSignInWithGoogleOption avoids One-Tap suppression & multi-account TransactionTooLargeException.
        val buttonPass = attemptGetCredential(
            context = credentialContext,
            credentialManager = credentialManager,
            webClientId = webClientId,
            useBottomSheetSignIn = true
        )
        if (buttonPass is GoogleIdTokenResult.Success) return buttonPass
        if (buttonPass is GoogleIdTokenResult.Error) {
            if (buttonPass.isCancelled && !buttonPass.isTechnicalFailure) {
                return buttonPass
            }
            // Do not trigger a second CredentialManager popup on technical Play Services / SHA-1 errors (e.g. [16]).
            if (buttonPass.isTechnicalFailure && !buttonPass.errorCode.startsWith("GSI-NO-CRED")) {
                return buttonPass
            }
        }

        // 2) Fallback to general Google ID sheet when button pass failed technically or lacked credentials
        val allAccountsPass = attemptGetCredential(
            context = credentialContext,
            credentialManager = credentialManager,
            webClientId = webClientId,
            useBottomSheetSignIn = false
        )
        if (allAccountsPass is GoogleIdTokenResult.Success) return allAccountsPass
        if (allAccountsPass is GoogleIdTokenResult.Error && allAccountsPass.isCancelled && !allAccountsPass.isTechnicalFailure) {
            return allAccountsPass
        }

        return if (allAccountsPass is GoogleIdTokenResult.Error &&
            buttonPass is GoogleIdTokenResult.Error &&
            buttonPass.isTechnicalFailure &&
            !buttonPass.errorCode.startsWith("GSI-NO-CRED") &&
            (allAccountsPass.isCancelled || allAccountsPass.errorCode.startsWith("GSI-NO-CRED"))
        ) {
            buttonPass
        } else if (allAccountsPass is GoogleIdTokenResult.Error &&
            allAccountsPass.isCancelled &&
            buttonPass is GoogleIdTokenResult.Error &&
            !buttonPass.isCancelled
        ) {
            buttonPass
        } else {
            allAccountsPass
        }
    }

    private suspend fun attemptGetCredential(
        context: Context,
        credentialManager: CredentialManager,
        webClientId: String,
        useBottomSheetSignIn: Boolean
    ): GoogleIdTokenResult {
        val (rawNonce, hashedNonce) = generateNoncePair()
        val option = if (useBottomSheetSignIn) {
            GetSignInWithGoogleOption.Builder(webClientId)
                .setNonce(hashedNonce)
                .build()
        } else {
            GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(false)
                .setServerClientId(webClientId)
                .setAutoSelectEnabled(false)
                .setNonce(hashedNonce)
                .build()
        }
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(option)
            .build()

        return try {
            Log.d(TAG, "Starting CredentialManager.getCredential (buttonFlow=$useBottomSheetSignIn)")
            val result = credentialManager.getCredential(
                request = request,
                context = context
            )
            val credential = result.credential
            if (credential is CustomCredential &&
                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
            ) {
                val googleCred = GoogleIdTokenCredential.createFrom(credential.data)
                val token = googleCred.idToken.trim()
                if (token.isBlank()) {
                    Log.e(TAG, "GoogleIdTokenCredential had blank idToken")
                    val code = "GSI-TOKEN-EMPTY"
                    GoogleIdTokenResult.Error(
                        message = AppErrorFormatter.withCode(
                            "تعذر الحصول على رمز التحقق من Google. يمكنك استخدام الدخول الآمن عبر صفحة Google أدناه.",
                            code
                        ),
                        suggestBrowserFallback = true,
                        errorCode = code
                    )
                } else {
                    Log.d(TAG, "Obtained Google ID token successfully (buttonFlow=$useBottomSheetSignIn)")
                    GoogleIdTokenResult.Success(
                        idToken = token,
                        rawNonce = rawNonce,
                        email = googleCred.id.trim(),
                        displayName = googleCred.displayName.orEmpty().trim()
                    )
                }
            } else {
                Log.w(TAG, "Unexpected credential type received: ${credential.type}")
                val code = "GSI-CRED-TYPE"
                GoogleIdTokenResult.Error(
                    message = AppErrorFormatter.withCode(
                        "تم استلام نوع اعتماد غير مدعوم من Google. جرّب الدخول الآمن عبر صفحة Google أدناه.",
                        code
                    ),
                    suggestBrowserFallback = true,
                    errorCode = code
                )
            }
        } catch (e: GetCredentialCancellationException) {
            val detail = e.errorMessage?.toString().orEmpty()
            Log.w(TAG, "CredentialManager cancelled (buttonFlow=$useBottomSheetSignIn, type=${e.type}): $detail")
            val technical = isLikelyTechnicalCancellation(e.type, detail)
            val code = AppErrorFormatter.playServicesCode(
                prefix = if (technical) "GSI-CANCEL-TECH" else "GSI-CANCEL",
                type = e.type,
                detail = detail
            )
            val msg = if (technical) {
                "تعذر إكمال التحقق من Google Play للأمان (غالباً بسبب عدم مطابقة بصمة SHA-1 لنسخة Debug أو Release أو إعدادات عميل Android لحزمة ${context.packageName} في Google Cloud). يمكنك استخدام الدخول الآمن عبر صفحة Google أدناه."
            } else {
                "لم تكتمل مصادقة Google داخل النافذة المنبثقة. إذا فشل الاختيار بعد تحديد الحساب، استخدم الدخول الآمن عبر صفحة Google أدناه."
            }
            GoogleIdTokenResult.Error(
                message = AppErrorFormatter.withCode(msg, code),
                isCancelled = true,
                suggestBrowserFallback = true,
                errorCode = code,
                isTechnicalFailure = technical
            )
        } catch (e: NoCredentialException) {
            val detail = e.errorMessage?.toString().orEmpty()
            Log.w(TAG, "No Google credential found (buttonFlow=$useBottomSheetSignIn): $detail")
            val code = AppErrorFormatter.playServicesCode("GSI-NO-CRED", e.type, detail)
            GoogleIdTokenResult.Error(
                message = AppErrorFormatter.withCode(
                    "لم يُعثر على حساب Google جاهز في خدمات Google Play. يمكنك استخدام الدخول الآمن عبر صفحة Google أدناه.",
                    code
                ),
                suggestBrowserFallback = true,
                errorCode = code,
                isTechnicalFailure = true
            )
        } catch (e: GetCredentialUnsupportedException) {
            Log.w(TAG, "CredentialManager unsupported on device: ${e.errorMessage}")
            val code = "GSI-UNSUPPORTED"
            GoogleIdTokenResult.Error(
                message = AppErrorFormatter.withCode(
                    "خدمات Credential Manager غير مدعومة على هذا الجهاز؛ استخدم الدخول الآمن عبر صفحة Google أدناه.",
                    code
                ),
                suggestBrowserFallback = true,
                errorCode = code,
                isTechnicalFailure = true
            )
        } catch (e: GetCredentialProviderConfigurationException) {
            Log.e(TAG, "CredentialManager provider configuration missing: ${e.errorMessage}", e)
            val code = "GSI-PROVIDER-CFG"
            GoogleIdTokenResult.Error(
                message = AppErrorFormatter.withCode(
                    "مزود تسجيل الدخول غير مهيأ على الجهاز؛ استخدم الدخول الآمن عبر صفحة Google أدناه.",
                    code
                ),
                suggestBrowserFallback = true,
                errorCode = code,
                isTechnicalFailure = true
            )
        } catch (e: GoogleIdTokenParsingException) {
            Log.e(TAG, "Failed to parse Google ID token", e)
            val code = "GSI-TOKEN-PARSE"
            GoogleIdTokenResult.Error(
                message = AppErrorFormatter.withCode(
                    "تعذر قراءة رمز التحقق من Google؛ جرّب الدخول الآمن عبر صفحة Google أدناه.",
                    code
                ),
                suggestBrowserFallback = true,
                errorCode = code,
                isTechnicalFailure = true
            )
        } catch (e: GetCredentialException) {
            val detail = e.errorMessage?.toString()?.takeIf { it.isNotBlank() } ?: "تأكد من خدمات Google Play"
            Log.e(TAG, "CredentialManager error (buttonFlow=$useBottomSheetSignIn, type=${e.type}): $detail", e)
            val code = AppErrorFormatter.playServicesCode("GSI-CRED-ERR", e.type, detail)
            GoogleIdTokenResult.Error(
                message = AppErrorFormatter.withCode(
                    "تعذر إتمام تسجيل الدخول عبر Google داخل التطبيق ($detail). يمكنك استخدام الدخول الآمن عبر صفحة Google أدناه.",
                    code
                ),
                suggestBrowserFallback = true,
                errorCode = code,
                isTechnicalFailure = true
            )
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e(TAG, "Unexpected Google Sign-In failure", e)
            val code = AppErrorFormatter.exceptionCode("GSI-ERR", e)
            GoogleIdTokenResult.Error(
                message = AppErrorFormatter.withCode(
                    "حدث خطأ غير متوقع أثناء تسجيل الدخول عبر Google. يمكنك استخدام الدخول الآمن عبر صفحة Google أدناه.",
                    code
                ),
                suggestBrowserFallback = true,
                errorCode = code,
                isTechnicalFailure = true
            )
        }
    }

    suspend fun clearCredentialState(context: Context) {
        if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) return
        withTimeoutOrNull(1500L) {
            withContext(Dispatchers.IO) {
                try {
                    CredentialManager.create(context.applicationContext)
                        .clearCredentialState(ClearCredentialStateRequest())
                } catch (e: Exception) {
                    Log.w(TAG, "clearCredentialState skipped/failed: ${e.message}")
                }
            }
        }
    }
}
