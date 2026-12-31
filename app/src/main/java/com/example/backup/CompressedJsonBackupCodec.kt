package com.example.backup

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
import com.example.sync.MoneyUtils
import com.example.util.SalaryCalculationEngine
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

data class GzipJsonWorkerPayload(
    val workerName: String,
    val employeeName: String,
    val isArchived: Boolean = false,
    val deletedSpendingDates: List<String> = emptyList(),
    val settings: SalarySettings,
    val transactions: List<Transaction>,
    val salaryHistories: List<SalaryHistory>,
    val leaves: List<LeaveRecord>,
    val pieceTypes: List<PieceType>,
    val currencies: List<CurrencyItem>,
    val spendingHistories: List<SpendingHistory> = emptyList(),
    val accountClosures: List<com.example.util.AccountClosure> = emptyList(),
    val shiftAbsenceSnapshotsJson: String? = null,
    val approvedReportDays: List<Long> = emptyList()
) {
    val activeOperationsCount: Int
        get() = transactions.count { !it.isDeleted } +
            salaryHistories.count { !it.isDeleted } +
            spendingHistories.count { !it.isDeleted } +
            leaves.count { !it.isDeleted } +
            pieceTypes.count { !it.isDeleted }
}

data class GzipJsonBackupPayload(
    val format: String = CompressedJsonBackupCodec.FORMAT_V2,
    val version: Int = CompressedJsonBackupCodec.VERSION_V2,
    val createdAtMs: Long,
    val appVersion: String = BuildConfig.VERSION_NAME,
    val activeUser: String?,
    val alwaysOpenDefaultAccount: Boolean = false,
    val defaultAccountName: String? = null,
    val registeredUsers: List<String>,
    val archivedWorkers: List<String> = emptyList(),
    val workers: List<GzipJsonWorkerPayload>,
    val ownerUserId: String? = null,
    val ownerEmail: String? = null,
    val usedEmployeeNumbers: List<Int> = emptyList(),
    val nextEmployeeNumber: Int = 101,
    val companySettingsJson: String? = null,
    val individualWorkSchedulesJson: String? = null,
    val enterpriseWorkSchedulesJson: String? = null,
    val individualWorkShiftsJson: String? = null,
    val enterpriseWorkShiftsJson: String? = null,
    val individualShiftDistributionMode: String? = null,
    val enterpriseShiftDistributionMode: String? = null,
    val individualShiftDistributionModeUpdatedAt: Long = 0L,
    val enterpriseShiftDistributionModeUpdatedAt: Long = 0L
)

object CompressedJsonBackupCodec {
    const val FORMAT_V2 = "SMART_WORKER_GZIP_JSON_V2"
    const val VERSION_V2 = 2
    const val EXTENSION_JSON_GZ = ".json.gz"

    fun isGzipHeader(header: ByteArray, readLen: Int): Boolean {
        return readLen >= 2 &&
            header[0] == 0x1F.toByte() &&
            header[1] == 0x8B.toByte()
    }

    fun compressJsonToGzip(jsonString: String): ByteArray {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { gz ->
            gz.write(jsonString.toByteArray(Charsets.UTF_8))
        }
        return baos.toByteArray()
    }

    const val MAX_DECOMPRESSED_BYTES = 50L * 1024L * 1024L // 50 MB hard cap
    const val MAX_COMPRESSION_RATIO = 50L // Reject > 50:1 expansion ratio (gzip bomb protection)

    private fun readGzipWithLimits(inputStream: java.io.InputStream, compressedSizeBytes: Long): String {
        val maxAllowedByRatio = if (compressedSizeBytes > 1024L) {
            minOf(MAX_DECOMPRESSED_BYTES, compressedSizeBytes * MAX_COMPRESSION_RATIO)
        } else {
            MAX_DECOMPRESSED_BYTES
        }
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var totalRead = 0L
        GZIPInputStream(inputStream).use { gz ->
            while (true) {
                val read = gz.read(buffer)
                if (read < 0) break
                totalRead += read
                if (totalRead > MAX_DECOMPRESSED_BYTES || totalRead > maxAllowedByRatio) {
                    throw SecurityException("تم رفض الملف المضغوط: حجم البيانات بعد فك الضغط يتجاوز الحد الآمن.")
                }
                out.write(buffer, 0, read)
            }
        }
        return out.toString(Charsets.UTF_8.name()).trimStart('\uFEFF')
    }

    fun decompressGzipToJson(gzipBytes: ByteArray): String {
        return readGzipWithLimits(ByteArrayInputStream(gzipBytes), gzipBytes.size.toLong())
    }

    fun decompressGzipFileToJson(file: File): String {
        return readGzipWithLimits(FileInputStream(file).buffered(), file.length())
    }

    fun encodeToGzipBytes(payload: GzipJsonBackupPayload): ByteArray {
        return compressJsonToGzip(encodeToJson(payload))
    }

