package com.ridelink.presentation.presenter

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.android.libraries.navigation.NavigationFragment
import com.ridelink.core.common.RideLinkLogger
import com.ridelink.core.error.RideLinkError
import com.ridelink.core.model.DirectLinkClientUiState
import com.ridelink.core.model.DiscoveredBleCluster
import com.ridelink.core.model.MirrorSessionState
import com.ridelink.core.model.MirrorSessionUiState
import com.ridelink.core.model.NavigationStatus
import com.ridelink.core.model.NavigationUiState
import com.ridelink.core.model.PlacePredictionItem
import com.ridelink.core.model.TrustedPeer
import com.ridelink.core.model.WirelessReadinessState
import com.ridelink.core.security.KeystoreIdentityManager
import com.ridelink.di.IoDispatcher
import com.ridelink.di.LocalDeviceName
import com.ridelink.domain.navigation.NavigationRepository
import com.ridelink.domain.navigation.PlacesRepository
import com.ridelink.domain.pairing.DeviceIdentityProvider
import com.ridelink.domain.pairing.DirectLinkClientRepository
import com.ridelink.domain.pairing.TrustedPeerRepository
import com.ridelink.domain.pairing.WirelessReadinessMonitor
import com.ridelink.domain.session.CaptureServiceController
import com.ridelink.domain.session.MirrorSenderTransport
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject

