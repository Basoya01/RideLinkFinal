package com.ridelink.core.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class BleBootstrapCodecTest {

    private fun validPayload(nowEpochSec: Long = 1_700_000_000L) = BleBootstrapPayload(
        deviceName = "Chetak Cluster",
        wifiDirectSsid = "DIRECT-RL-A9K2P4",
        wifiDirectPassphrase = "PassWord123456",
        hostIp = "192.168.49.1",
        controlPort = 44771,
        certFingerprintSha256 = "A".repeat(64),
        oneTimeNonce = "0123456789abcdef0123456789abcdef",
        expiresAtEpochSec = nowEpochSec + 60L
    )

    @Test
    fun encodesDecodesAndNormalizesValidBootstrapPayload() {
        val now = 1_700_000_000L
        val encoded = BleBootstrapCodec.encode(validPayload(now))

        val decoded = BleBootstrapCodec.decode(encoded, nowEpochSec = now + 10L).getOrThrow()
        assertEquals("Chetak Cluster", decoded.deviceName)
        assertEquals("DIRECT-RL-A9K2P4", decoded.wifiDirectSsid)
        assertEquals("PassWord123456", decoded.wifiDirectPassphrase)
        assertEquals("192.168.49.1", decoded.hostIp)
        assertEquals(44771, decoded.controlPort)
        assertEquals("a".repeat(64), decoded.certFingerprintSha256)

        // Expired credential is rejected
        assertTrue(BleBootstrapCodec.decode(encoded, nowEpochSec = now + 65L).isFailure)
    }

    @Test
    fun rejectsPublicHostIpToPreventSsrf() {
        val now = 1_700_000_000L
        val encoded = BleBootstrapCodec.encode(validPayload(now).copy(hostIp = "8.8.8.8"))
        assertTrue(BleBootstrapCodec.decode(encoded, nowEpochSec = now + 1L).isFailure)
    }

    @Test
    fun rejectsInvalidWpa2PassphraseOrControlCharsInSsid() {
        val now = 1_700_000_000L
        val shortPass = BleBootstrapCodec.encode(validPayload(now).copy(wifiDirectPassphrase = "short"))
        assertTrue(BleBootstrapCodec.decode(shortPass, nowEpochSec = now + 1L).isFailure)

        val badSsid = BleBootstrapCodec.encode(validPayload(now).copy(wifiDirectSsid = "DIRECT-RL\nBAD"))
        assertTrue(BleBootstrapCodec.decode(badSsid, nowEpochSec = now + 1L).isFailure)
    }

    @Test
    fun rejectsOversizedPayloadAndInvalidFingerprint() {
        val oversized = ByteArray(RideLinkBleSpec.MAX_BOOTSTRAP_BYTES + 1) { 'a'.code.toByte() }
        assertTrue(BleBootstrapCodec.decode(oversized).isFailure)

        val now = 1_700_000_000L
        val badFp = BleBootstrapCodec.encode(validPayload(now).copy(certFingerprintSha256 = "z".repeat(64)))
        assertTrue(BleBootstrapCodec.decode(badFp, nowEpochSec = now + 1L).isFailure)
    }

    @Test
    fun formatsShortFingerprintForMutualVisualVerification() {
        val now = 1_700_000_000L
        val payload = BleBootstrapCodec.decode(
            BleBootstrapCodec.encode(validPayload(now).copy(certFingerprintSha256 = "a1b2c3d4e5f6" + "0".repeat(52))),
            now + 5L
        ).getOrThrow()

        assertEquals("A1B2-C3D4-E5F6", payload.shortFingerprint)
    }

    @Test
    fun advertiseLabelEncodingRespectsBleByteBudgetWithoutSplittingUtf8() {
        val longAscii = "Bajaj Chetak 3501 TFT Cluster Display"
        val encodedAscii = RideLinkBleSpec.encodeAdvertiseLabel(longAscii)
        assertTrue(encodedAscii.size <= RideLinkBleSpec.MAX_ADV_LABEL_BYTES)
        assertEquals("Bajaj Chetak 3501 TFT", RideLinkBleSpec.decodeAdvertiseLabel(encodedAscii))

        val multiByte = "Chetak नमस्ते भारत"
        val encodedUtf8 = RideLinkBleSpec.encodeAdvertiseLabel(multiByte)
        assertTrue(encodedUtf8.size <= RideLinkBleSpec.MAX_ADV_LABEL_BYTES)
        val decodedUtf8 = RideLinkBleSpec.decodeAdvertiseLabel(encodedUtf8)
        assertTrue(!decodedUtf8.isNullOrBlank())
        assertEquals(decodedUtf8, String(encodedUtf8, StandardCharsets.UTF_8))
        assertNull(RideLinkBleSpec.decodeAdvertiseLabel(ByteArray(0)))
    }

    @Test
    fun advertiseMetadataPacksFingerprintPrefixAndLabelWithin31ByteBleLimit() {
        val fp = "a1b2c3d4" + "f".repeat(56)
        val encoded = RideLinkBleSpec.encodeAdvertiseMetadata("motorola moto g64 5G", fp)
        assertTrue(encoded.size <= RideLinkBleSpec.MAX_ADV_PAYLOAD_BYTES)

        val decoded = RideLinkBleSpec.decodeAdvertiseMetadata(encoded)
        assertEquals("motorola moto g64 5G", decoded?.displayName)
        assertEquals("a1b2c3d4", decoded?.fingerprintPrefixHex)

        // Legacy raw label bytes without v1 header still decode cleanly
        val legacyBytes = RideLinkBleSpec.encodeAdvertiseLabel("Chetak Cluster")
        val legacyDecoded = RideLinkBleSpec.decodeAdvertiseMetadata(legacyBytes)
        assertEquals("Chetak Cluster", legacyDecoded?.displayName)
        assertNull(legacyDecoded?.fingerprintPrefixHex)
    }
}
