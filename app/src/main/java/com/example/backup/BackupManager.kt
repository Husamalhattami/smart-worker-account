package com.example.backup

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.room.withTransaction
import com.example.BuildConfig
import com.example.data.AppDatabase
import com.example.data.CurrencyItem
import com.example.data.LeaveRecord
import com.example.data.PieceType
import com.example.data.SalaryHistory
import com.example.data.SalaryRepository
import com.example.data.SalarySettings
import com.example.data.SpendingHistory
import com.example.data.Transaction
import com.example.util.AppErrorFormatter
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BackupFileSummary(
    val fileName: String,
    val sizeBytes: Long,
    val createdAtMs: Long,
    val isMultiWorker: Boolean,
    val workersCount: Int,
    val operationsCount: Int,
    val locationNote: String = ""
)

data class BackupWorkerEntry(
    val workerName: String,
    val dbEntryName: String,
    val employeeName: String,
    val currency: String,
    val workMode: String,
    val monthlySalary: Double,
    val transactionsCount: Int,
    val salaryHistoriesCount: Int,
    val leavesCount: Int,
    val pieceTypesCount: Int,
    val deletedSpendingDates: List<String> = emptyList()
)

sealed interface InspectedBackup {
    val tempFile: File
    val displayName: String
    val sizeBytes: Long

    data class SingleSqliteBackup(
        override val tempFile: File,
        override val displayName: String,
        override val sizeBytes: Long,
        val detectedWorkerName: String?,
        val currency: String,
        val monthlySalary: Double,
        val transactionsCount: Int,
        val operationsCount: Int,
        val salaryHistoriesCount: Int = 0,
        val leavesCount: Int = 0,
        val pieceTypesCount: Int = 0,
        val workMode: String = "MONTHLY"
    ) : InspectedBackup

    data class MultiWorkerZipBackup(
        override val tempFile: File,
        override val displayName: String,
        override val sizeBytes: Long,
        val createdAtMs: Long,
        val activeUser: String?,
        val registeredUsers: List<String>,
        val alwaysOpenDefaultAccount: Boolean,
        val defaultAccountName: String?,
        val workers: List<BackupWorkerEntry>
    ) : InspectedBackup

    data class MultiWorkerGzipJsonBackup(
        override val tempFile: File,
        override val displayName: String,
        override val sizeBytes: Long,
        val payload: GzipJsonBackupPayload,
        val workers: List<BackupWorkerEntry>
    ) : InspectedBackup

    data class LegacyJsonBackup(
        override val tempFile: File,
        override val displayName: String,
        override val sizeBytes: Long,
        val detectedWorkerName: String,
        val currency: String,
        val monthlySalary: Double,
        val transactionsCount: Int,
        val pieceTypesCount: Int,
        val salaryHistoriesCount: Int = 0,
        val leavesCount: Int = 0,
        val workMode: String = "MONTHLY",
        val hasEmbeddedOwnerIdentity: Boolean = false
    ) : InspectedBackup
}

sealed interface ExportOutcome {
    data class Success(
        val summary: BackupFileSummary,
        val file: File?,
        val message: String
    ) : ExportOutcome

    data class Error(val reason: String) : ExportOutcome
}

sealed interface RestoreOutcome {
    data class Success(
        val restoredWorkers: List<String>,
        val activeWorker: String,
        val totalOperations: Int,
        val message: String
    ) : RestoreOutcome

    data class Error(val reason: String) : RestoreOutcome
}

sealed interface LegacyImportOutcome {
    data class Success(
        val targetWorker: String,
        val importedTransactions: Int,
        val importedSalaryHistories: Int,
        val importedLeaves: Int,
        val importedPieceTypes: Int,
        val importedCurrencies: Int,
        val skippedDuplicates: Int,
        val message: String
    ) : LegacyImportOutcome {
        val totalImported: Int
            get() = importedTransactions + importedSalaryHistories + importedLeaves + importedPieceTypes
    }

    data class Error(val reason: String) : LegacyImportOutcome
}

object BackupManager {
    private const val TAG_BACKUP_EXPORT = "BackupExport"
    private const val TAG_BACKUP_RESTORE = "BackupRestore"
    private const val TAG_ROOM_DB = "RoomDatabase"
    private const val MANIFEST_FILE_NAME = "manifest.json"
    private const val BACKUP_FORMAT_V1 = "SMART_WORKER_MULTI_BACKUP_V1"
    private const val PREFS_NAME = "salary_app_prefs"

    private val operationMutex = Mutex()
    private val operationInProgress = AtomicBoolean(false)

    @VisibleForTesting
    @Volatile
    internal var testAfterCopyBeforeVerifyHook: (() -> Unit)? = null

    fun isOperationInProgress(): Boolean = operationInProgress.get()

    fun getSuggestedFullBackupFileName(): String {
        val ts = SimpleDateFormat("yyyy-MM-dd_HH-mm", Locale.US).format(Date())
        return "SmartWorker_FullBackup_$ts${CompressedJsonBackupCodec.EXTENSION_JSON_GZ}"
    }

    fun formatFileSize(bytes: Long): String {
        return when {
            bytes >= 1024L * 1024L -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
            bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            else -> "$bytes B"
        }
    }

    fun listSavedBackupFiles(context: Context): List<File> {
        val files = mutableMapOf<String, File>()
        try {
            val dirs = listOfNotNull(
                context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS)?.let { File(it, "SmartWorker") },
                context.getExternalFilesDir("SmartWorker"),
                File(context.filesDir, "SmartWorker")
            )
            for (dir in dirs) {
                if (dir.exists() && dir.isDirectory) {
                    dir.listFiles { file ->
                        file.isFile && (
                            file.name.endsWith(".json.gz", ignoreCase = true) ||
                                file.name.endsWith(".gz", ignoreCase = true) ||
                                file.name.endsWith(".json", ignoreCase = true) ||
                                file.name.endsWith(".zip", ignoreCase = true) ||
                                file.name.endsWith(".db", ignoreCase = true) ||
                                file.name.endsWith(".sqlite", ignoreCase = true)
                            )
                    }?.forEach {
                        val existing = files[it.name]
                        if (existing == null || it.lastModified() > existing.lastModified()) {
                            files[it.name] = it
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG_BACKUP_EXPORT, "Error listing backup files", e)
        }
        return files.values.sortedByDescending { it.lastModified() }
    }

    suspend fun saveFullBackupToDevice(
        context: Context,
        encryptionPassword: String? = null
    ): ExportOutcome {
        if (!operationInProgress.compareAndSet(false, true)) {
            return ExportOutcome.Error(
                AppErrorFormatter.withCode("توجد عملية نسخ احتياطي أو استعادة قيد التنفيذ بالفعل، يرجى الانتظار.", "BACKUP-BUSY")
            )
        }
        val cleanPassword = encryptionPassword?.takeIf { it.isNotEmpty() }
        if (cleanPassword != null && cleanPassword.length < BackupCrypto.MIN_PASSWORD_LENGTH) {
            operationInProgress.set(false)
            return ExportOutcome.Error(
                AppErrorFormatter.withCode(
                    "كلمة مرور تشفير النسخة الاحتياطية يجب أن تكون ${BackupCrypto.MIN_PASSWORD_LENGTH} أحرف على الأقل.",
                    "BACKUP-WEAK-PASSWORD"
                )
            )
        }
        return try {
            operationMutex.withLock {
                val baseName = getSuggestedFullBackupFileName()
                val fileName = if (cleanPassword != null) "$baseName.swbk" else baseName
                val appBackupDir = File(
                    context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir,
                    "SmartWorker"
                ).apply { if (!exists()) mkdirs() }
                val targetFile = File(appBackupDir, fileName)
                val plainTempFile = if (cleanPassword != null) {
                    File(context.cacheDir, "plain_export_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}.json.gz")
                } else {
                    targetFile
                }

                val summary = try {
                    val rawSummary = buildFullBackupGzipJsonInternal(context, plainTempFile, fileName)
                        ?: return@withLock ExportOutcome.Error(
                            AppErrorFormatter.withCode(
                                "❌ تعذر إنشاء النسخة الاحتياطية الكاملة. تأكد من وجود حساب عامل واحد على الأقل.",
                                "BACKUP-EMPTY-WORKERS"
                            )
                        )
                    if (cleanPassword != null) {
                        val pwChars = cleanPassword.toCharArray()
                        try {
                            BackupCrypto.encryptFile(plainTempFile, targetFile, pwChars)
                        } finally {
                            pwChars.fill('\u0000')
                        }
                        rawSummary.copy(fileName = fileName, sizeBytes = targetFile.length())
                    } else {
                        rawSummary
                    }
                } finally {
                    if (cleanPassword != null) plainTempFile.delete()
                }

                var publishedToMediaStore = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    try {
                        val resolver = context.contentResolver
                        val contentValues = ContentValues().apply {
                            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                            put(
                                MediaStore.MediaColumns.MIME_TYPE,
                                if (cleanPassword != null) "application/octet-stream" else "application/gzip"
                            )
                            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOCUMENTS + "/SmartWorker")
                        }
                        val uri = resolver.insert(MediaStore.Files.getContentUri("external"), contentValues)
                        if (uri != null) {
                            resolver.openOutputStream(uri)?.use { out ->
                                FileInputStream(targetFile).use { `in` -> `in`.copyTo(out) }
                            }
                            publishedToMediaStore = true
                        }
                    } catch (e: Exception) {
                        Log.w(TAG_BACKUP_EXPORT, "MediaStore copy skipped: ${e.message}")
                    }
                }

                val locationNote = if (publishedToMediaStore) {
                    "في مجلد المستندات (Documents/SmartWorker) ومجلد التطبيق الآمن"
                } else {
                    "داخل مجلد التطبيق الآمن (SmartWorker)"
                }
                val finalSummary = summary.copy(locationNote = locationNote)
                val sizeStr = formatFileSize(finalSummary.sizeBytes)
                val encryptedLabel = if (cleanPassword != null) "المشفّرة (AES-256-GCM)" else "المضغوطة (.json.gz)"
                val msg = "✅ تم حفظ النسخة الاحتياطية $encryptedLabel ($locationNote):\n\n" +
                    "• الملف: ${finalSummary.fileName}\n" +
                    "• الحجم: $sizeStr\n" +
                    "• عدد العمال: ${finalSummary.workersCount} | العمليات: ${finalSummary.operationsCount}"
                Log.d(TAG_BACKUP_EXPORT, "saveFullBackupToDevice success: file=${finalSummary.fileName}, size=${finalSummary.sizeBytes}, workers=${finalSummary.workersCount}, encrypted=${cleanPassword != null}")
                ExportOutcome.Success(finalSummary, targetFile, msg)
            }
        } catch (t: Throwable) {
            Log.e(TAG_BACKUP_EXPORT, "saveFullBackupToDevice failed: ${t.message}", t)
            ExportOutcome.Error(
                AppErrorFormatter.withCode(
                    "❌ فشل إنشاء النسخة الاحتياطية: ${t.localizedMessage ?: "خطأ غير متوقع"}",
                    AppErrorFormatter.exceptionCode("BACKUP-SAVE", t)
                )
            )
        } finally {
            operationInProgress.set(false)
        }
    }

    suspend fun exportFullBackupToUri(
        context: Context,
        uri: Uri,
        displayName: String? = null,
        encryptionPassword: String? = null
    ): ExportOutcome {
        if (!operationInProgress.compareAndSet(false, true)) {
            return ExportOutcome.Error(
                AppErrorFormatter.withCode("توجد عملية نسخ احتياطي أو استعادة قيد التنفيذ بالفعل، يرجى الانتظار.", "BACKUP-BUSY")
            )
        }
        val cleanPassword = encryptionPassword?.takeIf { it.isNotEmpty() }
        if (cleanPassword != null && cleanPassword.length < BackupCrypto.MIN_PASSWORD_LENGTH) {
            operationInProgress.set(false)
            return ExportOutcome.Error(
                AppErrorFormatter.withCode(
                    "كلمة مرور تشفير النسخة الاحتياطية يجب أن تكون ${BackupCrypto.MIN_PASSWORD_LENGTH} أحرف على الأقل.",
                    "BACKUP-WEAK-PASSWORD"
                )
            )
        }
        val tempGz = File(context.cacheDir, "saf_json_gz_export_${System.currentTimeMillis()}.json.gz")
        val tempEnc = File(context.cacheDir, "saf_enc_export_${System.currentTimeMillis()}.swbk")
        return try {
            operationMutex.withLock {
                val resolvedName = displayName?.takeIf { it.isNotBlank() } ?: queryDisplayName(context, uri)
                val rawSummary = buildFullBackupGzipJsonInternal(context, tempGz, resolvedName)
                    ?: return@withLock ExportOutcome.Error(
                        AppErrorFormatter.withCode("❌ تعذر تجهيز ملف النسخة الاحتياطية للتصدير.", "BACKUP-PREP-FAIL")
                    )

                val fileToWrite = if (cleanPassword != null) {
                    val pwChars = cleanPassword.toCharArray()
                    try {
                        BackupCrypto.encryptFile(tempGz, tempEnc, pwChars)
                    } finally {
                        pwChars.fill('\u0000')
                    }
                    tempEnc
                } else {
                    tempGz
                }
                val summary = if (cleanPassword != null) {
                    rawSummary.copy(sizeBytes = fileToWrite.length())
                } else {
                    rawSummary
                }

                val outStream = context.contentResolver.openOutputStream(uri)
                    ?: return@withLock ExportOutcome.Error(
                        AppErrorFormatter.withCode("❌ تعذر فتح المسار المختار لحفظ النسخة الاحتياطية.", "BACKUP-URI-OPEN")
                    )
                outStream.use { out ->
                    FileInputStream(fileToWrite).use { `in` -> `in`.copyTo(out) }
                }

                val sizeStr = formatFileSize(summary.sizeBytes)
                val encryptedLabel = if (cleanPassword != null) "المشفّرة (AES-256-GCM)" else "المضغوطة (.json.gz)"
                val msg = "✅ تم تصدير النسخة الاحتياطية $encryptedLabel بنجاح!\n" +
                    "• الملف: ${summary.fileName}\n" +
                    "• الحجم: $sizeStr\n" +
                    "• العمال: ${summary.workersCount} | العمليات: ${summary.operationsCount}"
                Log.d(TAG_BACKUP_EXPORT, "exportFullBackupToUri success: file=${summary.fileName}, size=${summary.sizeBytes}, workers=${summary.workersCount}, encrypted=${cleanPassword != null}")
                ExportOutcome.Success(summary.copy(locationNote = "تم التصدير عبر منتقي النظام (SAF)"), null, msg)
            }
        } catch (t: Throwable) {
            Log.e(TAG_BACKUP_EXPORT, "exportFullBackupToUri failed: ${t.message}", t)
            ExportOutcome.Error(
                AppErrorFormatter.withCode(
                    "❌ فشل تصدير النسخة الاحتياطية: ${t.localizedMessage ?: "خطأ في الكتابة"}",
                    AppErrorFormatter.exceptionCode("BACKUP-URI", t)
                )
            )
        } finally {
            tempGz.delete()
            tempEnc.delete()
            operationInProgress.set(false)
        }
    }

    suspend fun prepareShareBackupFile(context: Context): ExportOutcome {
        if (!operationInProgress.compareAndSet(false, true)) {
            return ExportOutcome.Error(
                AppErrorFormatter.withCode("توجد عملية نسخ احتياطي أو استعادة قيد التنفيذ بالفعل، يرجى الانتظار.", "BACKUP-BUSY")
            )
        }
        return try {
            operationMutex.withLock {
                val fileName = getSuggestedFullBackupFileName()
                val cacheFile = File(context.cacheDir, fileName)
                val summary = buildFullBackupGzipJsonInternal(context, cacheFile, fileName)
                    ?: return@withLock ExportOutcome.Error(
                        AppErrorFormatter.withCode("❌ تعذر تجهيز ملف النسخة الاحتياطية للمشاركة.", "BACKUP-SHARE-PREP")
                    )
                val sizeStr = formatFileSize(summary.sizeBytes)
                val msg = "✅ تم تجهيز النسخة المضغوطة (.json.gz) للمشاركة (${summary.workersCount} عامل، $sizeStr)"
                Log.d(TAG_BACKUP_EXPORT, "prepareShareBackupFile success: file=$fileName, size=${summary.sizeBytes}")
                ExportOutcome.Success(summary.copy(locationNote = "مشاركة خارجية"), cacheFile, msg)
            }
        } catch (t: Throwable) {
            Log.e(TAG_BACKUP_EXPORT, "prepareShareBackupFile failed: ${t.message}", t)
            ExportOutcome.Error(
                AppErrorFormatter.withCode(
                    "❌ فشل تجهيز ملف المشاركة: ${t.localizedMessage ?: "خطأ غير متوقع"}",
                    AppErrorFormatter.exceptionCode("BACKUP-SHARE", t)
                )
            )
        } finally {
            operationInProgress.set(false)
        }
    }

    suspend fun exportCloudBackupJsonGzBytes(
        context: Context,
        ownerUserId: String? = null,
        ownerEmail: String? = null
    ): Pair<BackupFileSummary?, ByteArray?> {
        if (!operationInProgress.compareAndSet(false, true)) {
            return null to null
        }
        val fileName = getSuggestedFullBackupFileName()
        val tempGz = File(context.cacheDir, "cloud_export_${System.currentTimeMillis()}.json.gz")
        return try {
            operationMutex.withLock {
                val summary = buildFullBackupGzipJsonInternal(
                    context = context,
                    outputGzFile = tempGz,
                    explicitDisplayName = fileName,
                    ownerUserIdOverride = ownerUserId,
                    ownerEmailOverride = ownerEmail
                ) ?: return@withLock null to null
                val bytes = tempGz.readBytes()
                if (bytes.isEmpty()) null to null else summary to bytes
            }
        } catch (t: Throwable) {
            Log.e(TAG_BACKUP_EXPORT, "exportCloudBackupJsonGzBytes failed: ${t.message}", t)
            null to null
        } finally {
            tempGz.delete()
            operationInProgress.set(false)
        }
    }

    suspend fun exportCloudBackupZipBytes(context: Context): Pair<BackupFileSummary?, ByteArray?> =
        exportCloudBackupJsonGzBytes(context)

