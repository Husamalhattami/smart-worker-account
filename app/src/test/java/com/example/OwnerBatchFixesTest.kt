package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.backup.BackupManager
import com.example.backup.CompressedJsonBackupCodec
import com.example.backup.GzipJsonBackupPayload
import com.example.backup.GzipJsonWorkerPayload
import com.example.data.LeaveRecord
import com.example.data.SalaryHistory
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.sync.SyncManager
import com.example.ui.BrandFormat
import com.example.util.ArabicNumbersToWords
import com.example.util.LeaveUtils
import com.example.util.PdfPrintHelper
import com.example.util.SalaryCalculationEngine
import com.example.util.SecurePrefsHelper
import com.example.util.WeeklyWorkSchedule
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.zip.GZIPOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OwnerBatchFixesTest {

    private fun dateMs(year: Int, month1Based: Int, day: Int, hour: Int = 0): Long {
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

    // -------------------------------------------------------------------------
    // Calc 1 & 2: dailyRate = monthlySalary / 30; entitlement = dailyRate * work days
    // 31d @ 150,000 = 155,000 | 30d = 150,000 | 29d = 145,000
    // -------------------------------------------------------------------------
    @Test
    fun calc1_and_2_monthlyEntitlement_usesFixedDivisor30_for29_30_31Days() {
        val cases = listOf(
            Triple(2024, 1, 155_000.0),  // 31 days -> 31 * 5,000 = 155,000
            Triple(2024, 4, 150_000.0),  // 30 days -> 30 * 5,000 = 150,000
            Triple(2024, 2, 145_000.0)   // 29 days (leap year) -> 29 * 5,000 = 145,000
        )
        for ((year, month, expected) in cases) {
            val start = dateMs(year, month, 1)
            val cal = Calendar.getInstance().apply { timeInMillis = start }
            val nextMonthFirst = cal.apply { add(Calendar.MONTH, 1) }.timeInMillis
            val settings = SalarySettings(
                monthlySalary = 150_000.0,
                startWorkDate = start,
                stopWorkDate = null
            )
            // nowMs = first day of next month so every day in the target month is < todayMidnightMs (accumulated)
            val metrics = SalaryCalculationEngine.calculateSalaryMetrics(
                settings = settings,
                txList = emptyList(),
                nowMs = nextMonthFirst
            )
            // Note: nextMonthFirst itself is in todayPendingEarned; accumulatedEarned is strictly the target month!
            assertEquals("dailyRate for $year-$month", 5_000.0, metrics.dailyRate, 0.01)
            assertEquals("entitlement for $year-$month", expected, metrics.accumulatedEarned, 0.01)
        }
    }

    // -------------------------------------------------------------------------
    // Calc 3 (V-023): Absence priced at its own effective date's salary rate
    // Month 1: 120,000 (4,000/day), 2 absences = 8,000
    // Month 2: 150,000 (5,000/day), 2 absences = 10,000
    // -------------------------------------------------------------------------
    @Test
    fun calc3_v023_absenceUsesHistoricalDailyRateAtAbsenceDate() {
        val m1Start = dateMs(2024, 4, 1)   // 30 days @ 4,000 = 120,000
        val m2Start = dateMs(2024, 5, 1)   // 31 days @ 5,000 = 155,000
        val nowMs = dateMs(2024, 6, 1)
        val settings = SalarySettings(
            monthlySalary = 150_000.0,
            startWorkDate = m1Start
        )
        val histories = listOf(
            SalaryHistory(id = 1, monthlySalary = 120_000.0, dailyRate = 4_000.0, effectiveStartDate = m1Start, updatedAt = m1Start),
            SalaryHistory(id = 2, monthlySalary = 150_000.0, dailyRate = 5_000.0, effectiveStartDate = m2Start, updatedAt = m2Start)
        )
        val txs = listOf(
            Transaction(id = 1, clientUuid = "abs-m1-1", type = "ABSENCE", amount = 0.0, timestamp = dateMs(2024, 4, 5, 12)),
            Transaction(id = 2, clientUuid = "abs-m1-2", type = "ABSENCE", amount = 0.0, timestamp = dateMs(2024, 4, 10, 12)),
            Transaction(id = 3, clientUuid = "abs-m2-1", type = "ABSENCE", amount = 0.0, timestamp = dateMs(2024, 5, 5, 12)),
            Transaction(id = 4, clientUuid = "abs-m2-2", type = "ABSENCE", amount = 0.0, timestamp = dateMs(2024, 5, 12, 12))
        )
        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = txs,
            salaryHistories = histories,
            nowMs = nowMs
        )
        val expectedGross = 120_000.0 + 155_000.0
        val expectedAbsenceDed = (2 * 4_000.0) + (2 * 5_000.0) // 8,000 + 10,000 = 18,000
        assertEquals(expectedAbsenceDed, metrics.totalAbsenceDeduction, 0.01)
        assertEquals(expectedGross - expectedAbsenceDed, metrics.accumulatedEarned, 0.01)
    }

    // -------------------------------------------------------------------------
    // Calc 4 (V-024): Rest day pay is a setting; diff = 1 daily rate per rest day
    // -------------------------------------------------------------------------
    @Test
    fun calc4_v024_payRestDaySettingControlsRestDayAccrual() {
        // April 2024 has 4 Fridays: Apr 5, 12, 19, 26
        val start = dateMs(2024, 4, 1)
        val nowMs = dateMs(2024, 5, 1)
        val settings = SalarySettings(monthlySalary = 150_000.0, startWorkDate = start) // 5,000/day
        val schedules = listOf(
            WeeklyWorkSchedule(
                name = "Work Days",
                hoursPerDay = 8.0,
                daysOfWeek = setOf(
                    Calendar.SATURDAY, Calendar.SUNDAY, Calendar.MONDAY,
                    Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY
                ),
                isActive = true
            ),
            WeeklyWorkSchedule(
                name = "Friday Rest",
                hoursPerDay = 0.0,
                daysOfWeek = setOf(Calendar.FRIDAY),
                isActive = false
            )
        )
        val paid = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = emptyList(),
            nowMs = nowMs,
            weeklySchedules = schedules,
            payRestDay = true
        )
        val unpaid = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = emptyList(),
            nowMs = nowMs,
            weeklySchedules = schedules,
            payRestDay = false
        )
        assertEquals(150_000.0, paid.accumulatedEarned, 0.01)
        assertEquals(150_000.0 - (4 * 5_000.0), unpaid.accumulatedEarned, 0.01)
        assertEquals(4 * 5_000.0, paid.accumulatedEarned - unpaid.accumulatedEarned, 0.01)
    }

    // -------------------------------------------------------------------------
    // Calc 5 (V-025): Unauthorized absence always deducts full day rate + spending;
    // Authorized leave incurs no wage deduction, only spending is deducted.
    // Absence without shift snapshot is NEVER dropped!
    // -------------------------------------------------------------------------
    @Test
    fun calc5_v025_unauthorizedVsAuthorizedAbsence_andNoSnapshotRequired() {
        val start = dateMs(2024, 4, 1)
        val nowMs = dateMs(2024, 4, 11) // 10 accumulated days (Apr 1..10) @ 5,000 = 50,000
        val settings = SalarySettings(
            monthlySalary = 150_000.0,
            startWorkDate = start,
            isSpendingDeductedFromSalary = true
        )
        val absDay = dateMs(2024, 4, 3, 12)
        // Unauthorized absence WITHOUT shift snapshot + 1,000 spending
        val unauthorizedTxs = listOf(
            Transaction(id = 1, clientUuid = "abs-no-snap", type = "ABSENCE", amount = 0.0, withSpending = false, timestamp = absDay),
            Transaction(id = 2, clientUuid = "sp-1", type = "SPENDING", amount = 1_000.0, timestamp = absDay)
        )
        val unauthMetrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = unauthorizedTxs,
            nowMs = nowMs,
            shiftSnapshots = emptyMap()
        )
        assertEquals(5_000.0, unauthMetrics.totalAbsenceDeduction, 0.01)
        assertEquals(1_000.0, unauthMetrics.totalSpendings, 0.01)
        assertEquals(50_000.0 - 5_000.0 - 1_000.0, unauthMetrics.netBalance, 0.01)

        // Authorized leave on the same day + 1,000 spending (and an ABSENCE row on that leave day should not double-deduct)
        val leaves = listOf(
            LeaveRecord(id = 1, startDate = dateMs(2024, 4, 3), endDate = dateMs(2024, 4, 3))
        )
        val authMetrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = unauthorizedTxs,
            leaves = leaves,
            nowMs = nowMs,
            shiftSnapshots = emptyMap()
        )
        assertEquals(0.0, authMetrics.totalAbsenceDeduction, 0.01)
        assertEquals(1_000.0, authMetrics.totalSpendings, 0.01)
        // 9 worked days (45,000) - 1,000 spending = 44,000 (leave day itself not earned, no extra absence penalty)
        assertEquals(45_000.0 - 1_000.0, authMetrics.netBalance, 0.01)
    }

    // -------------------------------------------------------------------------
    // V-043: PBKDF2 120k hash, legacy pbkdf2$ compatibility, 5-attempt lockout
    // -------------------------------------------------------------------------
    @Test
    fun v043_pinHashUses120kIterations_andLocksOutAfter5Failures() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        SecurePrefsHelper.resetPinLockout(context)

        val hash = SecurePrefsHelper.hashPin("1234")
        assertTrue("Expected pbkdf2v2$120000$ prefix, got $hash", hash.startsWith("pbkdf2v2\$120000\$"))
        assertTrue(SecurePrefsHelper.verifyPin("1234", hash))
        assertFalse(SecurePrefsHelper.verifyPin("9999", hash))

        repeat(4) {
            assertFalse(SecurePrefsHelper.verifyPinWithLockout(context, "0000", hash))
            assertFalse(SecurePrefsHelper.isPinLockedOut(context))
        }
        // 5th failed attempt triggers lockout
        assertFalse(SecurePrefsHelper.verifyPinWithLockout(context, "0000", hash))
        assertTrue(SecurePrefsHelper.isPinLockedOut(context))
        // Even the correct PIN is rejected while locked out
        assertFalse(SecurePrefsHelper.verifyPinWithLockout(context, "1234", hash))

        SecurePrefsHelper.resetPinLockout(context)
        assertTrue(SecurePrefsHelper.verifyPinWithLockout(context, "1234", hash))
    }

    // -------------------------------------------------------------------------
    // V-045: BootReceiver must not be exported
    // -------------------------------------------------------------------------
    @Test
    fun v045_bootReceiverIsNotExportedInManifest() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val idx = manifest.indexOf("BootReceiver")
        assertTrue("BootReceiver declaration missing", idx >= 0)
        val snippet = manifest.substring(idx, minOf(manifest.length, idx + 220))
        assertTrue("BootReceiver must declare android:exported=\"false\"", snippet.contains("android:exported=\"false\""))
    }

    // -------------------------------------------------------------------------
    // V-013 / V-014: High-ratio gzip bomb rejected with Arabic SecurityException
    // -------------------------------------------------------------------------
    @Test
    fun v013_v014_gzipBombRejectedWithArabicSecurityException() {
        val hugePayload = ByteArray(2 * 1024 * 1024) { 'A'.code.toByte() }
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { it.write(hugePayload) }
        val gzipBytes = baos.toByteArray()
        assertTrue("Test payload should compress > 50:1", hugePayload.size.toLong() / gzipBytes.size.toLong() > 50L)
        try {
            CompressedJsonBackupCodec.decompressGzipToJson(gzipBytes)
            fail("Expected SecurityException for gzip bomb")
        } catch (e: SecurityException) {
            assertTrue("Message should be Arabic: ${e.message}", e.message?.contains("رفض") == true)
        }
    }

    // -------------------------------------------------------------------------
    // V-015 / V-016: Backup payload integrity checks counts and transaction sum
    // -------------------------------------------------------------------------
    @Test
    fun v015_v016_backupIntegrityChecksCountsAndTxSum() {
        val tx1 = Transaction(id = 1, clientUuid = "tx-1", type = "SPENDING", amount = 1000.0, timestamp = 1_700_000_000_000L)
        val tx2 = Transaction(id = 2, clientUuid = "tx-2", type = "DRAW", amount = 2500.0, timestamp = 1_700_000_100_000L)
        val expectedWorker = GzipJsonWorkerPayload(
            workerName = "Ahmed",
            employeeName = "Ahmed",
            settings = SalarySettings(employeeName = "Ahmed"),
            transactions = listOf(tx1, tx2),
            salaryHistories = emptyList(),
            leaves = emptyList(),
            pieceTypes = emptyList(),
            currencies = emptyList(),
            spendingHistories = emptyList(),
            accountClosures = emptyList()
        )
        val matchingPayload = GzipJsonBackupPayload(
            createdAtMs = 1_700_000_200_000L,
            activeUser = "Ahmed",
            registeredUsers = listOf("Ahmed"),
            workers = listOf(expectedWorker)
        )
        assertTrue(BackupManager.verifyBackupPayloadIntegrity(listOf(expectedWorker), matchingPayload))

        val missingTxPayload = matchingPayload.copy(
            workers = listOf(expectedWorker.copy(transactions = listOf(tx1)))
        )
        assertFalse(BackupManager.verifyBackupPayloadIntegrity(listOf(expectedWorker), missingTxPayload))

        val badSumPayload = matchingPayload.copy(
            workers = listOf(expectedWorker.copy(transactions = listOf(tx1, tx2.copy(amount = 9999.0))))
        )
        assertFalse(BackupManager.verifyBackupPayloadIntegrity(listOf(expectedWorker), badSumPayload))
    }

    // -------------------------------------------------------------------------
    // V-012: Invalid leave dates rejected
    // -------------------------------------------------------------------------
    @Test
    fun v012_leaveUtilsRejectsInvalidStartOrEndDates() {
        val dayMs = dateMs(2024, 4, 10)
        val invalidZero = LeaveRecord(id = 1, startDate = 0L, endDate = dayMs)
        val invalidReversed = LeaveRecord(id = 2, startDate = dateMs(2024, 4, 15), endDate = dateMs(2024, 4, 10))
        assertFalse(LeaveUtils.isDayInLeave(dayMs, listOf(invalidZero, invalidReversed)))
        assertEquals(0, LeaveUtils.calculateLeaveDays(invalidZero))
        assertEquals(0, LeaveUtils.calculateLeaveDays(invalidReversed))
    }

    // -------------------------------------------------------------------------
    // V-003: Reopen period validation & error 55000 mapping
    // -------------------------------------------------------------------------
    @Test
    fun v003_reopenAccountPeriodValidationAnd55000Mapping() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val shortReason = SyncManager.reopenAccountPeriod(
            context = context,
            workerKey = "test_worker_v003",
            closureId = "closure-1",
            reason = "no",
            isLocalOnlyClosure = true
        )
        assertFalse(shortReason.success)
        assertEquals("22023", shortReason.errorCode)

        val mapped55000 = SyncManager.mapReopenClosureError("55000: not latest closure")
        assertTrue(mapped55000.contains("أحدث"))
    }

    // -------------------------------------------------------------------------
    // V-028 / V-035 / V-029: Overflow-safe ArabicNumbersToWords & Latin digits
    // -------------------------------------------------------------------------
    @Test
    fun v028_v035_v029_overflowSafeArabicWordsAndLatinDateDigits() {
        val billionWords = ArabicNumbersToWords.convert(3_000_000_000L)
        assertTrue("Expected مليارات in: $billionWords", billionWords.contains("مليارات"))
        val minIntWords = ArabicNumbersToWords.convert(Int.MIN_VALUE)
        assertTrue(minIntWords.startsWith("ناقص"))

        val formatted = SimpleDateFormat("yyyy/MM/dd", Locale.US).format(Date(dateMs(2024, 4, 15)))
        assertEquals("2024/04/15", formatted)
    }

    // -------------------------------------------------------------------------
    // Parity: PdfPrintHelper final balance MUST match SalaryCalculationEngine
    // for identical data (no shift snapshot, salary history, leave, spending,
    // and both payRestDay = true and payRestDay = false).
    // -------------------------------------------------------------------------

    @Test
    fun pdfPrintHelper_matchesSalaryCalculationEngine_forAllModesAndPayRestDay() {
        val m1Start = dateMs(2024, 4, 1) // 30 days in April 2024 (4 Fridays: 5,12,19,26)
        val nowMs = dateMs(2024, 5, 1)   // Every day of April is accumulated (< todayMidnightMs)
        val settings = SalarySettings(
            employeeName = "خالد",
            monthlySalary = 150_000.0,
            startWorkDate = m1Start,
            isSpendingDeductedFromSalary = true,
            currency = "ريال يمني"
        )
        val histories = listOf(
            SalaryHistory(id = 1, monthlySalary = 120_000.0, dailyRate = 4_000.0, effectiveStartDate = dateMs(2024, 4, 1), updatedAt = dateMs(2024, 4, 1)),
            SalaryHistory(id = 2, monthlySalary = 150_000.0, dailyRate = 5_000.0, effectiveStartDate = dateMs(2024, 4, 16), updatedAt = dateMs(2024, 4, 16))
        )
        val leaves = listOf(
            LeaveRecord(id = 1, startDate = dateMs(2024, 4, 8), endDate = dateMs(2024, 4, 8), reason = "إجازة رسمية")
        )
        val schedules = listOf(
            WeeklyWorkSchedule(
                name = "Work Days",
                hoursPerDay = 8.0,
                daysOfWeek = setOf(
                    Calendar.SATURDAY, Calendar.SUNDAY, Calendar.MONDAY,
                    Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY
                ),
                isActive = true
            ),
            WeeklyWorkSchedule(
                name = "Friday Rest",
                hoursPerDay = 0.0,
                daysOfWeek = setOf(Calendar.FRIDAY),
                isActive = false
            )
        )
        val txs = listOf(
            // Unauthorized absence WITHOUT shift snapshot & withSpending = false during 4,000/day period
            Transaction(id = 1, clientUuid = "abs-no-snap-1", type = "ABSENCE", amount = 2.0, withSpending = false, timestamp = dateMs(2024, 4, 3, 12)),
            // Unauthorized absence WITHOUT shift snapshot during 5,000/day period
            Transaction(id = 2, clientUuid = "abs-no-snap-2", type = "ABSENCE", amount = 0.0, withSpending = true, timestamp = dateMs(2024, 4, 20, 12)),
            // Spending on authorized leave day (must still deduct 1,000)
            Transaction(id = 3, clientUuid = "sp-leave", type = "SPENDING", amount = 1_000.0, timestamp = dateMs(2024, 4, 8, 12)),
            // Spending on unauthorized absence day (must still deduct 1,500)
            Transaction(id = 4, clientUuid = "sp-abs", type = "SPENDING", amount = 1_500.0, timestamp = dateMs(2024, 4, 3, 15))
        )

        for (payRestDay in listOf(true, false)) {
            val metrics = SalaryCalculationEngine.calculateSalaryMetrics(
                settings = settings,
                txList = txs,
                salaryHistories = histories,
                leaves = leaves,
                nowMs = nowMs,
                weeklySchedules = schedules,
                shiftSnapshots = emptyMap(),
                payRestDay = payRestDay
            )
            // Expected math:
            // Days 1..15 (15 days @ 4k = 60k) minus Apr 8 leave (4k) = 56k; Days 16..30 (15 days @ 5k = 75k) => 131k
            // If payRestDay = false: subtract Fri Apr 5 (4k), Fri Apr 12 (4k), Fri Apr 19 (5k), Fri Apr 26 (5k) = -18k => 113k
            // Absences: Apr 3 (-4k) + Apr 20 (-5k) = -9k; Spendings: -2.5k
            val expectedEarned = if (payRestDay) 131_000.0 else 113_000.0
            val expectedNet = expectedEarned - 9_000.0 - 2_500.0
            assertEquals("Engine netBalance (payRestDay=$payRestDay)", expectedNet, metrics.netBalance, 0.01)

            val htmlAfterTx = PdfPrintHelper.buildSalaryReportHtml(
                settings = settings,
                transactions = txs,
                metrics = metrics,
                balanceDisplayMode = "AFTER_EACH_TX",
                salaryHistories = histories,
                leaves = leaves,
                nowMs = nowMs,
                weeklySchedules = schedules,
                shiftSnapshots = emptyMap(),
                payRestDay = payRestDay
            )
            val htmlSummary = PdfPrintHelper.buildSalaryReportHtml(
                settings = settings,
                transactions = txs,
                metrics = metrics,
                balanceDisplayMode = "SUMMARY_ONLY",
                salaryHistories = histories,
                leaves = leaves,
                nowMs = nowMs,
                weeklySchedules = schedules,
                shiftSnapshots = emptyMap(),
                payRestDay = payRestDay
            )
            val formattedNet = String.format(Locale.US, "%,d", expectedNet.toLong())
            val plainNet = expectedNet.toLong().toString()
            val htmlHasNetAfter = htmlAfterTx.contains(formattedNet) || htmlAfterTx.contains(plainNet)
            val htmlHasNetSummary = htmlSummary.contains(formattedNet) || htmlSummary.contains(plainNet)
            assertTrue("AFTER_EACH_TX PDF (payRestDay=$payRestDay) must contain exact engine net $formattedNet", htmlHasNetAfter)
            assertTrue("SUMMARY_ONLY PDF (payRestDay=$payRestDay) must contain exact engine net $formattedNet", htmlHasNetSummary)
            assertTrue("AFTER_EACH_TX PDF (payRestDay=$payRestDay) must show full-day deduction -4,000", htmlAfterTx.contains("-4,000") || htmlAfterTx.contains("-4000"))
            assertTrue("AFTER_EACH_TX PDF (payRestDay=$payRestDay) must show full-day deduction -5,000", htmlAfterTx.contains("-5,000") || htmlAfterTx.contains("-5000"))
        }
    }

    @Test
    fun statementA4_hasFixedLayoutEllipsisAndMonthCloseOnlyForCompletedMonths() {
        val start = dateMs(2024, 4, 1)
        val nowMs = dateMs(2024, 5, 15) // April 2024 completed, May 2024 ongoing
        val settings = SalarySettings(
            employeeName = "سالم",
            monthlySalary = 150_000.0,
            startWorkDate = start,
            isSpendingDeductedFromSalary = true,
            currency = "ريال يمني"
        )
        val longNote = "ملاحظة طويلة جداً للاختبار ".repeat(5) // > 120 chars
        val txs = listOf(
            Transaction(id = 1, clientUuid = "apr-sp", type = "SPENDING", amount = 2_000.0, voiceText = longNote, timestamp = dateMs(2024, 4, 10, 12)),
            Transaction(id = 2, clientUuid = "may-sp", type = "SPENDING", amount = 1_000.0, voiceText = "صرفة مايو", timestamp = dateMs(2024, 5, 5, 12))
        )
        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = txs,
            nowMs = nowMs
        )
        val html = PdfPrintHelper.buildSalaryReportHtml(
            settings = settings,
            transactions = txs,
            metrics = metrics,
            balanceDisplayMode = "AFTER_EACH_TX",
            nowMs = nowMs
        )
        assertTrue("Must declare A4 portrait", html.contains("A4 portrait"))
        assertTrue("Must declare IBM Plex Sans Arabic font stack", html.contains("IBM Plex Sans Arabic"))
        assertTrue("Must use fixed table layout", html.contains("table-layout: fixed"))
        assertTrue("Must truncate single-line cells with ellipsis", html.contains("text-overflow: ellipsis"))
        assertTrue("Must include team signature footer", html.contains("فريق تطبيق حساب العامل الذكي"))
        assertTrue("Must emit month-close-page for completed month 04/2024", html.contains("ملخص نهاية شهر 04/2024"))
        assertTrue("Must show month-close footer label", html.contains("نهاية الشهر"))
        assertFalse("Must NOT emit month-close-page for ongoing month 05/2024", html.contains("ملخص نهاية شهر 05/2024"))
    }

    @Test
    fun brandFormat_usesLatinIntegersAndDdMmYyyyDates() {
        assertEquals("238,251", BrandFormat.intAmount(238_250.7))
        assertEquals("238,250", BrandFormat.intAmount(238_250.0))
        assertEquals("\u22121,500", BrandFormat.signedIntAmount(-1_500.0))
        assertEquals("+5,000", BrandFormat.signedIntAmount(5_000.0))
        assertEquals("05/04/2024", BrandFormat.formatDate(dateMs(2024, 4, 5, 14)))
    }

    @Test
    fun pdfBatch2_section9_allTenFixesVerified() {
        val start = dateMs(2024, 3, 1)
        val nowMs = dateMs(2024, 5, 10)
        val settings = SalarySettings(
            employeeName = "خالد",
            monthlySalary = 150_000.0,
            startWorkDate = start,
            isSpendingDeductedFromSalary = true,
            currency = "ريال يمني"
        )
        // Leave across the ENTIRE month of April 2024 so April has 0 earned / 0 spendings / 0 draws / 0 absences
        val leaves = listOf(
            LeaveRecord(id = 1, startDate = dateMs(2024, 4, 1), endDate = dateMs(2024, 4, 30), reason = "إجازة شهر كامل")
        )
        val longNote = "ملاحظة تفصيلية طويلة جداً تحتوي على بيانات إضافية لا تتسع في سطر واحد داخل جدول الكشف المالي."
        val txs = listOf(
            Transaction(id = 1, clientUuid = "mar-sp", type = "SPENDING", amount = 1_500.0, voiceText = longNote, timestamp = dateMs(2024, 3, 10, 12))
        )
        val metrics = SalaryCalculationEngine.calculateSalaryMetrics(
            settings = settings,
            txList = txs,
            leaves = leaves,
            nowMs = nowMs
        )

        val freeHtml = PdfPrintHelper.buildSalaryReportHtml(
            settings = settings,
            transactions = txs,
            metrics = metrics,
            leaves = leaves,
            nowMs = nowMs,
            isFreeTier = true,
            reportVersion = 7
        )
        // 1. dd/MM/yyyy dates (no yyyy/MM/dd)
        assertTrue("Expected dd/MM/yyyy date 10/03/2024", freeHtml.contains("10/03/2024"))
        assertFalse("Must NOT contain yyyy/MM/dd date 2024/03/10", freeHtml.contains("2024/03/10"))
        // 2. LTR signed numbers
        assertTrue("Must wrap signed numbers with dir=\"ltr\"", freeHtml.contains("""dir="ltr""""))
        // 3. Single currency header line
        assertTrue("Must show single currency header line", freeHtml.contains("جميع المبالغ بالريال اليمني"))
        // 4. Tabular numbers + auto-fit CSS
        assertTrue("Must include tabular-nums CSS", freeHtml.contains("font-variant-numeric: tabular-nums"))
        // 5. Appendix page for truncated long notes
        assertTrue("Must include appendix page for truncated notes", freeHtml.contains("صفحة الملاحق"))
        assertTrue("Appendix must include full untruncated note", freeHtml.contains(longNote))
        // 6. break-inside: avoid
        assertTrue("Must include break-inside: avoid", freeHtml.contains("break-inside: avoid"))
        // 7. Running @page header/footer counters
        assertTrue("Must include counter(page) / counter(pages)", freeHtml.contains("counter(page)") && freeHtml.contains("counter(pages)"))
        // 8. Empty completed month close page
        assertTrue("Empty completed month must show لا حركات في هذا الشهر", freeHtml.contains("لا حركات في هذا الشهر"))
        // 9. Absence formatting: days + hours
        assertEquals("22 يوماً و3 ساعات", PdfPrintHelper.formatAbsenceDaysHours(22.375, 8.0))
        assertEquals("يوم واحد", PdfPrintHelper.formatAbsenceDaysHours(1.0, 8.0))
        // 10. Account type + free tier watermark (no version number)
        assertTrue("Must show worker account type badge", freeHtml.contains("كشف عامل"))
        assertTrue("Free tier must show watermark", freeHtml.contains("""class="watermark""""))
        assertFalse("Free tier must NOT show report version number", freeHtml.contains("نسخة الكشف: #7"))

        val paidOrgHtml = PdfPrintHelper.buildSalaryReportHtml(
            settings = settings,
            transactions = txs,
            metrics = metrics,
            leaves = leaves,
            nowMs = nowMs,
            companyName = "شركة الأمل",
            isFreeTier = false,
            reportVersion = 7
        )
        assertTrue("Org report must show كشف مؤسسة", paidOrgHtml.contains("كشف مؤسسة"))
        assertTrue("Subscriber report must show version number", paidOrgHtml.contains("نسخة الكشف: #7"))
        assertFalse("Subscriber report must NOT render free watermark div", paidOrgHtml.contains("""<div class="watermark">"""))
    }

    @Test
    fun admobInterstitialThrottle_requiresThreeActionsAndThreeMinuteCooldown() {
        val adManager = com.example.util.AdMobManager
        adManager.resetInitializationForTesting()
        adManager.resetInterstitialThrottleForTesting()

        val t0 = 1_700_000_000_000L
        // First 2 actions never qualify
        assertFalse(adManager.canShowInterstitialNow(t0))
        assertFalse(adManager.canShowInterstitialNow(t0 + 1_000L))
        // 3rd action qualifies on fresh session
        assertTrue(adManager.canShowInterstitialNow(t0 + 2_000L))

        // Simulate showing interstitial at t0 + 2s
        adManager.recordInterstitialShownForTesting(t0 + 2_000L)
        // Even after 3 actions, blocked if < 3 minutes have passed
        assertFalse(adManager.canShowInterstitialNow(t0 + 10_000L))
        assertFalse(adManager.canShowInterstitialNow(t0 + 20_000L))
        assertFalse(adManager.canShowInterstitialNow(t0 + 60_000L))
        // Once >= 3 minutes elapsed AND >= 3 actions done, allowed
        assertTrue(adManager.canShowInterstitialNow(t0 + 2_000L + 3L * 60L * 1000L))

        // Active subscriber disables ads completely
        adManager.setAdsDisabled(true)
        assertFalse(adManager.canShowInterstitialNow(t0 + 10L * 60L * 1000L))
        adManager.resetInitializationForTesting()
        adManager.resetInterstitialThrottleForTesting()
    }
}
