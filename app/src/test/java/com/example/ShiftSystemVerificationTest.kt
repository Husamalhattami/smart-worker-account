package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.backup.CompressedJsonBackupCodec
import com.example.backup.GzipJsonBackupPayload
import com.example.backup.GzipJsonWorkerPayload
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.util.LocalShiftSnapshotStore
import com.example.util.LocalShiftStore
import com.example.util.PdfPrintHelper
import com.example.util.SalaryCalculationEngine
import com.example.util.ShiftAbsenceConflict
import com.example.util.ShiftAbsenceSnapshot
import com.example.util.ShiftCalculator
import com.example.util.ShiftDistributionMode
import com.example.util.WorkScheduleScope
import com.example.util.WorkShift
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ShiftSystemVerificationTest {

    private fun dayMs(year: Int, month1Based: Int, day: Int, hour: Int = 10): Long {
        return Calendar.getInstance().apply {
            set(Calendar.YEAR, year)
            set(Calendar.MONTH, month1Based - 1)
            set(Calendar.DAY_OF_MONTH, day)
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    private fun baseSettings(
        startMs: Long,
        monthlySalary: Double = 150_000.0,
        spending: Double = 1_500.0,
        isSpendingDeductedFromSalary: Boolean = true
    ) = SalarySettings(
        employeeName = "أحمد سالم",
        monthlySalary = monthlySalary,
        standardSpendingAmount = spending,
        startWorkDate = startMs,
        isSpendingDeductedFromSalary = isSpendingDeductedFromSalary,
        currency = "ريال يمني"
    )

    @Test
    fun `dynamic shift definitions support 1 to 4+ custom names and overnight shifts`() {
        val singleShift = WorkShift(name = "الدوام الرئيسي", startTime = "08:00", endTime = "16:00")
        assertTrue(ShiftCalculator.validateShift(singleShift).isSuccess)
        assertEquals(8.0, singleShift.durationHours, 0.001)
        assertFalse(singleShift.crossesMidnight)

        val overnight = WorkShift(name = "الليلية", startTime = "22:00", endTime = "06:00")
        assertTrue(ShiftCalculator.validateShift(overnight).isSuccess)
        assertEquals(8.0, overnight.durationHours, 0.001)
        assertTrue(overnight.crossesMidnight)

        val fourShifts = listOf(
            WorkShift(name = "الأولى", startTime = "00:00", endTime = "06:00"),
            WorkShift(name = "الثانية", startTime = "06:00", endTime = "12:00"),
            WorkShift(name = "الثالثة", startTime = "12:00", endTime = "18:00"),
            WorkShift(name = "الرابعة", startTime = "18:00", endTime = "23:00")
        )
        val day = dayMs(2026, 3, 10)
        val active = ShiftCalculator.activeShiftsForDay(day, fourShifts)
        assertEquals(4, active.size)
        assertEquals(23.0, ShiftCalculator.totalScheduledHoursForDay(day, fourShifts), 0.001)

        // Disabling one shift removes it from active shifts without deleting it
        val withDisabled = fourShifts.mapIndexed { idx, s -> if (idx == 1) s.copy(isActive = false) else s }
        assertEquals(3, ShiftCalculator.activeShiftsForDay(day, withDisabled).size)
        assertEquals(17.0, ShiftCalculator.totalScheduledHoursForDay(day, withDisabled), 0.001)
    }

    @Test
    fun `invalid shifts are rejected cleanly`() {
        assertTrue(ShiftCalculator.validateShift(WorkShift(name = "  ", startTime = "08:00", endTime = "16:00")).isFailure)
        assertTrue(ShiftCalculator.validateShift(WorkShift(name = "اختبار", startTime = "25:00", endTime = "16:00")).isFailure)
        assertTrue(ShiftCalculator.validateShift(WorkShift(name = "اختبار", startTime = "08:00", endTime = "16:00", daysOfWeek = emptySet())).isFailure)
    }

    @Test
    fun `duplicate shift absence and full day conflict prevention`() {
        val day = dayMs(2026, 3, 10)
        val s1 = WorkShift(shiftUuid = "s1", name = "الأولى", startTime = "06:00", endTime = "12:00")
        val s2 = WorkShift(shiftUuid = "s2", name = "الثانية", startTime = "12:00", endTime = "18:00")
        val tx1Uuid = UUID.randomUUID().toString()
        val tx1 = Transaction(clientUuid = tx1Uuid, type = "ABSENCE", amount = 6.0, timestamp = day, withSpending = true)
        val snap1 = ShiftCalculator.buildSnapshot(
            txClientUuid = tx1Uuid,
            dayMs = day,
            shift = s1,
            dayActiveShifts = listOf(s1, s2),
            distributionMode = ShiftDistributionMode.BY_HOURS,
            dailyRateForDay = 5_000.0,
            dailySpendingForDay = 1_000.0,
            withSpending = true,
            isSpendingDeductedFromSalary = true
        )
        val snapshots = mapOf(tx1Uuid to snap1)

        // Same shift on same day -> blocked
        val dupCheck = ShiftCalculator.checkDuplicateShiftAbsence(day, "s1", s1.name, listOf(tx1), snapshots)
        assertTrue(dupCheck is ShiftAbsenceConflict.DuplicateShift)

        // Different shift on same day -> allowed
        val otherCheck = ShiftCalculator.checkDuplicateShiftAbsence(day, "s2", s2.name, listOf(tx1), snapshots)
        assertEquals(ShiftAbsenceConflict.None, otherCheck)

        // Full-day absence when shift absence already recorded -> blocked
        val fullCheck = ShiftCalculator.checkFullDayAbsenceConflict(day, listOf(tx1), snapshots)
        assertTrue(fullCheck is ShiftAbsenceConflict.ShiftAlreadyRecordedOnFullDay)

        // Shift absence when full-day active absence already exists -> blocked
        val fullDayTx = Transaction(clientUuid = "full1", type = "ABSENCE", amount = 12.0, timestamp = day, withSpending = true)
        val blockedByFull = ShiftCalculator.checkDuplicateShiftAbsence(day, "s1", s1.name, listOf(fullDayTx), emptyMap())
        assertTrue(blockedByFull is ShiftAbsenceConflict.FullDayAlreadyRecorded)
    }

    @Test
    fun `salary deduction math matches 150k monthly across 3 equal shifts and unequal shifts in both modes`() {
        val day = dayMs(2026, 3, 10)
        val dailyRate = 150_000.0 / 30.0 // 5,000.0

        // 3 equal 8-hour shifts (sum = 24h) -> 5,000 / 3 = 1,666.67
        val eqShifts = listOf(
            WorkShift(shiftUuid = "e1", name = "الأولى", startTime = "00:00", endTime = "08:00"),
            WorkShift(shiftUuid = "e2", name = "الثانية", startTime = "08:00", endTime = "16:00"),
            WorkShift(shiftUuid = "e3", name = "الثالثة", startTime = "16:00", endTime = "00:00")
        )
        assertEquals(1666.67, ShiftCalculator.computeShiftValue(dailyRate, eqShifts[0], eqShifts, ShiftDistributionMode.BY_HOURS), 0.01)
        assertEquals(1666.67, ShiftCalculator.computeShiftValue(dailyRate, eqShifts[0], eqShifts, ShiftDistributionMode.EQUAL_SPLIT), 0.01)

        // Unequal shifts: 6h, 4h, 2h (total = 12h)
        val unEqShifts = listOf(
            WorkShift(shiftUuid = "u1", name = "الصباحية", startTime = "06:00", endTime = "12:00"), // 6h -> 50%
            WorkShift(shiftUuid = "u2", name = "الظهيرة", startTime = "12:00", endTime = "16:00"),  // 4h -> 33.33%
            WorkShift(shiftUuid = "u3", name = "المسائية", startTime = "16:00", endTime = "18:00")  // 2h -> 16.67%
        )
        // BY_HOURS (default)
        assertEquals(2500.00, ShiftCalculator.computeShiftValue(dailyRate, unEqShifts[0], unEqShifts, ShiftDistributionMode.BY_HOURS), 0.01)
        assertEquals(1666.67, ShiftCalculator.computeShiftValue(dailyRate, unEqShifts[1], unEqShifts, ShiftDistributionMode.BY_HOURS), 0.01)
        assertEquals(833.33, ShiftCalculator.computeShiftValue(dailyRate, unEqShifts[2], unEqShifts, ShiftDistributionMode.BY_HOURS), 0.01)
        // EQUAL_SPLIT
        assertEquals(1666.67, ShiftCalculator.computeShiftValue(dailyRate, unEqShifts[0], unEqShifts, ShiftDistributionMode.EQUAL_SPLIT), 0.01)
        assertEquals(1666.67, ShiftCalculator.computeShiftValue(dailyRate, unEqShifts[1], unEqShifts, ShiftDistributionMode.EQUAL_SPLIT), 0.01)
        assertEquals(1666.67, ShiftCalculator.computeShiftValue(dailyRate, unEqShifts[2], unEqShifts, ShiftDistributionMode.EQUAL_SPLIT), 0.01)
    }

    @Test
    fun `without spending always deducts shift salary and records zero spending in both modes`() {
        val start = dayMs(2026, 3, 1, hour = 0)
        val absDay = dayMs(2026, 3, 2, hour = 10)
        val now = dayMs(2026, 3, 5, hour = 12) // 4 completed days (1,2,3,4) = 4 * 5,000 = 20,000

        val s1 = WorkShift(shiftUuid = "s1", name = "الأولى", startTime = "06:00", endTime = "12:00")
        val s2 = WorkShift(shiftUuid = "s2", name = "الثانية", startTime = "12:00", endTime = "18:00")
        val s3 = WorkShift(shiftUuid = "s3", name = "الثالثة", startTime = "18:00", endTime = "00:00")
        val allShifts = listOf(s1, s2, s3)

        for (insideSalary in listOf(true, false)) {
            val settings = baseSettings(startMs = start, monthlySalary = 150_000.0, spending = 1_500.0, isSpendingDeductedFromSalary = insideSalary)
            val txUuid = "abs-no-spend-$insideSalary"
            val tx = Transaction(clientUuid = txUuid, type = "ABSENCE", amount = 6.0, timestamp = absDay, withSpending = false)
            val snap = ShiftCalculator.buildSnapshot(
                txClientUuid = txUuid,
                dayMs = absDay,
                shift = s1,
                dayActiveShifts = allShifts,
                distributionMode = ShiftDistributionMode.BY_HOURS,
                dailyRateForDay = 5_000.0,
                dailySpendingForDay = 1_500.0,
                withSpending = false,
                isSpendingDeductedFromSalary = insideSalary
            )
            assertEquals(1666.67, snap.salaryDeductionAmount, 0.01)
            assertEquals(500.0, snap.shiftSpendingAmount, 0.01)
            assertEquals(0.0, snap.externalSpendingCharge, 0.001)

            val metrics = SalaryCalculationEngine.calculateSalaryMetrics(
                settings = settings,
                txList = listOf(tx),
                nowMs = now,
                shiftSnapshots = mapOf(txUuid to snap)
            )
            // Salary MUST be deducted even with withSpending = false!
            assertEquals(1, metrics.absentShiftCount)
            assertEquals(1666.67, metrics.totalAbsenceDeduction, 0.01)
            assertEquals(0.0, metrics.externalShiftSpendingTotal, 0.001)
            assertEquals(0.0, metrics.totalSpendings, 0.001)
            assertEquals(20_000.0 - 1666.67, metrics.netBalance, 0.02)
        }
    }

    @Test
    fun `with spending separates outside salary ledger from inside salary without phantom received spending`() {
        val start = dayMs(2026, 3, 1, hour = 0)
        val absDay = dayMs(2026, 3, 2, hour = 10)
        val now = dayMs(2026, 3, 5, hour = 12) // 4 completed days = 20,000 gross

        val s1 = WorkShift(shiftUuid = "s1", name = "الأولى", startTime = "06:00", endTime = "12:00")
        val s2 = WorkShift(shiftUuid = "s2", name = "الثانية", startTime = "12:00", endTime = "18:00")
        val s3 = WorkShift(shiftUuid = "s3", name = "الثالثة", startTime = "18:00", endTime = "00:00")
        val allShifts = listOf(s1, s2, s3)

        // 1) OUTSIDE SALARY (isSpendingDeductedFromSalary = false)
        val outsideSettings = baseSettings(startMs = start, monthlySalary = 150_000.0, spending = 1_500.0, isSpendingDeductedFromSalary = false)
        val outUuid = "abs-with-spend-outside"
        val outTx = Transaction(clientUuid = outUuid, type = "ABSENCE", amount = 6.0, timestamp = absDay, withSpending = true)
        val outSnap = ShiftCalculator.buildSnapshot(
            txClientUuid = outUuid,
            dayMs = absDay,
            shift = s1,
            dayActiveShifts = allShifts,
            distributionMode = ShiftDistributionMode.BY_HOURS,
            dailyRateForDay = 5_000.0,
            dailySpendingForDay = 1_500.0,
            withSpending = true,
            isSpendingDeductedFromSalary = false
        )
        assertEquals(500.0, outSnap.externalSpendingCharge, 0.01)
        val outMetrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = outsideSettings,
            txList = listOf(outTx),
            nowMs = now,
            shiftSnapshots = mapOf(outUuid to outSnap)
        )
        assertEquals(1666.67, outMetrics.totalAbsenceDeduction, 0.01)
        assertEquals(500.0, outMetrics.externalShiftSpendingTotal, 0.01)
        // Outside salary: netBalance reflects ONLY salary deduction, NOT spending!
        assertEquals(20_000.0 - 1666.67, outMetrics.netBalance, 0.02)

        // 2) INSIDE SALARY (isSpendingDeductedFromSalary = true)
        val insideSettings = baseSettings(startMs = start, monthlySalary = 150_000.0, spending = 1_500.0, isSpendingDeductedFromSalary = true)
        val inUuid = "abs-with-spend-inside"
        val inTx = Transaction(clientUuid = inUuid, type = "ABSENCE", amount = 6.0, timestamp = absDay, withSpending = true)
        val receivedSpendingTx = Transaction(clientUuid = "sp-received-1", type = "SPENDING", amount = 1_000.0, timestamp = absDay, withSpending = true)
        val inSnap = ShiftCalculator.buildSnapshot(
            txClientUuid = inUuid,
            dayMs = absDay,
            shift = s1,
            dayActiveShifts = allShifts,
            distributionMode = ShiftDistributionMode.BY_HOURS,
            dailyRateForDay = 5_000.0,
            dailySpendingForDay = 1_500.0,
            withSpending = true,
            isSpendingDeductedFromSalary = true
        )
        // Crucial: NO external spending charge & NO unreceived spending recorded!
        assertEquals(0.0, inSnap.externalSpendingCharge, 0.001)
        val inMetrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = insideSettings,
            txList = listOf(inTx, receivedSpendingTx),
            nowMs = now,
            shiftSnapshots = mapOf(inUuid to inSnap)
        )
        assertEquals(1666.67, inMetrics.totalAbsenceDeduction, 0.01)
        assertEquals(1_000.0, inMetrics.totalSpendings, 0.01)
        assertEquals(0.0, inMetrics.externalShiftSpendingTotal, 0.001)
        // 20,000 earned - 1,666.67 missed shift salary - 1,000 received spending (NO double deduction!)
        assertEquals(20_000.0 - 1666.67 - 1_000.0, inMetrics.netBalance, 0.02)

        // Verify adjustedAutoDailySpendingForDay excludes the missed shift's spending share (1,500 - 500 = 1,000)
        val adjustedAuto = ShiftCalculator.adjustedAutoDailySpendingForDay(
            dayMidnightMs = SalaryCalculationEngine.startOfDayMs(absDay),
            baseDailySpending = 1_500.0,
            isSpendingDeductedFromSalary = true,
            dayAbsTxs = listOf(inTx),
            snapshots = mapOf(inUuid to inSnap)
        )
        assertEquals(1_000.0, adjustedAuto, 0.01)
    }

    @Test
    fun `legacy non-shift absence with withSpending false stays completely ignored`() {
        val start = dayMs(2026, 3, 1, hour = 0)
        val absDay = dayMs(2026, 3, 2, hour = 10)
        val now = dayMs(2026, 3, 5, hour = 12) // 4 completed days = 20,000

        val legacyTx = Transaction(clientUuid = "legacy-abs", type = "ABSENCE", amount = 12.0, timestamp = absDay, withSpending = false)
        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = baseSettings(startMs = start),
            txList = listOf(legacyTx),
            nowMs = now,
            shiftSnapshots = emptyMap()
        )
        // V-025: Unauthorized absence without shift snapshot deducts 1 full day's rate (5,000)
        assertEquals(5_000.0, metrics.totalAbsenceDeduction, 0.001)
        assertEquals(0, metrics.absentShiftCount)
        assertEquals(15_000.0, metrics.netBalance, 0.01)
    }

    @Test
    fun `editing renaming deleting shifts later never alters past snapshots or settlement idempotency`() {
        val start = dayMs(2026, 3, 1, hour = 0)
        val absDay = dayMs(2026, 3, 2, hour = 10)
        val cutoff = dayMs(2026, 3, 4, hour = 23) // 4 completed days = 20,000

        val originalShift = WorkShift(shiftUuid = "s1", name = "الصباحية", startTime = "06:00", endTime = "12:00")
        val otherShift = WorkShift(shiftUuid = "s2", name = "المسائية", startTime = "12:00", endTime = "18:00")
        val txUuid = "hist-shift-abs"
        val tx = Transaction(clientUuid = txUuid, type = "ABSENCE", amount = 6.0, timestamp = absDay, withSpending = false)
        val snapshot = ShiftCalculator.buildSnapshot(
            txClientUuid = txUuid,
            dayMs = absDay,
            shift = originalShift,
            dayActiveShifts = listOf(originalShift, otherShift),
            distributionMode = ShiftDistributionMode.BY_HOURS,
            dailyRateForDay = 5_000.0,
            dailySpendingForDay = 1_000.0,
            withSpending = false,
            isSpendingDeductedFromSalary = true
        )
        assertEquals(2500.0, snapshot.salaryDeductionAmount, 0.01)

        // Settlement plan uses frozen snapshot
        val settings = baseSettings(startMs = start, monthlySalary = 150_000.0, spending = 1_000.0)
        val snapshots = mapOf(txUuid to snapshot)
        val plan = SalaryCalculationEngine.computeSettlementPlan(
            settings = settings,
            txList = listOf(tx),
            salaryHistories = emptyList(),
            leaves = emptyList(),
            cutOffDateMs = cutoff,
            shiftSnapshots = snapshots
        )
        assertEquals(17_500.0, plan.settlementAmount, 0.02)

        // Repair idempotency check: running repair on settled history must report NO change & NO double deduction
        val openingTx = plan.openingBaselineTxToInsert ?: Transaction(clientUuid = "op1", type = "OPENING_BALANCE", amount = 0.0, timestamp = start)
        val settleTx = Transaction(clientUuid = "settle1", type = "SETTLEMENT", amount = plan.settlementAmount, timestamp = plan.effectiveCutoffMs)
        val repair = SalaryCalculationEngine.computeSettlementRepairs(
            settings = settings.copy(openingBalance = plan.settlementAmount, startWorkDate = plan.nextPeriodStartMs),
            txList = listOf(openingTx, tx, settleTx),
            salaryHistories = emptyList(),
            leaves = emptyList(),
            shiftSnapshots = snapshots
        )
        assertFalse("Repair must be idempotent for shift absences", repair.changed)
    }

    @Test
    fun `backup codec roundtrips shifts and snapshots and reads older backups cleanly`() {
        val start = dayMs(2026, 3, 1, hour = 0)
        val shift = WorkShift(shiftUuid = "s-bak", name = "الليلية", startTime = "22:00", endTime = "06:00")
        val snap = ShiftCalculator.buildSnapshot(
            txClientUuid = "tx-bak-1",
            dayMs = start,
            shift = shift,
            dayActiveShifts = listOf(shift),
            distributionMode = ShiftDistributionMode.EQUAL_SPLIT,
            dailyRateForDay = 5_000.0,
            dailySpendingForDay = 1_000.0,
            withSpending = true,
            isSpendingDeductedFromSalary = false
        )
        val snapJson = ShiftAbsenceSnapshot.fromJson(snap.toJson())!!.let { "{\"tx-bak-1\":${it.toJson()}}" }
        val shiftsJson = ShiftCalculator.toJsonArrayString(listOf(shift))

        val payload = GzipJsonBackupPayload(
            createdAtMs = start,
            activeUser = "default",
            registeredUsers = listOf("default"),
            workers = listOf(
                GzipJsonWorkerPayload(
                    workerName = "default",
                    employeeName = "أحمد سالم",
                    settings = baseSettings(startMs = start),
                    transactions = emptyList(),
                    salaryHistories = emptyList(),
                    leaves = emptyList(),
                    pieceTypes = emptyList(),
                    currencies = emptyList(),
                    shiftAbsenceSnapshotsJson = snapJson
                )
            ),
            enterpriseWorkShiftsJson = shiftsJson,
            enterpriseShiftDistributionMode = ShiftDistributionMode.EQUAL_SPLIT.name
        )

        val encoded = CompressedJsonBackupCodec.encodeToJson(payload)
        val decoded = CompressedJsonBackupCodec.decodeFromJson(encoded)
        assertEquals(ShiftDistributionMode.EQUAL_SPLIT.name, decoded.enterpriseShiftDistributionMode)
        val restoredShifts = ShiftCalculator.fromJsonArrayString(decoded.enterpriseWorkShiftsJson)
        assertEquals(1, restoredShifts.size)
        assertEquals("الليلية", restoredShifts[0].name)
        assertEquals(8.0, restoredShifts[0].durationHours, 0.001)
        assertTrue(decoded.workers[0].shiftAbsenceSnapshotsJson!!.contains("tx-bak-1"))

        // Backward compatibility: older V2 backup WITHOUT shift fields decodes without error
        val legacyPayload = GzipJsonBackupPayload(
            createdAtMs = start,
            activeUser = "default",
            registeredUsers = listOf("default"),
            workers = listOf(
                GzipJsonWorkerPayload(
                    workerName = "default",
                    employeeName = "عامل قديم",
                    settings = baseSettings(startMs = start),
                    transactions = emptyList(),
                    salaryHistories = emptyList(),
                    leaves = emptyList(),
                    pieceTypes = emptyList(),
                    currencies = emptyList()
                )
            )
        )
        val legacyDecoded = CompressedJsonBackupCodec.decodeFromJson(CompressedJsonBackupCodec.encodeToJson(legacyPayload))
        assertEquals(1, legacyDecoded.workers.size)
        assertTrue(legacyDecoded.enterpriseWorkShiftsJson.isNullOrBlank())
        assertTrue(legacyDecoded.workers[0].shiftAbsenceSnapshotsJson.isNullOrBlank())
    }

    @Test
    fun `pdf report shows shift name deduction without spending external spending and escapes html`() {
        val start = dayMs(2026, 3, 1, hour = 0)
        val absDay = dayMs(2026, 3, 2, hour = 10)
        val now = dayMs(2026, 3, 5, hour = 12)

        val shift = WorkShift(shiftUuid = "s-pdf", name = "وردية <المساء>", startTime = "14:00", endTime = "22:00")
        val other = WorkShift(shiftUuid = "s-pdf-2", name = "الصباحية", startTime = "06:00", endTime = "14:00")
        val txNoSpend = Transaction(clientUuid = "pdf-abs-1", type = "ABSENCE", amount = 8.0, timestamp = absDay, withSpending = false)
        val txOutSpend = Transaction(clientUuid = "pdf-abs-2", type = "ABSENCE", amount = 8.0, timestamp = dayMs(2026, 3, 3, hour = 10), withSpending = true)
        val spReceived = Transaction(clientUuid = "pdf-sp-1", type = "SPENDING", amount = 700.0, timestamp = dayMs(2026, 3, 4, hour = 10))

        val snap1 = ShiftCalculator.buildSnapshot(
            txClientUuid = "pdf-abs-1",
            dayMs = absDay,
            shift = shift,
            dayActiveShifts = listOf(shift, other),
            distributionMode = ShiftDistributionMode.BY_HOURS,
            dailyRateForDay = 5_000.0,
            dailySpendingForDay = 1_000.0,
            withSpending = false,
            isSpendingDeductedFromSalary = false
        )
        val snap2 = ShiftCalculator.buildSnapshot(
            txClientUuid = "pdf-abs-2",
            dayMs = dayMs(2026, 3, 3, hour = 10),
            shift = other,
            dayActiveShifts = listOf(shift, other),
            distributionMode = ShiftDistributionMode.BY_HOURS,
            dailyRateForDay = 5_000.0,
            dailySpendingForDay = 1_000.0,
            withSpending = true,
            isSpendingDeductedFromSalary = false
        )
        val settings = baseSettings(startMs = start, isSpendingDeductedFromSalary = false)
        val snapshots = mapOf("pdf-abs-1" to snap1, "pdf-abs-2" to snap2)
        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = listOf(txNoSpend, txOutSpend, spReceived),
            nowMs = now,
            shiftSnapshots = snapshots
        )

        val html = PdfPrintHelper.buildSalaryReportHtml(
            settings = settings,
            transactions = listOf(txNoSpend, txOutSpend, spReceived),
            metrics = metrics,
            nowMs = now,
            shiftSnapshots = snapshots,
            workShifts = listOf(shift, other)
        )

        // Escaped shift name appears safely (no raw HTML injection)
        assertTrue(html.contains("وردية &lt;المساء&gt;"))
        assertFalse(html.contains("وردية <المساء>"))
        // Even withSpending = false appears in PDF and shows deduction!
        assertTrue(html.contains("بدون صرفة"))
        assertTrue(html.contains("2,500"))
        // Summary section shows shift breakdown, received spending, and independent external spending
        assertTrue(html.contains("ملخص الورديات والصرفة"))
        assertTrue(html.contains("الصرفة المستلمة فعلياً"))
        assertTrue(html.contains("صرفة مستقلة محمّلة"))
        assertTrue(html.contains("700"))
        assertTrue(html.contains("500"))
        // Net remaining balance = 20,000 - 2,500 - 2,500 = 15,000 (outside salary ignores spending)
        assertTrue(html.contains("15,000"))
    }

    @Test
    fun `local shift and snapshot stores isolate scopes preserve history on rename and detect usage`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val prefs = ctx.getSharedPreferences("shift_store_test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val indShift = WorkShift(shiftUuid = "ind-1", name = "فردي صباحي", startTime = "08:00", endTime = "14:00")
        val entShift = WorkShift(shiftUuid = "ent-1", name = "مؤسسة ليلية", startTime = "22:00", endTime = "06:00")

        LocalShiftStore.saveShifts(prefs, WorkScheduleScope.INDIVIDUAL, listOf(indShift))
        LocalShiftStore.saveShifts(prefs, WorkScheduleScope.ENTERPRISE, listOf(entShift))
        LocalShiftStore.saveDistributionMode(prefs, WorkScheduleScope.ENTERPRISE, ShiftDistributionMode.EQUAL_SPLIT)

        assertEquals(listOf("ind-1"), LocalShiftStore.loadShifts(prefs, WorkScheduleScope.INDIVIDUAL).map { it.shiftUuid })
        assertEquals(listOf("ent-1"), LocalShiftStore.loadShifts(prefs, WorkScheduleScope.ENTERPRISE).map { it.shiftUuid })
        assertEquals(ShiftDistributionMode.BY_HOURS, LocalShiftStore.loadDistributionMode(prefs, WorkScheduleScope.INDIVIDUAL))
        assertEquals(ShiftDistributionMode.EQUAL_SPLIT, LocalShiftStore.loadDistributionMode(prefs, WorkScheduleScope.ENTERPRISE))

        val snap = ShiftCalculator.buildSnapshot(
            txClientUuid = "tx-ren-1",
            dayMs = dayMs(2026, 3, 2),
            shift = entShift,
            dayActiveShifts = listOf(entShift),
            distributionMode = ShiftDistributionMode.EQUAL_SPLIT,
            dailyRateForDay = 5_000.0,
            dailySpendingForDay = 1_000.0,
            withSpending = false,
            isSpendingDeductedFromSalary = true
        )
        LocalShiftSnapshotStore.put(prefs, "محمد علي", snap)
        assertTrue(LocalShiftSnapshotStore.isShiftUsedAcrossWorkers(prefs, listOf("محمد علي"), "ent-1"))
        assertFalse(LocalShiftSnapshotStore.isShiftUsedAcrossWorkers(prefs, listOf("محمد علي"), "unused-uuid"))

        LocalShiftSnapshotStore.renameWorkerKey(prefs, "محمد علي", "محمد علي أحمد")
        assertTrue(LocalShiftSnapshotStore.loadAll(prefs, "محمد علي").isEmpty())
        assertEquals(1, LocalShiftSnapshotStore.loadAll(prefs, "محمد علي أحمد").size)
        assertEquals("مؤسسة ليلية", LocalShiftSnapshotStore.loadAll(prefs, "محمد علي أحمد")["tx-ren-1"]?.shiftName)
    }
}
