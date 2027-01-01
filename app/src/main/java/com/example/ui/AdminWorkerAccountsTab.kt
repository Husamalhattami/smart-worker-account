package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ReceiptLong
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EventBusy
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.sync.AdminWorkerAccountDto
import com.example.ui.theme.AccentVioletSoft
import com.example.ui.theme.AmberOrange
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.EarnedBlue
import com.example.ui.theme.EmeraldGreen
import com.example.util.InviteReferralHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun translateWorkerTxType(type: String): String = when (type.uppercase(Locale.US)) {
    "SPENDING" -> "صرفة"
    "DRAW" -> "سحبية"
    "ABSENCE" -> "غياب"
    "DEPOSIT" -> "إيداع"
    "PIECE", "PIECE_WORK" -> "إنتاج بالقطعة"
    "OPENING_BALANCE" -> "رصيد افتتاحي"
    "SETTLEMENT" -> "تصفية حساب"
    else -> type
}

@Composable
fun AdminWorkerAccountsTab(
    workerAccounts: List<AdminWorkerAccountDto>,
    isBusy: Boolean = false,
    isOnline: Boolean = true,
    onSetWorkerSuspended: (workerAccountId: String, suspend: Boolean, reason: String) -> Unit = { _, _, _ -> }
) {
    val dateFmt = remember { SimpleDateFormat("dd/MM/yyyy", Locale.US) }
    val dateTimeFmt = remember { SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.US) }
    var query by remember { mutableStateOf("") }
    var selectedOwnerId by remember { mutableStateOf("ALL") }
    val expandedWorkerIds = remember { mutableStateMapOf<String, Boolean>() }

    val owners = remember(workerAccounts) {
        workerAccounts
            .map {
                val label = InviteReferralHelper.cleanDisplayName(it.ownerDisplayName).ifBlank {
                    it.ownerEmail.ifBlank { it.ownerPhone.ifBlank { it.userId.take(10) } }
                }
                it.userId to label
            }
            .distinctBy { it.first }
    }

    val filtered = remember(workerAccounts, query, selectedOwnerId) {
        val q = query.trim().lowercase(Locale.US)
        workerAccounts.filter { w ->
            if (selectedOwnerId != "ALL" && w.userId != selectedOwnerId) return@filter false
            if (q.isBlank()) return@filter true
            w.employeeName.lowercase(Locale.US).contains(q) ||
                w.localWorkerKey.lowercase(Locale.US).contains(q) ||
                w.currency.lowercase(Locale.US).contains(q) ||
                w.ownerDisplayName.lowercase(Locale.US).contains(q) ||
                w.ownerEmail.lowercase(Locale.US).contains(q) ||
                w.ownerPhone.lowercase(Locale.US).contains(q) ||
                w.pieceTypes.any { it.name.lowercase(Locale.US).contains(q) } ||
                w.leaves.any { it.reason.lowercase(Locale.US).contains(q) }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("admin_worker_accounts_list"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "architecture_notice") {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = EarnedBlue.copy(alpha = 0.10f),
                border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_worker_architecture_notice")
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Default.Info,
                        contentDescription = "توضيح الفرق بين المستخدمين والعمال",
                        tint = EarnedBlue,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "حسابات العمال داخل المستخدمين",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.bodyMedium,
                            color = EarnedBlue
                        )
                        Text(
                            text = "جدول profiles هم مستخدمو التطبيق المستقلون (أصحاب الحسابات والاشتراكات)، بينما worker_accounts عمال تابعون لحساب المستخدم الرئيسي. لا يتم إنشاء مستخدمين مستقلين للعمال تلقائياً ولا يتم الخلط بين النوعين.",
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalAppColors.current.textSub
                        )
                    }
                }
            }
        }

        item(key = "workers_search") {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("ابحث باسم العامل، المستخدم، العملة أو القطع...") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(
                            onClick = { query = "" },
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "مسح البحث")
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("admin_workers_search")
            )
        }

        if (owners.size > 1) {
            item(key = "owner_filters") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        FilterChip(
                            selected = selectedOwnerId == "ALL",
                            onClick = { selectedOwnerId = "ALL" },
                            label = { Text("جميع المستخدمين (${workerAccounts.size})") }
                        )
                    }
                    items(owners, key = { it.first }) { (uid, label) ->
                        FilterChip(
                            selected = selectedOwnerId == uid,
                            onClick = { selectedOwnerId = uid },
                            label = { Text(label) }
                        )
                    }
                }
            }
        }

        if (filtered.isEmpty()) {
            item(key = "empty_state") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (workerAccounts.isEmpty()) {
                            "لا توجد حسابات عمال متزامنة حالياً"
                        } else {
                            "لا توجد حسابات عمال مطابقة للبحث"
                        },
                        color = LocalAppColors.current.textMuted
                    )
                }
            }
        } else {
            filtered.forEach { worker ->
                val cardKey = worker.id.ifBlank { "${worker.userId}_${worker.localWorkerKey}" }
                val isExpanded = expandedWorkerIds[cardKey] == true
                val ownerLabel = InviteReferralHelper.cleanDisplayName(worker.ownerDisplayName).ifBlank { "مستخدم بدون اسم" }
                val ownerEmailClean = InviteReferralHelper.sanitizeRealEmail(worker.ownerEmail)
                val ownerContact = ownerEmailClean.ifBlank {
                    if (worker.ownerPhone.isBlank()) worker.ownerLocalUserId.take(12) else ""
                }
                val statusColor = when {
                    worker.isDeleted -> CrimsonRed
                    worker.isSuspended -> CrimsonRed
                    worker.isArchived -> AmberOrange
                    worker.isWorkPaused -> AmberOrange
                    else -> EmeraldGreen
                }
                val statusText = when {
                    worker.isDeleted -> "محذوف سحابياً"
                    worker.isSuspended -> "موقوف إدارياً"
                    worker.isArchived -> "مؤرشف"
                    worker.isWorkPaused -> "العمل متوقف مؤقتاً"
                    else -> "عامل تابع نشط"
                }
                val workModeLabel = if (worker.workMode.equals("PIECE", ignoreCase = true)) {
                    "نظام بالقطعة"
                } else {
                    "راتب شهري"
                }

                item(key = "card_$cardKey") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = LocalAppColors.current.bg,
                        border = BorderStroke(1.dp, LocalAppColors.current.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("admin_worker_card_$cardKey")
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Badge,
                                        contentDescription = "اسم العامل",
                                        tint = EmeraldGreen
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = "اسم العامل: ${worker.employeeName.ifBlank { worker.localWorkerKey }}",
                                            fontWeight = FontWeight.Bold,
                                            color = LocalAppColors.current.text
                                        )
                                        Text(
                                            text = "صاحب الحساب: $ownerLabel${if (ownerContact.isNotBlank()) " • $ownerContact" else ""}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = LocalAppColors.current.textMuted
                                        )
                                        if (worker.ownerPhone.isNotBlank()) {
                                            PhoneWithCarrierBadge(
                                                rawPhone = worker.ownerPhone,
                                                textStyle = MaterialTheme.typography.labelSmall,
                                                textColor = LocalAppColors.current.textMuted,
                                                compact = true
                                            )
                                        }
                                    }
                                }
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = statusColor.copy(alpha = 0.16f)
                                ) {
                                    Text(
                                        text = statusText,
                                        color = statusColor,
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "الراتب: ${String.format(Locale.US, "%.2f", worker.monthlySalary)} ${worker.currency} ($workModeLabel)",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = LocalAppColors.current.text
                                )
                                Text(
                                    text = "العملة: ${worker.currency}",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = EarnedBlue
                                )
                            }

                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                item {
                                    WorkerStatBadge(
                                        label = "العمليات: ${worker.transactionsCount}",
                                        color = EarnedBlue
                                    )
                                }
                                item {
                                    WorkerStatBadge(
                                        label = "سجلات الرواتب: ${worker.salaryHistoriesCount}",
                                        color = EmeraldGreen
                                    )
                                }
                                item {
                                    WorkerStatBadge(
                                        label = "الإجازات: ${worker.leavesCount}",
                                        color = AmberOrange
                                    )
                                }
                                item {
                                    WorkerStatBadge(
                                        label = "أنواع القطع: ${worker.pieceTypesCount}",
                                        color = AccentVioletSoft
                                    )
                                }
                            }

                            OutlinedButton(
                                onClick = { expandedWorkerIds[cardKey] = !isExpanded },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("admin_worker_toggle_$cardKey")
                            ) {
                                Icon(
                                    imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                                    contentDescription = if (isExpanded) "إخفاء التفاصيل" else "عرض التفاصيل"
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (isExpanded) {
                                        "إخفاء العمليات والرواتب والإجازات والقطع"
                                    } else {
                                        "عرض العمليات وسجلات الرواتب والإجازات والقطع"
                                    }
                                )
                            }

                            if (!worker.isDeleted && worker.id.isNotBlank()) {
                                val nextSuspend = !worker.isSuspended
                                OutlinedButton(
                                    onClick = {
                                        val reasonText = if (nextSuspend) {
                                            "توقيف العامل مؤقتاً من لوحة الإدارة"
                                        } else {
                                            "إعادة تفعيل العامل من لوحة الإدارة"
                                        }
                                        onSetWorkerSuspended(worker.id, nextSuspend, reasonText)
                                    },
                                    enabled = !isBusy && isOnline,
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = if (nextSuspend) CrimsonRed else EmeraldGreen
                                    ),
                                    border = BorderStroke(
                                        1.dp,
                                        (if (nextSuspend) CrimsonRed else EmeraldGreen).copy(alpha = 0.6f)
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = 48.dp)
                                        .testTag("admin_worker_suspend_button_$cardKey")
                                ) {
                                    Text(
                                        text = if (nextSuspend) "توقيف العامل مؤقتاً" else "إلغاء توقيف العامل",
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }

                if (isExpanded) {
                    item(key = "txs_$cardKey") {
                        WorkerDetailSectionCard(
                            icon = Icons.AutoMirrored.Filled.ReceiptLong,
                            title = "العمليات (${worker.transactionsCount})",
                            accentColor = EarnedBlue
                        ) {
                            if (worker.transactions.isEmpty()) {
                                Text("لا توجد عمليات مسجلة", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textMuted)
                            } else {
                                worker.transactions.take(15).forEach { tx ->
                                    val desc = buildString {
                                        append("${translateWorkerTxType(tx.type)}: ${String.format(Locale.US, "%.2f", tx.amount)} ${worker.currency}")
                                        if (tx.pieceName.isNotBlank()) {
                                            append(" • ${tx.pieceName} (${tx.pieceQuantity} × ${tx.pieceUnitPrice})")
                                        }
                                        if (tx.voiceText.isNotBlank()) {
                                            append(" • ${tx.voiceText}")
                                        }
                                    }
                                    Text(
                                        text = "• $desc (${dateTimeFmt.format(Date(tx.txTimestampMs))})",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = LocalAppColors.current.textSub
                                    )
                                }
                            }
                        }
                    }

                    item(key = "sh_$cardKey") {
                        WorkerDetailSectionCard(
                            icon = Icons.Default.History,
                            title = "سجلات الرواتب (${worker.salaryHistoriesCount})",
                            accentColor = EmeraldGreen
                        ) {
                            if (worker.salaryHistories.isEmpty()) {
                                Text("لا توجد سجلات رواتب", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textMuted)
                            } else {
                                worker.salaryHistories.forEach { sh ->
                                    val noteSuffix = if (sh.note.isNotBlank()) " — ${sh.note}" else ""
                                    Text(
                                        text = "• ${String.format(Locale.US, "%.2f", sh.monthlySalary)} ${worker.currency} (يومي: ${String.format(Locale.US, "%.2f", sh.dailyRate)}) من ${dateFmt.format(Date(sh.effectiveStartDateMs))}$noteSuffix",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = LocalAppColors.current.textSub
                                    )
                                }
                            }
                        }
                    }

                    item(key = "lv_$cardKey") {
                        WorkerDetailSectionCard(
                            icon = Icons.Default.EventBusy,
                            title = "الإجازات (${worker.leavesCount})",
                            accentColor = AmberOrange
                        ) {
                            if (worker.leaves.isEmpty()) {
                                Text("لا توجد إجازات مسجلة", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textMuted)
                            } else {
                                worker.leaves.forEach { lv ->
                                    val endText = lv.endDateMs?.let { dateFmt.format(Date(it)) } ?: "مستمرة"
                                    val reasonText = lv.reason.ifBlank { "إجازة" }
                                    Text(
                                        text = "• $reasonText (${dateFmt.format(Date(lv.startDateMs))} ← $endText)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = LocalAppColors.current.textSub
                                    )
                                }
                            }
                        }
                    }

                    item(key = "pt_$cardKey") {
                        WorkerDetailSectionCard(
                            icon = Icons.Default.Category,
                            title = "أنواع القطع (${worker.pieceTypesCount})",
                            accentColor = AccentVioletSoft
                        ) {
                            if (worker.pieceTypes.isEmpty()) {
                                Text("لا توجد أنواع قطع مسجلة", style = MaterialTheme.typography.bodySmall, color = LocalAppColors.current.textMuted)
                            } else {
                                worker.pieceTypes.forEach { pt ->
                                    Text(
                                        text = "• ${pt.name}: ${String.format(Locale.US, "%.2f", pt.unitPrice)} ${worker.currency}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = LocalAppColors.current.textSub
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkerDetailSectionCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    accentColor: Color,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = accentColor.copy(alpha = 0.06f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.25f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 10.dp)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(imageVector = icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(16.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = accentColor
                )
            }
            content()
        }
    }
}

@Composable
private fun WorkerStatBadge(label: String, color: Color) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = color.copy(alpha = 0.14f)
    ) {
        Text(
            text = label,
            color = color,
            fontWeight = FontWeight.SemiBold,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}
