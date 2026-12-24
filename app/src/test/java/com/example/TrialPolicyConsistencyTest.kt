package com.example

import com.example.sync.SupabaseClient
import com.example.util.ConfigurableTrialPolicy
import com.example.util.GuestTrialState
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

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
