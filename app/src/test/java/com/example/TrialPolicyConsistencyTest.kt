package com.example

import com.example.sync.SupabaseClient
import com.example.util.ConfigurableTrialPolicy
import com.example.util.GuestTrialState
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class TrialPolicyConsistencyTest {

    @Test
    fun localGuestTrialDefaultsMatchTheConfiguredServerPolicy() {
        val policy = ConfigurableTrialPolicy()
        assertEquals(5, policy.trialDurationDays)
        assertEquals(20, policy.trialOperationsLimit)
        assertEquals(1, policy.individualMaxWorkers)
        assertEquals(3, policy.enterpriseMaxWorkers)

        val restored = ConfigurableTrialPolicy.fromJson(JSONObject())
        assertEquals(5, restored.trialDurationDays)
        assertEquals(20, restored.trialOperationsLimit)
        assertEquals("BOTH_FIRST_EXPIRES", restored.trialMode)

        val unlimited = ConfigurableTrialPolicy.fromJson(JSONObject().put("trialMode", "DAYS").put("trialOperationsLimit", 0))
        assertEquals(0, unlimited.trialOperationsLimit)
        assertEquals("DAYS", unlimited.trialMode)
        assertEquals(-1, GuestTrialState().remainingOperations(unlimited))
    }

    @Test
    fun guestTrialExpiresAtTheExactServerExpiryBoundary() {
        val policy = ConfigurableTrialPolicy()
        val state = GuestTrialState(
            isGuestTrialActive = true,
            startedAtMs = 1_000L,
            endsAtMs = 2_000L,
            operationsUsed = 0
        )

        assertFalse(state.isExpired(1_999L, policy))
        assertTrue(state.isExpired(2_000L, policy))

        val daysOnly = policy.copy(trialMode = "DAYS", trialOperationsLimit = 0)
        assertFalse(state.copy(endsAtMs = 10_000L, operationsUsed = 20).isExpired(1_500L, daysOnly))
        assertTrue(state.copy(endsAtMs = 10_000L, operationsUsed = 20).isExpired(10_000L, daysOnly))

        val operationsOnly = policy.copy(trialMode = "OPERATIONS")
        assertFalse(state.copy(endsAtMs = 1_200L, operationsUsed = 1).isExpired(2_000L, operationsOnly))
        assertTrue(state.copy(endsAtMs = 10_000L, operationsUsed = 20).isExpired(1_500L, operationsOnly))
    }

    @Test
    fun nullServerOperationLimitRemainsUnlimitedInsteadOfBecomingTwenty() {
        val status = SupabaseClient.parseAccountStatus(
            JSONObject(
                """{"found":true,"account_status":"TRIAL","trial_operations_limit":null,"trial_operations_used":0}"""
            )
        )

        assertEquals(0, status.trialOperationsLimit)
    }
}
