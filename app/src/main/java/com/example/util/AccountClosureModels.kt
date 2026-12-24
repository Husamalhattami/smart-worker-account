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
    val isLocked: Boolean = true
) {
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
        settlementTxUuid = settlementTxUuid,
        note = note,
        closedByUserId = closedByUserId,
        closedAtMs = closedAtMs,
        updatedAt = updatedAt,
        syncState = syncState,
        isLocked = isLocked
    )

    fun toJson(): JSONObject = JSONObject()
        .put("client_uuid", clientUuid)
        .put("local_worker_key", workerKey)
        .put("period_start_ms", periodStartMs)
        .put("period_end_ms", periodEndMs)
        .put("net_balance_carried_forward", netBalanceCarriedForward)
        .put("earned_total", earnedTotal)
        .put("spending_total", spendingTotal)
        .put("draw_total", drawTotal)
        .put("deposit_total", depositTotal)
        .put("absence_deduction_total", absenceDeductionTotal)
        .put("settlement_tx_uuid", settlementTxUuid)
        .put("note", note)
        .put("closed_by_user_id", closedByUserId)
        .put("closed_at_ms", closedAtMs)
        .put("updated_at_ms", updatedAt)
        .put("sync_state", syncState)
        .put("is_locked", isLocked)

    fun toSyncPayloadJson(): JSONObject = toJson()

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
            settlementTxUuid = e.settlementTxUuid,
            note = e.note,
            closedByUserId = e.closedByUserId,
            closedAtMs = e.closedAtMs,
            updatedAt = e.updatedAt,
            syncState = e.syncState,
            isLocked = e.isLocked
        )

        fun fromJson(obj: JSONObject?): AccountClosure? {
            if (obj == null) return null
            val periodEnd = obj.optLong("period_end_ms", obj.optLong("periodEndMs", 0L))
            if (periodEnd <= 0L) return null
            val uuid = obj.optString("client_uuid", obj.optString("clientUuid", "")).trim()
                .ifBlank { UUID.randomUUID().toString() }
            return AccountClosure(
                clientUuid = uuid,
                workerKey = obj.optString("local_worker_key", obj.optString("workerKey", "default")).ifBlank { "default" },
                periodStartMs = obj.optLong("period_start_ms", obj.optLong("periodStartMs", 0L)),
                periodEndMs = periodEnd,
                netBalanceCarriedForward = obj.optDouble("net_balance_carried_forward", obj.optDouble("netBalanceCarriedForward", 0.0)),
                earnedTotal = obj.optDouble("earned_total", obj.optDouble("earnedTotal", 0.0)),
                spendingTotal = obj.optDouble("spending_total", obj.optDouble("spendingTotal", 0.0)),
                drawTotal = obj.optDouble("draw_total", obj.optDouble("drawTotal", 0.0)),
                depositTotal = obj.optDouble("deposit_total", obj.optDouble("depositTotal", 0.0)),
                absenceDeductionTotal = obj.optDouble("absence_deduction_total", obj.optDouble("absenceDeductionTotal", 0.0)),
                settlementTxUuid = obj.optString("settlement_tx_uuid", obj.optString("settlementTxUuid", "")),
                note = obj.optString("note", ""),
                closedByUserId = obj.optString("closed_by_user_id", obj.optString("closedByUserId", "")),
                closedAtMs = obj.optLong("closed_at_ms", obj.optLong("closedAtMs", System.currentTimeMillis())),
                updatedAt = obj.optLong("updated_at_ms", obj.optLong("updatedAt", System.currentTimeMillis())),
                syncState = obj.optString("sync_state", obj.optString("syncState", "SYNCED")).ifBlank { "SYNCED" },
                isLocked = obj.optBoolean("is_locked", obj.optBoolean("isLocked", true))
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
     * Deterministic UUID-shaped key derived from (workerKey, cutoffDateMs) so concurrent devices
     * attempting to close the exact same cutoff coalesce instead of creating duplicate closures.
     */
    fun deterministicClosureUuid(workerKey: String, cutoffDateMs: Long): String {
        val norm = "closure:${workerKey.trim().lowercase().ifBlank { "default" }}:$cutoffDateMs"
        return UUID.nameUUIDFromBytes(norm.toByteArray(Charsets.UTF_8)).toString()
    }
}
