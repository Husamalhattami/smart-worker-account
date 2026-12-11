package com.example.util

import android.content.Context
import android.util.Log
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.example.BuildConfig
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException
import java.security.MessageDigest
import java.util.UUID

sealed class GoogleIdTokenResult {
    data class Success(
        val idToken: String,
        val rawNonce: String,
        val email: String = "",
        val displayName: String = ""
    ) : GoogleIdTokenResult()

    data class Error(
        val message: String,
        val isCancelled: Boolean = false
    ) : GoogleIdTokenResult()
}

object GoogleSignInHelper {
    private const val TAG = "GoogleSignInHelper"

    private fun generateNoncePair(): Pair<String, String> {
        val rawNonce = UUID.randomUUID().toString()
        val digest = MessageDigest.getInstance("SHA-256").digest(rawNonce.toByteArray(Charsets.UTF_8))
        val hashedNonce = digest.joinToString("") { "%02x".format(it) }
        return rawNonce to hashedNonce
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
            return GoogleIdTokenResult.Error(
                "لم يتم ضبط معرف عميل Google (GOOGLE_WEB_CLIENT_ID) في إعدادات المشروع (Secrets) بعد؛ أضف معرف الويب من Google Cloud للمتابعة داخل التطبيق."
            )
        }

        val credentialManager = CredentialManager.create(context)

        // 1) Try authorized Google accounts silently/quickly first
        val firstPass = attemptGetCredential(
            context = context,
            credentialManager = credentialManager,
            webClientId = webClientId,
            filterByAuthorized = true,
            useBottomSheetSignIn = false
        )
        if (firstPass is GoogleIdTokenResult.Success) return firstPass
        if (firstPass is GoogleIdTokenResult.Error && firstPass.isCancelled) return firstPass

        // 2) Try all saved Google accounts on the device
        val secondPass = attemptGetCredential(
            context = context,
            credentialManager = credentialManager,
            webClientId = webClientId,
            filterByAuthorized = false,
            useBottomSheetSignIn = false
        )
        if (secondPass is GoogleIdTokenResult.Success) return secondPass
        if (secondPass is GoogleIdTokenResult.Error && secondPass.isCancelled) return secondPass

        // 3) Fallback to explicit Sign in with Google bottom-sheet picker
        return attemptGetCredential(
            context = context,
            credentialManager = credentialManager,
            webClientId = webClientId,
            filterByAuthorized = false,
            useBottomSheetSignIn = true
        )
    }

    private suspend fun attemptGetCredential(
        context: Context,
        credentialManager: CredentialManager,
        webClientId: String,
        filterByAuthorized: Boolean,
        useBottomSheetSignIn: Boolean
    ): GoogleIdTokenResult {
        val (rawNonce, hashedNonce) = generateNoncePair()
        val option = if (useBottomSheetSignIn) {
            GetSignInWithGoogleOption.Builder(webClientId)
                .setNonce(hashedNonce)
                .build()
        } else {
            GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(filterByAuthorized)
                .setServerClientId(webClientId)
                .setAutoSelectEnabled(filterByAuthorized)
                .setNonce(hashedNonce)
                .build()
        }
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(option)
            .build()

        return try {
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
                    GoogleIdTokenResult.Error("تعذر الحصول على رمز التحقق من Google.")
                } else {
                    GoogleIdTokenResult.Success(
                        idToken = token,
                        rawNonce = rawNonce,
                        email = googleCred.id.trim(),
                        displayName = googleCred.displayName.orEmpty().trim()
                    )
                }
            } else {
                GoogleIdTokenResult.Error("تم استلام نوع اعتماد غير مدعوم من Google.")
            }
        } catch (_: GetCredentialCancellationException) {
            GoogleIdTokenResult.Error("تم إلغاء تسجيل الدخول عبر Google.", isCancelled = true)
        } catch (e: NoCredentialException) {
            Log.w(TAG, "No Google credential found on pass(useBottomSheet=$useBottomSheetSignIn): ${e.message}")
            GoogleIdTokenResult.Error("لا يوجد حساب Google مسجل في الجهاز أو تعذر العثور على حساب صالح.")
        } catch (e: GoogleIdTokenParsingException) {
            Log.e(TAG, "Failed to parse Google ID token", e)
            GoogleIdTokenResult.Error("تعذر قراءة بيانات حساب Google.")
        } catch (e: GetCredentialException) {
            Log.e(TAG, "CredentialManager error (useBottomSheet=$useBottomSheetSignIn)", e)
            GoogleIdTokenResult.Error("تعذر إتمام تسجيل الدخول عبر Google داخل التطبيق: ${e.errorMessage ?: "تأكد من خدمات Google Play"}")
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected Google Sign-In failure", e)
            GoogleIdTokenResult.Error("حدث خطأ غير متوقع أثناء تسجيل الدخول عبر Google.")
        }
    }
}
