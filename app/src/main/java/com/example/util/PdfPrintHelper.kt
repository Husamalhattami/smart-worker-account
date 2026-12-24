package com.example.util

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.print.PrintAttributes
import android.print.PrintManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import android.util.Log
import com.example.data.LeaveRecord
import com.example.data.SalaryHistory
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.sync.MoneyUtils
import com.example.viewmodel.SalaryMetrics
import java.text.SimpleDateFormat
import java.util.*

object PdfPrintHelper {

    internal tailrec fun findActivity(context: Context?): Activity? = when (context) {
        is Activity -> context
        is ContextWrapper -> findActivity(context.baseContext)
        else -> null
    }

    private fun isSameDay(ms1: Long, ms2: Long): Boolean {
        val c1 = Calendar.getInstance().apply { timeInMillis = ms1 }
        val c2 = Calendar.getInstance().apply { timeInMillis = ms2 }
        return c1.get(Calendar.YEAR) == c2.get(Calendar.YEAR) &&
               c1.get(Calendar.DAY_OF_YEAR) == c2.get(Calendar.DAY_OF_YEAR)
    }

    private fun escapeHtml(text: String?): String {
        if (text.isNullOrEmpty()) return ""
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&#39;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun fmtInt(amount: Double): String {
        val rounded = MoneyUtils.roundMoney2(amount)
        val nearestWhole = kotlin.math.round(rounded)
        return if (kotlin.math.abs(rounded - nearestWhole) < 0.005) {
            String.format(Locale.US, "%,d", nearestWhole.toLong())
        } else {
            String.format(Locale.US, "%,.2f", rounded)
        }
    }

    private fun fmtAbsInt(amount: Double): String = fmtInt(kotlin.math.abs(amount))

    private fun fmtQty(qty: Double): String {
        val rounded = MoneyUtils.roundMoney2(qty)
        val nearestWhole = kotlin.math.round(rounded)
        return if (kotlin.math.abs(rounded - nearestWhole) < 0.005) {
            nearestWhole.toLong().toString()
        } else {
            String.format(Locale.US, "%,.2f", rounded).trimEnd('0').trimEnd('.')
        }
    }

    private fun formatBalanceHtml(balance: Double, currency: String, balanceDisplayMode: String): String {
        if (balanceDisplayMode == "END_OF_REPORT") return "-"
        val rounded = MoneyUtils.roundMoney2(balance)
        val safeCurr = escapeHtml(currency)
        return when {
            rounded > 0.001 -> """<span style="color: #047857; font-weight: bold; white-space: nowrap;">له: ${fmtInt(rounded)} $safeCurr</span>"""
            rounded < -0.001 -> """<span style="color: #b91c1c; font-weight: bold; white-space: nowrap;">عليه: ${fmtAbsInt(rounded)} $safeCurr</span>"""
            else -> """<span style="color: #64748b; font-weight: bold; white-space: nowrap;">0 $safeCurr</span>"""
        }
    }

