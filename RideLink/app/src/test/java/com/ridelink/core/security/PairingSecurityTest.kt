package com.ridelink.core.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingSecurityTest {

    @Test
    fun nonceIsSingleUseAndBlocksReplay() {
        var nowSec = 1_700_000_000L
        val manager = PairingNonceManager(ttlSeconds = 60L, clockEpochSeconds = { nowSec })
        val issued = manager.issueFreshNonce()

        assertTrue(manager.consumeAndValidate(issued.value))
        // Immediate replay of the exact same nonce MUST fail
        assertFalse(manager.consumeAndValidate(issued.value))
    }

    @Test
    fun expiredNonceIsRejected() {
        var nowSec = 1_700_000_000L
        val manager = PairingNonceManager(ttlSeconds = 60L, clockEpochSeconds = { nowSec })
        val issued = manager.issueFreshNonce()

        nowSec += 61L
        assertFalse(manager.consumeAndValidate(issued.value))
    }

    @Test
    fun boundedNoncePoolSupportsConcurrentBleReadsAndEvictsOldest() {
        var nowSec = 1_700_000_000L
        val manager = PairingNonceManager(ttlSeconds = 60L, clockEpochSeconds = { nowSec })

        val n1 = manager.issueFreshNonce()
        val n2 = manager.issueFreshNonce()
        val n3 = manager.issueFreshNonce()
        val n4 = manager.issueFreshNonce()
        val n5 = manager.issueFreshNonce()

        // Bounded pool (cap = 4) evicts oldest n1 while keeping n2..n5 valid and single-use
        assertFalse(manager.consumeAndValidate(n1.value))
        assertTrue(manager.consumeAndValidate(n2.value))
        assertFalse(manager.consumeAndValidate(n2.value))
        assertTrue(manager.consumeAndValidate(n5.value))

        manager.invalidate()
        assertFalse(manager.consumeAndValidate(n3.value))
        assertFalse(manager.consumeAndValidate(n4.value))
    }

    @Test
    fun deviceNameSanitizationStripsControlCharsAndCapsLength() {
        val spoofed = "Pixel 9\nClient Cert ID: AAAA-BBBB-CCCC\r\t" + "X".repeat(80)
        val clean = PairingValidation.sanitizeDeviceName(spoofed)
        assertFalse(clean.contains('\n'))
        assertFalse(clean.contains('\r'))
        assertTrue(clean.length <= 40)
    }

    @Test
    fun privateLanIpv4ValidationAcceptsOnlyLocalRanges() {
        assertTrue(PairingValidation.isPrivateLanIpv4("192.168.49.1"))
        assertTrue(PairingValidation.isPrivateLanIpv4("10.0.0.5"))
        assertTrue(PairingValidation.isPrivateLanIpv4("172.16.0.1"))
        assertTrue(PairingValidation.isPrivateLanIpv4("169.254.1.2"))

        assertFalse(PairingValidation.isPrivateLanIpv4("127.0.0.1"))
        assertFalse(PairingValidation.isPrivateLanIpv4("8.8.8.8"))
        assertFalse(PairingValidation.isPrivateLanIpv4("172.32.0.1"))
        assertFalse(PairingValidation.isPrivateLanIpv4("evil.com"))
    }

    @Test
    fun shortFingerprintFormatsGroupedUppercaseHex() {
        assertEquals(
            "AB12-CD34-EF56",
            PairingValidation.formatShortFingerprint("ab12cd34ef56" + "9".repeat(52))
        )
    }

    @Test
    fun constantTimeEqualsVerifiesExactMatchOnly() {
        assertTrue(PinnedTlsFactory.constantTimeEquals("abcdef0123", "abcdef0123"))
        assertFalse(PinnedTlsFactory.constantTimeEquals("abcdef0123", "abcdef0124"))
        assertFalse(PinnedTlsFactory.constantTimeEquals("abcdef0123", "abcdef012"))
    }

    @Test
    fun keyManagerMatchesOnlyEcKeyTypesForTls13() {
        assertTrue(KeystoreIdentityManager.isEcKeyType("EC"))
        assertTrue(KeystoreIdentityManager.isEcKeyType("EC_EC"))
        assertTrue(KeystoreIdentityManager.isEcKeyType("EC_RSA"))
        assertTrue(KeystoreIdentityManager.isEcKeyType(null))

        assertFalse(KeystoreIdentityManager.isEcKeyType("RSA"))
        assertFalse(KeystoreIdentityManager.isEcKeyType("DSA"))
        assertFalse(KeystoreIdentityManager.isEcKeyType("DH_RSA"))
    }
}