    fun encodeToJson(payload: GzipJsonBackupPayload): String {
        val root = JSONObject().apply {
            put("format", FORMAT_V2)
            put("version", VERSION_V2)
            put("createdAtMs", payload.createdAtMs)
            put("appVersion", payload.appVersion)
            put("activeUser", payload.activeUser ?: "")
            put("alwaysOpenDefaultAccount", payload.alwaysOpenDefaultAccount)
            put("defaultAccountName", payload.defaultAccountName ?: "")
            put("registeredUsers", JSONArray(payload.registeredUsers))
            put("archivedWorkers", JSONArray(payload.archivedWorkers))
            payload.ownerUserId?.trim()?.takeIf { it.isNotBlank() }?.let { put("ownerUserId", it) }
            payload.ownerEmail?.trim()?.takeIf { it.isNotBlank() }?.let { put("ownerEmail", it) }
            if (payload.usedEmployeeNumbers.isNotEmpty()) {
                put("usedEmployeeNumbers", JSONArray(payload.usedEmployeeNumbers.distinct().sorted()))
            }
            put("nextEmployeeNumber", payload.nextEmployeeNumber.coerceAtLeast(101))
            payload.companySettingsJson?.trim()?.takeIf { it.isNotBlank() }?.let { put("companySettingsJson", it) }
            payload.individualWorkSchedulesJson?.trim()?.takeIf { it.isNotBlank() }?.let { put("individualWorkSchedulesJson", it) }
            payload.enterpriseWorkSchedulesJson?.trim()?.takeIf { it.isNotBlank() }?.let { put("enterpriseWorkSchedulesJson", it) }
            payload.individualWorkShiftsJson?.trim()?.takeIf { it.isNotBlank() }?.let { put("individualWorkShiftsJson", it) }
            payload.enterpriseWorkShiftsJson?.trim()?.takeIf { it.isNotBlank() }?.let { put("enterpriseWorkShiftsJson", it) }
            payload.individualShiftDistributionMode?.trim()?.takeIf { it.isNotBlank() }?.let { put("individualShiftDistributionMode", it) }
            payload.enterpriseShiftDistributionMode?.trim()?.takeIf { it.isNotBlank() }?.let { put("enterpriseShiftDistributionMode", it) }
            if (payload.individualShiftDistributionModeUpdatedAt > 0L) {
                put("individualShiftDistributionModeUpdatedAt", payload.individualShiftDistributionModeUpdatedAt)
            }
            if (payload.enterpriseShiftDistributionModeUpdatedAt > 0L) {
                put("enterpriseShiftDistributionModeUpdatedAt", payload.enterpriseShiftDistributionModeUpdatedAt)
            }

            val workersArr = JSONArray()
            payload.workers.forEach { w ->
                val s = w.settings
                val sJson = JSONObject().apply {
                    put("monthlySalary", s.monthlySalary)
                    put("startWorkDate", s.startWorkDate)
                    if (s.stopWorkDate != null) put("stopWorkDate", s.stopWorkDate) else put("stopWorkDate", JSONObject.NULL)
                    put("currency", s.currency)
                    put("standardSpendingAmount", s.standardSpendingAmount)
                    put("priorAbsenceCount", s.priorAbsenceCount)
                    put("priorSpendingsAmount", s.priorSpendingsAmount)
                    put("priorDrawsAmount", s.priorDrawsAmount)
                    put("dailyReminderEnabled", s.dailyReminderEnabled)
                    put("dailyReminderHour", s.dailyReminderHour)
                    put("dailyReminderMinute", s.dailyReminderMinute)
                    put("employeeName", w.workerName)
                    put("voiceEnabled", s.voiceEnabled)
                    put("openingBalance", s.openingBalance)
                    put("autoAddDailySpending", s.autoAddDailySpending)
                    put("isSpendingDeductedFromSalary", s.isSpendingDeductedFromSalary)
                    put("isWorkPaused", s.isWorkPaused)
                    put("themeMode", s.themeMode)
                    put("appLanguage", s.appLanguage)
                    put("workMode", s.workMode)
                    put("employeeNumber", s.employeeNumber)
                    put("contactPhone", s.contactPhone)
                    put("contactEmail", s.contactEmail)
                    put("employeeNotes", s.employeeNotes)
                    put("updatedAt", s.updatedAt)
                }

                val curArr = JSONArray()
                w.currencies.forEach { c ->
                    curArr.put(
                        JSONObject().apply {
                            put("id", c.id)
                            put("name", c.name)
                            put("symbol", c.symbol)
                            put("flag", c.flag)
                            put("isCustom", c.isCustom)
                        }
                    )
                }

                val txArr = JSONArray()
                w.transactions.forEach { tx ->
                    txArr.put(
                        JSONObject().apply {
                            put("clientUuid", tx.clientUuid)
                            put("type", tx.type)
                            put("amount", tx.amount)
                            put("timestamp", tx.timestamp)
                            put("voiceNotePath", tx.voiceNotePath ?: "")
                            put("voiceText", tx.voiceText ?: "")
                            put("pieceName", tx.pieceName ?: "")
                            put("pieceQuantity", tx.pieceQuantity)
                            put("pieceUnitPrice", tx.pieceUnitPrice)
                            put("withSpending", tx.withSpending)
                            if (!tx.lockedClosureUuid.isNullOrBlank()) {
                                put("lockedClosureUuid", tx.lockedClosureUuid)
                            }
                            put("updatedAt", tx.updatedAt)
                            put("isDeleted", tx.isDeleted)
                        }
                    )
                }

                val shArr = JSONArray()
                w.salaryHistories.forEach { sh ->
                    shArr.put(
                        JSONObject().apply {
                            put("clientUuid", sh.clientUuid)
                            put("monthlySalary", sh.monthlySalary)
                            put("dailyRate", sh.dailyRate)
                            put("effectiveStartDate", sh.effectiveStartDate)
                            put("note", sh.note)
                            put("updatedAt", sh.updatedAt)
                            put("isDeleted", sh.isDeleted)
                        }
                    )
                }

                val sphArr = JSONArray()
                w.spendingHistories.forEach { sp ->
                    sphArr.put(
                        JSONObject().apply {
                            put("clientUuid", sp.clientUuid)
                            put("dailyAmount", sp.dailyAmount)
                            put("effectiveStartDate", sp.effectiveStartDate)
                            put("note", sp.note)
                            put("updatedAt", sp.updatedAt)
                            put("isDeleted", sp.isDeleted)
                        }
                    )
                }

                val lvArr = JSONArray()
                w.leaves.forEach { lv ->
                    lvArr.put(
                        JSONObject().apply {
                            put("clientUuid", lv.clientUuid)
                            put("startDate", lv.startDate)
                            if (lv.endDate != null) put("endDate", lv.endDate) else put("endDate", JSONObject.NULL)
                            put("reason", lv.reason)
                            put("createdAt", lv.createdAt)
                            put("updatedAt", lv.updatedAt)
                            put("isDeleted", lv.isDeleted)
                        }
                    )
                }

                val ptArr = JSONArray()
                w.pieceTypes.forEach { pt ->
                    ptArr.put(
                        JSONObject().apply {
                            put("clientUuid", pt.clientUuid)
                            put("name", pt.name)
                            put("unitPrice", pt.unitPrice)
                            put("createdAt", pt.createdAt)
                            put("updatedAt", pt.updatedAt)
                            put("isDeleted", pt.isDeleted)
                        }
                    )
                }

                workersArr.put(
                    JSONObject().apply {
                        put("workerName", w.workerName)
                        put("employeeName", w.employeeName)
                        put("isArchived", w.isArchived)
                        put("deletedSpendingDates", JSONArray(w.deletedSpendingDates))
                        put("settings", sJson)
                        put("currencies", curArr)
                        put("transactions", txArr)
                        put("salaryHistories", shArr)
                        put("spendingHistories", sphArr)
                        put("leaves", lvArr)
                        put("pieceTypes", ptArr)
                        if (w.accountClosures.isNotEmpty()) {
                            put("accountClosures", JSONArray().apply {
                                w.accountClosures.forEach { put(it.toJson()) }
                            })
                        }
                        w.shiftAbsenceSnapshotsJson?.trim()?.takeIf { it.isNotBlank() }?.let {
                            put("shiftAbsenceSnapshotsJson", it)
                        }
                        if (w.approvedReportDays.isNotEmpty()) {
                            put("approvedReportDays", JSONArray(w.approvedReportDays.filter { it > 0L }.distinct().sorted()))
                        }
                    }
                )
            }
            put("workers", workersArr)
        }
        return root.toString()
    }

