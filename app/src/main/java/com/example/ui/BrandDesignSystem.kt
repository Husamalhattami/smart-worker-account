package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BarChart
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.ReceiptLong
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.LocalBrandColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Formatting helpers strictly enforcing owner specification:
 * - Latin digits with comma thousands, NO decimals in amounts: "238,250"
 * - Date format strictly "dd/MM/yyyy": "31/12/2026"
 * - Time format strictly 12-hour with Arabic suffix: "6:49 م" / "8:15 ص"
 */
object BrandFormat {
    fun intAmount(value: Double): String {
        val rounded = value.roundToLong()
        return String.format(Locale.US, "%,d", abs(rounded))
    }

    fun signedIntAmount(value: Double): String {
        val rounded = value.roundToLong()
        val absStr = String.format(Locale.US, "%,d", abs(rounded))
        return when {
            rounded > 0L -> "+$absStr"
            rounded < 0L -> "\u2212$absStr"
            else -> "0"
        }
    }

    fun formatDate(timeMs: Long): String {
        val sdf = SimpleDateFormat("dd/MM/yyyy", Locale.US)
        return sdf.format(Date(timeMs))
    }

    fun formatTime12h(timeMs: Long): String {
        val sdf = SimpleDateFormat("h:mm", Locale.US)
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = timeMs }
        val suffix = if (cal.get(java.util.Calendar.AM_PM) == java.util.Calendar.AM) "ص" else "م"
        return "${sdf.format(Date(timeMs))} $suffix"
    }

    fun formatDateAndTime(timeMs: Long): String = "${formatDate(timeMs)} · ${formatTime12h(timeMs)}"
}

/**
 * Exact 3-bar staggered emerald brand mark used on Launch, Login (13), and OTP (18).
 */
@Composable
fun BrandLogoMark(
    modifier: Modifier = Modifier,
    width: Dp = 64.dp,
    height: Dp = 40.dp
) {
    val colors = LocalBrandColors.current
    val track = if (colors.isDark) Color(0xFF1E2D3D) else Color(0xFFE5ECE8)
    val accent = colors.primary

    Canvas(modifier = modifier.size(width = width, height = height)) {
        val totalW = size.width
        val barH = size.height * 0.22f
        val gap = (size.height - barH * 3f) / 2f
        val corner = CornerRadius(barH / 2f, barH / 2f)
        val fractions = listOf(1.0f, 0.68f, 0.36f)
        for (i in 0..2) {
            val y = i * (barH + gap)
            drawRoundRect(track, Offset(0f, y), Size(totalW, barH), corner)
            val drawW = totalW * fractions[i]
            drawRoundRect(accent, Offset(totalW - drawW, y), Size(drawW, barH), corner)
        }
    }
}

/**
 * Bottom Navigation destination tabs matching reference Screens 01, 02, 04, 17.
 */
enum class BrandTab(val label: String, val tag: String) {
    HOME("الرئيسية", "nav_tab_home"),
    OPERATIONS("العمليات", "nav_tab_operations"),
    REPORTS("التقارير", "nav_tab_reports"),
    MORE("المزيد", "nav_tab_more")
}

