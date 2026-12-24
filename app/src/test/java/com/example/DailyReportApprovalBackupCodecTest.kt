package com.example

import com.example.backup.CompressedJsonBackupCodec
import com.example.backup.GzipJsonBackupPayload
import com.example.backup.GzipJsonWorkerPayload
import com.example.data.DailyReportApproval
import com.example.data.SalarySettings
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DailyReportApprovalBackupCodecTest {

    private fun payload(approval: DailyReportApproval) = GzipJsonBackupPayload(
        createdAtMs = 1_800_000_000_000L,
        activeUser = "عامل الاختبار",
        registeredUsers = listOf("عامل الاختبار"),
        workers = listOf(
            GzipJsonWorkerPayload(
                workerName = "عامل الاختبار",
                employeeName = "عامل الاختبار",
                settings = SalarySettings(employeeName = "عامل الاختبار", dailyApprovalStartDate = 1_799_971_200_000L),
                transactions = emptyList(),
                salaryHistories = emptyList(),
                leaves = emptyList(),
                pieceTypes = emptyList(),
                currencies = emptyList(),
                dailyReportApprovals = listOf(approval)
            )
        )
    )

    @Test
    fun dailyApprovalRoundTripsAndPreservesNullCreator() {
        val approval = DailyReportApproval(
            reportDate = 1_799_971_200_000L,
            approvedAt = 1_800_000_000_000L,
            approvalUuid = "approval-roundtrip-1",
            reportSnapshotJson = """{"worker":"عامل الاختبار","net":1250.0}""",
            grossEarned = 1500.0,
            deductions = 250.0,
            netEarned = 1250.0,
            currency = "ريال يمني",
            workMode = "PIECE",
            createdByUserId = null
        )

        val decoded = CompressedJsonBackupCodec.decodeFromJson(
            CompressedJsonBackupCodec.encodeToJson(payload(approval))
        ).workers.single().dailyReportApprovals.single()

        assertEquals(approval.reportDate, decoded.reportDate)
        assertEquals(approval.approvedAt, decoded.approvedAt)
        assertEquals(approval.approvalUuid, decoded.approvalUuid)
        assertEquals(approval.reportSnapshotJson, decoded.reportSnapshotJson)
        assertEquals(approval.grossEarned, decoded.grossEarned, 0.001)
        assertEquals(approval.deductions, decoded.deductions, 0.001)
        assertEquals(approval.netEarned, decoded.netEarned, 0.001)
        assertEquals(approval.currency, decoded.currency)
        assertEquals(approval.workMode, decoded.workMode)
        assertNull(decoded.createdByUserId)
        assertEquals("PENDING", decoded.syncState)
        val decodedSettings = CompressedJsonBackupCodec.decodeFromJson(
            CompressedJsonBackupCodec.encodeToJson(payload(approval))
        ).workers.single().settings
        assertEquals(1_799_971_200_000L, decodedSettings.dailyApprovalStartDate ?: -1L)
    }

    @Test
    fun legacyBackupWithoutDailyApprovalArrayDecodesAsEmpty() {
        val approval = DailyReportApproval(
            reportDate = 1_799_971_200_000L,
            approvedAt = 1_800_000_000_000L,
            approvalUuid = "approval-legacy-1",
            reportSnapshotJson = """{"net":500.0}""",
            grossEarned = 500.0,
            deductions = 0.0,
            netEarned = 500.0,
            currency = "ريال يمني",
            workMode = "MONTHLY"
        )
        val root = JSONObject(CompressedJsonBackupCodec.encodeToJson(payload(approval)))
        val legacyWorker = root.getJSONArray("workers").getJSONObject(0)
        legacyWorker.remove("dailyReportApprovals")
        legacyWorker.getJSONObject("settings").remove("dailyApprovalStartDate")

        val decoded = CompressedJsonBackupCodec.decodeFromJson(root.toString())
        assertTrue(decoded.workers.single().dailyReportApprovals.isEmpty())
        assertNull(decoded.workers.single().settings.dailyApprovalStartDate)
    }

    @Test
    fun dailyApprovalsAreIncludedInBackupOperationCount() {
        val approval = DailyReportApproval(
            reportDate = 1_799_971_200_000L,
            approvedAt = 1_800_000_000_000L,
            approvalUuid = "approval-count-1",
            reportSnapshotJson = """{"net":500.0}""",
            grossEarned = 500.0,
            deductions = 0.0,
            netEarned = 500.0,
            currency = "ريال يمني",
            workMode = "MONTHLY"
        )

        assertEquals(1, payload(approval).workers.single().activeOperationsCount)
    }
}
