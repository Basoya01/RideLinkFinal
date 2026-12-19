package com.ridelink.core.protocol

import com.ridelink.core.security.PairingValidation
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.nio.charset.StandardCharsets
import java.util.UUID

object RideLinkBleSpec {
    val SERVICE_UUID: UUID = UUID.fromString("a4d30001-7e82-4b6c-9f21-8c3d5e7a1000")
    val CHAR_BOOTSTRAP_READ_UUID: UUID = UUID.fromString("a4d30002-7e82-4b6c-9f21-8c3d5e7a1000")

    const val MANUFACTURER_ID_PROTOTYPE: Int = 0xFFFF

    private const val ADV_FORMAT_V1: Byte = 0x01
    private const val FP_PREFIX_BYTES: Int = 4
    private const val HEADER_BYTES: Int = 1 + FP_PREFIX_BYTES

    const val MAX_ADV_LABEL_BYTES: Int = 22
    const val MAX_ADV_PAYLOAD_BYTES: Int = HEADER_BYTES + MAX_ADV_LABEL_BYTES
    const val MAX_BOOTSTRAP_BYTES: Int = 1024
    const val PREFERRED_MTU: Int = 517
    const val DEFAULT_P2P_GROUP_OWNER_IP: String = "192.168.49.1"

    data class AdvertisedClusterMeta(
        val displayName: String,
        val fingerprintPrefixHex: String?
    )

    fun encodeAdvertiseMetadata(rawName: String, certFingerprintSha256: String?): ByteArray {
        val labelBytes = encodeAdvertiseLabel(rawName)
        val fpBytes = parseFingerprintPrefix(certFingerprintSha256)
            ?: return labelBytes
        val out = ByteArray(HEADER_BYTES + labelBytes.size)
        out[0] = ADV_FORMAT_V1
        System.arraycopy(fpBytes, 0, out, 1, FP_PREFIX_BYTES)
        System.arraycopy(labelBytes, 0, out, HEADER_BYTES, labelBytes.size)
        return out
    }

    fun decodeAdvertiseMetadata(bytes: ByteArray?): AdvertisedClusterMeta? {
        if (bytes == null || bytes.isEmpty()) return null
        if (bytes.size > HEADER_BYTES && bytes[0] == ADV_FORMAT_V1) {
            val fpHex = buildString(FP_PREFIX_BYTES * 2) {
                for (i in 1..FP_PREFIX_BYTES) {
                    append("%02x".format(bytes[i].toInt() and 0xFF))
                }
            }
            val nameBytes = bytes.copyOfRange(HEADER_BYTES, bytes.size)
            val label = decodeAdvertiseLabel(nameBytes) ?: "RideLink Cluster"
            return AdvertisedClusterMeta(displayName = label, fingerprintPrefixHex = fpHex)
        }
        val fallbackLabel = decodeAdvertiseLabel(bytes) ?: return null
        return AdvertisedClusterMeta(displayName = fallbackLabel, fingerprintPrefixHex = null)
    }

    fun encodeAdvertiseLabel(rawName: String): ByteArray {
        val sanitized = PairingValidation.sanitizeDeviceName(rawName, fallback = "RideLink Cluster")
        val builder = StringBuilder()
        var byteCount = 0
        for (ch in sanitized) {
            val charBytes = ch.toString().toByteArray(StandardCharsets.UTF_8).size
            if (byteCount + charBytes > MAX_ADV_LABEL_BYTES) break
            builder.append(ch)
            byteCount += charBytes
        }
        return builder.toString().trim().toByteArray(StandardCharsets.UTF_8)
    }

    fun decodeAdvertiseLabel(bytes: ByteArray?): String? {
        if (bytes == null || bytes.isEmpty()) return null
        val text = String(bytes, StandardCharsets.UTF_8)
        val cleaned = PairingValidation.sanitizeDeviceName(text, fallback = "")
        return cleaned.takeIf { it.isNotBlank() }
    }