class PresenterViewModel @Inject constructor(
    private val navRepository: NavigationRepository,
    private val placesRepository: PlacesRepository,
    private val senderTransport: MirrorSenderTransport,
    private val trustedPeerRepository: TrustedPeerRepository,
    private val identityProvider: DeviceIdentityProvider,
    private val wirelessMonitor: WirelessReadinessMonitor,
    private val captureController: CaptureServiceController,
    private val directLinkClient: DirectLinkClientRepository,
    @LocalDeviceName private val localDeviceName: String,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    val navigationState: StateFlow<NavigationUiState> = navRepository.uiState
    val mirrorState: StateFlow<MirrorSessionUiState> = senderTransport.sessionState
    val trustedPeers: StateFlow<List<TrustedPeer>> = trustedPeerRepository.trustedPeers
    val wirelessReadiness: StateFlow<WirelessReadinessState> = wirelessMonitor.readiness
    val directLinkState: StateFlow<DirectLinkClientUiState> = directLinkClient.clientState

    private val _identityInfo = MutableStateFlow<KeystoreIdentityManager.IdentityInfo?>(null)
    val identityInfo: StateFlow<KeystoreIdentityManager.IdentityInfo?> = _identityInfo.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _isSearching = MutableStateFlow(false)
    val isSearching: StateFlow<Boolean> = _isSearching.asStateFlow()

    private val _predictions = MutableStateFlow<List<PlacePredictionItem>>(emptyList())
    val predictions: StateFlow<List<PlacePredictionItem>> = _predictions.asStateFlow()

    private val _searchError = MutableStateFlow<RideLinkError?>(null)
    val searchError: StateFlow<RideLinkError?> = _searchError.asStateFlow()

    private val _pairingError = MutableStateFlow<RideLinkError?>(null)
    val pairingError: StateFlow<RideLinkError?> = _pairingError.asStateFlow()

    private val _navigationStoppedNotice = MutableStateFlow(false)
    val navigationStoppedNotice: StateFlow<Boolean> = _navigationStoppedNotice.asStateFlow()

    @Volatile
    private var suppressNextSearch = false

    @Volatile
    private var isDarkTheme: Boolean = false

    init {
        viewModelScope.launch(ioDispatcher) {
            runCatching { identityProvider.ensureIdentity() }
                .onSuccess { _identityInfo.value = it }
                .onFailure { RideLinkLogger.e(TAG, "Unable to initialize Keystore identity", it) }
        }
        observeSearch()
        observePeerOffline()
        navRepository.onNavigationEndedCallback = {
            stopMirroringFramesOnly()
        }
    }

    private fun observePeerOffline() {
        viewModelScope.launch {
            senderTransport.sessionState.collect { state ->
                if (state.state == MirrorSessionState.IDLE && state.isProjectionArmed) {
                    captureController.stopService()
                }
                if (state.state == MirrorSessionState.IDLE && state.sessionNotice != null) {
                    directLinkClient.releaseDirectLink()
                }
            }
        }
    }

    @OptIn(FlowPreview::class)
    private fun observeSearch() {
        viewModelScope.launch {
            _searchQuery
                .debounce(300L)
                .distinctUntilChanged()
                .collectLatest { query ->
                    if (suppressNextSearch) {
                        suppressNextSearch = false
                        return@collectLatest
                    }
                    executeSearch(query)
                }
        }
    }

    private suspend fun executeSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.length < 2) {
            _isSearching.value = false
            _predictions.value = emptyList()
            _searchError.value = null
            return
        }

        _isSearching.value = true
        placesRepository.search(trimmed)
            .onSuccess { list ->
                _predictions.value = list
                _searchError.value = null
            }
            .onFailure { error ->
                _predictions.value = emptyList()
                _searchError.value = (error as? RideLinkError)
                    ?: RideLinkError.Unexpected(error.message ?: "Destination search failed.", error)
            }
        _isSearching.value = false
    }

    fun retrySearch() {
        val current = _searchQuery.value
        viewModelScope.launch {
            executeSearch(current)
        }
    }

    fun dismissSearchError() {
        _searchError.value = null
    }

    fun dismissPairingError() {
        _pairingError.value = null
        directLinkClient.clearError()
    }

    fun dismissNavigationError() {
        navRepository.clearError()
    }

    fun dismissMirrorError() {
        senderTransport.clearError()
    }

    fun dismissMirrorNotice() {
        senderTransport.clearNotice()
    }

    fun dismissNavigationStoppedNotice() {
        _navigationStoppedNotice.value = false
    }

    fun initializeNavigation(activity: Activity) {
        navRepository.initialize(activity)
    }

    fun attachNavigationFragment(fragment: NavigationFragment) {
        navRepository.attachNavigationFragment(fragment)
    }

    fun detachNavigationFragment() {
        navRepository.detachNavigationFragment()
    }

    fun setDarkTheme(isDark: Boolean) {
        isDarkTheme = isDark
        navRepository.setDarkTheme(isDark)
        if (mirrorState.value.isProjectionArmed) {
            captureController.updateDarkTheme(isDark)
        }
    }

    fun recenterMap() {
        navRepository.recenterMap()
    }

    fun onLocationPermissionDenied() {
        navRepository.onPermissionRequired()
    }

    fun onSearchQueryChanged(query: String) {
        suppressNextSearch = false
        _searchQuery.value = query
        _searchError.value = null
        _navigationStoppedNotice.value = false
        if (query.trim().length < 2) {
            _isSearching.value = false
            _predictions.value = emptyList()
        }
    }

    fun onSelectPrediction(item: PlacePredictionItem) {
        suppressNextSearch = true
        _searchQuery.value = item.primaryText
        _isSearching.value = false
        _predictions.value = emptyList()
        _searchError.value = null
        _navigationStoppedNotice.value = false
        placesRepository.resetSessionToken()
        navRepository.selectDestinationByPlaceId(item.placeId, item.primaryText)
    }

    fun refreshWirelessRadios() {
        wirelessMonitor.refresh()
    }

    fun startDirectLinkScan() {
        _pairingError.value = null
        wirelessMonitor.refresh()
        directLinkClient.clearError()
        directLinkClient.startScanning()
    }

    fun stopDirectLinkScan() {
        directLinkClient.stopScanning()
    }

    fun connectViaDirectLink(cluster: DiscoveredBleCluster) {
        val currentMirror = mirrorState.value
        val alreadyLive = currentMirror.state == MirrorSessionState.CONNECTED_IDLE ||
            currentMirror.state == MirrorSessionState.STREAMING
        if (alreadyLive && isClusterActivePeer(cluster, currentMirror)) {
            return
        }

        _pairingError.value = null
        directLinkClient.clearError()
        viewModelScope.launch {
            directLinkClient.bootstrapAndJoin(cluster)
                .onSuccess { payload ->
                    connectWithBootstrapPayload(payload)
                }
                .onFailure { err ->
                    _pairingError.value = (err as? RideLinkError)
                        ?: RideLinkError.DirectBootstrapFailed(
                            err.message ?: "Direct Wireless connection failed.",
                            err
                        )
                }
        }
    }

    /**
     * 1-tap reconnect for any Saved Display without requiring the user to manually scan first:
     * auto-locates the cluster over BLE, fetches fresh ephemeral Wi-Fi Direct credentials, joins,
     * and authenticates over Mutual-TLS 1.3.
     */
    fun connectToSavedPeer(peer: TrustedPeer) {
        val currentMirror = mirrorState.value
        val alreadyLive = currentMirror.state == MirrorSessionState.CONNECTED_IDLE ||
            currentMirror.state == MirrorSessionState.STREAMING
        if (alreadyLive && currentMirror.peerFingerprint.equals(peer.certFingerprintSha256, ignoreCase = true)) {
            return
        }

        _pairingError.value = null
        directLinkClient.clearError()
        viewModelScope.launch {
            directLinkClient.bootstrapAndJoinSavedPeer(peer)
                .onSuccess { payload ->
                    connectWithBootstrapPayload(payload)
                }
                .onFailure { err ->
                    _pairingError.value = (err as? RideLinkError)
                        ?: RideLinkError.DirectBootstrapFailed(
                            err.message ?: "Could not reconnect to ${peer.deviceName}.",
                            err
                        )
                }
        }
    }

    private suspend fun connectWithBootstrapPayload(payload: com.ridelink.core.protocol.BleBootstrapPayload) {
        val existingPeer = trustedPeers.value.firstOrNull {
            it.certFingerprintSha256.equals(payload.certFingerprintSha256, ignoreCase = true)
        }
        if (existingPeer != null || trustedPeerRepository.isTrusted(payload.certFingerprintSha256)) {
            val trusted = existingPeer ?: TrustedPeer(
                certFingerprintSha256 = payload.certFingerprintSha256,
                deviceName = payload.deviceName,
                lastKnownHost = payload.hostIp,
                lastKnownPort = payload.controlPort
            )
            senderTransport.connectToTrustedPeer(
                peer = trusted,
                hostOverride = payload.hostIp,
                portOverride = payload.controlPort,
                localDeviceName = localDeviceName
            )
        } else {
            // Brand-new peer discovered over BLE: enforces mTLS 1.3 cert pinning,
            // single-use nonce validation, and mutual Cert ID visual verification on Viewer!
            senderTransport.pairWithBootstrap(payload, localDeviceName)
        }
    }

    private fun isClusterActivePeer(
        cluster: DiscoveredBleCluster,
        state: MirrorSessionUiState
    ): Boolean {
        val activeFp = state.peerFingerprint
        val prefix = cluster.fingerprintPrefixHex
        if (!activeFp.isNullOrBlank() && !prefix.isNullOrBlank()) {
            return activeFp.startsWith(prefix, ignoreCase = true)
        }
        val activeLabel = state.peerLabel
        return !activeLabel.isNullOrBlank() &&
            (activeLabel.equals(cluster.displayName, ignoreCase = true) ||
                activeLabel.startsWith(cluster.displayName, ignoreCase = true))
    }

    fun forgetPeer(peer: TrustedPeer) {
        viewModelScope.launch {
            if (mirrorState.value.peerFingerprint.equals(peer.certFingerprintSha256, ignoreCase = true)) {
                captureController.stopService()
                senderTransport.forgetCurrentPeer()
                directLinkClient.releaseDirectLink()
            } else {
                trustedPeerRepository.forgetPeer(peer.certFingerprintSha256)
            }
        }
    }

    fun armOffscreenDisplay(isDark: Boolean = isDarkTheme) {
        isDarkTheme = isDark
        captureController.armOffscreenDisplay(isDark)
        if (navigationState.value.status == NavigationStatus.NAVIGATING) {
            beginMirroringFrames()
        }
    }

    fun startNavigation() {
        val started = navRepository.startGuidance()
        if (!started) return
        _navigationStoppedNotice.value = false

        val mirror = mirrorState.value
        if (mirror.state == MirrorSessionState.CONNECTED_IDLE && mirror.isProjectionArmed) {
            beginMirroringFrames()
        }
    }

    private fun beginMirroringFrames() {
        viewModelScope.launch {
            senderTransport.sendSessionStart()
            captureController.startStreaming()
        }
    }

    fun stopNavigation() {
        val wasNavigating = navigationState.value.status == NavigationStatus.NAVIGATING
        navRepository.stopGuidance()
        stopMirroringFramesOnly()
        suppressNextSearch = true
        _searchQuery.value = ""
        _predictions.value = emptyList()
        if (wasNavigating) {
            _navigationStoppedNotice.value = true
        }
    }

    private fun stopMirroringFramesOnly() {
        viewModelScope.launch {
            if (mirrorState.value.isProjectionArmed) {
                captureController.pauseStreaming()
            }
            senderTransport.sendSessionStop()
        }
    }

    fun disconnectDisplay() {
        viewModelScope.launch {
            captureController.stopService()
            senderTransport.disconnect()
            directLinkClient.releaseDirectLink()
        }
    }

    override fun onCleared() {
        navRepository.onNavigationEndedCallback = null
        captureController.stopService()
        senderTransport.disconnectForShutdown("Presenter closed")
        directLinkClient.stopScanning()
        directLinkClient.releaseDirectLink()
    }

    companion object {
        private const val TAG = "PresenterVM"
    }
}
