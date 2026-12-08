package com.example.sync

import android.content.Context
import com.example.BuildConfig
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class SupabaseSession(
    val accessToken: String,
    val refreshToken: String,
    val userId: String,
    val expiresAtMs: Long,
    val isAnonymous: Boolean = true
)

data class ServerPlanDto(
    val id: String,
    val code: String,
    val name: String,
    val description: String,
    val billingPeriod: String,
    val price: Double,
    val currency: String,
    val durationDays: Int,
    val discountPercent: Double
)

data class ServerPaymentDto(
    val id: String,
    val clientUuid: String = "",
    val planName: String = "",
    val billingPeriod: String = "MONTHLY",
    val amount: Double,
    val currency: String,
    val status: String,
    val provider: String,
    val transferReference: String = "",
    val userNote: String = "",
    val paidAt: Long?,
    val createdAt: Long,
    val failureReason: String
)

data class ServerAccountStatus(
    val found: Boolean = true,
    val profileId: String = "",
    val localUserId: String = "",
    val displayName: String = "",
    val phone: String = "",
    val email: String = "",
    val accountStatus: String = AccountStatus.TRIAL,
    val canWrite: Boolean = true,
    val trialStartedAt: Long = 0L,
    val trialEndsAt: Long = 0L,
    val accessUntil: Long = 0L,
    val graceDays: Int = 3,
    val graceUntil: Long? = null,
    val trialOperationsLimit: Int = 150,
    val trialOperationsUsed: Int = 0,
    val adminNote: String = "",
    val supportContact: String = "",
    val adminWhatsappNumber: String = "967778383570",
    val transferInstructions: String = "",
    val activePlanName: String = "",
    val plans: List<ServerPlanDto> = emptyList(),
    val recentPayments: List<ServerPaymentDto> = emptyList(),
    val serverNow: Long = System.currentTimeMillis(),
    val ackedEventIds: Set<String> = emptySet()
)

data class CheckoutInitResult(
    val paymentId: String,
    val planId: String,
    val planName: String,
    val amount: Double,
    val currency: String,
    val status: String,
    val provider: String
)

data class ManualPaymentRpcResult(
    val paymentId: String,
    val clientUuid: String,
    val status: String,
    val amount: Double,
    val currency: String
)

data class RecoveredCloudData(
    val found: Boolean,
    val workers: List<JSONObject> = emptyList(),
    val transactions: List<JSONObject> = emptyList(),
    val salaryHistories: List<JSONObject> = emptyList(),
    val leaves: List<JSONObject> = emptyList(),
    val pieceTypes: List<JSONObject> = emptyList()
)

sealed class TransportCallResult<out T> {
    data class Success<T>(val data: T) : TransportCallResult<T>()
    data class HttpError(val code: Int, val message: String, val isRetryable: Boolean) : TransportCallResult<Nothing>()
    data class NetworkError(val message: String) : TransportCallResult<Nothing>()
    data object NotConfigured : TransportCallResult<Nothing>()
}

interface SupabaseTransport {
    fun isConfigured(): Boolean
    fun getSavedSession(context: Context): SupabaseSession?
    fun clearSession(context: Context)

    suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession>
    suspend fun signUpWithCredentials(
        context: Context,
        emailOrPhone: String,
        password: String,
        displayName: String,
        phone: String
    ): TransportCallResult<SupabaseSession>

    suspend fun signInWithCredentials(
        context: Context,
        emailOrPhone: String,
        password: String
    ): TransportCallResult<SupabaseSession>

    suspend fun bootstrapOfflineAccount(
        context: Context,
        session: SupabaseSession,
        account: LocalAccountEntity,
        device: DeviceMetadata,
        firstInstall: LocalInstallEventEntity?
    ): TransportCallResult<ServerAccountStatus>

    suspend fun processSyncBatch(
        context: Context,
        session: SupabaseSession,
        account: LocalAccountEntity,
        device: DeviceMetadata,
        events: List<SyncQueueItemEntity>
    ): TransportCallResult<ServerAccountStatus>

    suspend fun fetchAccountStatus(
        context: Context,
        session: SupabaseSession,
        account: LocalAccountEntity
    ): TransportCallResult<ServerAccountStatus>

