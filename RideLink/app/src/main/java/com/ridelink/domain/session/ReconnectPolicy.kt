package com.ridelink.domain.session

import kotlin.math.min
import kotlin.random.Random

class ReconnectPolicy(
    val maxAttempts: Int = 5,
    private val baseDelayMs: Long = 500L,
    private val maxDelayMs: Long = 4_000L,
    private val jitterFraction: Double = 0.2,
    private val randomDouble: () -> Double = { Random.nextDouble() }
) {
    fun delayForAttempt(attemptNumber: Int): Long? {
        if (attemptNumber < 1 || attemptNumber > maxAttempts) return null
        val shift = (attemptNumber - 1).coerceAtMost(10)
        val raw = min(maxDelayMs, baseDelayMs shl shift)
        val jitterRange = (raw * jitterFraction).toLong()
        val jitterOffset = if (jitterRange > 0) {
            ((randomDouble() * 2.0 - 1.0) * jitterRange).toLong()
        } else {
            0L
        }
        return (raw + jitterOffset).coerceAtLeast(100L)
    }
}

class LatencyTracker(private val windowSize: Int = 60) {
    private val samples = LongArray(windowSize)
    private var count = 0
    private var cursor = 0

    @Synchronized
    fun record(freshnessMs: Long): Long {
        val clamped = freshnessMs.coerceIn(0L, 10_000L)
        samples[cursor] = clamped
        cursor = (cursor + 1) % windowSize
        if (count < windowSize) count++
        return p95()
    }

    @Synchronized
    fun p95(): Long {
        if (count == 0) return 0L
        val copy = samples.copyOf(count).apply { sort() }
        val idx = ((count - 1) * 0.95).toInt().coerceIn(0, count - 1)
        return copy[idx]
    }

    @Synchronized
    fun reset() {
        count = 0
        cursor = 0
    }
}