    internal suspend fun resolveActiveCloudOwner(context: Context): Pair<String?, String?> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedSession = try {
            com.example.sync.SupabaseClient.getSavedSession(context)?.takeIf { !it.isAnonymous }
        } catch (_: Exception) {
            null
        }
        val prefOwnerId = prefs.getString(com.example.sync.SyncManager.KEY_CLOUD_OWNER_USER_ID, null)
            ?.trim()?.takeIf { it.isNotBlank() }
        val prefOwnerEmail = prefs.getString(com.example.sync.SyncManager.KEY_CLOUD_OWNER_EMAIL, null)
            ?.trim()?.lowercase(Locale.US)
            ?.takeIf { it.isNotBlank() && !com.example.sync.SupabaseClient.isSyntheticPhoneEmail(it) }
        val fallbackSyncAcc = if (savedSession == null &&
            prefOwnerId == null &&
            context.getDatabasePath("core_sync_database").exists()
        ) {
            try {
                com.example.sync.SyncManager.getAccountDirect(context)?.takeIf { it.isAuthenticatedUser }
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
        val ownerId = savedSession?.userId?.trim()?.takeIf { it.isNotBlank() }
            ?: prefOwnerId
            ?: fallbackSyncAcc?.supabaseUserId?.trim()?.takeIf { it.isNotBlank() }
        val ownerEmail = savedSession?.email?.trim()?.lowercase(Locale.US)
            ?.takeIf { it.isNotBlank() && !com.example.sync.SupabaseClient.isSyntheticPhoneEmail(it) }
            ?: prefOwnerEmail
            ?: fallbackSyncAcc?.email?.trim()?.lowercase(Locale.US)
                ?.takeIf { it.isNotBlank() && !com.example.sync.SupabaseClient.isSyntheticPhoneEmail(it) }
        return ownerId to ownerEmail
    }

    fun inspectBackupFromBytes(
        context: Context,
        bytes: ByteArray,
        sourceName: String = "latest_backup.json.gz",
        password: String? = null
    ): Pair<InspectedBackup?, String?> {
        return inspectBackupFromStream(
            context = context,
            streamProvider = { ByteArrayInputStream(bytes) },
            sourceName = sourceName,
            password = password
        )
    }

    private suspend fun buildFullBackupGzipJsonInternal(
        context: Context,
        outputGzFile: File,
        explicitDisplayName: String? = null,
        ownerUserIdOverride: String? = null,
        ownerEmailOverride: String? = null
    ): BackupFileSummary? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val registeredSet = linkedMapOf<String, String>()
        (prefs.getStringSet("registered_users", emptySet()) ?: emptySet())
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .sorted()
            .forEach { registeredSet.putIfAbsent(it.lowercase(Locale.US), it) }
        val activePref = prefs.getString("active_user", null)?.trim()?.takeIf { it.isNotBlank() }
        if (activePref != null) {
            registeredSet.putIfAbsent(activePref.lowercase(Locale.US), activePref)
        }
        val archivedList = (prefs.getStringSet("archived_workers", emptySet()) ?: emptySet())
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .sorted()

        val workerKeys: List<String?> = if (registeredSet.isNotEmpty()) {
            registeredSet.values.toList()
        } else {
            val defaultDb = context.getDatabasePath(AppDatabase.getDatabaseNameForUser(null))
            if (defaultDb.exists()) listOf(null) else emptyList()
        }
        if (workerKeys.isEmpty()) {
            Log.e(TAG_BACKUP_EXPORT, "buildFullBackupGzipJsonInternal aborted: no workers or databases found")
            return null
        }

        outputGzFile.parentFile?.mkdirs()
        val tempGzFile = File(outputGzFile.parentFile, "${outputGzFile.name}.tmp_${System.currentTimeMillis()}")

        return try {
            val workerPayloads = mutableListOf<GzipJsonWorkerPayload>()
            var totalOperations = 0

            workerKeys.forEach { rawKey ->
                val db = AppDatabase.getDatabaseForUser(context, rawKey)
                val settings = db.salaryDao().getSalarySettingsDirect()
                val resolvedWorkerName = rawKey?.trim()?.takeIf { it.isNotBlank() }
                    ?: settings?.employeeName?.trim()?.takeIf { it.isNotBlank() }
                    ?: "حساب_افتراضي"
                val finalSettings = (settings ?: SalarySettings(id = 1, employeeName = resolvedWorkerName)).copy(
                    id = 1,
                    employeeName = resolvedWorkerName,
                    securityPin = "",
                    securityEnabled = false,
                    biometricEnabled = false
                )
                val currencies = db.currencyDao().getAllCurrenciesDirect()
                val transactions = db.transactionDao().getAllTransactionsIncludingDeletedDirect()
                val salaryHistories = db.salaryHistoryDao().getAllSalaryHistoriesIncludingDeletedDirect()
                val spendingHistories = db.spendingHistoryDao().getAllSpendingHistoriesIncludingDeletedDirect()
                val leaves = db.leaveDao().getAllLeavesIncludingDeletedDirect()
                val pieceTypes = db.pieceTypeDao().getAllPieceTypesIncludingDeletedDirect()
                val accountClosures = db.accountClosureDao().getAllClosuresDirect()
                    .map { com.example.util.AccountClosure.fromEntity(it) }
                val deletedDates = prefs.getStringSet("deleted_spending_dates_${rawKey ?: "default"}", emptySet())
                    ?.toList()
                    ?.sorted()
                    ?: emptyList()
                val isArchived = archivedList.any { it.equals(resolvedWorkerName, ignoreCase = true) }

                val wp = GzipJsonWorkerPayload(
                    workerName = resolvedWorkerName,
                    employeeName = finalSettings.employeeName.ifBlank { resolvedWorkerName },
                    isArchived = isArchived,
                    deletedSpendingDates = deletedDates,
                    settings = finalSettings,
                    transactions = transactions,
                    salaryHistories = salaryHistories,
                    leaves = leaves,
                    pieceTypes = pieceTypes,
                    currencies = currencies,
                    spendingHistories = spendingHistories,
                    accountClosures = accountClosures,
                    shiftAbsenceSnapshotsJson = com.example.util.LocalShiftSnapshotStore.exportJsonString(
                        prefs,
                        resolvedWorkerName
                    ).takeIf { it.isNotBlank() },
                    approvedReportDays = com.example.util.DailyReportApprovalStore.exportApprovedDaysForWorker(
                        prefs,
                        resolvedWorkerName
                    )
                )
                totalOperations += wp.activeOperationsCount
                workerPayloads.add(wp)
            }

            if (workerPayloads.isEmpty()) return null

            val (resolvedOwnerId, resolvedOwnerEmail) = resolveActiveCloudOwner(context)
            val finalOwnerId = ownerUserIdOverride?.trim()?.takeIf { it.isNotBlank() } ?: resolvedOwnerId
            val finalOwnerEmail = ownerEmailOverride?.trim()?.takeIf { it.isNotBlank() } ?: resolvedOwnerEmail
            val createdAtMs = System.currentTimeMillis()
            val payload = GzipJsonBackupPayload(
                createdAtMs = createdAtMs,
                activeUser = activePref ?: workerPayloads.first().workerName,
                alwaysOpenDefaultAccount = prefs.getBoolean("always_open_default_account", false),
                defaultAccountName = prefs.getString("default_account_name", null)?.trim()?.takeIf { it.isNotBlank() },
                registeredUsers = workerPayloads.map { it.workerName },
                archivedWorkers = archivedList,
                workers = workerPayloads,
                ownerUserId = finalOwnerId,
                ownerEmail = finalOwnerEmail,
                usedEmployeeNumbers = com.example.util.EmployeeRegistryManager.readUsedNumbers(prefs).sorted(),
                nextEmployeeNumber = com.example.util.EmployeeRegistryManager.getNextCounterValue(prefs),
                companySettingsJson = com.example.util.CompanySettingsStore.load(prefs).toJson().toString(),
                individualWorkSchedulesJson = com.example.util.LocalWorkScheduleStore.exportJsonString(
                    prefs,
                    com.example.util.WorkScheduleScope.INDIVIDUAL
                ).takeIf { it.isNotBlank() },
                enterpriseWorkSchedulesJson = com.example.util.LocalWorkScheduleStore.exportJsonString(
                    prefs,
                    com.example.util.WorkScheduleScope.ENTERPRISE
                ).takeIf { it.isNotBlank() },
                individualWorkShiftsJson = com.example.util.LocalShiftStore.exportShiftsJson(
                    prefs,
                    com.example.util.WorkScheduleScope.INDIVIDUAL
                ).takeIf { it.isNotBlank() },
                enterpriseWorkShiftsJson = com.example.util.LocalShiftStore.exportShiftsJson(
                    prefs,
                    com.example.util.WorkScheduleScope.ENTERPRISE
                ).takeIf { it.isNotBlank() },
                individualShiftDistributionMode = com.example.util.LocalShiftStore.loadDistributionMode(
                    prefs,
                    com.example.util.WorkScheduleScope.INDIVIDUAL
                ).name,
                enterpriseShiftDistributionMode = com.example.util.LocalShiftStore.loadDistributionMode(
                    prefs,
                    com.example.util.WorkScheduleScope.ENTERPRISE
                ).name,
                individualShiftDistributionModeUpdatedAt = com.example.util.LocalShiftStore.loadDistributionModeUpdatedAt(
                    prefs,
                    com.example.util.WorkScheduleScope.INDIVIDUAL
                ),
                enterpriseShiftDistributionModeUpdatedAt = com.example.util.LocalShiftStore.loadDistributionModeUpdatedAt(
                    prefs,
                    com.example.util.WorkScheduleScope.ENTERPRISE
                )
            )
            val gzBytes = CompressedJsonBackupCodec.encodeToGzipBytes(payload)
            FileOutputStream(tempGzFile).use { fos ->
                fos.write(gzBytes)
                fos.fd.sync()
            }

            // V-015/V-016: Verify every worker's table counts and transaction amount sum, not just worker count.
            val verifyJson = CompressedJsonBackupCodec.decompressGzipFileToJson(tempGzFile)
            val verifiedPayload = CompressedJsonBackupCodec.decodeFromJson(verifyJson)
            if (!verifyBackupPayloadIntegrity(workerPayloads, verifiedPayload)) {
                Log.e(TAG_BACKUP_EXPORT, "Post-export GZIP JSON integrity check failed (counts or sums mismatch)")
                return null
            }

            if (outputGzFile.exists() && !outputGzFile.delete()) {
                return null
            }
            if (!tempGzFile.renameTo(outputGzFile)) {
                tempGzFile.copyTo(outputGzFile, overwrite = true)
                tempGzFile.delete()
            }

            val finalName = explicitDisplayName ?: outputGzFile.name
            BackupFileSummary(
                fileName = finalName,
                sizeBytes = outputGzFile.length(),
                createdAtMs = createdAtMs,
                isMultiWorker = true,
                workersCount = workerPayloads.size,
                operationsCount = totalOperations
            )
        } finally {
            tempGzFile.delete()
        }
    }

    /** V-015/V-016: Compares every table count and transaction amount sum between expected and decoded backup payloads. */
    internal fun verifyBackupPayloadIntegrity(
        expected: List<GzipJsonWorkerPayload>,
        actual: GzipJsonBackupPayload
    ): Boolean {
        if (actual.workers.size != expected.size) return false
        val actualByName = actual.workers.associateBy { it.workerName.trim().lowercase(Locale.US) }
        for (exp in expected) {
            val act = actualByName[exp.workerName.trim().lowercase(Locale.US)] ?: return false
            if (act.transactions.size != exp.transactions.size) return false
            if (act.salaryHistories.size != exp.salaryHistories.size) return false
            if (act.leaves.size != exp.leaves.size) return false
            if (act.pieceTypes.size != exp.pieceTypes.size) return false
            if (act.spendingHistories.size != exp.spendingHistories.size) return false
            if (act.accountClosures.size != exp.accountClosures.size) return false
            val expSum = exp.transactions.sumOf { it.amount }
            val actSum = act.transactions.sumOf { it.amount }
            if (kotlin.math.abs(expSum - actSum) > 0.01) return false
        }
        return true
    }

    private fun buildFullBackupZipInternal(
        context: Context,
        outputZipFile: File,
        explicitDisplayName: String? = null
    ): BackupFileSummary? {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val registeredSet = linkedMapOf<String, String>()
        (prefs.getStringSet("registered_users", emptySet()) ?: emptySet())
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .sorted()
            .forEach { registeredSet.putIfAbsent(it.lowercase(Locale.US), it) }
        val activePref = prefs.getString("active_user", null)?.trim()?.takeIf { it.isNotBlank() }
        if (activePref != null) {
            registeredSet.putIfAbsent(activePref.lowercase(Locale.US), activePref)
        }

        val workerKeys: List<String?> = if (registeredSet.isNotEmpty()) {
            registeredSet.values.toList()
        } else {
            val defaultDb = context.getDatabasePath(AppDatabase.getDatabaseNameForUser(null))
            if (defaultDb.exists()) listOf(null) else listOf(null)
        }

        val stagingDir = File(context.cacheDir, "backup_stage_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}")
        stagingDir.mkdirs()
        outputZipFile.parentFile?.mkdirs()
        val tempZipFile = File(outputZipFile.parentFile, "${outputZipFile.name}.tmp_${System.currentTimeMillis()}")

        try {
            Log.d(TAG_BACKUP_EXPORT, "buildFullBackupZipInternal start: workers=${workerKeys.size}")
            AppDatabase.checkpointAndCloseAll(context)

            val workerEntries = mutableListOf<BackupWorkerEntry>()
            val stagedDbFiles = mutableListOf<Pair<String, File>>()
            var totalOperations = 0

            workerKeys.forEachIndexed { idx, rawKey ->
                val stagedDb = File(stagingDir, "worker_$idx.db")
                val exported = AppDatabase.exportDatabaseSnapshotAtomic(context, rawKey, stagedDb)
                if (!exported || !stagedDb.exists()) {
                    Log.w(TAG_BACKUP_EXPORT, "Skipping worker '$rawKey': snapshot export returned false")
                    return@forEachIndexed
                }

                val preview = AppDatabase.readWorkerPreviewFromSqlite(stagedDb)
                val resolvedWorkerName = rawKey?.trim()?.takeIf { it.isNotBlank() }
                    ?: preview.employeeName?.trim()?.takeIf { it.isNotBlank() }
                    ?: "حساب_افتراضي"
                val safeSlug = resolvedWorkerName
                    .replace(Regex("[/\\\\:*?\"<>|\\s]+"), "_")
                    .take(40)
                    .ifBlank { "worker_$idx" }
                val zipDbEntryName = "workers/${idx}_${safeSlug}.db"
                val deletedDates = prefs.getStringSet("deleted_spending_dates_${rawKey ?: "default"}", emptySet())
                    ?.toList()
                    ?.sorted()
                    ?: emptyList()

                val workerOps = preview.transactionsCount +
                    preview.salaryHistoriesCount +
                    preview.leavesCount +
                    preview.pieceTypesCount
                totalOperations += workerOps

                workerEntries.add(
                    BackupWorkerEntry(
                        workerName = resolvedWorkerName,
                        dbEntryName = zipDbEntryName,
                        employeeName = preview.employeeName ?: resolvedWorkerName,
                        currency = preview.currency,
                        workMode = preview.workMode,
                        monthlySalary = preview.monthlySalary,
                        transactionsCount = preview.transactionsCount,
                        salaryHistoriesCount = preview.salaryHistoriesCount,
                        leavesCount = preview.leavesCount,
                        pieceTypesCount = preview.pieceTypesCount,
                        deletedSpendingDates = deletedDates
                    )
                )
                stagedDbFiles.add(zipDbEntryName to stagedDb)
            }

            if (workerEntries.isEmpty()) {
                Log.e(TAG_BACKUP_EXPORT, "buildFullBackupZipInternal aborted: 0 valid worker databases exported")
                return null
            }

            val createdAtMs = System.currentTimeMillis()
            val manifestJson = JSONObject().apply {
                put("format", BACKUP_FORMAT_V1)
                put("version", 1)
                put("createdAtMs", createdAtMs)
                put("appVersion", BuildConfig.VERSION_NAME)
                put("activeUser", activePref ?: workerEntries.first().workerName)
                put("alwaysOpenDefaultAccount", prefs.getBoolean("always_open_default_account", false))
                put("defaultAccountName", prefs.getString("default_account_name", "") ?: "")
                put("registeredUsers", JSONArray(workerEntries.map { it.workerName }))
                val workersArr = JSONArray()
                workerEntries.forEach { w ->
                    workersArr.put(
                        JSONObject().apply {
                            put("workerName", w.workerName)
                            put("dbEntryName", w.dbEntryName)
                            put("employeeName", w.employeeName)
                            put("currency", w.currency)
                            put("workMode", w.workMode)
                            put("monthlySalary", w.monthlySalary)
                            put("transactionsCount", w.transactionsCount)
                            put("salaryHistoriesCount", w.salaryHistoriesCount)
                            put("leavesCount", w.leavesCount)
                            put("pieceTypesCount", w.pieceTypesCount)
                            put("deletedSpendingDates", JSONArray(w.deletedSpendingDates))
                        }
                    )
                }
                put("workers", workersArr)
            }.toString(2)

            ZipOutputStream(BufferedOutputStream(FileOutputStream(tempZipFile))).use { zos ->
                zos.putNextEntry(ZipEntry(MANIFEST_FILE_NAME))
                zos.write(manifestJson.toByteArray(Charsets.UTF_8))
                zos.closeEntry()

                stagedDbFiles.forEach { (entryName, dbFile) ->
                    zos.putNextEntry(ZipEntry(entryName))
                    FileInputStream(dbFile).use { fis -> fis.copyTo(zos) }
                    zos.closeEntry()
                }
            }

            val verifyErr = verifyGeneratedZipArchive(context, tempZipFile, workerEntries.size)
            if (verifyErr != null) {
                Log.e(TAG_BACKUP_EXPORT, "Post-export ZIP verification failed: $verifyErr")
                return null
            }

            if (outputZipFile.exists() && !outputZipFile.delete()) {
                return null
            }
            if (!tempZipFile.renameTo(outputZipFile)) {
                tempZipFile.copyTo(outputZipFile, overwrite = true)
                tempZipFile.delete()
            }

            val finalName = explicitDisplayName ?: outputZipFile.name
            Log.d(
                TAG_BACKUP_EXPORT,
                "buildFullBackupZipInternal success: name=$finalName, size=${outputZipFile.length()}, workers=${workerEntries.size}, ops=$totalOperations"
            )
            return BackupFileSummary(
                fileName = finalName,
                sizeBytes = outputZipFile.length(),
                createdAtMs = createdAtMs,
                isMultiWorker = true,
                workersCount = workerEntries.size,
                operationsCount = totalOperations
            )
        } finally {
            tempZipFile.delete()
            stagingDir.deleteRecursively()
        }
    }

    private fun verifyGeneratedZipArchive(
        context: Context,
        zipFile: File,
        expectedWorkersCount: Int
    ): String? {
        if (!zipFile.exists() || zipFile.length() <= 0L) {
            return "ملف النسخة الاحتياطية الناتج فارغ."
        }
        val checkDir = File(
            context.cacheDir,
            "zip_out_verify_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
        )
        return try {
            val extracted = extractArchiveToDirectory(zipFile, checkDir)
            val manifestFile = extracted[MANIFEST_FILE_NAME]
                ?: return "ملف manifest.json مفقود في الأرشيف."
            val manifest = JSONObject(manifestFile.readText(Charsets.UTF_8))
            val workers = manifest.optJSONArray("workers")
                ?: return "قائمة العمال مفقودة في الأرشيف."
            if (workers.length() != expectedWorkersCount) {
                return "عدد العمال في الأرشيف غير مطابق ($expectedWorkersCount)."
            }
            for (i in 0 until workers.length()) {
                val entry = workers.optJSONObject(i)?.optString("dbEntryName", "").orEmpty()
                val dbFile = extracted[entry]
                    ?: return "ملف قاعدة بيانات العامل مفقود: $entry"
                val (valid, err) = AppDatabase.verifySqliteFileIntegrity(dbFile)
                if (!valid) {
                    return err ?: "فشل التحقق من سلامة SQLite للملف $entry"
                }
            }
            null
        } catch (t: Throwable) {
            t.localizedMessage ?: "تعذر التحقق من سلامة ملف ZIP"
        } finally {
            checkDir.deleteRecursively()
        }
    }

