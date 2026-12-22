package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.SalarySettings
import com.example.data.Transaction
import com.example.sync.AccountStatus
import com.example.sync.AccountTier
import com.example.sync.CachedPlanEntity
import com.example.sync.LocalAccountEntity
import com.example.sync.SyncManager
import com.example.ui.SubscriptionPaywallDialog
import com.example.util.PdfPrintHelper
import com.example.util.SalaryCalculationEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.URLDecoder
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PdfTotalAndCustomEnterpriseAndReferralMigrationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun extractFinalTotalRowHtml(html: String): String {
        val marker = """<tr class="final-total-row""""
        val start = html.indexOf(marker)
        assertTrue("Expected final-total-row in PDF HTML", start >= 0)
        val end = html.indexOf("</tr>", start)
        assertTrue("Expected closing </tr> for final-total-row", end > start)
        return html.substring(start, end + 5)
    }

    private fun countTdCells(rowHtml: String): Int {
        return Regex("<td\\b").findAll(rowHtml).count()
    }

    @Test
    fun pdfFinalTotalRowShowsOnlyTotalAmountAndDirectionalLabelForPositiveNegativeAndZeroBalances() {
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.NOVEMBER, 1, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val day1 = cal.timeInMillis
        val day5 = day1 + 4L * 86_400_000L

        // 1. Positive balance -> الإجمالي لكم
        val posSettings = SalarySettings(
            id = 1,
            employeeName = "سالم",
            monthlySalary = 150_000.0,
            startWorkDate = day1,
            currency = "ريال يمني",
            standardSpendingAmount = 0.0,
            isSpendingDeductedFromSalary = true
        )
        val posTxs = listOf(
            Transaction(id = 1, clientUuid = "p1", type = "DRAW", amount = 5_000.0, timestamp = day1)
        )
        val posMetrics = SalaryCalculationEngine.calculateSalaryMetrics(posSettings, posTxs, nowMs = day5)
        assertTrue("Precondition: positive net balance", posMetrics.netBalance > 0.0)

        val posHtml = PdfPrintHelper.buildSalaryReportHtml(
            settings = posSettings,
            transactions = posTxs,
            metrics = posMetrics,
            nowMs = day5
        )
        val posRow = extractFinalTotalRowHtml(posHtml)
        assertEquals("Final total row must have ONLY 2 cells (label + amount)", 2, countTdCells(posRow))
        assertTrue("Positive balance row must show الإجمالي لكم", posRow.contains("الإجمالي لكم"))
        assertFalse("Positive balance row must NOT show الإجمالي عليكم", posRow.contains("الإجمالي عليكم"))
        assertFalse("Final row must NOT repeat draws detail", posRow.contains("-5,000"))

        // 2. Negative balance -> الإجمالي عليكم
        val negSettings = SalarySettings(
            id = 1,
            employeeName = "علي",
            monthlySalary = 30_000.0,
            startWorkDate = day1,
            currency = "ريال يمني",
            standardSpendingAmount = 0.0,
            isSpendingDeductedFromSalary = true
        )
        val negTxs = listOf(
            Transaction(id = 2, clientUuid = "n1", type = "DRAW", amount = 25_000.0, timestamp = day1),
            Transaction(id = 3, clientUuid = "n2", type = "SPENDING", amount = 10_000.0, timestamp = day1),
            Transaction(id = 4, clientUuid = "n3", type = "ABSENCE", amount = 1_000.0, timestamp = day1)
        )
        val negMetrics = SalaryCalculationEngine.calculateSalaryMetrics(negSettings, negTxs, nowMs = day1 + 86_400_000L)
        assertTrue("Precondition: negative net balance", negMetrics.netBalance < 0.0)

        val negHtml = PdfPrintHelper.buildSalaryReportHtml(
            settings = negSettings,
            transactions = negTxs,
            metrics = negMetrics,
            nowMs = day1 + 86_400_000L
        )
        val negRow = extractFinalTotalRowHtml(negHtml)
        assertEquals("Final total row must have ONLY 2 cells (label + amount)", 2, countTdCells(negRow))
        assertTrue("Negative balance row must show الإجمالي عليكم", negRow.contains("الإجمالي عليكم"))
        assertFalse("Negative balance row must NOT show الإجمالي لكم", negRow.contains("الإجمالي لكم"))
        assertFalse("Final row must NOT repeat draws detail", negRow.contains("-25,000"))
        assertFalse("Final row must NOT repeat spending detail", negRow.contains("-10,000"))

        // 3. Zero balance -> balanced label
        val zeroSettings = SalarySettings(
            id = 1,
            employeeName = "صفر",
            monthlySalary = 30_000.0,
            startWorkDate = day1,
            currency = "ريال يمني",
            standardSpendingAmount = 0.0,
            isSpendingDeductedFromSalary = true
        )
        val zeroTxs = listOf(
            Transaction(id = 5, clientUuid = "z1", type = "DRAW", amount = 1_000.0, timestamp = day1)
        )
        val zeroNow = day1 + 86_400_000L
        val zeroMetrics = SalaryCalculationEngine.calculateSalaryMetrics(zeroSettings, zeroTxs, nowMs = zeroNow)
        assertEquals(0.0, zeroMetrics.netBalance, 0.01)
        val zeroHtml = PdfPrintHelper.buildSalaryReportHtml(
            settings = zeroSettings,
            transactions = zeroTxs,
            metrics = zeroMetrics,
            nowMs = zeroNow
        )
        val zeroRow = extractFinalTotalRowHtml(zeroHtml)
        assertEquals(2, countTdCells(zeroRow))
        assertTrue(zeroRow.contains("الحساب متطابق"))
    }

    @Test
    fun customEnterpriseWhatsAppUrlBuildsCompleteMessageAndRejectsMissingAdminNumber() {
        val account = LocalAccountEntity(
            localUserId = "LOC-ENT-10",
            supabaseUserId = "supa-ent-999",
            deviceId = "dev-1",
            displayName = "أحمد المدير",
            accountStatus = AccountStatus.ACTIVE,
            trialStartedAt = 1_000L,
            accessUntil = 9_999_999_999_000L,
            appVersion = "2.2",
            createdAt = 1_000L,
            accountTier = AccountTier.ENTERPRISE,
            maxWorkers = 10,
            activePlanName = "باقة المؤسسات الذهبية",
            adminWhatsappNumber = "+967 778 383 570"
        )

        val url = SyncManager.buildEnterpriseCustomWhatsAppUrl(
            account = account,
            enterpriseName = "شركة النور للتجارة",
            requestedExtraWorkers = 5
        )
        assertNotNull(url)
        assertTrue(url!!.startsWith("https://wa.me/967778383570?text="))
        val decoded = URLDecoder.decode(url.substringAfter("?text="), "UTF-8")
        assertTrue(decoded.contains("زيادة عدد العمال المسموح بهم"))
        assertTrue(decoded.contains("شركة النور للتجارة"))
        assertTrue(decoded.contains("أحمد المدير"))
        assertTrue(decoded.contains("supa-ent-999"))
        assertTrue(decoded.contains("باقة المؤسسات الذهبية"))
        assertTrue(decoded.contains("10"))
        assertTrue(decoded.contains("5"))

        // Verify no automatic limit bump
        assertEquals(10, account.maxWorkers)

        // Missing/invalid WhatsApp number MUST return null instead of invalid link
        val unconfigured = account.copy(adminWhatsappNumber = "")
        assertNull(SyncManager.buildEnterpriseCustomWhatsAppUrl(unconfigured, "شركة النور", 5))
        val tooShort = account.copy(adminWhatsappNumber = "123")
        assertNull(SyncManager.buildEnterpriseCustomWhatsAppUrl(tooShort, "شركة النور", 5))
    }

    @Test
    fun customEnterprisePlanCardOpensDialogAndShowsErrorWhenAdminWhatsappMissing() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertNotNull(context)
        val account = LocalAccountEntity(
            localUserId = "LOC-ENT-22",
            deviceId = "dev-2",
            displayName = "خالد",
            accountStatus = AccountStatus.ACTIVE,
            trialStartedAt = 1_000L,
            accessUntil = System.currentTimeMillis() + 86_400_000L * 30,
            appVersion = "2.2",
            createdAt = 1_000L,
            accountTier = AccountTier.ENTERPRISE,
            maxWorkers = 10,
            activePlanName = "مؤسسات 10",
            adminWhatsappNumber = ""
        )
        val entPlan = CachedPlanEntity(
            id = "plan-ent-1",
            code = "ent_10",
            name = "مؤسسات 10",
            description = "حتى 10 عمال",
            billingPeriod = "MONTHLY",
            durationDays = 30,
            price = 15_000.0,
            discountPercent = 0.0,
            currency = "YER",
            accountTier = AccountTier.ENTERPRISE,
            maxWorkers = 10
        )

        composeRule.setContent {
            SubscriptionPaywallDialog(
                account = account,
                plans = listOf(entPlan),
                payments = emptyList(),
                isBusy = false,
                onSubmitManualPayment = { _, _, _, _ -> },
                onRefreshStatus = {},
                onOpenAuth = {},
                onExportBackup = {},
                onDismiss = {}
            )
        }

        composeRule.onNodeWithTag("custom_enterprise_plan_card")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        composeRule.onNodeWithTag("custom_enterprise_plan_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("custom_enterprise_whatsapp_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        composeRule.onNodeWithTag("custom_enterprise_whatsapp_error")
            .performScrollTo()
            .assertIsDisplayed()

        // Account limit stays strictly unchanged
        assertEquals(10, account.maxWorkers)
    }

    @Test
    fun referralRewardMigrationSqlMatchesAppRpcSignatureSecurityAndSchemaReload() {
        val candidates = listOf(
            File("supabase/migrations/20261221_fix_grant_referral_reward_rpc.sql"),
            File("../supabase/migrations/20261221_fix_grant_referral_reward_rpc.sql")
        )
        val sqlFile = candidates.firstOrNull { it.exists() }
        assertNotNull("Expected standalone migration SQL file", sqlFile)
        val sql = sqlFile!!.readText(Charsets.UTF_8)

        assertTrue(sql.contains("CREATE OR REPLACE FUNCTION public.grant_referral_reward("))
        assertTrue(sql.contains("p_invited_profile_id uuid"))
        assertTrue(sql.contains("p_reward_type text DEFAULT 'DAYS'"))
        assertTrue(sql.contains("p_reward_value text DEFAULT ''"))
        assertTrue(sql.contains("p_reward_days integer DEFAULT 0"))
        assertTrue(sql.contains("p_reward_plan_id uuid DEFAULT NULL"))
        assertTrue(sql.contains("p_reward_points integer DEFAULT 0"))
        assertTrue(sql.contains("p_reward_target text DEFAULT 'REFERRER'"))
        assertTrue(sql.contains("p_reason text DEFAULT ''"))
        assertTrue(sql.contains("p_queue_sms boolean DEFAULT true"))
        assertTrue(sql.contains("public.require_admin_uid()"))
        assertTrue(sql.contains("FOR UPDATE"))
        assertTrue(sql.contains("v_ref.status = 'GRANTED'"))
        assertTrue(sql.contains("ON CONFLICT (referral_id) DO NOTHING"))
        assertTrue(sql.contains("REVOKE ALL ON FUNCTION public.grant_referral_reward(uuid, text, text, integer, uuid, integer, text, text, boolean) FROM PUBLIC;"))
        assertTrue(sql.contains("REVOKE EXECUTE ON FUNCTION public.grant_referral_reward(uuid, text, text, integer, uuid, integer, text, text, boolean) FROM anon;"))
        assertTrue(sql.contains("GRANT EXECUTE ON FUNCTION public.grant_referral_reward(uuid, text, text, integer, uuid, integer, text, text, boolean) TO authenticated;"))
        assertTrue(sql.contains("NOTIFY pgrst, 'reload schema';"))

        assertFalse("Must not contain destructive DROP TABLE", sql.uppercase().contains("DROP TABLE"))
        assertFalse("Must not contain TRUNCATE", sql.uppercase().contains("TRUNCATE "))
        assertFalse("Must not modify otp_requests", sql.contains("ALTER TABLE public.otp_requests"))
    }
}
