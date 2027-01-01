package com.example.backup

import android.content.Context
import android.util.Log
import com.example.sync.SupabaseSession
import com.example.sync.SyncManager
import com.example.sync.TransportCallResult
import com.example.util.AppErrorFormatter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class CloudBackupStatus(
    val lastBackupAtMs: Long? = null,
    val status: String = "IDLE", // "IDLE", "RUNNING", "SUCCESS", "FAILED"
    val lastError: String = "",
    val lastObjectPath: String = "",
    val lastSizeBytes: Long = 0L,
    val workersCount: Int = 0
)

sealed interface CloudBackupOutcome {
    data class Success(
        val status: CloudBackupStatus,
        val message: String
    ) : CloudBackupOutcome

    data class RetryableError(val message: String) : CloudBackupOutcome
    data class PermanentError(val message: String) : CloudBackupOutcome
    data class NotAuthenticated(val message: String) : CloudBackupOutcome
}

object CloudBackupManager {
    private const val TAG = "CloudBackupManager"
    private const val PREFS_NAME = "cloud_backup_status_prefs"
    private const val KEY_LAST_AT = "last_backup_at_ms"
    private const val KEY_STATUS = "last_backup_status"
    private const val KEY_ERROR = "last_backup_error"
    private const val KEY_OBJECT_PATH = "last_backup_object_path"
    private const val KEY_SIZE_BYTES = "last_backup_size_bytes"
    private const val KEY_WORKERS_COUNT = "last_backup_workers_count"
    private const val KEY_LAST_USER_ID = "last_backup_user_id"

    const val BACKUP_INTERVAL_HOURS = 48L
    private const val MIN_AUTO_INTERVAL_MS = 47L * 60L * 60L * 1000L

    private val backupMutex = Mutex()
    private val _statusFlow = MutableStateFlow(CloudBackupStatus())
    @Volatile
    private var loadedFromPrefs = false

    fun observeStatus(context: Context): StateFlow<CloudBackupStatus> {
        ensureLoaded(context)
        return _statusFlow.asStateFlow()
    }

    fun getCurrentStatus(context: Context): CloudBackupStatus {
        ensureLoaded(context)
        return _statusFlow.value
    }

    private fun ensureLoaded(context: Context) {
        if (loadedFromPrefs) return
        synchronized(this) {
            if (loadedFromPrefs) return
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val at = prefs.getLong(KEY_LAST_AT, 0L).takeIf { it > 0L }
            _statusFlow.value = CloudBackupStatus(
                lastBackupAtMs = at,
                status = prefs.getString(KEY_STATUS, "IDLE").orEmpty().ifBlank { "IDLE" },
                lastError = prefs.getString(KEY_ERROR, "").orEmpty(),
                lastObjectPath = prefs.getString(KEY_OBJECT_PATH, "").orEmpty(),
                lastSizeBytes = prefs.getLong(KEY_SIZE_BYTES, 0L),
                workersCount = prefs.getInt(KEY_WORKERS_COUNT, 0)
            )
            loadedFromPrefs = true
        }
    }

    private fun saveStatus(context: Context, status: CloudBackupStatus, ownerUserId: String? = null) {
        loadedFromPrefs = true
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val editor = prefs.edit()
            .putLong(KEY_LAST_AT, status.lastBackupAtMs ?: 0L)
            .putString(KEY_STATUS, status.status)
            .putString(KEY_ERROR, status.lastError)
            .putString(KEY_OBJECT_PATH, status.lastObjectPath)
            .putLong(KEY_SIZE_BYTES, status.lastSizeBytes)
            .putInt(KEY_WORKERS_COUNT, status.workersCount)
        if (!ownerUserId.isNullOrBlank()) {
            editor.putString(KEY_LAST_USER_ID, ownerUserId.trim())
        }
        editor.apply()
        _statusFlow.value = status
    }

