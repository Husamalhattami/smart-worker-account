package com.example.ui

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.LockPerson
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WorkspacePremium
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.backup.CloudBackupStatus
import com.example.sync.AccountStatus
import com.example.sync.AccountTier
import com.example.sync.LocalAccountEntity
import com.example.sync.SyncManager
import com.example.ui.theme.AmberOrange
import com.example.ui.theme.CrimsonRed
import com.example.ui.theme.EarnedBlue
import com.example.ui.theme.EmeraldGreen
import com.example.util.InviteReferralHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AccountSyncDialog(
    account: LocalAccountEntity?,
    pendingCount: Int,
    isSyncing: Boolean,
    onSyncNow: () -> Unit,
    onSaveProfile: (String, String) -> Unit,
    isRecovering: Boolean = false,
    onRecoverFromCloud: () -> Unit = {},
    onOpenAuth: () -> Unit = {},
    onOpenPlans: () -> Unit = {},
    onOpenAdminDashboard: () -> Unit = {},
    onSignOut: () -> Unit = {},
    workersCount: Int = 1,
    cloudBackupStatus: CloudBackupStatus? = null,
    myInviteCode: String = "",
    onTriggerCloudBackup: () -> Unit = {},
    onRestoreCloudBackup: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val effectiveInviteCode = remember(myInviteCode, account?.localUserId) {
        myInviteCode.ifBlank {
            account?.localUserId?.takeIf { it.isNotBlank() }?.let { InviteReferralHelper.codeForUser(it) }.orEmpty()
        }
    }
    var inviteCopied by remember { mutableStateOf(false) }
    val effectiveStatus = SyncManager.evaluateEffectiveLocalAccess(context, account)
    val remainingDays = SyncManager.remainingTrialOrAccessDays(context, account)
    val dateFmt = remember { SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US) }
    val dayFmt = remember { SimpleDateFormat("yyyy/MM/dd", Locale.US) }

    var displayNameInput by remember(account?.displayName) {
        mutableStateOf(InviteReferralHelper.cleanDisplayName(account?.displayName.orEmpty()))
    }
    var contactInput by remember(account?.contactInfo, account?.email, account?.phone) {
        mutableStateOf(
            account?.contactInfo?.ifBlank { account.email.ifBlank { account.phone } }.orEmpty()
        )
    }

    val statusColor = when (effectiveStatus) {
        AccountStatus.ACTIVE -> EmeraldGreen
        AccountStatus.TRIAL -> EarnedBlue
        AccountStatus.GRACE_PERIOD, AccountStatus.PENDING_PAYMENT -> AmberOrange
        AccountStatus.EXPIRED, AccountStatus.SUSPENDED, AccountStatus.BLOCKED -> CrimsonRed
        else -> EmeraldGreen
    }

    val statusArabic = when (effectiveStatus) {
        AccountStatus.ACTIVE -> "مفعّل ($remainingDays يوم متبقي)"
        AccountStatus.TRIAL -> "فترة مجانية ($remainingDays يوم متبقي)"
        AccountStatus.GRACE_PERIOD -> "فترة سماح ($remainingDays يوم متبقي)"
        AccountStatus.PENDING_PAYMENT -> "بانتظار تأكيد الدفع"
        AccountStatus.EXPIRED -> "منتهي الصلاحية"
        AccountStatus.SUSPENDED -> "موقوف مؤقتاً"
        AccountStatus.BLOCKED -> "محظور"
        else -> effectiveStatus
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 540.dp)
                .testTag("account_sync_dialog"),
            shape = RoundedCornerShape(24.dp),
            color = LocalAppColors.current.surface,
            border = BorderStroke(1.dp, LocalAppColors.current.border)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = if (account?.accountLinked == true) Icons.Default.CloudDone else Icons.Default.CloudQueue,
                            contentDescription = null,
                            tint = statusColor,
                            modifier = Modifier.size(28.dp)
                        )
                        Column {
                            Text(
                                text = "الحساب والمزامنة السحابية",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = LocalAppColors.current.text
                            )
                            Text(
                                text = if (account?.isAuthenticatedUser == true) {
                                    "حساب مركزي موثق (متزامن)"
                                } else if (account?.accountLinked == true) {
                                    "مرتبط بالسحابة (يعمل دون إنترنت)"
                                } else {
                                    "حساب محلي بانتظار أول اتصال"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalAppColors.current.textMuted
                            )
                        }
                    }
                    TextButton(onClick = onDismiss) {
                        Text("إغلاق", color = LocalAppColors.current.textSub)
                    }
                }

                // Status & Trial Summary Card
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = statusColor.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, statusColor.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = statusColor, modifier = Modifier.size(18.dp))
                            Text(
                                text = "حالة الحساب: $statusArabic",
                                fontWeight = FontWeight.Bold,
                                color = statusColor,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        if (account != null) {
                            if (account.trialOperationsLimit > 0 && effectiveStatus == AccountStatus.TRIAL) {
                                val used = account.trialOperationsUsed.coerceAtMost(account.trialOperationsLimit)
                                Text(
                                    text = "استهلاك العمليات التجريبية: $used من ${account.trialOperationsLimit}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LocalAppColors.current.text
                                )
                                LinearProgressIndicator(
                                    progress = { used.toFloat() / account.trialOperationsLimit.toFloat().coerceAtLeast(1f) },
                                    modifier = Modifier.fillMaxWidth(),
                                    color = statusColor
                                )
                            }
                            val maxWorkers = SyncManager.getMaxAllowedWorkers(account)
                            val tierAr = if (account.accountTier.equals(AccountTier.ENTERPRISE, ignoreCase = true)) {
                                "حساب مؤسسة ($workersCount / $maxWorkers عمال)"
                            } else {
                                "حساب فردي (عامل واحد)"
                            }
                            Text(
                                text = "نوع الحساب: $tierAr",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold,
                                color = EarnedBlue
                            )
                            Text(
                                text = "تاريخ بدء التجربة: ${dayFmt.format(Date(account.trialStartedAt))}",
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalAppColors.current.textSub
                            )
                            Text(
                                text = "ساري حتى تاريخ: ${dayFmt.format(Date(account.accessUntil))}",
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalAppColors.current.text
                            )
                            Text(
                                text = "العمليات بالانتظار (sync_queue): $pendingCount عملية",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (pendingCount > 0) AmberOrange else EmeraldGreen,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "آخر مزامنة: ${account.lastSyncAt?.let { dateFmt.format(Date(it)) } ?: "لم تتم بعد"}",
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalAppColors.current.textMuted
                            )
                            Text(
                                text = "معرف الحساب المحلي: ${account.localUserId.take(12)}...",
                                style = MaterialTheme.typography.labelSmall,
                                color = LocalAppColors.current.textMuted
                            )
                            Text(
                                text = "معرف الجهاز: ${account.deviceId.take(12)}... • v${account.appVersion}",
                                style = MaterialTheme.typography.labelSmall,
                                color = LocalAppColors.current.textMuted
                            )
                        }
                    }
                }

                if (effectiveInviteCode.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = EarnedBlue.copy(alpha = 0.08f),
                        border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("user_invite_code_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(Icons.Default.CardGiftcard, contentDescription = null, tint = EarnedBlue, modifier = Modifier.size(20.dp))
                                Text(
                                    text = "رمز الدعوة والمكافآت الخاص بك",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold,
                                    color = EarnedBlue
                                )
                            }
                            Text(
                                text = "شارك هذا الرمز مع أصدقائك عند التسجيل ليظهر للإدارة أنهم سجلوا عن طريقك وتستحق المكافأة.",
                                style = MaterialTheme.typography.bodySmall,
                                color = LocalAppColors.current.textSub
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = LocalAppColors.current.surface,
                                    border = BorderStroke(1.dp, EarnedBlue.copy(alpha = 0.5f))
                                ) {
                                    Text(
                                        text = effectiveInviteCode,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = LocalAppColors.current.text,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(effectiveInviteCode))
                                            inviteCopied = true
                                        },
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("copy_invite_code_button")
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = "نسخ رمز الدعوة", modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(if (inviteCopied) "تم النسخ" else "نسخ", style = MaterialTheme.typography.labelSmall)
                                    }
                                    Button(
                                        onClick = {
                                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(
                                                    Intent.EXTRA_TEXT,
                                                    "حمّل تطبيق حساب العامل الذكي لإدارة حسابات العمال والمستحقات بسهولة، واستخدم كود الدعوة الخاص بي عند إنشاء حسابك السحابي: $effectiveInviteCode"
                                                )
                                            }
                                            context.startActivity(Intent.createChooser(shareIntent, "مشاركة رمز الدعوة"))
                                        },
                                        colors = ButtonDefaults.buttonColors(containerColor = EarnedBlue),
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("share_invite_code_button")
                                    ) {
                                        Icon(Icons.Default.Share, contentDescription = "مشاركة رمز الدعوة", modifier = Modifier.size(16.dp), tint = Color.White)
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("مشاركة", color = Color.White, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }

                if (cloudBackupStatus != null) {
                    val isCloudBackupRunning = cloudBackupStatus.status == "RUNNING" || cloudBackupStatus.status == "IN_PROGRESS"
                    val bColor = when (cloudBackupStatus.status) {
                        "SUCCESS" -> EmeraldGreen
                        "FAILED" -> CrimsonRed
                        "RUNNING", "IN_PROGRESS" -> EarnedBlue
                        else -> LocalAppColors.current.textSub
                    }
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = LocalAppColors.current.bg,
                        border = BorderStroke(1.dp, bColor.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("cloud_backup_status_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "النسخ السحابي الموحد (.json.gz) — تلقائي كل 48 ساعة",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = LocalAppColors.current.text
                            )
                            val lastAtTxt = cloudBackupStatus.lastBackupAtMs?.let { dateFmt.format(Date(it)) } ?: "لم يتم الرفع بعد"
                            val statusText = when (cloudBackupStatus.status) {
                                "SUCCESS" -> "مكتمل وآمن"
                                "FAILED" -> "فشل آخر رفع: ${cloudBackupStatus.lastError}"
                                "RUNNING", "IN_PROGRESS" -> "جاري الرفع الآن..."
                                else -> "بانتظار أول نسخة"
                            }
                            Text(
                                text = "الحالة: $statusText • آخر نسخة: $lastAtTxt",
                                style = MaterialTheme.typography.bodySmall,
                                color = bColor
                            )
                            if (account?.isAuthenticatedUser == true) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = onTriggerCloudBackup,
                                        enabled = !isCloudBackupRunning && !isRecovering,
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("manual_cloud_backup_button")
                                    ) {
                                        Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("نسخ سحابي الآن", style = MaterialTheme.typography.labelMedium)
                                    }
                                    OutlinedButton(
                                        onClick = onRestoreCloudBackup,
                                        enabled = !isCloudBackupRunning && !isRecovering,
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("restore_cloud_backup_storage_button")
                                    ) {
                                        Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("استعادة من السحابة", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }
                    }
                }

                // Auth & Subscription Navigation Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    FilledTonalButton(
                        onClick = onOpenAuth,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("open_auth_from_sync_button")
                    ) {
                        Icon(Icons.Default.LockPerson, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("الحساب / استعادة")
                    }

                    FilledTonalButton(
                        onClick = onOpenPlans,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("open_plans_from_sync_button")
                    ) {
                        Icon(Icons.Default.WorkspacePremium, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("الباقات والاشتراك")
                    }
                }

                if (account?.isAdmin == true && account.isAuthenticatedUser) {
                    Button(
                        onClick = onOpenAdminDashboard,
                        colors = ButtonDefaults.buttonColors(containerColor = EarnedBlue),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("account_sync_admin_dashboard_button")
                    ) {
                        Icon(Icons.Default.AdminPanelSettings, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("إدارة النظام", fontWeight = FontWeight.Bold, color = Color.White)
                    }
                }

                if (account?.isAuthenticatedUser == true) {
                    Button(
                        onClick = onRecoverFromCloud,
                        enabled = !isRecovering && !isSyncing,
                        colors = ButtonDefaults.buttonColors(containerColor = EarnedBlue),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("recover_cloud_accounts_button")
                    ) {
                        if (isRecovering) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("جاري استعادة الحسابات...", color = Color.White, fontWeight = FontWeight.Bold)
                        } else {
                            Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp), tint = Color.White)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("استعادة الحسابات من السحابة", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }

                    OutlinedButton(
                        onClick = onSignOut,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("sign_out_cloud_button")
                    ) {
                        Icon(Icons.Default.Logout, contentDescription = null, tint = CrimsonRed, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("تسجيل الخروج من الحساب السحابي", color = CrimsonRed)
                    }
                } else {
                    OutlinedButton(
                        onClick = onRecoverFromCloud,
                        enabled = !isRecovering && !isSyncing,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("recover_cloud_accounts_button")
                    ) {
                        Icon(Icons.Default.CloudDownload, contentDescription = null, tint = EarnedBlue, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("استعادة الحسابات من السحابة", color = EarnedBlue, fontWeight = FontWeight.Bold)
                    }
                }

                // Optional Profile Details
                OutlinedTextField(
                    value = displayNameInput,
                    onValueChange = { displayNameInput = it },
                    label = { Text("الاسم (اختياري)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cloud_profile_name_input")
                )

                OutlinedTextField(
                    value = contactInput,
                    onValueChange = { contactInput = it },
                    label = { Text("رقم الهاتف أو البريد الإلكتروني (اختياري)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cloud_profile_contact_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = { onSaveProfile(displayNameInput, contactInput) },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("save_cloud_profile_button")
                    ) {
                        Text("حفظ البيانات")
                    }

                    Button(
                        onClick = onSyncNow,
                        enabled = !isSyncing,
                        colors = ButtonDefaults.buttonColors(containerColor = EmeraldGreen),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("manual_sync_now_button")
                    ) {
                        if (isSyncing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = Color.White
                            )
                        } else {
                            Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("مزامنة الآن")
                        }
                    }
                }
            }
        }
    }
}
