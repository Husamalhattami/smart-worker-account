package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.NightlightRound
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.ViewTimeline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.ui.theme.AmberOrange
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.EarnedBlue
import com.example.ui.theme.EmeraldGreen
import com.example.util.ShiftCalculator
import com.example.util.ShiftDistributionMode
import com.example.util.WorkScheduleResolver
import com.example.util.WorkShift

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun WorkShiftsEntryCard(
    title: String = "نظام الورديات",
    shifts: List<WorkShift>,
    distributionMode: ShiftDistributionMode,
    onOpenManage: () -> Unit,
    testTag: String = "open_work_shifts_button",
    modifier: Modifier = Modifier
) {
    val colors = LocalAppColors.current
    val visibleShifts = remember(shifts) { shifts.filter { !it.isDeleted } }
    val activeCount = visibleShifts.count { it.isActive }
    val accentColor = EarnedBlue

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = accentColor.copy(alpha = if (activeCount > 0) 0.09f else 0.05f),
        border = BorderStroke(1.dp, accentColor.copy(alpha = if (activeCount > 0) 0.35f else 0.22f)),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClick = onOpenManage)
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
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
                            .size(36.dp)
                            .background(accentColor.copy(alpha = 0.16f), RoundedCornerShape(10.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.ViewTimeline,
                            contentDescription = null,
                            tint = accentColor,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = colors.text
                        )
                        Text(
                            text = if (visibleShifts.isEmpty()) {
                                "لم يتم تعريف ورديات بعد"
                            } else {
                                "$activeCount مفعّلة من ${visibleShifts.size} • ${distributionMode.labelAr()}"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSub
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = accentColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f)),
                    onClick = onOpenManage,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = if (visibleShifts.isEmpty()) "إعداد" else "إدارة",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = accentColor
                        )
                    }
                }
            }
            if (visibleShifts.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    visibleShifts.forEach { shift ->
                        val chipAccent = if (shift.isActive) accentColor else colors.textMuted
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = chipAccent.copy(alpha = if (shift.isActive) 0.12f else 0.08f),
                            border = BorderStroke(0.8.dp, chipAccent.copy(alpha = 0.30f))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .background(
                                            if (shift.isActive) EmeraldGreen else colors.textMuted,
                                            shape = androidx.compose.foundation.shape.CircleShape
                                        )
                                )
                                Text(
                                    text = shift.name,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (shift.isActive) colors.text else colors.textSub,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "${ShiftCalculator.formatHours(shift.durationHours)} س",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = chipAccent
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun WorkShiftManagementDialog(
    title: String = "إدارة الورديات",
    shifts: List<WorkShift>,
    distributionMode: ShiftDistributionMode,
    onSaveShift: (WorkShift) -> Boolean,
    onToggleActive: (shiftUuid: String, isActive: Boolean) -> Unit,
    onDeleteShift: (shiftUuid: String) -> Unit,
    onChangeDistributionMode: (ShiftDistributionMode) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalAppColors.current
    val visibleShifts = remember(shifts) { shifts.filter { !it.isDeleted } }
    var editingShift by remember { mutableStateOf<WorkShift?>(null) }
    var showCreateForm by remember { mutableStateOf(false) }
    var shiftPendingDelete by remember { mutableStateOf<WorkShift?>(null) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            shape = com.example.ui.theme.AppDesignTokens.ShapeDialog,
            colors = CardDefaults.cardColors(containerColor = colors.surface),
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier
                .fillMaxWidth(com.example.ui.theme.AppDesignTokens.DialogWidthFraction)
                .widthIn(max = com.example.ui.theme.AppDesignTokens.DialogMaxWidthRegular)
                .imePadding()
                .padding(vertical = 12.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ViewTimeline,
                            contentDescription = null,
                            tint = EarnedBlue,
                            modifier = Modifier.size(24.dp)
                        )
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = colors.text
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("close_work_shifts_dialog_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "إغلاق إدارة الورديات",
                            tint = colors.textSub
                        )
                    }
                }

                // Local storage disclosure notice
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = AmberOrange.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, AmberOrange.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = AmberOrange,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "تُحفظ تعريفات الورديات واللقطات التاريخية محلياً على هذا الجهاز وتُضمَّن في النسخة الاحتياطية الكاملة. المزامنة السحابية وحدها لا تنقل تعريفات الورديات كاملة إلى جهاز جديد.",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textSub
                        )
                    }
                }

                // Distribution mode selector
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "طريقة احتساب الراتب والصرفة بين الورديات:",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = colors.text
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val options = listOf(
                            Triple(
                                ShiftDistributionMode.BY_HOURS,
                                "حسب الساعات\n(الافتراضي)",
                                "shift_mode_by_hours_button"
                            ),
                            Triple(
                                ShiftDistributionMode.EQUAL_SPLIT,
                                "توزيع متساوٍ\nبين الورديات",
                                "shift_mode_equal_split_button"
                            )
                        )
                        options.forEach { (mode, label, tag) ->
                            val selected = distributionMode == mode
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) EarnedBlue else colors.bg,
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) EarnedBlue else colors.border
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 52.dp)
                                    .clickable { onChangeDistributionMode(mode) }
                                    .testTag(tag)
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold,
                                        color = if (selected) Color.White else colors.textSub
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(color = colors.border)

                // Add shift button
                Button(
                    onClick = { showCreateForm = true },
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("add_work_shift_button")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = Color.White)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "إضافة وردية جديدة",
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }

                // Shifts list
                if (visibleShifts.isEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = colors.bg,
                        border = BorderStroke(1.dp, colors.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Schedule,
                                contentDescription = null,
                                tint = colors.textMuted,
                                modifier = Modifier.size(32.dp)
                            )
                            Text(
                                text = "لا توجد ورديات مضافة حتى الآن",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = colors.textSub
                            )
                            Text(
                                text = "يمكنك إضافة وردية واحدة أو اثنتين أو ثلاث أو أكثر بأسماء وأوقات مرنة (بما في ذلك الورديات الليلية العابرة لمنتصف الليل).",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMuted
                            )
                        }
                    }
                } else {
                    visibleShifts.forEach { shift ->
                        WorkShiftRowCard(
                            shift = shift,
                            onToggleActive = { active -> onToggleActive(shift.shiftUuid, active) },
                            onEdit = { editingShift = shift },
                            onDelete = { shiftPendingDelete = shift }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text("إغلاق", color = colors.text)
                }
            }
        }
    }

    if (showCreateForm) {
        WorkShiftFormDialog(
            initialShift = null,
            onDismiss = { showCreateForm = false },
            onSave = { newShift ->
                if (onSaveShift(newShift)) {
                    showCreateForm = false
                }
            }
        )
    }

    editingShift?.let { shiftToEdit ->
        WorkShiftFormDialog(
            initialShift = shiftToEdit,
            onDismiss = { editingShift = null },
            onSave = { updated ->
                if (onSaveShift(updated)) {
                    editingShift = null
                }
            }
        )
    }

    shiftPendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { shiftPendingDelete = null },
            containerColor = colors.surface,
            titleContentColor = colors.text,
            textContentColor = colors.textSub,
            shape = com.example.ui.theme.AppDesignTokens.ShapeDialog,
            title = {
                Text(
                    text = "إزالة الوردية «${target.name}»؟",
                    fontWeight = FontWeight.Bold,
                    color = colors.text
                )
            },
            text = {
                Text(
                    text = "إذا كانت هذه الوردية مرتبطة بسجلات غياب سابقة فسيتم إيقافها وأرشفتها بأمان دون حذف أو تعديل أي حساب أو سجل تاريخي.",
                    color = colors.textSub
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteShift(target.shiftUuid)
                        shiftPendingDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CrimsonRed),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("confirm_delete_shift_button")
                ) {
                    Text("تأكيد", color = Color.White, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { shiftPendingDelete = null },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("إلغاء", color = colors.textSub)
                }
            }
        )
    }
}