    private fun parseFingerprintPrefix(fpHex: String?): ByteArray? {
        if (fpHex == null || fpHex.length < FP_PREFIX_BYTES * 2) return null
        val out = ByteArray(FP_PREFIX_BYTES)
        for (i in 0 until FP_PREFIX_BYTES) {
            val hi = Character.digit(fpHex[i * 2], 16)
            val lo = Character.digit(fpHex[i * 2 + 1], 16)
            if (hi < 0 || lo < 0) return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }
}

@Serializable
data class BleBootstrapPayload(
    @SerialName("v") val version: Int = RideLinkProtocol.PROTOCOL_VERSION,
    @SerialName("name") val deviceName: String,
    @SerialName("ssid") val wifiDirectSsid: String,
    @SerialName("pass") val wifiDirectPassphrase: String,
    @SerialName("host") val hostIp: String,
    @SerialName("port") val controlPort: Int,
    @SerialName("fp") val certFingerprintSha256: String,
    @SerialName("nonce") val oneTimeNonce: String,
    @SerialName("exp") val expiresAtEpochSec: Long
) {
    val shortFingerprint: String
        get() = PairingValidation.formatShortFingerprint(certFingerprintSha256)
}

object BleBootstrapCodec {
    private val hex64Regex = Regex("^[0-9a-fA-F]{64}$")
    private val hexNonceRegex = Regex("^[0-9a-fA-F]{32,64}$")
    private val controlCharsRegex = Regex("[\\p{Cntrl}]")

    fun encode(payload: BleBootstrapPayload): ByteArray {
        val bytes = RideLinkProtocol.json.encodeToString(payload).toByteArray(StandardCharsets.UTF_8)
        require(bytes.size <= RideLinkBleSpec.MAX_BOOTSTRAP_BYTES) {
            "BLE bootstrap payload exceeds maximum size (${bytes.size})."
        }
        return bytes
    }

    fun decode(
        rawBytes: ByteArray,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L
    ): Result<BleBootstrapPayload> = runCatching {
        require(rawBytes.isNotEmpty()) { "Empty BLE bootstrap payload." }
        require(rawBytes.size <= RideLinkBleSpec.MAX_BOOTSTRAP_BYTES) {
            "BLE bootstrap payload exceeds maximum allowed size."
        }
        val rawJson = String(rawBytes, StandardCharsets.UTF_8)
        val payload = RideLinkProtocol.json.decodeFromString<BleBootstrapPayload>(rawJson)

        require(payload.version == RideLinkProtocol.PROTOCOL_VERSION) {
            "Unsupported RideLink BLE bootstrap version (${payload.version})."
        }
        val cleanSsid = payload.wifiDirectSsid.trim()
        require(cleanSsid.isNotBlank() && cleanSsid.length <= 32 && !controlCharsRegex.containsMatchIn(cleanSsid)) {
            "Invalid Wi-Fi Direct SSID in BLE bootstrap payload."
        }
        val cleanPass = payload.wifiDirectPassphrase
        require(cleanPass.length in 8..63 && !controlCharsRegex.containsMatchIn(cleanPass)) {
            "Invalid Wi-Fi Direct passphrase in BLE bootstrap payload."
        }
        require(PairingValidation.isPrivateLanIpv4(payload.hostIp)) {
            "BLE bootstrap host IP is not a private local IPv4 address."
        }
        require(payload.controlPort in 1024..65535) {
            "BLE bootstrap contains an invalid control port."
        }
        require(hex64Regex.matches(payload.certFingerprintSha256)) {
            "Invalid SHA-256 certificate fingerprint in BLE bootstrap payload."
        }
        require(hexNonceRegex.matches(payload.oneTimeNonce)) {
            "Invalid pairing nonce format in BLE bootstrap payload."
        }
        require(nowEpochSec <= payload.expiresAtEpochSec) {
            "BLE bootstrap credentials expired. Retry connection."
        }

        payload.copy(
            deviceName = PairingValidation.sanitizeDeviceName(payload.deviceName, fallback = "RideLink Viewer"),
            wifiDirectSsid = cleanSsid,
            certFingerprintSha256 = payload.certFingerprintSha256.lowercase()
        )
    }
}