    suspend fun pullUserCloudData(
        context: Context,
        session: SupabaseSession
    ): TransportCallResult<RecoveredCloudData>

    suspend fun createCheckoutPayment(
        context: Context,
        session: SupabaseSession,
        planId: String,
        provider: String
    ): TransportCallResult<CheckoutInitResult>

    suspend fun submitManualPaymentRequest(
        context: Context,
        session: SupabaseSession,
        clientUuid: String,
        planId: String?,
        planCode: String,
        billingPeriod: String,
        transferReference: String,
        userNote: String
    ): TransportCallResult<ManualPaymentRpcResult>
}

object SupabaseClient : SupabaseTransport {
    private const val AUTH_PREFS = "supabase_auth_prefs"
    private const val KEY_ACCESS_TOKEN = "access_token"
    private const val KEY_REFRESH_TOKEN = "refresh_token"
    private const val KEY_USER_ID = "user_id"
    private const val KEY_EXPIRES_AT = "expires_at"
    private const val KEY_IS_ANON = "is_anonymous"
    private const val PLACEHOLDER_KEY = "YOUR_SUPABASE_PUBLISHABLE_KEY"

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    private fun baseUrl(): String = BuildConfig.SUPABASE_URL.trim().trimEnd('/')
    private fun publishableKey(): String = BuildConfig.SUPABASE_PUBLISHABLE_KEY.trim()

    override fun isConfigured(): Boolean {
        val url = baseUrl()
        val key = publishableKey()
        return url.startsWith("https://") &&
            key.isNotBlank() &&
            key != PLACEHOLDER_KEY &&
            !key.contains("YOUR_SUPABASE")
    }

    override fun getSavedSession(context: Context): SupabaseSession? {
        val prefs = context.applicationContext.getSharedPreferences(AUTH_PREFS, Context.MODE_PRIVATE)
        val token = prefs.getString(KEY_ACCESS_TOKEN, null)?.trim()
        val refresh = prefs.getString(KEY_REFRESH_TOKEN, null)?.trim()
        val userId = prefs.getString(KEY_USER_ID, null)?.trim()
        val exp = prefs.getLong(KEY_EXPIRES_AT, 0L)
        val isAnon = prefs.getBoolean(KEY_IS_ANON, true)
        if (token.isNullOrBlank() || refresh.isNullOrBlank() || userId.isNullOrBlank()) return null
        return SupabaseSession(token, refresh, userId, exp, isAnon)
    }

    private fun saveSession(context: Context, session: SupabaseSession) {
        context.applicationContext.getSharedPreferences(AUTH_PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_ACCESS_TOKEN, session.accessToken)
            .putString(KEY_REFRESH_TOKEN, session.refreshToken)
            .putString(KEY_USER_ID, session.userId)
            .putLong(KEY_EXPIRES_AT, session.expiresAtMs)
            .putBoolean(KEY_IS_ANON, session.isAnonymous)
            .apply()
    }

    override fun clearSession(context: Context) {
        context.applicationContext.getSharedPreferences(AUTH_PREFS, Context.MODE_PRIVATE).edit().clear().apply()
    }

    fun normalizeAuthEmail(emailOrPhone: String): Pair<String, String> {
        val trimmed = emailOrPhone.trim()
        return if (trimmed.contains("@")) {
            trimmed.lowercase() to ""
        } else {
            val digits = trimmed.replace(Regex("[^0-9+]"), "").ifBlank { trimmed.replace(" ", "") }
            val safeDigits = digits.replace("+", "plus")
            "user_${safeDigits}@smartworker.local" to trimmed
        }
    }

