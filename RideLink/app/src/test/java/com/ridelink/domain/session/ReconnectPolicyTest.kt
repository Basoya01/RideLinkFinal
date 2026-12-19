package com.ridelink.domain.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectPolicyTest {

    @Test
    fun exponentialBackoffIsBoundedAndStopsAfterMaxAttempts() {
        val policy = ReconnectPolicy(
            maxAttempts = 5,
            baseDelayMs = 500L,
            maxDelayMs = 4_000L,
            jitterFraction = 0.0
        )

        assertEquals(500L, policy.delayForAttempt(1))
        assertEquals(1_000L, policy.delayForAttempt(2))
        assertEquals(2_000L, policy.delayForAttempt(3))
        assertEquals(4_000L, policy.delayForAttempt(4))
        assertEquals(4_000L, policy.delayForAttempt(5))
        assertNull(policy.delayForAttempt(6))
    }

    @Test
    fun latencyTrackerComputesP95Accurately() {
        val tracker = LatencyTracker(windowSize = 20)
        for (i in 1..20) {
            tracker.record(i * 10L) // 10, 20, ..., 200
        }
        val p95 = tracker.p95()
        assertTrue("Expected p95 in 190..200, got $p95", p95 in 190L..200L)
        tracker.reset()
        assertEquals(0L, tracker.p95())
    }
}