@Composable
private fun WorkShiftRowCard(
    shift: WorkShift,
    onToggleActive: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = LocalAppColors.current
    val daysSummary = remember(shift.daysOfWeek) {
        if (shift.daysOfWeek.size == 7) {
            "جميع أيام الأسبوع"
        } else {
            WorkScheduleResolver.ARABIC_WEEK_DAYS
                .filter { it.first in shift.daysOfWeek }
                .joinToString("، ") { it.second }
        }
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = colors.bg,
        border = BorderStroke(
            1.dp,
            if (shift.isActive) EarnedBlue.copy(alpha = 0.35f) else colors.border
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("shift_card_${shift.shiftUuid}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = shift.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (shift.isActive) colors.text else colors.textMuted
                        )
                        if (shift.crossesMidnight) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = EarnedBlue.copy(alpha = 0.14f)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.NightlightRound,
                                        contentDescription = "وردية ليلية عابرة لمنتصف الليل",
                                        tint = EarnedBlue,
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Text(
                                        text = "ليلية",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = EarnedBlue,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                    Text(
                        text = "${shift.timeRangeLabel} • ${ShiftCalculator.formatHours(shift.durationHours)} ساعة",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (shift.isActive) EmeraldGreen else colors.textMuted,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = daysSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSub
                    )
                }

                Switch(
                    checked = shift.isActive,
                    onCheckedChange = onToggleActive,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = EmeraldGreen
                    ),
                    modifier = Modifier.testTag("toggle_shift_${shift.shiftUuid}")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(
                    onClick = onEdit,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("edit_shift_${shift.shiftUuid}")
                ) {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = "تعديل الوردية ${shift.name}",
                        tint = EarnedBlue,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("تعديل", color = EarnedBlue, fontWeight = FontWeight.Bold)
                }
                TextButton(
                    onClick = onDelete,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("delete_shift_${shift.shiftUuid}")
                ) {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = "حذف أو أرشفة الوردية ${shift.name}",
                        tint = CrimsonRed,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("حذف", color = CrimsonRed, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WorkShiftFormDialog(
    initialShift: WorkShift?,
    onDismiss: () -> Unit,
    onSave: (WorkShift) -> Unit
) {
    val colors = LocalAppColors.current
    var name by remember(initialShift) { mutableStateOf(initialShift?.name.orEmpty()) }
    var startTime by remember(initialShift) { mutableStateOf(initialShift?.startTime ?: "08:00") }
    var endTime by remember(initialShift) { mutableStateOf(initialShift?.endTime ?: "16:00") }
    var selectedDays by remember(initialShift) {
        mutableStateOf(
            initialShift?.daysOfWeek
                ?: WorkScheduleResolver.ARABIC_WEEK_DAYS.map { it.first }.toSet()
        )
    }
    var formError by remember { mutableStateOf<String?>(null) }

    val previewDuration = remember(startTime, endTime) {
        ShiftCalculator.computeDurationHours(startTime, endTime)
    }
    val previewCrossesMidnight = remember(startTime, endTime) {
        val s = ShiftCalculator.parseTimeMinutes(startTime)
        val e = ShiftCalculator.parseTimeMinutes(endTime)
        s != null && e != null && e <= s
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            shape = com.example.ui.theme.AppDesignTokens.ShapeDialog,
            colors = CardDefaults.cardColors(containerColor = colors.surface),
            border = BorderStroke(1.dp, colors.border),
            modifier = Modifier
                .fillMaxWidth(com.example.ui.theme.AppDesignTokens.DialogWidthFraction)
                .widthIn(max = com.example.ui.theme.AppDesignTokens.DialogMaxWidthCompact)
                .imePadding()
                .padding(vertical = 12.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = if (initialShift == null) "إضافة وردية جديدة" else "تعديل الوردية",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.text
                )

                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        formError = null
                    },
                    label = { Text("اسم الوردية (مثال: الأولى، الصباحية، الليلية)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("shift_name_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = startTime,
                        onValueChange = {
                            startTime = it
                            formError = null
                        },
                        label = { Text("وقت البداية (HH:mm)") },
                        placeholder = { Text("08:00") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("shift_start_time_input")
                    )
                    OutlinedTextField(
                        value = endTime,
                        onValueChange = {
                            endTime = it
                            formError = null
                        },
                        label = { Text("وقت النهاية (HH:mm)") },
                        placeholder = { Text("16:00") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("shift_end_time_input")
                    )
                }

                if (previewDuration > 0.0) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = EmeraldGreen.copy(alpha = 0.10f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "المدة المحسوبة: ${ShiftCalculator.formatHours(previewDuration)} ساعة" +
                                if (previewCrossesMidnight) " (تعبر منتصف الليل لليوم التالي)" else "",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            color = EmeraldGreen,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                Text(
                    text = "أيام عمل الوردية:",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = colors.text
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WorkScheduleResolver.ARABIC_WEEK_DAYS.forEach { (dow, dayName) ->
                        val isSelected = dow in selectedDays
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                selectedDays = if (isSelected) selectedDays - dow else selectedDays + dow
                                formError = null
                            },
                            label = { Text(dayName) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = EarnedBlue.copy(alpha = 0.18f),
                                selectedLabelColor = EarnedBlue
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("shift_day_chip_$dow")
                        )
                    }
                }

                formError?.let { err ->
                    Text(
                        text = "⚠️ $err",
                        style = MaterialTheme.typography.bodySmall,
                        color = CrimsonRed,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                    ) {
                        Text("إلغاء", color = colors.text)
                    }
                    Button(
                        onClick = {
                            val candidate = (initialShift ?: WorkShift(
                                name = name,
                                startTime = startTime,
                                endTime = endTime,
                                daysOfWeek = selectedDays
                            )).copy(
                                name = name,
                                startTime = startTime,
                                endTime = endTime,
                                daysOfWeek = selectedDays
                            )
                            val check = ShiftCalculator.validateShift(candidate)
                            check.onSuccess { valid ->
                                onSave(valid)
                            }.onFailure { err ->
                                formError = err.message
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                        modifier = Modifier
                            .weight(1.3f)
                            .heightIn(min = 48.dp)
                            .testTag("save_work_shift_button")
                    ) {
                        Text("حفظ الوردية", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}