@Composable
fun BrandBottomNavBar(
    selectedTab: BrandTab,
    onSelectTab: (BrandTab) -> Unit,
    modifier: Modifier = Modifier,
    onAddClick: (() -> Unit)? = null,
    isAddLocked: Boolean = false
) {
    val colors = LocalBrandColors.current
    val leftTabs = listOf(BrandTab.HOME, BrandTab.OPERATIONS)
    val rightTabs = listOf(BrandTab.REPORTS, BrandTab.MORE)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding(),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = colors.navBar,
            tonalElevation = 0.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(thickness = 1.dp, color = colors.divider)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(66.dp)
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly
                ) {
                    leftTabs.forEach { tab ->
                        BrandBottomNavTabItem(
                            tab = tab,
                            isSelected = tab == selectedTab,
                            onClick = { onSelectTab(tab) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (onAddClick != null) {
                        Spacer(modifier = Modifier.width(64.dp))
                    }
                    rightTabs.forEach { tab ->
                        BrandBottomNavTabItem(
                            tab = tab,
                            isSelected = tab == selectedTab,
                            onClick = { onSelectTab(tab) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        if (onAddClick != null) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(bottom = 16.dp)
            ) {
                Surface(
                    onClick = onAddClick,
                    shape = CircleShape,
                    color = if (isAddLocked) colors.amber else colors.primary,
                    shadowElevation = 6.dp,
                    border = BorderStroke(3.dp, colors.navBar),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .size(56.dp)
                        .testTag("bottom_nav_center_add_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isAddLocked) Icons.Rounded.Lock else Icons.Rounded.Add,
                            contentDescription = if (isAddLocked) "الاشتراك مطلوب" else "إضافة عملية",
                            tint = if (isAddLocked) Color.Black else Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BrandBottomNavTabItem(
    tab: BrandTab,
    isSelected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalBrandColors.current
    val tint = if (isSelected) colors.primary else colors.textSecondary
    val icon = when (tab) {
        BrandTab.HOME -> if (isSelected) Icons.Rounded.GridView else Icons.Outlined.GridView
        BrandTab.OPERATIONS -> if (isSelected) Icons.Rounded.ReceiptLong else Icons.Outlined.ReceiptLong
        BrandTab.REPORTS -> if (isSelected) Icons.Rounded.BarChart else Icons.Outlined.BarChart
        BrandTab.MORE -> if (isSelected) Icons.Rounded.Menu else Icons.Outlined.Menu
    }
    Column(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp)
            .testTag(tab.tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = tab.label,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = tab.label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                fontSize = 11.5.sp
            ),
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(modifier = Modifier.height(3.dp))
        Box(
            modifier = Modifier
                .width(20.dp)
                .height(3.dp)
                .clip(CircleShape)
                .background(if (isSelected) colors.primary else Color.Transparent)
        )
    }
}

/**
 * Standard bottom-sheet modal header matching Screens 03, 05, 06, 07, 08, 09, 10, 11, 15, 16, 18.
 */
@Composable
fun BrandModalSheetHeader(
    title: String,
    subtitle: String? = null,
    onDismiss: () -> Unit,
    showHandle: Boolean = true,
    closeTestTag: String = "modal_close_button"
) {
    val colors = LocalBrandColors.current
    Column(modifier = Modifier.fillMaxWidth()) {
        if (showHandle) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 10.dp, bottom = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(42.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(colors.divider)
                )
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontWeight = FontWeight.Bold,
                        fontSize = 20.sp
                    ),
                    color = colors.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(colors.cardAlt)
                    .clickable(onClick = onDismiss)
                    .testTag(closeTestTag),
                contentAlignment = Alignment.Center
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.Transparent,
                    border = BorderStroke(1.dp, colors.divider),
                    modifier = Modifier.size(38.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "إغلاق",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Pill segmented control matching reference Screens 02, 03, 05, 06, 07, 08, 10, 15.
 */
@Composable
fun <T> BrandSegmentedControl(
    items: List<T>,
    selectedItem: T,
    labelProvider: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    testTagProvider: ((T) -> String)? = null
) {
    val colors = LocalBrandColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(48.dp),
        color = colors.cardAlt
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            items.forEach { item ->
                val isSelected = item == selectedItem
                val bg = if (isSelected) colors.primary else Color.Transparent
                val textColor = if (isSelected) {
                    if (colors.isDark) Color(0xFF032317) else Color.White
                } else {
                    colors.textSecondary
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .height(40.dp)
                        .clip(RoundedCornerShape(48.dp))
                        .background(bg)
                        .clickable { onSelect(item) }
                        .then(
                            if (testTagProvider != null) Modifier.testTag(testTagProvider(item))
                            else Modifier
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = labelProvider(item),
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            fontSize = 13.sp
                        ),
                        color = textColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun BrandPrimaryPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    testTag: String? = null
) {
    val colors = LocalBrandColors.current
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(48.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.primary,
            contentColor = if (colors.isDark) Color(0xFF032317) else Color.White,
            disabledContainerColor = colors.cardAlt,
            disabledContentColor = colors.textSecondary
        ),
        modifier = modifier
            .fillMaxWidth()
            .height(50.dp)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall.copy(
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun BrandOutlinedPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    textColor: Color? = null,
    borderColor: Color? = null,
    enabled: Boolean = true,
    testTag: String? = null
) {
    val colors = LocalBrandColors.current
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(48.dp),
        border = BorderStroke(1.dp, borderColor ?: colors.divider),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = textColor ?: colors.textPrimary,
            containerColor = colors.card
        ),
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleSmall.copy(
                fontWeight = FontWeight.Medium,
                fontSize = 14.5.sp
            ),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Circular action button used in top headers (Menu & Theme toggle on Screens 01, 02, 04, 12, 13, 14, 17).
 */
@Composable
fun BrandCircleIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String,
    testTag: String? = null,
    content: @Composable () -> Unit
) {
    val colors = LocalBrandColors.current
    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .size(40.dp)
            .clip(CircleShape)
            .background(colors.card)
            .clickable(onClick = onClick)
            .then(if (testTag != null) Modifier.testTag(testTag) else Modifier),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = CircleShape,
            color = colors.card,
            border = BorderStroke(1.dp, colors.divider),
            modifier = Modifier.size(40.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                content()
            }
        }
    }
}
