package com.ridelink.presentation.viewer

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ridelink.core.common.RideLinkLogger
import com.ridelink.core.model.DirectLinkHostState
import com.ridelink.core.model.DirectLinkHostUiState
import com.ridelink.core.model.MirrorSessionUiState
import com.ridelink.core.model.PendingPairRequest
import com.ridelink.core.model.TrustedPeer
import com.ridelink.core.model.WirelessReadinessState
import com.ridelink.core.security.KeystoreIdentityManager
import com.ridelink.core.security.PairingNonceManager
import com.ridelink.di.IoDispatcher
import com.ridelink.di.LocalDeviceName
import com.ridelink.domain.pairing.DeviceIdentityProvider
import com.ridelink.domain.pairing.DirectLinkHostRepository
import com.ridelink.domain.pairing.TrustedPeerRepository
import com.ridelink.domain.pairing.WirelessReadinessMonitor
import com.ridelink.domain.session.MirrorReceiverTransport
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

class ViewerViewModel @Inject constructor(
    private val receiverTransport: MirrorReceiverTransport,
    private val identityProvider: DeviceIdentityProvider,
    private val trustedPeerRepository: TrustedPeerRepository,
    private val nonceManager: PairingNonceManager,
    private val wirelessMonitor: WirelessReadinessMonitor,
    private val directLinkHost: DirectLinkHostRepository,
    @LocalDeviceName val deviceLabel: String,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    val sessionState: StateFlow<MirrorSessionUiState> = receiverTransport.sessionState
    val latestFrame: StateFlow<Bitmap?> = receiverTransport.latestFrame
    val pendingPairRequest: StateFlow<PendingPairRequest?> = receiverTransport.pendingPairRequest
    val activeControlPort: StateFlow<Int> = receiverTransport.activeControlPort
    val trustedPeers: StateFlow<List<TrustedPeer>> = trustedPeerRepository.trustedPeers
    val wirelessReadiness: StateFlow<WirelessReadinessState> = wirelessMonitor.readiness
    val directLinkState: StateFlow<DirectLinkHostUiState> = directLinkHost.hostState

    private val _identityInfo = MutableStateFlow<KeystoreIdentityManager.IdentityInfo?>(null)
    val identityInfo: StateFlow<KeystoreIdentityManager.IdentityInfo?> = _identityInfo.asStateFlow()

    private var portObserverJob: Job? = null

    @Volatile
    private var autoBroadcastPending: Boolean = false

    fun startViewer(canAutoStartDirectLink: Boolean) {
        autoBroadcastPending = canAutoStartDirectLink
        viewModelScope.launch(ioDispatcher) {
            runCatching { identityProvider.ensureIdentity() }
                .onSuccess { _identityInfo.value = it }
                .onFailure { RideLinkLogger.e(TAG, "Unable to initialize Keystore identity", it) }
            wirelessMonitor.refresh()
            receiverTransport.startServer(deviceLabel)
        }

        portObserverJob?.cancel()
        portObserverJob = viewModelScope.launch {
            receiverTransport.activeControlPort.collect { controlPort ->
                if (controlPort > 0) {
                    directLinkHost.updateControlPort(controlPort)
                    if (autoBroadcastPending && directLinkHost.hostState.value.state == DirectLinkHostState.OFF) {
                        autoBroadcastPending = false
                        directLinkHost.startHost(deviceLabel, controlPort)
                    }
                }
            }
        }
    }

    fun startDirectLinkHost() {
        wirelessMonitor.refresh()
        val port = receiverTransport.activeControlPort.value
        if (port <= 0) {
            autoBroadcastPending = true
            receiverTransport.startServer(deviceLabel)
        } else {
            autoBroadcastPending = false
            directLinkHost.startHost(deviceLabel, port)
        }
    }

    fun stopDirectLinkHost() {
        autoBroadcastPending = false
        directLinkHost.stopHost()
    }

    fun dismissError() {
        receiverTransport.clearError()
    }

    fun dismissNotice() {
        receiverTransport.clearNotice()
    }

    fun dismissDirectLinkError() {
        directLinkHost.clearError()
    }

    fun approvePendingPair(approve: Boolean) {
        receiverTransport.approvePendingPair(approve)
    }

    fun forgetPeer(peer: TrustedPeer) {
        receiverTransport.revokePeer(peer.certFingerprintSha256)
    }

    fun stopViewer() {
        autoBroadcastPending = false
        portObserverJob?.cancel()
        portObserverJob = null
        nonceManager.invalidate()
        receiverTransport.stopServer()
        directLinkHost.stopHost()
    }

    override fun onCleared() {
        stopViewer()
    }

    companion object {
        private const val TAG = "ViewerVM"
    }
}
