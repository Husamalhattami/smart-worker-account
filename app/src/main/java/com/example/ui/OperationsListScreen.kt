package com.example.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.Transaction
import com.example.ui.theme.LocalBrandColors
import com.example.util.ShiftAbsenceSnapshot
import java.util.Calendar

private enum class OperationFilter(val key: String, val label: String) {
    ALL("ALL", "الكل"),
    SPENDING("SPENDING", "صرفة"),
    DRAW("DRAW", "سحبية"),
    DEPOSIT("DEPOSIT", "إيداع"),
    ABSENCE("ABSENCE", "غياب")
}

/**
 * Screen 02 (العمليات) strictly following owner visual reference:
 * - Header: "العمليات" + Latin date range "01/MM/yyyy - dd/MM/yyyy" + theme toggle circle.
 * - Pill filter chips: الكل / صرفة / سحبية / إيداع / غياب.
 * - Summary card: "صافي الحركة هذا الشهر" + signed Latin integer + transaction count.
 * - Clean cards: colored dot + type title, Latin date dd/MM/yyyy, signed integer amount.
 */
@Composable
fun OperationsListScreen(
    transactions: List<Transaction>,
    currency: String,
    shiftSnapshots: Map<String, ShiftAbsenceSnapshot>,
    isDark: Boolean,
    onToggleTheme: () -> Unit,
    onTransactionClick: (Transaction) -> Unit,
    onSelectTab: (BrandTab) -> Unit,
    onBack: () -> Unit,
    isAdFree: Boolean = true,
    onAddClick: (() -> Unit)? = null,
    isAddLocked: Boolean = false
) {
    BackHandler(onBack = onBack)
    val colors = LocalBrandColors.current
    var selectedFilter by remember { mutableStateOf(OperationFilter.ALL) }

    val now = remember { System.currentTimeMillis() }
    val monthStart = remember(now) {
        Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.DAY_OF_MONTH, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
    val monthEnd = remember(now) {
        Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.DAY_OF_MONTH, getActualMaximum(Calendar.DAY_OF_MONTH))
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }.timeInMillis
    }

    val activeTxs = remember(transactions) {
        transactions.filter { !it.isDeleted }.sortedByDescending { it.timestamp }
    }
    val filteredTxs = remember(activeTxs, selectedFilter) {
        if (selectedFilter == OperationFilter.ALL) activeTxs
        else activeTxs.filter { it.type == selectedFilter.key }
    }

    val monthTxs = remember(filteredTxs, monthStart, monthEnd) {
        filteredTxs.filter { it.timestamp in monthStart..monthEnd }
    }
    val monthNet = remember(monthTxs, shiftSnapshots) {
        monthTxs.sumOf { tx ->
            when (tx.type) {
                "DEPOSIT", "PIECE_WORK" -> tx.amount
                "SPENDING", "DRAW" -> -tx.amount
                "ABSENCE" -> -(shiftSnapshots[tx.clientUuid]?.salaryDeductionAmount ?: 0.0)
                else -> 0.0
            }
        }
    }

    Scaffold(
        containerColor = colors.background,
        bottomBar = {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (!isAdFree) {
                    Surface(color = colors.background, tonalElevation = 0.dp) {
                        com.example.util.AdMobBanner()
                    }
                }
                BrandBottomNavBar(
                    selectedTab = BrandTab.OPERATIONS,
                    onSelectTab = onSelectTab,
                    onAddClick = onAddClick,
                    isAddLocked = isAddLocked
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .padding(innerPadding)
                .padding(horizontal = 16.dp)
                .testTag("operations_list_screen"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "العمليات",
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold,
                            fontSize = 22.sp
                        ),
                        color = colors.textPrimary
                    )
                    Text(
                        text = "${BrandFormat.formatDate(monthStart)} - ${BrandFormat.formatDate(monthEnd)}",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                        color = colors.textSecondary
                    )
                }
                BrandCircleIconButton(
                    onClick = onToggleTheme,
                    contentDescription = if (isDark) "الوضع النهاري" else "الوضع الليلي",
                    testTag = "operations_theme_toggle"
                ) {
                    Icon(
                        imageVector = if (isDark) Icons.Default.LightMode else Icons.Default.DarkMode,
                        contentDescription = null,
                        tint = colors.textPrimary,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }

            BrandSegmentedControl(
                items = OperationFilter.entries,
                selectedItem = selectedFilter,
                labelProvider = { it.label },
                onSelect = { selectedFilter = it },
                testTagProvider = { "ops_filter_${it.key.lowercase()}" }
            )

            // Summary card: صافي الحركة هذا الشهر
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = colors.card,
                border = BorderStroke(1.dp, colors.divider),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "صافي الحركة هذا الشهر",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                        color = colors.textSecondary
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = BrandFormat.signedIntAmount(monthNet),
                            style = MaterialTheme.typography.headlineMedium.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 24.sp
                            ),
                            color = if (monthNet >= 0.0) colors.primary else colors.danger
                        )
                        Text(
                            text = "${monthTxs.size} عملية",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                            color = colors.textSecondary
                        )
                    }
                }
            }

            if (filteredTxs.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = colors.card,
                    border = BorderStroke(1.dp, colors.divider),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "لا توجد عمليات مسجلة في هذا التصنيف",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                        modifier = Modifier.padding(24.dp)
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filteredTxs, key = { "${it.id}_${it.clientUuid}" }) { tx ->
                        val typeColor = when (tx.type) {
                            "DEPOSIT", "PIECE_WORK" -> colors.deposit
                            "SPENDING" -> colors.spending
                            "DRAW" -> colors.draw
                            "ABSENCE" -> colors.absence
                            else -> colors.pending
                        }
                        val typeTitle = when (tx.type) {
                            "SPENDING" -> "صرفة"
                            "DRAW" -> "سحبية"
                            "DEPOSIT" -> "إيداع"
                            "ABSENCE" -> "غياب"
                            "PIECE_WORK" -> if (!tx.pieceName.isNullOrBlank()) "إنتاج: ${tx.pieceName}" else "إنتاج بالقطعة"
                            "SETTLEMENT" -> "تصفية حساب"
                            "OPENING_BALANCE" -> "رصيد افتتاحي"
                            else -> "عملية"
                        }
                        val snap = shiftSnapshots[tx.clientUuid]
                        val amountText = when (tx.type) {
                            "ABSENCE" -> {
                                val ded = snap?.salaryDeductionAmount ?: 0.0
                                if (ded > 0.0) "\u2212${BrandFormat.intAmount(ded)} $currency" else "بلا خصم"
                            }
                            "SPENDING", "DRAW" -> "\u2212${BrandFormat.intAmount(tx.amount)} $currency"
                            "DEPOSIT", "PIECE_WORK" -> "+${BrandFormat.intAmount(tx.amount)} $currency"
                            else -> "${BrandFormat.signedIntAmount(tx.amount)} $currency"
                        }
                        val amountColor = when (tx.type) {
                            "DEPOSIT", "PIECE_WORK" -> colors.deposit
                            "SPENDING", "DRAW" -> colors.danger
                            "ABSENCE" -> if ((snap?.salaryDeductionAmount ?: 0.0) > 0.0) colors.absence else colors.textSecondary
                            else -> if (tx.amount >= 0.0) colors.deposit else colors.danger
                        }

                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = colors.card,
                            border = BorderStroke(1.dp, colors.divider),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onTransactionClick(tx) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(typeColor)
                                    )
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = typeTitle,
                                            style = MaterialTheme.typography.titleSmall.copy(
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 14.5.sp
                                            ),
                                            color = colors.textPrimary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = BrandFormat.formatDate(tx.timestamp),
                                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                                            color = colors.textSecondary
                                        )
                                    }
                                }
                                Text(
                                    text = amountText,
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp
                                    ),
                                    color = amountColor,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
