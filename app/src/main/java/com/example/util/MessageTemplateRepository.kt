package com.example.util

import android.content.Context
import android.util.Log
import com.example.sync.SupabaseClient
import com.example.sync.SupabaseSession
import com.example.sync.SyncManager
import com.example.sync.TransportCallResult

/**
 * نتيجة مزامنة قوالب الرسائل من جدول public.message_templates في Supabase.
 */
sealed class TemplateSyncResult {
    data class Updated(val count: Int, val fetchedAtMs: Long) : TemplateSyncResult()
    data class FreshCache(val count: Int, val fetchedAtMs: Long) : TemplateSyncResult()
    data class Error(val code: Int, val message: String) : TemplateSyncResult()
}

/**
 * مستودع التخزين المؤقت وجلب قوالب الرسائل المركزية من Supabase دون الحاجة لتحديث التطبيق.
 */
object MessageTemplateRepository {
    private const val TAG = "MessageTemplateRepo"
    private const val PREFS_NAME = "smart_worker_message_templates_cache"
    private const val KEY_RAW_JSON = "raw_templates_json"
    private const val KEY_LAST_FETCHED_MS = "last_fetched_at_ms"
    private const val KEY_LAST_ERROR = "last_fetch_error"

    const val DEFAULT_CACHE_TTL_MS = 15L * 60L * 1000L

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * يحمّل آخر نسخة مخزنة من قوالب Supabase إلى الذاكرة فور بدء التطبيق.
     */
    fun initialize(context: Context): Int {
        val raw = prefs(context).getString(KEY_RAW_JSON, null).orEmpty()
        if (raw.isBlank()) return 0
        return try {
            val parsed = MessageTemplateCatalog.parseSupabaseTemplatesJson(raw)
            if (parsed.isNotEmpty()) {
                MessageTemplateCatalog.applyRemoteTemplates(parsed, TemplateSource.SUPABASE_CACHE)
                parsed.size
            } else {
                0
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Failed to restore cached templates: ${t.message}")
            0
        }
    }

    fun getLastFetchedAtMs(context: Context): Long =
        prefs(context).getLong(KEY_LAST_FETCHED_MS, 0L)

    fun getLastError(context: Context): String =
        prefs(context).getString(KEY_LAST_ERROR, "").orEmpty()

    /**
     * يحفظ استجابة Supabase الخام ويحدّث القوالب الفعالة داخل الذاكرة فوراً.
     */
    fun persistAndApplyRawJson(
        context: Context,
        rawJson: String,
        fetchedAtMs: Long = System.currentTimeMillis(),
        source: TemplateSource = TemplateSource.SUPABASE_REMOTE
    ): Int {
        val parsed = MessageTemplateCatalog.parseSupabaseTemplatesJson(rawJson)
        if (parsed.isEmpty()) return 0
        MessageTemplateCatalog.applyRemoteTemplates(parsed, source)
        prefs(context).edit()
            .putString(KEY_RAW_JSON, rawJson)
            .putLong(KEY_LAST_FETCHED_MS, fetchedAtMs)
            .putString(KEY_LAST_ERROR, "")
            .apply()
        return parsed.size
    }

    fun clearCache(context: Context) {
        prefs(context).edit().clear().apply()
        MessageTemplateCatalog.clearRemoteTemplates()
    }

    /**
     * يجلب قوالب public.message_templates الفعالة من Supabase ويخزنها محليًا.
     * يحترم TTL ما لم يُطلب forceRefresh = true أو كانت الذاكرة فارغة.
     */
    suspend fun refreshTemplates(
        context: Context,
        forceRefresh: Boolean = false,
        session: SupabaseSession? = null,
        ttlMs: Long = DEFAULT_CACHE_TTL_MS,
        nowMs: Long = System.currentTimeMillis()
    ): TemplateSyncResult {
        val lastFetched = getLastFetchedAtMs(context)
        val cachedCount = MessageTemplateCatalog.loadedRemoteTemplatesCount()
        if (!forceRefresh && cachedCount > 0 && lastFetched > 0L && (nowMs - lastFetched) < ttlMs) {
            return TemplateSyncResult.FreshCache(cachedCount, lastFetched)
        }

        val activeSession = session ?: SupabaseClient.getSavedSession(context)
        return when (val res = SyncManager.fetchMessageTemplates(context, activeSession)) {
            is TransportCallResult.Success -> {
                val rawJson = res.data
                try {
                    val count = persistAndApplyRawJson(
                        context = context,
                        rawJson = rawJson,
                        fetchedAtMs = nowMs,
                        source = TemplateSource.SUPABASE_REMOTE
                    )
                    if (count <= 0) {
                        val msg = "جدول public.message_templates لم يُرجع أي قوالب مفعّلة."
                        prefs(context).edit().putString(KEY_LAST_ERROR, msg).apply()
                        TemplateSyncResult.Error(200, msg)
                    } else {
                        Log.i(TAG, "Synced $count active central templates from public.message_templates")
                        TemplateSyncResult.Updated(count, nowMs)
                    }
                } catch (parseErr: Throwable) {
                    val msg = "تعذر تحليل قوالب Supabase: ${parseErr.message}"
                    prefs(context).edit().putString(KEY_LAST_ERROR, msg).apply()
                    Log.e(TAG, msg)
                    TemplateSyncResult.Error(502, msg)
                }
            }
            is TransportCallResult.HttpError -> {
                val detail = if (res.code == 401 || res.code == 403 || res.message.contains("42501")) {
                    "لا توجد صلاحية SELECT لقراءة public.message_templates (HTTP ${res.code}). يرجى تطبيق migration 20261229_message_templates_central_access.sql."
                } else {
                    "تعذر جلب قوالب الرسائل (HTTP ${res.code}): ${res.message.take(200)}"
                }
                prefs(context).edit().putString(KEY_LAST_ERROR, detail).apply()
                Log.w(TAG, detail)
                TemplateSyncResult.Error(res.code, detail)
            }
            is TransportCallResult.NetworkError -> {
                val detail = "تعذر الاتصال لجلب قوالب الرسائل: ${res.message}"
                prefs(context).edit().putString(KEY_LAST_ERROR, detail).apply()
                Log.w(TAG, detail)
                TemplateSyncResult.Error(0, detail)
            }
            TransportCallResult.NotConfigured -> {
                val detail = "Supabase غير مهيأ لجلب قوالب الرسائل."
                prefs(context).edit().putString(KEY_LAST_ERROR, detail).apply()
                TemplateSyncResult.Error(-1, detail)
            }
        }
    }

    /**
     * يتحقق من توفر قالب OTP المركزي (ويجلب نسخة محدثة إذا كان مفقودًا أو منتهي الصلاحية).
     * لا ينشئ أي نص OTP ثابت بديل.
     */
    suspend fun ensureCentralOtpTemplate(
        context: Context,
        templateId: MessageTemplateId,
        forceRefresh: Boolean = false
    ): CentralMessageTemplate? {
        val existing = MessageTemplateCatalog.getRemoteTemplate(templateId.name)
        if (existing != null && !forceRefresh) return existing
        refreshTemplates(context = context, forceRefresh = forceRefresh || existing == null)
        return MessageTemplateCatalog.getRemoteTemplate(templateId.name)
    }
}