    fun inspectBackupFromUri(
        context: Context,
        uri: Uri,
        password: String? = null
    ): Pair<InspectedBackup?, String?> {
        return try {
            var displayName = queryDisplayName(context, uri)
            if (displayName.isBlank()) {
                displayName = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "ملف_خارجي"
            }

            if (uri.scheme.equals("file", ignoreCase = true)) {
                val path = uri.path
                if (!path.isNullOrBlank()) {
                    val directFile = File(path)
                    if (!directFile.exists()) {
                        return null to AppErrorFormatter.withCode("الملف (${directFile.name}) غير موجود على الجهاز.", "RESTORE-FILE-MISSING")
                    }
                    if (directFile.canRead()) {
                        return inspectBackupFromFile(context, directFile, password)
                    }
                }
            }

            inspectBackupFromStream(
                context = context,
                streamProvider = { context.contentResolver.openInputStream(uri) },
                sourceName = displayName,
                password = password
            )
        } catch (se: SecurityException) {
            Log.e(TAG_BACKUP_RESTORE, "SecurityException inspecting URI $uri", se)
            null to AppErrorFormatter.withCode(
                "⚠️ لا يملك التطبيق صلاحية قراءة الملف من هذا المسار مباشرة. يرجى اختيار الملف من (التنزيلات) أو (مدير الملفات الرسمي للنظام).",
                "RESTORE-URI-PERM"
            )
        } catch (t: Throwable) {
            Log.e(TAG_BACKUP_RESTORE, "Unexpected error inspecting URI $uri", t)
            null to AppErrorFormatter.withCode(
                "❌ تعذر فتح الملف المختار: ${t.localizedMessage ?: "خطأ غير متوقع"}",
                AppErrorFormatter.exceptionCode("RESTORE-URI", t)
            )
        }
    }

    fun inspectBackupFromFile(
        context: Context,
        file: File,
        password: String? = null
    ): Pair<InspectedBackup?, String?> {
        if (!file.exists()) {
            return null to AppErrorFormatter.withCode("الملف (${file.name}) غير موجود على الجهاز.", "RESTORE-FILE-MISSING")
        }
        return inspectBackupFromStream(
            context = context,
            streamProvider = { FileInputStream(file) },
            sourceName = file.name,
            password = password
        )
    }

