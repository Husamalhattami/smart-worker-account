package com.example.util

import com.example.data.AccountClosureEntity
import com.example.data.Transaction
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Immutable financial period closure record ("تصفية وإقفال الحساب / تدوير الفترة").
 *
 * Strictly separate from [DailyReportApprovalStore], which tracks daily operational report
 * approvals only and does NOT lock historical financial periods.
 *
 * Cloud mapping matches live Supabase `public.worker_period_closures` (keyed by `close_uuid`,
 * pulled via `pull_user_cloud_data` -> `period_closures`, written via RPC `close_worker_period`),
 * while staying 100% backward-compatible with local Room table `account_closures` and old backups.
 */
data class AccountClosure(
    val clientUuid: String = UUID.randomUUID().toString(),
    val workerKey: String = "default",
    val periodStartMs: Long,
    val periodEndMs: Long,
    val netBalanceCarriedForward: Double,
    val earnedTotal: Double = 0.0,
    val spendingTotal: Double = 0.0,
    val drawTotal: Double = 0.0,
    val depositTotal: Double = 0.0,
    val absenceDeductionTotal: Double = 0.0,
    val settlementTxUuid: String = "",
    val note: String = "",
    val closedByUserId: String = "",
    val closedAtMs: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val syncState: String = "PENDING",
    val isLocked: Boolean = true,
    val openingBalance: Double = 0.0,
    val currency: String = "",
    val workMode: String = ""
) {
    /** Canonical closure UUID — identical to live `worker_period_closures.close_uuid` and `SETTLEMENT.client_uuid`. */
    val closeUuid: String get() = clientUuid

    fun toEntity(): AccountClosureEntity = AccountClosureEntity(
        clientUuid = clientUuid,
        workerKey = workerKey,
        periodStartMs = periodStartMs,
        periodEndMs = periodEndMs,
        netBalanceCarriedForward = netBalanceCarriedForward,
        earnedTotal = earnedTotal,
        spendingTotal = spendingTotal,
        drawTotal = drawTotal,
        depositTotal = depositTotal,
        absenceDeductionTotal = absenceDeductionTotal,
        settlementTxUuid = settlementTxUuid.ifBlank { clientUuid },
        note = note,
        closedByUserId = closedByUserId,
        closedAtMs = closedAtMs,
        updatedAt = updatedAt,
        syncState = syncState,
        isLocked = isLocked
    )

    fun toSnapshotJson(): JSONObject = JSONObject()
        .put("earned_total", earnedTotal)
        .put("spending_total", spendingTotal)
        .put("draw_total", drawTotal)
        .put("deposit_total", depositTotal)
        .put("absence_deduction_total", absenceDeductionTotal)
        .put("settlement_tx_uuid", settlementTxUuid.ifBlank { clientUuid })
        .put("note", note)
        .put("closed_by_user_id", closedByUserId)
        .put("closed_at_ms", closedAtMs)

    /** JSON format used by local Room backup codec (preserves all legacy keys). */
    fun toJson(): JSONObject = JSONObject()
        .put("client_uuid", clientUuid)
        .put("local_worker_key", workerKey)
        .put("period_start_ms", periodStartMs)
        .put("period_end_ms", periodEndMs)
        .put("opening_balance", openingBalance)
        .put("net_balance_carried_forward", netBalanceCarriedForward)
        .put("currency", currency)
        .put("work_mode", workMode)
        .put("earned_total", earnedTotal)
        .put("spending_total", spendingTotal)
        .put("draw_total", drawTotal)
        .put("deposit_total", depositTotal)
        .put("absence_deduction_total", absenceDeductionTotal)
        .put("settlement_tx_uuid", settlementTxUuid.ifBlank { clientUuid })
        .put("note", note)
        .put("closed_by_user_id", closedByUserId)
        .put("closed_at_ms", closedAtMs)
        .put("updated_at_ms", updatedAt)
        .put("sync_state", syncState)
        .put("is_locked", isLocked)

    /** Outbox payload dispatched exclusively via RPC `close_worker_period` (never inside `process_sync_batch`). */
    fun toCloseRpcPayloadJson(
        openingBalanceOverride: Double = openingBalance,
        currencyOverride: String = currency,
        workModeOverride: String = workMode
    ): JSONObject = JSONObject()
        .put("close_uuid", clientUuid)
        .put("local_worker_key", workerKey)
        .put("period_start_ms", periodStartMs)
        .put("period_end_ms", periodEndMs)
        .put("opening_balance", openingBalanceOverride)
        .put("closing_balance", netBalanceCarriedForward)
        .put("currency", currencyOverride)
        .put("work_mode", workModeOverride)
        .put("closed_by_user_id", closedByUserId)
        .put("snapshot", toSnapshotJson())
        .put("updated_at_ms", updatedAt)

    /** Kept for backward compatibility with callers referencing toSyncPayloadJson(). */
    fun toSyncPayloadJson(): JSONObject = toCloseRpcPayloadJson()

    companion object {
        fun fromEntity(e: AccountClosureEntity): AccountClosure = AccountClosure(
            clientUuid = e.clientUuid,
            workerKey = e.workerKey,
            periodStartMs = e.periodStartMs,
            periodEndMs = e.periodEndMs,
            netBalanceCarriedForward = e.netBalanceCarriedForward,
            earnedTotal = e.earnedTotal,
            spendingTotal = e.spendingTotal,
            drawTotal = e.drawTotal,
            depositTotal = e.depositTotal,
            absenceDeductionTotal = e.absenceDeductionTotal,
            settlementTxUuid = e.settlementTxUuid.ifBlank { e.clientUuid },
            note = e.note,
            closedByUserId = e.closedByUserId,
            closedAtMs = e.closedAtMs,
            updatedAt = e.updatedAt,
            syncState = e.syncState,
            isLocked = e.isLocked
        )

        /**
         * Parses both:
         *  - Live Supabase `period_closures` rows (`close_uuid`, `opening_balance`, `closing_balance`, `currency`, `work_mode`, `snapshot` jsonb).
         *  - Legacy backup / local JSON rows (`client_uuid`, `net_balance_carried_forward`, top-level totals).
         */
        fun fromJson(obj: JSONObject?): AccountClosure? {
            if (obj == null) return null
            val periodEnd = obj.optLong("period_end_ms", obj.optLong("periodEndMs", 0L))
            if (periodEnd <= 0L) return null

            val snapshotObj: JSONObject? = when {
                obj.optJSONObject("snapshot") != null -> obj.optJSONObject("snapshot")
                else -> {
                    val rawSnap = obj.optString("snapshot", "").trim()
                    if (rawSnap.startsWith("{")) {
                        try {
                            JSONObject(rawSnap)
                        } catch (_: Exception) {
                            null
                        }
                    } else null
                }
            }

            val uuid = obj.optString("close_uuid", "")
                .ifBlank { obj.optString("client_uuid", "") }
                .ifBlank { obj.optString("clientUuid", "") }
                .trim()
                .ifBlank { UUID.randomUUID().toString() }

            val netBalance = when {
                obj.has("closing_balance") && !obj.isNull("closing_balance") -> obj.optDouble("closing_balance", 0.0)
                obj.has("net_balance_carried_forward") && !obj.isNull("net_balance_carried_forward") ->
                    obj.optDouble("net_balance_carried_forward", 0.0)
                else -> obj.optDouble("netBalanceCarriedForward", 0.0)
            }

            fun doubleFromTopOrSnapshot(key: String, camelKey: String): Double {
                return when {
                    obj.has(key) && !obj.isNull(key) -> obj.optDouble(key, 0.0)
                    obj.has(camelKey) && !obj.isNull(camelKey) -> obj.optDouble(camelKey, 0.0)
                    snapshotObj != null && snapshotObj.has(key) && !snapshotObj.isNull(key) -> snapshotObj.optDouble(key, 0.0)
                    else -> 0.0
                }
            }

            fun stringFromTopOrSnapshot(key: String, camelKey: String): String {
                val top = obj.optString(key, "").ifBlank { obj.optString(camelKey, "") }
                if (top.isNotBlank()) return top
                return snapshotObj?.optString(key, "").orEmpty()
            }

            val now = System.currentTimeMillis()
            val closedAt = when {
                obj.has("closed_at_ms") && !obj.isNull("closed_at_ms") -> obj.optLong("closed_at_ms", now)
                obj.has("closedAtMs") && !obj.isNull("closedAtMs") -> obj.optLong("closedAtMs", now)
                snapshotObj != null && snapshotObj.has("closed_at_ms") && !snapshotObj.isNull("closed_at_ms") ->
                    snapshotObj.optLong("closed_at_ms", now)
                else -> now
            }
            val updatedAt = when {
                obj.has("updated_at_ms") && !obj.isNull("updated_at_ms") -> obj.optLong("updated_at_ms", closedAt)
                obj.has("updatedAt") && !obj.isNull("updatedAt") -> obj.optLong("updatedAt", closedAt)
                else -> closedAt
            }

            val settlementUuid = stringFromTopOrSnapshot("settlement_tx_uuid", "settlementTxUuid")
                .trim()
                .ifBlank { uuid }

            return AccountClosure(
                clientUuid = uuid,
                workerKey = obj.optString("local_worker_key", obj.optString("workerKey", "default")).ifBlank { "default" },
                periodStartMs = obj.optLong("period_start_ms", obj.optLong("periodStartMs", 0L)),
                periodEndMs = periodEnd,
                netBalanceCarriedForward = netBalance,
                earnedTotal = doubleFromTopOrSnapshot("earned_total", "earnedTotal"),
                spendingTotal = doubleFromTopOrSnapshot("spending_total", "spendingTotal"),
                drawTotal = doubleFromTopOrSnapshot("draw_total", "drawTotal"),
                depositTotal = doubleFromTopOrSnapshot("deposit_total", "depositTotal"),
                absenceDeductionTotal = doubleFromTopOrSnapshot("absence_deduction_total", "absenceDeductionTotal"),
                settlementTxUuid = settlementUuid,
                note = stringFromTopOrSnapshot("note", "note"),
                closedByUserId = stringFromTopOrSnapshot("closed_by_user_id", "closedByUserId"),
                closedAtMs = closedAt,
                updatedAt = updatedAt,
                syncState = obj.optString("sync_state", obj.optString("syncState", "SYNCED")).ifBlank { "SYNCED" },
                isLocked = obj.optBoolean("is_locked", obj.optBoolean("isLocked", true)),
                openingBalance = if (obj.has("opening_balance") && !obj.isNull("opening_balance")) {
                    obj.optDouble("opening_balance", 0.0)
                } else {
                    obj.optDouble("openingBalance", 0.0)
                },
                currency = obj.optString("currency", ""),
                workMode = obj.optString("work_mode", obj.optString("workMode", ""))
            )
        }

        fun toJsonArrayString(list: List<AccountClosure>): String {
            val arr = JSONArray()
            list.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }

        fun fromJsonArrayString(raw: String?): List<AccountClosure> {
            if (raw.isNullOrBlank()) return emptyList()
            return try {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        fromJson(arr.optJSONObject(i))?.let { add(it) }
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
}

sealed class ClosureGuardResult {
    object Allowed : ClosureGuardResult()
    data class Blocked(val messageAr: String) : ClosureGuardResult()

    val isAllowed: Boolean get() = this is Allowed
}

/**
 * Centralized immutability & idempotency rules for Phase 8 Account Closures.
 * Enforced in UI, ViewModel, DAO/Room writes, Settlement Repairs, and Sync/Restore.
 */
object AccountClosureGuard {
    const val LOCAL_GUEST_SCOPE_PREFIX = "local-guest:"
    const val SYNC_STATE_LOCAL_ONLY = "LOCAL_ONLY"

    const val LOCKED_PERIOD_MESSAGE_AR =
        "هذه الفترة مقفلة مالياً ولا يمكن إضافة أو تعديل أو حذف حركات مالية فيها."
    const val LOCKED_SETTLEMENT_MESSAGE_AR =
        "سجل التصفية والإقفال محمي ولا يمكن تعديله أو حذفه."
    const val DUPLICATE_CLOSURE_MESSAGE_AR =
        "يوجد إقفال سابق يشمل هذا التاريخ أو يتجاوزهُ. اختر تاريخاً بعد آخر فترة مقفلة."
    const val READ_ONLY_CLOSURE_MESSAGE_AR =
        "لا يمكن تنفيذ الإقفال والتدوير في وضع القراءة فقط. يرجى تجديد الاشتراك أولاً."
    const val UNAUTHORIZED_CLOSURE_MESSAGE_AR =
        "ليست لديك صلاحية تنفيذ إقفال الحساب وتدوير الفترة."

    fun isLocalOnlyScope(scope: String?): Boolean {
        val clean = scope?.trim().orEmpty()
        return clean.isBlank() ||
            clean.equals("local-owner", ignoreCase = true) ||
            clean.startsWith(LOCAL_GUEST_SCOPE_PREFIX, ignoreCase = true)
    }

    fun latestClosedCutoffMs(closures: List<AccountClosure>): Long? {
        return closures.filter { it.isLocked && it.periodEndMs > 0L }.maxOfOrNull { it.periodEndMs }
    }

    fun isTimestampLocked(timestampMs: Long, closures: List<AccountClosure>): Boolean {
        val cutoff = latestClosedCutoffMs(closures) ?: return false
        return timestampMs <= cutoff
    }

    fun canInsertTransactionAt(
        timestampMs: Long,
        type: String,
        closures: List<AccountClosure>,
        allowInternalSettlementCreation: Boolean = false
    ): ClosureGuardResult {
        if (allowInternalSettlementCreation && type == "SETTLEMENT") return ClosureGuardResult.Allowed
        return if (isTimestampLocked(timestampMs, closures)) {
            ClosureGuardResult.Blocked(LOCKED_PERIOD_MESSAGE_AR)
        } else {
            ClosureGuardResult.Allowed
        }
    }

    fun canMutateTransaction(
        existingTx: Transaction,
        newTimestampMs: Long? = null,
        closures: List<AccountClosure>
    ): ClosureGuardResult {
        if (!existingTx.lockedClosureUuid.isNullOrBlank()) {
            return ClosureGuardResult.Blocked(LOCKED_SETTLEMENT_MESSAGE_AR)
        }
        if (existingTx.type == "SETTLEMENT" && closures.any {
                it.isLocked && (
                    it.clientUuid == existingTx.clientUuid ||
                        it.settlementTxUuid == existingTx.clientUuid ||
                        existingTx.timestamp <= it.periodEndMs
                    )
            }
        ) {
            return ClosureGuardResult.Blocked(LOCKED_SETTLEMENT_MESSAGE_AR)
        }
        if (isTimestampLocked(existingTx.timestamp, closures)) {
            return ClosureGuardResult.Blocked(LOCKED_PERIOD_MESSAGE_AR)
        }
        if (newTimestampMs != null && isTimestampLocked(newTimestampMs, closures)) {
            return ClosureGuardResult.Blocked(LOCKED_PERIOD_MESSAGE_AR)
        }
        return ClosureGuardResult.Allowed
    }

    fun validateNewClosure(
        cutoffDateMs: Long,
        existingClosures: List<AccountClosure>,
        canWrite: Boolean,
        hasOwnerPermission: Boolean,
        workerKey: String = "default"
    ): ClosureGuardResult {
        if (!canWrite) return ClosureGuardResult.Blocked(READ_ONLY_CLOSURE_MESSAGE_AR)
        if (!hasOwnerPermission) return ClosureGuardResult.Blocked(UNAUTHORIZED_CLOSURE_MESSAGE_AR)
        if (cutoffDateMs <= 0L) {
            return ClosureGuardResult.Blocked("يرجى اختيار تاريخ ووقت صحيحين لإقفال الفترة.")
        }
        val normKey = workerKey.trim().lowercase().ifBlank { "default" }
        val sameWorkerLocked = existingClosures.filter {
            it.isLocked && it.workerKey.trim().lowercase().ifBlank { "default" } == normKey
        }
        val latestEnd = sameWorkerLocked.maxOfOrNull { it.periodEndMs }
        if (latestEnd != null && cutoffDateMs <= latestEnd) {
            return ClosureGuardResult.Blocked(DUPLICATE_CLOSURE_MESSAGE_AR)
        }
        return ClosureGuardResult.Allowed
    }

    /**
     * Deterministic UUID derived from (accountScope, workerKey, periodStartMs, periodEndMs).
     * Never accepts "local-owner" for cloud closures — guests must use "local-guest:<deviceId>"
     * and remain local-only until linked to a verified server account UUID.
     */
    fun deterministicClosureUuid(
        accountScope: String,
        workerKey: String,
        periodStartMs: Long,
        periodEndMs: Long
    ): String {
        val normScope = accountScope.trim().lowercase()
        require(normScope.isNotBlank() && !normScope.equals("local-owner", ignoreCase = true)) {
            "accountScope must be a verified account UUID or an isolated local-guest:<deviceId> scope"
        }
        val normWorker = workerKey.trim().lowercase().ifBlank { "default" }
        val seed = "closure:$normScope:$normWorker:$periodStartMs:$periodEndMs"
        return UUID.nameUUIDFromBytes(seed.toByteArray(Charsets.UTF_8)).toString()
    }

    /**
     * Deterministic UUID for the one-time pre-closure OPENING_BALANCE audit baseline row.
     */
    fun deterministicOpeningBaselineUuid(
        accountScope: String,
        workerKey: String,
        periodStartMidnightMs: Long
    ): String {
        val normScope = accountScope.trim().lowercase()
        val normWorker = workerKey.trim().lowercase().ifBlank { "default" }
        val seed = "opening-baseline:$normScope:$normWorker:$periodStartMidnightMs"
        return UUID.nameUUIDFromBytes(seed.toByteArray(Charsets.UTF_8)).toString()
    }

    /**
     * Legacy 2-arg overload retained solely for backward compatibility with existing tests.
     */
    fun deterministicClosureUuid(workerKey: String, cutoffDateMs: Long): String {
        val norm = "closure:${workerKey.trim().lowercase().ifBlank { "default" }}:$cutoffDateMs"
        return UUID.nameUUIDFromBytes(norm.toByteArray(Charsets.UTF_8)).toString()
    }
}