    fun printSalaryReport(
        context: Context,
        settings: SalarySettings,
        transactions: List<Transaction>,
        metrics: SalaryMetrics,
        startDateFilter: Long? = null,
        endDateFilter: Long? = null,
        showTotalSummary: Boolean = true,
        balanceDisplayMode: String = "AFTER_EACH_TX", // "SUMMARY_ONLY", "AFTER_EACH_TX", "END_OF_MONTH", "END_OF_REPORT"
        transactionTypeFilter: String = "ALL", // "ALL", "SPENDING", "DRAW", "BONUS", "DEDUCTION", "ABSENCE", "DEPOSIT", "PIECE_WORK", "SETTLEMENT"
        salaryHistories: List<SalaryHistory> = emptyList(),
        leaves: List<LeaveRecord> = emptyList(),
        companyName: String = "",
        companyContact: String = "",
        onSuccess: (() -> Unit)? = null
    ) {
        val empName = if (settings.employeeName.isBlank()) "العامل" else settings.employeeName.trim()
        val htmlContent = buildSalaryReportHtml(
            settings = settings,
            transactions = transactions,
            metrics = metrics,
            startDateFilter = startDateFilter,
            endDateFilter = endDateFilter,
            showTotalSummary = showTotalSummary,
            balanceDisplayMode = balanceDisplayMode,
            transactionTypeFilter = transactionTypeFilter,
            salaryHistories = salaryHistories,
            leaves = leaves,
            companyName = companyName,
            companyContact = companyContact
        )

        val activity = findActivity(context)
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            Log.w("PdfPrintHelper", "Cannot launch salary PDF print: no active Activity found.")
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(
                    context.applicationContext ?: context,
                    AppErrorFormatter.withCode("تعذر فتح شاشة الطباعة حالياً، يرجى المحاولة من الشاشة الرئيسية.", "PDF-NO-ACTIVITY"),
                    Toast.LENGTH_LONG
                ).show()
            }
            return
        }

        // Run on UI Thread to initialize WebView and print
        activity.runOnUiThread {
            val printManager = activity.getSystemService(Context.PRINT_SERVICE) as? PrintManager
            if (printManager == null) {
                Toast.makeText(
                    activity,
                    AppErrorFormatter.withCode("خدمة الطباعة غير متوفرة على هذا الجهاز.", "PDF-NO-SERVICE"),
                    Toast.LENGTH_LONG
                ).show()
                return@runOnUiThread
            }
            val webView = WebView(activity)
            webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    val employeeCleanName = empName.replace(Regex("[^\\p{L}\\p{N}_-]+"), "_").trim('_').ifBlank { "العامل" }
                    val jobName = "كشف_حساب_$employeeCleanName"

                    val printAdapter = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        webView.createPrintDocumentAdapter(jobName)
                    } else {
                        @Suppress("DEPRECATION")
                        webView.createPrintDocumentAdapter()
                    }

                    printManager.print(
                        jobName,
                        printAdapter,
                        PrintAttributes.Builder().build()
                    )
                    Log.d("PdfPrintHelper", "PDF_SUCCESS")
                    Toast.makeText(activity, "جاري فتح كشف الحساب ونظام الطباعة / PDF...", Toast.LENGTH_SHORT).show()
                    onSuccess?.invoke()
                }
            }

            webView.loadDataWithBaseURL(null, htmlContent, "text/html", "utf-8", null)
        }
    }

    internal fun buildSalaryReportHtml(
        settings: SalarySettings,
        transactions: List<Transaction>,
        metrics: SalaryMetrics,
        startDateFilter: Long? = null,
        endDateFilter: Long? = null,
        showTotalSummary: Boolean = true,
        balanceDisplayMode: String = "AFTER_EACH_TX",
        transactionTypeFilter: String = "ALL",
        salaryHistories: List<SalaryHistory> = emptyList(),
        leaves: List<LeaveRecord> = emptyList(),
        nowMs: Long = System.currentTimeMillis(),
        companyName: String = "",
        companyContact: String = ""
    ): String {
        val sdf = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US)
        val dateString = sdf.format(Date(nowMs))

        val startSdf = SimpleDateFormat("yyyy/MM/dd", Locale.US)
        val currency = if (settings.currency.isBlank()) "ريال" else settings.currency
        val currencyHtml = escapeHtml(currency)

        // Exclude deleted records and no-spending absences; deduplicate by clientUuid to prevent duplicate statement rows
        val activeAllTransactions = transactions
            .filter { SalaryCalculationEngine.isValidFinancialTransaction(it) && !(it.type == "ABSENCE" && !it.withSpending) }
            .distinctBy { tx ->
                tx.clientUuid.trim().ifBlank { "${tx.id}|${tx.type}|${tx.timestamp}|${tx.amount}" }
            }
        val activeHistories = salaryHistories.filter { !it.isDeleted }
        val activeLeaves = leaves.filter { !it.isDeleted }

        // Full statement MUST start from the very first day of work, NEVER from the last settlement date
        val earliestTxMs = activeAllTransactions.minOfOrNull { it.timestamp }
        val trueFirstWorkDayMs = if (earliestTxMs != null) {
            minOf(settings.startWorkDate, earliestTxMs)
        } else {
            settings.startWorkDate
        }
        val startWorkDateStr = startSdf.format(Date(trueFirstWorkDayMs))

        val startCal = Calendar.getInstance().apply {
            timeInMillis = startDateFilter ?: trueFirstWorkDayMs
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        // Clamp upper cutoff to minOf(endDateFilter, nowMs end-of-day, stopWorkDate end-of-day)
        val maxAllowedEndMs = SalaryCalculationEngine.effectiveCutoffEndMs(nowMs, settings.stopWorkDate)
        val rawEndMs = endDateFilter?.let { SalaryCalculationEngine.endOfDayMs(it) } ?: nowMs
        val clampedEndMs = minOf(rawEndMs, maxAllowedEndMs)

        val endCal = Calendar.getInstance().apply {
            timeInMillis = clampedEndMs
        }

        val effectiveStartMs = startCal.timeInMillis
        val effectiveEndMs = endCal.timeInMillis

        // Reject an inverted date range instead of silently producing a misleading financial statement.
        if (effectiveStartMs > effectiveEndMs) {
            val safeEmployee = escapeHtml(settings.employeeName.ifBlank { "العامل" })
            val safeCompany = escapeHtml(companyName.trim())
            return """
                <!DOCTYPE html>
                <html dir="rtl" lang="ar">
                <head><meta charset="UTF-8"><meta name="viewport" content="width=device-width, initial-scale=1.0">
                <title>نطاق تاريخ غير صالح</title></head>
                <body style="font-family: sans-serif; direction: rtl; padding: 28px; color: #334155;">
                    ${if (safeCompany.isNotBlank()) "<h3>$safeCompany</h3>" else ""}
                    <h2>تعذر إنشاء كشف الحساب</h2>
                    <p>للعامل: $safeEmployee</p>
                    <p>تاريخ البداية يجب ألا يتجاوز تاريخ النهاية. يرجى تصحيح الفترة ثم إعادة المعاينة أو الطباعة.</p>
                </body>
                </html>
            """.trimIndent()
        }

        // The midnight timestamp of the last day to iterate through in loops
        val lastDayMidnightMs = SalaryCalculationEngine.startOfDayMs(effectiveEndMs)

        val isPieceMode = settings.workMode == "PIECE"
        val dailyWage = if (!isPieceMode) SalaryCalculationEngine.resolveDailyRateForDay(lastDayMidnightMs, settings, activeHistories) else 0.0

        // All active transactions inside the clamped date range (used for authoritative financial totals)
        val periodTransactions = activeAllTransactions.filter { tx ->
            tx.timestamp in startCal.timeInMillis..endCal.timeInMillis
        }.sortedWith(compareBy({ it.timestamp }, { if (it.type == "SETTLEMENT") 1 else 0 }))

        // Display-filtered transactions (for filtered table views only)
        val filteredTransactions = periodTransactions.filter { tx ->
            when (transactionTypeFilter) {
                "SPENDING" -> tx.type == "SPENDING"
                "DRAW" -> tx.type == "DRAW"
                "BONUS" -> tx.type == "BONUS"
                "DEDUCTION" -> tx.type == "DEDUCTION"
                "ABSENCE" -> tx.type == "ABSENCE"
                "DEPOSIT" -> tx.type == "DEPOSIT"
                "PIECE_WORK" -> tx.type == "PIECE_WORK"
                "SETTLEMENT" -> tx.type == "OPENING_BALANCE" || tx.type == "SETTLEMENT"
                else -> true
            }
        }

        // Type filter label
        val typeFilterTitle = when (transactionTypeFilter) {
            "SPENDING" -> "كشف الصرفيات والمصروفات اليومية"
            "DRAW" -> "كشف السحبيات والسلف المالية"
            "BONUS" -> "كشف المكافآت المالية"
            "DEDUCTION" -> "كشف الخصومات المالية"
            "ABSENCE" -> "كشف سجل الغيابات وخصم الساعات"
            "DEPOSIT" -> "كشف الإيداعات والدفعات للحساب"
            "PIECE_WORK" -> "كشف إنتاج وأجور القطع"
            "SETTLEMENT" -> "كشف التصفيات الأسبوعية والأرصدة"
            else -> if (isPieceMode) "كشف حساب مالي (نظام القطعة)" else "كشف حساب مالي شامل"
        }

        // Period filter label text
        val periodLabel = if (startDateFilter != null && endDateFilter != null) {
            "من ${startSdf.format(Date(startDateFilter))} إلى ${startSdf.format(Date(endDateFilter))}"
        } else if (startDateFilter != null) {
            "من ${startSdf.format(Date(startDateFilter))}"
        } else if (endDateFilter != null) {
            "حتى ${startSdf.format(Date(endDateFilter))}"
        } else {
            "كشف شامل من أول يوم عمل ($startWorkDateStr) حتى اليوم"
        }

        // Calculate opening balance at report start date
        val openingTx = activeAllTransactions.filter { it.type == "OPENING_BALANCE" }.minByOrNull { it.timestamp }
        val initialOpeningAmount = openingTx?.amount?.takeIf { it.isFinite() } ?: settings.openingBalance.takeIf { it.isFinite() } ?: 0.0
        val initialStartDateMs = openingTx?.timestamp ?: settings.startWorkDate

        val (reportOpeningBalance, reportStartDateStr) = if (startCal.timeInMillis <= initialStartDateMs) {
            Pair(initialOpeningAmount, startSdf.format(Date(startCal.timeInMillis)))
        } else {
            val priorSettlement = activeAllTransactions.filter { it.type == "SETTLEMENT" && it.timestamp < startCal.timeInMillis }
                .maxByOrNull { it.timestamp }
            val baseOpening = priorSettlement?.amount ?: initialOpeningAmount
            val baseMs = priorSettlement?.let {
                Calendar.getInstance().apply {
                    timeInMillis = it.timestamp
                    add(Calendar.DAY_OF_YEAR, 1)
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis
            } ?: initialStartDateMs

            val priorTxs = activeAllTransactions.filter { it.timestamp >= baseMs && it.timestamp < startCal.timeInMillis && it.type != "SETTLEMENT" && it.type != "OPENING_BALANCE" }
            val priorSpendings = priorTxs.filter { it.type == "SPENDING" }.sumOf { it.amount } + (if (priorSettlement == null) settings.priorSpendingsAmount.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0 else 0.0)
            val priorDraws = priorTxs.filter { it.type == "DRAW" }.sumOf { it.amount } + (if (priorSettlement == null) settings.priorDrawsAmount.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0 else 0.0)
            val priorDeposits = priorTxs.filter { it.type == "DEPOSIT" }.sumOf { it.amount }
            val priorBonuses = priorTxs.filter { it.type == "BONUS" }.sumOf { it.amount }
            val priorOtherDeductions = priorTxs.filter { it.type == "DEDUCTION" }.sumOf { it.amount }
            val priorAbsenceTx = priorTxs.filter { it.type == "ABSENCE" }
            
            var priorEarnedSalary = 0.0
            var priorAbsenceDeduction = 0.0

            if (isPieceMode) {
                priorEarnedSalary = priorTxs.filter { it.type == "PIECE_WORK" }.sumOf(SalaryCalculationEngine::resolvePieceWorkAmount)
            } else {
                val priorCal = Calendar.getInstance().apply {
                    timeInMillis = baseMs
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                while (priorCal.timeInMillis < startCal.timeInMillis) {
                    val dayMs = priorCal.timeInMillis
                    if (!LeaveUtils.isDayInLeave(dayMs, activeLeaves)) {
                        val dayDailyWage = SalaryCalculationEngine.resolveDailyRateForDay(dayMs, settings, activeHistories)
                        priorEarnedSalary += dayDailyWage

                        val dayAbsTxs = priorAbsenceTx.filter { tx ->
                            SalaryCalculationEngine.startOfDayMs(tx.timestamp) == dayMs
                        }
                        for (tx in dayAbsTxs) {
                            val absHours = AbsenceHours.normalize(tx.amount)
                            priorAbsenceDeduction += absHours * (dayDailyWage / 12.0)
                        }
                    }
                    priorCal.add(Calendar.DAY_OF_YEAR, 1)
                }

                if (priorSettlement == null && settings.priorAbsenceCount > 0) {
                    val baseDailyWage = SalaryCalculationEngine.resolveDailyRateForDay(startCal.timeInMillis, settings, activeHistories)
                    priorAbsenceDeduction += settings.priorAbsenceCount * 12.0 * (baseDailyWage / 12.0)
                }
            }

            val cappedPriorAbsence = if (isPieceMode) 0.0 else minOf(MoneyUtils.roundMoney2(priorAbsenceDeduction), MoneyUtils.roundMoney2(priorEarnedSalary))
            val computedOpening = MoneyUtils.roundMoney2(
                if (settings.isSpendingDeductedFromSalary) {
                    baseOpening + priorEarnedSalary + priorDeposits + priorBonuses - priorSpendings - priorDraws - priorOtherDeductions - cappedPriorAbsence
                } else {
                    baseOpening + priorEarnedSalary + priorDeposits + priorBonuses - priorDraws - priorOtherDeductions - cappedPriorAbsence
                }
            )
            Pair(computedOpening, startSdf.format(Date(startCal.timeInMillis)))
        }

        // Determine effective work period bounds
        val effectiveWorkStart = SalaryCalculationEngine.startOfDayMs(settings.startWorkDate)
        val todayMidnight = SalaryCalculationEngine.startOfDayMs(nowMs)

        val effectiveWorkStop = settings.stopWorkDate?.let { stopMs ->
            Calendar.getInstance().apply {
                timeInMillis = stopMs
                set(Calendar.HOUR_OF_DAY, 23)
                set(Calendar.MINUTE, 59)
                set(Calendar.SECOND, 59)
                set(Calendar.MILLISECOND, 999)
            }.timeInMillis
        }

        // Accurately calculate day-by-day metrics across the report period using salaryHistories
        // Option A strict day-rollover separation:
        //   - Days strictly before today (< todayMidnight) are accumulated and included in finalNetBalance.
        //   - Today (== todayMidnight) is shown separately as pending and excluded from accumulated/finalNetBalance.
        var workedDaysInPeriod = 0
        var totalEarnedSalaryInPeriod = 0.0
        var todayPendingEarnedInPeriod = 0.0
        var totalPiecesInPeriod = 0.0
        val pieceWorkDaysSet = mutableSetOf<Long>()
        var periodSpendings = 0.0
        var periodDraws = 0.0
        var periodDeposits = 0.0
        var periodBonuses = 0.0
        var periodOtherDeductions = 0.0
        var absenceHoursTotal = 0.0
        var absenceDeduction = 0.0
        var todayAbsenceDeduction = 0.0
        val reportIncludesToday = lastDayMidnightMs >= todayMidnight

        val preCalcCal = Calendar.getInstance().apply {
            timeInMillis = startCal.timeInMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val preCalcEndMs = lastDayMidnightMs

        while (preCalcCal.timeInMillis <= preCalcEndMs) {
            val dayMidnight = preCalcCal.timeInMillis
            val isTodayDay = dayMidnight == todayMidnight

            val dayDailyWage = SalaryCalculationEngine.resolveDailyRateForDay(dayMidnight, settings, activeHistories)

            val inLeave = LeaveUtils.isDayInLeave(dayMidnight, activeLeaves)
            val isWorkDay = !isPieceMode && !inLeave && dayMidnight >= effectiveWorkStart &&
                    dayMidnight <= todayMidnight &&
                    (effectiveWorkStop == null || dayMidnight <= effectiveWorkStop)
            if (isWorkDay) {
                workedDaysInPeriod++
                if (isTodayDay) {
                    todayPendingEarnedInPeriod += dayDailyWage
                } else {
                    totalEarnedSalaryInPeriod += dayDailyWage
                }
            }

            val dayTxs = periodTransactions.filter { tx ->
                SalaryCalculationEngine.startOfDayMs(tx.timestamp) == dayMidnight
            }

            for (tx in dayTxs) {
                when (tx.type) {
                    "SPENDING" -> periodSpendings += tx.amount
                    "DRAW" -> periodDraws += tx.amount
                    "DEPOSIT" -> periodDeposits += tx.amount
                    "BONUS" -> periodBonuses += tx.amount
                    "DEDUCTION" -> periodOtherDeductions += tx.amount
                    "PIECE_WORK" -> {
                        if (isTodayDay) {
                            todayPendingEarnedInPeriod += SalaryCalculationEngine.resolvePieceWorkAmount(tx)
                        } else {
                            totalEarnedSalaryInPeriod += SalaryCalculationEngine.resolvePieceWorkAmount(tx)
                        }
                        totalPiecesInPeriod += tx.pieceQuantity
                        pieceWorkDaysSet.add(dayMidnight)
                    }
                    "ABSENCE" -> if (!isPieceMode && !inLeave) {
                        val absHours = AbsenceHours.normalize(tx.amount)
                        absenceHoursTotal += absHours
                        val absDed = absHours * (dayDailyWage / 12.0)
                        if (isTodayDay) {
                            todayAbsenceDeduction += absDed
                        } else {
                            absenceDeduction += absDed
                        }
                    }
                }
            }

            preCalcCal.add(Calendar.DAY_OF_YEAR, 1)
        }

        if (isPieceMode) {
            workedDaysInPeriod = pieceWorkDaysSet.size
        }
        totalEarnedSalaryInPeriod = MoneyUtils.roundMoney2(totalEarnedSalaryInPeriod)
        val netTodayPendingInPeriod = if (isPieceMode) {
            MoneyUtils.roundMoney2(todayPendingEarnedInPeriod)
        } else {
            maxOf(0.0, MoneyUtils.roundMoney2(todayPendingEarnedInPeriod - todayAbsenceDeduction))
        }
        periodSpendings = MoneyUtils.roundMoney2(periodSpendings)
        periodDraws = MoneyUtils.roundMoney2(periodDraws)
        periodDeposits = MoneyUtils.roundMoney2(periodDeposits)
        periodBonuses = MoneyUtils.roundMoney2(periodBonuses)
        periodOtherDeductions = MoneyUtils.roundMoney2(periodOtherDeductions)
        absenceDeduction = if (isPieceMode) 0.0 else minOf(MoneyUtils.roundMoney2(absenceDeduction), totalEarnedSalaryInPeriod)

        val totalPiecesDisplay = fmtQty(totalPiecesInPeriod)

        val absenceDaysCount = absenceHoursTotal / 12.0
        val hasOpeningOrSettlementTxPeriod = periodTransactions.any { it.type == "OPENING_BALANCE" || it.type == "SETTLEMENT" }
        val openingCreditToAdd = if (reportOpeningBalance > 0.0 && !hasOpeningOrSettlementTxPeriod) reportOpeningBalance else 0.0
        val openingDebtToAdd = if (reportOpeningBalance < -0.001 && !hasOpeningOrSettlementTxPeriod) kotlin.math.abs(reportOpeningBalance) else 0.0
        val totalPeriodEntitlements = MoneyUtils.roundMoney2(totalEarnedSalaryInPeriod + periodDeposits + periodBonuses + openingCreditToAdd)
        val totalPeriodDrawsWithOpening = MoneyUtils.roundMoney2(periodDraws + periodOtherDeductions + openingDebtToAdd)
        val finalNetBalance = MoneyUtils.roundMoney2(
            if (settings.isSpendingDeductedFromSalary) {
                reportOpeningBalance + totalEarnedSalaryInPeriod + periodDeposits + periodBonuses - periodSpendings - periodDraws - periodOtherDeductions - absenceDeduction
            } else {
                reportOpeningBalance + totalEarnedSalaryInPeriod + periodDeposits + periodBonuses - periodDraws - periodOtherDeductions - absenceDeduction
            }
        )
        val isSummaryOnly = balanceDisplayMode == "SUMMARY_ONLY"

        val empName = if (settings.employeeName.isBlank()) "العامل" else settings.employeeName.trim()
        val empNameHtml = escapeHtml(empName)

        // Build Paper-Optimized HTML Content
        val htmlContent = buildString {
            append("""
                <!DOCTYPE html>
                <html dir="rtl" lang="ar">
                <head>
                    <meta charset="UTF-8">
                    <title>$typeFilterTitle - $empNameHtml</title>
                    <style>
                        @page {
                            size: A4;
                            margin: 6mm;
                        }
                        body {
                            font-family: 'Segoe UI', Tahoma, Arial, sans-serif;
                            color: #0f172a;
                            background-color: #ffffff;
                            margin: 0;
                            padding: 4px;
                            direction: rtl;
                            font-size: 10px;
                            line-height: 1.25;
                        }
                        .header-container {
                            border-bottom: 2px solid #059669;
                            padding-bottom: 4px;
                            margin-bottom: 8px;
                            display: flex;
                            justify-content: space-between;
                            align-items: center;
                        }
                        .app-title {
                            font-size: 16px;
                            font-weight: bold;
                            color: #059669;
                            margin: 0;
                        }
                        .report-subtitle {
                            font-size: 10px;
                            color: #475569;
                            margin: 2px 0 0 0;
                        }
                        .employee-card {
                            background-color: #f8fafc;
                            border: 1px solid #cbd5e1;
                            border-radius: 6px;
                            padding: 6px 10px;
                            margin-bottom: 8px;
                        }
                        .employee-name {
                            font-size: 14px;
                            font-weight: bold;
                            color: #0f172a;
                            margin: 0 0 4px 0;
                        }
                        .meta-grid {
                            display: grid;
                            grid-template-columns: repeat(4, 1fr);
                            gap: 6px;
                            font-size: 10px;
                        }
                        .meta-item {
                            background-color: #ffffff;
                            padding: 3px 6px;
                            border-radius: 4px;
                            border: 1px solid #e2e8f0;
                            text-align: center;
                        }
                        .meta-label {
                            color: #64748b;
                            display: block;
                            font-size: 8.5px;
                            margin-bottom: 1px;
                        }
                        .meta-value {
                            color: #0f172a;
                            font-weight: bold;
                        }

                        /* Accounting Calculation Summary Box */
                        .summary-box {
                            background-color: #ecfdf5;
                            border: 1.5px solid #059669;
                            border-radius: 6px;
                            padding: 6px 10px;
                            margin-bottom: 10px;
                            font-size: 10px;
                        }
                        .summary-title {
                            font-size: 11px;
                            font-weight: bold;
                            color: #047857;
                            margin-bottom: 4px;
                            border-bottom: 1px solid #a7f3d0;
                            padding-bottom: 3px;
                        }
                        .summary-grid {
                            display: grid;
                            grid-template-columns: repeat(4, 1fr);
                            gap: 6px;
                            margin-bottom: 4px;
                        }
                        .step-item {
                            background-color: #ffffff;
                            padding: 4px 6px;
                            border-radius: 4px;
                            border: 1px solid #d1fae5;
                            text-align: center;
                        }
                        .step-final-row {
                            background-color: #059669;
                            color: #ffffff;
                            padding: 5px 8px;
                            border-radius: 5px;
                            font-weight: bold;
                            font-size: 11px;
                            display: flex;
                            justify-content: space-between;
                            margin-top: 3px;
                        }

                        /* Compact Accounting Table */
                        table {
                            width: 100%;
                            border-collapse: collapse;
                            margin-bottom: 10px;
                            font-size: 9.5px;
                            page-break-inside: auto;
                        }
                        tr {
                            page-break-inside: avoid;
                            page-break-after: auto;
                        }
                        th {
                            padding: 5px 3px;
                            font-size: 9.5px;
                            font-weight: bold;
                            text-align: center;
                            border: 1px solid #475569;
                            background-color: #0f172a;
                            color: #ffffff;
                        }
                        td {
                            padding: 4px 3px;
                            border: 1px solid #cbd5e1;
                            font-size: 9.5px;
                            text-align: center;
                            vertical-align: middle;
                        }
                        tr:nth-child(even) {
                            background-color: #f8fafc;
                        }
                        
                        /* Footer signature */
                        .footer-container {
                            margin-top: 15px;
                            display: flex;
                            justify-content: space-between;
                            align-items: center;
                            font-size: 9.5px;
                            color: #64748b;
                            border-top: 1px solid #cbd5e1;
                            padding-top: 6px;
                            page-break-inside: avoid;
                        }

                        @media print {
                            body {
                                margin: 0;
                                -webkit-print-color-adjust: exact;
                            }
                        }
                    </style>
                </head>
                <body>
                    <div class="header-container">
                        <div>
                            ${if (companyName.isNotBlank()) """<div style="font-size: 11px; font-weight: bold; color: #059669; margin-bottom: 2px;">${escapeHtml(companyName.trim())}${if (companyContact.isNotBlank()) " — ${escapeHtml(companyContact.trim())}" else ""}</div>""" else ""}
                            <h1 class="app-title">$typeFilterTitle 📋</h1>
                            <p class="report-subtitle">مستند مالي محدد للفترة: ($periodLabel)</p>
                        </div>
                        <div style="text-align: left; font-size: 9.5px; color: #64748b;">
                            تاريخ إعداد الكشف: $dateString
                        </div>
                    </div>

                    <div class="employee-card">
                        <div class="employee-name">الموظف / العامل: $empNameHtml${if (settings.employeeNumber >= EmployeeRegistryManager.FIRST_EMPLOYEE_NUMBER) """ <span style="font-size: 11px; color: #059669; font-weight: bold;">(رقم الموظف: ${settings.employeeNumber})</span>""" else ""}</div>
                        <div class="meta-grid">
                            ${if (settings.employeeNumber >= EmployeeRegistryManager.FIRST_EMPLOYEE_NUMBER) """
                            <div class="meta-item">
                                <span class="meta-label">الرقم الوظيفي</span>
                                <span class="meta-value" style="color: #059669;">#${settings.employeeNumber}</span>
                            </div>
                            """ else ""}
                            <div class="meta-item">
                                <span class="meta-label">تاريخ أول يوم عمل</span>
                                <span class="meta-value">$startWorkDateStr</span>
                            </div>
                            ${if (isPieceMode) """
                            <div class="meta-item">
                                <span class="meta-label">نظام الحساب</span>
                                <span class="meta-value" style="color: #059669;">بالقطعة (حسب الإنتاج) ✂️</span>
                            </div>
                            <div class="meta-item">
                                <span class="meta-label">إجمالي القطع المنتجة</span>
                                <span class="meta-value">${fmtQty(totalPiecesInPeriod)} قطعة ($workedDaysInPeriod يوم)</span>
                            </div>
                            """ else """
                            <div class="meta-item">
                                <span class="meta-label">الراتب الشهري المحدد</span>
                                <span class="meta-value" style="color: #059669;">${fmtInt(settings.monthlySalary)} $currencyHtml</span>
                            </div>
                            <div class="meta-item">
                                <span class="meta-label">الأجر اليومي المستحق</span>
                                <span class="meta-value">${fmtInt(dailyWage)} $currencyHtml / يوم</span>
                            </div>
                            """}
                            <div class="meta-item">
                                <span class="meta-label">الرصيد الافتتاحي</span>
                                <span class="meta-value">${formatBalanceHtml(reportOpeningBalance, currency, "AFTER_EACH_TX")}</span>
                            </div>
                        </div>
                    </div>
            """.trimIndent())

            val pieceTxsForSummary = periodTransactions.filter { it.type == "PIECE_WORK" }

            // Header Accounting Calculation Summary Box
            if (showTotalSummary || isSummaryOnly) {
                val hasPriorBalance = Math.abs(reportOpeningBalance) > 0.001
                val priorBalanceGridItem = if (hasPriorBalance) {
                    if (reportOpeningBalance > 0) {
                        """
                        <div class="step-item" style="border-color: #a7f3d0; background-color: #f0fdf4; flex: 1; min-width: 75px;">
                            <span style="color: #047857; display: block; font-size: 8.5px; font-weight: bold;">رصيد سابق له (+)</span>
                            <span style="font-weight: bold; color: #047857;">+${fmtInt(reportOpeningBalance)} $currencyHtml</span>
                        </div>
                        """.trimIndent()
                    } else {
                        """
                        <div class="step-item" style="border-color: #fecaca; background-color: #fef2f2; flex: 1; min-width: 75px;">
                            <span style="color: #b91c1c; display: block; font-size: 8.5px; font-weight: bold;">سلف وسحب سابق عليه (-)</span>
                            <span style="font-weight: bold; color: #b91c1c;">-${fmtAbsInt(reportOpeningBalance)} $currencyHtml</span>
                        </div>
                        """.trimIndent()
                    }
                } else ""

                val finalRowBg = when {
                    finalNetBalance > 0.001 -> "#059669"
                    finalNetBalance < -0.001 -> "#dc2626"
                    else -> "#475569"
                }
                val finalRowTitle = when {
                    finalNetBalance > 0.001 -> "💰 الإجمالي لكم"
                    finalNetBalance < -0.001 -> "⚠️ الإجمالي عليكم"
                    else -> "⚖️ الإجمالي (الحساب متطابق)"
                }
                val finalRowAmount = when {
                    finalNetBalance > 0.001 -> "له: ${fmtInt(finalNetBalance)} $currencyHtml"
                    finalNetBalance < -0.001 -> "عليه: ${fmtAbsInt(finalNetBalance)} $currencyHtml"
                    else -> "0 $currencyHtml"
                }

                val summaryTitleStr = if (isPieceMode) {
                    "📊 الخلاصة الإجمالية لإنتاج القطع ($workedDaysInPeriod يوم إنتاج / $totalPiecesDisplay قطعة):"
                } else {
                    "📊 الخلاصة الإجمالية والتصفية للفترة الحالية ($workedDaysInPeriod يوم عمل):"
                }

                val absDaysStr = fmtQty(absenceDaysCount)
                val absenceSummaryBlock = if (!isPieceMode) """
                            <div class="step-item" style="flex: 1; min-width: 75px;">
                                <span style="color: #64748b; display: block; font-size: 8.5px;">خصم الغياب ($absDaysStr يوم) (-)</span>
                                <span style="font-weight: bold; color: #b91c1c;">-${fmtInt(absenceDeduction)} $currencyHtml</span>
                            </div>
                """ else ""

                val bonusSummaryBlock = if (periodBonuses > 0.001) """
                            <div class="step-item" style="flex: 1; min-width: 75px;">
                                <span style="color: #64748b; display: block; font-size: 8.5px;">إجمالي المكافآت (+)</span>
                                <span style="font-weight: bold; color: #047857;">+${fmtInt(periodBonuses)} $currencyHtml</span>
                            </div>
                """ else ""

                val deductionSummaryBlock = if (periodOtherDeductions > 0.001) """
                            <div class="step-item" style="flex: 1; min-width: 75px;">
                                <span style="color: #64748b; display: block; font-size: 8.5px;">إجمالي الخصومات (-)</span>
                                <span style="font-weight: bold; color: #b91c1c;">-${fmtInt(periodOtherDeductions)} $currencyHtml</span>
                            </div>
                """ else ""

                val depositSummaryBlock = if (periodDeposits > 0.001) """
                            <div class="step-item" style="flex: 1; min-width: 75px;">
                                <span style="color: #64748b; display: block; font-size: 8.5px;">إجمالي الإيداعات (+)</span>
                                <span style="font-weight: bold; color: #0284c7;">+${fmtInt(periodDeposits)} $currencyHtml</span>
                            </div>
                """ else ""

                val earnedSummaryLabel = if (isPieceMode) {
                    "المستحقات المتراكمة (أيام سابقة) (+)"
                } else {
                    "المستحقات المتراكمة (أيام سابقة) (+)"
                }
                val todayPendingSummaryBlock = if (reportIncludesToday) """
                            <div class="step-item" style="border-color: #fbbf24; background-color: #fffbeb; flex: 1; min-width: 90px;">
                                <span style="color: #92400e; display: block; font-size: 8.5px; font-weight: bold;">مستحقات اليوم المعلّقة (غير مرحّلة)</span>
                                <span style="font-weight: bold; color: #b45309;">${fmtInt(netTodayPendingInPeriod)} $currencyHtml</span>
                            </div>
                """.trimIndent() else ""

                // Top Piece-Type Breakdown inside Summary Box for Piece-Rate Workers
                val topPieceBreakdownHtml = if (isPieceMode && pieceTxsForSummary.isNotEmpty()) {
                    val groupedByPiece = pieceTxsForSummary.groupBy { it.pieceName?.takeIf { n -> n.isNotBlank() } ?: "بالقطعة" }
                    val rowsHtml = buildString {
                        groupedByPiece.forEach { (pName, items) ->
                            val sumQty = items.sumOf { it.pieceQuantity }
                            val sumAmt = items.sumOf(SalaryCalculationEngine::resolvePieceWorkAmount)
                            val unitPriceVal = items.lastOrNull()?.pieceUnitPrice ?: 0.0
                            val qtyDisp = fmtQty(sumQty)
                            val unitDisp = if (unitPriceVal > 0.0) "${fmtInt(unitPriceVal)} $currencyHtml" else "-"
                            append("""
                                <tr>
                                    <td style="text-align: right; padding: 3px 6px; font-weight: bold; color: #0f172a;">${escapeHtml(pName)}</td>
                                    <td style="font-weight: bold; color: #059669; padding: 3px;">$qtyDisp قطعة</td>
                                    <td style="padding: 3px;">$unitDisp</td>
                                    <td style="font-weight: bold; color: #047857; padding: 3px;">+${fmtInt(sumAmt)} $currencyHtml</td>
                                </tr>
                            """.trimIndent())
                        }
                    }
                    val totalPieceEarnedSum = pieceTxsForSummary.sumOf(SalaryCalculationEngine::resolvePieceWorkAmount)
                    """
                        <div style="margin-top: 6px; background: #ffffff; border: 1px solid #a7f3d0; border-radius: 5px; padding: 5px 8px;">
                            <div style="font-weight: bold; font-size: 9.5px; color: #065f46; margin-bottom: 4px;">
                                🧵 تفاصيل الإنتاج حسب نوع القطعة (${groupedByPiece.size} أصناف):
                            </div>
                            <table style="width: 100%; margin-bottom: 2px; font-size: 9px;">
                                <thead>
                                    <tr>
                                        <th style="width: 36%; background-color: #065f46; color: #ffffff; padding: 3px;">اسم / نوع القطعة</th>
                                        <th style="width: 22%; background-color: #047857; color: #ffffff; padding: 3px;">عدد القطع المنتجة</th>
                                        <th style="width: 18%; background-color: #0f766e; color: #ffffff; padding: 3px;">سعر القطعة</th>
                                        <th style="width: 24%; background-color: #059669; color: #ffffff; padding: 3px;">إجمالي المستحق (+)</th>
                                    </tr>
                                </thead>
                                <tbody>
                                    $rowsHtml
                                    <tr style="background-color: #ecfdf5; border-top: 1.5px solid #059669; font-weight: bold;">
                                        <td style="text-align: right; padding: 3px 6px; color: #065f46;">📌 الإجمالي الكلي للقطع:</td>
                                        <td style="color: #059669; padding: 3px;">$totalPiecesDisplay قطعة</td>
                                        <td style="padding: 3px;">-</td>
                                        <td style="color: #047857; padding: 3px;">+${fmtInt(totalPieceEarnedSum)} $currencyHtml</td>
                                    </tr>
                                </tbody>
                            </table>
                        </div>
                    """.trimIndent()
                } else ""

                val spendingLabel = if (settings.isSpendingDeductedFromSalary) {
                    "إجمالي الصرفيات (-)"
                } else {
                    "إجمالي الصرفيات (غير مخصومة)"
                }
                val spendingDisplayPrefix = if (settings.isSpendingDeductedFromSalary) "-" else ""

                // Notice: Earnings & Prior Credit FIRST (on the RIGHT in RTL), then Deductions;
                // Net Balance badge FIRST (on the RIGHT in RTL) inside .step-final-row!
                append("""
                    <div class="summary-box" style="border-color: ${if (finalNetBalance >= 0) "#059669" else "#dc2626"}; background-color: ${if (finalNetBalance >= 0) "#ecfdf5" else "#fef2f2"};">
                        <div class="summary-title" style="color: ${if (finalNetBalance >= 0) "#047857" else "#b91c1c"}; border-bottom-color: ${if (finalNetBalance >= 0) "#a7f3d0" else "#fecaca"};">$summaryTitleStr</div>
                        <div class="summary-grid" style="display: flex; flex-wrap: wrap; gap: 6px; margin-bottom: 4px;">
                            <div class="step-item" style="flex: 1; min-width: 75px;">
                                <span style="color: #64748b; display: block; font-size: 8.5px;">$earnedSummaryLabel</span>
                                <span style="font-weight: bold; color: #047857;">+${fmtInt(totalEarnedSalaryInPeriod)} $currencyHtml</span>
                            </div>
                            $todayPendingSummaryBlock
                            $priorBalanceGridItem
                            $depositSummaryBlock
                            $bonusSummaryBlock
                            $deductionSummaryBlock
                            <div class="step-item" style="flex: 1; min-width: 75px;">
                                <span style="color: #64748b; display: block; font-size: 8.5px;">$spendingLabel</span>
                                <span style="font-weight: bold; color: #1d4ed8;">$spendingDisplayPrefix${fmtInt(periodSpendings)} $currencyHtml</span>
                            </div>
                            <div class="step-item" style="flex: 1; min-width: 75px;">
                                <span style="color: #64748b; display: block; font-size: 8.5px;">إجمالي السحبيات (-)</span>
                                <span style="font-weight: bold; color: #b45309;">-${fmtInt(periodDraws)} $currencyHtml</span>
                            </div>
                            $absenceSummaryBlock
                        </div>
                        $topPieceBreakdownHtml
                        <div class="step-final-row" style="background-color: $finalRowBg; color: #ffffff; padding: 6px 10px; border-radius: 5px; font-weight: bold; font-size: 11px; display: flex; justify-content: flex-start; align-items: center; gap: 10px; margin-top: 5px;">
                            <span style="background-color: rgba(255,255,255,0.22); padding: 2px 10px; border-radius: 4px; font-size: 13px; white-space: nowrap;">$finalRowAmount</span>
                            <span>$finalRowTitle</span>
                        </div>
                    </div>
                """.trimIndent())
            }

            if (isSummaryOnly) {
                // Summary-Only Monthly Totals Table (6 cols for Piece mode without Absence, 7 cols for Monthly mode)
                // Reversed RTL order (right-to-left): الرصيد المتبقي -> المستحقات -> [الغيابات] -> السحبيات -> الصرفيات -> البيان -> الشهر/الفترة
                if (isPieceMode) {
                    append("""
                        <table style="width: 100%;">
                            <thead>
                                <tr>
                                    <th style="width: 13%; background-color: #0f172a; color: #ffffff;">الرصيد المتبقي</th>
                                    <th style="width: 13%; background-color: #047857; color: #ffffff;">إجمالي المستحقات (+)</th>
                                    <th style="width: 12%; background-color: #d97706; color: #ffffff;">إجمالي السحبيات (-)</th>
                                    <th style="width: 12%; background-color: #1e40af; color: #ffffff;">إجمالي الصرفيات (-)</th>
                                    <th style="width: 36%;">البيان وتفاصيل الإنتاج</th>
                                    <th style="width: 14%;">الشهر / الفترة</th>
                                </tr>
                            </thead>
                            <tbody>
                    """.trimIndent())
                } else {
                    append("""
                        <table style="width: 100%;">
                            <thead>
                                <tr>
                                    <th style="width: 13%; background-color: #0f172a; color: #ffffff;">الرصيد المتبقي</th>
                                    <th style="width: 12%; background-color: #047857; color: #ffffff;">إجمالي المستحقات (+)</th>
                                    <th style="width: 12%; background-color: #b91c1c; color: #ffffff;">الغيابات (-)</th>
                                    <th style="width: 12%; background-color: #d97706; color: #ffffff;">إجمالي السحبيات (-)</th>
                                    <th style="width: 12%; background-color: #1e40af; color: #ffffff;">إجمالي الصرفيات (-)</th>
                                    <th style="width: 24%;">البيان / أيام العمل</th>
                                    <th style="width: 15%;">الشهر / الفترة</th>
                                </tr>
                            </thead>
                            <tbody>
                    """.trimIndent())
                }
            } else {
                // Detailed Table Header (6 cols for Piece mode without Absence, 7 cols for Monthly mode)
                // Reversed RTL order (right-to-left): الرصيد المتبقي -> المستحقات -> [الغيابات] -> السحبيات -> الصرفيات -> البيان -> التاريخ
                if (isPieceMode) {
                    append("""
                        <table style="width: 100%;">
                            <thead>
                                <tr>
                                    <th style="width: 14%; background-color: #0f172a; color: #ffffff;">الرصيد المتبقي</th>
                                    <th style="width: 14%; background-color: #047857; color: #ffffff;">المستحقات (+)</th>
                                    <th style="width: 12%; background-color: #d97706; color: #ffffff;">السحبيات (-)</th>
                                    <th style="width: 12%; background-color: #1e40af; color: #ffffff;">الصرفيات (-)</th>
                                    <th style="width: 36%;">البيان وتفاصيل الإنتاج</th>
                                    <th style="width: 12%;">التاريخ</th>
                                </tr>
                            </thead>
                            <tbody>
                    """.trimIndent())
                } else {
                    append("""
                        <table style="width: 100%;">
                            <thead>
                                <tr>
                                    <th style="width: 13%; background-color: #0f172a; color: #ffffff;">الرصيد المتبقي</th>
                                    <th style="width: 12%; background-color: #047857; color: #ffffff;">المستحقات (+)</th>
                                    <th style="width: 12%; background-color: #b91c1c; color: #ffffff;">الغيابات (-)</th>
                                    <th style="width: 12%; background-color: #d97706; color: #ffffff;">السحبيات (-)</th>
                                    <th style="width: 12%; background-color: #1e40af; color: #ffffff;">الصرفيات (-)</th>
                                    <th style="width: 27%;">البيان / الملاحظة</th>
                                    <th style="width: 12%;">التاريخ</th>
                                </tr>
                            </thead>
                            <tbody>
                    """.trimIndent())
                }
            }

            var runningBalance = reportOpeningBalance

            val hasOpeningOrSettlementTx = filteredTransactions.any { it.type == "OPENING_BALANCE" || it.type == "SETTLEMENT" }

            // Opening Balance Header Row
            if (reportOpeningBalance != 0.0 && !hasOpeningOrSettlementTx) {
                val isCredit = reportOpeningBalance > 0
                val note = if (isCredit) "رصيد سابق مترحل دائن (مستحق له)" else "رصيد سابق مترحل مدين (سلف ومسحوبات سابقة عليه)"
                val earnedCell = if (isCredit) "<span style='color: #047857; font-weight: bold;'>+${fmtInt(reportOpeningBalance)} $currencyHtml</span>" else "-"
                val drawCell = if (!isCredit) "<span style='color: #b45309; font-weight: bold;'>${fmtAbsInt(reportOpeningBalance)} $currencyHtml</span>" else "-"
                val absenceOpeningCell = if (!isPieceMode) "<td>-</td>" else ""
                append("""
                    <tr style="background-color: #f1f5f9; font-weight: bold;">
                        <td style="text-align: center;">${formatBalanceHtml(runningBalance, currency, balanceDisplayMode)}</td>
                        <td>$earnedCell</td>
                        $absenceOpeningCell
                        <td>$drawCell</td>
                        <td>-</td>
                        <td style="text-align: right; padding-right: 6px;">$note</td>
                        <td>$reportStartDateStr</td>
                    </tr>
                """.trimIndent())
            }

            val itemSdf = SimpleDateFormat("yyyy/MM/dd", Locale.US)
            val monthKeySdf = SimpleDateFormat("yyyy/MM", Locale.US)

            if (isSummaryOnly) {
                val sumLoopStartMs = startCal.timeInMillis
                val sumLoopCal = Calendar.getInstance().apply {
                    timeInMillis = sumLoopStartMs
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }

                var sMonthKey = ""
                var sMonthWorkDays = 0
                var sMonthSpendings = 0.0
                var sMonthDraws = 0.0
                var sMonthAbsences = 0.0
                var sMonthEarned = 0.0
                var sMonthPieces = 0.0
                val sMonthPieceDays = mutableSetOf<Long>()
                val sMonthPieceByType = linkedMapOf<String, Double>()

                fun emitSummaryMonthRow() {
                    if (sMonthKey.isNotBlank() && (sMonthWorkDays > 0 || sMonthSpendings > 0 || sMonthDraws > 0 || sMonthAbsences > 0 || sMonthEarned > 0 || sMonthPieces > 0)) {
                        val effectiveDays = if (isPieceMode) sMonthPieceDays.size else sMonthWorkDays
                        val absSummaryCell = if (!isPieceMode) {
                            """<td style="color: #b91c1c;">-${fmtInt(sMonthAbsences)} $currencyHtml</td>"""
                        } else ""
                        val noteDesc = if (isPieceMode) {
                            val pDisp = fmtQty(sMonthPieces)
                            val typeDetails = if (sMonthPieceByType.isNotEmpty()) {
                                val joined = sMonthPieceByType.entries.joinToString(" • ") { (name, q) -> "${escapeHtml(name)}: ${fmtQty(q)} قطعة" }
                                """<div style="font-size: 8.5px; color: #047857; font-weight: normal; margin-top: 2px;">الأصناف: $joined</div>"""
                            } else ""
                            """<div>🧵 إنتاج شهر $sMonthKey ($effectiveDays يوم • إجمالي $pDisp قطعة)</div>$typeDetails"""
                        } else {
                            "إجمالي عمل شهر $sMonthKey ($effectiveDays يوم)"
                        }
                        append("""
                            <tr>
                                <td style="text-align: center;">${formatBalanceHtml(runningBalance, currency, "AFTER_EACH_TX")}</td>
                                <td style="color: #047857; font-weight: bold;">+${fmtInt(sMonthEarned)} $currencyHtml</td>
                                $absSummaryCell
                                <td style="color: #b45309;">-${fmtInt(sMonthDraws)} $currencyHtml</td>
                                <td style="color: #1d4ed8;">-${fmtInt(sMonthSpendings)} $currencyHtml</td>
                                <td style="text-align: right; padding-right: 6px; font-weight: bold;">$noteDesc</td>
                                <td style="font-weight: bold;">$sMonthKey</td>
                            </tr>
                        """.trimIndent())
                    }
                }

                while (sumLoopCal.timeInMillis <= lastDayMidnightMs) {
                    val dayMidnight = sumLoopCal.timeInMillis
                    val mKey = monthKeySdf.format(Date(dayMidnight))
                    if (mKey != sMonthKey) {
                        emitSummaryMonthRow()
                        sMonthKey = mKey
                        sMonthWorkDays = 0
                        sMonthSpendings = 0.0
                        sMonthDraws = 0.0
                        sMonthAbsences = 0.0
                        sMonthEarned = 0.0
                        sMonthPieces = 0.0
                        sMonthPieceDays.clear()
                        sMonthPieceByType.clear()
                    }

                    val dayDailyWage = SalaryCalculationEngine.resolveDailyRateForDay(dayMidnight, settings, activeHistories)
                    val isTodaySumRow = dayMidnight == todayMidnight

                    val inLeave = LeaveUtils.isDayInLeave(dayMidnight, activeLeaves)
                    val isWorkDay = !isPieceMode && !inLeave && dayMidnight >= effectiveWorkStart &&
                            dayMidnight <= todayMidnight &&
                            (effectiveWorkStop == null || dayMidnight <= effectiveWorkStop)
                    if (isWorkDay && !isTodaySumRow) {
                        if (transactionTypeFilter == "ALL") {
                            sMonthWorkDays++
                            sMonthEarned += dayDailyWage
                        }
                        runningBalance += dayDailyWage
                    }

                    val dayPeriodTxs = periodTransactions.filter { tx ->
                        SalaryCalculationEngine.startOfDayMs(tx.timestamp) == dayMidnight
                    }
                    for (tx in dayPeriodTxs) {
                        val matchesFilter = transactionTypeFilter == "ALL" || when (transactionTypeFilter) {
                            "SPENDING" -> tx.type == "SPENDING"
                            "DRAW" -> tx.type == "DRAW"
                            "BONUS" -> tx.type == "BONUS"
                            "DEDUCTION" -> tx.type == "DEDUCTION"
                            "ABSENCE" -> tx.type == "ABSENCE"
                            "DEPOSIT" -> tx.type == "DEPOSIT"
                            "PIECE_WORK" -> tx.type == "PIECE_WORK"
                            "SETTLEMENT" -> tx.type == "OPENING_BALANCE" || tx.type == "SETTLEMENT"
                            else -> true
                        }
                        when (tx.type) {
                            "SPENDING" -> {
                                if (matchesFilter) sMonthSpendings += tx.amount
                                if (settings.isSpendingDeductedFromSalary) runningBalance -= tx.amount
                            }
                            "DRAW" -> {
                                if (matchesFilter) sMonthDraws += tx.amount
                                runningBalance -= tx.amount
                            }
                            "DEPOSIT" -> {
                                if (matchesFilter) sMonthEarned += tx.amount
                                runningBalance += tx.amount
                            }
                            "BONUS" -> {
                                if (matchesFilter) sMonthEarned += tx.amount
                                runningBalance += tx.amount
                            }
                            "DEDUCTION" -> {
                                if (matchesFilter) sMonthSpendings += tx.amount
                                runningBalance -= tx.amount
                            }
                            "ABSENCE" -> if (!isPieceMode && !inLeave) {
                                val absHours = AbsenceHours.normalize(tx.amount)
                                val absDed = absHours * (dayDailyWage / 12.0)
                                if (matchesFilter && !isTodaySumRow) sMonthAbsences += absDed
                                if (!isTodaySumRow) runningBalance -= absDed
                            }
                            "PIECE_WORK" -> {
                                if (matchesFilter) {
                                    if (!isTodaySumRow) sMonthEarned += SalaryCalculationEngine.resolvePieceWorkAmount(tx)
                                    sMonthPieces += tx.pieceQuantity
                                    val pNameKey = tx.pieceName?.takeIf { it.isNotBlank() } ?: "بالقطعة"
                                    sMonthPieceByType[pNameKey] = (sMonthPieceByType[pNameKey] ?: 0.0) + tx.pieceQuantity
                                    sMonthPieceDays.add(dayMidnight)
                                }
                                if (!isTodaySumRow) runningBalance += SalaryCalculationEngine.resolvePieceWorkAmount(tx)
                            }
                            "OPENING_BALANCE", "SETTLEMENT" -> {
                                runningBalance = tx.amount
                            }
                        }
                    }

                    sumLoopCal.add(Calendar.DAY_OF_YEAR, 1)
                }
                emitSummaryMonthRow()
            } else if (transactionTypeFilter == "ALL") {
                // Detailed daily breakdown starting from startCal so pre-settlement transactions are NEVER hidden
                // (daily wage accrual remains gated by isWorkDay >= effectiveWorkStart to avoid double-counting)
                val effectiveStartMsForLoop = startCal.timeInMillis

                val currLoopCal = Calendar.getInstance().apply {
                    timeInMillis = effectiveStartMsForLoop
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                val endLoopMs = lastDayMidnightMs

                var currentMonthKey = ""
                var monthSpendings = 0.0
                var monthDraws = 0.0
                var monthAbsences = 0.0
                var monthEarned = 0.0
                var monthPieces = 0.0
                val monthPieceByType = linkedMapOf<String, Double>()

                val processedLeaveIds = mutableSetOf<Int>()

                while (currLoopCal.timeInMillis <= endLoopMs) {
                    val dayMidnight = currLoopCal.timeInMillis
                    val formattedDate = itemSdf.format(Date(dayMidnight))
                    val mKey = monthKeySdf.format(Date(dayMidnight))

                    // Check if current day is in a leave period
                    val currentLeave = LeaveUtils.findLeaveForDay(dayMidnight, activeLeaves)
                    val inLeave = currentLeave != null

                    // If entering a new leave period, handle consolidated banner or start banner
                    if (currentLeave != null && !processedLeaveIds.contains(currentLeave.id)) {
                        processedLeaveIds.add(currentLeave.id)

                        val lStartMs = SalaryCalculationEngine.startOfDayMs(currentLeave.startDate)
                        val lEndMs = currentLeave.endDate?.let { SalaryCalculationEngine.endOfDayMs(it) } ?: effectiveEndMs

                        val effectiveLeaveStartInReport = maxOf(startCal.timeInMillis, lStartMs)
                        val effectiveLeaveEndInReport = minOf(effectiveEndMs, lEndMs)

                        val leaveTxs = filteredTransactions.filter { tx ->
                            tx.timestamp in effectiveLeaveStartInReport..effectiveLeaveEndInReport
                        }

                        if (leaveTxs.isEmpty()) {
                            // Case 1: Leave with NO transactions -> Single consolidated ribbon row
                            val lStartStr = LeaveUtils.formatLeaveDate(currentLeave.startDate)
                            val lEndStr = if (currentLeave.endDate != null) LeaveUtils.formatLeaveDate(currentLeave.endDate) else "مستمرة حتى الآن"
                            val daysCount = LeaveUtils.calculateLeaveDays(currentLeave)
                            val reasonText = if (currentLeave.reason.isNotBlank()) "(${escapeHtml(currentLeave.reason)})" else ""
                            val leaveNoTxColspan = if (isPieceMode) 4 else 5
                            append("""
                                <tr style="background-color: #f1f5f9; border-top: 1.5px solid #cbd5e1; border-bottom: 1.5px solid #cbd5e1; font-weight: bold;">
                                    <td style="text-align: center;">${formatBalanceHtml(runningBalance, currency, balanceDisplayMode)}</td>
                                    <td colspan="$leaveNoTxColspan" style="text-align: right; padding-right: 8px; color: #475569; font-size: 9.5px;">
                                        🏖️ فترة إجازة رسمية $reasonText ($daysCount يوم) - لا توجد مستحقات يومية أو مسحوبات
                                    </td>
                                    <td style="color: #475569; font-size: 8.5px;">$lStartStr إلى $lEndStr</td>
                                </tr>
                            """.trimIndent())

                            // Fast forward loop to end of this leave
                            currLoopCal.timeInMillis = effectiveLeaveEndInReport
                            currLoopCal.set(Calendar.HOUR_OF_DAY, 0)
                            currLoopCal.set(Calendar.MINUTE, 0)
                            currLoopCal.set(Calendar.SECOND, 0)
                            currLoopCal.set(Calendar.MILLISECOND, 0)
                            currLoopCal.add(Calendar.DAY_OF_YEAR, 1)
                            continue
                        } else {
                            // Case 2: Leave WITH transactions -> Header banner for leave start
                            val lStartStr = LeaveUtils.formatLeaveDate(currentLeave.startDate)
                            val lEndStr = if (currentLeave.endDate != null) LeaveUtils.formatLeaveDate(currentLeave.endDate) else "حتى الآن"
                            val reasonText = if (currentLeave.reason.isNotBlank()) "(${escapeHtml(currentLeave.reason)})" else ""
                            val leaveStartColspan = if (isPieceMode) 5 else 6
                            append("""
                                <tr style="background-color: #f8fafc; border-top: 1.5px dashed #94a3b8; font-weight: bold;">
                                    <td colspan="$leaveStartColspan" style="text-align: right; padding-right: 8px; color: #64748b; font-size: 9.5px;">
                                        🏖️ بداية فترة إجازة $reasonText من $lStartStr إلى $lEndStr [الأجر اليومي والصرفيات التلقائية متوقفة]
                                    </td>
                                    <td style="color: #64748b; font-size: 8.5px;">$lStartStr</td>
                                </tr>
                            """.trimIndent())
                        }
                    }

                    // Determine daily wage rate for this specific day using salary history
                    val activeHist = activeHistories.filter { hist ->
                        SalaryCalculationEngine.startOfDayMs(hist.effectiveStartDate) <= dayMidnight
                    }.maxByOrNull { it.effectiveStartDate }

                    val dayDailyWage = SalaryCalculationEngine.resolveDailyRateForDay(dayMidnight, settings, activeHistories)

                    // Display salary rate change notification row if this day marks a rate effective start
                    if (!isPieceMode && activeHist != null && isSameDay(dayMidnight, activeHist.effectiveStartDate)) {
                        val rateNote = if (activeHist.note.isNotBlank()) " - ${escapeHtml(activeHist.note)}" else ""
                        append("""
                            <tr style="background-color: #f0fdf4; border-top: 2px dashed #16a34a; border-bottom: 2px dashed #16a34a; font-weight: bold;">
                                <td colspan="7" style="text-align: center; color: #15803d; padding: 7px; font-size: 13px;">
                                    📢 تم اعتماد/تحديث الراتب الشهري: ${fmtInt(activeHist.monthlySalary)} $currencyHtml (الأجر اليومي: ${fmtInt(activeHist.dailyRate)} $currencyHtml)$rateNote - ابتداءً من $formattedDate
                                </td>
                            </tr>
                        """.trimIndent())
                    }

                    if (mKey != currentMonthKey) {
                        if (currentMonthKey.isNotBlank() && (monthSpendings > 0 || monthDraws > 0 || monthAbsences > 0 || monthEarned > 0 || monthPieces > 0)) {
                            val monthFifthCell = if (!isPieceMode) {
                                """<td style="color: #b91c1c;">-${fmtInt(monthAbsences)} $currencyHtml</td>"""
                            } else ""
                            val monthTitleHtml = if (isPieceMode) {
                                val mpDisp = fmtQty(monthPieces)
                                val typeDetails = if (monthPieceByType.isNotEmpty()) {
                                    val joined = monthPieceByType.entries.joinToString(" • ") { (name, q) -> "${escapeHtml(name)}: ${fmtQty(q)} قطعة" }
                                    """<div style="font-size: 8.5px; color: #047857; font-weight: normal;">إجمالي $mpDisp قطعة ($joined)</div>"""
                                } else ""
                                """<div>📌 ملخص نهاية شهر ($currentMonthKey):</div>$typeDetails"""
                            } else {
                                "📌 ملخص نهاية شهر ($currentMonthKey):"
                            }
                            // Monthly Subtotal Summary Row
                            append("""
                                <tr style="background-color: #f0fdf4; border-top: 1.5px solid #059669; border-bottom: 1.5px solid #059669; font-weight: bold;">
                                    <td style="text-align: center;">${formatBalanceHtml(runningBalance, currency, "AFTER_EACH_TX")}</td>
                                    <td style="color: #047857;">+${fmtInt(monthEarned)} $currencyHtml</td>
                                    $monthFifthCell
                                    <td style="color: #b45309;">-${fmtInt(monthDraws)} $currencyHtml</td>
                                    <td style="color: #1d4ed8;">-${fmtInt(monthSpendings)} $currencyHtml</td>
                                    <td colspan="2" style="text-align: right; color: #166534; padding: 5px;">$monthTitleHtml</td>
                                </tr>
                            """.trimIndent())
                        }
                        currentMonthKey = mKey
                        monthSpendings = 0.0
                        monthDraws = 0.0
                        monthAbsences = 0.0
                        monthEarned = 0.0
                        monthPieces = 0.0
                        monthPieceByType.clear()
                    }

                    // Find transactions on this exact day
                    val dayTxList = filteredTransactions.filter { tx ->
                        SalaryCalculationEngine.startOfDayMs(tx.timestamp) == dayMidnight
                    }

                    val isTodayPendingDay = dayMidnight == todayMidnight
                    val isWorkDay = !isPieceMode && !inLeave && dayMidnight >= effectiveWorkStart &&
                            dayMidnight <= todayMidnight &&
                            (effectiveWorkStop == null || dayMidnight <= effectiveWorkStop)

                    if (dayTxList.isEmpty()) {
                        if (isWorkDay) {
                            if (isTodayPendingDay) {
                                append("""
                                    <tr style="background-color: #fffbeb;">
                                        <td style="text-align: center;">${formatBalanceHtml(runningBalance, currency, balanceDisplayMode)}</td>
                                        <td><span style="color: #b45309; font-weight: bold;">${fmtInt(dayDailyWage)} $currencyHtml<br/><span style="font-size: 7.5px;">معلّق اليوم</span></span></td>
                                        <td>-</td>
                                        <td>-</td>
                                        <td>-</td>
                                        <td style="text-align: right; padding-right: 6px; color: #92400e;">أجر عمل اليوم (معلّق - يُرحّل تلقائياً غداً) ⏳</td>
                                        <td>$formattedDate</td>
                                    </tr>
                                """.trimIndent())
                            } else {
                                // Work day with no special deductions -> standard daily wage earned
                                runningBalance += dayDailyWage
                                monthEarned += dayDailyWage

                                append("""
                                    <tr>
                                        <td style="text-align: center;">${formatBalanceHtml(runningBalance, currency, balanceDisplayMode)}</td>
                                        <td><span style="color: #047857; font-weight: bold;">+${fmtInt(dayDailyWage)} $currencyHtml</span></td>
                                        <td>-</td>
                                        <td>-</td>
                                        <td>-</td>
                                        <td style="text-align: right; padding-right: 6px; color: #334155;">أجر عمل يومي مستحق 💼</td>
                                        <td>$formattedDate</td>
                                    </tr>
                                """.trimIndent())
                            }
                        }
                    } else {
                        var dailyWageCredited = false
                        for (tx in dayTxList) {
                            val rawNoteText = tx.voiceText?.takeIf { it.isNotBlank() } ?: ""
                            val noteText = escapeHtml(rawNoteText)

                            var spendingCell = "-"
                            var drawCell = "-"
                            var absenceCell = "-"
                            var earnedCell = "-"
                            var noteLabel = ""

                            when (tx.type) {
                                "OPENING_BALANCE" -> {
                                    val isCredit = tx.amount >= 0
                                    noteLabel = if (noteText.isNotBlank()) noteText else if (isCredit) "رصيد افتتاحي سابق دائن (له)" else "رصيد افتتاحي سابق مدين (سلف ومسحوبات عليه)"
                                    if (isCredit) {
                                        earnedCell = "<span style='color: #047857; font-weight: bold;'>+${fmtInt(tx.amount)} $currencyHtml</span>"
                                    } else {
                                        drawCell = "<span style='color: #b45309; font-weight: bold;'>${fmtAbsInt(tx.amount)} $currencyHtml</span>"
                                    }
                                    runningBalance = tx.amount
                                }
                                "SETTLEMENT" -> {
                                    val isCredit = tx.amount >= 0
                                    noteLabel = if (noteText.isNotBlank()) noteText else if (isCredit) "🔒 تصفية وإقفال حساب وتدوير رصيد دائن (له)" else "🔒 تصفية وإقفال حساب وتدوير رصيد مدين (عليه)"
                                    if (isCredit) {
                                        earnedCell = "<span style='color: #6b21a8; font-weight: bold;'>تدوير له: +${fmtInt(tx.amount)} $currencyHtml</span>"
                                    } else {
                                        drawCell = "<span style='color: #b45309; font-weight: bold;'>تدوير عليه: ${fmtAbsInt(tx.amount)} $currencyHtml</span>"
                                    }
                                    runningBalance = tx.amount
                                    dailyWageCredited = true
                                }
                                "BONUS" -> {
                                    noteLabel = if (noteText.isNotBlank()) noteText else "مكافأة مالية"
                                    earnedCell = "<span style='color: #047857; font-weight: bold;'>+${fmtInt(tx.amount)} $currencyHtml</span>"
                                    monthEarned += tx.amount
                                    runningBalance += tx.amount
                                }
                                "DEDUCTION" -> {
                                    noteLabel = if (noteText.isNotBlank()) noteText else "خصم مالي"
                                    spendingCell = "<span style='color: #b91c1c; font-weight: bold;'>-${fmtInt(tx.amount)} $currencyHtml</span>"
                                    monthSpendings += tx.amount
                                    runningBalance -= tx.amount
                                }
                                "DEPOSIT" -> {
                                    noteLabel = if (inLeave) {
                                        "🏖️ أثناء الإجازة: " + (if (noteText.isNotBlank()) noteText else "إيداع / دفعة للحساب")
                                    } else {
                                        if (noteText.isNotBlank()) noteText else "إيداع / دفعة للحساب"
                                    }
                                    earnedCell = "<span style='color: #0284c7; font-weight: bold;'>+${fmtInt(tx.amount)} $currencyHtml</span>"
                                    monthEarned += tx.amount
                                    runningBalance += tx.amount
                                }
                                "SPENDING" -> {
                                    noteLabel = if (inLeave) {
                                        "🏖️ صرفة أثناء الإجازة/يوم السفر: " + (if (noteText.isNotBlank()) noteText else "صرفة يومية (بدون أجر يومي)")
                                    } else {
                                        if (noteText.isNotBlank()) noteText else "صرفة يومية"
                                    }
                                    spendingCell = "<span style='color: #1d4ed8; font-weight: bold;'>${fmtInt(tx.amount)} $currencyHtml</span>"
                                    monthSpendings += tx.amount
                                    val spendingImpact = if (settings.isSpendingDeductedFromSalary) tx.amount else 0.0

                                    if (!dailyWageCredited && isWorkDay && !isTodayPendingDay) {
                                        runningBalance += (dayDailyWage - spendingImpact)
                                        monthEarned += dayDailyWage
                                        earnedCell = "<span style='color: #047857; font-weight: bold;'>+${fmtInt(dayDailyWage)} $currencyHtml</span>"
                                        dailyWageCredited = true
                                    } else {
                                        runningBalance -= spendingImpact
                                    }
                                }
                                "DRAW" -> {
                                    noteLabel = if (inLeave) {
                                        "🏖️ سحبية/حوالة أثناء الإجازة: " + (if (noteText.isNotBlank()) noteText else "سحبية / سلفة")
                                    } else {
                                        if (noteText.isNotBlank()) noteText else "سحبية / سلفة"
                                    }
                                    drawCell = "<span style='color: #b45309; font-weight: bold;'>${fmtInt(tx.amount)} $currencyHtml</span>"
                                    monthDraws += tx.amount

                                    if (!dailyWageCredited && isWorkDay && !isTodayPendingDay) {
                                        runningBalance += (dayDailyWage - tx.amount)
                                        monthEarned += dayDailyWage
                                        earnedCell = "<span style='color: #047857; font-weight: bold;'>+${fmtInt(dayDailyWage)} $currencyHtml</span>"
                                        dailyWageCredited = true
                                    } else {
                                        runningBalance -= tx.amount
                                    }
                                }
                                "ABSENCE" -> if (!isPieceMode && !inLeave) {
                                    val absHours = AbsenceHours.normalize(tx.amount)
                                    val absDed = absHours * (dayDailyWage / 12.0)
                                    val durationText = if (absHours >= 12.0) "خصم غياب (يوم كامل)" else if (absHours <= 0.0) "غياب مسجل (0 ساعة)" else "خصم غياب (${escapeHtml(AbsenceUtils.formatAbsenceHoursDescription(absHours))})"
                                    noteLabel = if (noteText.isNotBlank()) "$durationText - $noteText" else durationText
                                    if (isTodayPendingDay) {
                                        noteLabel += " [ضمن حساب اليوم المعلّق]"
                                        absenceCell = "<span style='color: #b45309; font-weight: bold;'>-${fmtInt(absDed)} $currencyHtml<br/><span style='font-size: 7.5px;'>معلّق اليوم</span></span>"
                                    } else {
                                        absenceCell = "<span style='color: #b91c1c; font-weight: bold;'>-${fmtInt(absDed)} $currencyHtml</span>"
                                        monthAbsences += absDed

                                        if (!dailyWageCredited && isWorkDay) {
                                            runningBalance += (dayDailyWage - absDed)
                                            monthEarned += dayDailyWage
                                            earnedCell = "<span style='color: #047857; font-weight: bold;'>+${fmtInt(dayDailyWage)} $currencyHtml</span>"
                                            dailyWageCredited = true
                                        } else {
                                            runningBalance -= absDed
                                        }
                                    }
                                }
                                "PIECE_WORK" -> {
                                    val qtyDisplay = fmtQty(tx.pieceQuantity)
                                    val rawPName = tx.pieceName?.takeIf { it.isNotBlank() } ?: "بالقطعة"
                                    val pNameDisplay = escapeHtml(rawPName)
                                    val extraNote = if (rawNoteText.isNotBlank() && !rawNoteText.contains(rawPName)) "<div style='font-size: 8px; color: #64748b;'>ملاحظة: $noteText</div>" else ""
                                    val pendingBadge = if (isTodayPendingDay) "<div style='font-size: 8px; color: #b45309; font-weight: bold;'>⏳ معلّق اليوم (يُرحّل تلقائياً غداً)</div>" else ""
                                    noteLabel = """
                                        <div style="font-weight: bold; color: #0f172a;">✂️ إنتاج: $pNameDisplay</div>
                                        <div style="font-size: 8.5px; color: #334155;">الكمية: <b style="color: #059669;">$qtyDisplay قطعة</b> × سعر القطعة: <b>${fmtInt(tx.pieceUnitPrice)} $currencyHtml</b></div>
                                        $pendingBadge
                                        $extraNote
                                    """.trimIndent()
                                    val pieceAmount = SalaryCalculationEngine.resolvePieceWorkAmount(tx)
                                    if (isTodayPendingDay) {
                                        earnedCell = "<span style='color: #b45309; font-weight: bold;'>${fmtInt(pieceAmount)} $currencyHtml<br/><span style='font-size: 7.5px;'>معلّق اليوم</span></span>"
                                    } else {
                                        earnedCell = "<span style='color: #047857; font-weight: bold;'>+${fmtInt(pieceAmount)} $currencyHtml</span>"
                                        monthEarned += pieceAmount
                                        runningBalance += pieceAmount
                                    }
                                    monthPieces += tx.pieceQuantity
                                    monthPieceByType[rawPName] = (monthPieceByType[rawPName] ?: 0.0) + tx.pieceQuantity
                                }
                            }

                            val rowStyle = if (inLeave) "background-color: #f8fafc; border-right: 3px solid #94a3b8;" else ""
                            val absTdCell = if (!isPieceMode) "<td>$absenceCell</td>" else ""

                            append("""
                                <tr style="$rowStyle">
                                    <td style="text-align: center;">${formatBalanceHtml(runningBalance, currency, balanceDisplayMode)}</td>
                                    <td>$earnedCell</td>
                                    $absTdCell
                                    <td>$drawCell</td>
                                    <td>$spendingCell</td>
                                    <td style="text-align: right; padding-right: 6px;">$noteLabel</td>
                                    <td>$formattedDate</td>
                                </tr>
                            """.trimIndent())
                        }

                        if (!dailyWageCredited && isWorkDay) {
                            if (isTodayPendingDay) {
                                val absDailyCell = if (!isPieceMode) "<td>-</td>" else ""
                                append("""
                                    <tr style="background-color: #fffbeb;">
                                        <td style="text-align: center;">${formatBalanceHtml(runningBalance, currency, balanceDisplayMode)}</td>
                                        <td><span style="color: #b45309; font-weight: bold;">${fmtInt(dayDailyWage)} $currencyHtml<br/><span style="font-size: 7.5px;">معلّق اليوم</span></span></td>
                                        $absDailyCell
                                        <td>-</td>
                                        <td>-</td>
                                        <td style="text-align: right; padding-right: 6px; color: #92400e;">أجر عمل اليوم (معلّق - يُرحّل تلقائياً غداً) ⏳</td>
                                        <td>$formattedDate</td>
                                    </tr>
                                """.trimIndent())
                            } else {
                                runningBalance += dayDailyWage
                                monthEarned += dayDailyWage
                                dailyWageCredited = true
                                val absDailyCell = if (!isPieceMode) "<td>-</td>" else ""

                                append("""
                                    <tr>
                                        <td style="text-align: center;">${formatBalanceHtml(runningBalance, currency, balanceDisplayMode)}</td>
                                        <td><span style="color: #047857; font-weight: bold;">+${fmtInt(dayDailyWage)} $currencyHtml</span></td>
                                        $absDailyCell
                                        <td>-</td>
                                        <td>-</td>
                                        <td style="text-align: right; padding-right: 6px; color: #334155;">أجر عمل يومي مستحق 💼</td>
                                        <td>$formattedDate</td>
                                    </tr>
                                """.trimIndent())
                            }
                        }
                    }

                    // If today is the ending day of an ongoing or completed leave, output end banner
                    if (currentLeave != null && currentLeave.endDate != null && isSameDay(dayMidnight, currentLeave.endDate)) {
                        val leaveEndColspan = if (isPieceMode) 5 else 6
                        append("""
                            <tr style="background-color: #f8fafc; border-bottom: 1.5px dashed #94a3b8; font-weight: bold;">
                                <td colspan="$leaveEndColspan" style="text-align: right; padding-right: 8px; color: #64748b; font-size: 9.5px;">
                                    🏖️ نهاية فترة الإجازة - استئناف احتساب العمل والأجر اليومي
                                </td>
                                <td style="color: #64748b; font-size: 8.5px;">${LeaveUtils.formatLeaveDate(currentLeave.endDate)}</td>
                            </tr>
                        """.trimIndent())
                    }

                    currLoopCal.add(Calendar.DAY_OF_YEAR, 1)
                }

                if (currentMonthKey.isNotBlank() && (monthSpendings > 0 || monthDraws > 0 || monthAbsences > 0 || monthEarned > 0 || monthPieces > 0)) {
                    val finalMonthFifthCell = if (!isPieceMode) {
                        """<td style="color: #b91c1c;">-${fmtInt(monthAbsences)} $currencyHtml</td>"""
                    } else ""
                    val finalMonthTitleHtml = if (isPieceMode) {
                        val mpDisp = fmtQty(monthPieces)
                        val typeDetails = if (monthPieceByType.isNotEmpty()) {
                            val joined = monthPieceByType.entries.joinToString(" • ") { (name, q) -> "${escapeHtml(name)}: ${fmtQty(q)} قطعة" }
                            """<div style="font-size: 8.5px; color: #047857; font-weight: normal;">إجمالي $mpDisp قطعة ($joined)</div>"""
                        } else ""
                        """<div>📌 ملخص نهاية شهر ($currentMonthKey):</div>$typeDetails"""
                    } else {
                        "📌 ملخص نهاية شهر ($currentMonthKey):"
                    }
                    // Final Month Summary Row
                    append("""
                        <tr style="background-color: #f0fdf4; border-top: 1.5px solid #059669; border-bottom: 1.5px solid #059669; font-weight: bold;">
                            <td style="text-align: center;">${formatBalanceHtml(runningBalance, currency, "AFTER_EACH_TX")}</td>
                            <td style="color: #047857;">+${fmtInt(monthEarned)} $currencyHtml</td>
                            $finalMonthFifthCell
                            <td style="color: #b45309;">-${fmtInt(monthDraws)} $currencyHtml</td>
                            <td style="color: #1d4ed8;">-${fmtInt(monthSpendings)} $currencyHtml</td>
                            <td colspan="2" style="text-align: right; color: #166534; padding: 5px;">$finalMonthTitleHtml</td>
                        </tr>
                    """.trimIndent())
                }
            } else {
                // Type-filtered list (e.g. SPENDING only, DRAW only, etc.):
                // Compute true chronological running balance across work days and all periodTransactions,
                // and emit rows only for matching filteredTransactions.
                val filteredLoopCal = Calendar.getInstance().apply {
                    timeInMillis = startCal.timeInMillis
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                while (filteredLoopCal.timeInMillis <= lastDayMidnightMs) {
                    val dayMidnight = filteredLoopCal.timeInMillis
                    val formattedDate = itemSdf.format(Date(dayMidnight))
                    val inLeave = LeaveUtils.isDayInLeave(dayMidnight, activeLeaves)
                    val dayDailyWage = SalaryCalculationEngine.resolveDailyRateForDay(dayMidnight, settings, activeHistories)
                    val isWorkDay = !isPieceMode && !inLeave && dayMidnight >= effectiveWorkStart &&
                            dayMidnight <= todayMidnight &&
                            (effectiveWorkStop == null || dayMidnight <= effectiveWorkStop)

                    val dayPeriodTxs = periodTransactions.filter { tx ->
                        SalaryCalculationEngine.startOfDayMs(tx.timestamp) == dayMidnight
                    }
                    var dailyWageApplied = false

                    val isTodayFilteredDay = dayMidnight == todayMidnight
                    for (tx in dayPeriodTxs) {
                        if (!dailyWageApplied && isWorkDay && !isTodayFilteredDay && tx.type != "SETTLEMENT" && tx.type != "OPENING_BALANCE") {
                            runningBalance += dayDailyWage
                            dailyWageApplied = true
                        }
                        when (tx.type) {
                            "SPENDING" -> if (settings.isSpendingDeductedFromSalary) runningBalance -= tx.amount
                            "DRAW" -> runningBalance -= tx.amount
                            "DEPOSIT", "BONUS" -> runningBalance += tx.amount
                            "DEDUCTION" -> runningBalance -= tx.amount
                            "PIECE_WORK" -> if (!isTodayFilteredDay) runningBalance += SalaryCalculationEngine.resolvePieceWorkAmount(tx)
                            "ABSENCE" -> if (!isPieceMode && !inLeave && !isTodayFilteredDay) {
                                val absHours = AbsenceHours.normalize(tx.amount)
                                runningBalance -= absHours * (dayDailyWage / 12.0)
                            }
                            "OPENING_BALANCE", "SETTLEMENT" -> {
                                runningBalance = tx.amount
                                if (tx.type == "SETTLEMENT") dailyWageApplied = true
                            }
                        }

                        val isMatch = when (transactionTypeFilter) {
                            "SPENDING" -> tx.type == "SPENDING"
                            "DRAW" -> tx.type == "DRAW"
                            "BONUS" -> tx.type == "BONUS"
                            "DEDUCTION" -> tx.type == "DEDUCTION"
                            "ABSENCE" -> tx.type == "ABSENCE"
                            "DEPOSIT" -> tx.type == "DEPOSIT"
                            "PIECE_WORK" -> tx.type == "PIECE_WORK"
                            "SETTLEMENT" -> tx.type == "OPENING_BALANCE" || tx.type == "SETTLEMENT"
                            else -> true
                        }
                        if (!isMatch) continue

                        val rawNoteText = tx.voiceText?.takeIf { it.isNotBlank() } ?: ""
                        val noteText = escapeHtml(rawNoteText)

                        var spendingCell = "-"
                        var drawCell = "-"
                        var absenceCell = "-"
                        var earnedCell = "-"
                        var noteLabel = ""

                        when (tx.type) {
                            "SPENDING" -> {
                                noteLabel = if (noteText.isNotBlank()) noteText else "صرفة يومية"
                                spendingCell = "<span style='color: #1d4ed8; font-weight: bold;'>${fmtInt(tx.amount)} $currencyHtml</span>"
                            }
                            "DRAW" -> {
                                noteLabel = if (noteText.isNotBlank()) noteText else "سحبية / سلفة"
                                drawCell = "<span style='color: #b45309; font-weight: bold;'>${fmtInt(tx.amount)} $currencyHtml</span>"
                            }
                            "ABSENCE" -> {
                                val absHours = AbsenceHours.normalize(tx.amount)
                                val absDed = absHours * (dayDailyWage / 12.0)
                                val durationText = if (absHours >= 12.0) "خصم غياب (يوم كامل)" else if (absHours <= 0.0) "غياب مسجل (0 ساعة)" else "خصم غياب (${escapeHtml(AbsenceUtils.formatAbsenceHoursDescription(absHours))})"
                                noteLabel = if (noteText.isNotBlank()) "$durationText - $noteText" else durationText
                                absenceCell = "<span style='color: #b91c1c; font-weight: bold;'>-${fmtInt(absDed)} $currencyHtml</span>"
                            }
                            "DEPOSIT" -> {
                                noteLabel = if (noteText.isNotBlank()) noteText else "إيداع / دفعة للحساب"
                                earnedCell = "<span style='color: #0284c7; font-weight: bold;'>+${fmtInt(tx.amount)} $currencyHtml</span>"
                            }
                            "BONUS" -> {
                                noteLabel = if (noteText.isNotBlank()) noteText else "مكافأة مالية"
                                earnedCell = "<span style='color: #047857; font-weight: bold;'>+${fmtInt(tx.amount)} $currencyHtml</span>"
                            }
                            "DEDUCTION" -> {
                                noteLabel = if (noteText.isNotBlank()) noteText else "خصم مالي"
                                spendingCell = "<span style='color: #b91c1c; font-weight: bold;'>-${fmtInt(tx.amount)} $currencyHtml</span>"
                            }
                            "PIECE_WORK" -> {
                                val qtyDisplay = fmtQty(tx.pieceQuantity)
                                val rawPName = tx.pieceName?.takeIf { it.isNotBlank() } ?: "بالقطعة"
                                val pNameDisplay = escapeHtml(rawPName)
                                val extraNote = if (rawNoteText.isNotBlank() && !rawNoteText.contains(rawPName)) "<div style='font-size: 8px; color: #64748b;'>ملاحظة: $noteText</div>" else ""
                                noteLabel = """
                                    <div style="font-weight: bold; color: #0f172a;">✂️ إنتاج: $pNameDisplay</div>
                                    <div style="font-size: 8.5px; color: #334155;">الكمية: <b style="color: #059669;">$qtyDisplay قطعة</b> × سعر القطعة: <b>${fmtInt(tx.pieceUnitPrice)} $currencyHtml</b></div>
                                    $extraNote
                                """.trimIndent()
                                earnedCell = "<span style='color: #047857; font-weight: bold;'>+${fmtInt(SalaryCalculationEngine.resolvePieceWorkAmount(tx))} $currencyHtml</span>"
                            }
                            else -> {
                                val isCredit = tx.amount >= 0
                                val defaultLabel = when (tx.type) {
                                    "OPENING_BALANCE" -> if (isCredit) "رصيد افتتاحي سابق دائن (له)" else "رصيد افتتاحي سابق مدين (عليه)"
                                    "SETTLEMENT" -> if (isCredit) "تصفية وتدوير رصيد دائن (له)" else "تصفية وتدوير رصيد مدين (عليه)"
                                    else -> "تصفية / رصيد"
                                }
                                noteLabel = if (noteText.isNotBlank()) noteText else defaultLabel
                                if (isCredit) {
                                    earnedCell = "<span style='color: #047857; font-weight: bold;'>+${fmtInt(tx.amount)} $currencyHtml</span>"
                                } else {
                                    drawCell = "<span style='color: #b45309; font-weight: bold;'>${fmtAbsInt(tx.amount)} $currencyHtml</span>"
                                }
                            }
                        }

                        val absFilteredCell = if (!isPieceMode) "<td>$absenceCell</td>" else ""
                        append("""
                            <tr>
                                <td style="text-align: center;">${formatBalanceHtml(runningBalance, currency, balanceDisplayMode)}</td>
                                <td>$earnedCell</td>
                                $absFilteredCell
                                <td>$drawCell</td>
                                <td>$spendingCell</td>
                                <td style="text-align: right; padding-right: 6px;">$noteLabel</td>
                                <td>$formattedDate</td>
                            </tr>
                        """.trimIndent())
                    }

                    if (!dailyWageApplied && isWorkDay) {
                        runningBalance += dayDailyWage
                    }
                    filteredLoopCal.add(Calendar.DAY_OF_YEAR, 1)
                }
            }

            // Final Summary Row at Report End
            val finalRowClass = if (finalNetBalance > 0.001) {
                "background-color: #ecfdf5; border-top: 2.5px solid #059669;"
            } else if (finalNetBalance < -0.001) {
                "background-color: #fef2f2; border-top: 2.5px solid #dc2626;"
            } else {
                "background-color: #f8fafc; border-top: 2.5px solid #64748b;"
            }

            val finalRowTitle = when {
                finalNetBalance > 0.001 -> "الإجمالي لكم"
                finalNetBalance < -0.001 -> "الإجمالي عليكم"
                else -> "الإجمالي (الحساب متطابق)"
            }

            val finalRowTitleColor = if (finalNetBalance > 0.001) "#065f46" else if (finalNetBalance < -0.001) "#991b1b" else "#334155"

            val finalBalanceCell = when {
                finalNetBalance > 0.001 ->
                    """<td style="text-align: left; color: #047857; font-size: 13.5px; font-weight: bold; background-color: #d1fae5; padding: 10px 16px; white-space: nowrap; width: 45%;">${fmtInt(finalNetBalance)} $currencyHtml</td>"""
                finalNetBalance < -0.001 ->
                    """<td style="text-align: left; color: #b91c1c; font-size: 13.5px; font-weight: bold; background-color: #fee2e2; padding: 10px 16px; white-space: nowrap; width: 45%;">${fmtAbsInt(finalNetBalance)} $currencyHtml</td>"""
                else ->
                    """<td style="text-align: left; color: #475569; font-size: 13.5px; font-weight: bold; background-color: #f1f5f9; padding: 10px 16px; white-space: nowrap; width: 45%;">0 $currencyHtml</td>"""
            }

            val totalBorderColor = when {
                finalNetBalance > 0.001 -> "#059669"
                finalNetBalance < -0.001 -> "#dc2626"
                else -> "#64748b"
            }

            append("""
                        </tbody>
                    </table>
                    <table dir="rtl" class="final-total-table" style="margin-top: 14px; border-collapse: collapse; width: 100%; border: 2px solid $totalBorderColor; page-break-inside: avoid;">
                        <tbody>
                            <tr class="final-total-row" style="$finalRowClass font-size: 12.5px; font-weight: bold;">
                                <td style="text-align: right; color: $finalRowTitleColor; padding: 10px 16px; width: 55%;">$finalRowTitle</td>
                                $finalBalanceCell
                            </tr>
                        </tbody>
                    </table>
            """.trimIndent())

            append("""
                    <div class="footer-container">
                        <span>مستند حساب مالي رسمي مطبوع عبر تطبيق (حساب العامل الذكي 📱)</span>
                        <span>توقيع واستلام الموظف/العامل: ............................</span>
                    </div>
                </body>
                </html>
            """.trimIndent())
        }
        return htmlContent
    }

    fun printWorkerBalancesReport(
        context: Context,
        workerBalances: List<com.example.viewmodel.WorkerBalanceItem>,
        cutoffDateMs: Long? = null,
        onSuccess: (() -> Unit)? = null
    ) {
        val dateSdf = SimpleDateFormat("yyyy/MM/dd", Locale.US)
        val cutoffDateStr = cutoffDateMs?.let { dateSdf.format(Date(it)) }
        val htmlContent = buildWorkerBalancesHtml(workerBalances, cutoffDateMs)

        val activity = findActivity(context)
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            Log.w("PdfPrintHelper", "Cannot launch worker balances PDF print: no active Activity found.")
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(
                    context.applicationContext ?: context,
                    AppErrorFormatter.withCode("تعذر فتح شاشة الطباعة حالياً، يرجى المحاولة من الشاشة الرئيسية.", "PDF-NO-ACTIVITY"),
                    Toast.LENGTH_LONG
                ).show()
            }
            return
        }

        activity.runOnUiThread {
            val printManager = activity.getSystemService(Context.PRINT_SERVICE) as? PrintManager
            if (printManager == null) {
                Toast.makeText(
                    activity,
                    AppErrorFormatter.withCode("خدمة الطباعة غير متوفرة على هذا الجهاز.", "PDF-NO-SERVICE"),
                    Toast.LENGTH_LONG
                ).show()
                return@runOnUiThread
            }
            val webView = WebView(activity)
            webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    val jobName = if (cutoffDateStr != null) "كشف_أرصدة_العمال_حتى_${cutoffDateStr.replace("/", "-")}" else "كشف_أرصدة_العمال"

                    val printAdapter = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                        webView.createPrintDocumentAdapter(jobName)
                    } else {
                        @Suppress("DEPRECATION")
                        webView.createPrintDocumentAdapter()
                    }

                    printManager.print(
                        jobName,
                        printAdapter,
                        PrintAttributes.Builder().build()
                    )
                    Log.d("PdfPrintHelper", "PDF_SUCCESS")
                    Toast.makeText(activity, "جاري فتح كشف أرصدة العمال ونظام الطباعة / PDF...", Toast.LENGTH_SHORT).show()
                    onSuccess?.invoke()
                }
            }

            webView.loadDataWithBaseURL(null, htmlContent, "text/html", "utf-8", null)
        }
    }

    internal fun buildWorkerBalancesHtml(
        workerBalances: List<com.example.viewmodel.WorkerBalanceItem>,
        cutoffDateMs: Long? = null,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val sdf = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US)
        val dateString = sdf.format(Date(nowMs))
        val dateSdf = SimpleDateFormat("yyyy/MM/dd", Locale.US)
        val cutoffDateStr = cutoffDateMs?.let { dateSdf.format(Date(it)) }

        val htmlContent = buildString {
            append("""
                <!DOCTYPE html>
                <html dir="rtl" lang="ar">
                <head>
                    <meta charset="UTF-8">
                    <title>كشف أرصدة العمال والموظفين</title>
                    <style>
                        @page {
                            size: A4;
                            margin: 8mm;
                        }
                        body {
                            font-family: 'Segoe UI', Tahoma, Arial, sans-serif;
                            color: #0f172a;
                            background-color: #ffffff;
                            margin: 0;
                            padding: 6px;
                            direction: rtl;
                            font-size: 11px;
                            line-height: 1.35;
                        }
                        .header-container {
                            border-bottom: 2px solid #059669;
                            padding-bottom: 6px;
                            margin-bottom: 12px;
                            display: flex;
                            justify-content: space-between;
                            align-items: center;
                        }
                        .app-title {
                            font-size: 18px;
                            font-weight: bold;
                            color: #059669;
                            margin: 0;
                        }
                        .report-subtitle {
                            font-size: 11px;
                            color: #475569;
                            margin: 3px 0 0 0;
                        }
                        .summary-box {
                            background-color: #f8fafc;
                            border: 1px solid #cbd5e1;
                            border-radius: 8px;
                            padding: 8px 12px;
                            margin-bottom: 12px;
                            display: flex;
                            justify-content: space-between;
                            align-items: center;
                        }
                        table {
                            width: 100%;
                            border-collapse: collapse;
                            margin-top: 4px;
                            margin-bottom: 16px;
                        }
                        th {
                            background-color: #059669;
                            color: #ffffff;
                            font-weight: bold;
                            padding: 8px 6px;
                            border: 1px solid #047857;
                            text-align: center;
                            font-size: 11px;
                        }
                        td {
                            padding: 8px 6px;
                            border: 1px solid #e2e8f0;
                            text-align: center;
                            font-size: 11px;
                        }
                        tr:nth-child(even) {
                            background-color: #f8fafc;
                        }
                        .footer-container {
                            margin-top: 24px;
                            border-top: 1px dashed #cbd5e1;
                            padding-top: 8px;
                            display: flex;
                            justify-content: space-between;
                            font-size: 10px;
                            color: #64748b;
                        }
                        .badge-positive {
                            color: #047857;
                            background-color: #ecfdf5;
                            border: 1px solid #a7f3d0;
                            padding: 4px 10px;
                            border-radius: 6px;
                            font-weight: bold;
                            display: inline-block;
                        }
                        .badge-negative {
                            color: #b91c1c;
                            background-color: #fef2f2;
                            border: 1px solid #fecaca;
                            padding: 4px 10px;
                            border-radius: 6px;
                            font-weight: bold;
                            display: inline-block;
                        }
                        .badge-zero {
                            color: #4b5563;
                            background-color: #f3f4f6;
                            border: 1px solid #e5e7eb;
                            padding: 4px 10px;
                            border-radius: 6px;
                            font-weight: bold;
                            display: inline-block;
                        }
                    </style>
                </head>
                <body>
                    <div class="header-container">
                        <div>
                            <h1 class="app-title">حساب العامل الذكي 📱</h1>
                            <p class="report-subtitle">كشف أرصدة وحسابات العمال والموظفين</p>
                        </div>
                        <div style="text-align: left; font-size: 10px; color: #475569;">
                            <div>📅 تاريخ إصدار الكشف: $dateString</div>
                            ${if (cutoffDateStr != null) """<div style="color: #059669; font-weight: bold; margin-top: 2px;">⏳ الأرصدة محسوبة حتى: $cutoffDateStr</div>""" else """<div>⏳ الأرصدة: حتى تاريخ اليوم</div>"""}
                            <div>👥 عدد العمال المشمولين: ${workerBalances.size}</div>
                        </div>
                    </div>

                    <div class="summary-box">
                        <span style="font-weight: bold; color: #1e293b;">📋 كشف إجمالي بأرصدة وحسابات العمال ${if (cutoffDateStr != null) "حتى نهاية ($cutoffDateStr)" else "الإجمالية حتى اليوم"}:</span>
                        <span style="font-size: 10px; color: #64748b;">(مستند مالي رسمي)</span>
                    </div>
            """.trimIndent())

            val byCurrency = workerBalances.groupBy { it.currency }
            if (workerBalances.isNotEmpty()) {
                append("""<div style="display: flex; flex-wrap: wrap; gap: 8px; margin-bottom: 12px;">""")
                byCurrency.forEach { (curr, groupWorkers) ->
                    val currHtml = escapeHtml(curr)
                    val sumPositive = groupWorkers.filter { it.netBalance > 0.001 }.sumOf { it.netBalance }
                    val sumNegative = groupWorkers.filter { it.netBalance < -0.001 }.sumOf { Math.abs(it.netBalance) }
                    val grandNet = groupWorkers.sumOf { it.netBalance }
                    val netBg = if (grandNet > 0.001) "#ecfdf5" else if (grandNet < -0.001) "#fef2f2" else "#f8fafc"
                    val netBorder = if (grandNet > 0.001) "#059669" else if (grandNet < -0.001) "#dc2626" else "#64748b"
                    val netText = when {
                        grandNet > 0.001 -> "له: ${fmtInt(grandNet)} $currHtml"
                        grandNet < -0.001 -> "عليه: ${fmtAbsInt(grandNet)} $currHtml"
                        else -> "0 $currHtml"
                    }
                    // Put Grand Net Total FIRST (on the RIGHT in RTL)
                    append("""
                        <div style="flex: 1; min-width: 240px; background-color: $netBg; border: 1.5px solid $netBorder; border-radius: 8px; padding: 8px 12px;">
                            <div style="font-weight: bold; font-size: 11px; color: #0f172a; margin-bottom: 6px; border-bottom: 1px solid #cbd5e1; padding-bottom: 4px; text-align: right;">
                                📊 ملخص الإجمالي العام (${groupWorkers.size} عمال - $currHtml):
                            </div>
                            <div style="display: flex; justify-content: space-between; gap: 6px; font-size: 10px;">
                                <div style="background: $netBorder; padding: 4px 8px; border-radius: 5px; flex: 1.1; text-align: center; color: #fff;">
                                    <span style="display: block; font-size: 9px; opacity: 0.9;">صافي الإجمالي العام</span>
                                    <span style="font-weight: bold; font-size: 11px;">$netText</span>
                                </div>
                                <div style="background: #fff; padding: 4px 8px; border-radius: 5px; border: 1px solid #a7f3d0; flex: 1; text-align: center;">
                                    <span style="color: #64748b; display: block; font-size: 9px;">إجمالي المستحق للعمال (له)</span>
                                    <span style="color: #047857; font-weight: bold;">+${fmtInt(sumPositive)} $currHtml</span>
                                </div>
                                <div style="background: #fff; padding: 4px 8px; border-radius: 5px; border: 1px solid #fecaca; flex: 1; text-align: center;">
                                    <span style="color: #64748b; display: block; font-size: 9px;">إجمالي السلف على العمال (عليه)</span>
                                    <span style="color: #b91c1c; font-weight: bold;">-${fmtInt(sumNegative)} $currHtml</span>
                                </div>
                            </div>
                        </div>
                    """.trimIndent())
                }
                append("</div>")
            }

            append("""
                    <table>
                        <thead>
                            <tr>
                                <th style="width: 28px;">م</th>
                                <th>اسم العامل / الموظف</th>
                                <th style="width: 85px;">النظام / الراتب</th>
                                <th style="width: 75px;">تاريخ البدء</th>
                                <th style="width: 90px; background-color: #047857;">إجمالي المستحق (+)</th>
                                <th style="width: 90px; background-color: #b91c1c;">إجمالي الصرف والسحب (-)</th>
                                <th style="width: 125px; background-color: #0f172a;">${if (cutoffDateStr != null) "الإجمالي المتبقي حتى $cutoffDateStr" else "صافي الرصيد والحالة"}</th>
                            </tr>
                        </thead>
                        <tbody>
            """.trimIndent())

            if (workerBalances.isEmpty()) {
                append("""
                    <tr>
                        <td colspan="7" style="padding: 16px; color: #64748b;">لا توجد حسابات عمال مسجلة حالياً.</td>
                    </tr>
                """.trimIndent())
            } else {
                workerBalances.forEachIndexed { index, worker ->
                    val startDateStr = dateSdf.format(Date(worker.startWorkDate))
                    val wCurrHtml = escapeHtml(worker.currency)
                    val wNameHtml = escapeHtml(worker.workerName)
                    val salaryStr = if (worker.workMode == "PIECE") {
                        if (worker.totalPieces > 0) {
                            val pDisp = fmtQty(worker.totalPieces)
                            "بالقطعة 🧵 ($pDisp)"
                        } else {
                            "نظام القطعة 🧵"
                        }
                    } else if (worker.monthlySalary > 0) {
                        "${fmtInt(worker.monthlySalary)} $wCurrHtml"
                    } else {
                        "غير محدد"
                    }
                    val balanceHtml = when {
                        worker.netBalance > 0.001 -> {
                            val amt = fmtInt(worker.netBalance)
                            """<span class="badge-positive">له: $amt $wCurrHtml</span>"""
                        }
                        worker.netBalance < -0.001 -> {
                            val amt = fmtAbsInt(worker.netBalance)
                            """<span class="badge-negative">عليه: $amt $wCurrHtml</span>"""
                        }
                        else -> {
                            """<span class="badge-zero">لا يوجد رصيد</span>"""
                        }
                    }

                    val pendingSubHtml = if (worker.todayPendingEarned > 0.001) {
                        """<div style="font-size: 8.5px; color: #b45309; font-weight: bold;">معلّق اليوم: +${fmtInt(worker.todayPendingEarned)} $wCurrHtml</div>"""
                    } else ""
                    append("""
                        <tr>
                            <td>${index + 1}</td>
                            <td style="font-weight: bold; text-align: right; padding-right: 10px; color: #0f172a;">$wNameHtml</td>
                            <td>$salaryStr</td>
                            <td>$startDateStr</td>
                            <td style="color: #047857; font-weight: bold;">+${fmtInt(worker.totalEarned)} $wCurrHtml$pendingSubHtml</td>
                            <td style="color: #b91c1c; font-weight: bold;">-${fmtInt(worker.totalDeductions)} $wCurrHtml</td>
                            <td>$balanceHtml</td>
                        </tr>
                    """.trimIndent())
                }

                // Grand Total Footer Row(s) grouped by currency
                byCurrency.forEach { (curr, groupWorkers) ->
                    val currHtml = escapeHtml(curr)
                    val sumEarned = groupWorkers.sumOf { it.totalEarned }
                    val sumDed = groupWorkers.sumOf { it.totalDeductions }
                    val grandNet = groupWorkers.sumOf { it.netBalance }
                    val grandRowBg = if (grandNet > 0.001) "#ecfdf5" else if (grandNet < -0.001) "#fef2f2" else "#f1f5f9"
                    val grandBorder = if (grandNet > 0.001) "#059669" else if (grandNet < -0.001) "#dc2626" else "#64748b"
                    val grandBadge = when {
                        grandNet > 0.001 -> """<span class="badge-positive" style="font-size: 11px;">له: ${fmtInt(grandNet)} $currHtml</span>"""
                        grandNet < -0.001 -> """<span class="badge-negative" style="font-size: 11px;">عليه: ${fmtAbsInt(grandNet)} $currHtml</span>"""
                        else -> """<span class="badge-zero">0 $currHtml</span>"""
                    }
                    val totalTitle = if (byCurrency.size > 1) "📌 الإجمالي العام ($currHtml):" else "📌 الإجمالي العام لجميع العمال (${groupWorkers.size}):"
                    append("""
                        <tr style="background-color: $grandRowBg; border-top: 2px solid $grandBorder; border-bottom: 2px solid $grandBorder; font-weight: bold; font-size: 11px;">
                            <td colspan="4" style="text-align: right; padding-right: 10px; color: #0f172a;">$totalTitle</td>
                            <td style="color: #047857;">+${fmtInt(sumEarned)} $currHtml</td>
                            <td style="color: #b91c1c;">-${fmtInt(sumDed)} $currHtml</td>
                            <td>$grandBadge</td>
                        </tr>
                    """.trimIndent())
                }
            }

            append("""
                        </tbody>
                    </table>

                    <div class="footer-container">
                        <span>مستند كشف أرصدة مالي رسمي صادر من تطبيق (حساب العامل الذكي 📱)${if (cutoffDateStr != null) " - حتى تاريخ $cutoffDateStr" else ""}</span>
                        <span>توقيع المحاسب / الإدارة: ............................</span>
                    </div>
                </body>
                </html>
            """.trimIndent())
        }
        return htmlContent
    }
}