    override suspend fun ensureSession(context: Context): TransportCallResult<SupabaseSession> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val existing = getSavedSession(context)
        val now = System.currentTimeMillis()
        if (existing != null && existing.expiresAtMs > now + 60_000L) {
            return TransportCallResult.Success(existing)
        }
        if (existing != null) {
            val refreshed = refreshSession(context, existing.refreshToken)
            if (refreshed is TransportCallResult.Success) return refreshed
        }
        return signInAnonymously(context)
    }

    private fun parseAuthSession(bodyStr: String, defaultAnon: Boolean): SupabaseSession? {
        val obj = JSONObject(bodyStr)
        val access = obj.optString("access_token", "")
        val refresh = obj.optString("refresh_token", "")
        val expiresIn = obj.optLong("expires_in", 3600L)
        val userObj = obj.optJSONObject("user")
        val userId = userObj?.optString("id", "") ?: ""
        val isAnon = userObj?.optBoolean("is_anonymous", defaultAnon) ?: defaultAnon
        if (access.isBlank() || refresh.isBlank() || userId.isBlank()) return null
        return SupabaseSession(
            accessToken = access,
            refreshToken = refresh,
            userId = userId,
            expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L,
            isAnonymous = isAnon
        )
    }

    private fun signInAnonymously(context: Context): TransportCallResult<SupabaseSession> {
        return try {
            val body = JSONObject().put("data", JSONObject()).toString().toRequestBody(jsonMediaType)
            val req = Request.Builder()
                .url("${baseUrl()}/auth/v1/signup")
                .addHeader("apikey", publishableKey())
                .addHeader("Content-Type", "application/json")
                .post(body)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return TransportCallResult.HttpError(resp.code, text, resp.code >= 500 || resp.code == 429)
                }
                val session = parseAuthSession(text, defaultAnon = true)
                    ?: return TransportCallResult.HttpError(500, "Missing session payload", true)
                saveSession(context, session)
                TransportCallResult.Success(session)
            }
        } catch (e: Exception) {
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    private fun refreshSession(context: Context, refreshToken: String): TransportCallResult<SupabaseSession> {
        return try {
            val body = JSONObject().put("refresh_token", refreshToken).toString().toRequestBody(jsonMediaType)
            val req = Request.Builder()
                .url("${baseUrl()}/auth/v1/token?grant_type=refresh_token")
                .addHeader("apikey", publishableKey())
                .addHeader("Content-Type", "application/json")
                .post(body)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return TransportCallResult.HttpError(resp.code, text, resp.code >= 500 || resp.code == 429)
                }
                val session = parseAuthSession(text, defaultAnon = false)
                    ?: return TransportCallResult.HttpError(500, "Invalid refresh payload", true)
                saveSession(context, session)
                TransportCallResult.Success(session)
            }
        } catch (e: Exception) {
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    override suspend fun signUpWithCredentials(
        context: Context,
        emailOrPhone: String,
        password: String,
        displayName: String,
        phone: String
    ): TransportCallResult<SupabaseSession> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val (resolvedEmail, extractedPhone) = normalizeAuthEmail(emailOrPhone)
        val finalPhone = phone.ifBlank { extractedPhone }
        val meta = JSONObject()
            .put("display_name", displayName.trim())
            .put("phone", finalPhone.trim())

        return try {
            val existing = getSavedSession(context)
            // If currently on an anonymous trial session, upgrade it cleanly via PUT /auth/v1/user so all local->cloud links persist
            if (existing != null && existing.isAnonymous) {
                val upgradePayload = JSONObject()
                    .put("email", resolvedEmail)
                    .put("password", password)
                    .put("data", meta)
                    .toString()
                    .toRequestBody(jsonMediaType)
                val upgradeReq = Request.Builder()
                    .url("${baseUrl()}/auth/v1/user")
                    .addHeader("apikey", publishableKey())
                    .addHeader("Authorization", "Bearer ${existing.accessToken}")
                    .addHeader("Content-Type", "application/json")
                    .put(upgradePayload)
                    .build()
                httpClient.newCall(upgradeReq).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val signed = signInWithCredentials(context, resolvedEmail, password)
                        if (signed is TransportCallResult.Success) return signed
                        val updated = existing.copy(isAnonymous = false)
                        saveSession(context, updated)
                        return TransportCallResult.Success(updated)
                    }
                }
            }

            val payload = JSONObject()
                .put("email", resolvedEmail)
                .put("password", password)
                .put("data", meta)
                .toString()
                .toRequestBody(jsonMediaType)
            val req = Request.Builder()
                .url("${baseUrl()}/auth/v1/signup")
                .addHeader("apikey", publishableKey())
                .addHeader("Content-Type", "application/json")
                .post(payload)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return TransportCallResult.HttpError(resp.code, text, resp.code >= 500)
                }
                val session = parseAuthSession(text, defaultAnon = false)
                    ?: return TransportCallResult.HttpError(400, "تحقق من البريد أو كلمة المرور", false)
                saveSession(context, session)
                TransportCallResult.Success(session)
            }
        } catch (e: Exception) {
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    override suspend fun signInWithCredentials(
        context: Context,
        emailOrPhone: String,
        password: String
    ): TransportCallResult<SupabaseSession> {
        if (!isConfigured()) return TransportCallResult.NotConfigured
        val (resolvedEmail, _) = normalizeAuthEmail(emailOrPhone)
        return try {
            val payload = JSONObject()
                .put("email", resolvedEmail)
                .put("password", password)
                .toString()
                .toRequestBody(jsonMediaType)
            val req = Request.Builder()
                .url("${baseUrl()}/auth/v1/token?grant_type=password")
                .addHeader("apikey", publishableKey())
                .addHeader("Content-Type", "application/json")
                .post(payload)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return TransportCallResult.HttpError(resp.code, text, resp.code >= 500)
                }
                val session = parseAuthSession(text, defaultAnon = false)
                    ?: return TransportCallResult.HttpError(401, "بيانات الدخول غير صحيحة", false)
                saveSession(context, session)
                TransportCallResult.Success(session)
            }
        } catch (e: Exception) {
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    private fun callRpc(session: SupabaseSession, fnName: String, params: JSONObject): TransportCallResult<JSONObject> {
        return try {
            val body = params.toString().toRequestBody(jsonMediaType)
            val req = Request.Builder()
                .url("${baseUrl()}/rest/v1/rpc/$fnName")
                .addHeader("apikey", publishableKey())
                .addHeader("Authorization", "Bearer ${session.accessToken}")
                .addHeader("Content-Type", "application/json")
                .post(body)
                .build()
            httpClient.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return TransportCallResult.HttpError(resp.code, text, resp.code >= 500 || resp.code == 429)
                }
                val obj = if (text.isBlank()) JSONObject() else JSONObject(text)
                TransportCallResult.Success(obj)
            }
        } catch (e: Exception) {
            TransportCallResult.NetworkError(e.message ?: "Network error")
        }
    }

    private fun isoUtc(ms: Long): String {
        val sdf = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", java.util.Locale.US)
        sdf.timeZone = java.util.TimeZone.getTimeZone("UTC")
        return sdf.format(java.util.Date(ms))
    }

    private fun parseAccountStatus(obj: JSONObject): ServerAccountStatus {
        val acked = mutableSetOf<String>()
        val ackArr = obj.optJSONArray("acked_event_ids")
        if (ackArr != null) {
            for (i in 0 until ackArr.length()) {
                val id = ackArr.optString(i, "")
                if (id.isNotBlank()) acked.add(id)
            }
        }

        val plansList = mutableListOf<ServerPlanDto>()
        val plansArr = obj.optJSONArray("available_plans")
        if (plansArr != null) {
            for (i in 0 until plansArr.length()) {
                val p = plansArr.optJSONObject(i) ?: continue
                plansList.add(
                    ServerPlanDto(
                        id = p.optString("id"),
                        code = p.optString("code"),
                        name = p.optString("name"),
                        description = p.optString("description"),
                        billingPeriod = p.optString("billing_period", "MONTHLY"),
                        price = p.optDouble("price", 0.0),
                        currency = p.optString("currency", "USD"),
                        durationDays = p.optInt("duration_days", 30),
                        discountPercent = p.optDouble("discount_percent", 0.0)
                    )
                )
            }
        }

        val paymentsList = mutableListOf<ServerPaymentDto>()
        val payArr = obj.optJSONArray("recent_payments")
        if (payArr != null) {
            for (i in 0 until payArr.length()) {
                val py = payArr.optJSONObject(i) ?: continue
                paymentsList.add(
                    ServerPaymentDto(
                        id = py.optString("id"),
                        clientUuid = py.optString("client_uuid", ""),
                        planName = py.optString("plan_name", ""),
                        billingPeriod = py.optString("billing_period", "MONTHLY"),
                        amount = py.optDouble("amount", 0.0),
                        currency = py.optString("currency", "USD"),
                        status = py.optString("status", PaymentStatus.PENDING_REVIEW),
                        provider = py.optString("provider", "MANUAL_TRANSFER"),
                        transferReference = py.optString("transfer_reference", ""),
                        userNote = py.optString("user_note", ""),
                        paidAt = if (py.isNull("paid_at")) null else py.optLong("paid_at"),
                        createdAt = py.optLong("created_at", 0L),
                        failureReason = py.optString("admin_rejection_reason", py.optString("failure_reason", ""))
                    )
                )
            }
        }

        val activeSub = obj.optJSONObject("active_subscription")
        val planName = activeSub?.optString("plan_name", "") ?: ""

        return ServerAccountStatus(
            found = obj.optBoolean("found", true),
            profileId = obj.optString("profile_id", ""),
            localUserId = obj.optString("local_user_id", ""),
            displayName = obj.optString("display_name", ""),
            phone = obj.optString("phone", ""),
            email = obj.optString("email", ""),
            accountStatus = obj.optString("account_status", AccountStatus.TRIAL),
            canWrite = obj.optBoolean("can_write", true),
            trialStartedAt = obj.optLong("trial_started_at", 0L),
            trialEndsAt = obj.optLong("trial_ends_at", obj.optLong("access_until", 0L)),
            accessUntil = obj.optLong("access_until", 0L),
            graceDays = obj.optInt("grace_days", 3),
            graceUntil = if (obj.isNull("grace_until")) null else obj.optLong("grace_until"),
            trialOperationsLimit = if (obj.isNull("trial_operations_limit")) 0 else obj.optInt("trial_operations_limit", 150),
            trialOperationsUsed = obj.optInt("trial_operations_used", 0),
            adminNote = obj.optString("admin_note", ""),
            supportContact = obj.optString("support_contact", ""),
            adminWhatsappNumber = obj.optString("admin_whatsapp_number", "967778383570").ifBlank { "967778383570" },
            transferInstructions = obj.optString("transfer_instructions", ""),
            activePlanName = planName,
            plans = plansList,
            recentPayments = paymentsList,
            serverNow = obj.optLong("server_now", System.currentTimeMillis()),
            ackedEventIds = acked
        )
    }

    override suspend fun bootstrapOfflineAccount(
        context: Context,
        session: SupabaseSession,
        account: LocalAccountEntity,
        device: DeviceMetadata,
        firstInstall: LocalInstallEventEntity?
    ): TransportCallResult<ServerAccountStatus> {
        val params = JSONObject()
            .put("p_local_user_id", account.localUserId)
            .put("p_device_id", device.deviceId)
            .put("p_install_id", firstInstall?.installId ?: java.util.UUID.randomUUID().toString())
            .put("p_installed_at", isoUtc(firstInstall?.installedAt ?: account.createdAt))
            .put("p_account_created_at", isoUtc(account.createdAt))
            .put("p_app_version", device.appVersion)
            .put("p_version_code", device.versionCode)
            .put("p_device_model", device.deviceModel)
            .put("p_os_version", device.osVersion)
            .put("p_display_name", account.displayName)
            .put("p_phone", account.phone.ifBlank { account.contactInfo })
            .put("p_email", account.email)
            .put("p_is_upgraded_install", firstInstall?.isUpgradedInstall ?: false)

        return when (val res = callRpc(session, "bootstrap_offline_account", params)) {
            is TransportCallResult.Success -> TransportCallResult.Success(parseAccountStatus(res.data))
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun processSyncBatch(
        context: Context,
        session: SupabaseSession,
        account: LocalAccountEntity,
        device: DeviceMetadata,
        events: List<SyncQueueItemEntity>
    ): TransportCallResult<ServerAccountStatus> {
        val arr = JSONArray()
        events.forEach { ev ->
            val payloadObj = try {
                JSONObject(ev.payloadJson)
            } catch (_: Exception) {
                JSONObject()
            }
            arr.put(
                JSONObject()
                    .put("event_id", ev.eventId)
                    .put("entity_type", ev.entityType)
                    .put("operation", ev.operation)
                    .put("local_entity_key", ev.localEntityKey)
                    .put("created_at", ev.createdAt)
                    .put("payload", payloadObj)
            )
        }
        val params = JSONObject()
            .put("p_local_user_id", account.localUserId)
            .put("p_device_id", device.deviceId)
            .put("p_app_version", device.appVersion)
            .put("p_events", arr)

        return when (val res = callRpc(session, "process_sync_batch", params)) {
            is TransportCallResult.Success -> TransportCallResult.Success(parseAccountStatus(res.data))
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun fetchAccountStatus(
        context: Context,
        session: SupabaseSession,
        account: LocalAccountEntity
    ): TransportCallResult<ServerAccountStatus> {
        val params = JSONObject()
            .put("p_local_user_id", account.localUserId)
            .put("p_device_id", account.deviceId)

        return when (val res = callRpc(session, "fetch_account_status", params)) {
            is TransportCallResult.Success -> TransportCallResult.Success(parseAccountStatus(res.data))
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun pullUserCloudData(
        context: Context,
        session: SupabaseSession
    ): TransportCallResult<RecoveredCloudData> {
        return when (val res = callRpc(session, "pull_user_cloud_data", JSONObject())) {
            is TransportCallResult.Success -> {
                val obj = res.data
                fun jsonList(key: String): List<JSONObject> {
                    val out = mutableListOf<JSONObject>()
                    val arr = obj.optJSONArray(key) ?: return out
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { out.add(it) }
                    }
                    return out
                }
                TransportCallResult.Success(
                    RecoveredCloudData(
                        found = obj.optBoolean("found", false),
                        workers = jsonList("workers"),
                        transactions = jsonList("transactions"),
                        salaryHistories = jsonList("salary_histories"),
                        leaves = jsonList("leaves"),
                        pieceTypes = jsonList("piece_types")
                    )
                )
            }
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun createCheckoutPayment(
        context: Context,
        session: SupabaseSession,
        planId: String,
        provider: String
    ): TransportCallResult<CheckoutInitResult> {
        val params = JSONObject()
            .put("p_plan_id", planId)
            .put("p_provider", provider)
        return when (val res = callRpc(session, "create_checkout_payment", params)) {
            is TransportCallResult.Success -> {
                val obj = res.data
                TransportCallResult.Success(
                    CheckoutInitResult(
                        paymentId = obj.optString("payment_id"),
                        planId = obj.optString("plan_id"),
                        planName = obj.optString("plan_name"),
                        amount = obj.optDouble("amount", 0.0),
                        currency = obj.optString("currency", "USD"),
                        status = obj.optString("status", "PENDING"),
                        provider = obj.optString("provider", provider)
                    )
                )
            }
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }

    override suspend fun submitManualPaymentRequest(
        context: Context,
        session: SupabaseSession,
        clientUuid: String,
        planId: String?,
        planCode: String,
        billingPeriod: String,
        transferReference: String,
        userNote: String
    ): TransportCallResult<ManualPaymentRpcResult> {
        val validPlanUuid = planId?.takeIf {
            it.matches(Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"))
        }
        val params = JSONObject()
            .put("p_client_uuid", clientUuid)
            .put("p_plan_id", validPlanUuid ?: JSONObject.NULL)
            .put("p_plan_code", planCode)
            .put("p_billing_period", billingPeriod)
            .put("p_transfer_reference", transferReference)
            .put("p_user_note", userNote)
        return when (val res = callRpc(session, "submit_manual_payment_request", params)) {
            is TransportCallResult.Success -> {
                val obj = res.data
                TransportCallResult.Success(
                    ManualPaymentRpcResult(
                        paymentId = obj.optString("payment_id"),
                        clientUuid = obj.optString("client_uuid", clientUuid),
                        status = obj.optString("status", PaymentStatus.PENDING_REVIEW),
                        amount = obj.optDouble("amount", 0.0),
                        currency = obj.optString("currency", "USD")
                    )
                )
            }
            is TransportCallResult.HttpError -> res
            is TransportCallResult.NetworkError -> res
            TransportCallResult.NotConfigured -> TransportCallResult.NotConfigured
        }
    }
}