    /**
     * Reads [streamProvider] ONLY ONCE into a temporary cache file, then validates magic bytes,
     * SWBK1 decryption (if encrypted), archive structure (if ZIP), JSON legacy format, or SQLite integrity
     * before returning [InspectedBackup].
     */
    fun inspectBackupFromStream(
        context: Context,
        streamProvider: () -> InputStream?,
        sourceName: String,
        password: String? = null
    ): Pair<InspectedBackup?, String?> {
        Log.d(TAG_BACKUP_RESTORE, "inspectBackupFromStream start: source=$sourceName")
        val tempFile = File(
            context.cacheDir,
            "temp_restore_inspect_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}.bin"
        )
        try {
            val rawStream = try {
                streamProvider()
            } catch (se: SecurityException) {
                Log.e(TAG_BACKUP_RESTORE, "SecurityException opening stream for $sourceName", se)
                return null to AppErrorFormatter.withCode(
                    "⚠️ لا يملك التطبيق صلاحية قراءة الملف ($sourceName). يرجى اختياره عبر مدير الملفات أو التنزيلات.",
                    "RESTORE-STREAM-PERM"
                )
            } catch (fnf: java.io.FileNotFoundException) {
                Log.e(TAG_BACKUP_RESTORE, "FileNotFoundException opening stream for $sourceName", fnf)
                return null to AppErrorFormatter.withCode("الملف ($sourceName) غير موجود أو تم نقله من مساره.", "RESTORE-FILE-NOT-FOUND")
            }
            if (rawStream == null) {
                Log.e(TAG_BACKUP_RESTORE, "inspectBackupFromStream failed: InputStream is null for $sourceName")
                return null to AppErrorFormatter.withCode(
                    "تعذر قراءة الملف ($sourceName). قد لا يملك التطبيق صلاحية فتحه من هذا المسار.",
                    "RESTORE-STREAM-NULL"
                )
            }
            rawStream.use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }

            val sizeBytes = tempFile.length()
            if (sizeBytes <= 0L) {
                tempFile.delete()
                Log.e(TAG_BACKUP_RESTORE, "inspectBackupFromStream rejected empty file: $sourceName")
                return null to AppErrorFormatter.withCode("الملف المختار ($sourceName) فارغ (0 بايت).", "RESTORE-EMPTY-FILE")
            }

            val header = ByteArray(16)
            val headerLen = FileInputStream(tempFile).use { it.read(header) }
            if (BackupCrypto.isEncryptedHeader(header, headerLen)) {
                val cleanPw = password?.takeIf { it.isNotEmpty() }
                if (cleanPw == null) {
                    tempFile.delete()
                    return null to AppErrorFormatter.withCode(
                        "هذه النسخة الاحتياطية مشفّرة بكلمة مرور. يرجى إدخال كلمة المرور لفك التشفير والاستعادة.",
                        "RESTORE-PASSWORD-REQUIRED"
                    )
                }
                val decryptedFile = File(
                    context.cacheDir,
                    "temp_restore_dec_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}.bin"
                )
                val pwChars = cleanPw.toCharArray()
                try {
                    BackupCrypto.decryptFile(tempFile, decryptedFile, pwChars)
                } catch (_: BackupWrongPasswordException) {
                    decryptedFile.delete()
                    tempFile.delete()
                    return null to AppErrorFormatter.withCode(
                        "كلمة المرور غير صحيحة أو أن ملف النسخة الاحتياطية تعرّض للتعديل.",
                        "RESTORE-PASSWORD-INVALID"
                    )
                } catch (e: IllegalArgumentException) {
                    decryptedFile.delete()
                    tempFile.delete()
                    return null to AppErrorFormatter.withCode(
                        e.message ?: "ملف النسخة الاحتياطية المشفّرة تالف.",
                        "RESTORE-ENC-CORRUPT"
                    )
                } finally {
                    pwChars.fill('\u0000')
                }
                tempFile.delete()
                return try {
                    inspectBackupFromStream(
                        context = context,
                        streamProvider = { FileInputStream(decryptedFile) },
                        sourceName = sourceName.removeSuffix(".swbk"),
                        password = null
                    )
                } finally {
                    decryptedFile.delete()
                }
            }
            val isGzip = CompressedJsonBackupCodec.isGzipHeader(header, headerLen)
            val isZip = headerLen >= 4 &&
                header[0] == 0x50.toByte() &&
                header[1] == 0x4B.toByte() &&
                header[2] == 0x03.toByte() &&
                header[3] == 0x04.toByte()
            val expectedSqlite = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
            val isSqlite = headerLen >= 16 && header.contentEquals(expectedSqlite)

            if (isGzip) {
                return inspectMultiWorkerGzipJson(tempFile, sourceName, sizeBytes)
            }
            if (isZip) {
                return inspectMultiWorkerZip(context, tempFile, sourceName, sizeBytes)
            }
            if (isSqlite) {
                val (valid, errMsg) = AppDatabase.verifySqliteFileIntegrity(tempFile)
                if (!valid) {
                    tempFile.delete()
                    Log.e(TAG_BACKUP_RESTORE, "inspectBackupFromStream rejected corrupt sqlite ($sourceName): $errMsg")
                    return null to AppErrorFormatter.withCode(errMsg ?: "ملف قاعدة البيانات تالف.", "RESTORE-SQLITE-CORRUPT")
                }
                val preview = AppDatabase.readWorkerPreviewFromSqlite(tempFile)
                val ops = preview.transactionsCount + preview.salaryHistoriesCount + preview.leavesCount + preview.pieceTypesCount
                Log.d(
                    TAG_BACKUP_RESTORE,
                    "inspectBackupFromStream verified legacy SQLite: source=$sourceName, worker=${preview.employeeName}, ops=$ops, size=$sizeBytes"
                )
                return InspectedBackup.SingleSqliteBackup(
                    tempFile = tempFile,
                    displayName = sourceName,
                    sizeBytes = sizeBytes,
                    detectedWorkerName = preview.employeeName,
                    currency = preview.currency,
                    monthlySalary = preview.monthlySalary,
                    transactionsCount = preview.transactionsCount,
                    operationsCount = ops,
                    salaryHistoriesCount = preview.salaryHistoriesCount,
                    leavesCount = preview.leavesCount,
                    pieceTypesCount = preview.pieceTypesCount,
                    workMode = preview.workMode
                ) to null
            }

            if (sizeBytes <= 25L * 1024L * 1024L && isLikelyJsonFile(tempFile)) {
                val jsonRes = inspectLegacyOrV2JsonFile(tempFile, sourceName, sizeBytes)
                if (jsonRes.first != null) {
                    return jsonRes
                }
            }

            tempFile.delete()
            Log.e(TAG_BACKUP_RESTORE, "inspectBackupFromStream rejected unknown format: $sourceName (size=$sizeBytes)")
            return null to AppErrorFormatter.withCode(
                "الملف المختار ($sourceName) ليس نسخة احتياطية صالحة للتطبيق (.json.gz أو .json أو .zip أو .db).",
                "RESTORE-BAD-FORMAT"
            )
        } catch (t: Throwable) {
            tempFile.delete()
            Log.e(TAG_BACKUP_RESTORE, "inspectBackupFromStream failed for $sourceName: ${t.message}", t)
            return null to AppErrorFormatter.withCode(
                "فشلت قراءة أو فحص ملف النسخة الاحتياطية: ${t.localizedMessage ?: "ملف غير صالح"}",
                AppErrorFormatter.exceptionCode("RESTORE-INSPECT", t)
            )
        }
    }

    private fun inspectMultiWorkerGzipJson(
        tempGzFile: File,
        sourceName: String,
        sizeBytes: Long
    ): Pair<InspectedBackup?, String?> {
        return try {
            val jsonText = CompressedJsonBackupCodec.decompressGzipFileToJson(tempGzFile)
            buildInspectedGzipBackup(tempGzFile, sourceName, sizeBytes, jsonText)
        } catch (t: Throwable) {
            tempGzFile.delete()
            Log.e(TAG_BACKUP_RESTORE, "inspectMultiWorkerGzipJson failed for $sourceName: ${t.message}", t)
            null to AppErrorFormatter.withCode(
                "تعذر فك ضغط أو قراءة النسخة الاحتياطية (.json.gz): ${t.localizedMessage ?: "ملف تالف"}",
                AppErrorFormatter.exceptionCode("RESTORE-GZIP", t)
            )
        }
    }

    private fun buildInspectedGzipBackup(
        tempFile: File,
        sourceName: String,
        sizeBytes: Long,
        jsonText: String
    ): Pair<InspectedBackup?, String?> {
        val payload = CompressedJsonBackupCodec.decodeFromJson(jsonText)
        val entries = payload.workers.map { w ->
            BackupWorkerEntry(
                workerName = w.workerName,
                dbEntryName = w.workerName,
                employeeName = w.employeeName,
                currency = w.settings.currency,
                workMode = w.settings.workMode,
                monthlySalary = w.settings.monthlySalary,
                transactionsCount = w.transactions.count { !it.isDeleted },
                salaryHistoriesCount = w.salaryHistories.count { !it.isDeleted },
                leavesCount = w.leaves.count { !it.isDeleted },
                pieceTypesCount = w.pieceTypes.count { !it.isDeleted },
                deletedSpendingDates = w.deletedSpendingDates
            )
        }
        return InspectedBackup.MultiWorkerGzipJsonBackup(
            tempFile = tempFile,
            displayName = sourceName,
            sizeBytes = sizeBytes,
            payload = payload,
            workers = entries
        ) to null
    }

    private fun isLikelyJsonFile(file: File): Boolean {
        return try {
            val head = ByteArray(64)
            val len = FileInputStream(file).use { it.read(head) }
            if (len <= 0) return false
            val text = String(head, 0, len, Charsets.UTF_8).trimStart('\uFEFF', ' ', '\n', '\r', '\t')
            text.startsWith("{")
        } catch (_: Throwable) {
            false
        }
    }

    private fun inspectLegacyOrV2JsonFile(
        tempJsonFile: File,
        sourceName: String,
        sizeBytes: Long
    ): Pair<InspectedBackup?, String?> {
        return try {
            val text = tempJsonFile.readText(Charsets.UTF_8).trimStart('\uFEFF')
            val root = JSONObject(text)
            if (root.optString("format", "") == CompressedJsonBackupCodec.FORMAT_V2) {
                return buildInspectedGzipBackup(tempJsonFile, sourceName, sizeBytes, text)
            }
            val sObj = root.optJSONObject("settings")
                ?: return null to "ملف JSON لا يحتوي على بيانات الإعدادات."
            val workerName = sObj.optString("employeeName", "").trim().ifBlank { "حساب_افتراضي" }
            val currency = sObj.optString("currency", "ريال يمني").trim().ifBlank { "ريال يمني" }
            val monthlySalary = sObj.optDouble("monthlySalary", 0.0)
            val workMode = sObj.optString("workMode", "MONTHLY").trim().ifBlank { "MONTHLY" }
            val txCount = root.optJSONArray("transactions")?.length() ?: 0
            val ptCount = root.optJSONArray("pieceTypes")?.length() ?: 0
            val shCount = root.optJSONArray("salaryHistories")?.length() ?: 0
            val lvCount = root.optJSONArray("leaves")?.length() ?: 0
            val hasOwnerIdentity = listOf("ownerUserId", "ownerEmail", "owner_user_id", "owner_email")
                .any { key -> root.optString(key, "").trim().isNotBlank() }
            InspectedBackup.LegacyJsonBackup(
                tempFile = tempJsonFile,
                displayName = sourceName,
                sizeBytes = sizeBytes,
                detectedWorkerName = workerName,
                currency = currency,
                monthlySalary = monthlySalary,
                transactionsCount = txCount,
                pieceTypesCount = ptCount,
                salaryHistoriesCount = shCount,
                leavesCount = lvCount,
                workMode = workMode,
                hasEmbeddedOwnerIdentity = hasOwnerIdentity
            ) to null
        } catch (t: Throwable) {
            Log.w(TAG_BACKUP_RESTORE, "Failed parsing candidate JSON $sourceName: ${t.message}")
            null to "ملف JSON غير صالح للاستعادة."
        }
    }

    private fun extractArchiveToDirectory(archiveFile: File, destDir: File): Map<String, File> {
        val maxEntries = 500
        val maxTotalBytes = 100L * 1024L * 1024L // 100 MB
        val maxEntryBytes = 50L * 1024L * 1024L // 50 MB
        val maxRatio = 50L
        val archiveSize = archiveFile.length().coerceAtLeast(1L)

        fun copyBounded(input: java.io.InputStream, output: FileOutputStream, runningTotal: Long): Long {
            val buf = ByteArray(8192)
            var entryBytes = 0L
            var total = runningTotal
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                entryBytes += n
                total += n
                if (entryBytes > maxEntryBytes || total > maxTotalBytes ||
                    (archiveSize > 4096L && total > archiveSize * maxRatio)
                ) {
                    throw SecurityException("تم رفض الأرشيف المضغوط: الحجم بعد فك الضغط يتجاوز الحد الآمن.")
                }
                output.write(buf, 0, n)
            }
            return total
        }

        val extracted = linkedMapOf<String, File>()
        destDir.mkdirs()
        try {
            var entryCount = 0
            var totalBytes = 0L
            ZipFile(archiveFile).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val entry = entries.nextElement()
                    if (entry.isDirectory) continue
                    entryCount++
                    if (entryCount > maxEntries) {
                        throw SecurityException("تم رفض الأرشيف المضغوط: عدد الملفات الداخلية يتجاوز الحد الآمن ($maxEntries).")
                    }
                    val entryName = entry.name.replace('\\', '/').trimStart('/')
                    if (entryName.isBlank() || entryName.contains("..")) continue
                    val outFile = File(destDir, entryName)
                    val canonicalDest = destDir.canonicalPath
                    val canonicalOut = outFile.canonicalPath
                    if (!canonicalOut.startsWith(canonicalDest + File.separator)) continue
                    outFile.parentFile?.mkdirs()
                    BufferedInputStream(zip.getInputStream(entry)).use { input ->
                        FileOutputStream(outFile).use { output ->
                            totalBytes = copyBounded(input, output, totalBytes)
                            output.fd.sync()
                        }
                    }
                    extracted[entryName] = outFile
                }
            }
            return extracted
        } catch (se: SecurityException) {
            throw se
        } catch (t: Throwable) {
            Log.w(TAG_BACKUP_RESTORE, "ZipFile read failed (${t.message}), retrying via ZipInputStream")
            extracted.clear()
        }

        var entryCount = 0
        var totalBytes = 0L
        ZipInputStream(BufferedInputStream(FileInputStream(archiveFile))).use { zis ->
            var entry: ZipEntry? = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    entryCount++
                    if (entryCount > maxEntries) {
                        throw SecurityException("تم رفض الأرشيف المضغوط: عدد الملفات الداخلية يتجاوز الحد الآمن ($maxEntries).")
                    }
                    val entryName = entry.name.replace('\\', '/').trimStart('/')
                    if (entryName.isNotBlank() && !entryName.contains("..")) {
                        val outFile = File(destDir, entryName)
                        val canonicalDest = destDir.canonicalPath
                        val canonicalOut = outFile.canonicalPath
                        if (canonicalOut.startsWith(canonicalDest + File.separator)) {
                            outFile.parentFile?.mkdirs()
                            FileOutputStream(outFile).use { output ->
                                totalBytes = copyBounded(zis, output, totalBytes)
                                output.fd.sync()
                            }
                            extracted[entryName] = outFile
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return extracted
    }

    private fun inspectMultiWorkerZip(
        context: Context,
        tempZipFile: File,
        sourceName: String,
        sizeBytes: Long
    ): Pair<InspectedBackup?, String?> {
        val verifyDir = File(context.cacheDir, "zip_verify_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}")
        verifyDir.mkdirs()
        try {
            val extractedEntries = extractArchiveToDirectory(tempZipFile, verifyDir)
            val manifestFile = extractedEntries[MANIFEST_FILE_NAME]
            if (manifestFile == null) {
                tempZipFile.delete()
                Log.e(TAG_BACKUP_RESTORE, "ZIP missing manifest.json: $sourceName")
                return null to AppErrorFormatter.withCode(
                    "ملف الأرشيف ($sourceName) لا يحتوي على بيانات النسخة الاحتياطية (manifest.json).",
                    "RESTORE-ZIP-NO-MANIFEST"
                )
            }
            val manifestText = manifestFile.readText(Charsets.UTF_8)
            val manifest = JSONObject(manifestText)
            val format = manifest.optString("format", "")
            if (format != BACKUP_FORMAT_V1) {
                tempZipFile.delete()
                return null to AppErrorFormatter.withCode("صيغة النسخة الاحتياطية غير مدعومة ($format).", "RESTORE-ZIP-BAD-FMT")
            }

            val workersArray = manifest.optJSONArray("workers")
            if (workersArray == null || workersArray.length() == 0) {
                tempZipFile.delete()
                return null to AppErrorFormatter.withCode("النسخة الاحتياطية الشاملة لا تحتوي على أي حساب عامل.", "RESTORE-ZIP-EMPTY")
            }

            val parsedWorkers = mutableListOf<BackupWorkerEntry>()
            for (i in 0 until workersArray.length()) {
                val obj = workersArray.optJSONObject(i) ?: continue
                val workerName = obj.optString("workerName", "").trim()
                val dbEntryName = obj.optString("dbEntryName", "").trim().replace('\\', '/').trimStart('/')
                if (workerName.isBlank() || dbEntryName.isBlank() || dbEntryName.contains("..")) {
                    tempZipFile.delete()
                    return null to AppErrorFormatter.withCode(
                        "ملف النسخة الاحتياطية يحتوي على مسار غير آمن أو بيانات عامل ناقصة.",
                        "RESTORE-ZIP-BAD-ENTRY"
                    )
                }
                val extractedDb = extractedEntries[dbEntryName]
                if (extractedDb == null || !extractedDb.exists()) {
                    tempZipFile.delete()
                    return null to AppErrorFormatter.withCode(
                        "بيانات العامل ($workerName) مفقودة داخل ملف النسخة الاحتياطية.",
                        "RESTORE-ZIP-MISSING-DB"
                    )
                }

                val (validDb, dbErr) = AppDatabase.verifySqliteFileIntegrity(extractedDb)
                if (!validDb) {
                    tempZipFile.delete()
                    return null to AppErrorFormatter.withCode(
                        "قاعدة بيانات العامل ($workerName) تالفة داخل النسخة الاحتياطية: ${dbErr.orEmpty()}",
                        "RESTORE-ZIP-CORRUPT-DB"
                    )
                }
                val preview = AppDatabase.readWorkerPreviewFromSqlite(extractedDb)
                val deletedDates = mutableListOf<String>()
                val delArr = obj.optJSONArray("deletedSpendingDates")
                if (delArr != null) {
                    for (d in 0 until delArr.length()) {
                        delArr.optString(d).takeIf { it.isNotBlank() }?.let { deletedDates.add(it) }
                    }
                }
                parsedWorkers.add(
                    BackupWorkerEntry(
                        workerName = workerName,
                        dbEntryName = dbEntryName,
                        employeeName = obj.optString("employeeName", preview.employeeName ?: workerName),
                        currency = obj.optString("currency", preview.currency),
                        workMode = obj.optString("workMode", preview.workMode),
                        monthlySalary = obj.optDouble("monthlySalary", preview.monthlySalary),
                        transactionsCount = preview.transactionsCount,
                        salaryHistoriesCount = preview.salaryHistoriesCount,
                        leavesCount = preview.leavesCount,
                        pieceTypesCount = preview.pieceTypesCount,
                        deletedSpendingDates = deletedDates
                    )
                )
            }

            if (parsedWorkers.isEmpty()) {
                tempZipFile.delete()
                return null to AppErrorFormatter.withCode("لم يتم العثور على أي حساب عامل صالح داخل ملف النسخة الاحتياطية.", "RESTORE-ZIP-NO-WORKERS")
            }

            val regArr = manifest.optJSONArray("registeredUsers")
            val regUsers = mutableListOf<String>()
            if (regArr != null) {
                for (r in 0 until regArr.length()) {
                    regArr.optString(r).trim().takeIf { it.isNotBlank() }?.let { regUsers.add(it) }
                }
            }
            if (regUsers.isEmpty()) {
                regUsers.addAll(parsedWorkers.map { it.workerName })
            }

            val activeUser = manifest.optString("activeUser", "").trim().takeIf { it.isNotBlank() }
            val alwaysOpen = manifest.optBoolean("alwaysOpenDefaultAccount", false)
            val defaultAcc = manifest.optString("defaultAccountName", "").trim().takeIf { it.isNotBlank() }
            val createdAtMs = manifest.optLong("createdAtMs", tempZipFile.lastModified())

            Log.d(
                TAG_BACKUP_RESTORE,
                "inspectMultiWorkerZip verified: source=$sourceName, workers=${parsedWorkers.size}, active=$activeUser, size=$sizeBytes"
            )
            return InspectedBackup.MultiWorkerZipBackup(
                tempFile = tempZipFile,
                displayName = sourceName,
                sizeBytes = sizeBytes,
                createdAtMs = createdAtMs,
                activeUser = activeUser,
                registeredUsers = regUsers,
                alwaysOpenDefaultAccount = alwaysOpen,
                defaultAccountName = defaultAcc,
                workers = parsedWorkers
            ) to null
        } catch (t: Throwable) {
            tempZipFile.delete()
            Log.e(TAG_BACKUP_RESTORE, "inspectMultiWorkerZip failed for $sourceName: ${t.message}", t)
            return null to AppErrorFormatter.withCode(
                "تعذر قراءة أرشيف النسخة الاحتياطية (.zip): ${t.localizedMessage ?: "ملف تالف"}",
                AppErrorFormatter.exceptionCode("RESTORE-ZIP", t)
            )
        } finally {
            verifyDir.deleteRecursively()
        }
    }

    fun cleanupInspectedBackup(inspected: InspectedBackup?) {
        try {
            inspected?.tempFile?.let {
                if (it.exists()) it.delete()
            }
        } catch (_: Throwable) {
        }
    }

    private data class LiveWorkerSnapshot(
        val settings: SalarySettings?,
        val transactions: List<Transaction>,
        val salaryHistories: List<SalaryHistory>,
        val leaves: List<LeaveRecord>,
        val pieceTypes: List<PieceType>,
        val currencies: List<CurrencyItem>,
        val spendingHistories: List<SpendingHistory> = emptyList(),
        val accountClosures: List<com.example.util.AccountClosure> = emptyList()
    )

    private suspend fun captureLiveWorkerSnapshot(
        context: Context,
        workerName: String
    ): LiveWorkerSnapshot? {
        val dbName = AppDatabase.getDatabaseNameForUser(workerName)
        if (!context.getDatabasePath(dbName).exists()) return null
        return try {
            val db = AppDatabase.getDatabaseForUser(context, workerName)
            LiveWorkerSnapshot(
                settings = db.salaryDao().getSalarySettingsDirect(),
                transactions = db.transactionDao().getAllTransactionsIncludingDeletedDirect(),
                salaryHistories = db.salaryHistoryDao().getAllSalaryHistoriesIncludingDeletedDirect(),
                leaves = db.leaveDao().getAllLeavesIncludingDeletedDirect(),
                pieceTypes = db.pieceTypeDao().getAllPieceTypesIncludingDeletedDirect(),
                currencies = db.currencyDao().getAllCurrenciesDirect(),
                spendingHistories = db.spendingHistoryDao().getAllSpendingHistoriesIncludingDeletedDirect(),
                accountClosures = db.accountClosureDao().getAllClosuresDirect()
                    .map { com.example.util.AccountClosure.fromEntity(it) }
            )
        } catch (t: Throwable) {
            // V-017: Never drop a live worker silently during backup/restore snapshot capture.
            Log.e(TAG_BACKUP_RESTORE, "captureLiveWorkerSnapshot failed for '$workerName': ${t.message}", t)
            throw IllegalStateException("تعذر قراءة بيانات العامل ($workerName) قبل الاستعادة: ${t.localizedMessage ?: "خطأ في قاعدة البيانات"}", t)
        }
    }

    private suspend fun mergeLiveSnapshotIntoRestoredDb(
        roomDb: AppDatabase,
        live: LiveWorkerSnapshot?,
        backupCreatedAtMs: Long
    ) {
        if (live == null) return

        live.accountClosures.forEach { cl ->
            roomDb.accountClosureDao().insertIfAbsent(cl.toEntity())
        }

        val restoredSettings = roomDb.salaryDao().getSalarySettingsDirect()
        if (live.settings != null && (restoredSettings == null || live.settings.updatedAt > restoredSettings.updatedAt)) {
            roomDb.salaryDao().insertOrUpdateSalarySettings(live.settings)
        }

        val existingCurIds = roomDb.currencyDao().getAllCurrenciesDirect().map { it.id }.toSet()
        live.currencies.filter { !existingCurIds.contains(it.id) }.forEach { cur ->
            roomDb.currencyDao().insertCurrency(cur)
        }

        val txDao = roomDb.transactionDao()
        live.transactions.forEach { liveTx ->
            val restoredTx = txDao.getTransactionByClientUuid(liveTx.clientUuid)
            val shouldKeepLive = when {
                restoredTx != null -> liveTx.updatedAt > restoredTx.updatedAt || (liveTx.isDeleted && liveTx.updatedAt >= restoredTx.updatedAt)
                else -> liveTx.isDeleted || backupCreatedAtMs <= 0L || liveTx.updatedAt > backupCreatedAtMs
            }
            if (shouldKeepLive) {
                txDao.insertTransaction(liveTx.copy(id = restoredTx?.id ?: 0))
            }
        }

        val shDao = roomDb.salaryHistoryDao()
        live.salaryHistories.forEach { liveSh ->
            val restoredSh = shDao.getSalaryHistoryByClientUuid(liveSh.clientUuid)
            val shouldKeepLive = when {
                restoredSh != null -> liveSh.updatedAt > restoredSh.updatedAt || (liveSh.isDeleted && liveSh.updatedAt >= restoredSh.updatedAt)
                else -> liveSh.isDeleted || backupCreatedAtMs <= 0L || liveSh.updatedAt > backupCreatedAtMs
            }
            if (shouldKeepLive) {
                shDao.insertSalaryHistory(liveSh.copy(id = restoredSh?.id ?: 0))
            }
        }

        val sphDao = roomDb.spendingHistoryDao()
        live.spendingHistories.forEach { liveSph ->
            val restoredSph = sphDao.getSpendingHistoryByClientUuid(liveSph.clientUuid)
            val shouldKeepLive = when {
                restoredSph != null -> liveSph.updatedAt > restoredSph.updatedAt || (liveSph.isDeleted && liveSph.updatedAt >= restoredSph.updatedAt)
                else -> liveSph.isDeleted || backupCreatedAtMs <= 0L || liveSph.updatedAt > backupCreatedAtMs
            }
            if (shouldKeepLive) {
                sphDao.insertSpendingHistory(liveSph.copy(id = restoredSph?.id ?: 0))
            }
        }

        val lvDao = roomDb.leaveDao()
        live.leaves.forEach { liveLv ->
            val restoredLv = lvDao.getLeaveByClientUuid(liveLv.clientUuid)
            val shouldKeepLive = when {
                restoredLv != null -> liveLv.updatedAt > restoredLv.updatedAt || (liveLv.isDeleted && liveLv.updatedAt >= restoredLv.updatedAt)
                else -> liveLv.isDeleted || backupCreatedAtMs <= 0L || liveLv.updatedAt > backupCreatedAtMs
            }
            if (shouldKeepLive) {
                lvDao.insertLeave(liveLv.copy(id = restoredLv?.id ?: 0))
            }
        }

        val ptDao = roomDb.pieceTypeDao()
        live.pieceTypes.forEach { livePt ->
            val restoredPt = ptDao.getPieceTypeByClientUuid(livePt.clientUuid)
            val shouldKeepLive = when {
                restoredPt != null -> livePt.updatedAt > restoredPt.updatedAt || (livePt.isDeleted && livePt.updatedAt >= restoredPt.updatedAt)
                else -> livePt.isDeleted || backupCreatedAtMs <= 0L || livePt.updatedAt > backupCreatedAtMs
            }
            if (shouldKeepLive) {
                ptDao.insertPieceType(livePt.copy(id = restoredPt?.id ?: 0))
            }
        }
    }

    suspend fun executeRestore(
        context: Context,
        inspected: InspectedBackup,
        selectedWorkers: Set<String>? = null,
        fallbackActiveUser: String? = null,
        mergeWithExisting: Boolean = true,
        expectedOwnerUserId: String? = null,
        expectedOwnerEmail: String? = null,
        allowedOwnerUserIds: Set<String> = emptySet()
    ): RestoreOutcome {
        if (!operationInProgress.compareAndSet(false, true)) {
            Log.w(TAG_BACKUP_RESTORE, "executeRestore rejected: concurrent restore/backup already running")
            return RestoreOutcome.Error(
                AppErrorFormatter.withCode(
                    "توجد عملية نسخ احتياطي أو استعادة أخرى قيد التنفيذ بالفعل، يرجى الانتظار حتى تكتمل.",
                    "RESTORE-BUSY"
                )
            )
        }

        val rollbackDir = File(context.cacheDir, "restore_rollback_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}")
        val extractDir = File(context.cacheDir, "restore_extract_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}")
        rollbackDir.mkdirs()
        extractDir.mkdirs()

        return try {
            operationMutex.withLock {
                val (activeOwnerId, activeOwnerEmail) = resolveActiveCloudOwner(context)
                val requiredOwnerId = expectedOwnerUserId?.trim()?.takeIf { it.isNotBlank() } ?: activeOwnerId
                val requiredOwnerEmail = expectedOwnerEmail?.trim()?.lowercase(Locale.US)
                    ?.takeIf { it.isNotBlank() && !com.example.sync.SupabaseClient.isSyntheticPhoneEmail(it) }
                    ?: activeOwnerEmail

                if (requiredOwnerId != null) {
                    if (inspected !is InspectedBackup.MultiWorkerGzipJsonBackup) {
                        Log.w(TAG_BACKUP_RESTORE, "executeRestore rejected non-owned backup format for authenticated user $requiredOwnerId")
                        return@withLock RestoreOutcome.Error(
                            AppErrorFormatter.withCode(
                                "تم رفض استعادة هذه النسخة لعدم احتوائها على هوية مالك موثوقة مطابقة لحسابك الحالي.",
                                "RESTORE-OWNER-MISSING"
                            )
                        )
                    }
                    val payloadOwner = inspected.payload.ownerUserId?.trim()
                    if (payloadOwner.isNullOrBlank()) {
                        Log.w(TAG_BACKUP_RESTORE, "executeRestore rejected backup missing ownerUserId for user $requiredOwnerId")
                        return@withLock RestoreOutcome.Error(
                            AppErrorFormatter.withCode(
                                "تم رفض استعادة هذه النسخة لعدم احتوائها على هوية مالك موثوقة مطابقة لحسابك الحالي.",
                                "RESTORE-OWNER-MISSING"
                            )
                        )
                    }
                    val knownLinkedIds = com.example.sync.SyncManager.getKnownLinkedAuthUserIds(context)
                    val canonicalBackupOwner = com.example.sync.SyncManager.resolveCloudBackupOwnerId(context, requiredOwnerId)
                    val acceptedOwnerIds = (listOf(requiredOwnerId, canonicalBackupOwner) + knownLinkedIds + allowedOwnerUserIds)
                        .map { it.trim().lowercase(Locale.US) }
                        .filter { it.isNotBlank() }
                        .toSet()
                    if (!acceptedOwnerIds.contains(payloadOwner.lowercase(Locale.US))) {
                        Log.w(TAG_BACKUP_RESTORE, "executeRestore rejected foreign backup owner=$payloadOwner for currentUser=$requiredOwnerId (accepted=$acceptedOwnerIds)")
                        return@withLock RestoreOutcome.Error(
                            AppErrorFormatter.withCode(
                                "تم رفض استعادة هذه النسخة لأنها تعود لحساب مستخدم آخر ولا تطابق حسابك الحالي.",
                                "RESTORE-OWNER-MISMATCH"
                            )
                        )
                    }
                    val payloadEmail = inspected.payload.ownerEmail?.trim()?.lowercase(Locale.US)
                        ?.takeIf { it.isNotBlank() && !com.example.sync.SupabaseClient.isSyntheticPhoneEmail(it) }
                    if (requiredOwnerEmail != null && payloadEmail != null && payloadEmail != requiredOwnerEmail) {
                        Log.w(TAG_BACKUP_RESTORE, "executeRestore rejected ownerEmail mismatch ($payloadEmail != $requiredOwnerEmail)")
                        return@withLock RestoreOutcome.Error(
                            AppErrorFormatter.withCode(
                                "تم رفض استعادة هذه النسخة لأن البريد الإلكتروني للمالك لا يطابق حسابك الحالي.",
                                "RESTORE-OWNER-MISMATCH"
                            )
                        )
                    }
                } else if (inspected is InspectedBackup.MultiWorkerGzipJsonBackup &&
                    !inspected.payload.ownerUserId.isNullOrBlank()
                ) {
                    Log.w(TAG_BACKUP_RESTORE, "executeRestore rejected cloud-owned backup (${inspected.payload.ownerUserId}) while no authenticated owner is active")
                    return@withLock RestoreOutcome.Error(
                        AppErrorFormatter.withCode(
                            "هذه النسخة مرتبطة بحساب سحابي. يرجى تسجيل الدخول بنفس الحساب أولاً للتحقق من هوية المالك قبل الاستعادة.",
                            "RESTORE-OWNER-AUTH-REQUIRED"
                        )
                    )
                }

                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val prevRegisteredUsers = prefs.getStringSet("registered_users", emptySet())?.toSet() ?: emptySet()
                val prevActiveUser = prefs.getString("active_user", null)
                val prevAlwaysOpen = prefs.getBoolean("always_open_default_account", false)
                val prevDefaultAcc = prefs.getString("default_account_name", null)
                val prevLegacyOwner = prefs.getString("legacy_db_owner", null)
                val prevDeletedDates = mutableMapOf<String, Set<String>>()
                prefs.all.forEach { (k, v) ->
                    if (k.startsWith("deleted_spending_dates_") && v is Set<*>) {
                        prevDeletedDates[k] = v.filterIsInstance<String>().toSet()
                    }
                }

                // Capture live LWW snapshots before closing DBs if mergeWithExisting is enabled
                val liveSnapshotsByWorkerLower = linkedMapOf<String, LiveWorkerSnapshot>()
                if (mergeWithExisting) {
                    when (inspected) {
                        is InspectedBackup.SingleSqliteBackup -> {
                            val wName = inspected.detectedWorkerName?.trim()?.takeIf { it.isNotBlank() }
                                ?: fallbackActiveUser?.trim()?.takeIf { it.isNotBlank() }
                                ?: "حساب_افتراضي"
                            captureLiveWorkerSnapshot(context, wName)?.let {
                                liveSnapshotsByWorkerLower[wName.lowercase(Locale.US)] = it
                            }
                        }
                        is InspectedBackup.MultiWorkerZipBackup -> {
                            val targets = if (selectedWorkers.isNullOrEmpty()) {
                                inspected.workers
                            } else {
                                inspected.workers.filter { w ->
                                    selectedWorkers.any { sel -> sel.equals(w.workerName, ignoreCase = true) }
                                }
                            }
                            targets.forEach { w ->
                                captureLiveWorkerSnapshot(context, w.workerName)?.let {
                                    liveSnapshotsByWorkerLower[w.workerName.lowercase(Locale.US)] = it
                                }
                            }
                        }
                        is InspectedBackup.MultiWorkerGzipJsonBackup -> {
                            val targets = if (selectedWorkers.isNullOrEmpty()) {
                                inspected.payload.workers
                            } else {
                                inspected.payload.workers.filter { w ->
                                    selectedWorkers.any { sel -> sel.equals(w.workerName, ignoreCase = true) }
                                }
                            }
                            targets.forEach { w ->
                                captureLiveWorkerSnapshot(context, w.workerName)?.let {
                                    liveSnapshotsByWorkerLower[w.workerName.lowercase(Locale.US)] = it
                                }
                            }
                        }
                        is InspectedBackup.LegacyJsonBackup -> {
                            val wName = inspected.detectedWorkerName.trim().takeIf { it.isNotBlank() }
                                ?: fallbackActiveUser?.trim()?.takeIf { it.isNotBlank() }
                                ?: "حساب_افتراضي"
                            captureLiveWorkerSnapshot(context, wName)?.let {
                                liveSnapshotsByWorkerLower[wName.lowercase(Locale.US)] = it
                            }
                        }
                    }
                }

                // Snapshot existing worker databases before replacing anything
                val backedUpDbFiles = mutableMapOf<String, File>()
                val rollbackCandidateDbNames = linkedSetOf<String>()
                rollbackCandidateDbNames.add(AppDatabase.getDatabaseNameForUser(null))
                prevRegisteredUsers.forEach { rollbackCandidateDbNames.add(AppDatabase.getDatabaseNameForUser(it)) }
                if (!prevActiveUser.isNullOrBlank()) rollbackCandidateDbNames.add(AppDatabase.getDatabaseNameForUser(prevActiveUser))
                context.databaseList()
                    .filter { it == "salary_friend_database" || it.startsWith("salary_db_") }
                    .forEach { rollbackCandidateDbNames.add(it) }

                Log.d(TAG_BACKUP_RESTORE, "Checkpoint & closing all Room DBs before restore")
                AppDatabase.checkpointAndCloseAll(context)

                rollbackCandidateDbNames.forEach { dbName ->
                    val origDb = context.getDatabasePath(dbName)
                    if (origDb.exists()) {
                        val rb = File(rollbackDir, dbName)
                        AppDatabase.copyFileAtomic(origDb, rb, verifySqliteHeader = false)
                        backedUpDbFiles[dbName] = rb
                    }
                }

                val targetDbsTouched = linkedSetOf<String>()

                fun rollbackEverything(cause: Throwable?) {
                    Log.e(TAG_BACKUP_RESTORE, "Rollback started due to restore failure: ${cause?.message}", cause)
                    try {
                        AppDatabase.closeDatabase()
                        targetDbsTouched.forEach { dbName ->
                            val target = context.getDatabasePath(dbName)
                            AppDatabase.cleanupJournalSidecars(target)
                            if (!backedUpDbFiles.containsKey(dbName) && target.exists()) {
                                target.delete()
                            }
                        }
                        backedUpDbFiles.forEach { (dbName, rbFile) ->
                            val target = context.getDatabasePath(dbName)
                            AppDatabase.cleanupJournalSidecars(target)
                            if (rbFile.exists()) {
                                AppDatabase.copyFileAtomic(rbFile, target, verifySqliteHeader = false)
                            }
                        }
                        val rbEditor = prefs.edit()
                        if (prevRegisteredUsers.isNotEmpty()) {
                            rbEditor.putStringSet("registered_users", prevRegisteredUsers)
                        } else {
                            rbEditor.remove("registered_users")
                        }
                        if (prevActiveUser != null) rbEditor.putString("active_user", prevActiveUser) else rbEditor.remove("active_user")
                        rbEditor.putBoolean("always_open_default_account", prevAlwaysOpen)
                        if (prevDefaultAcc != null) rbEditor.putString("default_account_name", prevDefaultAcc) else rbEditor.remove("default_account_name")
                        if (prevLegacyOwner != null) rbEditor.putString("legacy_db_owner", prevLegacyOwner) else rbEditor.remove("legacy_db_owner")
                        prevDeletedDates.forEach { (k, v) -> rbEditor.putStringSet(k, v) }
                        rbEditor.commit()
                        Log.d(TAG_BACKUP_RESTORE, "Rollback completed cleanly")
                    } catch (rbEx: Exception) {
                        Log.e(TAG_BACKUP_RESTORE, "Rollback encountered secondary error: ${rbEx.message}", rbEx)
                    }
                }

                try {
                    when (inspected) {
                        is InspectedBackup.SingleSqliteBackup -> {
                            val targetWorkerName = inspected.detectedWorkerName?.trim()?.takeIf { it.isNotBlank() }
                                ?: fallbackActiveUser?.trim()?.takeIf { it.isNotBlank() }
                                ?: "حساب_افتراضي"
                            val stagedCopy = File(extractDir, "staged_single.db")
                            val stagedOk = AppDatabase.copyFileAtomic(inspected.tempFile, stagedCopy, verifySqliteHeader = true)
                            if (!stagedOk) {
                                throw IllegalStateException("تعذر تجهيز ملف قاعدة البيانات المؤقت للاستعادة.")
                            }
                            AppDatabase.normalizeTempSqliteJournalMode(stagedCopy)
                            val (stagedValid, stagedErr) = AppDatabase.verifySqliteFileIntegrity(stagedCopy)
                            if (!stagedValid) {
                                throw IllegalStateException("فشل التحقق من سلامة ملف قاعدة البيانات: ${stagedErr.orEmpty()}")
                            }

                            val dbName = AppDatabase.getDatabaseNameForUser(targetWorkerName)
                            targetDbsTouched.add(dbName)
                            val targetDbFile = context.getDatabasePath(dbName)
                            if (targetDbFile.exists() && !backedUpDbFiles.containsKey(dbName)) {
                                val rb = File(rollbackDir, dbName)
                                AppDatabase.copyFileAtomic(targetDbFile, rb, verifySqliteHeader = false)
                                backedUpDbFiles[dbName] = rb
                            }

                            AppDatabase.cleanupJournalSidecars(targetDbFile)
                            val copied = AppDatabase.copyFileAtomic(stagedCopy, targetDbFile, verifySqliteHeader = true)
                            if (!copied) {
                                throw IllegalStateException("فشل نسخ ملف قاعدة البيانات إلى مسار التطبيق.")
                            }
                            AppDatabase.cleanupJournalSidecars(targetDbFile)

                            testAfterCopyBeforeVerifyHook?.invoke()

                            // Open via Room cleanly (runs ALL_MIGRATIONS) and verify employeeName & readability
                            val roomDb = AppDatabase.getDatabaseForUser(context, targetWorkerName)
                            if (mergeWithExisting) {
                                mergeLiveSnapshotIntoRestoredDb(
                                    roomDb = roomDb,
                                    live = liveSnapshotsByWorkerLower[targetWorkerName.lowercase(Locale.US)],
                                    backupCreatedAtMs = inspected.tempFile.lastModified()
                                )
                            }
                            val loadedSettings = roomDb.salaryDao().getSalarySettingsDirect()
                            if (loadedSettings == null) {
                                roomDb.salaryDao().insertOrUpdateSalarySettings(SalarySettings(id = 1, employeeName = targetWorkerName))
                            } else if (loadedSettings.employeeName != targetWorkerName) {
                                roomDb.salaryDao().insertOrUpdateSalarySettings(loadedSettings.copy(employeeName = targetWorkerName))
                            }
                            if (roomDb.currencyDao().getCurrencyCount() == 0) {
                                roomDb.currencyDao().insertCurrencies(SalaryRepository.DEFAULT_CURRENCIES)
                            }
                            roomDb.currencyDao().getAllCurrenciesDirect()
                            val txCount = roomDb.transactionDao().getAllTransactionsDirect().count { !it.isDeleted }
                            val shCount = roomDb.salaryHistoryDao().getAllSalaryHistoriesDirect().count { !it.isDeleted }
                            val lvCount = roomDb.leaveDao().getAllLeavesDirect().count { !it.isDeleted }
                            val ptCount = roomDb.pieceTypeDao().getAllPieceTypesDirect().count { !it.isDeleted }
                            val totalOps = txCount + shCount + lvCount + ptCount

                            val mergedByLower = linkedMapOf<String, String>()
                            prevRegisteredUsers.map { it.trim() }.filter { it.isNotBlank() }
                                .forEach { mergedByLower[it.lowercase(Locale.US)] = it }
                            mergedByLower[targetWorkerName.lowercase(Locale.US)] = targetWorkerName

                            val editor = prefs.edit()
                                .putStringSet("registered_users", LinkedHashSet(mergedByLower.values))
                                .putString("active_user", targetWorkerName)
                            if (prefs.getString("legacy_db_owner", null).isNullOrBlank()) {
                                editor.putString("legacy_db_owner", targetWorkerName)
                            }
                            editor.commit()

                            Log.d(TAG_BACKUP_RESTORE, "Restored single worker DB '$targetWorkerName' (ops=$totalOps)")
                            RestoreOutcome.Success(
                                restoredWorkers = listOf(targetWorkerName),
                                activeWorker = targetWorkerName,
                                totalOperations = totalOps,
                                message = "✅ تم استعادة حساب العامل ($targetWorkerName) بنجاح ($totalOps عملية)!"
                            )
                        }

                        is InspectedBackup.MultiWorkerZipBackup -> {
                            val chosenEntries = if (selectedWorkers.isNullOrEmpty()) {
                                inspected.workers
                            } else {
                                inspected.workers.filter { w ->
                                    selectedWorkers.any { sel -> sel.equals(w.workerName, ignoreCase = true) }
                                }
                            }
                            if (chosenEntries.isEmpty()) {
                                throw IllegalArgumentException("لم يتم تحديد أي حساب عامل للاستعادة.")
                            }

                            val restoredNames = mutableListOf<String>()
                            var totalOps = 0
                            val deletedDatesUpdates = mutableMapOf<String, Set<String>>()

                            val extractedMap = extractArchiveToDirectory(inspected.tempFile, extractDir)
                            chosenEntries.forEach { worker ->
                                val normalizedKey = worker.dbEntryName.replace('\\', '/').trimStart('/')
                                val tempExtract = extractedMap[normalizedKey]
                                    ?: throw IllegalStateException("بيانات العامل (${worker.workerName}) غير موجودة في الأرشيف.")
                                AppDatabase.normalizeTempSqliteJournalMode(tempExtract)
                                val (entryValid, entryErr) = AppDatabase.verifySqliteFileIntegrity(tempExtract)
                                if (!entryValid) {
                                    throw IllegalStateException("قاعدة بيانات العامل (${worker.workerName}) غير سليمة: ${entryErr.orEmpty()}")
                                }

                                val dbName = AppDatabase.getDatabaseNameForUser(worker.workerName)
                                targetDbsTouched.add(dbName)
                                val targetDbFile = context.getDatabasePath(dbName)
                                if (targetDbFile.exists() && !backedUpDbFiles.containsKey(dbName)) {
                                    val rb = File(rollbackDir, dbName)
                                    AppDatabase.copyFileAtomic(targetDbFile, rb, verifySqliteHeader = false)
                                    backedUpDbFiles[dbName] = rb
                                }

                                AppDatabase.cleanupJournalSidecars(targetDbFile)
                                val copied = AppDatabase.copyFileAtomic(tempExtract, targetDbFile, verifySqliteHeader = true)
                                if (!copied) {
                                    throw IllegalStateException("تعذر كتابة قاعدة بيانات العامل (${worker.workerName}).")
                                }
                                AppDatabase.cleanupJournalSidecars(targetDbFile)

                                testAfterCopyBeforeVerifyHook?.invoke()

                                // Open via Room cleanly to run migrations & verify data integrity
                                val roomDb = AppDatabase.getDatabaseForUser(context, worker.workerName)
                                if (mergeWithExisting) {
                                    mergeLiveSnapshotIntoRestoredDb(
                                        roomDb = roomDb,
                                        live = liveSnapshotsByWorkerLower[worker.workerName.lowercase(Locale.US)],
                                        backupCreatedAtMs = inspected.createdAtMs
                                    )
                                }
                                val loadedSettings = roomDb.salaryDao().getSalarySettingsDirect()
                                if (loadedSettings == null) {
                                    roomDb.salaryDao().insertOrUpdateSalarySettings(SalarySettings(id = 1, employeeName = worker.workerName))
                                } else if (loadedSettings.employeeName != worker.workerName) {
                                    roomDb.salaryDao().insertOrUpdateSalarySettings(loadedSettings.copy(employeeName = worker.workerName))
                                }
                                if (roomDb.currencyDao().getCurrencyCount() == 0) {
                                    roomDb.currencyDao().insertCurrencies(SalaryRepository.DEFAULT_CURRENCIES)
                                }
                                roomDb.currencyDao().getAllCurrenciesDirect()
                                val txCount = roomDb.transactionDao().getAllTransactionsDirect().count { !it.isDeleted }
                                val shCount = roomDb.salaryHistoryDao().getAllSalaryHistoriesDirect().count { !it.isDeleted }
                                val lvCount = roomDb.leaveDao().getAllLeavesDirect().count { !it.isDeleted }
                                val ptCount = roomDb.pieceTypeDao().getAllPieceTypesDirect().count { !it.isDeleted }
                                totalOps += (txCount + shCount + lvCount + ptCount)
                                restoredNames.add(worker.workerName)

                                if (worker.deletedSpendingDates.isNotEmpty()) {
                                    deletedDatesUpdates["deleted_spending_dates_${worker.workerName}"] =
                                        worker.deletedSpendingDates.toSet()
                                }
                            }

                            val mergedByLower = linkedMapOf<String, String>()
                            prevRegisteredUsers.map { it.trim() }.filter { it.isNotBlank() }
                                .forEach { mergedByLower[it.lowercase(Locale.US)] = it }
                            restoredNames.forEach { w -> mergedByLower[w.lowercase(Locale.US)] = w }

                            val targetActive = inspected.activeUser
                                ?.takeIf { act -> restoredNames.any { it.equals(act, ignoreCase = true) } }
                                ?: restoredNames.first()

                            val editor = prefs.edit()
                                .putStringSet("registered_users", LinkedHashSet(mergedByLower.values))
                                .putString("active_user", targetActive)
                            if (selectedWorkers.isNullOrEmpty() && inspected.alwaysOpenDefaultAccount && !inspected.defaultAccountName.isNullOrBlank()) {
                                editor.putBoolean("always_open_default_account", true)
                                editor.putString("default_account_name", inspected.defaultAccountName)
                            }
                            if (prefs.getString("legacy_db_owner", null).isNullOrBlank()) {
                                editor.putString("legacy_db_owner", targetActive)
                            }
                            deletedDatesUpdates.forEach { (k, v) -> editor.putStringSet(k, v) }
                            editor.commit()

                            Log.d(
                                TAG_BACKUP_RESTORE,
                                "Restored multi-worker ZIP: workers=${restoredNames.size}, active=$targetActive, totalOps=$totalOps"
                            )
                            RestoreOutcome.Success(
                                restoredWorkers = restoredNames,
                                activeWorker = targetActive,
                                totalOperations = totalOps,
                                message = "✅ تم استعادة ${restoredNames.size} حسابات عمال و$totalOps عملية بنجاح!"
                            )
                        }

                        is InspectedBackup.MultiWorkerGzipJsonBackup -> {
                            val payload = inspected.payload
                            val chosenWorkers = if (selectedWorkers.isNullOrEmpty()) {
                                payload.workers
                            } else {
                                payload.workers.filter { w ->
                                    selectedWorkers.any { sel -> sel.equals(w.workerName, ignoreCase = true) }
                                }
                            }
                            if (chosenWorkers.isEmpty()) {
                                throw IllegalArgumentException("لم يتم تحديد أي حساب عامل للاستعادة.")
                            }

                            val restoredNames = mutableListOf<String>()
                            var totalOps = 0
                            val deletedDatesUpdates = mutableMapOf<String, Set<String>>()
                            val restoredArchived = mutableSetOf<String>()

                            chosenWorkers.forEach { w ->
                                val dbName = AppDatabase.getDatabaseNameForUser(w.workerName)
                                targetDbsTouched.add(dbName)
                                val targetDbFile = context.getDatabasePath(dbName)
                                if (targetDbFile.exists() && !backedUpDbFiles.containsKey(dbName)) {
                                    val rb = File(rollbackDir, dbName)
                                    AppDatabase.copyFileAtomic(targetDbFile, rb, verifySqliteHeader = false)
                                    backedUpDbFiles[dbName] = rb
                                }
                                if (!mergeWithExisting && targetDbFile.exists()) {
                                    AppDatabase.cleanupJournalSidecars(targetDbFile)
                                    targetDbFile.delete()
                                }

                                val roomDb = AppDatabase.getDatabaseForUser(context, w.workerName)
                                CompressedJsonBackupCodec.mergeWorkerIntoRoomDb(
                                    roomDb = roomDb,
                                    workerName = w.workerName,
                                    incomingSettings = w.settings,
                                    incomingCurrencies = w.currencies,
                                    incomingTransactions = w.transactions,
                                    incomingHistories = w.salaryHistories,
                                    incomingLeaves = w.leaves,
                                    incomingPieceTypes = w.pieceTypes,
                                    syncStateForRestored = "PENDING",
                                    incomingSpendingHistories = w.spendingHistories,
                                    incomingAccountClosures = w.accountClosures
                                )
                                if (mergeWithExisting) {
                                    mergeLiveSnapshotIntoRestoredDb(
                                        roomDb = roomDb,
                                        live = liveSnapshotsByWorkerLower[w.workerName.lowercase(Locale.US)],
                                        backupCreatedAtMs = payload.createdAtMs
                                    )
                                }
                                testAfterCopyBeforeVerifyHook?.invoke()

                                val finalOps = CompressedJsonBackupCodec.mergeWorkerIntoRoomDb(
                                    roomDb = roomDb,
                                    workerName = w.workerName,
                                    incomingSettings = null,
                                    incomingCurrencies = emptyList(),
                                    incomingTransactions = emptyList(),
                                    incomingHistories = emptyList(),
                                    incomingLeaves = emptyList(),
                                    incomingPieceTypes = emptyList(),
                                    syncStateForRestored = "PENDING"
                                )
                                totalOps += finalOps
                                restoredNames.add(w.workerName)
                                if (w.settings.employeeNumber >= com.example.util.EmployeeRegistryManager.FIRST_EMPLOYEE_NUMBER) {
                                    com.example.util.EmployeeRegistryManager.mergeExternalRegistryState(
                                        prefs = context.getSharedPreferences("salary_app_prefs", Context.MODE_PRIVATE),
                                        externalUsedNumbers = listOf(w.settings.employeeNumber),
                                        externalWorkerNumbers = mapOf(w.workerName to w.settings.employeeNumber)
                                    )
                                }

                                if (w.deletedSpendingDates.isNotEmpty()) {
                                    deletedDatesUpdates["deleted_spending_dates_${w.workerName}"] =
                                        w.deletedSpendingDates.toSet()
                                }
                                if (w.isArchived) {
                                    restoredArchived.add(w.workerName)
                                }
                                if (!w.shiftAbsenceSnapshotsJson.isNullOrBlank()) {
                                    com.example.util.LocalShiftSnapshotStore.restoreFromBackup(
                                        prefs = prefs,
                                        workerKey = w.workerName,
                                        rawJson = w.shiftAbsenceSnapshotsJson
                                    )
                                }
                                if (w.approvedReportDays.isNotEmpty()) {
                                    com.example.util.DailyReportApprovalStore.restoreApprovedDaysForWorker(
                                        prefs = prefs,
                                        workerKey = w.workerName,
                                        approvedDaysMs = w.approvedReportDays
                                    )
                                }
                            }

                            val mergedByLower = linkedMapOf<String, String>()
                            prevRegisteredUsers.map { it.trim() }.filter { it.isNotBlank() }
                                .forEach { mergedByLower[it.lowercase(Locale.US)] = it }
                            restoredNames.forEach { w -> mergedByLower[w.lowercase(Locale.US)] = w }

                            val targetActive = payload.activeUser
                                ?.takeIf { act -> restoredNames.any { it.equals(act, ignoreCase = true) } }
                                ?: restoredNames.first()

                            val existingArchived = (prefs.getStringSet("archived_workers", emptySet()) ?: emptySet())
                                .filterNot { existing ->
                                    chosenWorkers.any { it.workerName.equals(existing, ignoreCase = true) && !it.isArchived }
                                }
                                .toMutableSet()
                            existingArchived.addAll(restoredArchived)

                            val editor = prefs.edit()
                                .putStringSet("registered_users", LinkedHashSet(mergedByLower.values))
                                .putString("active_user", targetActive)
                                .putStringSet("archived_workers", existingArchived)
                            if (selectedWorkers.isNullOrEmpty() && payload.alwaysOpenDefaultAccount && !payload.defaultAccountName.isNullOrBlank()) {
                                editor.putBoolean("always_open_default_account", true)
                                editor.putString("default_account_name", payload.defaultAccountName)
                            }
                            if (prefs.getString("legacy_db_owner", null).isNullOrBlank()) {
                                editor.putString("legacy_db_owner", targetActive)
                            }
                            deletedDatesUpdates.forEach { (k, v) -> editor.putStringSet(k, v) }
                            editor.commit()
                            com.example.util.EmployeeRegistryManager.mergeExternalRegistryState(
                                prefs = prefs,
                                externalUsedNumbers = payload.usedEmployeeNumbers,
                                externalNextCounter = payload.nextEmployeeNumber
                            )
                            payload.companySettingsJson?.takeIf { it.isNotBlank() }?.let { raw ->
                                try {
                                    val restoredCompany = com.example.util.CompanySettings.fromJson(org.json.JSONObject(raw))
                                    val hasCompanyFields = restoredCompany.companyName.isNotBlank() ||
                                        restoredCompany.phone.isNotBlank() ||
                                        restoredCompany.address.isNotBlank() ||
                                        restoredCompany.email.isNotBlank() ||
                                        restoredCompany.notes.isNotBlank() ||
                                        restoredCompany.workSchedules.isNotEmpty()
                                    if (hasCompanyFields) {
                                        com.example.util.CompanySettingsStore.save(prefs, restoredCompany)
                                    }
                                } catch (_: Exception) {}
                            }
                            com.example.util.LocalWorkScheduleStore.restoreFromBackup(
                                prefs = prefs,
                                individualJson = payload.individualWorkSchedulesJson,
                                enterpriseJson = payload.enterpriseWorkSchedulesJson,
                                legacyCompanySettingsJson = payload.companySettingsJson
                            )
                            com.example.util.LocalShiftStore.restoreFromBackup(
                                prefs = prefs,
                                individualShiftsJson = payload.individualWorkShiftsJson,
                                enterpriseShiftsJson = payload.enterpriseWorkShiftsJson,
                                individualMode = payload.individualShiftDistributionMode,
                                enterpriseMode = payload.enterpriseShiftDistributionMode,
                                individualModeUpdatedAt = payload.individualShiftDistributionModeUpdatedAt,
                                enterpriseModeUpdatedAt = payload.enterpriseShiftDistributionModeUpdatedAt
                            )

                            Log.d(
                                TAG_BACKUP_RESTORE,
                                "Restored multi-worker GZIP JSON: workers=${restoredNames.size}, active=$targetActive, totalOps=$totalOps"
                            )
                            RestoreOutcome.Success(
                                restoredWorkers = restoredNames,
                                activeWorker = targetActive,
                                totalOperations = totalOps,
                                message = "✅ تم استعادة ${restoredNames.size} حسابات عمال و$totalOps عملية بنجاح (بدون تكرار)!"
                            )
                        }

                        is InspectedBackup.LegacyJsonBackup -> {
                            val targetWorkerName = inspected.detectedWorkerName.trim().takeIf { it.isNotBlank() }
                                ?: fallbackActiveUser?.trim()?.takeIf { it.isNotBlank() }
                                ?: "حساب_افتراضي"
                            val jsonText = inspected.tempFile.readText(Charsets.UTF_8).trimStart('\uFEFF')
                            val root = JSONObject(jsonText)
                            val sObj = root.optJSONObject("settings")
                                ?: throw IllegalStateException("ملف JSON لا يحتوي على بيانات الإعدادات.")

                            val localGlobalPrefs = com.example.util.AppPreferencesStore.load(context)
                            val backupRequestedLock = sObj.optBoolean("securityEnabled", false)
                            val deviceHadLock = context.getSharedPreferences("app_security_prefs", Context.MODE_PRIVATE)
                                .getBoolean("security_enabled", false)
                            val restoredSettings = SalarySettings(
                                id = 1,
                                monthlySalary = sObj.optDouble("monthlySalary", 150000.0),
                                startWorkDate = sObj.optLong("startWorkDate", System.currentTimeMillis()),
                                stopWorkDate = if (sObj.has("stopWorkDate") && !sObj.isNull("stopWorkDate")) sObj.optLong("stopWorkDate") else null,
                                currency = sObj.optString("currency", "ريال يمني").trim().ifBlank { "ريال يمني" },
                                standardSpendingAmount = sObj.optDouble("standardSpendingAmount", 2000.0),
                                priorAbsenceCount = sObj.optInt("priorAbsenceCount", 0),
                                priorSpendingsAmount = sObj.optDouble("priorSpendingsAmount", 0.0),
                                priorDrawsAmount = sObj.optDouble("priorDrawsAmount", 0.0),
                                dailyReminderEnabled = sObj.optBoolean("dailyReminderEnabled", true),
                                dailyReminderHour = sObj.optInt("dailyReminderHour", 5),
                                dailyReminderMinute = sObj.optInt("dailyReminderMinute", 0),
                                employeeName = targetWorkerName,
                                voiceEnabled = localGlobalPrefs.voiceEnabled,
                                openingBalance = sObj.optDouble("openingBalance", 0.0),
                                securityEnabled = false,
                                securityPin = "",
                                autoAddDailySpending = sObj.optBoolean("autoAddDailySpending", false),
                                isSpendingDeductedFromSalary = sObj.optBoolean("isSpendingDeductedFromSalary", true),
                                isWorkPaused = sObj.optBoolean("isWorkPaused", false),
                                themeMode = localGlobalPrefs.themeMode,
                                appLanguage = localGlobalPrefs.appLanguage,
                                workMode = sObj.optString("workMode", "MONTHLY").ifBlank { "MONTHLY" },
                                employeeNumber = sObj.optInt("employeeNumber", 0),
                                contactPhone = sObj.optString("contactPhone", ""),
                                contactEmail = sObj.optString("contactEmail", ""),
                                employeeNotes = sObj.optString("employeeNotes", "")
                            )

                            // V-009: Stage & parse all records in memory BEFORE touching the DB, then apply in ONE transaction.
                            val stagedCurrencies = mutableListOf<CurrencyItem>()
                            val curArr = root.optJSONArray("currencies")
                            if (curArr != null) {
                                for (i in 0 until curArr.length()) {
                                    val cObj = curArr.optJSONObject(i) ?: continue
                                    val cId = cObj.optString("id", "").trim()
                                    val cName = cObj.optString("name", "").trim()
                                    if (cId.isNotBlank() && cName.isNotBlank()) {
                                        stagedCurrencies.add(
                                            CurrencyItem(
                                                id = cId,
                                                name = cName,
                                                symbol = cObj.optString("symbol", cName.take(3)),
                                                flag = cObj.optString("flag", "💱"),
                                                isCustom = cObj.optBoolean("isCustom", true)
                                            )
                                        )
                                    }
                                }
                            }

                            val stagedTransactions = mutableListOf<Transaction>()
                            val txArr = root.optJSONArray("transactions")
                            if (txArr != null) {
                                for (i in 0 until txArr.length()) {
                                    val tObj = txArr.optJSONObject(i) ?: continue
                                    val txType = tObj.optString("type", "").trim()
                                    if (txType.isBlank()) continue
                                    val txUuid = tObj.optString("clientUuid", "").trim().ifBlank { UUID.randomUUID().toString() }
                                    stagedTransactions.add(
                                        Transaction(
                                            type = txType,
                                            amount = tObj.optDouble("amount", 0.0),
                                            timestamp = tObj.optLong("timestamp", System.currentTimeMillis()),
                                            voiceText = tObj.optString("voiceText", "").takeIf { it.isNotBlank() },
                                            pieceName = tObj.optString("pieceName", "").takeIf { it.isNotBlank() },
                                            pieceQuantity = tObj.optDouble("pieceQuantity", 0.0),
                                            pieceUnitPrice = tObj.optDouble("pieceUnitPrice", 0.0),
                                            clientUuid = txUuid,
                                            withSpending = tObj.optBoolean("withSpending", true),
                                            lockedClosureUuid = tObj.optString("lockedClosureUuid", "").trim().takeIf { it.isNotBlank() }
                                        )
                                    )
                                }
                            }

                            val stagedPieceTypes = mutableListOf<PieceType>()
                            val ptArr = root.optJSONArray("pieceTypes")
                            if (ptArr != null) {
                                for (i in 0 until ptArr.length()) {
                                    val pObj = ptArr.optJSONObject(i) ?: continue
                                    val pName = pObj.optString("name", "").trim()
                                    if (pName.isBlank()) continue
                                    val ptUuid = pObj.optString("clientUuid", "").trim().ifBlank { UUID.randomUUID().toString() }
                                    stagedPieceTypes.add(
                                        PieceType(
                                            name = pName,
                                            unitPrice = pObj.optDouble("unitPrice", 0.0),
                                            clientUuid = ptUuid
                                        )
                                    )
                                }
                            }

                            val dbName = AppDatabase.getDatabaseNameForUser(targetWorkerName)
                            targetDbsTouched.add(dbName)
                            val targetDbFile = context.getDatabasePath(dbName)
                            if (targetDbFile.exists() && !backedUpDbFiles.containsKey(dbName)) {
                                val rb = File(rollbackDir, dbName)
                                AppDatabase.copyFileAtomic(targetDbFile, rb, verifySqliteHeader = false)
                                backedUpDbFiles[dbName] = rb
                            }

                            val roomDb = AppDatabase.getDatabaseForUser(context, targetWorkerName)
                            roomDb.withTransaction {
                                roomDb.transactionDao().deleteAllTransactions()
                                roomDb.pieceTypeDao().deleteAllPieceTypes()
                                roomDb.salaryDao().insertOrUpdateSalarySettings(restoredSettings)
                                roomDb.currencyDao().insertCurrencies(SalaryRepository.DEFAULT_CURRENCIES)
                                stagedCurrencies.forEach { roomDb.currencyDao().insertCurrency(it) }
                                stagedTransactions.forEach { roomDb.transactionDao().insertTransaction(it) }
                                stagedPieceTypes.forEach { roomDb.pieceTypeDao().insertPieceType(it) }
                            }
                            val totalOps = stagedTransactions.size + stagedPieceTypes.size

                            testAfterCopyBeforeVerifyHook?.invoke()

                            if (mergeWithExisting) {
                                mergeLiveSnapshotIntoRestoredDb(
                                    roomDb = roomDb,
                                    live = liveSnapshotsByWorkerLower[targetWorkerName.lowercase(Locale.US)],
                                    backupCreatedAtMs = inspected.tempFile.lastModified()
                                )
                            }

                            val mergedByLower = linkedMapOf<String, String>()
                            prevRegisteredUsers.map { it.trim() }.filter { it.isNotBlank() }
                                .forEach { mergedByLower[it.lowercase(Locale.US)] = it }
                            mergedByLower[targetWorkerName.lowercase(Locale.US)] = targetWorkerName

                            val editor = prefs.edit()
                                .putStringSet("registered_users", LinkedHashSet(mergedByLower.values))
                                .putString("active_user", targetWorkerName)
                            if (prefs.getString("legacy_db_owner", null).isNullOrBlank()) {
                                editor.putString("legacy_db_owner", targetWorkerName)
                            }
                            editor.commit()

                            // V-010/V-011: Explicit notice whenever lock state changes or PIN is intentionally skipped.
                            val lockNotice = if (backupRequestedLock || deviceHadLock) {
                                " تنبيه: لم يُستورد رمز القفل (PIN) من النسخة الاحتياطية؛ يمكنك ضبطه أو تغييره من الإعدادات."
                            } else {
                                ""
                            }

                            Log.d(TAG_BACKUP_RESTORE, "Restored legacy JSON worker '$targetWorkerName' (ops=$totalOps)")
                            RestoreOutcome.Success(
                                restoredWorkers = listOf(targetWorkerName),
                                activeWorker = targetWorkerName,
                                totalOperations = totalOps,
                                message = "✅ تم استعادة حساب العامل ($targetWorkerName) من ملف JSON بنجاح ($totalOps عملية)!$lockNotice"
                            )
                        }
                    }
                } catch (e: Throwable) {
                    rollbackEverything(e)
                    RestoreOutcome.Error(
                        AppErrorFormatter.withCode(
                            "❌ فشلت استعادة النسخة الاحتياطية وتم الإبقاء على بياناتك السابقة دون تغيير: ${e.localizedMessage ?: "خطأ في قاعدة البيانات"}",
                            AppErrorFormatter.exceptionCode("RESTORE-EXEC", e)
                        )
                    )
                }
            }
        } finally {
            testAfterCopyBeforeVerifyHook = null
            cleanupInspectedBackup(inspected)
            rollbackDir.deleteRecursively()
            extractDir.deleteRecursively()
            operationInProgress.set(false)
        }
    }

    /**
     * Returns true ONLY for pre-Supabase single-worker local backups that carry no cloud owner identity.
     * Modern V2 backups (MultiWorkerGzipJsonBackup), multi-worker ZIP archives, and any JSON carrying
     * an embedded owner identity are strictly excluded and must go through [executeRestore].
     */
    fun isEligibleForLegacyLocalImport(inspected: InspectedBackup): Boolean {
        return when (inspected) {
            is InspectedBackup.SingleSqliteBackup -> true
            is InspectedBackup.LegacyJsonBackup -> !inspected.hasEmbeddedOwnerIdentity
            is InspectedBackup.MultiWorkerGzipJsonBackup,
            is InspectedBackup.MultiWorkerZipBackup -> false
        }
    }

    private data class LegacyWorkerData(
        val detectedWorkerName: String?,
        val settings: SalarySettings?,
        val currencies: List<CurrencyItem>,
        val transactions: List<Transaction>,
        val salaryHistories: List<SalaryHistory>,
        val leaves: List<LeaveRecord>,
        val pieceTypes: List<PieceType>,
        val spendingHistories: List<SpendingHistory> = emptyList(),
        val accountClosures: List<com.example.util.AccountClosure> = emptyList()
    )

    private fun readLegacyWorkerDataFromSqliteCopy(copyFile: File): LegacyWorkerData {
        var settings: SalarySettings? = null
        val currencies = mutableListOf<CurrencyItem>()
        val transactions = mutableListOf<Transaction>()
        val salaryHistories = mutableListOf<SalaryHistory>()
        val spendingHistories = mutableListOf<SpendingHistory>()
        val leaves = mutableListOf<LeaveRecord>()
        val pieceTypes = mutableListOf<PieceType>()
        val accountClosures = mutableListOf<com.example.util.AccountClosure>()
        var detectedName: String? = null

        var sqlite: android.database.sqlite.SQLiteDatabase? = null
        try {
            sqlite = android.database.sqlite.SQLiteDatabase.openDatabase(
                copyFile.path,
                null,
                android.database.sqlite.SQLiteDatabase.OPEN_READONLY or
                    android.database.sqlite.SQLiteDatabase.NO_LOCALIZED_COLLATORS
            )

            fun tableCols(table: String): Set<String> {
                val cols = mutableSetOf<String>()
                try {
                    sqlite.rawQuery("PRAGMA table_info(`$table`)", null).use { c ->
                        val idx = c.getColumnIndex("name")
                        while (c.moveToNext()) {
                            if (idx >= 0) cols.add(c.getString(idx).orEmpty())
                        }
                    }
                } catch (_: Throwable) {
                }
                return cols
            }

            fun android.database.Cursor.strOrNull(col: String): String? {
                val i = getColumnIndex(col)
                return if (i >= 0 && !isNull(i)) getString(i) else null
            }

            fun android.database.Cursor.dblOr(col: String, fallback: Double): Double {
                val i = getColumnIndex(col)
                return if (i >= 0 && !isNull(i)) getDouble(i) else fallback
            }

            fun android.database.Cursor.intOr(col: String, fallback: Int): Int {
                val i = getColumnIndex(col)
                return if (i >= 0 && !isNull(i)) getInt(i) else fallback
            }

            fun android.database.Cursor.longOr(col: String, fallback: Long): Long {
                val i = getColumnIndex(col)
                return if (i >= 0 && !isNull(i)) getLong(i) else fallback
            }

            fun android.database.Cursor.longOrNull(col: String): Long? {
                val i = getColumnIndex(col)
                return if (i >= 0 && !isNull(i)) getLong(i).takeIf { it > 0L } else null
            }

            fun android.database.Cursor.boolOr(col: String, fallback: Boolean): Boolean {
                val i = getColumnIndex(col)
                return if (i >= 0 && !isNull(i)) getInt(i) != 0 else fallback
            }

            val now = System.currentTimeMillis()
            val sCols = tableCols("salary_settings")
            if (sCols.isNotEmpty()) {
                sqlite.rawQuery("SELECT * FROM `salary_settings` WHERE id = 1 LIMIT 1", null).use { c ->
                    if (c.moveToFirst()) {
                        val empName = c.strOrNull("employeeName")?.trim().orEmpty()
                        detectedName = empName.takeIf { it.isNotBlank() }
                        settings = SalarySettings(
                            id = 1,
                            monthlySalary = c.dblOr("monthlySalary", 150000.0),
                            startWorkDate = c.longOr("startWorkDate", now),
                            stopWorkDate = c.longOrNull("stopWorkDate"),
                            currency = c.strOrNull("currency")?.trim().orEmpty().ifBlank { "ريال يمني" },
                            standardSpendingAmount = c.dblOr("standardSpendingAmount", 2000.0),
                            priorAbsenceCount = c.intOr("priorAbsenceCount", 0),
                            priorSpendingsAmount = c.dblOr("priorSpendingsAmount", 0.0),
                            priorDrawsAmount = c.dblOr("priorDrawsAmount", 0.0),
                            dailyReminderEnabled = c.boolOr("dailyReminderEnabled", true),
                            dailyReminderHour = c.intOr("dailyReminderHour", 5),
                            dailyReminderMinute = c.intOr("dailyReminderMinute", 0),
                            employeeName = empName,
                            voiceEnabled = c.boolOr("voiceEnabled", false),
                            openingBalance = c.dblOr("openingBalance", 0.0),
                            securityEnabled = false,
                            securityPin = "",
                            biometricEnabled = false,
                            autoAddDailySpending = c.boolOr("autoAddDailySpending", false),
                            isSpendingDeductedFromSalary = c.boolOr("isSpendingDeductedFromSalary", true),
                            isWorkPaused = c.boolOr("isWorkPaused", false),
                            themeMode = c.strOrNull("themeMode")?.ifBlank { "SYSTEM" } ?: "SYSTEM",
                            appLanguage = c.strOrNull("appLanguage")?.ifBlank { "ar" } ?: "ar",
                            workMode = c.strOrNull("workMode")?.ifBlank { "MONTHLY" } ?: "MONTHLY",
                            employeeNumber = c.intOr("employeeNumber", 0),
                            contactPhone = c.strOrNull("contactPhone").orEmpty(),
                            contactEmail = c.strOrNull("contactEmail").orEmpty(),
                            employeeNotes = c.strOrNull("employeeNotes").orEmpty(),
                            updatedAt = c.longOr("updatedAt", now),
                            syncState = "PENDING"
                        )
                    }
                }
            }

            if (tableCols("currencies").isNotEmpty()) {
                sqlite.rawQuery("SELECT * FROM `currencies`", null).use { c ->
                    while (c.moveToNext()) {
                        val id = c.strOrNull("id")?.trim().orEmpty()
                        val name = c.strOrNull("name")?.trim().orEmpty()
                        if (id.isNotBlank() && name.isNotBlank()) {
                            currencies.add(
                                CurrencyItem(
                                    id = id,
                                    name = name,
                                    symbol = c.strOrNull("symbol")?.ifBlank { name.take(3) } ?: name.take(3),
                                    flag = c.strOrNull("flag").orEmpty().ifBlank { "💱" },
                                    isCustom = c.boolOr("isCustom", false)
                                )
                            )
                        }
                    }
                }
            }

            val txCols = tableCols("transactions")
            if (txCols.isNotEmpty()) {
                val where = if (txCols.contains("isDeleted")) " WHERE IFNULL(isDeleted, 0) = 0" else ""
                sqlite.rawQuery("SELECT * FROM `transactions`$where", null).use { c ->
                    while (c.moveToNext()) {
                        val type = c.strOrNull("type")?.trim().orEmpty()
                        if (type.isBlank()) continue
                        val draft = Transaction(
                            id = 0,
                            type = type,
                            amount = c.dblOr("amount", 0.0),
                            timestamp = c.longOr("timestamp", now),
                            voiceNotePath = c.strOrNull("voiceNotePath")?.takeIf { it.isNotBlank() },
                            voiceText = c.strOrNull("voiceText")?.takeIf { it.isNotBlank() },
                            pieceName = c.strOrNull("pieceName")?.takeIf { it.isNotBlank() },
                            pieceQuantity = c.dblOr("pieceQuantity", 0.0),
                            pieceUnitPrice = c.dblOr("pieceUnitPrice", 0.0),
                            clientUuid = c.strOrNull("clientUuid")?.trim().orEmpty(),
                            updatedAt = c.longOr("updatedAt", now),
                            syncState = "PENDING",
                            isDeleted = false,
                            withSpending = c.boolOr("withSpending", true),
                            lockedClosureUuid = c.strOrNull("lockedClosureUuid")?.trim()?.takeIf { it.isNotBlank() }
                        )
                        val resolvedUuid = draft.clientUuid.ifBlank {
                            deterministicLegacyUuid("tx", CompressedJsonBackupCodec.transactionNaturalKey(draft))
                        }
                        transactions.add(draft.copy(clientUuid = resolvedUuid))
                    }
                }
            }

            val shCols = tableCols("salary_histories")
            if (shCols.isNotEmpty()) {
                val where = if (shCols.contains("isDeleted")) " WHERE IFNULL(isDeleted, 0) = 0" else ""
                sqlite.rawQuery("SELECT * FROM `salary_histories`$where", null).use { c ->
                    while (c.moveToNext()) {
                        val monthly = c.dblOr("monthlySalary", 0.0)
                        val draft = SalaryHistory(
                            id = 0,
                            monthlySalary = monthly,
                            dailyRate = c.dblOr("dailyRate", monthly / 30.0),
                            effectiveStartDate = c.longOr("effectiveStartDate", now),
                            note = c.strOrNull("note").orEmpty(),
                            clientUuid = c.strOrNull("clientUuid")?.trim().orEmpty(),
                            updatedAt = c.longOr("updatedAt", now),
                            syncState = "PENDING",
                            isDeleted = false
                        )
                        val resolvedUuid = draft.clientUuid.ifBlank {
                            deterministicLegacyUuid("sh", CompressedJsonBackupCodec.salaryHistoryNaturalKey(draft))
                        }
                        salaryHistories.add(draft.copy(clientUuid = resolvedUuid))
                    }
                }
            }

            val sphCols = tableCols("spending_histories")
            if (sphCols.isNotEmpty()) {
                val where = if (sphCols.contains("isDeleted")) " WHERE IFNULL(isDeleted, 0) = 0" else ""
                sqlite.rawQuery("SELECT * FROM `spending_histories`$where", null).use { c ->
                    while (c.moveToNext()) {
                        val draft = SpendingHistory(
                            id = 0,
                            dailyAmount = c.dblOr("dailyAmount", 0.0),
                            effectiveStartDate = c.longOr("effectiveStartDate", now),
                            note = c.strOrNull("note").orEmpty(),
                            clientUuid = c.strOrNull("clientUuid")?.trim().orEmpty(),
                            updatedAt = c.longOr("updatedAt", now),
                            syncState = "PENDING",
                            isDeleted = false
                        )
                        val resolvedUuid = draft.clientUuid.ifBlank {
                            deterministicLegacyUuid("sph", CompressedJsonBackupCodec.spendingHistoryNaturalKey(draft))
                        }
                        spendingHistories.add(draft.copy(clientUuid = resolvedUuid))
                    }
                }
            }

            val lvCols = tableCols("leave_records")
            if (lvCols.isNotEmpty()) {
                val where = if (lvCols.contains("isDeleted")) " WHERE IFNULL(isDeleted, 0) = 0" else ""
                sqlite.rawQuery("SELECT * FROM `leave_records`$where", null).use { c ->
                    while (c.moveToNext()) {
                        val draft = LeaveRecord(
                            id = 0,
                            startDate = c.longOr("startDate", now),
                            endDate = c.longOrNull("endDate"),
                            reason = c.strOrNull("reason")?.ifBlank { "إجازة" } ?: "إجازة",
                            createdAt = c.longOr("createdAt", now),
                            clientUuid = c.strOrNull("clientUuid")?.trim().orEmpty(),
                            updatedAt = c.longOr("updatedAt", now),
                            syncState = "PENDING",
                            isDeleted = false
                        )
                        val resolvedUuid = draft.clientUuid.ifBlank {
                            deterministicLegacyUuid("lv", CompressedJsonBackupCodec.leaveNaturalKey(draft))
                        }
                        leaves.add(draft.copy(clientUuid = resolvedUuid))
                    }
                }
            }

            val ptCols = tableCols("piece_types")
            if (ptCols.isNotEmpty()) {
                val where = if (ptCols.contains("isDeleted")) " WHERE IFNULL(isDeleted, 0) = 0" else ""
                sqlite.rawQuery("SELECT * FROM `piece_types`$where", null).use { c ->
                    while (c.moveToNext()) {
                        val name = c.strOrNull("name")?.trim().orEmpty()
                        if (name.isBlank()) continue
                        val draft = PieceType(
                            id = 0,
                            name = name,
                            unitPrice = c.dblOr("unitPrice", 0.0),
                            createdAt = c.longOr("createdAt", now),
                            clientUuid = c.strOrNull("clientUuid")?.trim().orEmpty(),
                            updatedAt = c.longOr("updatedAt", now),
                            syncState = "PENDING",
                            isDeleted = false
                        )
                        val resolvedUuid = draft.clientUuid.ifBlank {
                            deterministicLegacyUuid("pt", CompressedJsonBackupCodec.pieceTypeNaturalKey(draft))
                        }
                        pieceTypes.add(draft.copy(clientUuid = resolvedUuid))
                    }
                }
            }
            val acCols = tableCols("account_closures")
            if (acCols.isNotEmpty()) {
                sqlite.rawQuery("SELECT * FROM `account_closures`", null).use { c ->
                    while (c.moveToNext()) {
                        val periodEnd = c.longOr("periodEndMs", 0L)
                        if (periodEnd <= 0L) continue
                        val rawUuid = c.strOrNull("clientUuid")?.trim().orEmpty()
                        val resolvedUuid = rawUuid.ifBlank {
                            deterministicLegacyUuid("ac", "${c.strOrNull("workerKey").orEmpty()}|${c.longOr("periodStartMs", 0L)}|$periodEnd")
                        }
                        accountClosures.add(
                            com.example.util.AccountClosure(
                                clientUuid = resolvedUuid,
                                workerKey = c.strOrNull("workerKey")?.ifBlank { "default" } ?: "default",
                                periodStartMs = c.longOr("periodStartMs", 0L),
                                periodEndMs = periodEnd,
                                netBalanceCarriedForward = c.dblOr("netBalanceCarriedForward", 0.0),
                                earnedTotal = c.dblOr("earnedTotal", 0.0),
                                spendingTotal = c.dblOr("spendingTotal", 0.0),
                                drawTotal = c.dblOr("drawTotal", 0.0),
                                depositTotal = c.dblOr("depositTotal", 0.0),
                                absenceDeductionTotal = c.dblOr("absenceDeductionTotal", 0.0),
                                settlementTxUuid = c.strOrNull("settlementTxUuid")?.ifBlank { resolvedUuid } ?: resolvedUuid,
                                note = c.strOrNull("note").orEmpty(),
                                closedByUserId = c.strOrNull("closedByUserId").orEmpty(),
                                closedAtMs = c.longOr("closedAtMs", now),
                                updatedAt = c.longOr("updatedAt", now),
                                syncState = "PENDING",
                                isLocked = c.boolOr("isLocked", true)
                            )
                        )
                    }
                }
            }
        } finally {
            try {
                sqlite?.close()
            } catch (_: Throwable) {
            }
        }

        return LegacyWorkerData(
            detectedWorkerName = detectedName,
            settings = settings,
            currencies = currencies,
            transactions = transactions,
            salaryHistories = salaryHistories,
            leaves = leaves,
            pieceTypes = pieceTypes,
            spendingHistories = spendingHistories,
            accountClosures = accountClosures
        )
    }

    private fun readLegacyWorkerDataFromJson(jsonFile: File): LegacyWorkerData {
        val text = jsonFile.readText(Charsets.UTF_8).trimStart('\uFEFF')
        val root = JSONObject(text)
        val sObj = root.optJSONObject("settings")
            ?: throw IllegalStateException("ملف JSON لا يحتوي على بيانات الإعدادات.")
        val now = System.currentTimeMillis()
        val empName = sObj.optString("employeeName", "").trim().takeIf { it.isNotBlank() }
        val settings = SalarySettings(
            id = 1,
            monthlySalary = sObj.optDouble("monthlySalary", 150000.0),
            startWorkDate = sObj.optLong("startWorkDate", now),
            stopWorkDate = if (sObj.has("stopWorkDate") && !sObj.isNull("stopWorkDate")) {
                sObj.optLong("stopWorkDate").takeIf { it > 0L }
            } else null,
            currency = sObj.optString("currency", "ريال يمني").trim().ifBlank { "ريال يمني" },
            standardSpendingAmount = sObj.optDouble("standardSpendingAmount", 2000.0),
            priorAbsenceCount = sObj.optInt("priorAbsenceCount", 0),
            priorSpendingsAmount = sObj.optDouble("priorSpendingsAmount", 0.0),
            priorDrawsAmount = sObj.optDouble("priorDrawsAmount", 0.0),
            dailyReminderEnabled = sObj.optBoolean("dailyReminderEnabled", true),
            dailyReminderHour = sObj.optInt("dailyReminderHour", 5),
            dailyReminderMinute = sObj.optInt("dailyReminderMinute", 0),
            employeeName = empName.orEmpty(),
            voiceEnabled = sObj.optBoolean("voiceEnabled", false),
            openingBalance = sObj.optDouble("openingBalance", 0.0),
            securityEnabled = false,
            securityPin = "",
            biometricEnabled = false,
            autoAddDailySpending = sObj.optBoolean("autoAddDailySpending", false),
            isSpendingDeductedFromSalary = sObj.optBoolean("isSpendingDeductedFromSalary", true),
            isWorkPaused = sObj.optBoolean("isWorkPaused", false),
            themeMode = sObj.optString("themeMode", "SYSTEM").ifBlank { "SYSTEM" },
            appLanguage = sObj.optString("appLanguage", "ar").ifBlank { "ar" },
            workMode = sObj.optString("workMode", "MONTHLY").ifBlank { "MONTHLY" },
            employeeNumber = sObj.optInt("employeeNumber", 0),
            contactPhone = sObj.optString("contactPhone", ""),
            contactEmail = sObj.optString("contactEmail", ""),
            employeeNotes = sObj.optString("employeeNotes", ""),
            updatedAt = sObj.optLong("updatedAt", now),
            syncState = "PENDING"
        )

        val currencies = mutableListOf<CurrencyItem>()
        root.optJSONArray("currencies")?.let { arr ->
            for (i in 0 until arr.length()) {
                val c = arr.optJSONObject(i) ?: continue
                val id = c.optString("id", "").trim()
                val name = c.optString("name", "").trim()
                if (id.isNotBlank() && name.isNotBlank()) {
                    currencies.add(
                        CurrencyItem(
                            id = id,
                            name = name,
                            symbol = c.optString("symbol", name.take(3)).ifBlank { name.take(3) },
                            flag = c.optString("flag", "💱").ifBlank { "💱" },
                            isCustom = c.optBoolean("isCustom", true)
                        )
                    )
                }
            }
        }

        val transactions = mutableListOf<Transaction>()
        root.optJSONArray("transactions")?.let { arr ->
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue
                val type = t.optString("type", "").trim()
                if (type.isBlank() || t.optBoolean("isDeleted", false)) continue
                val draft = Transaction(
                    id = 0,
                    type = type,
                    amount = t.optDouble("amount", 0.0),
                    timestamp = t.optLong("timestamp", now),
                    voiceNotePath = t.optString("voiceNotePath", "").takeIf { it.isNotBlank() },
                    voiceText = t.optString("voiceText", "").takeIf { it.isNotBlank() },
                    pieceName = t.optString("pieceName", "").takeIf { it.isNotBlank() },
                    pieceQuantity = t.optDouble("pieceQuantity", 0.0),
                    pieceUnitPrice = t.optDouble("pieceUnitPrice", 0.0),
                    clientUuid = t.optString("clientUuid", "").trim(),
                    updatedAt = t.optLong("updatedAt", now),
                    syncState = "PENDING",
                    isDeleted = false,
                    withSpending = t.optBoolean("withSpending", true),
                    lockedClosureUuid = t.optString("lockedClosureUuid", "").trim().takeIf { it.isNotBlank() }
                )
                val resolvedUuid = draft.clientUuid.ifBlank {
                    deterministicLegacyUuid("tx", CompressedJsonBackupCodec.transactionNaturalKey(draft))
                }
                transactions.add(draft.copy(clientUuid = resolvedUuid))
            }
        }

        val salaryHistories = mutableListOf<SalaryHistory>()
        root.optJSONArray("salaryHistories")?.let { arr ->
            for (i in 0 until arr.length()) {
                val sh = arr.optJSONObject(i) ?: continue
                if (sh.optBoolean("isDeleted", false)) continue
                val monthly = sh.optDouble("monthlySalary", 0.0)
                val draft = SalaryHistory(
                    id = 0,
                    monthlySalary = monthly,
                    dailyRate = sh.optDouble("dailyRate", monthly / 30.0),
                    effectiveStartDate = sh.optLong("effectiveStartDate", settings.startWorkDate),
                    note = sh.optString("note", ""),
                    clientUuid = sh.optString("clientUuid", "").trim(),
                    updatedAt = sh.optLong("updatedAt", now),
                    syncState = "PENDING",
                    isDeleted = false
                )
                val resolvedUuid = draft.clientUuid.ifBlank {
                    deterministicLegacyUuid("sh", CompressedJsonBackupCodec.salaryHistoryNaturalKey(draft))
                }
                salaryHistories.add(draft.copy(clientUuid = resolvedUuid))
            }
        }

        val spendingHistories = mutableListOf<SpendingHistory>()
        root.optJSONArray("spendingHistories")?.let { arr ->
            for (i in 0 until arr.length()) {
                val sp = arr.optJSONObject(i) ?: continue
                if (sp.optBoolean("isDeleted", false)) continue
                val draft = SpendingHistory(
                    id = 0,
                    dailyAmount = sp.optDouble("dailyAmount", 0.0),
                    effectiveStartDate = sp.optLong("effectiveStartDate", settings.startWorkDate),
                    note = sp.optString("note", ""),
                    clientUuid = sp.optString("clientUuid", "").trim(),
                    updatedAt = sp.optLong("updatedAt", now),
                    syncState = "PENDING",
                    isDeleted = false
                )
                val resolvedUuid = draft.clientUuid.ifBlank {
                    deterministicLegacyUuid("sph", CompressedJsonBackupCodec.spendingHistoryNaturalKey(draft))
                }
                spendingHistories.add(draft.copy(clientUuid = resolvedUuid))
            }
        }

        val leaves = mutableListOf<LeaveRecord>()
        root.optJSONArray("leaves")?.let { arr ->
            for (i in 0 until arr.length()) {
                val lv = arr.optJSONObject(i) ?: continue
                if (lv.optBoolean("isDeleted", false)) continue
                val draft = LeaveRecord(
                    id = 0,
                    startDate = lv.optLong("startDate", settings.startWorkDate),
                    endDate = if (lv.has("endDate") && !lv.isNull("endDate")) {
                        lv.optLong("endDate").takeIf { it > 0L }
                    } else null,
                    reason = lv.optString("reason", "إجازة").ifBlank { "إجازة" },
                    createdAt = lv.optLong("createdAt", now),
                    clientUuid = lv.optString("clientUuid", "").trim(),
                    updatedAt = lv.optLong("updatedAt", now),
                    syncState = "PENDING",
                    isDeleted = false
                )
                val resolvedUuid = draft.clientUuid.ifBlank {
                    deterministicLegacyUuid("lv", CompressedJsonBackupCodec.leaveNaturalKey(draft))
                }
                leaves.add(draft.copy(clientUuid = resolvedUuid))
            }
        }

        val pieceTypes = mutableListOf<PieceType>()
        root.optJSONArray("pieceTypes")?.let { arr ->
            for (i in 0 until arr.length()) {
                val pt = arr.optJSONObject(i) ?: continue
                val name = pt.optString("name", "").trim()
                if (name.isBlank() || pt.optBoolean("isDeleted", false)) continue
                val draft = PieceType(
                    id = 0,
                    name = name,
                    unitPrice = pt.optDouble("unitPrice", 0.0),
                    createdAt = pt.optLong("createdAt", now),
                    clientUuid = pt.optString("clientUuid", "").trim(),
                    updatedAt = pt.optLong("updatedAt", now),
                    syncState = "PENDING",
                    isDeleted = false
                )
                val resolvedUuid = draft.clientUuid.ifBlank {
                    deterministicLegacyUuid("pt", CompressedJsonBackupCodec.pieceTypeNaturalKey(draft))
                }
                pieceTypes.add(draft.copy(clientUuid = resolvedUuid))
            }
        }

        val accountClosures = mutableListOf<com.example.util.AccountClosure>()
        root.optJSONArray("accountClosures")?.let { arr ->
            for (i in 0 until arr.length()) {
                com.example.util.AccountClosure.fromJson(arr.optJSONObject(i))?.let {
                    accountClosures.add(it.copy(syncState = "PENDING"))
                }
            }
        }

        return LegacyWorkerData(
            detectedWorkerName = empName,
            settings = settings,
            currencies = currencies,
            transactions = transactions,
            salaryHistories = salaryHistories,
            leaves = leaves,
            pieceTypes = pieceTypes,
            spendingHistories = spendingHistories,
            accountClosures = accountClosures
        )
    }

    private fun deterministicLegacyUuid(prefix: String, naturalKey: String): String {
        return UUID.nameUUIDFromBytes("legacy_local_$prefix:$naturalKey".toByteArray(Charsets.UTF_8)).toString()
    }

    /**
     * Dedicated, non-destructive import path for pre-Supabase single-worker local backups
     * (.db/.sqlite or legacy plain .json without any ownerUserId).
     *
     * Security guarantees:
     * - NEVER accepts modern V2 backups ([InspectedBackup.MultiWorkerGzipJsonBackup]), multi-worker ZIPs,
     *   or any JSON file carrying an embedded owner identity.
     * - Requires an authenticated account ([resolveActiveCloudOwner]) AND explicit [userConfirmed] == true.
     * - Never treats the backup file as proof of owner identity and never modifies cloud owner binding.
     * - Never deletes or overwrites existing local records or settings; merges with deterministic
     *   UUID + natural-key deduplication so re-importing the same file yields zero duplicates.
     * - Reads only from an isolated cache copy so the user's original backup file stays unmodified.
     */
    suspend fun importLegacyLocalBackup(
        context: Context,
        inspected: InspectedBackup,
        targetWorkerName: String? = null,
        userConfirmed: Boolean = false,
        expectedOwnerUserId: String? = null,
        fallbackActiveUser: String? = null
    ): LegacyImportOutcome {
        if (!userConfirmed) {
            return LegacyImportOutcome.Error(
                AppErrorFormatter.withCode(
                    "يجب تأكيد المستخدم صراحةً بعد معاينة البيانات قبل استيراد النسخة المحلية القديمة.",
                    "LEGACY-IMPORT-CONFIRM-REQUIRED"
                )
            )
        }
        if (!isEligibleForLegacyLocalImport(inspected)) {
            return LegacyImportOutcome.Error(
                AppErrorFormatter.withCode(
                    "هذا الملف ليس نسخة محلية قديمة لعامل واحد بدون هوية مالك، ويجب استعادته عبر مسار الاستعادة المحمي بهوية المالك.",
                    "RESTORE-OWNER-MISSING"
                )
            )
        }
        if (!operationInProgress.compareAndSet(false, true)) {
            return LegacyImportOutcome.Error(
                AppErrorFormatter.withCode(
                    "توجد عملية نسخ احتياطي أو استعادة أخرى قيد التنفيذ بالفعل، يرجى الانتظار حتى تكتمل.",
                    "LEGACY-IMPORT-BUSY"
                )
            )
        }

        val tempReadDir = File(
            context.cacheDir,
            "legacy_import_read_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(6)}"
        )
        return try {
            operationMutex.withLock {
                val (activeOwnerId, _) = resolveActiveCloudOwner(context)
                val requiredOwnerId = expectedOwnerUserId?.trim()?.takeIf { it.isNotBlank() } ?: activeOwnerId
                if (requiredOwnerId.isNullOrBlank()) {
                    return@withLock LegacyImportOutcome.Error(
                        AppErrorFormatter.withCode(
                            "يرجى تسجيل الدخول بحسابك أولاً لاستيراد النسخة المحلية القديمة وربط بياناتها بحسابك الحالي.",
                            "LEGACY-IMPORT-AUTH-REQUIRED"
                        )
                    )
                }

                tempReadDir.mkdirs()
                val legacyData = when (inspected) {
                    is InspectedBackup.SingleSqliteBackup -> {
                        val isolatedCopy = File(tempReadDir, "legacy_readonly.db")
                        val copied = AppDatabase.copyFileAtomic(
                            inspected.tempFile,
                            isolatedCopy,
                            verifySqliteHeader = true
                        )
                        if (!copied) {
                            throw IllegalStateException("تعذر تجهيز نسخة قراءة مؤقتة من ملف قاعدة البيانات القديمة.")
                        }
                        AppDatabase.normalizeTempSqliteJournalMode(isolatedCopy)
                        val (valid, dbErr) = AppDatabase.verifySqliteFileIntegrity(isolatedCopy)
                        if (!valid) {
                            throw IllegalStateException("ملف قاعدة البيانات القديمة تالف: ${dbErr.orEmpty()}")
                        }
                        readLegacyWorkerDataFromSqliteCopy(isolatedCopy)
                    }
                    is InspectedBackup.LegacyJsonBackup -> {
                        readLegacyWorkerDataFromJson(inspected.tempFile)
                    }
                    else -> {
                        return@withLock LegacyImportOutcome.Error(
                            AppErrorFormatter.withCode(
                                "صيغة النسخة غير مدعومة في مسار استيراد النسخ المحلية القديمة.",
                                "RESTORE-OWNER-MISSING"
                            )
                        )
                    }
                }

                val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                val prevRegisteredUsers = prefs.getStringSet("registered_users", emptySet())?.toSet() ?: emptySet()
                val prevActiveUser = prefs.getString("active_user", null)?.trim()?.takeIf { it.isNotBlank() }

                val resolvedTargetWorker = targetWorkerName?.trim()?.takeIf { it.isNotBlank() }
                    ?: fallbackActiveUser?.trim()?.takeIf { it.isNotBlank() }
                    ?: prevActiveUser
                    ?: legacyData.detectedWorkerName?.trim()?.takeIf { it.isNotBlank() }
                    ?: "حساب_افتراضي"

                val alreadyRegistered = prevRegisteredUsers.any { it.equals(resolvedTargetWorker, ignoreCase = true) }
                if (!alreadyRegistered && prevRegisteredUsers.isNotEmpty()) {
                    val syncAcc = try {
                        com.example.sync.SyncManager.getAccountDirect(context)
                    } catch (_: Throwable) {
                        null
                    }
                    val archivedSet = prefs.getStringSet("archived_workers", emptySet()) ?: emptySet()
                    val activeCount = prevRegisteredUsers.count { name ->
                        archivedSet.none { it.equals(name, ignoreCase = true) }
                    }
                    if (syncAcc != null && !com.example.sync.SyncManager.canCreateAdditionalWorker(context, syncAcc, activeCount)) {
                        return@withLock LegacyImportOutcome.Error(
                            AppErrorFormatter.withCode(
                                "خطتك الحالية لا تسمح بإنشاء عامل جديد. يرجى اختيار الدمج داخل حساب العامل الحالي بدلاً من ذلك.",
                                "LEGACY-IMPORT-WORKER-LIMIT"
                            )
                        )
                    }
                }

                val roomDb = AppDatabase.getDatabaseForUser(context, resolvedTargetWorker)
                var importedCurrencies = 0
                var importedTransactions = 0
                var importedSalaryHistories = 0
                var importedLeaves = 0
                var importedPieceTypes = 0
                var skippedDuplicates = 0

                val settingsDao = roomDb.salaryDao()
                val existingSettings = settingsDao.getSalarySettingsDirect()
                var createdSettingsToEnqueue: SalarySettings? = null
                if (existingSettings == null) {
                    val localGlobalPrefs = com.example.util.AppPreferencesStore.load(context)
                    val baseSettings = (legacyData.settings ?: SalarySettings(id = 1)).copy(
                        id = 1,
                        employeeName = resolvedTargetWorker,
                        securityEnabled = false,
                        securityPin = "",
                        biometricEnabled = false,
                        voiceEnabled = localGlobalPrefs.voiceEnabled,
                        themeMode = localGlobalPrefs.themeMode,
                        appLanguage = localGlobalPrefs.appLanguage,
                        syncState = "PENDING",
                        updatedAt = System.currentTimeMillis()
                    )
                    settingsDao.insertOrUpdateSalarySettings(baseSettings)
                    createdSettingsToEnqueue = baseSettings
                }

                val currencyDao = roomDb.currencyDao()
                if (currencyDao.getCurrencyCount() == 0) {
                    currencyDao.insertCurrencies(SalaryRepository.DEFAULT_CURRENCIES)
                }
                val existingCurrencyIds = currencyDao.getAllCurrenciesDirect()
                    .map { it.id.trim().lowercase(Locale.US) }
                    .toMutableSet()
                val currenciesToEnqueue = mutableListOf<CurrencyItem>()
                legacyData.currencies.forEach { cur ->
                    val key = cur.id.trim().lowercase(Locale.US)
                    if (key.isNotBlank() && existingCurrencyIds.add(key)) {
                        currencyDao.insertCurrency(cur)
                        currenciesToEnqueue.add(cur)
                        importedCurrencies++
                    }
                }

                val closureDao = roomDb.accountClosureDao()
                val preExistingClosures = closureDao.getAllClosuresDirect()
                    .map { com.example.util.AccountClosure.fromEntity(it) }
                val preExistingLockedCutoffMs = com.example.util.AccountClosureGuard.latestClosedCutoffMs(preExistingClosures)
                legacyData.accountClosures.forEach { cl ->
                    closureDao.insertIfAbsent(cl.copy(syncState = "PENDING").toEntity())
                }

                val txDao = roomDb.transactionDao()
                val existingTxAll = txDao.getAllTransactionsIncludingDeletedDirect()
                val existingTxUuids = existingTxAll.map { it.clientUuid.trim().lowercase(Locale.US) }.toMutableSet()
                val existingTxNaturalKeys = existingTxAll.map { CompressedJsonBackupCodec.transactionNaturalKey(it) }.toMutableSet()
                val txsToEnqueue = mutableListOf<Transaction>()
                legacyData.transactions.forEach { tx ->
                    val uuidKey = tx.clientUuid.trim().lowercase(Locale.US)
                    val natKey = CompressedJsonBackupCodec.transactionNaturalKey(tx)
                    val isPreLocked = preExistingLockedCutoffMs != null && tx.timestamp <= preExistingLockedCutoffMs
                    if (existingTxUuids.contains(uuidKey) || existingTxNaturalKeys.contains(natKey) ||
                        (isPreLocked && tx.lockedClosureUuid.isNullOrBlank())
                    ) {
                        skippedDuplicates++
                    } else {
                        val toInsert = tx.copy(
                            id = 0,
                            syncState = "PENDING",
                            isDeleted = false,
                            updatedAt = if (tx.updatedAt > 0L) tx.updatedAt else System.currentTimeMillis()
                        )
                        val insertedId = txDao.insertTransaction(toInsert).toInt()
                        existingTxUuids.add(uuidKey)
                        existingTxNaturalKeys.add(natKey)
                        txsToEnqueue.add(toInsert.copy(id = insertedId))
                        importedTransactions++
                    }
                }

                val shDao = roomDb.salaryHistoryDao()
                val existingShAll = shDao.getAllSalaryHistoriesIncludingDeletedDirect()
                val existingShUuids = existingShAll.map { it.clientUuid.trim().lowercase(Locale.US) }.toMutableSet()
                val existingShNaturalKeys = existingShAll.map { CompressedJsonBackupCodec.salaryHistoryNaturalKey(it) }.toMutableSet()
                val shsToEnqueue = mutableListOf<SalaryHistory>()
                legacyData.salaryHistories.forEach { sh ->
                    val uuidKey = sh.clientUuid.trim().lowercase(Locale.US)
                    val natKey = CompressedJsonBackupCodec.salaryHistoryNaturalKey(sh)
                    if (existingShUuids.contains(uuidKey) || existingShNaturalKeys.contains(natKey)) {
                        skippedDuplicates++
                    } else {
                        val toInsert = sh.copy(
                            id = 0,
                            syncState = "PENDING",
                            isDeleted = false,
                            updatedAt = if (sh.updatedAt > 0L) sh.updatedAt else System.currentTimeMillis()
                        )
                        val insertedId = shDao.insertSalaryHistory(toInsert).toInt()
                        existingShUuids.add(uuidKey)
                        existingShNaturalKeys.add(natKey)
                        shsToEnqueue.add(toInsert.copy(id = insertedId))
                        importedSalaryHistories++
                    }
                }

                val sphDao = roomDb.spendingHistoryDao()
                val existingSphAll = sphDao.getAllSpendingHistoriesIncludingDeletedDirect()
                val existingSphUuids = existingSphAll.map { it.clientUuid.trim().lowercase(Locale.US) }.toMutableSet()
                val existingSphNaturalKeys = existingSphAll.map { CompressedJsonBackupCodec.spendingHistoryNaturalKey(it) }.toMutableSet()
                val sphsToEnqueue = mutableListOf<SpendingHistory>()
                legacyData.spendingHistories.forEach { sp ->
                    val uuidKey = sp.clientUuid.trim().lowercase(Locale.US)
                    val natKey = CompressedJsonBackupCodec.spendingHistoryNaturalKey(sp)
                    if (existingSphUuids.contains(uuidKey) || existingSphNaturalKeys.contains(natKey)) {
                        skippedDuplicates++
                    } else {
                        val toInsert = sp.copy(
                            id = 0,
                            syncState = "PENDING",
                            isDeleted = false,
                            updatedAt = if (sp.updatedAt > 0L) sp.updatedAt else System.currentTimeMillis()
                        )
                        val insertedId = sphDao.insertSpendingHistory(toInsert).toInt()
                        existingSphUuids.add(uuidKey)
                        existingSphNaturalKeys.add(natKey)
                        sphsToEnqueue.add(toInsert.copy(id = insertedId))
                    }
                }

                val lvDao = roomDb.leaveDao()
                val existingLvAll = lvDao.getAllLeavesIncludingDeletedDirect()
                val existingLvUuids = existingLvAll.map { it.clientUuid.trim().lowercase(Locale.US) }.toMutableSet()
                val existingLvNaturalKeys = existingLvAll.map { CompressedJsonBackupCodec.leaveNaturalKey(it) }.toMutableSet()
                val lvsToEnqueue = mutableListOf<LeaveRecord>()
                legacyData.leaves.forEach { lv ->
                    val uuidKey = lv.clientUuid.trim().lowercase(Locale.US)
                    val natKey = CompressedJsonBackupCodec.leaveNaturalKey(lv)
                    if (existingLvUuids.contains(uuidKey) || existingLvNaturalKeys.contains(natKey)) {
                        skippedDuplicates++
                    } else {
                        val toInsert = lv.copy(
                            id = 0,
                            syncState = "PENDING",
                            isDeleted = false,
                            updatedAt = if (lv.updatedAt > 0L) lv.updatedAt else System.currentTimeMillis()
                        )
                        val insertedId = lvDao.insertLeave(toInsert).toInt()
                        existingLvUuids.add(uuidKey)
                        existingLvNaturalKeys.add(natKey)
                        lvsToEnqueue.add(toInsert.copy(id = insertedId))
                        importedLeaves++
                    }
                }

                val ptDao = roomDb.pieceTypeDao()
                val existingPtAll = ptDao.getAllPieceTypesIncludingDeletedDirect()
                val existingPtUuids = existingPtAll.map { it.clientUuid.trim().lowercase(Locale.US) }.toMutableSet()
                val existingPtNaturalKeys = existingPtAll.map { CompressedJsonBackupCodec.pieceTypeNaturalKey(it) }.toMutableSet()
                val ptsToEnqueue = mutableListOf<PieceType>()
                legacyData.pieceTypes.forEach { pt ->
                    val uuidKey = pt.clientUuid.trim().lowercase(Locale.US)
                    val natKey = CompressedJsonBackupCodec.pieceTypeNaturalKey(pt)
                    if (existingPtUuids.contains(uuidKey) || existingPtNaturalKeys.contains(natKey)) {
                        skippedDuplicates++
                    } else {
                        val toInsert = pt.copy(
                            id = 0,
                            syncState = "PENDING",
                            isDeleted = false,
                            updatedAt = if (pt.updatedAt > 0L) pt.updatedAt else System.currentTimeMillis()
                        )
                        val insertedId = ptDao.insertPieceType(toInsert).toInt()
                        existingPtUuids.add(uuidKey)
                        existingPtNaturalKeys.add(natKey)
                        ptsToEnqueue.add(toInsert.copy(id = insertedId))
                        importedPieceTypes++
                    }
                }

                // Register worker cleanly while preserving existing registered workers and active cloud owner.
                val mergedByLower = linkedMapOf<String, String>()
                prevRegisteredUsers.map { it.trim() }.filter { it.isNotBlank() }
                    .forEach { mergedByLower[it.lowercase(Locale.US)] = it }
                mergedByLower[resolvedTargetWorker.lowercase(Locale.US)] = resolvedTargetWorker
                prefs.edit()
                    .putStringSet("registered_users", LinkedHashSet(mergedByLower.values))
                    .putString("active_user", resolvedTargetWorker)
                    .commit()

                // Enqueue newly imported records so they bind & sync to the current authenticated account.
                try {
                    createdSettingsToEnqueue?.let {
                        com.example.sync.SyncManager.enqueueWorkerSettings(context, resolvedTargetWorker, it)
                    }
                    currenciesToEnqueue.forEach {
                        com.example.sync.SyncManager.enqueueCurrency(context, resolvedTargetWorker, it, "UPSERT")
                    }
                    txsToEnqueue.forEach {
                        com.example.sync.SyncManager.enqueueTransaction(context, resolvedTargetWorker, it, "UPSERT")
                    }
                    shsToEnqueue.forEach {
                        com.example.sync.SyncManager.enqueueSalaryHistory(context, resolvedTargetWorker, it, "UPSERT")
                    }
                    sphsToEnqueue.forEach {
                        com.example.sync.SyncManager.enqueueSpendingHistory(context, resolvedTargetWorker, it, "UPSERT")
                    }
                    lvsToEnqueue.forEach {
                        com.example.sync.SyncManager.enqueueLeave(context, resolvedTargetWorker, it, "UPSERT")
                    }
                    ptsToEnqueue.forEach {
                        com.example.sync.SyncManager.enqueuePieceType(context, resolvedTargetWorker, it, "UPSERT")
                    }
                } catch (syncEx: Throwable) {
                    Log.w(TAG_BACKUP_RESTORE, "Legacy import saved locally; sync enqueue warning: ${syncEx.message}")
                }

                val totalNew = importedTransactions + importedSalaryHistories + importedLeaves + importedPieceTypes
                val summaryMsg = buildString {
                    append("✅ تم استيراد النسخة المحلية القديمة ودمجها في حساب ($resolvedTargetWorker) بنجاح.")
                    append("\n• السجلات الجديدة المضافة: $totalNew")
                    if (importedTransactions > 0) append(" (عمليات: $importedTransactions)")
                    if (skippedDuplicates > 0) {
                        append("\n• تم تخطي $skippedDuplicates سجل مكرر للحفاظ على سلامة البيانات.")
                    }
                    append("\n• بقيت بياناتك السابقة والملف الأصلي دون حذف أو تعديل.")
                }

                Log.d(
                    TAG_BACKUP_RESTORE,
                    "importLegacyLocalBackup success: target=$resolvedTargetWorker, new=$totalNew, skipped=$skippedDuplicates, currencies=$importedCurrencies"
                )
                LegacyImportOutcome.Success(
                    targetWorker = resolvedTargetWorker,
                    importedTransactions = importedTransactions,
                    importedSalaryHistories = importedSalaryHistories,
                    importedLeaves = importedLeaves,
                    importedPieceTypes = importedPieceTypes,
                    importedCurrencies = importedCurrencies,
                    skippedDuplicates = skippedDuplicates,
                    message = summaryMsg
                )
            }
        } catch (t: Throwable) {
            Log.e(TAG_BACKUP_RESTORE, "importLegacyLocalBackup failed: ${t.message}", t)
            LegacyImportOutcome.Error(
                AppErrorFormatter.withCode(
                    "❌ تعذر استيراد النسخة المحلية القديمة وبقيت بياناتك الحالية دون تغيير: ${t.localizedMessage ?: "خطأ في قراءة البيانات"}",
                    AppErrorFormatter.exceptionCode("LEGACY-IMPORT-EXEC", t)
                )
            )
        } finally {
            cleanupInspectedBackup(inspected)
            tempReadDir.deleteRecursively()
            operationInProgress.set(false)
        }
    }

    private fun queryDisplayName(context: Context, uri: Uri): String {
        return try {
            var name = ""
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx != -1) {
                        name = cursor.getString(idx).orEmpty()
                    }
                }
            }
            name
        } catch (_: Exception) {
            ""
        }
    }
}
