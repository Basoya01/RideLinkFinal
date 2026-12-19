package com.ridelink.domain.pairing

import com.ridelink.core.model.TrustedPeer
import com.ridelink.core.model.WirelessReadinessState
import com.ridelink.core.security.KeystoreIdentityManager
import kotlinx.coroutines.flow.StateFlow

interface TrustedPeerRepository {
    val trustedPeers: StateFlow<List<TrustedPeer>>
    fun trustPeer(peer: TrustedPeer)
    fun updateLastEndpoint(fingerprintSha256: String, host: String, port: Int)
    fun isTrusted(fingerprintSha256: String): Boolean
    fun forgetPeer(fingerprintSha256: String)
}

interface DeviceIdentityProvider {
    fun ensureIdentity(): KeystoreIdentityManager.IdentityInfo
}

interface WirelessReadinessMonitor {
    val readiness: StateFlow<WirelessReadinessState>
    fun refresh()
}
