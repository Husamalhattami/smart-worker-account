package com.example.util

import android.content.SharedPreferences
import com.example.data.SalarySettings
import org.json.JSONObject

/**
 * Manages independent monotonic employee numbering (starting at 101),
 * duplicate/reuse prevention (including deleted and archived employees),
 * immutability after initial save, and deletion guardrails.
 */
object EmployeeRegistryManager {
    const val FIRST_EMPLOYEE_NUMBER = 101
    private const val KEY_NEXT_EMPLOYEE_NUMBER = "employee_next_number"
    private const val KEY_USED_EMPLOYEE_NUMBERS = "employee_used_numbers"
    private const val KEY_WORKER_EMPLOYEE_MAP = "employee_worker_number_map"

    sealed class NumberValidationResult {
        data class Valid(val number: Int) : NumberValidationResult()
        data class Invalid(val messageAr: String) : NumberValidationResult()
    }

    data class DeleteCheckResult(
        val canDelete: Boolean,
        val totalLinkedRecords: Int,
        val reasonAr: String
    )

    fun readUsedNumbers(prefs: SharedPreferences): MutableSet<Int> {
        val raw = prefs.getStringSet(KEY_USED_EMPLOYEE_NUMBERS, emptySet()).orEmpty()
        return raw.mapNotNull { it.trim().toIntOrNull() }
            .filter { it >= FIRST_EMPLOYEE_NUMBER }
            .toMutableSet()
    }