    fun resetStatusForAccountSwitch(context: Context, newUserId: String? = null) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val prevUserId = prefs.getString(KEY_LAST_USER_ID, null)?.trim()
        val targetUserId = newUserId?.trim()?.takeIf { it.isNotBlank() }
        if (targetUserId == null || (!prevUserId.isNullOrBlank() && prevUserId != targetUserId)) {
            val editor = prefs.edit().clear()
            if (targetUserId != null) {
                editor.putString(KEY_LAST_USER_ID, targetUserId)
            }
            editor.commit()
            loadedFromPrefs = true
            _statusFlow.value = CloudBackupStatus()
        } else if (prevUserId.isNullOrBlank()) {
            prefs.edit().putString(KEY_LAST_USER_ID, targetUserId).apply()
        }
    }

    fun resetStatusForTests(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        loadedFromPrefs = true
        _statusFlow.value = CloudBackupStatus()
    }

    fun syncFromServerStatus(
        context: Context,
        serverLastBackupAtMs: Long?,
        serverStatus: String,
        serverError: String,
        ownerUserId: String? = null
    ) {
        if (!ownerUserId.isNullOrBlank()) {
            resetStatusForAccountSwitch(context, ownerUserId)
        }
        if (serverLastBackupAtMs == null && serverStatus.isBlank()) return
        val current = getCurrentStatus(context)
        val localAt = current.lastBackupAtMs ?: 0L
        val serverAt = serverLastBackupAtMs ?: 0L
        if (serverAt > localAt || (localAt == 0L && serverStatus.isNotBlank())) {
            saveStatus(
                context,
                current.copy(
                    lastBackupAtMs = serverLastBackupAtMs ?: current.lastBackupAtMs,
                    status = serverStatus.ifBlank { current.status },
                    lastError = serverError
                ),
                ownerUserId = ownerUserId
            )
        }
    }

    fun isOverdueForAutoBackup(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        val current = getCurrentStatus(context)
        val lastAt = current.lastBackupAtMs ?: return true
        val intervalMs = BACKUP_INTERVAL_HOURS * 60L * 60L * 1000L
        return (nowMs - lastAt) >= intervalMs
    }

    suspend fun performCloudBackup(
        context: Context,
        force: Boolean = true
    ): CloudBackupOutcome = backupMutex.withLock {
        val current = getCurrentStatus(context)
        val nowMs = System.currentTimeMillis()
        if (!force &&
            current.status == "SUCCESS" &&
            current.lastBackupAtMs != null &&
            (nowMs - current.lastBackupAtMs) < MIN_AUTO_INTERVAL_MS
        ) {
            return@withLock CloudBackupOutcome.Success(
                status = current,
                message = "النسخة الاحتياطية السحابية محدثة بالفعل."
            )
        }

        val session = SyncManager.getAuthenticatedOnlineSession(context)
            ?: return@withLock CloudBackupOutcome.NotAuthenticated(
                AppErrorFormatter.withCode(
                    "يتطلب النسخ الاحتياطي السحابي تسجيل الدخول بحساب سحابي والاتصال بالإنترنت.",
                    "CLOUDBKP-AUTH-REQUIRED"
                )
            )

        val canonicalOwnerId = SyncManager.resolveCloudBackupOwnerId(context, session.userId)
        resetStatusForAccountSwitch(context, canonicalOwnerId)
        val activeStatus = getCurrentStatus(context)
        saveStatus(context, activeStatus.copy(status = "RUNNING", lastError = ""), ownerUserId = canonicalOwnerId)

        val (summary, gzBytes) = BackupManager.exportCloudBackupJsonGzBytes(
            context = context,
            ownerUserId = canonicalOwnerId,
            ownerEmail = session.email
        )
        if (summary == null || gzBytes == null || gzBytes.isEmpty()) {
            val err = AppErrorFormatter.withCode(
                "تعذر تجهيز أو التحقق من سلامة ملف النسخة الاحتياطية المضغوطة قبل الرفع.",
                "CLOUDBKP-PREP-FAIL"
            )
            val failed = activeStatus.copy(status = "FAILED", lastError = err)
            saveStatus(context, failed, ownerUserId = canonicalOwnerId)
            return@withLock CloudBackupOutcome.PermanentError(err)
        }

        val objectPath = "$canonicalOwnerId/latest_backup.json.gz"
        val transport = SyncManager.currentTransport()

        return@withLock when (val uploadRes = transport.uploadCloudBackupBytes(context, session, objectPath, gzBytes)) {
            is TransportCallResult.Success -> {
                val uploadedAt = System.currentTimeMillis()
                val metaRes = transport.recordCloudBackupMetadata(
                    context = context,
                    session = session,
                    objectPath = uploadRes.data,
                    status = "SUCCESS",
                    errorMessage = "",
                    sizeBytes = summary.sizeBytes,
                    backupAtMs = uploadedAt
                )
                if (metaRes !is TransportCallResult.Success) {
                    val metaErrMsg = when (metaRes) {
                        is TransportCallResult.HttpError -> if (metaRes.code == 404) {
                            "رُفعت النسخة لكن تعذر تسجيل حالتها لأن خدمة النسخ السحابي غير مفعّلة على الخادم بعد (HTTP 404)."
                        } else {
                            "رُفعت النسخة لكن تعذر تسجيل حالتها على الخادم (HTTP ${metaRes.code})."
                        }
                        is TransportCallResult.NetworkError ->
                            "رُفعت النسخة لكن تعذر تأكيد تسجيلها بسبب الشبكة: ${metaRes.message}"
                        TransportCallResult.NotConfigured ->
                            "النسخ السحابي غير متصل بالخادم حالياً."
                        is TransportCallResult.Success -> ""
                    }
                    Log.e(TAG, "recordCloudBackupMetadata failed: $metaErrMsg")
                    val failedMetaStatus = activeStatus.copy(
                        status = "FAILED",
                        lastError = metaErrMsg,
                        lastObjectPath = uploadRes.data,
                        lastSizeBytes = summary.sizeBytes,
                        workersCount = summary.workersCount
                    )
                    saveStatus(context, failedMetaStatus, ownerUserId = canonicalOwnerId)
                    return@withLock when (metaRes) {
                        is TransportCallResult.HttpError -> if (metaRes.isRetryable) {
                            CloudBackupOutcome.RetryableError(metaErrMsg)
                        } else {
                            CloudBackupOutcome.PermanentError(metaErrMsg)
                        }
                        is TransportCallResult.NetworkError -> CloudBackupOutcome.RetryableError(metaErrMsg)
                        else -> CloudBackupOutcome.PermanentError(metaErrMsg)
                    }
                }
                val successStatus = CloudBackupStatus(
                    lastBackupAtMs = uploadedAt,
                    status = "SUCCESS",
                    lastError = "",
                    lastObjectPath = uploadRes.data,
                    lastSizeBytes = summary.sizeBytes,
                    workersCount = summary.workersCount
                )
                saveStatus(context, successStatus, ownerUserId = canonicalOwnerId)
                Log.d(TAG, "Cloud backup uploaded: path=${uploadRes.data}, size=${summary.sizeBytes}, workers=${summary.workersCount}")
                val createdMsg = when (
                    val r = com.example.util.MessageTemplateCatalog.render(
                        com.example.util.MessageTemplateId.BACKUP_CREATED,
                        mapOf(
                            "WORKERS_COUNT" to summary.workersCount.toString(),
                            "FILE_SIZE" to BackupManager.formatFileSize(summary.sizeBytes),
                            "DATE" to com.example.util.MessageTemplateCatalog.formatDateArabic(System.currentTimeMillis())
                        )
                    )
                ) {
                    is com.example.util.MessageRenderResult.Success -> r.message.body
                    else -> "✅ تم رفع النسخة الاحتياطية السحابية المضغوطة (.json.gz) بنجاح (${summary.workersCount} عامل، ${BackupManager.formatFileSize(summary.sizeBytes)})."
                }
                CloudBackupOutcome.Success(
                    status = successStatus,
                    message = createdMsg
                )
            }
            is TransportCallResult.HttpError -> {
                val errMsg = AppErrorFormatter.withCode(
                    "فشل رفع النسخة السحابية (HTTP ${uploadRes.code}): ${uploadRes.message.take(120)}",
                    AppErrorFormatter.httpCode("CLOUDBKP-UPLOAD", uploadRes.code, uploadRes.message)
                )
                Log.e(TAG, errMsg)
                val failed = activeStatus.copy(status = "FAILED", lastError = errMsg)
                saveStatus(context, failed, ownerUserId = canonicalOwnerId)
                val metaFailRes = transport.recordCloudBackupMetadata(
                    context = context,
                    session = session,
                    objectPath = objectPath,
                    status = "FAILED",
                    errorMessage = errMsg,
                    sizeBytes = summary.sizeBytes,
                    backupAtMs = System.currentTimeMillis()
                )
                if (metaFailRes !is TransportCallResult.Success) {
                    Log.w(TAG, "Failed to record cloud backup failure metadata: $metaFailRes")
                }
                if (uploadRes.isRetryable) {
                    CloudBackupOutcome.RetryableError(errMsg)
                } else {
                    CloudBackupOutcome.PermanentError(errMsg)
                }
            }
            is TransportCallResult.NetworkError -> {
                val errMsg = AppErrorFormatter.withCode(
                    "تعذر الاتصال بالسحابة أثناء رفع النسخة الاحتياطية: ${uploadRes.message}",
                    AppErrorFormatter.networkCode("CLOUDBKP-UPLOAD", uploadRes.message)
                )
                Log.w(TAG, errMsg)
                val failed = activeStatus.copy(status = "FAILED", lastError = errMsg)
                saveStatus(context, failed, ownerUserId = canonicalOwnerId)
                CloudBackupOutcome.RetryableError(errMsg)
            }
            TransportCallResult.NotConfigured -> {
                val errMsg = AppErrorFormatter.withCode("التخزين السحابي غير مهيأ.", "CLOUDBKP-CFG-MISSING")
                saveStatus(context, activeStatus.copy(status = "FAILED", lastError = errMsg), ownerUserId = canonicalOwnerId)
                CloudBackupOutcome.PermanentError(errMsg)
            }
        }
    }

    suspend fun downloadAndRestoreStorageOnly(
        context: Context,
        session: SupabaseSession,
        mergeWithExisting: Boolean = true
    ): RestoreOutcome {
        val transport = SyncManager.currentTransport()
        val canonicalOwnerId = SyncManager.resolveCloudBackupOwnerId(context, session.userId)
        val knownLinkedIds = SyncManager.getKnownLinkedAuthUserIds(context)
        val allowedOwners = (knownLinkedIds + setOf(session.userId.trim(), canonicalOwnerId.trim()))
            .filter { it.isNotBlank() }
            .toSet()
        val candidateFolders = (listOf(canonicalOwnerId, session.userId) + knownLinkedIds)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()

        var usedPath = "$canonicalOwnerId/latest_backup.json.gz"
        var dlRes: TransportCallResult<ByteArray> = TransportCallResult.HttpError(404, "Not found", false)

        for (folderUid in candidateFolders) {
            val ownerPrefix = "$folderUid/"
            val candidatePath = when (val listRes = transport.listCloudBackupObjects(context, session, folderUid)) {
                is TransportCallResult.Success -> {
                    val ownedObjects = listRes.data.filter { path ->
                        path.startsWith(ownerPrefix) || !path.contains('/')
                    }.map { path ->
                        if (path.startsWith(ownerPrefix)) path else "$ownerPrefix$path"
                    }
                    ownedObjects.firstOrNull { it.endsWith("latest_backup.json.gz", ignoreCase = true) }
                        ?: ownedObjects.firstOrNull { it.endsWith("latest_backup.gz", ignoreCase = true) }
                        ?: ownedObjects.firstOrNull { it.endsWith("latest_backup.zip", ignoreCase = true) }
                        ?: ownedObjects.firstOrNull()
                        ?: "${folderUid}/latest_backup.json.gz"
                }
                else -> "${folderUid}/latest_backup.json.gz"
            }

            usedPath = candidatePath
            dlRes = transport.downloadCloudBackupBytes(context, session, usedPath)
            if (dlRes is TransportCallResult.HttpError &&
                dlRes.code == 404 &&
                usedPath.endsWith("latest_backup.json.gz", ignoreCase = true)
            ) {
                val legacyZipPath = "${folderUid}/latest_backup.zip"
                val legacyRes = transport.downloadCloudBackupBytes(context, session, legacyZipPath)
                if (legacyRes is TransportCallResult.Success) {
                    usedPath = legacyZipPath
                    dlRes = legacyRes
                }
            }
            if (dlRes !is TransportCallResult.HttpError || dlRes.code != 404) {
                break
            }
        }

        val bytes = when (dlRes) {
            is TransportCallResult.Success -> dlRes.data
            is TransportCallResult.HttpError -> {
                val friendly = if (dlRes.code == 404) {
                    AppErrorFormatter.withCode(
                        "لا توجد نسخة احتياطية مرفوعة في السحابة لهذا الحساب حتى الآن.",
                        "CLOUDBKP-NOT-FOUND"
                    )
                } else {
                    AppErrorFormatter.withCode(
                        "تعذر تنزيل النسخة السحابية (HTTP ${dlRes.code}): ${dlRes.message.take(120)}",
                        AppErrorFormatter.httpCode("CLOUDBKP-DOWNLOAD", dlRes.code, dlRes.message)
                    )
                }
                return RestoreOutcome.Error(friendly)
            }
            is TransportCallResult.NetworkError -> {
                return RestoreOutcome.Error(
                    AppErrorFormatter.withCode(
                        "تعذر الاتصال بالسحابة لتنزيل النسخة الاحتياطية: ${dlRes.message}",
                        AppErrorFormatter.networkCode("CLOUDBKP-DOWNLOAD", dlRes.message)
                    )
                )
            }
            TransportCallResult.NotConfigured -> {
                return RestoreOutcome.Error(
                    AppErrorFormatter.withCode("التخزين السحابي غير مهيأ.", "CLOUDBKP-CFG-MISSING")
                )
            }
        }

        val (inspected, inspectErr) = BackupManager.inspectBackupFromBytes(
            context = context,
            bytes = bytes,
            sourceName = usedPath.substringAfterLast('/')
        )
        if (inspected == null) {
            return RestoreOutcome.Error(
                AppErrorFormatter.withCode(
                    inspectErr ?: "ملف النسخة الاحتياطية السحابي تالف أو غير صالح.",
                    "CLOUDBKP-CORRUPT"
                )
            )
        }

        if (inspected is InspectedBackup.MultiWorkerGzipJsonBackup) {
            val payloadOwner = inspected.payload.ownerUserId?.trim()
            if (!payloadOwner.isNullOrBlank() && !allowedOwners.contains(payloadOwner)) {
                BackupManager.cleanupInspectedBackup(inspected)
                return RestoreOutcome.Error(
                    AppErrorFormatter.withCode(
                        "تم رفض النسخة الاحتياطية السحابية لأنها تعود لحساب آخر ولا تطابق هذا الحساب.",
                        "CLOUDBKP-OWNER-MISMATCH"
                    )
                )
            }
        }

        return BackupManager.executeRestore(
            context = context,
            inspected = inspected,
            selectedWorkers = null,
            mergeWithExisting = mergeWithExisting,
            expectedOwnerUserId = canonicalOwnerId,
            allowedOwnerUserIds = allowedOwners
        )
    }

    suspend fun restoreLatestCloudBackup(
        context: Context,
        mergeWithExisting: Boolean = true
    ): RestoreOutcome {
        val session = SyncManager.getAuthenticatedOnlineSession(context)
            ?: return RestoreOutcome.Error(
                AppErrorFormatter.withCode(
                    "يتطلب استرجاع النسخة السحابية تسجيل الدخول بحساب سحابي والاتصال بالإنترنت.",
                    "CLOUDBKP-AUTH-REQUIRED"
                )
            )
        return when (val outcome = SyncManager.recoverCloudDataForAuthenticatedSession(context, session, allowEmptyFoundSuccess = false)) {
            is com.example.sync.CloudRecoveryOutcome.Success -> {
                val s = outcome.summary
                val active = s.activeWorker ?: s.recoveredWorkers.firstOrNull().orEmpty()
                val restoredMsg = when (
                    val r = com.example.util.MessageTemplateCatalog.render(
                        com.example.util.MessageTemplateId.BACKUP_RESTORED,
                        mapOf(
                            "WORKERS_COUNT" to s.workersCount.toString(),
                            "OPERATIONS_COUNT" to s.operationsCount.toString(),
                            "DATE" to com.example.util.MessageTemplateCatalog.formatDateArabic(System.currentTimeMillis())
                        )
                    )
                ) {
                    is com.example.util.MessageRenderResult.Success -> r.message.body
                    else -> "✅ تم استرجاع ${s.workersCount} عامل و${s.operationsCount} عملية لحسابك السحابي بدون تكرار."
                }
                RestoreOutcome.Success(
                    restoredWorkers = s.recoveredWorkers,
                    activeWorker = active,
                    totalOperations = s.operationsCount,
                    message = restoredMsg
                )
            }
            is com.example.sync.CloudRecoveryOutcome.Error -> {
                RestoreOutcome.Error(outcome.message)
            }
        }
    }
}
