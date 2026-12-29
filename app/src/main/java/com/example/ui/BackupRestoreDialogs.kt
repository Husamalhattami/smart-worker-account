package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.backup.BackupFileSummary
import com.example.backup.BackupManager
import com.example.backup.InspectedBackup
import com.example.backup.CloudBackupStatus
import com.example.ui.theme.AccentPurple
import com.example.ui.theme.AmberOrange
import com.example.ui.theme.AppDesignTokens
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.EarnedBlue
import com.example.ui.theme.EmeraldGreen
import com.example.ui.theme.RoyalBlue
import com.example.util.AppLanguage
import com.example.util.LanguageStrings
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun BackupDialog(
    appLanguage: String = "ar",
    isBusy: Boolean = false,
    canCreateBackup: Boolean = true,
    lastBackupInfo: BackupFileSummary? = null,
    savedBackups: List<File> = emptyList(),
    cloudBackupStatus: CloudBackupStatus? = null,
    onCloudBackupNow: (() -> Unit)? = null,
    onRestoreCloudBackup: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onSaveToPhone: () -> Unit,
    onExportSafBackup: () -> Unit = {},
    onShareBackup: () -> Unit,
    onRestoreFromFile: (File) -> Unit,
    onBrowseExternalFile: () -> Unit
) {
    val appLang = AppLanguage.fromCode(appLanguage)
    val strings = LanguageStrings(appLang)
    val dateFmt = remember { SimpleDateFormat("yyyy/MM/dd - hh:mm a", Locale("ar")) }

    Dialog(
        onDismissRequest = { if (!isBusy) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthRegular)
                .imePadding()
                .padding(vertical = 12.dp)
                .heightIn(max = 680.dp)
                .testTag("backup_dialog"),
            colors = CardDefaults.cardColors(containerColor = LocalAppColors.current.surface),
            shape = AppDesignTokens.ShapeDialog,
            border = BorderStroke(1.dp, LocalAppColors.current.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Inventory2,
                        contentDescription = null,
                        tint = AccentPurple,
                        modifier = Modifier.size(28.dp)
                    )
                    Column {
                        Text(
                            text = "النسخ الاحتياطي الشامل والاستعادة",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = LocalAppColors.current.text
                        )
                        Text(
                            text = "يحفظ جميع حسابات العمال ويدعم استعادة النسخ المحفوظة محلياً أو في السحابة بأمان",
                            style = MaterialTheme.typography.labelSmall,
                            color = LocalAppColors.current.textMuted
                        )
                    }
                }

                if (isBusy) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("backup_busy_indicator"),
                        color = EmeraldGreen
                    )
                    Text(
                        text = "⏳ جاري تنفيذ العملية بأمان، يرجى عدم إغلاق الشاشة...",
                        style = MaterialTheme.typography.bodySmall,
                        color = EarnedBlue,
                        fontWeight = FontWeight.Bold
                    )
                }

                if (lastBackupInfo != null) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = EmeraldGreen.copy(alpha = 0.1f),
                        border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("last_backup_summary_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "آخر نسخة تم تصديرها: ${lastBackupInfo.fileName}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = EmeraldGreen
                            )
                            Text(
                                text = "الحجم: ${BackupManager.formatFileSize(lastBackupInfo.sizeBytes)} • العمال: ${lastBackupInfo.workersCount} • العمليات: ${lastBackupInfo.operationsCount}",
                                style = MaterialTheme.typography.labelSmall,
                                color = LocalAppColors.current.text
                            )
                            Text(
                                text = "الوقت: ${dateFmt.format(Date(lastBackupInfo.createdAtMs))}",
                                style = MaterialTheme.typography.labelSmall,
                                color = LocalAppColors.current.textSub
                            )
                        }
                    }
                }

                if (cloudBackupStatus != null) {
                    val cloudColor = when (cloudBackupStatus.status) {
                        "SUCCESS" -> EmeraldGreen
                        "FAILED" -> CrimsonRed
                        else -> EarnedBlue
                    }
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = cloudColor.copy(alpha = 0.08f),
                        border = BorderStroke(1.dp, cloudColor.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("backup_dialog_cloud_status_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "☁️ النسخ الاحتياطي السحابي التلقائي (كل 48 ساعة)",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Bold,
                                color = cloudColor
                            )
                            val lastAtTxt = cloudBackupStatus.lastBackupAtMs?.let { dateFmt.format(Date(it)) } ?: "لم يتم الرفع بعد"
                            Text(
                                text = "آخر نسخة سحابية: $lastAtTxt",
                                style = MaterialTheme.typography.labelSmall,
                                color = LocalAppColors.current.text
                            )
                        }
                    }
                }

                if (canCreateBackup) {
                    HorizontalDivider(color = LocalAppColors.current.border.copy(alpha = 0.5f), thickness = 1.dp)

                    Text(
                        text = "📥 إنشاء ومشاركة نسخة احتياطية كاملة",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = EmeraldGreen,
                        modifier = Modifier.align(Alignment.Start)
                    )
                    Text(
                        text = "تشمل جميع العمال والعمليات وسجلات الرواتب والإجازات وأصناف القطع والإعدادات.",
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalAppColors.current.textSub,
                        textAlign = TextAlign.Start,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Button(
                        onClick = onSaveToPhone,
                        enabled = !isBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("backup_save_phone_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(imageVector = Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp), tint = Color.White)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "حفظ نسخة كاملة في الجوال",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }

                    OutlinedButton(
                        onClick = onExportSafBackup,
                        enabled = !isBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("backup_export_saf_button"),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, EmeraldGreen)
                    ) {
                        Icon(imageVector = Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp), tint = EmeraldGreen)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "تصدير إلى مجلد مخصص (SAF)",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            color = EmeraldGreen
                        )
                    }

                    Button(
                        onClick = onShareBackup,
                        enabled = !isBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("backup_share_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = AccentPurple),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(imageVector = Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp), tint = Color.White)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "مشاركة النسخة الاحتياطية",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                }

                HorizontalDivider(color = LocalAppColors.current.border.copy(alpha = 0.5f), thickness = 1.dp)

                Text(
                    text = "🔄 استعادة البيانات من نسخة محفوظة",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = EarnedBlue,
                    modifier = Modifier.align(Alignment.Start)
                )

                Button(
                    onClick = onBrowseExternalFile,
                    enabled = !isBusy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("backup_browse_saf_button"),
                    colors = ButtonDefaults.buttonColors(containerColor = RoyalBlue),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(imageVector = Icons.Default.Search, contentDescription = null, modifier = Modifier.size(20.dp), tint = Color.White)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "استعادة النسخة الاحتياطية من ملف",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }

                if (savedBackups.isNotEmpty()) {
                    Text(
                        text = "النسخ المحفوظة داخل مجلد التطبيق (${savedBackups.size}):",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = LocalAppColors.current.text,
                        modifier = Modifier.align(Alignment.Start)
                    )
                    savedBackups.take(6).forEach { file ->
                        val isGzipJson = file.name.endsWith(".json.gz", ignoreCase = true) || file.name.endsWith(".gz", ignoreCase = true)
                        val isZip = file.name.endsWith(".zip", ignoreCase = true)
                        val isPlainJson = file.name.endsWith(".json", ignoreCase = true)
                        Card(
                            colors = CardDefaults.cardColors(containerColor = EmeraldGreen.copy(alpha = 0.08f)),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, EmeraldGreen.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isBusy) { onRestoreFromFile(file) }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = file.name,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold,
                                        color = EmeraldGreen,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val dateStr = dateFmt.format(Date(file.lastModified()))
                                    val badge = when {
                                        isGzipJson -> "نسخة شاملة مضغوطة"
                                        isZip -> "أرشيف سابق"
                                        isPlainJson -> "ملف بيانات قديم"
                                        else -> "قاعدة بيانات مفردة"
                                    }
                                    Text(
                                        text = "$badge • $dateStr • ${BackupManager.formatFileSize(file.length())}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = LocalAppColors.current.textSub
                                    )
                                }
                                TextButton(
                                    onClick = { onRestoreFromFile(file) },
                                    enabled = !isBusy
                                ) {
                                    Text("استعادة", color = EmeraldGreen, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Button(
                    onClick = onDismiss,
                    enabled = !isBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = LocalAppColors.current.border.copy(alpha = 0.4f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text(strings.cancelBtn, color = LocalAppColors.current.text, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
fun BackupSelectionDialog(
    inspected: InspectedBackup,
    isBusy: Boolean = false,
    isAuthenticatedUser: Boolean = false,
    currentActiveWorker: String? = null,
    onConfirmRestore: (selectedWorkers: Set<String>?) -> Unit,
    onConfirmLegacyImport: ((targetWorkerName: String?) -> Unit)? = null,
    onCancel: () -> Unit
) {
    val dateFmt = remember { SimpleDateFormat("yyyy/MM/dd - hh:mm a", Locale("ar")) }

    if (isAuthenticatedUser &&
        onConfirmLegacyImport != null &&
        BackupManager.isEligibleForLegacyLocalImport(inspected)
    ) {
        when (inspected) {
            is InspectedBackup.SingleSqliteBackup -> {
                LegacyLocalBackupImportDialog(
                    displayName = inspected.displayName,
                    formatLabel = "قاعدة بيانات محلية قديمة (.db)",
                    sizeBytes = inspected.sizeBytes,
                    detectedWorkerName = inspected.detectedWorkerName ?: "غير محدد",
                    currency = inspected.currency,
                    workMode = inspected.workMode,
                    monthlySalary = inspected.monthlySalary,
                    transactionsCount = inspected.transactionsCount,
                    salaryHistoriesCount = inspected.salaryHistoriesCount,
                    leavesCount = inspected.leavesCount,
                    pieceTypesCount = inspected.pieceTypesCount,
                    currentActiveWorker = currentActiveWorker,
                    isBusy = isBusy,
                    onConfirmImport = onConfirmLegacyImport,
                    onCancel = onCancel
                )
                return
            }
            is InspectedBackup.LegacyJsonBackup -> {
                LegacyLocalBackupImportDialog(
                    displayName = inspected.displayName,
                    formatLabel = "ملف بيانات محلي قديم (.json)",
                    sizeBytes = inspected.sizeBytes,
                    detectedWorkerName = inspected.detectedWorkerName,
                    currency = inspected.currency,
                    workMode = inspected.workMode,
                    monthlySalary = inspected.monthlySalary,
                    transactionsCount = inspected.transactionsCount,
                    salaryHistoriesCount = inspected.salaryHistoriesCount,
                    leavesCount = inspected.leavesCount,
                    pieceTypesCount = inspected.pieceTypesCount,
                    currentActiveWorker = currentActiveWorker,
                    isBusy = isBusy,
                    onConfirmImport = onConfirmLegacyImport,
                    onCancel = onCancel
                )
                return
            }
            else -> Unit
        }
    }

    when (inspected) {
        is InspectedBackup.SingleSqliteBackup -> {
            AlertDialog(
                onDismissRequest = { if (!isBusy) onCancel() },
                icon = {
                    Icon(
                        imageVector = Icons.Default.RestorePage,
                        contentDescription = null,
                        tint = EarnedBlue,
                        modifier = Modifier.size(34.dp)
                    )
                },
                title = {
                    Text(
                        text = "تأكيد استعادة قاعدة البيانات (.db)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = LocalAppColors.current.text
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "الملف: ${inspected.displayName}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            color = LocalAppColors.current.text
                        )
                        Text(
                            text = "• العامل المكتشف: ${inspected.detectedWorkerName ?: "الحساب الافتراضي / النشط"}\n" +
                                "• العملة: ${inspected.currency}\n" +
                                "• العمليات والأنشطة: ${inspected.operationsCount}\n" +
                                "• الحجم: ${BackupManager.formatFileSize(inspected.sizeBytes)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalAppColors.current.textSub
                        )
                        Surface(
                            color = AmberOrange.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "سيتم التحقق من سلامة القاعدة ثم استعادتها مع الحفاظ على باقي الحسابات والتراجع التلقائي إذا حدث أي خطأ.",
                                style = MaterialTheme.typography.labelSmall,
                                color = AmberOrange,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { onConfirmRestore(null) },
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = EarnedBlue),
                        modifier = Modifier.testTag("confirm_single_restore_button")
                    ) {
                        Text("نعم، استعادة الآن", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = onCancel, enabled = !isBusy) {
                        Text("إلغاء", color = LocalAppColors.current.textSub)
                    }
                },
                containerColor = LocalAppColors.current.surface,
                titleContentColor = LocalAppColors.current.text,
                textContentColor = LocalAppColors.current.textSub,
                shape = AppDesignTokens.ShapeDialog
            )
        }

        is InspectedBackup.MultiWorkerZipBackup -> {
            MultiWorkerRestoreSelectionDialog(
                displayName = inspected.displayName,
                sizeBytes = inspected.sizeBytes,
                createdAtMs = inspected.createdAtMs,
                workers = inspected.workers,
                subtitleBadge = "نسخة أرشيف شاملة",
                isBusy = isBusy,
                dateFmt = dateFmt,
                onConfirmRestore = onConfirmRestore,
                onCancel = onCancel
            )
        }

        is InspectedBackup.MultiWorkerGzipJsonBackup -> {
            MultiWorkerRestoreSelectionDialog(
                displayName = inspected.displayName,
                sizeBytes = inspected.sizeBytes,
                createdAtMs = inspected.payload.createdAtMs,
                workers = inspected.workers,
                subtitleBadge = "نسخة شاملة مضغوطة — دمج ذكي ومنع التكرار",
                isBusy = isBusy,
                dateFmt = dateFmt,
                onConfirmRestore = onConfirmRestore,
                onCancel = onCancel
            )
        }

        is InspectedBackup.LegacyJsonBackup -> {
            AlertDialog(
                onDismissRequest = { if (!isBusy) onCancel() },
                icon = {
                    Icon(
                        imageVector = Icons.Default.RestorePage,
                        contentDescription = null,
                        tint = EarnedBlue,
                        modifier = Modifier.size(34.dp)
                    )
                },
                title = {
                    Text(
                        text = "تأكيد استعادة نسخة JSON",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = LocalAppColors.current.text
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "الملف: ${inspected.displayName}",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            color = LocalAppColors.current.text
                        )
                        Text(
                            text = "• العامل المكتشف: ${inspected.detectedWorkerName}\n" +
                                "• العملة: ${inspected.currency}\n" +
                                "• العمليات: ${inspected.transactionsCount} • أصناف القطع: ${inspected.pieceTypesCount}\n" +
                                "• الحجم: ${BackupManager.formatFileSize(inspected.sizeBytes)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalAppColors.current.textSub
                        )
                        Surface(
                            color = AmberOrange.copy(alpha = 0.14f),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = "سيتم استيراد البيانات وإعادة بناء قاعدة العامل بأمان مع التراجع التلقائي عند حدوث أي خطأ.",
                                style = MaterialTheme.typography.labelSmall,
                                color = AmberOrange,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { onConfirmRestore(null) },
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(containerColor = EarnedBlue),
                        modifier = Modifier.testTag("confirm_single_restore_button")
                    ) {
                        Text("نعم، استعادة الآن", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                },
                dismissButton = {
                    TextButton(onClick = onCancel, enabled = !isBusy) {
                        Text("إلغاء", color = LocalAppColors.current.textSub)
                    }
                },
                containerColor = LocalAppColors.current.surface,
                titleContentColor = LocalAppColors.current.text,
                textContentColor = LocalAppColors.current.textSub,
                shape = AppDesignTokens.ShapeDialog
            )
        }
    }
}

@Composable
private fun LegacyLocalBackupImportDialog(
    displayName: String,
    formatLabel: String,
    sizeBytes: Long,
    detectedWorkerName: String,
    currency: String,
    workMode: String,
    monthlySalary: Double,
    transactionsCount: Int,
    salaryHistoriesCount: Int,
    leavesCount: Int,
    pieceTypesCount: Int,
    currentActiveWorker: String?,
    isBusy: Boolean,
    onConfirmImport: (targetWorkerName: String?) -> Unit,
    onCancel: () -> Unit
) {
    val cleanActive = currentActiveWorker?.trim()?.takeIf { it.isNotBlank() }
    val cleanDetected = detectedWorkerName.trim().takeIf { it.isNotBlank() && it != "غير محدد" }
    val hasDistinctDetected = cleanActive != null && cleanDetected != null && !cleanActive.equals(cleanDetected, ignoreCase = true)

    var confirmedChecked by remember(displayName) { mutableStateOf(false) }
    var mergeIntoActive by remember(displayName, cleanActive) { mutableStateOf(true) }
    val workModeLabel = if (workMode.equals("PIECE", ignoreCase = true)) "بالقطعة" else "شهري"
    val totalRecords = transactionsCount + salaryHistoriesCount + leavesCount + pieceTypesCount

    Dialog(
        onDismissRequest = { if (!isBusy) onCancel() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthRegular)
                .imePadding()
                .testTag("legacy_backup_import_dialog"),
            shape = AppDesignTokens.ShapeDialog,
            color = LocalAppColors.current.surface,
            border = BorderStroke(1.dp, LocalAppColors.current.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Inventory2,
                        contentDescription = null,
                        tint = AmberOrange,
                        modifier = Modifier.size(30.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "استيراد نسخة محلية قديمة",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = LocalAppColors.current.text
                        )
                        Text(
                            text = "$formatLabel • ${BackupManager.formatFileSize(sizeBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = LocalAppColors.current.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                // Clear badge: no cloud owner identity
                Surface(
                    color = AmberOrange.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, AmberOrange.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = null,
                            tint = AmberOrange,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "هذه النسخة أُنشئت بإصدار محلي قديم بدون هوية مالك سحابية. لن تُستخدم لتجاوز حماية الحسابات، وسيتم ربط بياناتها بحسابك الحالي بعد تأكيدك فقط.",
                            style = MaterialTheme.typography.labelSmall,
                            color = LocalAppColors.current.text
                        )
                    }
                }

                // Preview card
                Surface(
                    color = LocalAppColors.current.bg,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, LocalAppColors.current.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("legacy_backup_preview_card")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "معاينة بيانات النسخة قبل الاستيراد",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = EarnedBlue
                        )
                        Text(
                            text = "الملف: $displayName",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold,
                            color = LocalAppColors.current.text,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "• العامل المكتشف: ${cleanDetected ?: "غير محدد"}\n" +
                                "• العملة: $currency  •  النظام: $workModeLabel" +
                                (if (monthlySalary > 0.0) "\n• الراتب الأساسي: ${String.format(Locale.US, "%,.0f", monthlySalary)}" else ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalAppColors.current.textSub
                        )
                        HorizontalDivider(color = LocalAppColors.current.border)
                        Text(
                            text = "• العمليات: $transactionsCount   • سجل الرواتب: $salaryHistoriesCount\n" +
                                "• الإجازات: $leavesCount   • أصناف القطع: $pieceTypesCount\n" +
                                "• إجمالي السجلات: $totalRecords",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = LocalAppColors.current.text
                        )
                    }
                }

                // Target selector when detected worker name differs from active worker
                if (hasDistinctDetected) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "وجهة الاستيراد:",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = LocalAppColors.current.text
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = mergeIntoActive,
                                onClick = { mergeIntoActive = true },
                                label = {
                                    Text(
                                        text = "دمج في الحالي ($cleanActive)",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("legacy_target_active_chip")
                            )
                            FilterChip(
                                selected = !mergeIntoActive,
                                onClick = { mergeIntoActive = false },
                                label = {
                                    Text(
                                        text = "باسم النسخة ($cleanDetected)",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("legacy_target_detected_chip")
                            )
                        }
                    }
                }

                // Non-destructive safety notice
                Surface(
                    color = EmeraldGreen.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "• لن يتم حذف أو استبدال بياناتك الحالية أو إعداداتك.\n• يتم تخطي السجلات المكررة تلقائياً.\n• يبقى الملف الأصلي على جهازك دون أي تعديل.",
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalAppColors.current.text,
                        modifier = Modifier.padding(10.dp)
                    )
                }

                // Explicit confirmation checkbox
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable(enabled = !isBusy) { confirmedChecked = !confirmedChecked }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = confirmedChecked,
                        onCheckedChange = { confirmedChecked = it },
                        enabled = !isBusy,
                        modifier = Modifier.testTag("legacy_import_confirm_checkbox")
                    )
                    Text(
                        text = "أؤكد أن هذه النسخة تخصني وأرغب في استيراد بياناتها ودمجها مع حسابي الحالي.",
                        style = MaterialTheme.typography.bodySmall,
                        color = LocalAppColors.current.text,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onCancel,
                        enabled = !isBusy,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("cancel_legacy_import_button")
                    ) {
                        Text("إلغاء", color = LocalAppColors.current.textSub)
                    }
                    Button(
                        onClick = {
                            val chosenTarget = when {
                                hasDistinctDetected && !mergeIntoActive -> cleanDetected
                                else -> cleanActive ?: cleanDetected
                            }
                            onConfirmImport(chosenTarget)
                        },
                        enabled = !isBusy && confirmedChecked,
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1.5f)
                            .heightIn(min = 48.dp)
                            .testTag("confirm_legacy_import_button")
                    ) {
                        Text(
                            text = if (isBusy) "جارٍ الاستيراد..." else "تأكيد الاستيراد الآمن",
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MultiWorkerRestoreSelectionDialog(
    displayName: String,
    sizeBytes: Long,
    createdAtMs: Long,
    workers: List<com.example.backup.BackupWorkerEntry>,
    subtitleBadge: String,
    isBusy: Boolean,
    dateFmt: SimpleDateFormat,
    onConfirmRestore: (selectedWorkers: Set<String>?) -> Unit,
    onCancel: () -> Unit
) {
    val selectedWorkers = remember(displayName, workers) {
        mutableStateMapOf<String, Boolean>().apply {
            workers.forEach { put(it.workerName, true) }
        }
    }
    val selectedCount = selectedWorkers.count { it.value }

    Dialog(
        onDismissRequest = { if (!isBusy) onCancel() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(AppDesignTokens.DialogWidthFraction)
                .widthIn(max = AppDesignTokens.DialogMaxWidthRegular)
                .imePadding()
                .testTag("backup_worker_selection_dialog"),
            shape = AppDesignTokens.ShapeDialog,
            color = LocalAppColors.current.surface,
            border = BorderStroke(1.dp, LocalAppColors.current.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Default.Restore, contentDescription = null, tint = EmeraldGreen, modifier = Modifier.size(28.dp))
                    Column {
                        Text(
                            text = "استعادة نسخة احتياطية شاملة",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = LocalAppColors.current.text
                        )
                        Text(
                            text = "$displayName • ${BackupManager.formatFileSize(sizeBytes)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = LocalAppColors.current.textMuted
                        )
                    }
                }

                Surface(
                    color = LocalAppColors.current.bg,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, LocalAppColors.current.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = subtitleBadge,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = EarnedBlue
                        )
                        Text(
                            text = "تاريخ النسخة: ${dateFmt.format(Date(createdAtMs))}",
                            style = MaterialTheme.typography.bodySmall,
                            color = LocalAppColors.current.text
                        )
                        Text(
                            text = "الحسابات المشمولة: ${workers.size} حسابات عمال",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Bold,
                            color = EmeraldGreen
                        )
                    }
                }

                Button(
                    onClick = { onConfirmRestore(null) },
                    enabled = !isBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .testTag("restore_all_workers_button")
                ) {
                    Icon(Icons.Default.DoneAll, contentDescription = null, tint = Color.White)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "استعادة جميع الحسابات (${workers.size})",
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                }

                HorizontalDivider(color = LocalAppColors.current.border)

                Text(
                    text = "أو اختر عمالاً محددين فقط للاستعادة:",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = LocalAppColors.current.text
                )

                workers.forEach { w ->
                    val isChecked = selectedWorkers[w.workerName] == true
                    val opsTotal = w.transactionsCount + w.salaryHistoriesCount + w.leavesCount + w.pieceTypesCount
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (isChecked) EarnedBlue.copy(alpha = 0.08f) else LocalAppColors.current.bg,
                        border = BorderStroke(1.dp, if (isChecked) EarnedBlue else LocalAppColors.current.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !isBusy) {
                                selectedWorkers[w.workerName] = !isChecked
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = isChecked,
                                onCheckedChange = { selectedWorkers[w.workerName] = it },
                                enabled = !isBusy
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = w.workerName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = LocalAppColors.current.text
                                )
                                Text(
                                    text = "${w.currency} • $opsTotal عملية",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = LocalAppColors.current.textSub
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = onCancel,
                        enabled = !isBusy,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                    ) {
                        Text("إلغاء", color = LocalAppColors.current.textSub)
                    }
                    Button(
                        onClick = {
                            val chosen = selectedWorkers.filterValues { it }.keys.toSet()
                            onConfirmRestore(chosen)
                        },
                        enabled = !isBusy && selectedCount > 0,
                        colors = ButtonDefaults.buttonColors(containerColor = EarnedBlue),
                        modifier = Modifier
                            .weight(1.4f)
                            .heightIn(min = 48.dp)
                            .testTag("restore_selected_workers_button")
                    ) {
                        Text(
                            text = "استعادة المحدد ($selectedCount)",
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}