    fun readWorkerNumberMap(prefs: SharedPreferences): MutableMap<String, Int> {
        val jsonText = prefs.getString(KEY_WORKER_EMPLOYEE_MAP, null).orEmpty()
        if (jsonText.isBlank()) return mutableMapOf()
        return try {
            val obj = JSONObject(jsonText)
            val result = mutableMapOf<String, Int>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next().trim()
                val num = obj.optInt(key, 0)
                if (key.isNotBlank() && num >= FIRST_EMPLOYEE_NUMBER) {
                    result[key] = num
                }
            }
            result
        } catch (_: Exception) {
            mutableMapOf()
        }
    }

    private fun saveRegistryState(
        prefs: SharedPreferences,
        nextNumber: Int,
        usedNumbers: Set<Int>,
        workerMap: Map<String, Int>
    ) {
        val mapJson = JSONObject()
        workerMap.forEach { (k, v) -> mapJson.put(k, v) }
        prefs.edit()
            .putInt(KEY_NEXT_EMPLOYEE_NUMBER, nextNumber.coerceAtLeast(FIRST_EMPLOYEE_NUMBER))
            .putStringSet(KEY_USED_EMPLOYEE_NUMBERS, usedNumbers.map { it.toString() }.toSet())
            .putString(KEY_WORKER_EMPLOYEE_MAP, mapJson.toString())
            .apply()
    }

    fun getNextCounterValue(prefs: SharedPreferences): Int {
        return prefs.getInt(KEY_NEXT_EMPLOYEE_NUMBER, FIRST_EMPLOYEE_NUMBER)
            .coerceAtLeast(FIRST_EMPLOYEE_NUMBER)
    }

    fun getAssignedNumber(prefs: SharedPreferences, workerName: String): Int? {
        val normalized = workerName.trim()
        if (normalized.isBlank()) return null
        val map = readWorkerNumberMap(prefs)
        return map.entries.firstOrNull { it.key.equals(normalized, ignoreCase = true) }?.value
    }

    fun nextAvailableNumber(
        prefs: SharedPreferences,
        additionalExistingNumbers: Collection<Int> = emptySet()
    ): Int {
        val used = readUsedNumbers(prefs)
        val mapped = readWorkerNumberMap(prefs).values
        val allKnown = used + mapped + additionalExistingNumbers.filter { it >= FIRST_EMPLOYEE_NUMBER }
        val maxKnown = allKnown.maxOrNull() ?: (FIRST_EMPLOYEE_NUMBER - 1)
        val storedNext = getNextCounterValue(prefs)
        var candidate = maxOf(FIRST_EMPLOYEE_NUMBER, storedNext, maxKnown + 1)
        while (candidate in allKnown) {
            candidate++
        }
        return candidate
    }

    fun validateNumberForNewEmployee(
        prefs: SharedPreferences,
        requestedNumber: Int,
        additionalExistingNumbers: Collection<Int> = emptySet()
    ): NumberValidationResult {
        if (requestedNumber < FIRST_EMPLOYEE_NUMBER) {
            return NumberValidationResult.Invalid(
                "رقم الموظف يجب أن يبدأ من $FIRST_EMPLOYEE_NUMBER أو أعلى."
            )
        }
        val used = readUsedNumbers(prefs)
        val mapped = readWorkerNumberMap(prefs).values
        val allKnown = used + mapped + additionalExistingNumbers.filter { it >= FIRST_EMPLOYEE_NUMBER }
        if (requestedNumber in allKnown) {
            return NumberValidationResult.Invalid(
                "رقم الموظف ($requestedNumber) مستخدم مسبقاً أو محجوز لموظف مؤرشف/محذوف ولا يمكن إعادة استخدامه."
            )
        }
        return NumberValidationResult.Valid(requestedNumber)
    }

    /**
     * Permanently assigns and reserves an employee number.
     * If the worker already has a saved number (>= 101), returns it unchanged (immutable).
     */
    fun allocateOrGetLockedNumber(
        prefs: SharedPreferences,
        workerName: String,
        requestedNumber: Int? = null,
        existingSavedNumber: Int = 0,
        additionalExistingNumbers: Collection<Int> = emptySet()
    ): Result<Int> {
        val normalized = workerName.trim()
        if (normalized.isBlank()) {
            return Result.failure(IllegalArgumentException("اسم الموظف مطلوب."))
        }

        val used = readUsedNumbers(prefs)
        val workerMap = readWorkerNumberMap(prefs)
        val currentMappedKey = workerMap.keys.firstOrNull { it.equals(normalized, ignoreCase = true) }

        // Already locked once saved
        if (existingSavedNumber >= FIRST_EMPLOYEE_NUMBER) {
            used.add(existingSavedNumber)
            val keyToUse = currentMappedKey ?: normalized
            workerMap[keyToUse] = existingSavedNumber
            val next = maxOf(getNextCounterValue(prefs), existingSavedNumber + 1)
            saveRegistryState(prefs, next, used, workerMap)
            return Result.success(existingSavedNumber)
        }
        if (currentMappedKey != null) {
            val locked = workerMap[currentMappedKey]!!
            used.add(locked)
            val next = maxOf(getNextCounterValue(prefs), locked + 1)
            saveRegistryState(prefs, next, used, workerMap)
            return Result.success(locked)
        }

        val resolved = if (requestedNumber != null && requestedNumber > 0) {
            when (val check = validateNumberForNewEmployee(prefs, requestedNumber, additionalExistingNumbers)) {
                is NumberValidationResult.Valid -> check.number
                is NumberValidationResult.Invalid -> {
                    return Result.failure(IllegalStateException(check.messageAr))
                }
            }
        } else {
            nextAvailableNumber(prefs, additionalExistingNumbers)
        }

        used.add(resolved)
        workerMap[normalized] = resolved
        val next = maxOf(getNextCounterValue(prefs), resolved + 1)
        saveRegistryState(prefs, next, used, workerMap)
        return Result.success(resolved)
    }

    /**
     * Keeps the exact employee number reserved forever when a worker is archived or removed.
     * Removes only the live map key if fully deleted so the number stays in usedNumbers forever.
     */
    fun releaseLiveMappingKeepReserved(prefs: SharedPreferences, workerName: String, employeeNumber: Int = 0) {
        val normalized = workerName.trim()
        val used = readUsedNumbers(prefs)
        val workerMap = readWorkerNumberMap(prefs)
        val existingKey = workerMap.keys.firstOrNull { it.equals(normalized, ignoreCase = true) }
        val numberToKeep = when {
            employeeNumber >= FIRST_EMPLOYEE_NUMBER -> employeeNumber
            existingKey != null -> workerMap[existingKey] ?: 0
            else -> 0
        }
        if (numberToKeep >= FIRST_EMPLOYEE_NUMBER) {
            used.add(numberToKeep)
        }
        if (existingKey != null) {
            workerMap.remove(existingKey)
        }
        val next = maxOf(getNextCounterValue(prefs), (used.maxOrNull() ?: (FIRST_EMPLOYEE_NUMBER - 1)) + 1)
        saveRegistryState(prefs, next, used, workerMap)
    }

    /**
     * Transfers the exact locked employee number when renaming a worker without altering its number.
     */
    fun transferNumberOnRename(prefs: SharedPreferences, oldName: String, newName: String, fallbackNumber: Int = 0) {
        val oldTrim = oldName.trim()
        val newTrim = newName.trim()
        if (oldTrim.isBlank() || newTrim.isBlank() || oldTrim == newTrim) return
        val used = readUsedNumbers(prefs)
        val workerMap = readWorkerNumberMap(prefs)
        val oldKey = workerMap.keys.firstOrNull { it.equals(oldTrim, ignoreCase = true) }
        val num = oldKey?.let { workerMap.remove(it) } ?: fallbackNumber
        if (num >= FIRST_EMPLOYEE_NUMBER) {
            workerMap[newTrim] = num
            used.add(num)
        }
        val next = maxOf(getNextCounterValue(prefs), (used.maxOrNull() ?: (FIRST_EMPLOYEE_NUMBER - 1)) + 1)
        saveRegistryState(prefs, next, used, workerMap)
    }

    /**
     * Ensures backup/restore/sync never loses reserved employee numbers or drops the counter backwards.
     */
    fun mergeExternalRegistryState(
        prefs: SharedPreferences,
        externalUsedNumbers: Collection<Int>,
        externalNextCounter: Int = FIRST_EMPLOYEE_NUMBER,
        externalWorkerNumbers: Map<String, Int> = emptyMap()
    ) {
        val used = readUsedNumbers(prefs)
        val workerMap = readWorkerNumberMap(prefs)
        externalUsedNumbers.filter { it >= FIRST_EMPLOYEE_NUMBER }.forEach { used.add(it) }
        externalWorkerNumbers.forEach { (name, num) ->
            val trimmed = name.trim()
            if (trimmed.isNotBlank() && num >= FIRST_EMPLOYEE_NUMBER) {
                used.add(num)
                if (workerMap.keys.none { it.equals(trimmed, ignoreCase = true) }) {
                    workerMap[trimmed] = num
                }
            }
        }
        val maxKnown = (used + workerMap.values).maxOrNull() ?: (FIRST_EMPLOYEE_NUMBER - 1)
        val next = maxOf(getNextCounterValue(prefs), externalNextCounter, maxKnown + 1)
        saveRegistryState(prefs, next, used, workerMap)
    }

    fun isNumberLocked(settings: SalarySettings): Boolean {
        return settings.employeeNumber >= FIRST_EMPLOYEE_NUMBER
    }

    /**
     * Blocks deleting any employee who has linked financial or operational records.
     */
    fun checkCanDeleteWorker(
        transactionCount: Int,
        salaryHistoryCount: Int,
        spendingHistoryCount: Int,
        leaveCount: Int,
        pieceTypeCount: Int
    ): DeleteCheckResult {
        val total = transactionCount.coerceAtLeast(0) +
            salaryHistoryCount.coerceAtLeast(0) +
            spendingHistoryCount.coerceAtLeast(0) +
            leaveCount.coerceAtLeast(0) +
            pieceTypeCount.coerceAtLeast(0)
        return if (total > 0) {
            DeleteCheckResult(
                canDelete = false,
                totalLinkedRecords = total,
                reasonAr = "لا يمكن حذف هذا الموظف لوجود ($total) سجل مالي أو تشغيلي مرتبط به. يمكنك أرشفة أو تعطيل حسابه بدلاً من الحذف للحفاظ على السجل والرقم الوظيفي."
            )
        } else {
            DeleteCheckResult(
                canDelete = true,
                totalLinkedRecords = 0,
                reasonAr = ""
            )
        }
    }

    // --- Canonical cloud sync worker-key aliases across renames (local-only, no DB/SQL change) ---
    private const val KEY_SYNC_KEY_ALIASES = "employee_sync_key_aliases_json"

    fun readSyncKeyAliases(prefs: SharedPreferences): MutableMap<String, String> {
        val raw = prefs.getString(KEY_SYNC_KEY_ALIASES, null).orEmpty()
        if (raw.isBlank()) return mutableMapOf()
        val result = mutableMapOf<String, String>()
        return try {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next().trim()
                val v = obj.optString(k, "").trim()
                if (k.isNotBlank() && v.isNotBlank()) result[k.lowercase()] = v
            }
            result
        } catch (_: Exception) {
            mutableMapOf()
        }
    }

    /**
     * Resolves the original canonical Supabase local_worker_key for a renamed worker.
     */
    fun resolveSyncKey(prefs: SharedPreferences, workerName: String): String {
        val trimmed = workerName.trim()
        if (trimmed.isBlank()) return ""
        val aliases = readSyncKeyAliases(prefs)
        return aliases[trimmed.lowercase()]?.takeIf { it.isNotBlank() } ?: trimmed
    }

    /**
     * Records oldName -> newName alias while keeping the very first original sync key intact
     * across chained renames ("عامل فلان" -> "أحمد" -> "أحمد علي" all keep "عامل فلان").
     */
    fun recordSyncKeyAlias(prefs: SharedPreferences, oldName: String, newName: String): String {
        val oldTrim = oldName.trim()
        val newTrim = newName.trim()
        if (oldTrim.isBlank() || newTrim.isBlank()) return newTrim.ifBlank { oldTrim }
        val aliases = readSyncKeyAliases(prefs)
        val canonical = aliases[oldTrim.lowercase()]?.takeIf { it.isNotBlank() } ?: oldTrim
        if (!newTrim.equals(canonical, ignoreCase = true)) {
            aliases[newTrim.lowercase()] = canonical
        } else {
            aliases.remove(newTrim.lowercase())
        }
        val json = JSONObject()
        aliases.forEach { (k, v) -> json.put(k, v) }
        prefs.edit().putString(KEY_SYNC_KEY_ALIASES, json.toString()).apply()
        return canonical
    }
}
