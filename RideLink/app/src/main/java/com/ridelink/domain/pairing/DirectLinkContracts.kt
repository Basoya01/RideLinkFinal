package com.ridelink.domain.pairing

import android.net.Network
import com.ridelink.core.model.DirectLinkClientUiState
import com.ridelink.core.model.DirectLinkHostUiState
import com.ridelink.core.model.DiscoveredBleCluster
import com.ridelink.core.model.TrustedPeer
import com.ridelink.core.protocol.BleBootstrapPayload
import kotlinx.coroutines.flow.StateFlow

fun interface DirectNetworkProvider {
    fun activeDirectNetwork(): Network?
}

interface DirectLinkHostRepository {
    val hostState: StateFlow<DirectLinkHostUiState>
    fun startHost(deviceLabel: String, controlPort: Int)
    fun updateControlPort(controlPort: Int)
    fun stopHost()
    fun clearError()
}

interface DirectLinkClientRepository : DirectNetworkProvider {
    val clientState: StateFlow<DirectLinkClientUiState>
    fun startScanning()
    fun stopScanning()
    suspend fun bootstrapAndJoin(cluster: DiscoveredBleCluster): Result<BleBootstrapPayload>
    suspend fun bootstrapAndJoinSavedPeer(peer: TrustedPeer): Result<BleBootstrapPayload>
    fun releaseDirectLink()
    fun clearError()
}
