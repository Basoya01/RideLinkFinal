package com.ridelink.domain.session

class FrameSequenceValidator(
    private val staleThresholdMs: Long = DEFAULT_STALE_THRESHOLD_MS
) {
    private var lastAcceptedSequence: Long = 0L
    private var rejectedCount: Long = 0L

    @Synchronized
    fun shouldAccept(sequence: Long): Boolean {
        if (sequence <= 0L || sequence <= lastAcceptedSequence) {
            rejectedCount++
            return false
        }
        lastAcceptedSequence = sequence
        return true
    }

    @Synchronized
    fun rejectedFrameCount(): Long = rejectedCount

    fun isFrameStale(lastArrivalElapsedMs: Long, nowElapsedMs: Long): Boolean {
        if (lastArrivalElapsedMs <= 0L) return false
        return (nowElapsedMs - lastArrivalElapsedMs) > staleThresholdMs
    }

    @Synchronized
    fun reset() {
        lastAcceptedSequence = 0L
        rejectedCount = 0L
    }

    companion object {
        const val DEFAULT_STALE_THRESHOLD_MS = 1_000L
    }
}
