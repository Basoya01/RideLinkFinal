package com.ridelink.core.model

enum class DirectLinkHostState {
    OFF,
    STARTING,
    READY,
    ERROR
}

data class DirectLinkHostUiState(
    val state: DirectLinkHostState = DirectLinkHostState.OFF,
    val networkSsid: String? = null,
    val groupOwnerIp: String? = null,
    val bleAdvertising: Boolean = false,
    val statusDetail: String? = null,
    val errorMessage: String? = null
)

data class DiscoveredBleCluster(
    val deviceAddress: String,
    val displayName: String,
    val rssi: Int,
    val lastSeenElapsedMs: Long,
    val fingerprintPrefixHex: String? = null
) {
    fun matchesTrustedPeer(peer: TrustedPeer): Boolean {
        val prefix = fingerprintPrefixHex
        if (!prefix.isNullOrBlank()) {
            return peer.certFingerprintSha256.startsWith(prefix, ignoreCase = true)
        }
        return peer.deviceName.equals(displayName, ignoreCase = true) ||
            peer.deviceName.startsWith(displayName, ignoreCase = true)
    }
}

enum class DirectLinkClientState {
    IDLE,
    SCANNING,
    READING_BLE,
    JOINING_WIFI_DIRECT,
    CONNECTED,
    ERROR
}

data class DirectLinkClientUiState(
    val state: DirectLinkClientState = DirectLinkClientState.IDLE,
    val activeClusterName: String? = null,
    val activeClusterFingerprint: String? = null,
    val activeSsid: String? = null,
    val discoveredClusters: List<DiscoveredBleCluster> = emptyList(),
    val statusDetail: String? = null,
    val errorMessage: String? = null
)
