package com.example.backup

import android.content.Context
import android.util.Log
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

    private fun saveStatus(context: Context, status: CloudBackupStatus) {
        loadedFromPrefs = true
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putLong(KEY_LAST_AT, status.lastBackupAtMs ?: 0L)
            .putString(KEY_STATUS, status.status)
            .putString(KEY_ERROR, status.lastError)
            .putString(KEY_OBJECT_PATH, status.lastObjectPath)
            .putLong(KEY_SIZE_BYTES, status.lastSizeBytes)
            .putInt(KEY_WORKERS_COUNT, status.workersCount)
            .apply()
        _statusFlow.value = status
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
        serverError: String
    ) {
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
                )
            )
        }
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

        saveStatus(context, current.copy(status = "RUNNING", lastError = ""))

        val (summary, zipBytes) = BackupManager.exportCloudBackupZipBytes(context)
        if (summary == null || zipBytes == null || zipBytes.isEmpty()) {
            val err = AppErrorFormatter.withCode(
                "تعذر تجهيز أو التحقق من سلامة ملف النسخة الاحتياطية قبل الرفع.",
                "CLOUDBKP-PREP-FAIL"
            )
            val failed = current.copy(status = "FAILED", lastError = err)
            saveStatus(context, failed)
            return@withLock CloudBackupOutcome.PermanentError(err)
        }

        val objectPath = "${session.userId}/latest_backup.zip"
        val transport = SyncManager.currentTransport()

        return@withLock when (val uploadRes = transport.uploadCloudBackupBytes(context, session, objectPath, zipBytes)) {
            is TransportCallResult.Success -> {
                val uploadedAt = System.currentTimeMillis()
                transport.recordCloudBackupMetadata(
                    context = context,
                    session = session,
                    objectPath = uploadRes.data,
                    status = "SUCCESS",
                    errorMessage = "",
                    sizeBytes = summary.sizeBytes,
                    backupAtMs = uploadedAt
                )
                val successStatus = CloudBackupStatus(
                    lastBackupAtMs = uploadedAt,
                    status = "SUCCESS",
                    lastError = "",
                    lastObjectPath = uploadRes.data,
                    lastSizeBytes = summary.sizeBytes,
                    workersCount = summary.workersCount
                )
                saveStatus(context, successStatus)
                Log.d(TAG, "Cloud backup uploaded: path=${uploadRes.data}, size=${summary.sizeBytes}, workers=${summary.workersCount}")
                CloudBackupOutcome.Success(
                    status = successStatus,
                    message = "✅ تم رفع النسخة الاحتياطية السحابية بنجاح (${summary.workersCount} عامل، ${BackupManager.formatFileSize(summary.sizeBytes)})."
                )
            }
            is TransportCallResult.HttpError -> {
                val errMsg = AppErrorFormatter.withCode(
                    "فشل رفع النسخة السحابية (HTTP ${uploadRes.code}): ${uploadRes.message.take(120)}",
                    AppErrorFormatter.httpCode("CLOUDBKP-UPLOAD", uploadRes.code, uploadRes.message)
                )
                Log.e(TAG, errMsg)
                val failed = current.copy(status = "FAILED", lastError = errMsg)
                saveStatus(context, failed)
                transport.recordCloudBackupMetadata(
                    context = context,
                    session = session,
                    objectPath = objectPath,
                    status = "FAILED",
                    errorMessage = errMsg,
                    sizeBytes = summary.sizeBytes,
                    backupAtMs = System.currentTimeMillis()
                )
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
                val failed = current.copy(status = "FAILED", lastError = errMsg)
                saveStatus(context, failed)
                CloudBackupOutcome.RetryableError(errMsg)
            }
            TransportCallResult.NotConfigured -> {
                val errMsg = AppErrorFormatter.withCode("التخزين السحابي غير مهيأ.", "CLOUDBKP-CFG-MISSING")
                saveStatus(context, current.copy(status = "FAILED", lastError = errMsg))
                CloudBackupOutcome.PermanentError(errMsg)
            }
        }
    }

    suspend fun restoreLatestCloudBackup(
        context: Context,
        mergeWithExisting: Boolean = true
    ): RestoreOutcome {
        val session = SyncManager.getAuthenticatedOnlineSession(context)
            ?: return RestoreOutcome.Error(
                AppErrorFormatter.withCode(
                    "يرجى تسجيل الدخول بحسابك السحابي والاتصال بالإنترنت لاسترجاع النسخة السحابية.",
                    "CLOUDBKP-AUTH-REQUIRED"
                )
            )

        val transport = SyncManager.currentTransport()
        val candidatePath = when (val listRes = transport.listCloudBackupObjects(context, session, session.userId)) {
            is TransportCallResult.Success -> {
                listRes.data.firstOrNull { it.endsWith("latest_backup.zip", ignoreCase = true) }
                    ?: listRes.data.firstOrNull()
                    ?: "${session.userId}/latest_backup.zip"
            }
            else -> "${session.userId}/latest_backup.zip"
        }

        val bytes = when (val dlRes = transport.downloadCloudBackupBytes(context, session, candidatePath)) {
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
            sourceName = candidatePath.substringAfterLast('/')
        )
        if (inspected == null) {
            return RestoreOutcome.Error(
                AppErrorFormatter.withCode(
                    inspectErr ?: "ملف النسخة الاحتياطية السحابي تالف أو غير صالح.",
                    "CLOUDBKP-CORRUPT"
                )
            )
        }

        return BackupManager.executeRestore(
            context = context,
            inspected = inspected,
            selectedWorkers = null,
            mergeWithExisting = mergeWithExisting
        )
    }
}