    fun decodeFromJson(jsonText: String): GzipJsonBackupPayload {
        val root = JSONObject(jsonText.trimStart('\uFEFF'))
        val format = root.optString("format", "")
        require(format == FORMAT_V2) { "صيغة النسخة المضغوطة غير مدعومة ($format)." }

        val workersArr = root.optJSONArray("workers")
            ?: throw IllegalArgumentException("النسخة الاحتياطية لا تحتوي على قائمة العمال.")

        val regUsers = mutableListOf<String>()
        root.optJSONArray("registeredUsers")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optString(i).trim().takeIf { it.isNotBlank() }?.let { regUsers.add(it) }
            }
        }
        val archivedWorkers = mutableListOf<String>()
        root.optJSONArray("archivedWorkers")?.let { arr ->
            for (i in 0 until arr.length()) {
                arr.optString(i).trim().takeIf { it.isNotBlank() }?.let { archivedWorkers.add(it) }
            }
        }

        val workers = mutableListOf<GzipJsonWorkerPayload>()
        for (i in 0 until workersArr.length()) {
            val wObj = workersArr.optJSONObject(i) ?: continue
            val workerName = wObj.optString("workerName", "").trim()
            if (workerName.isBlank()) continue
            val employeeName = wObj.optString("employeeName", workerName).trim().ifBlank { workerName }
            val isArchived = wObj.optBoolean("isArchived", archivedWorkers.any { it.equals(workerName, ignoreCase = true) })

            val deletedDates = mutableListOf<String>()
            wObj.optJSONArray("deletedSpendingDates")?.let { arr ->
                for (j in 0 until arr.length()) {
                    arr.optString(j).trim().takeIf { it.isNotBlank() }?.let { deletedDates.add(it) }
                }
            }

            val sObj = wObj.optJSONObject("settings") ?: JSONObject()
            val settings = SalarySettings(
                id = 1,
                monthlySalary = sObj.optDouble("monthlySalary", 150000.0),
                startWorkDate = sObj.optLong("startWorkDate", System.currentTimeMillis()),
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
                employeeName = workerName,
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
                updatedAt = sObj.optLong("updatedAt", root.optLong("createdAtMs", System.currentTimeMillis())),
                syncState = "PENDING"
            )

            val currencies = mutableListOf<CurrencyItem>()
            wObj.optJSONArray("currencies")?.let { cArr ->
                for (j in 0 until cArr.length()) {
                    val c = cArr.optJSONObject(j) ?: continue
                    val id = c.optString("id", "").trim()
                    val name = c.optString("name", "").trim()
                    if (id.isNotBlank() && name.isNotBlank()) {
                        currencies.add(
                            CurrencyItem(
                                id = id,
                                name = name,
                                symbol = c.optString("symbol", name.take(3)),
                                flag = c.optString("flag", "💱"),
                                isCustom = c.optBoolean("isCustom", false)
                            )
                        )
                    }
                }
            }

            val transactions = mutableListOf<Transaction>()
            wObj.optJSONArray("transactions")?.let { txArr ->
                for (j in 0 until txArr.length()) {
                    val t = txArr.optJSONObject(j) ?: continue
                    val type = t.optString("type", "").trim()
                    if (type.isBlank()) continue
                    val uuid = t.optString("clientUuid", "").trim().ifBlank { UUID.randomUUID().toString() }
                    transactions.add(
                        Transaction(
                            id = 0,
                            type = type,
                            amount = t.optDouble("amount", 0.0),
                            timestamp = t.optLong("timestamp", System.currentTimeMillis()),
                            voiceNotePath = t.optString("voiceNotePath", "").takeIf { it.isNotBlank() },
                            voiceText = t.optString("voiceText", "").takeIf { it.isNotBlank() },
                            pieceName = t.optString("pieceName", "").takeIf { it.isNotBlank() },
                            pieceQuantity = t.optDouble("pieceQuantity", 0.0),
                            pieceUnitPrice = t.optDouble("pieceUnitPrice", 0.0),
                            clientUuid = uuid,
                            updatedAt = t.optLong("updatedAt", settings.updatedAt),
                            syncState = "PENDING",
                            isDeleted = t.optBoolean("isDeleted", false),
                            withSpending = t.optBoolean("withSpending", true),
                            lockedClosureUuid = t.optString("lockedClosureUuid", "").trim().takeIf { it.isNotBlank() }
                        )
                    )
                }
            }

            val salaryHistories = mutableListOf<SalaryHistory>()
            wObj.optJSONArray("salaryHistories")?.let { shArr ->
                for (j in 0 until shArr.length()) {
                    val sh = shArr.optJSONObject(j) ?: continue
                    val uuid = sh.optString("clientUuid", "").trim().ifBlank { UUID.randomUUID().toString() }
                    val monthly = sh.optDouble("monthlySalary", 0.0)
                    salaryHistories.add(
                        SalaryHistory(
                            id = 0,
                            monthlySalary = monthly,
                            dailyRate = sh.optDouble("dailyRate", monthly / 30.0),
                            effectiveStartDate = sh.optLong("effectiveStartDate", settings.startWorkDate),
                            note = sh.optString("note", ""),
                            clientUuid = uuid,
                            updatedAt = sh.optLong("updatedAt", settings.updatedAt),
                            syncState = "PENDING",
                            isDeleted = sh.optBoolean("isDeleted", false)
                        )
                    )
                }
            }

            val spendingHistories = mutableListOf<SpendingHistory>()
            wObj.optJSONArray("spendingHistories")?.let { sphArr ->
                for (j in 0 until sphArr.length()) {
                    val sp = sphArr.optJSONObject(j) ?: continue
                    val uuid = sp.optString("clientUuid", "").trim().ifBlank { UUID.randomUUID().toString() }
                    spendingHistories.add(
                        SpendingHistory(
                            id = 0,
                            dailyAmount = sp.optDouble("dailyAmount", 0.0),
                            effectiveStartDate = sp.optLong("effectiveStartDate", settings.startWorkDate),
                            note = sp.optString("note", ""),
                            clientUuid = uuid,
                            updatedAt = sp.optLong("updatedAt", settings.updatedAt),
                            syncState = "PENDING",
                            isDeleted = sp.optBoolean("isDeleted", false)
                        )
                    )
                }
            }

            val leaves = mutableListOf<LeaveRecord>()
            wObj.optJSONArray("leaves")?.let { lvArr ->
                for (j in 0 until lvArr.length()) {
                    val lv = lvArr.optJSONObject(j) ?: continue
                    val uuid = lv.optString("clientUuid", "").trim().ifBlank { UUID.randomUUID().toString() }
                    leaves.add(
                        LeaveRecord(
                            id = 0,
                            startDate = lv.optLong("startDate", settings.startWorkDate),
                            endDate = if (lv.has("endDate") && !lv.isNull("endDate")) lv.optLong("endDate").takeIf { it > 0L } else null,
                            reason = lv.optString("reason", "إجازة"),
                            createdAt = lv.optLong("createdAt", settings.updatedAt),
                            clientUuid = uuid,
                            updatedAt = lv.optLong("updatedAt", settings.updatedAt),
                            syncState = "PENDING",
                            isDeleted = lv.optBoolean("isDeleted", false)
                        )
                    )
                }
            }

            val pieceTypes = mutableListOf<PieceType>()
            wObj.optJSONArray("pieceTypes")?.let { ptArr ->
                for (j in 0 until ptArr.length()) {
                    val pt = ptArr.optJSONObject(j) ?: continue
                    val name = pt.optString("name", "").trim()
                    if (name.isBlank()) continue
                    val uuid = pt.optString("clientUuid", "").trim().ifBlank { UUID.randomUUID().toString() }
                    pieceTypes.add(
                        PieceType(
                            id = 0,
                            name = name,
                            unitPrice = pt.optDouble("unitPrice", 0.0),
                            createdAt = pt.optLong("createdAt", settings.updatedAt),
                            clientUuid = uuid,
                            updatedAt = pt.optLong("updatedAt", settings.updatedAt),
                            syncState = "PENDING",
                            isDeleted = pt.optBoolean("isDeleted", false)
                        )
                    )
                }
            }

            val accountClosures = mutableListOf<com.example.util.AccountClosure>()
            wObj.optJSONArray("accountClosures")?.let { acArr ->
                for (j in 0 until acArr.length()) {
                    com.example.util.AccountClosure.fromJson(acArr.optJSONObject(j))?.let { accountClosures.add(it) }
                }
            }

            workers.add(
                GzipJsonWorkerPayload(
                    workerName = workerName,
                    employeeName = employeeName,
                    isArchived = isArchived,
                    deletedSpendingDates = deletedDates,
                    settings = settings,
                    transactions = transactions,
                    salaryHistories = salaryHistories,
                    leaves = leaves,
                    pieceTypes = pieceTypes,
                    currencies = currencies,
                    spendingHistories = spendingHistories,
                    accountClosures = accountClosures,
                    shiftAbsenceSnapshotsJson = wObj.optString("shiftAbsenceSnapshotsJson", "").trim().takeIf { it.isNotBlank() },
                    approvedReportDays = buildList {
                        wObj.optJSONArray("approvedReportDays")?.let { arr ->
                            for (j in 0 until arr.length()) {
                                val dayMs = arr.optLong(j, 0L)
                                if (dayMs > 0L) add(dayMs)
                            }
                        }
                    }.distinct().sorted()
                )
            )
        }

        if (workers.isEmpty()) {
            throw IllegalArgumentException("لم يتم العثور على أي حساب عامل صالح داخل النسخة المضغوطة.")
        }

        val usedNumbers = mutableListOf<Int>()
        root.optJSONArray("usedEmployeeNumbers")?.let { arr ->
            for (i in 0 until arr.length()) {
                val n = arr.optInt(i, 0)
                if (n >= 101) usedNumbers.add(n)
            }
        }
        val resolvedRegUsers = if (regUsers.isNotEmpty()) regUsers else workers.map { it.workerName }
        return GzipJsonBackupPayload(
            format = format,
            version = root.optInt("version", VERSION_V2),
            createdAtMs = root.optLong("createdAtMs", System.currentTimeMillis()),
            appVersion = root.optString("appVersion", BuildConfig.VERSION_NAME),
            activeUser = root.optString("activeUser", "").trim().takeIf { it.isNotBlank() },
            alwaysOpenDefaultAccount = root.optBoolean("alwaysOpenDefaultAccount", false),
            defaultAccountName = root.optString("defaultAccountName", "").trim().takeIf { it.isNotBlank() },
            registeredUsers = resolvedRegUsers,
            archivedWorkers = archivedWorkers,
            workers = workers,
            ownerUserId = root.optString("ownerUserId", "").trim().takeIf { it.isNotBlank() },
            ownerEmail = root.optString("ownerEmail", "").trim().takeIf { it.isNotBlank() },
            usedEmployeeNumbers = usedNumbers.distinct().sorted(),
            nextEmployeeNumber = root.optInt("nextEmployeeNumber", 101).coerceAtLeast(101),
            companySettingsJson = root.optString("companySettingsJson", "").trim().takeIf { it.isNotBlank() },
            individualWorkSchedulesJson = root.optString("individualWorkSchedulesJson", "").trim().takeIf { it.isNotBlank() },
            enterpriseWorkSchedulesJson = root.optString("enterpriseWorkSchedulesJson", "").trim().takeIf { it.isNotBlank() },
            individualWorkShiftsJson = root.optString("individualWorkShiftsJson", "").trim().takeIf { it.isNotBlank() },
            enterpriseWorkShiftsJson = root.optString("enterpriseWorkShiftsJson", "").trim().takeIf { it.isNotBlank() },
            individualShiftDistributionMode = root.optString("individualShiftDistributionMode", "").trim().takeIf { it.isNotBlank() },
            enterpriseShiftDistributionMode = root.optString("enterpriseShiftDistributionMode", "").trim().takeIf { it.isNotBlank() },
            individualShiftDistributionModeUpdatedAt = root.optLong("individualShiftDistributionModeUpdatedAt", 0L).coerceAtLeast(0L),
            enterpriseShiftDistributionModeUpdatedAt = root.optLong("enterpriseShiftDistributionModeUpdatedAt", 0L).coerceAtLeast(0L)
        )
    }

    fun transactionNaturalKey(tx: Transaction): String {
        val sec = tx.timestamp / 1000L
        val amt = MoneyUtils.roundMoney2(tx.amount)
        val piece = tx.pieceName.orEmpty().trim().lowercase(Locale.US)
        val note = tx.voiceText.orEmpty().trim().lowercase(Locale.US)
        val spendingSuffix = if (tx.type == "ABSENCE" && !tx.withSpending) "|no_spending" else ""
        return "${tx.type.trim().uppercase(Locale.US)}|$sec|$amt|$piece|$note$spendingSuffix"
    }

    fun salaryHistoryNaturalKey(sh: SalaryHistory): String {
        val day = SalaryCalculationEngine.startOfDayMs(sh.effectiveStartDate)
        return "$day|${MoneyUtils.roundMoney2(sh.monthlySalary)}"
    }

    fun spendingHistoryNaturalKey(sp: SpendingHistory): String {
        val day = SalaryCalculationEngine.startOfDayMs(sp.effectiveStartDate)
        return "$day|${MoneyUtils.roundMoney2(sp.dailyAmount)}"
    }

    fun leaveNaturalKey(lv: LeaveRecord): String {
        val start = SalaryCalculationEngine.startOfDayMs(lv.startDate)
        val end = lv.endDate?.let { SalaryCalculationEngine.startOfDayMs(it) } ?: -1L
        return "$start|$end|${lv.reason.trim().lowercase(Locale.US)}"
    }

    fun pieceTypeNaturalKey(pt: PieceType): String {
        return "${pt.name.trim().lowercase(Locale.US)}|${MoneyUtils.roundMoney2(pt.unitPrice)}"
    }

    private fun shouldReplaceExisting(
        existingUpdatedAt: Long,
        existingIsDeleted: Boolean,
        incomingUpdatedAt: Long,
        incomingIsDeleted: Boolean
    ): Boolean {
        return when {
            incomingUpdatedAt > existingUpdatedAt -> true
            incomingUpdatedAt == existingUpdatedAt && incomingIsDeleted && !existingIsDeleted -> true
            else -> false
        }
    }

    suspend fun mergeWorkerIntoRoomDb(
        roomDb: AppDatabase,
        workerName: String,
        incomingSettings: SalarySettings?,
        incomingCurrencies: List<CurrencyItem>,
        incomingTransactions: List<Transaction>,
        incomingHistories: List<SalaryHistory>,
        incomingLeaves: List<LeaveRecord>,
        incomingPieceTypes: List<PieceType>,
        syncStateForRestored: String = "PENDING",
        incomingSpendingHistories: List<SpendingHistory> = emptyList(),
        incomingAccountClosures: List<com.example.util.AccountClosure> = emptyList()
    ): Int {
        // 0) Restore & merge immutable Account Closures FIRST so local locked periods stay protected
        val closureDao = roomDb.accountClosureDao()
        val preExistingClosures = closureDao.getAllClosuresDirect()
            .map { com.example.util.AccountClosure.fromEntity(it) }
        val preExistingLockedCutoffMs = com.example.util.AccountClosureGuard.latestClosedCutoffMs(preExistingClosures)
        incomingAccountClosures.forEach { cl ->
            closureDao.insertIfAbsent(cl.copy(syncState = syncStateForRestored).toEntity())
        }

        // 1) Settings LWW (always overwrite blank placeholder row from uninitialized default DB)
        val existingSettings = roomDb.salaryDao().getSalarySettingsDirect()
        if (incomingSettings != null) {
            if (existingSettings == null ||
                existingSettings.employeeName.isBlank() ||
                incomingSettings.updatedAt >= existingSettings.updatedAt
            ) {
                roomDb.salaryDao().insertOrUpdateSalarySettings(
                    incomingSettings.copy(
                        id = 1,
                        employeeName = workerName,
                        securityPin = "",
                        voiceEnabled = existingSettings?.voiceEnabled ?: false,
                        themeMode = existingSettings?.themeMode ?: com.example.util.AppPreferencesStore.DEFAULT_THEME_MODE,
                        appLanguage = existingSettings?.appLanguage ?: com.example.util.AppPreferencesStore.DEFAULT_LANGUAGE,
                        syncState = syncStateForRestored
                    )
                )
            }
        } else if (existingSettings == null) {
            roomDb.salaryDao().insertOrUpdateSalarySettings(SalarySettings(id = 1, employeeName = workerName))
        }

        // 2) Currencies deduped by id and lowercase name
        if (roomDb.currencyDao().getCurrencyCount() == 0) {
            roomDb.currencyDao().insertCurrencies(SalaryRepository.DEFAULT_CURRENCIES)
        }
        val existingCurrencies = roomDb.currencyDao().getAllCurrenciesDirect()
        val seenCurIds = existingCurrencies.map { it.id.trim().lowercase(Locale.US) }.toMutableSet()
        val seenCurNames = existingCurrencies.map { it.name.trim().lowercase(Locale.US) }.toMutableSet()
        incomingCurrencies.forEach { cur ->
            val idKey = cur.id.trim().lowercase(Locale.US)
            val nameKey = cur.name.trim().lowercase(Locale.US)
            if (idKey.isNotBlank() && nameKey.isNotBlank() && !seenCurIds.contains(idKey) && !seenCurNames.contains(nameKey)) {
                roomDb.currencyDao().insertCurrency(cur)
                seenCurIds.add(idKey)
                seenCurNames.add(nameKey)
            }
        }

        // 3) Deduplicate & merge Transactions
        val txDao = roomDb.transactionDao()
        val existingTxList = txDao.getAllTransactionsIncludingDeletedDirect()
        val txByUuid = linkedMapOf<String, Transaction>()
        val txByNatural = linkedMapOf<String, Transaction>()
        existingTxList.forEach { row ->
            val nat = transactionNaturalKey(row)
            val prevNat = txByNatural[nat]
            if (prevNat != null && prevNat.id != row.id) {
                // Clean pre-existing duplicate row inside local Room
                val keepNew = shouldReplaceExisting(prevNat.updatedAt, prevNat.isDeleted, row.updatedAt, row.isDeleted)
                if (keepNew) {
                    txDao.deleteTransactionById(prevNat.id)
                    txByUuid.remove(prevNat.clientUuid)
                    txByUuid[row.clientUuid] = row
                    txByNatural[nat] = row
                } else {
                    txDao.deleteTransactionById(row.id)
                }
            } else {
                txByUuid[row.clientUuid] = row
                txByNatural[nat] = row
            }
        }
        incomingTransactions.forEach { inc ->
            val incNorm = inc.copy(
                amount = if (inc.type == "ABSENCE") inc.amount else MoneyUtils.roundMoney2(inc.amount),
                syncState = syncStateForRestored
            )
            val nat = transactionNaturalKey(incNorm)
            val match = txByUuid[incNorm.clientUuid] ?: txByNatural[nat]
            val isPreLocked = preExistingLockedCutoffMs != null && incNorm.timestamp <= preExistingLockedCutoffMs
            if (match == null) {
                if (isPreLocked && incNorm.lockedClosureUuid.isNullOrBlank()) {
                    // Protect already-locked local period from injecting unlocked transactions during merge restore
                    return@forEach
                }
                val newId = txDao.insertTransaction(incNorm.copy(id = 0)).toInt()
                val inserted = incNorm.copy(id = newId)
                txByUuid[inserted.clientUuid] = inserted
                txByNatural[nat] = inserted
            } else {
                val matchIsLocked = !match.lockedClosureUuid.isNullOrBlank() ||
                    (preExistingLockedCutoffMs != null && match.timestamp <= preExistingLockedCutoffMs)
                if (matchIsLocked) {
                    return@forEach
                }
                if (shouldReplaceExisting(match.updatedAt, match.isDeleted, incNorm.updatedAt, incNorm.isDeleted)) {
                    val merged = incNorm.copy(id = match.id, clientUuid = match.clientUuid)
                    txDao.insertTransaction(merged)
                    txByUuid[merged.clientUuid] = merged
                    txByNatural[nat] = merged
                }
            }
        }

        // 4) Deduplicate & merge SalaryHistories
        val shDao = roomDb.salaryHistoryDao()
        val existingShList = shDao.getAllSalaryHistoriesIncludingDeletedDirect()
        val shByUuid = linkedMapOf<String, SalaryHistory>()
        val shByNatural = linkedMapOf<String, SalaryHistory>()
        existingShList.forEach { row ->
            val nat = salaryHistoryNaturalKey(row)
            val prevNat = shByNatural[nat]
            if (prevNat != null && prevNat.id != row.id) {
                val keepNew = shouldReplaceExisting(prevNat.updatedAt, prevNat.isDeleted, row.updatedAt, row.isDeleted)
                if (keepNew) {
                    shDao.deleteSalaryHistoryById(prevNat.id)
                    shByUuid.remove(prevNat.clientUuid)
                    shByUuid[row.clientUuid] = row
                    shByNatural[nat] = row
                } else {
                    shDao.deleteSalaryHistoryById(row.id)
                }
            } else {
                shByUuid[row.clientUuid] = row
                shByNatural[nat] = row
            }
        }
        incomingHistories.forEach { inc ->
            val incNorm = inc.copy(syncState = syncStateForRestored)
            val nat = salaryHistoryNaturalKey(incNorm)
            val match = shByUuid[incNorm.clientUuid] ?: shByNatural[nat]
            if (match == null) {
                val newId = shDao.insertSalaryHistory(incNorm.copy(id = 0)).toInt()
                val inserted = incNorm.copy(id = newId)
                shByUuid[inserted.clientUuid] = inserted
                shByNatural[nat] = inserted
            } else if (shouldReplaceExisting(match.updatedAt, match.isDeleted, incNorm.updatedAt, incNorm.isDeleted)) {
                val merged = incNorm.copy(id = match.id, clientUuid = match.clientUuid)
                shDao.insertSalaryHistory(merged)
                shByUuid[merged.clientUuid] = merged
                shByNatural[nat] = merged
            }
        }

        // 4b) Deduplicate & merge SpendingHistories
        val sphDao = roomDb.spendingHistoryDao()
        val existingSphList = sphDao.getAllSpendingHistoriesIncludingDeletedDirect()
        val sphByUuid = linkedMapOf<String, SpendingHistory>()
        val sphByNatural = linkedMapOf<String, SpendingHistory>()
        existingSphList.forEach { row ->
            val nat = spendingHistoryNaturalKey(row)
            val prevNat = sphByNatural[nat]
            if (prevNat != null && prevNat.id != row.id) {
                val keepNew = shouldReplaceExisting(prevNat.updatedAt, prevNat.isDeleted, row.updatedAt, row.isDeleted)
                if (keepNew) {
                    sphDao.deleteSpendingHistoryById(prevNat.id)
                    sphByUuid.remove(prevNat.clientUuid)
                    sphByUuid[row.clientUuid] = row
                    sphByNatural[nat] = row
                } else {
                    sphDao.deleteSpendingHistoryById(row.id)
                }
            } else {
                sphByUuid[row.clientUuid] = row
                sphByNatural[nat] = row
            }
        }
        incomingSpendingHistories.forEach { inc ->
            val incNorm = inc.copy(syncState = syncStateForRestored)
            val nat = spendingHistoryNaturalKey(incNorm)
            val match = sphByUuid[incNorm.clientUuid] ?: sphByNatural[nat]
            if (match == null) {
                val newId = sphDao.insertSpendingHistory(incNorm.copy(id = 0)).toInt()
                val inserted = incNorm.copy(id = newId)
                sphByUuid[inserted.clientUuid] = inserted
                sphByNatural[nat] = inserted
            } else if (shouldReplaceExisting(match.updatedAt, match.isDeleted, incNorm.updatedAt, incNorm.isDeleted)) {
                val merged = incNorm.copy(id = match.id, clientUuid = match.clientUuid)
                sphDao.insertSpendingHistory(merged)
                sphByUuid[merged.clientUuid] = merged
                sphByNatural[nat] = merged
            }
        }

        // 5) Deduplicate & merge Leaves
        val lvDao = roomDb.leaveDao()
        val existingLvList = lvDao.getAllLeavesIncludingDeletedDirect()
        val lvByUuid = linkedMapOf<String, LeaveRecord>()
        val lvByNatural = linkedMapOf<String, LeaveRecord>()
        existingLvList.forEach { row ->
            val nat = leaveNaturalKey(row)
            val prevNat = lvByNatural[nat]
            if (prevNat != null && prevNat.id != row.id) {
                val keepNew = shouldReplaceExisting(prevNat.updatedAt, prevNat.isDeleted, row.updatedAt, row.isDeleted)
                if (keepNew) {
                    lvDao.deleteLeaveById(prevNat.id)
                    lvByUuid.remove(prevNat.clientUuid)
                    lvByUuid[row.clientUuid] = row
                    lvByNatural[nat] = row
                } else {
                    lvDao.deleteLeaveById(row.id)
                }
            } else {
                lvByUuid[row.clientUuid] = row
                lvByNatural[nat] = row
            }
        }
        incomingLeaves.forEach { inc ->
            val incNorm = inc.copy(syncState = syncStateForRestored)
            val nat = leaveNaturalKey(incNorm)
            val match = lvByUuid[incNorm.clientUuid] ?: lvByNatural[nat]
            if (match == null) {
                val newId = lvDao.insertLeave(incNorm.copy(id = 0)).toInt()
                val inserted = incNorm.copy(id = newId)
                lvByUuid[inserted.clientUuid] = inserted
                lvByNatural[nat] = inserted
            } else if (shouldReplaceExisting(match.updatedAt, match.isDeleted, incNorm.updatedAt, incNorm.isDeleted)) {
                val merged = incNorm.copy(id = match.id, clientUuid = match.clientUuid)
                lvDao.insertLeave(merged)
                lvByUuid[merged.clientUuid] = merged
                lvByNatural[nat] = merged
            }
        }

        // 6) Deduplicate & merge PieceTypes
        val ptDao = roomDb.pieceTypeDao()
        val existingPtList = ptDao.getAllPieceTypesIncludingDeletedDirect()
        val ptByUuid = linkedMapOf<String, PieceType>()
        val ptByNatural = linkedMapOf<String, PieceType>()
        existingPtList.forEach { row ->
            val nat = pieceTypeNaturalKey(row)
            val prevNat = ptByNatural[nat]
            if (prevNat != null && prevNat.id != row.id) {
                val keepNew = shouldReplaceExisting(prevNat.updatedAt, prevNat.isDeleted, row.updatedAt, row.isDeleted)
                if (keepNew) {
                    ptDao.deletePieceTypeById(prevNat.id)
                    ptByUuid.remove(prevNat.clientUuid)
                    ptByUuid[row.clientUuid] = row
                    ptByNatural[nat] = row
                } else {
                    ptDao.deletePieceTypeById(row.id)
                }
            } else {
                ptByUuid[row.clientUuid] = row
                ptByNatural[nat] = row
            }
        }
        incomingPieceTypes.forEach { inc ->
            val incNorm = inc.copy(syncState = syncStateForRestored)
            val nat = pieceTypeNaturalKey(incNorm)
            val match = ptByUuid[incNorm.clientUuid] ?: ptByNatural[nat]
            if (match == null) {
                val newId = ptDao.insertPieceType(incNorm.copy(id = 0)).toInt()
                val inserted = incNorm.copy(id = newId)
                ptByUuid[inserted.clientUuid] = inserted
                ptByNatural[nat] = inserted
            } else if (shouldReplaceExisting(match.updatedAt, match.isDeleted, incNorm.updatedAt, incNorm.isDeleted)) {
                val merged = incNorm.copy(id = match.id, clientUuid = match.clientUuid)
                ptDao.insertPieceType(merged)
                ptByUuid[merged.clientUuid] = merged
                ptByNatural[nat] = merged
            }
        }

        val txCount = txDao.getAllTransactionsDirect().count { !it.isDeleted }
        val shCount = shDao.getAllSalaryHistoriesDirect().count { !it.isDeleted }
        val sphCount = sphDao.getAllSpendingHistoriesDirect().count { !it.isDeleted }
        val lvCount = lvDao.getAllLeavesDirect().count { !it.isDeleted }
        val ptCount = ptDao.getAllPieceTypesDirect().count { !it.isDeleted }
        return txCount + shCount + sphCount + lvCount + ptCount
    }
}
