package com.ridelink.core.security

object PairingValidation {

    private const val MAX_DEVICE_NAME_LEN = 40
    private val controlCharsRegex = Regex("[\\p{Cntrl}]")

    fun sanitizeDeviceName(raw: String?, fallback: String = "RideLink Device"): String {
        val cleaned = raw?.replace(controlCharsRegex, " ")
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.take(MAX_DEVICE_NAME_LEN)
        return if (cleaned.isNullOrBlank()) fallback else cleaned
    }

    fun isPrivateLanIpv4(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false
        val (a, b, _, _) = octets
        return a == 10 ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) ||
            (a == 169 && b == 254)
    }

    fun formatShortFingerprint(fingerprintSha256: String): String =
        fingerprintSha256.take(12).uppercase().chunked(4).joinToString("-")
}
