package com.example.util

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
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
            String.format(Locale.US, "%.1f", rounded)
        }
    }

    private fun escapeCssString(text: String): String {
        return text
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("<", "\\3c ")
            .replace(">", "\\3e ")
            .replace("&", "\\26 ")
            .replace("\n", " ")
            .replace("\r", " ")
    }

    private fun ltrSigned(sign: String, amount: Double, colorHex: String, bold: Boolean = true): String {
        val weight = if (bold) "font-weight: bold;" else ""
        return """<span dir="ltr" class="num-cell" style="color: $colorHex; $weight">$sign${fmtAbsInt(amount)}</span>"""
    }

    internal fun formatAbsenceDaysHours(daysDecimal: Double, hoursPerDay: Double = 8.0): String {
        val safeDays = maxOf(0.0, daysDecimal)
        val safeHoursPerDay = if (hoursPerDay > 0.0) hoursPerDay else 8.0
        val wholeDays = kotlin.math.floor(safeDays + 1e-6).toInt()
        val frac = maxOf(0.0, safeDays - wholeDays)
        var hours = kotlin.math.round(frac * safeHoursPerDay).toInt()
        val hpdInt = kotlin.math.round(safeHoursPerDay).toInt().coerceAtLeast(1)
        val adjDays = wholeDays + (hours / hpdInt)
        hours %= hpdInt
        val daysPart = when (adjDays) {
            0 -> "0 يوم"
            1 -> "يوم واحد"
            2 -> "يومان"
            in 3..10 -> "$adjDays أيام"
            else -> "$adjDays يوماً"
        }
        val hoursPart = when (hours) {
            0 -> ""
            1 -> "ساعة واحدة"
            2 -> "ساعتان"
            in 3..10 -> "$hours ساعات"
            else -> "$hours ساعة"
        }
        return when {
            adjDays == 0 && hours == 0 -> "0 يوم"
            adjDays == 0 -> hoursPart
            hours == 0 -> daysPart
            else -> "$daysPart و$hoursPart"
        }
    }

    private fun formatBalanceHtml(
        balance: Double,
        currency: String,
        balanceDisplayMode: String,
        includeCurrency: Boolean = true
    ): String {
        if (balanceDisplayMode == "END_OF_REPORT") return "-"
        val rounded = MoneyUtils.roundMoney2(balance)
        val currSuffix = if (includeCurrency) " ${escapeHtml(currency)}" else ""
        return when {
            rounded > 0.001 -> """<span style="color: #047857; font-weight: bold; white-space: nowrap;">له: <span dir="ltr" class="num-cell">${fmtInt(rounded)}</span>$currSuffix</span>"""
            rounded < -0.001 -> """<span style="color: #b91c1c; font-weight: bold; white-space: nowrap;">عليه: <span dir="ltr" class="num-cell">${fmtAbsInt(rounded)}</span>$currSuffix</span>"""
            else -> """<span style="color: #64748b; font-weight: bold; white-space: nowrap;"><span dir="ltr" class="num-cell">0</span>$currSuffix</span>"""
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
        transactionTypeFilter: String = "ALL", // "ALL", "SPENDING", "DRAW", "ABSENCE", "SETTLEMENT"
        salaryHistories: List<SalaryHistory> = emptyList(),
        leaves: List<LeaveRecord> = emptyList(),
        companyName: String = "",
        companyContact: String = "",
        companyAddress: String = "",
        companyPhone: String = "",
        weeklySchedules: List<WeeklyWorkSchedule> = emptyList(),
        shiftSnapshots: Map<String, ShiftAbsenceSnapshot> = emptyMap(),
        workShifts: List<WorkShift> = emptyList(),
        payRestDay: Boolean = true,
        isFreeTier: Boolean = false,
        reportVersion: Int = 1,
        onSuccess: (() -> Unit)? = null
    ) {
        val empName = if (settings.employeeName.isBlank()) "الموظف" else settings.employeeName.trim()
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
            companyContact = companyContact,
            companyAddress = companyAddress,
            companyPhone = companyPhone,
            weeklySchedules = weeklySchedules,
            shiftSnapshots = shiftSnapshots,
            workShifts = workShifts,
            payRestDay = payRestDay,
            isFreeTier = isFreeTier,
            reportVersion = reportVersion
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
        companyContact: String = "",
        companyAddress: String = "",
        companyPhone: String = "",
        weeklySchedules: List<WeeklyWorkSchedule> = emptyList(),
        shiftSnapshots: Map<String, ShiftAbsenceSnapshot> = emptyMap(),
        workShifts: List<WorkShift> = emptyList(),
        payRestDay: Boolean = true,
        isFreeTier: Boolean = false,
        reportVersion: Int = 1
    ): String {
        val sdf = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US)
        val dateString = sdf.format(Date(nowMs))

        val startSdf = SimpleDateFormat("dd/MM/yyyy", Locale.US)
        val printDateOnly = startSdf.format(Date(nowMs))
        val currency = if (settings.currency.isBlank()) "ريال يمني" else settings.currency
        val currencyHtml = escapeHtml(currency)
        val currencyHeaderLine = when (currency.trim()) {
            "ريال يمني" -> "جميع المبالغ بالريال اليمني"
            "ريال سعودي" -> "جميع المبالغ بالريال السعودي"
            "دولار أمريكي" -> "جميع المبالغ بالدولار الأمريكي"
            else -> "جميع المبالغ بـ $currencyHtml"
        }
        val accountTypeLabel = if (companyName.isNotBlank()) "كشف مؤسسة" else "كشف عامل"
        val defaultHoursPerDay = weeklySchedules.firstOrNull { it.isActive && it.hoursPerDay > 0.0 }?.hoursPerDay ?: 8.0
        val appendixNotes = mutableListOf<Triple<String, String, String>>()
        val notePreviewMaxLen = 38
        fun truncateNoteWithAppendix(dateStr: String, typeLabel: String, rawText: String): String {
            val clean = rawText.trim()
            if (clean.isEmpty()) return ""
            if (clean.length <= notePreviewMaxLen) return escapeHtml(clean)
            val idx = appendixNotes.size + 1
            appendixNotes.add(Triple(dateStr, typeLabel, clean))
            val short = clean.take(notePreviewMaxLen).trimEnd() + "…"
            return """${escapeHtml(short)} <span class="note-ref">[م#$idx]</span>"""
        }

        // Exclude deleted records only; V-025: every unauthorized ABSENCE deducts a full day's rate (never skipped).
        val activeAllTransactions = transactions
            .filter { !it.isDeleted }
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
        val openingTx = activeAllTransactions.firstOrNull { it.type == "OPENING_BALANCE" }
        val initialOpeningAmount = openingTx?.amount ?: settings.openingBalance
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
            val priorSpendings = priorTxs.filter { it.type == "SPENDING" }.sumOf { it.amount } + (if (priorSettlement == null) settings.priorSpendingsAmount else 0.0)
            val priorDraws = priorTxs.filter { it.type == "DRAW" }.sumOf { it.amount } + (if (priorSettlement == null) settings.priorDrawsAmount else 0.0)
            val priorDeposits = priorTxs.filter { it.type == "DEPOSIT" }.sumOf { it.amount }
            val priorAbsenceTx = priorTxs.filter { it.type == "ABSENCE" }
            
            var priorEarnedSalary = 0.0
            var priorAbsenceDeduction = 0.0

            if (isPieceMode) {
                priorEarnedSalary = priorTxs.filter { it.type == "PIECE_WORK" }.sumOf { it.amount }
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
                    val isUnpaidRestDay = !payRestDay && weeklySchedules.isNotEmpty() &&
                        WorkScheduleResolver.resolveForDay(dayMs, weeklySchedules).isHoliday
                    if (!LeaveUtils.isDayInLeave(dayMs, activeLeaves) && !isUnpaidRestDay) {
                        val dayDailyWage = SalaryCalculationEngine.resolveDailyRateForDay(dayMs, settings, activeHistories)
                        priorEarnedSalary += dayDailyWage

                        val dayAbsTxs = priorAbsenceTx.filter { tx ->
                            SalaryCalculationEngine.startOfDayMs(tx.timestamp) == dayMs
                        }
                        for (tx in dayAbsTxs) {
                            val snap = shiftSnapshots[tx.clientUuid]
                            priorAbsenceDeduction += snap?.salaryDeductionAmount ?: dayDailyWage
                        }
                    }
                    priorCal.add(Calendar.DAY_OF_YEAR, 1)
                }

                if (priorSettlement == null && settings.priorAbsenceCount > 0) {
                    val baseDailyWage = SalaryCalculationEngine.resolveDailyRateForDay(startCal.timeInMillis, settings, activeHistories)
                    priorAbsenceDeduction += settings.priorAbsenceCount * baseDailyWage
                }
            }

            val cappedPriorAbsence = if (isPieceMode) 0.0 else minOf(MoneyUtils.roundMoney2(priorAbsenceDeduction), MoneyUtils.roundMoney2(priorEarnedSalary))
            val computedOpening = MoneyUtils.roundMoney2(
                if (settings.isSpendingDeductedFromSalary) {
                    baseOpening + priorEarnedSalary + priorDeposits - priorSpendings - priorDraws - cappedPriorAbsence
                } else {
                    baseOpening + priorEarnedSalary + priorDeposits - priorDraws - cappedPriorAbsence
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
        var absenceHoursTotal = 0.0
        var absenceDaysEquivalent = 0.0
        var absenceDeduction = 0.0
        var todayAbsenceDeduction = 0.0
        var periodShiftAbsenceCount = 0
        var periodTotalScheduledShifts = 0
        var periodShiftSpendingShareTotal = 0.0
        var periodExternalShiftSpendingTotal = 0.0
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
            val isUnpaidRestDay = !payRestDay && weeklySchedules.isNotEmpty() &&
                WorkScheduleResolver.resolveForDay(dayMidnight, weeklySchedules).isHoliday
            val isWorkDay = !isPieceMode && !inLeave && !isUnpaidRestDay && dayMidnight >= effectiveWorkStart &&
                    dayMidnight <= todayMidnight &&
                    (effectiveWorkStop == null || dayMidnight <= effectiveWorkStop)
            if (isWorkDay) {
                workedDaysInPeriod++
                if (isTodayDay) {
                    todayPendingEarnedInPeriod += dayDailyWage
                } else {
                    totalEarnedSalaryInPeriod += dayDailyWage
                    if (workShifts.isNotEmpty()) {
                        periodTotalScheduledShifts += ShiftCalculator.activeShiftsForDay(dayMidnight, workShifts).size
                    }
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
                    "PIECE_WORK" -> {
                        if (isTodayDay) {
                            todayPendingEarnedInPeriod += tx.amount
                        } else {
                            totalEarnedSalaryInPeriod += tx.amount
                        }
                        totalPiecesInPeriod += tx.pieceQuantity
                        pieceWorkDaysSet.add(dayMidnight)
                    }
                    "ABSENCE" -> if (!isPieceMode && !inLeave && !isUnpaidRestDay) {
                        val snap = shiftSnapshots[tx.clientUuid]
                        if (snap != null) {
                            absenceHoursTotal += snap.shiftHours
                            absenceDaysEquivalent += snap.dayFraction
                            if (isTodayDay) {
                                todayAbsenceDeduction += snap.salaryDeductionAmount
                            } else {
                                periodShiftAbsenceCount++
                                absenceDeduction += snap.salaryDeductionAmount
                                periodShiftSpendingShareTotal += snap.shiftSpendingAmount
                                periodExternalShiftSpendingTotal += snap.externalSpendingCharge
                            }
                        } else {
                            // V-023 + V-025: Deduct full day's rate effective on the absence date, regardless of snapshot/schedule/hours.
                            absenceDaysEquivalent += 1.0
                            if (isTodayDay) {
                                todayAbsenceDeduction += dayDailyWage
                            } else {
                                absenceDeduction += dayDailyWage
                            }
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
        absenceDeduction = if (isPieceMode) 0.0 else minOf(MoneyUtils.roundMoney2(absenceDeduction), totalEarnedSalaryInPeriod)

        val totalPiecesDisplay = fmtQty(totalPiecesInPeriod)

        val absenceDaysCount = absenceDaysEquivalent
        val hasOpeningOrSettlementTxPeriod = periodTransactions.any { it.type == "OPENING_BALANCE" || it.type == "SETTLEMENT" }
        val openingCreditToAdd = if (reportOpeningBalance > 0.0 && !hasOpeningOrSettlementTxPeriod) reportOpeningBalance else 0.0
        val openingDebtToAdd = if (reportOpeningBalance < -0.001 && !hasOpeningOrSettlementTxPeriod) kotlin.math.abs(reportOpeningBalance) else 0.0
        val totalPeriodEntitlements = MoneyUtils.roundMoney2(totalEarnedSalaryInPeriod + periodDeposits + openingCreditToAdd)
        val totalPeriodDrawsWithOpening = MoneyUtils.roundMoney2(periodDraws + openingDebtToAdd)
        val finalNetBalance = MoneyUtils.roundMoney2(
            if (settings.isSpendingDeductedFromSalary) {
                reportOpeningBalance + totalEarnedSalaryInPeriod + periodDeposits - periodSpendings - periodDraws - absenceDeduction
            } else {
                reportOpeningBalance + totalEarnedSalaryInPeriod + periodDeposits - periodDraws - absenceDeduction
            }
        )
        val isSummaryOnly = balanceDisplayMode == "SUMMARY_ONLY"

        val empName = if (settings.employeeName.isBlank()) "العامل" else settings.employeeName.trim()
        val empNameHtml = escapeHtml(empName)

        val runningHeaderText = escapeCssString("$empName — $periodLabel")
        val watermarkHtml = if (isFreeTier) {
            """<div class="watermark">تطبيق حساب العامل الذكي</div>"""
        } else ""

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
                            size: A4 portrait;
                            margin: 14mm 10mm 14mm 10mm;
                            @top-right {
                                content: "$runningHeaderText";
                                font-family: 'IBM Plex Sans Arabic', 'Segoe UI', Tahoma, Arial, sans-serif;
                                font-size: 8pt;
                                color: #68757F;
                            }
                            @bottom-left {
                                content: "صفحة " counter(page) " من " counter(pages);
                                font-family: 'IBM Plex Sans Arabic', 'Segoe UI', Tahoma, Arial, sans-serif;
                                font-size: 8pt;
                                color: #68757F;
                            }
                            @bottom-right {
                                content: "فريق تطبيق حساب العامل الذكي";
                                font-family: 'IBM Plex Sans Arabic', 'Segoe UI', Tahoma, Arial, sans-serif;
                                font-size: 8pt;
                                color: #68757F;
                            }
                        }
                        body {
                            font-family: 'IBM Plex Sans Arabic', 'Segoe UI', Tahoma, Arial, sans-serif;
                            color: #0E1720;
                            background-color: #ffffff;
                            margin: 0;
                            padding: 4px;
                            direction: rtl;
                            font-size: 10px;
                            line-height: 1.25;
                        }
                        .watermark {
                            position: fixed;
                            top: 42%;
                            left: 0;
                            right: 0;
                            text-align: center;
                            font-size: 38pt;
                            font-weight: bold;
                            color: rgba(14, 159, 110, 0.08);
                            transform: rotate(-28deg);
                            pointer-events: none;
                            z-index: 0;
                        }
                        .num-cell {
                            direction: ltr;
                            unicode-bidi: isolate;
                            font-variant-numeric: tabular-nums;
                            font-size: 8.5pt;
                            white-space: nowrap;
                            display: inline-block;
                            max-width: 100%;
                            overflow: hidden;
                            text-overflow: clip;
                        }
                        .currency-note {
                            font-size: 8.5pt;
                            color: #475569;
                            text-align: right;
                            margin: 2px 0 4px 0;
                            font-weight: bold;
                        }
                        .account-badge {
                            display: inline-block;
                            background-color: #E6F7F0;
                            color: #0B7C56;
                            border: 1px solid #0E9F6E;
                            border-radius: 4px;
                            padding: 1px 6px;
                            font-size: 8pt;
                            font-weight: bold;
                            margin-left: 6px;
                        }
                        .note-ref {
                            color: #0B7C56;
                            font-weight: bold;
                            font-size: 7.5pt;
                        }
                        .header-container {
                            border-bottom: 2px solid #0E9F6E;
                            padding-bottom: 6px;
                            margin-bottom: 8px;
                            display: flex;
                            justify-content: space-between;
                            align-items: center;
                            break-inside: avoid;
                            page-break-inside: avoid;
                        }
                        .app-title {
                            font-size: 16px;
                            font-weight: bold;
                            color: #0E9F6E;
                            margin: 0;
                        }
                        .report-subtitle {
                            font-size: 10px;
                            color: #68757F;
                            margin: 2px 0 0 0;
                        }
                        .employee-card {
                            background-color: #F4F7F5;
                            border: 1px solid #E1E7E3;
                            border-radius: 6px;
                            padding: 6px 10px;
                            margin-bottom: 8px;
                            break-inside: avoid;
                            page-break-inside: avoid;
                        }
                        .employee-name {
                            font-size: 14px;
                            font-weight: bold;
                            color: #0E1720;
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
                            border: 1px solid #E1E7E3;
                            text-align: center;
                        }
                        .meta-label {
                            color: #68757F;
                            display: block;
                            font-size: 8.5px;
                            margin-bottom: 1px;
                        }
                        .meta-value {
                            color: #0E1720;
                            font-weight: bold;
                        }

                        /* Accounting Calculation Summary Box */
                        .summary-box {
                            background-color: #F4F7F5;
                            border: 1.5px solid #0E9F6E;
                            border-radius: 6px;
                            padding: 6px 10px;
                            margin-bottom: 8px;
                            font-size: 10px;
                            break-inside: avoid;
                            page-break-inside: avoid;
                        }
                        .summary-title {
                            font-size: 11px;
                            font-weight: bold;
                            color: #0B7C56;
                            margin-bottom: 4px;
                            border-bottom: 1px solid #E1E7E3;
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
                            border: 1px solid #E1E7E3;
                            text-align: center;
                        }
                        .step-final-row {
                            background-color: #0E9F6E;
                            color: #ffffff;
                            padding: 5px 8px;
                            border-radius: 5px;
                            font-weight: bold;
                            font-size: 11px;
                            display: flex;
                            justify-content: space-between;
                            margin-top: 3px;
                        }

                        /* Compact Accounting Table — fixed single-line rows (05c) */
                        table {
                            width: 100%;
                            border-collapse: collapse;
                            table-layout: fixed;
                            margin-bottom: 10px;
                            font-size: 8.5pt;
                            page-break-inside: auto;
                            position: relative;
                            z-index: 1;
                        }
                        thead {
                            display: table-header-group;
                        }
                        tr {
                            break-inside: avoid;
                            page-break-inside: avoid;
                            page-break-after: auto;
                            height: 22px;
                        }
                        th {
                            padding: 5px 3px;
                            font-size: 8.5pt;
                            font-weight: bold;
                            text-align: center;
                            border: 1px solid #22303F;
                            background-color: #0E1720;
                            color: #ffffff;
                            white-space: nowrap;
                            overflow: hidden;
                            text-overflow: ellipsis;
                        }
                        td {
                            padding: 2px 3px;
                            border: 1px solid #E1E7E3;
                            font-size: 8.2pt;
                            text-align: center;
                            vertical-align: middle;
                            white-space: nowrap;
                            overflow: hidden;
                            text-overflow: ellipsis;
                            height: 22px;
                            max-height: 22px;
                            line-height: 1.2;
                        }
                        tr:nth-child(even) {
                            background-color: #F4F7F5;
                        }

                        /* Dedicated End-of-Month Summary Page (05d) */
                        .month-close-page {
                            page-break-before: always;
                            break-inside: avoid;
                            page-break-inside: avoid;
                            padding: 24px 22px;
                            border: 1.5px solid #0E9F6E;
                            border-radius: 10px;
                            background-color: #ffffff;
                            margin-top: 14px;
                            position: relative;
                            z-index: 1;
                        }
                        .month-close-title {
                            font-size: 18px;
                            font-weight: bold;
                            color: #0E1720;
                            margin: 0 0 4px 0;
                        }
                        .month-close-subtitle {
                            font-size: 10.5px;
                            color: #68757F;
                            margin: 0 0 18px 0;
                        }
                        .month-close-grid {
                            display: grid;
                            grid-template-columns: repeat(5, 1fr);
                            gap: 10px;
                            margin-bottom: 18px;
                        }
                        .month-close-cell {
                            border: 1px solid #E1E7E3;
                            border-radius: 8px;
                            background-color: #F4F7F5;
                            padding: 14px 8px;
                            text-align: center;
                        }
                        .month-close-cell-label {
                            display: block;
                            font-size: 9px;
                            color: #68757F;
                            margin-bottom: 6px;
                        }
                        .month-close-cell-value {
                            display: block;
                            font-size: 11.5pt;
                            font-weight: bold;
                            color: #0E1720;
                            white-space: nowrap;
                            direction: ltr;
                            unicode-bidi: isolate;
                            font-variant-numeric: tabular-nums;
                        }
                        .month-close-empty {
                            border: 1px dashed #CBD5E1;
                            border-radius: 8px;
                            background-color: #F8FAFC;
                            padding: 28px 14px;
                            text-align: center;
                            color: #64748B;
                            font-size: 12pt;
                            font-weight: bold;
                            margin-bottom: 18px;
                        }

                        /* Dedicated Appendix Page for Long Notes */
                        .appendix-page {
                            page-break-before: always;
                            break-inside: avoid;
                            page-break-inside: avoid;
                            padding: 20px 18px;
                            border: 1.5px solid #22303F;
                            border-radius: 10px;
                            background-color: #ffffff;
                            margin-top: 14px;
                            position: relative;
                            z-index: 1;
                        }
                        .appendix-title {
                            font-size: 15pt;
                            font-weight: bold;
                            color: #0E1720;
                            margin: 0 0 4px 0;
                        }
                        .appendix-item {
                            border-bottom: 1px solid #E1E7E3;
                            padding: 8px 4px;
                            font-size: 9.5pt;
                            line-height: 1.45;
                            white-space: normal;
                            word-wrap: break-word;
                        }

                        /* Footer signature */
                        .footer-container {
                            margin-top: 15px;
                            display: flex;
                            justify-content: space-between;
                            align-items: center;
                            font-size: 9.5px;
                            color: #68757F;
                            border-top: 1px solid #E1E7E3;
                            padding-top: 6px;
                            break-inside: avoid;
                            page-break-inside: avoid;
                        }

                        @media print {
                            body {
                                margin: 0;
                                -webkit-print-color-adjust: exact;
                                print-color-adjust: exact;
                            }
                        }
                    </style>
                </head>
                <body>
                    $watermarkHtml
                    ${
                        if (companyName.isNotBlank()) {
                            val resolvedAddr = companyAddress.trim()
                            val resolvedPhone = companyPhone.trim()
                            val fallbackContact = if (resolvedAddr.isBlank() && resolvedPhone.isBlank()) companyContact.trim() else ""
                            """
                            <div style="border-bottom: 2.5px solid #059669; padding-bottom: 10px; margin-bottom: 10px; page-break-inside: avoid;">
                                <div style="text-align: center; margin-bottom: 6px;">
                                    <div style="font-size: 21px; font-weight: 800; color: #065f46; letter-spacing: 0.2px; line-height: 1.25;">${escapeHtml(companyName.trim())}</div>
                                    ${if (fallbackContact.isNotBlank()) """<div style="font-size: 10.5px; color: #475569; margin-top: 2px;">${escapeHtml(fallbackContact)}</div>""" else ""}
                                </div>
                                <div style="display: flex; justify-content: space-between; align-items: flex-end; gap: 12px; font-size: 10px; color: #334155;">
                                    <div style="text-align: right; max-width: 55%;">
                                        ${if (resolvedAddr.isNotBlank()) """<div style="margin-bottom: 2px;">📍 <strong>العنوان:</strong> ${escapeHtml(resolvedAddr)}</div>""" else ""}
                                        ${if (resolvedPhone.isNotBlank()) """<div>📞 <strong>الهاتف:</strong> <span dir="ltr" style="unicode-bidi: isolate; font-weight: bold;">${escapeHtml(resolvedPhone)}</span></div>""" else ""}
                                    </div>
                                    <div style="text-align: left;">
                                        <div style="font-size: 13px; font-weight: bold; color: #059669;">$typeFilterTitle</div>
                                        <div style="font-size: 9.5px; color: #475569;">الفترة: ($periodLabel)</div>
                                        <div style="font-size: 9px; color: #64748b;">تاريخ الطباعة: $printDateOnly</div>
                                        ${if (!isFreeTier) """<div style="font-size: 8.5px; color: #0B7C56; font-weight: bold;">نسخة الكشف: #$reportVersion</div>""" else ""}
                                    </div>
                                </div>
                            </div>
                            """.trimIndent()
                        } else {
                            """
                            <div class="header-container">
                                <div>
                                    <h1 class="app-title">$typeFilterTitle</h1>
                                    <p class="report-subtitle">مستند مالي محدد للفترة: ($periodLabel)</p>
                                </div>
                                <div style="text-align: left; font-size: 9.5px; color: #64748b;">
                                    <div>تاريخ الطباعة: $printDateOnly</div>
                                    ${if (!isFreeTier) """<div style="font-size: 8.5px; color: #0B7C56; font-weight: bold;">نسخة الكشف: #$reportVersion</div>""" else ""}
                                </div>
                            </div>
                            """.trimIndent()
                        }
                    }

                    <div class="employee-card">
                        <div class="employee-name"><span class="account-badge">$accountTypeLabel</span>الموظف: $empNameHtml</div>
                        <div class="meta-grid">
                            ${if (settings.employeeNumber >= EmployeeRegistryManager.FIRST_EMPLOYEE_NUMBER) """
                            <div class="meta-item">
                                <span class="meta-label">الرقم الوظيفي</span>
                                <span class="meta-value" style="color: #059669;">#${settings.employeeNumber}</span>
                            </div>
                            """ else ""}
                            ${if (settings.contactPhone.isNotBlank()) """
                            <div class="meta-item">
                                <span class="meta-label">رقم الهاتف</span>
                                <span class="meta-value" dir="ltr" style="unicode-bidi: isolate;">${escapeHtml(settings.contactPhone.trim())}</span>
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
                                <span class="meta-value">${fmtQty(totalPiecesInPeriod)} قطعة ($workedDaysInPeriod يوم مسجل)</span>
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

                val absenceDaysHoursLabel = formatAbsenceDaysHours(absenceDaysCount, defaultHoursPerDay)
                val absenceSummaryBlock = if (!isPieceMode) """
                            <div class="step-item" style="flex: 1; min-width: 75px;">
                                <span style="color: #64748b; display: block; font-size: 8.5px;">خصم الغياب ($absenceDaysHoursLabel) (-)</span>
                                ${ltrSigned("-", absenceDeduction, "#b91c1c")}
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
                // Strictly reflects actual recorded timestamps (never fabricates unrecorded days)
                val topPieceBreakdownHtml = if (isPieceMode && pieceTxsForSummary.isNotEmpty()) {
                    val groupedByPiece = pieceTxsForSummary.groupBy { it.pieceName?.takeIf { n -> n.isNotBlank() } ?: "بالقطعة" }
                    val rowsHtml = buildString {
                        groupedByPiece.forEach { (pName, items) ->
                            val sumQty = items.sumOf { it.pieceQuantity }
                            val sumAmt = items.sumOf { it.amount }
                            val unitPriceVal = items.lastOrNull()?.pieceUnitPrice ?: 0.0
                            val qtyDisp = fmtQty(sumQty)
                            val unitDisp = if (unitPriceVal > 0.0) "${fmtInt(unitPriceVal)} $currencyHtml" else "-"
                            val distinctDays = items.map { SalaryCalculationEngine.startOfDayMs(it.timestamp) }.sorted().distinct()
                            val datesDesc = if (distinctDays.size > 1) {
                                val firstStr = startSdf.format(Date(distinctDays.first()))
                                val lastStr = startSdf.format(Date(distinctDays.last()))
                                "${distinctDays.size} أيام مسجلة ($firstStr - $lastStr)"
                            } else if (distinctDays.size == 1) {
                                val singleStr = startSdf.format(Date(distinctDays.first()))
                                "تاريخ القيد: $singleStr (المدة غير مسجلة)"
                            } else {
                                "غير مسجل"
                            }
                            append("""
                                <tr>
                                    <td style="text-align: right; padding: 3px 6px; font-weight: bold; color: #0f172a;">${escapeHtml(pName)}</td>
                                    <td style="font-weight: bold; color: #059669; padding: 3px;">$qtyDisp قطعة</td>
                                    <td style="padding: 3px; font-size: 8px; color: #334155;">$datesDesc</td>
                                    <td style="padding: 3px;">$unitDisp</td>
                                    <td style="font-weight: bold; color: #047857; padding: 3px;">+${fmtInt(sumAmt)} $currencyHtml</td>
                                </tr>
                            """.trimIndent())
                        }
                    }
                    val totalPieceEarnedSum = pieceTxsForSummary.sumOf { it.amount }
                    val hasSingleEntryRecord = groupedByPiece.values.any { list ->
                        list.map { SalaryCalculationEngine.startOfDayMs(it.timestamp) }.distinct().size == 1 && list.any { it.pieceQuantity > 1.0 }
                    }
                    val durationHonestyNote = if (hasSingleEntryRecord) {
                        """<div style="font-size: 8px; color: #64748b; margin-top: 3px;">ملاحظة: تعكس التواريخ أعلاه تاريخ إدخال كل سجل فعلياً في النظام. إذا أُنجزت دفعة خلال عدة أيام وسُجلت بقيد واحد، فلا يتم افتراض أو توزيع أيام غير مسجلة.</div>"""
                    } else ""
                    """
                        <div style="margin-top: 6px; background: #ffffff; border: 1px solid #a7f3d0; border-radius: 5px; padding: 5px 8px;">
                            <div style="font-weight: bold; font-size: 9.5px; color: #065f46; margin-bottom: 4px;">
                                🧵 تفاصيل الإنتاج حسب نوع القطعة (${groupedByPiece.size} أصناف):
                            </div>
                            <table style="width: 100%; margin-bottom: 2px; font-size: 8.8px;">
                                <thead>
                                    <tr>
                                        <th style="width: 24%; background-color: #065f46; color: #ffffff; padding: 3px;">نوع القطعة</th>
                                        <th style="width: 17%; background-color: #047857; color: #ffffff; padding: 3px;">عدد القطع</th>
                                        <th style="width: 25%; background-color: #155e75; color: #ffffff; padding: 3px;">الأيام / التواريخ المسجلة</th>
                                        <th style="width: 14%; background-color: #0f766e; color: #ffffff; padding: 3px;">سعر القطعة</th>
                                        <th style="width: 20%; background-color: #059669; color: #ffffff; padding: 3px;">المستحق (+)</th>
                                    </tr>
                                </thead>
                                <tbody>
                                    $rowsHtml
                                    <tr style="background-color: #ecfdf5; border-top: 1.5px solid #059669; font-weight: bold;">
                                        <td style="text-align: right; padding: 3px 6px; color: #065f46;">📌 الإجمالي الكلي للقطع:</td>
                                        <td style="color: #059669; padding: 3px;">$totalPiecesDisplay قطعة</td>
                                        <td style="padding: 3px; font-size: 8px; color: #334155;">$workedDaysInPeriod يوم مسجل</td>
                                        <td style="padding: 3px;">-</td>
                                        <td style="color: #047857; padding: 3px;">+${fmtInt(totalPieceEarnedSum)} $currencyHtml</td>
                                    </tr>
                                </tbody>
                            </table>
                            $durationHonestyNote
                        </div>
                    """.trimIndent()
                } else ""

                val spendingLabel = if (settings.isSpendingDeductedFromSalary) {
                    "إجمالي الصرفيات (-)"
                } else {
                    "إجمالي الصرفيات (غير مخصومة)"
                }
                val spendingDisplayPrefix = if (settings.isSpendingDeductedFromSalary) "-" else ""

                val spendingModeLabel = if (settings.isSpendingDeductedFromSalary) {
                    "الصرفة من داخل الراتب (تُخصم من صافي الراتب)"
                } else {
                    "الصرفة من خارج الراتب (حساب مستقل عن الراتب)"
                }
                val shiftBreakdownBlock = if (periodShiftAbsenceCount > 0 || shiftSnapshots.values.any { it.dayMidnightMs in effectiveStartMs..effectiveEndMs }) {
                    val attendedShiftsCount = maxOf(0, periodTotalScheduledShifts - periodShiftAbsenceCount)
                    val attendanceCell = if (periodTotalScheduledShifts > 0) {
                        """
                            <div class="step-item" style="flex: 1; min-width: 90px; border-color: #bfdbfe;">
                                <span style="color: #64748b; display: block; font-size: 8.5px;">الورديات الحاضرة / الغائبة</span>
                                <span style="font-weight: bold; color: #1e40af;">$attendedShiftsCount حضور • $periodShiftAbsenceCount غياب</span>
                            </div>
                        """.trimIndent()
                    } else {
                        """
                            <div class="step-item" style="flex: 1; min-width: 90px; border-color: #bfdbfe;">
                                <span style="color: #64748b; display: block; font-size: 8.5px;">عدد الورديات الغائبة</span>
                                <span style="font-weight: bold; color: #b91c1c;">$periodShiftAbsenceCount وردية</span>
                            </div>
                        """.trimIndent()
                    }
                    val externalSpendingCell = if (!settings.isSpendingDeductedFromSalary || periodExternalShiftSpendingTotal > 0.001) {
                        """
                            <div class="step-item" style="flex: 1; min-width: 95px; border-color: #fde68a; background-color: #fffbeb;">
                                <span style="color: #92400e; display: block; font-size: 8.5px;">صرفة مستقلة محمّلة (خارج الراتب)</span>
                                <span style="font-weight: bold; color: #b45309;">${fmtInt(periodExternalShiftSpendingTotal)} $currencyHtml</span>
                            </div>
                        """.trimIndent()
                    } else ""
                    """
                        <div style="margin-top: 6px; background: #ffffff; border: 1px solid #93c5fd; border-radius: 5px; padding: 5px 8px;">
                            <div style="font-weight: bold; font-size: 9.5px; color: #1e3a8a; margin-bottom: 4px;">
                                🕒 ملخص الورديات والصرفة — $spendingModeLabel
                            </div>
                            <div style="display: flex; flex-wrap: wrap; gap: 6px;">
                                $attendanceCell
                                <div class="step-item" style="flex: 1; min-width: 90px; border-color: #fecaca;">
                                    <span style="color: #64748b; display: block; font-size: 8.5px;">إجمالي خصم غياب الورديات (-)</span>
                                    <span style="font-weight: bold; color: #b91c1c;">-${fmtInt(absenceDeduction)} $currencyHtml</span>
                                </div>
                                <div class="step-item" style="flex: 1; min-width: 90px; border-color: #bfdbfe;">
                                    <span style="color: #64748b; display: block; font-size: 8.5px;">حصة الصرفة للورديات الغائبة</span>
                                    <span style="font-weight: bold; color: #1d4ed8;">${fmtInt(periodShiftSpendingShareTotal)} $currencyHtml</span>
                                </div>
                                <div class="step-item" style="flex: 1; min-width: 90px; border-color: #a7f3d0;">
                                    <span style="color: #64748b; display: block; font-size: 8.5px;">الصرفة المستلمة فعلياً</span>
                                    <span style="font-weight: bold; color: #047857;">${fmtInt(periodSpendings)} $currencyHtml</span>
                                </div>
                                $externalSpendingCell
                            </div>
                        </div>
                    """.trimIndent()
                } else ""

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
                        $shiftBreakdownBlock
                        $topPieceBreakdownHtml
                        <div class="step-final-row" style="background-color: $finalRowBg; color: #ffffff; padding: 6px 10px; border-radius: 5px; font-weight: bold; font-size: 11px; display: flex; justify-content: flex-start; align-items: center; gap: 10px; margin-top: 5px;">
                            <span style="background-color: rgba(255,255,255,0.22); padding: 2px 10px; border-radius: 4px; font-size: 13px; white-space: nowrap;">$finalRowAmount</span>
                            <span>$finalRowTitle</span>
                        </div>
                    </div>
                """.trimIndent())
            }

            append("""<div class="currency-note">$currencyHeaderLine</div>""")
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
                val earnedCell = if (isCredit) ltrSigned("+", reportOpeningBalance, "#047857") else "-"
                val drawCell = if (!isCredit) ltrSigned("-", reportOpeningBalance, "#b45309") else "-"
                val absenceOpeningCell = if (!isPieceMode) "<td>-</td>" else ""
                append("""
                    <tr style="background-color: #f1f5f9; font-weight: bold;">
                        <td style="text-align: center;">${formatBalanceHtml(runningBalance, currency, balanceDisplayMode, includeCurrency = false)}</td>
                        <td>$earnedCell</td>
                        $absenceOpeningCell
                        <td>$drawCell</td>
                        <td>-</td>
                        <td style="text-align: right; padding-right: 6px;">$note</td>
                        <td>$reportStartDateStr</td>
                    </tr>
                """.trimIndent())
            }

            val itemSdf = SimpleDateFormat("dd/MM/yyyy", Locale.US)
            val monthKeySdf = SimpleDateFormat("MM/yyyy", Locale.US)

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
                            """<td>${ltrSigned("-", sMonthAbsences, "#b91c1c", bold = false)}</td>"""
                        } else ""
                        val noteDesc = if (isPieceMode) {
                            val pDisp = fmtQty(sMonthPieces)
                            val typeDetails = if (sMonthPieceByType.isNotEmpty()) {
                                val joined = sMonthPieceByType.entries.joinToString(" • ") { (name, q) -> "${escapeHtml(name)}: ${fmtQty(q)} قطعة" }
                                """<div style="font-size: 8.5px; color: #047857; font-weight: normal; margin-top: 2px;">الأصناف: $joined</div>"""
                            } else ""
                            """<div>إنتاج شهر $sMonthKey ($effectiveDays يوم • إجمالي $pDisp قطعة)</div>$typeDetails"""
                        } else {
                            "إجمالي عمل شهر $sMonthKey ($effectiveDays يوم)"
                        }
                        append("""
                            <tr>
                                <td style="text-align: center;">${formatBalanceHtml(runningBalance, currency, "AFTER_EACH_TX", includeCurrency = false)}</td>
                                <td>${ltrSigned("+", sMonthEarned, "#047857")}</td>
                                $absSummaryCell
                                <td>${ltrSigned("-", sMonthDraws, "#b45309", bold = false)}</td>
                                <td>${ltrSigned("-", sMonthSpendings, "#1d4ed8", bold = false)}</td>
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
                    val isUnpaidRestDay = !payRestDay && weeklySchedules.isNotEmpty() &&
                        WorkScheduleResolver.resolveForDay(dayMidnight, weeklySchedules).isHoliday
                    val isWorkDay = !isPieceMode && !inLeave && !isUnpaidRestDay && dayMidnight >= effectiveWorkStart &&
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
                            "ABSENCE" -> if (!isPieceMode && !inLeave && !isUnpaidRestDay) {
                                val snap = shiftSnapshots[tx.clientUuid]
                                val absDed = snap?.salaryDeductionAmount ?: dayDailyWage
                                if (matchesFilter && !isTodaySumRow) sMonthAbsences += absDed
                                if (!isTodaySumRow) runningBalance -= absDed
                            }
                            "PIECE_WORK" -> {
                                if (matchesFilter) {
                                    if (!isTodaySumRow) sMonthEarned += tx.amount
                                    sMonthPieces += tx.pieceQuantity
                                    val pNameKey = tx.pieceName?.takeIf { it.isNotBlank() } ?: "بالقطعة"
                                    sMonthPieceByType[pNameKey] = (sMonthPieceByType[pNameKey] ?: 0.0) + tx.pieceQuantity
                                    sMonthPieceDays.add(dayMidnight)
                                }
                                if (!isTodaySumRow) runningBalance += tx.amount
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
                                """<td>${ltrSigned("-", monthAbsences, "#b91c1c")}</td>"""
                            } else ""
                            val monthTitleHtml = if (isPieceMode) {
                                val mpDisp = fmtQty(monthPieces)
                                val typeDetails = if (monthPieceByType.isNotEmpty()) {
                                    val joined = monthPieceByType.entries.joinToString(" • ") { (name, q) -> "${escapeHtml(name)}: ${fmtQty(q)} قطعة" }
                                    """<div style="font-size: 8.5px; color: #047857; font-weight: normal;">إجمالي $mpDisp قطعة ($joined)</div>"""
                                } else ""
                                """<div>ملخص نهاية شهر ($currentMonthKey):</div>$typeDetails"""
                            } else {
                                "ملخص نهاية شهر ($currentMonthKey):"
                            }
                            // Monthly Subtotal Summary Row
                            append("""
                                <tr style="background-color: #f0fdf4; border-top: 1.5px solid #059669; border-bottom: 1.5px solid #059669; font-weight: bold;">
                                    <td style="text-align: center;">${formatBalanceHtml(runningBalance, currency, "AFTER_EACH_TX", includeCurrency = false)}</td>
                                    <td>${ltrSigned("+", monthEarned, "#047857")}</td>
                                    $monthFifthCell
                                    <td>${ltrSigned("-", monthDraws, "#b45309")}</td>
                                    <td>${ltrSigned("-", monthSpendings, "#1d4ed8")}</td>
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
                    val isUnpaidRestDay = !payRestDay && weeklySchedules.isNotEmpty() &&
                        WorkScheduleResolver.resolveForDay(dayMidnight, weeklySchedules).isHoliday
                    val isWorkDay = !isPieceMode && !inLeave && !isUnpaidRestDay && dayMidnight >= effectiveWorkStart &&
                            dayMidnight <= todayMidnight &&
                            (effectiveWorkStop == null || dayMidnight <= effectiveWorkStop)

                    if (dayTxList.isEmpty()) {
                        if (isWorkDay) {
                            if (isTodayPendingDay) {
                                append("""
                                    <tr style="background-color: #fffbeb;">
                                        <td style="text-align: center;">${formatBalanceHtml(runningBalance, currency, balanceDisplayMode, includeCurrency = false)}</td>
                                        <td>${ltrSigned("", dayDailyWage, "#b45309")}</td>
                                        <td>-</td>
                                        <td>-</td>
                                        <td>-</td>
                                        <td style="text-align: right; padding-right: 6px; color: #92400e;">أجر عمل اليوم (معلّق)</td>
                                        <td>$formattedDate</td>
                                    </tr>
                                """.trimIndent())
                            } else {
                                // Work day with no special deductions -> standard daily wage earned
                                runningBalance += dayDailyWage
                                monthEarned += dayDailyWage

                                append("""
                                    <tr>
                                        <td style="text-align: center;">${formatBalanceHtml(runningBalance, currency, balanceDisplayMode, includeCurrency = false)}</td>
                                        <td>${ltrSigned("+", dayDailyWage, "#047857")}</td>
                                        <td>-</td>
                                        <td>-</td>
                                        <td>-</td>
                                        <td style="text-align: right; padding-right: 6px; color: #334155;">أجر عمل يومي مستحق</td>
                                        <td>$formattedDate</td>
                                    </tr>
                                """.trimIndent())
                            }
                        }
                    } else {
                        var dailyWageCredited = false
                        for (tx in dayTxList) {
                            val rawNoteText = tx.voiceText?.takeIf { it.isNotBlank() } ?: ""
                            val typeAr = when (tx.type) {
                                "SPENDING" -> "صرفة"
                                "DRAW" -> "سحبية"
                                "ABSENCE" -> "غياب"
                                "DEPOSIT" -> "إيداع"
                                "PIECE_WORK" -> "إنتاج قطعة"
                                "SETTLEMENT" -> "تصفية"
                                "OPENING_BALANCE" -> "رصيد افتتاحي"
                                else -> "عملية"
                            }
                            val noteText = truncateNoteWithAppendix(formattedDate, typeAr, rawNoteText)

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
                                        earnedCell = ltrSigned("+", tx.amount, "#047857")
                                    } else {
                                        drawCell = ltrSigned("-", tx.amount, "#b45309")
                                    }
                                    runningBalance = tx.amount
                                }
                                "SETTLEMENT" -> {
                                    val isCredit = tx.amount >= 0
                                    noteLabel = if (noteText.isNotBlank()) noteText else if (isCredit) "تصفية وإقفال حساب وتدوير رصيد دائن (له)" else "تصفية وإقفال حساب وتدوير رصيد مدين (عليه)"
                                    if (isCredit) {
                                        earnedCell = ltrSigned("+", tx.amount, "#6b21a8")
                                    } else {
                                        drawCell = ltrSigned("-", tx.amount, "#b45309")
                                    }
                                    runningBalance = tx.amount
                                    dailyWageCredited = true
                                }
                                "DEPOSIT" -> {
                                    noteLabel = if (inLeave) {
                                        "أثناء الإجازة: " + (if (noteText.isNotBlank()) noteText else "إيداع / دفعة للحساب")
                                    } else {
                                        if (noteText.isNotBlank()) noteText else "إيداع / دفعة للحساب"
                                    }
                                    earnedCell = ltrSigned("+", tx.amount, "#0284c7")
                                    monthEarned += tx.amount
                                    runningBalance += tx.amount
                                }
                                "SPENDING" -> {
                                    noteLabel = if (inLeave) {
                                        "صرفة أثناء الإجازة: " + (if (noteText.isNotBlank()) noteText else "صرفة يومية")
                                    } else {
                                        if (noteText.isNotBlank()) noteText else "صرفة يومية"
                                    }
                                    spendingCell = ltrSigned("-", tx.amount, "#1d4ed8")
                                    monthSpendings += tx.amount
                                    val spendingImpact = if (settings.isSpendingDeductedFromSalary) tx.amount else 0.0

                                    if (!dailyWageCredited && isWorkDay && !isTodayPendingDay) {
                                        runningBalance += (dayDailyWage - spendingImpact)
                                        monthEarned += dayDailyWage
                                        earnedCell = ltrSigned("+", dayDailyWage, "#047857")
                                        dailyWageCredited = true
                                    } else {
                                        runningBalance -= spendingImpact
                                    }
                                }
                                "DRAW" -> {
                                    noteLabel = if (inLeave) {
                                        "سحبية أثناء الإجازة: " + (if (noteText.isNotBlank()) noteText else "سحبية / سلفة")
                                    } else {
                                        if (noteText.isNotBlank()) noteText else "سحبية / سلفة"
                                    }
                                    drawCell = ltrSigned("-", tx.amount, "#b45309")
                                    monthDraws += tx.amount

                                    if (!dailyWageCredited && isWorkDay && !isTodayPendingDay) {
                                        runningBalance += (dayDailyWage - tx.amount)
                                        monthEarned += dayDailyWage
                                        earnedCell = ltrSigned("+", dayDailyWage, "#047857")
                                        dailyWageCredited = true
                                    } else {
                                        runningBalance -= tx.amount
                                    }
                                }
                                "ABSENCE" -> if (!isPieceMode && !inLeave && !isUnpaidRestDay) {
                                    val snap = shiftSnapshots[tx.clientUuid]
                                    if (snap != null) {
                                        val absDed = snap.salaryDeductionAmount
                                        val spendingModePlain = when {
                                            !snap.withSpending -> "بدون صرفة (خصم الراتب فقط)"
                                            !snap.isSpendingDeductedFromSalary -> "مع الصرفة خارج الراتب: ${fmtInt(snap.externalSpendingCharge)} (حساب مستقل)"
                                            else -> "مع الصرفة داخل الراتب (حصة الصرفة: ${fmtInt(snap.shiftSpendingAmount)} — لا تُسجل كمستلمة)"
                                        }
                                        val fullShiftNote = "غياب وردية ${snap.shiftName} (${snap.startTime}-${snap.endTime} • ${ShiftCalculator.formatHours(snap.shiftHours)} س) — $spendingModePlain" +
                                            if (rawNoteText.isNotBlank()) " — $rawNoteText" else ""
                                        noteLabel = truncateNoteWithAppendix(formattedDate, "غياب", fullShiftNote)
                                        if (isTodayPendingDay) {
                                            absenceCell = ltrSigned("-", absDed, "#b45309")
                                        } else {
                                            absenceCell = ltrSigned("-", absDed, "#b91c1c")
                                            monthAbsences += absDed
                                            if (!dailyWageCredited && isWorkDay) {
                                                runningBalance += (dayDailyWage - absDed)
                                                monthEarned += dayDailyWage
                                                earnedCell = ltrSigned("+", dayDailyWage, "#047857")
                                                dailyWageCredited = true
                                            } else {
                                                runningBalance -= absDed
                                            }
                                        }
                                    } else {
                                        // V-023 + V-025: Always deduct full day's rate effective on the absence date.
                                        val absDed = dayDailyWage
                                        val durationText = "خصم غياب (يوم كامل)"
                                        noteLabel = if (noteText.isNotBlank()) "$durationText - $noteText" else durationText
                                        if (isTodayPendingDay) {
                                            absenceCell = ltrSigned("-", absDed, "#b45309")
                                        } else {
                                            absenceCell = ltrSigned("-", absDed, "#b91c1c")
                                            monthAbsences += absDed

                                            if (!dailyWageCredited && isWorkDay) {
                                                runningBalance += (dayDailyWage - absDed)
                                                monthEarned += dayDailyWage
                                                earnedCell = ltrSigned("+", dayDailyWage, "#047857")
                                                dailyWageCredited = true
                                            } else {
                                                runningBalance -= absDed
                                            }
                                        }
                                    }
                                }
                                "PIECE_WORK" -> {
                                    val qtyDisplay = fmtQty(tx.pieceQuantity)
                                    val rawPName = tx.pieceName?.takeIf { it.isNotBlank() } ?: "بالقطعة"
                                    val fullPieceNote = "إنتاج: $rawPName ($qtyDisplay قطعة × ${fmtInt(tx.pieceUnitPrice)})" +
                                        if (rawNoteText.isNotBlank() && !rawNoteText.contains(rawPName)) " — $rawNoteText" else ""
                                    noteLabel = truncateNoteWithAppendix(formattedDate, "إنتاج قطعة", fullPieceNote)
                                    if (isTodayPendingDay) {
                                        earnedCell = ltrSigned("", tx.amount, "#b45309")
                                    } else {
                                        earnedCell = ltrSigned("+", tx.amount, "#047857")
                                        monthEarned += tx.amount
                                        runningBalance += tx.amount
                                    }
                                    monthPieces += tx.pieceQuantity
                                    monthPieceByType[rawPName] = (monthPieceByType[rawPName] ?: 0.0) + tx.pieceQuantity
                                }
                            }

                            val rowStyle = if (inLeave) "background-color: #f8fafc; border-right: 3px solid #94a3b8;" else ""
                            val absTdCell = if (!isPieceMode) "<td>$absenceCell</td>" else ""

                            append("""
                                <tr style="$rowStyle">
                                    <td style="text-align: center;">${formatBalanceHtml(runningBalance, currency, balanceDisplayMode, includeCurrency = false)}</td>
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
                                        <td style="text-align: center;">${formatBalanceHtml(runningBalance, currency, balanceDisplayMode, includeCurrency = false)}</td>
                                        <td>${ltrSigned("", dayDailyWage, "#b45309")}</td>
                                        $absDailyCell
                                        <td>-</td>
                                        <td>-</td>
                                        <td style="text-align: right; padding-right: 6px; color: #92400e;">أجر عمل اليوم (معلّق)</td>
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
                                        <td style="text-align: center;">${formatBalanceHtml(runningBalance, currency, balanceDisplayMode, includeCurrency = false)}</td>
                                        <td>${ltrSigned("+", dayDailyWage, "#047857")}</td>
                                        $absDailyCell
                                        <td>-</td>
                                        <td>-</td>
                                        <td style="text-align: right; padding-right: 6px; color: #334155;">أجر عمل يومي مستحق</td>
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
                        """<td>${ltrSigned("-", monthAbsences, "#b91c1c")}</td>"""
                    } else ""
                    val finalMonthTitleHtml = if (isPieceMode) {
                        val mpDisp = fmtQty(monthPieces)
                        val typeDetails = if (monthPieceByType.isNotEmpty()) {
                            val joined = monthPieceByType.entries.joinToString(" • ") { (name, q) -> "${escapeHtml(name)}: ${fmtQty(q)} قطعة" }
                            """<div style="font-size: 8.5px; color: #047857; font-weight: normal;">إجمالي $mpDisp قطعة ($joined)</div>"""
                        } else ""
                        """<div>ملخص نهاية شهر ($currentMonthKey):</div>$typeDetails"""
                    } else {
                        "ملخص نهاية شهر ($currentMonthKey):"
                    }
                    // Final Month Summary Row
                    append("""
                        <tr style="background-color: #f0fdf4; border-top: 1.5px solid #059669; border-bottom: 1.5px solid #059669; font-weight: bold;">
                            <td style="text-align: center;">${formatBalanceHtml(runningBalance, currency, "AFTER_EACH_TX", includeCurrency = false)}</td>
                            <td>${ltrSigned("+", monthEarned, "#047857")}</td>
                            $finalMonthFifthCell
                            <td>${ltrSigned("-", monthDraws, "#b45309")}</td>
                            <td>${ltrSigned("-", monthSpendings, "#1d4ed8")}</td>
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
                    val isUnpaidRestDay = !payRestDay && weeklySchedules.isNotEmpty() &&
                        WorkScheduleResolver.resolveForDay(dayMidnight, weeklySchedules).isHoliday
                    val dayDailyWage = SalaryCalculationEngine.resolveDailyRateForDay(dayMidnight, settings, activeHistories)
                    val isWorkDay = !isPieceMode && !inLeave && !isUnpaidRestDay && dayMidnight >= effectiveWorkStart &&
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
                            "DEPOSIT" -> runningBalance += tx.amount
                            "PIECE_WORK" -> if (!isTodayFilteredDay) runningBalance += tx.amount
                            "ABSENCE" -> if (!isPieceMode && !inLeave && !isUnpaidRestDay && !isTodayFilteredDay) {
                                val snap = shiftSnapshots[tx.clientUuid]
                                runningBalance -= (snap?.salaryDeductionAmount ?: dayDailyWage)
                            }
                            "OPENING_BALANCE", "SETTLEMENT" -> {
                                runningBalance = tx.amount
                                if (tx.type == "SETTLEMENT") dailyWageApplied = true
                            }
                        }

                        val isMatch = when (transactionTypeFilter) {
                            "SPENDING" -> tx.type == "SPENDING"
                            "DRAW" -> tx.type == "DRAW"
                            "ABSENCE" -> tx.type == "ABSENCE"
                            "DEPOSIT" -> tx.type == "DEPOSIT"
                            "PIECE_WORK" -> tx.type == "PIECE_WORK"
                            "SETTLEMENT" -> tx.type == "OPENING_BALANCE" || tx.type == "SETTLEMENT"
                            else -> true
                        }
                        if (!isMatch) continue

                        val rawNoteText = tx.voiceText?.takeIf { it.isNotBlank() } ?: ""
                        val typeAr = when (tx.type) {
                            "SPENDING" -> "صرفة"
                            "DRAW" -> "سحبية"
                            "ABSENCE" -> "غياب"
                            "DEPOSIT" -> "إيداع"
                            "PIECE_WORK" -> "إنتاج قطعة"
                            "SETTLEMENT" -> "تصفية"
                            "OPENING_BALANCE" -> "رصيد افتتاحي"
                            else -> "عملية"
                        }
                        val noteText = truncateNoteWithAppendix(formattedDate, typeAr, rawNoteText)

                        var spendingCell = "-"
                        var drawCell = "-"
                        var absenceCell = "-"
                        var earnedCell = "-"
                        var noteLabel = ""

                        when (tx.type) {
                            "SPENDING" -> {
                                noteLabel = if (noteText.isNotBlank()) noteText else "صرفة يومية"
                                spendingCell = ltrSigned("-", tx.amount, "#1d4ed8")
                            }
                            "DRAW" -> {
                                noteLabel = if (noteText.isNotBlank()) noteText else "سحبية / سلفة"
                                drawCell = ltrSigned("-", tx.amount, "#b45309")
                            }
                            "ABSENCE" -> {
                                val snap = shiftSnapshots[tx.clientUuid]
                                if (snap != null) {
                                    val spendingModePlain = when {
                                        !snap.withSpending -> "بدون صرفة (خصم الراتب فقط)"
                                        !snap.isSpendingDeductedFromSalary -> "مع الصرفة خارج الراتب: ${fmtInt(snap.externalSpendingCharge)}"
                                        else -> "مع الصرفة داخل الراتب (حصة الصرفة: ${fmtInt(snap.shiftSpendingAmount)} — لا تُسجل كمستلمة)"
                                    }
                                    val fullShiftNote = "غياب وردية ${snap.shiftName} (${snap.startTime}-${snap.endTime} • ${ShiftCalculator.formatHours(snap.shiftHours)} س) — $spendingModePlain" +
                                        if (rawNoteText.isNotBlank()) " — $rawNoteText" else ""
                                    noteLabel = truncateNoteWithAppendix(formattedDate, "غياب", fullShiftNote)
                                    absenceCell = ltrSigned("-", snap.salaryDeductionAmount, "#b91c1c")
                                } else {
                                    // V-023 + V-025: Always display full-day deduction matching the engine.
                                    noteLabel = if (noteText.isNotBlank()) "خصم غياب (يوم كامل) - $noteText" else "خصم غياب (يوم كامل)"
                                    absenceCell = ltrSigned("-", dayDailyWage, "#b91c1c")
                                }
                            }
                            "DEPOSIT" -> {
                                noteLabel = if (noteText.isNotBlank()) noteText else "إيداع / دفعة للحساب"
                                earnedCell = ltrSigned("+", tx.amount, "#0284c7")
                            }
                            "PIECE_WORK" -> {
                                val qtyDisplay = fmtQty(tx.pieceQuantity)
                                val rawPName = tx.pieceName?.takeIf { it.isNotBlank() } ?: "بالقطعة"
                                val fullPieceNote = "إنتاج: $rawPName ($qtyDisplay قطعة × ${fmtInt(tx.pieceUnitPrice)})" +
                                    if (rawNoteText.isNotBlank() && !rawNoteText.contains(rawPName)) " — $rawNoteText" else ""
                                noteLabel = truncateNoteWithAppendix(formattedDate, "إنتاج قطعة", fullPieceNote)
                                earnedCell = ltrSigned("+", tx.amount, "#047857")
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
                                    earnedCell = ltrSigned("+", tx.amount, "#047857")
                                } else {
                                    drawCell = ltrSigned("-", tx.amount, "#b45309")
                                }
                            }
                        }

                        val absFilteredCell = if (!isPieceMode) "<td>$absenceCell</td>" else ""
                        append("""
                            <tr>
                                <td style="text-align: center;">${formatBalanceHtml(runningBalance, currency, balanceDisplayMode, includeCurrency = false)}</td>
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
                        <span>مستند حساب مالي رسمي صادر من تطبيق حساب العامل الذكي — فريق تطبيق حساب العامل الذكي</span>
                        <span>توقيع واستلام الموظف: ............................</span>
                    </div>
            """.trimIndent())

            // Owner spec (05d_month_close): Dedicated closing summary page for every COMPLETED past month.
            // Totals are aggregated across ALL days of that month (never just printed/filtered rows).
            // The current ongoing month NEVER receives a closing page.
            if (!isSummaryOnly && transactionTypeFilter == "ALL") {
                val nowCal = Calendar.getInstance().apply { timeInMillis = nowMs }
                val currentOngoingYm = "${String.format(Locale.US, "%02d", nowCal.get(Calendar.MONTH) + 1)}/${nowCal.get(Calendar.YEAR)}"
                val monthLabelFmt = SimpleDateFormat("MM/yyyy", Locale.US)

                val mcCal = Calendar.getInstance().apply {
                    timeInMillis = effectiveStartMs
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                val txsByDay = activeAllTransactions.groupBy { SalaryCalculationEngine.startOfDayMs(it.timestamp) }
                var mcRunningBalance = reportOpeningBalance
                var mcYm = monthLabelFmt.format(Date(mcCal.timeInMillis))
                var mcEarned = 0.0
                var mcSpendings = 0.0
                var mcDraws = 0.0
                var mcAbsences = 0.0

                fun emitMonthClosePage(ym: String, earned: Double, spendings: Double, draws: Double, absences: Double, closing: Double) {
                    if (ym == currentOngoingYm) return
                    val hasMovements = earned > 0.001 || spendings > 0.001 || draws > 0.001 || absences > 0.001
                    val spendStr = if (spendings > 0.001) "\u2212${fmtInt(spendings)}" else "0"
                    val drawStr = if (draws > 0.001) "\u2212${fmtInt(draws)}" else "0"
                    val absStr = if (absences > 0.001) "\u2212${fmtInt(absences)}" else "0"
                    val closeColor = if (closing < -0.001) "#D93A40" else "#0E9F6E"
                    val bodyBlock = if (!hasMovements) {
                        """
                            <div class="month-close-empty">لا حركات في هذا الشهر</div>
                            <div class="month-close-grid" style="grid-template-columns: repeat(1, 1fr);">
                                <div class="month-close-cell">
                                    <span class="month-close-cell-label">رصيد الإقفال</span>
                                    <span class="month-close-cell-value" style="color: $closeColor;">${fmtInt(closing)}</span>
                                </div>
                            </div>
                        """.trimIndent()
                    } else {
                        """
                            <div class="month-close-grid">
                                <div class="month-close-cell">
                                    <span class="month-close-cell-label">استحقاق الشهر</span>
                                    <span class="month-close-cell-value" style="color: #0E9F6E;">${fmtInt(earned)}</span>
                                </div>
                                <div class="month-close-cell">
                                    <span class="month-close-cell-label">صرفيات</span>
                                    <span class="month-close-cell-value" style="color: #2E86DE;">$spendStr</span>
                                </div>
                                <div class="month-close-cell">
                                    <span class="month-close-cell-label">سحبيات</span>
                                    <span class="month-close-cell-value" style="color: #7C5CE0;">$drawStr</span>
                                </div>
                                <div class="month-close-cell">
                                    <span class="month-close-cell-label">غياب</span>
                                    <span class="month-close-cell-value" style="color: #C77A12;">$absStr</span>
                                </div>
                                <div class="month-close-cell">
                                    <span class="month-close-cell-label">رصيد الإقفال</span>
                                    <span class="month-close-cell-value" style="color: $closeColor;">${fmtInt(closing)}</span>
                                </div>
                            </div>
                        """.trimIndent()
                    }
                    append("""
                        <div class="month-close-page">
                            <h2 class="month-close-title">ملخص نهاية شهر $ym</h2>
                            <p class="month-close-subtitle">أرقام الشهر كاملة، بلا حاجة لجمع الأسطر — $currencyHeaderLine</p>
                            $bodyBlock
                            <div class="footer-container">
                                <span>نهاية الشهر</span>
                                <span>$empNameHtml — فريق تطبيق حساب العامل الذكي</span>
                            </div>
                        </div>
                    """.trimIndent())
                }

                while (mcCal.timeInMillis <= lastDayMidnightMs) {
                    val dMs = mcCal.timeInMillis
                    val ym = monthLabelFmt.format(Date(dMs))
                    if (ym != mcYm) {
                        emitMonthClosePage(mcYm, mcEarned, mcSpendings, mcDraws, mcAbsences, mcRunningBalance)
                        mcYm = ym
                        mcEarned = 0.0
                        mcSpendings = 0.0
                        mcDraws = 0.0
                        mcAbsences = 0.0
                    }
                    val dRate = SalaryCalculationEngine.resolveDailyRateForDay(dMs, settings, activeHistories)
                    val isTodayD = dMs == todayMidnight
                    val inLeaveD = LeaveUtils.isDayInLeave(dMs, activeLeaves)
                    val isUnpaidRestD = !payRestDay && weeklySchedules.isNotEmpty() &&
                        WorkScheduleResolver.resolveForDay(dMs, weeklySchedules).isHoliday
                    val isWorkD = !isPieceMode && !inLeaveD && !isUnpaidRestD && dMs >= effectiveWorkStart &&
                        dMs <= todayMidnight && (effectiveWorkStop == null || dMs <= effectiveWorkStop)
                    if (isWorkD && !isTodayD) {
                        mcEarned += dRate
                        mcRunningBalance += dRate
                    }
                    val dayList = txsByDay[dMs].orEmpty()
                    for (tx in dayList) {
                        when (tx.type) {
                            "SPENDING" -> {
                                mcSpendings += tx.amount
                                if (settings.isSpendingDeductedFromSalary) mcRunningBalance -= tx.amount
                            }
                            "DRAW" -> {
                                mcDraws += tx.amount
                                mcRunningBalance -= tx.amount
                            }
                            "DEPOSIT" -> {
                                mcEarned += tx.amount
                                mcRunningBalance += tx.amount
                            }
                            "ABSENCE" -> if (!isPieceMode && !inLeaveD && !isUnpaidRestD && !isTodayD) {
                                val absDed = shiftSnapshots[tx.clientUuid]?.salaryDeductionAmount ?: dRate
                                mcAbsences += absDed
                                mcRunningBalance -= absDed
                            }
                            "PIECE_WORK" -> if (!isTodayD) {
                                mcEarned += tx.amount
                                mcRunningBalance += tx.amount
                            }
                            "OPENING_BALANCE", "SETTLEMENT" -> mcRunningBalance = tx.amount
                        }
                    }
                    mcCal.add(Calendar.DAY_OF_YEAR, 1)
                }
                emitMonthClosePage(mcYm, mcEarned, mcSpendings, mcDraws, mcAbsences, mcRunningBalance)
            }

            if (appendixNotes.isNotEmpty()) {
                val itemsHtml = buildString {
                    appendixNotes.forEachIndexed { i, (dStr, typeLbl, fullText) ->
                        append("""
                            <div class="appendix-item">
                                <strong style="color: #0B7C56;">[م#${i + 1}]</strong>
                                <span style="color: #64748b; margin: 0 6px;">$dStr • $typeLbl</span>
                                <div style="margin-top: 2px; color: #0E1720;">${escapeHtml(fullText)}</div>
                            </div>
                        """.trimIndent())
                    }
                }
                append("""
                    <div class="appendix-page">
                        <h2 class="appendix-title">صفحة الملاحق — النصوص الكاملة للملاحظات</h2>
                        <p class="month-close-subtitle">تعرض هذه الصفحة النص الكامل لكل ملاحظة اختُصرت داخل جدول الكشف</p>
                        $itemsHtml
                        <div class="footer-container">
                            <span>نهاية الملاحق</span>
                            <span>$empNameHtml — فريق تطبيق حساب العامل الذكي</span>
                        </div>
                    </div>
                """.trimIndent())
            }

            append("""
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
        val dateSdf = SimpleDateFormat("dd/MM/yyyy", Locale.US)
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
        val sdf = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US)
        val dateString = sdf.format(Date(nowMs))
        val dateSdf = SimpleDateFormat("dd/MM/yyyy", Locale.US)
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
                                <th>اسم الموظف</th>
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

    /**
     * Builds a clean, accurate Arabic financial statement text suitable for manual sharing
     * via the Android system share sheet (e.g., WhatsApp, SMS, Email). Never auto-sends.
     */
    fun buildStatementShareText(
        settings: SalarySettings,
        transactions: List<Transaction>,
        metrics: SalaryMetrics,
        startDateFilter: Long? = null,
        endDateFilter: Long? = null,
        companyName: String = "",
        companyAddress: String = "",
        companyPhone: String = "",
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val dateSdf = SimpleDateFormat("dd/MM/yyyy", Locale.US)
        val currency = settings.currency.ifBlank { "ريال يمني" }
        val empName = settings.employeeName.ifBlank { "الموظف" }.trim()
        val isPieceMode = settings.workMode == "PIECE"

        val activeTxs = transactions
            .filter { !it.isDeleted }
            .distinctBy { it.clientUuid }
        val periodStart = startDateFilter ?: activeTxs.minOfOrNull { it.timestamp } ?: settings.startWorkDate
        val periodEnd = endDateFilter ?: nowMs
        val periodTxs = activeTxs.filter { it.timestamp in periodStart..periodEnd }

        val periodLabel = "${dateSdf.format(Date(periodStart))} - ${dateSdf.format(Date(periodEnd))}"
        val netBal = metrics.netBalance
        val netLabel = when {
            netBal > 0.001 -> "له: ${fmtInt(netBal)} $currency"
            netBal < -0.001 -> "عليه: ${fmtAbsInt(netBal)} $currency"
            else -> "0 $currency (الحساب متطابق)"
        }

        return buildString {
            if (companyName.isNotBlank()) {
                appendLine("🏢 ${companyName.trim()}")
                if (companyAddress.isNotBlank()) appendLine("📍 ${companyAddress.trim()}")
                if (companyPhone.isNotBlank()) appendLine("📞 ${companyPhone.trim()}")
                appendLine("────────────────────")
            }
            appendLine("📋 كشف حساب مالي")
            appendLine("الموظف: $empName")
            if (settings.employeeNumber >= EmployeeRegistryManager.FIRST_EMPLOYEE_NUMBER) {
                appendLine("الرقم الوظيفي: #${settings.employeeNumber}")
            }
            if (settings.contactPhone.isNotBlank()) {
                appendLine("رقم الهاتف: ${settings.contactPhone.trim()}")
            }
            appendLine("الفترة: $periodLabel")
            appendLine("────────────────────")
            if (isPieceMode) {
                val pieceTxs = periodTxs.filter { it.type == "PIECE_WORK" }
                val totalQty = pieceTxs.sumOf { it.pieceQuantity }
                val distinctDays = pieceTxs.map { SalaryCalculationEngine.startOfDayMs(it.timestamp) }.distinct().size
                appendLine("النظام: بالقطعة (حسب الإنتاج)")
                appendLine("إجمالي القطع: ${fmtQty(totalQty)} قطعة ($distinctDays يوم مسجل)")
                pieceTxs.groupBy { it.pieceName?.takeIf { n -> n.isNotBlank() } ?: "بالقطعة" }
                    .forEach { (pName, items) ->
                        val q = items.sumOf { it.pieceQuantity }
                        val amt = items.sumOf { it.amount }
                        val dates = items.map { SalaryCalculationEngine.startOfDayMs(it.timestamp) }.sorted().distinct()
                        val dateNote = if (dates.size > 1) {
                            "${dates.size} أيام (${dateSdf.format(Date(dates.first()))} - ${dateSdf.format(Date(dates.last()))})"
                        } else if (dates.size == 1) {
                            "بتاريخ ${dateSdf.format(Date(dates.first()))}"
                        } else ""
                        appendLine("• $pName: ${fmtQty(q)} قطعة — ${fmtInt(amt)} $currency${if (dateNote.isNotBlank()) " [$dateNote]" else ""}")
                    }
            } else {
                appendLine("الراتب الشهري: ${fmtInt(settings.monthlySalary)} $currency")
                appendLine("إجمالي المستحق: +${fmtInt(metrics.earnedSalary)} $currency")
                if (metrics.totalAbsenceDeduction > 0.001) {
                    appendLine("خصم الغياب: -${fmtInt(metrics.totalAbsenceDeduction)} $currency")
                }
            }
            if (metrics.totalSpendings > 0.001) {
                val spendNote = if (settings.isSpendingDeductedFromSalary) "" else " (خارج الراتب)"
                appendLine("إجمالي الصرفيات$spendNote: ${fmtInt(metrics.totalSpendings)} $currency")
            }
            if (metrics.totalDraws > 0.001) {
                appendLine("إجمالي السحبيات: -${fmtInt(metrics.totalDraws)} $currency")
            }
            appendLine("────────────────────")
            appendLine("💰 صافي الرصيد: $netLabel")
            appendLine("تاريخ الإصدار: ${dateSdf.format(Date(nowMs))}")
            append("صادر من تطبيق حساب العامل الذكي")
        }
    }

    /**
     * Opens the Android system share sheet so the user manually selects WhatsApp or any other app.
     * Never sends messages automatically.
     */
    fun shareStatement(
        context: Context,
        settings: SalarySettings,
        transactions: List<Transaction>,
        metrics: SalaryMetrics,
        startDateFilter: Long? = null,
        endDateFilter: Long? = null,
        companyName: String = "",
        companyAddress: String = "",
        companyPhone: String = ""
    ) {
        val empName = settings.employeeName.ifBlank { "الموظف" }.trim()
        val shareText = buildStatementShareText(
            settings = settings,
            transactions = transactions,
            metrics = metrics,
            startDateFilter = startDateFilter,
            endDateFilter = endDateFilter,
            companyName = companyName,
            companyAddress = companyAddress,
            companyPhone = companyPhone
        )
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "كشف حساب الموظف: $empName")
            putExtra(Intent.EXTRA_TEXT, shareText)
        }
        val chooser = Intent.createChooser(sendIntent, "مشاركة كشف الحساب")
        if (findActivity(context) == null) {
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(chooser)
        } catch (e: Exception) {
            Log.e("PdfPrintHelper", "Share statement failed: ${e.message}")
            Toast.makeText(context, "تعذر فتح نافذة المشاركة على هذا الجهاز.", Toast.LENGTH_SHORT).show()
        }
    }
}
