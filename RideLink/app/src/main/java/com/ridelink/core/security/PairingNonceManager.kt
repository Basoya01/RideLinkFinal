package com.ridelink.core.security

import java.security.SecureRandom

class PairingNonceManager(
    private val ttlSeconds: Long = 60L,
    private val clockEpochSeconds: () -> Long = { System.currentTimeMillis() / 1000L }
) {
    data class ActiveNonce(
        val value: String,
        val expiresAtEpochSec: Long
    )

    private val random = SecureRandom()
    private val lock = Any()
    private val activeNonces = ArrayDeque<ActiveNonce>()

    fun issueFreshNonce(): ActiveNonce = synchronized(lock) {
        pruneExpiredLocked(clockEpochSeconds())
        val bytes = ByteArray(16)
        random.nextBytes(bytes)
        val hex = bytes.joinToString("") { "%02x".format(it) }
        val issued = ActiveNonce(
            value = hex,
            expiresAtEpochSec = clockEpochSeconds() + ttlSeconds
        )
        while (activeNonces.size >= MAX_ACTIVE_NONCES) {
            activeNonces.removeFirst()
        }
        activeNonces.addLast(issued)
        issued
    }

    fun consumeAndValidate(presentedNonce: String?): Boolean = synchronized(lock) {
        if (presentedNonce.isNullOrBlank()) return false
        pruneExpiredLocked(clockEpochSeconds())
        val iter = activeNonces.iterator()
        while (iter.hasNext()) {
            val candidate = iter.next()
            if (PinnedTlsFactory.constantTimeEquals(presentedNonce, candidate.value)) {
                iter.remove()
                return true
            }
        }
        false
    }

    fun invalidate() = synchronized(lock) {
        activeNonces.clear()
    }

    private fun pruneExpiredLocked(nowEpochSec: Long) {
        val iter = activeNonces.iterator()
        while (iter.hasNext()) {
            if (nowEpochSec > iter.next().expiresAtEpochSec) {
                iter.remove()
            }
        }
    }

    companion object {
        private const val MAX_ACTIVE_NONCES = 4
    }
}
