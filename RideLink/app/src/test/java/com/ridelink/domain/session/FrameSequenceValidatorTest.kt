package com.ridelink.domain.session

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameSequenceValidatorTest {

    @Test
    fun acceptsStrictlyIncreasingSequenceNumbersAndRejectsDuplicatesOrReordered() {
        val validator = FrameSequenceValidator(staleThresholdMs = 1_000L)

        assertTrue(validator.shouldAccept(1L))
        assertTrue(validator.shouldAccept(2L))
        assertTrue(validator.shouldAccept(5L))

        // Duplicate, out-of-order, and non-positive frames MUST be rejected
        assertFalse(validator.shouldAccept(5L))
        assertFalse(validator.shouldAccept(4L))
        assertFalse(validator.shouldAccept(0L))
        assertFalse(validator.shouldAccept(-1L))
        assertEquals(4L, validator.rejectedFrameCount())

        // Next higher sequence resumes acceptance
        assertTrue(validator.shouldAccept(6L))
        assertEquals(4L, validator.rejectedFrameCount())
    }

    @Test
    fun resetClearsHighestSequenceAndRejectedCountForNewSession() {
        val validator = FrameSequenceValidator()
        assertTrue(validator.shouldAccept(10L))
        assertFalse(validator.shouldAccept(9L))
        assertEquals(1L, validator.rejectedFrameCount())

        validator.reset()
        assertEquals(0L, validator.rejectedFrameCount())
        assertTrue(validator.shouldAccept(1L))
    }

    @Test
    fun staleFrameEvaluationTriggersBeyondThreshold() {
        val validator = FrameSequenceValidator(staleThresholdMs = 1_000L)
        assertFalse(validator.isFrameStale(lastArrivalElapsedMs = 0L, nowElapsedMs = 5_000L))
        assertFalse(validator.isFrameStale(lastArrivalElapsedMs = 1_000L, nowElapsedMs = 2_000L))
        assertTrue(validator.isFrameStale(lastArrivalElapsedMs = 1_000L, nowElapsedMs = 2_001L))
        assertTrue(validator.isFrameStale(lastArrivalElapsedMs = 1_000L, nowElapsedMs = 3_500L))
    }
}
