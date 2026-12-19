package com.ridelink.presentation.presenter

import android.app.Activity
import android.net.Network
import com.google.android.libraries.navigation.NavigationFragment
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
import com.ridelink.core.protocol.BleBootstrapPayload
import com.ridelink.core.security.KeystoreIdentityManager
import com.ridelink.domain.navigation.NavigationRepository
import com.ridelink.domain.navigation.PlacesRepository
import com.ridelink.domain.pairing.DeviceIdentityProvider
import com.ridelink.domain.pairing.DirectLinkClientRepository
import com.ridelink.domain.pairing.TrustedPeerRepository
import com.ridelink.domain.pairing.WirelessReadinessMonitor
import com.ridelink.domain.session.CaptureServiceController
import com.ridelink.domain.session.MirrorSenderTransport
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PresenterViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var fakeNav: FakeNavigationRepository
    private lateinit var fakePlaces: FakePlacesRepository
    private lateinit var fakeTransport: FakeSenderTransport
    private lateinit var fakePeers: FakeTrustedPeerRepository
    private lateinit var fakeIdentity: FakeIdentityProvider
    private lateinit var fakeWireless: FakeWirelessMonitor
    private lateinit var fakeCapture: FakeCaptureController
    private lateinit var fakeDirectLink: FakeDirectLinkClient

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        fakeNav = FakeNavigationRepository()
        fakePlaces = FakePlacesRepository()
        fakeTransport = FakeSenderTransport()
        fakePeers = FakeTrustedPeerRepository()
        fakeIdentity = FakeIdentityProvider()
        fakeWireless = FakeWirelessMonitor()
        fakeCapture = FakeCaptureController()
        fakeDirectLink = FakeDirectLinkClient()
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel() = PresenterViewModel(
        navRepository = fakeNav,
        placesRepository = fakePlaces,
        senderTransport = fakeTransport,
        trustedPeerRepository = fakePeers,
        identityProvider = fakeIdentity,
        wirelessMonitor = fakeWireless,
        captureController = fakeCapture,
        directLinkClient = fakeDirectLink,
        localDeviceName = "Test-Presenter",
        ioDispatcher = testDispatcher
    )

    @Test
    fun debouncedSearchPopulatesPredictionsAndSelectionUpdatesQueryWithoutResearch() = runTest(testDispatcher) {
        val sample = PlacePredictionItem("pid-1", "Bajaj Auto", "Akurdi, Pune")
        fakePlaces.nextResult = Result.success(listOf(sample))

        val vm = createViewModel()
        vm.onSearchQueryChanged("Bajaj")
        advanceTimeBy(350L)
        advanceUntilIdle()

        assertEquals(1, fakePlaces.searchCalls)
        assertEquals(listOf(sample), vm.predictions.value)
        assertNull(vm.searchError.value)

        vm.onSelectPrediction(sample)
        advanceTimeBy(400L)
        advanceUntilIdle()

        assertEquals("Bajaj Auto", vm.searchQuery.value)
        assertTrue(vm.predictions.value.isEmpty())
        assertEquals(1, fakePlaces.resetTokenCalls)
        assertEquals(1, fakePlaces.searchCalls)
        assertEquals("pid-1" to "Bajaj Auto", fakeNav.lastSelectedDestination)
    }

    @Test
    fun searchFailureSurfacesTypedRideLinkErrorAndRetryRecovers() = runTest(testDispatcher) {
        fakePlaces.nextResult = Result.failure(RideLinkError.NetworkUnavailable("Offline"))
        val vm = createViewModel()

        vm.onSearchQueryChanged("Pune")
        advanceTimeBy(350L)
        advanceUntilIdle()

        assertTrue(vm.searchError.value is RideLinkError.NetworkUnavailable)
        assertTrue(vm.predictions.value.isEmpty())

        fakePlaces.nextResult = Result.success(listOf(PlacePredictionItem("p2", "Pune Station", "Maharashtra")))
        vm.retrySearch()
        advanceUntilIdle()

        assertNull(vm.searchError.value)
        assertEquals(1, vm.predictions.value.size)
    }

    @Test
    fun startAndStopNavigationCoordinatesMirroringOnlyWhenConnectedAndArmed() = runTest(testDispatcher) {
        fakeNav.state.value = NavigationUiState(status = NavigationStatus.ROUTE_READY)
        fakeTransport.state.value = MirrorSessionUiState(
            state = MirrorSessionState.CONNECTED_IDLE,
            isProjectionArmed = true
        )

        val vm = createViewModel()
        vm.startNavigation()
        advanceUntilIdle()

        assertEquals(1, fakeNav.startCalls)
        assertEquals(1, fakeTransport.sessionStartCalls)
        assertEquals(1, fakeCapture.startStreamingCalls)

        vm.stopNavigation()
        advanceUntilIdle()

        assertEquals(1, fakeNav.stopCalls)
        assertEquals(1, fakeCapture.pauseStreamingCalls)
        assertEquals(1, fakeTransport.sessionStopCalls)
        assertTrue(vm.navigationStoppedNotice.value)
        assertEquals("", vm.searchQuery.value)

        vm.dismissNavigationStoppedNotice()
        assertEquals(false, vm.navigationStoppedNotice.value)
    }

    @Test
    fun navigationContinuesIndependentlyWhenNoDisplayIsConnected() = runTest(testDispatcher) {
        fakeNav.state.value = NavigationUiState(status = NavigationStatus.ROUTE_READY)
        fakeTransport.state.value = MirrorSessionUiState(state = MirrorSessionState.IDLE)

        val vm = createViewModel()
        vm.startNavigation()
        advanceUntilIdle()

        assertEquals(1, fakeNav.startCalls)
        assertEquals(0, fakeTransport.sessionStartCalls)
        assertEquals(0, fakeCapture.startStreamingCalls)
    }

    @Test
    fun clearedUnregistersNavigationCallbackAndReleasesDirectLink() = runTest(testDispatcher) {
        val vm = createViewModel()
        assertNotNull(fakeNav.onNavigationEndedCallback)

        val clearMethod = PresenterViewModel::class.java.getDeclaredMethod("onCleared")
        clearMethod.isAccessible = true
        clearMethod.invoke(vm)

        assertNull(fakeNav.onNavigationEndedCallback)
        assertEquals(1, fakeDirectLink.stopScanCalls)
        assertEquals(1, fakeDirectLink.releaseCalls)
    }

    @Test
    fun offscreenVirtualDisplayArmsAndStreamsImmediatelyWhenNavigating() = runTest(testDispatcher) {
        fakeNav.state.value = NavigationUiState(
            status = NavigationStatus.NAVIGATING,
            destinationName = "Bajaj Auto"
        )
        fakeTransport.state.value = MirrorSessionUiState(
            state = MirrorSessionState.CONNECTED_IDLE,
            isProjectionArmed = true
        )

        val vm = createViewModel()
        advanceUntilIdle()

        vm.armOffscreenDisplay(isDark = true)
        advanceUntilIdle()
        assertEquals(1, fakeCapture.armOffscreenCalls)
        assertEquals(true, fakeCapture.lastDarkTheme)
        assertEquals(1, fakeTransport.sessionStartCalls)
        assertEquals(1, fakeCapture.startStreamingCalls)
    }

    @Test
    fun darkThemeChangesForwardToNavigationRepositoryAndOffscreenCapture() = runTest(testDispatcher) {
        fakeTransport.state.value = MirrorSessionUiState(
            state = MirrorSessionState.STREAMING,
            isProjectionArmed = true
        )
        val vm = createViewModel()
        vm.setDarkTheme(true)
        assertEquals(true, fakeNav.lastDarkTheme)
        assertEquals(true, fakeCapture.lastDarkTheme)
        vm.setDarkTheme(false)
        assertEquals(false, fakeNav.lastDarkTheme)
        assertEquals(false, fakeCapture.lastDarkTheme)
    }

    @Test
    fun peerOfflineStopsCaptureAndReleasesDirectLinkWithoutStoppingNavigation() = runTest(testDispatcher) {
        fakeNav.state.value = NavigationUiState(
            status = NavigationStatus.NAVIGATING,
            destinationName = "Delhi Airport"
        )
        fakeTransport.state.value = MirrorSessionUiState(
            state = MirrorSessionState.STREAMING,
            isProjectionArmed = true
        )

        val vm = createViewModel()
        advanceUntilIdle()
        assertEquals(0, fakeCapture.stopServiceCalls)

        fakeTransport.state.value = fakeTransport.state.value.copy(
            state = MirrorSessionState.IDLE,
            sessionNotice = "motorola moto g64 5G went offline."
        )
        advanceUntilIdle()

        assertEquals(1, fakeCapture.stopServiceCalls)
        assertEquals(1, fakeDirectLink.releaseCalls)
        assertEquals(0, fakeNav.stopCalls)
        assertEquals(NavigationStatus.NAVIGATING, vm.navigationState.value.status)

        vm.dismissMirrorNotice()
        assertNull(vm.mirrorState.value.sessionNotice)
    }

    @Test
    fun directLinkConnectRoutesNewClusterToExplicitMtlsPairingAndTrustedClusterToAutoReconnect() = runTest(testDispatcher) {
        val cluster = DiscoveredBleCluster(
            deviceAddress = "AA:BB:CC:DD:EE:FF",
            displayName = "Chetak TFT",
            rssi = -48,
            lastSeenElapsedMs = 1_000L
        )
        val fp = "b".repeat(64)
        val bootstrap = BleBootstrapPayload(
            deviceName = "Chetak TFT",
            wifiDirectSsid = "DIRECT-RL-123456",
            wifiDirectPassphrase = "StrongPass1234",
            hostIp = "192.168.49.1",
            controlPort = 44771,
            certFingerprintSha256 = fp,
            oneTimeNonce = "0123456789abcdef0123456789abcdef",
            expiresAtEpochSec = (System.currentTimeMillis() / 1000L) + 60L
        )
        fakeDirectLink.nextBootstrapResult = Result.success(bootstrap)

        val vm = createViewModel()

        // 1. Untrusted cluster -> must run explicit mTLS pairing (PAIR_REQUEST + mutual Cert ID approval)
        vm.connectViaDirectLink(cluster)
        advanceUntilIdle()
        assertEquals("Chetak TFT", fakeTransport.lastPairedBootstrap?.deviceName)
        assertEquals("192.168.49.1", fakeTransport.lastPairedBootstrap?.hostIp)
        assertNull(fakeTransport.lastTrustedPeer)

        // 2. Trusted cluster -> auto-authenticates via AUTH_TRUSTED_REQUEST over 192.168.49.1
        fakePeers.trustedPeers.value = listOf(
            TrustedPeer(certFingerprintSha256 = fp, deviceName = "Chetak TFT")
        )
        vm.connectViaDirectLink(cluster)
        advanceUntilIdle()
        assertEquals(fp, fakeTransport.lastTrustedPeer?.certFingerprintSha256)
        assertEquals("192.168.49.1", fakeTransport.lastTrustedHostOverride)
        assertEquals(44771, fakeTransport.lastTrustedPortOverride)
    }

    @Test
    fun directLinkBootstrapFailureSurfacesTypedError() = runTest(testDispatcher) {
        val cluster = DiscoveredBleCluster("AA:BB:CC:DD:EE:FF", "Chetak TFT", -52, 1_000L)
        fakeDirectLink.nextBootstrapResult = Result.failure(IllegalStateException("BLE read timed out"))

        val vm = createViewModel()
        vm.connectViaDirectLink(cluster)
        advanceUntilIdle()

        assertTrue(vm.pairingError.value is RideLinkError.DirectBootstrapFailed)
        vm.dismissPairingError()
        assertNull(vm.pairingError.value)
    }

    @Test
    fun connectToSavedPeerReconnectsInOneTapWithoutManualScanAndIgnoresAlreadyConnectedPeer() = runTest(testDispatcher) {
        val fp = "c1d2e3f4" + "a".repeat(56)
        val peer = TrustedPeer(certFingerprintSha256 = fp, deviceName = "motorola moto g64 5G")
        fakePeers.trustedPeers.value = listOf(peer)

        val bootstrap = BleBootstrapPayload(
            deviceName = "motorola moto g64 5G",
            wifiDirectSsid = "DIRECT-RL-998877",
            wifiDirectPassphrase = "FreshPass12345",
            hostIp = "192.168.49.1",
            controlPort = 44771,
            certFingerprintSha256 = fp,
            oneTimeNonce = "0123456789abcdef0123456789abcdef",
            expiresAtEpochSec = (System.currentTimeMillis() / 1000L) + 60L
        )
        fakeDirectLink.nextSavedBootstrapResult = Result.success(bootstrap)

        val vm = createViewModel()
        vm.connectToSavedPeer(peer)
        advanceUntilIdle()

        assertEquals(1, fakeDirectLink.savedBootstrapCalls)
        assertEquals(fp, fakeTransport.lastTrustedPeer?.certFingerprintSha256)
        assertEquals("192.168.49.1", fakeTransport.lastTrustedHostOverride)

        // When already connected to this exact peer, tapping Connect again must be a no-op
        fakeTransport.state.value = MirrorSessionUiState(
            state = MirrorSessionState.CONNECTED_IDLE,
            peerLabel = peer.deviceName,
            peerFingerprint = fp
        )
        vm.connectToSavedPeer(peer)
        advanceUntilIdle()
        assertEquals(1, fakeDirectLink.savedBootstrapCalls)

        val sameCluster = DiscoveredBleCluster(
            deviceAddress = "11:22:33:44:55:66",
            displayName = "motorola moto g64 5G",
            rssi = -45,
            lastSeenElapsedMs = 2_000L,
            fingerprintPrefixHex = "c1d2e3f4"
        )
        assertTrue(sameCluster.matchesTrustedPeer(peer))
        val differentSameModelPeer = TrustedPeer(
            certFingerprintSha256 = "99887766" + "b".repeat(56),
            deviceName = "motorola moto g64 5G"
        )
        assertEquals(false, sameCluster.matchesTrustedPeer(differentSameModelPeer))

        vm.connectViaDirectLink(sameCluster)
        advanceUntilIdle()
        assertEquals(0, fakeDirectLink.clusterBootstrapCalls)
    }

    @Test
    fun `clearing presenter disconnects transport before releasing direct link and stops capture service`() = runTest(testDispatcher) {
        val vm = createViewModel()
        val events = mutableListOf<String>()
        fakeCapture.onStopService = { events += "stopService" }
        fakeTransport.onDisconnectForShutdown = { events += "disconnectForShutdown" }
        fakeDirectLink.onReleaseDirectLink = { events += "releaseDirectLink" }

        val clearMethod = androidx.lifecycle.ViewModel::class.java.getDeclaredMethod("onCleared")
        clearMethod.isAccessible = true
        clearMethod.invoke(vm)

        assertEquals(1, fakeCapture.stopServiceCalls)
        assertEquals(1, fakeTransport.disconnectForShutdownCalls)
        assertEquals(1, fakeDirectLink.stopScanCalls)
        assertEquals(1, fakeDirectLink.releaseCalls)
        assertEquals(listOf("stopService", "disconnectForShutdown", "releaseDirectLink"), events)
    }

    // --- Pure Kotlin Test Fakes ---

    private class FakeNavigationRepository : NavigationRepository {
        val state = MutableStateFlow(NavigationUiState())
        override val uiState: StateFlow<NavigationUiState> = state
        override var onNavigationEndedCallback: (() -> Unit)? = null
        var lastSelectedDestination: Pair<String, String>? = null
        var lastDarkTheme: Boolean? = null
        var startCalls = 0
        var stopCalls = 0

        override fun initialize(activity: Activity) = Unit
        override fun attachNavigationFragment(fragment: NavigationFragment) = Unit
        override fun detachNavigationFragment() = Unit
        override fun setDarkTheme(isDark: Boolean) { lastDarkTheme = isDark }
        override fun recenterMap() = Unit
        override fun onPermissionRequired() = Unit
        override fun selectDestinationByPlaceId(placeId: String, label: String) {
            lastSelectedDestination = placeId to label
        }
        override fun startGuidance(): Boolean {
            startCalls++
            state.value = state.value.copy(status = NavigationStatus.NAVIGATING)
            return true
        }
        override fun stopGuidance() {
            stopCalls++
            state.value = state.value.copy(status = NavigationStatus.ROUTE_READY)
        }
        override fun clearError() {
            state.value = state.value.copy(error = null)
        }
    }

    private class FakePlacesRepository : PlacesRepository {
        var nextResult: Result<List<PlacePredictionItem>> = Result.success(emptyList())
        var searchCalls = 0
        var resetTokenCalls = 0
        override suspend fun search(query: String): Result<List<PlacePredictionItem>> {
            searchCalls++
            return nextResult
        }
        override fun resetSessionToken() { resetTokenCalls++ }
    }

    private class FakeSenderTransport : MirrorSenderTransport {
        val state = MutableStateFlow(MirrorSessionUiState())
        override val sessionState: StateFlow<MirrorSessionUiState> = state
        var lastPairedBootstrap: BleBootstrapPayload? = null
        var lastTrustedPeer: TrustedPeer? = null
        var lastTrustedHostOverride: String? = null
        var lastTrustedPortOverride: Int? = null
        var sessionStartCalls = 0
        var sessionStopCalls = 0
        var disconnectForShutdownCalls = 0
        var onDisconnectForShutdown: (() -> Unit)? = null

        override suspend fun pairWithBootstrap(bootstrap: BleBootstrapPayload, localDeviceName: String) {
            lastPairedBootstrap = bootstrap
        }
        override suspend fun connectToTrustedPeer(peer: TrustedPeer, hostOverride: String?, portOverride: Int?, localDeviceName: String) {
            lastTrustedPeer = peer
            lastTrustedHostOverride = hostOverride
            lastTrustedPortOverride = portOverride
        }
        override suspend fun sendSessionStart() { sessionStartCalls++ }
        override suspend fun sendSessionStop() { sessionStopCalls++ }
        override suspend fun sendMediaFrame(encodedBytes: ByteArray, width: Int, height: Int, capturedAtElapsedMs: Long, encodeTimeMs: Long) = Unit
        override suspend fun forgetCurrentPeer() = Unit
        override suspend fun disconnect() = Unit
        override fun disconnectForShutdown(reason: String) {
            disconnectForShutdownCalls++
            onDisconnectForShutdown?.invoke()
        }
        override fun clearError() { state.value = state.value.copy(error = null, errorMessage = null) }
        override fun clearNotice() { state.value = state.value.copy(sessionNotice = null) }
    }

    private class FakeTrustedPeerRepository : TrustedPeerRepository {
        override val trustedPeers = MutableStateFlow<List<TrustedPeer>>(emptyList())
        override fun trustPeer(peer: TrustedPeer) = Unit
        override fun updateLastEndpoint(fingerprintSha256: String, host: String, port: Int) = Unit
        override fun isTrusted(fingerprintSha256: String): Boolean = false
        override fun forgetPeer(fingerprintSha256: String) = Unit
    }

    private class FakeIdentityProvider : DeviceIdentityProvider {
        override fun ensureIdentity() = KeystoreIdentityManager.IdentityInfo(
            fingerprintSha256 = "a".repeat(64),
            shortFingerprint = "AAAA-AAAA-AAAA",
            securityLevelLabel = "TEE Hardware"
        )
    }

    private class FakeWirelessMonitor : WirelessReadinessMonitor {
        override val readiness = MutableStateFlow(
            WirelessReadinessState(bluetoothEnabled = true, wifiEnabled = true)
        )
        override fun refresh() = Unit
    }

    private class FakeCaptureController : CaptureServiceController {
        var armOffscreenCalls = 0
        var lastDarkTheme: Boolean? = null
        var startStreamingCalls = 0
        var pauseStreamingCalls = 0
        var stopServiceCalls = 0
        var onStopService: (() -> Unit)? = null
        override fun armOffscreenDisplay(isDarkTheme: Boolean) {
            armOffscreenCalls++
            lastDarkTheme = isDarkTheme
        }
        override fun updateDarkTheme(isDarkTheme: Boolean) { lastDarkTheme = isDarkTheme }
        override fun startStreaming() { startStreamingCalls++ }
        override fun pauseStreaming() { pauseStreamingCalls++ }
        override fun stopService() {
            stopServiceCalls++
            onStopService?.invoke()
        }
    }

    private class FakeDirectLinkClient : DirectLinkClientRepository {
        override val clientState = MutableStateFlow(DirectLinkClientUiState())
        var nextBootstrapResult: Result<BleBootstrapPayload> =
            Result.failure(IllegalStateException("Not configured"))
        var nextSavedBootstrapResult: Result<BleBootstrapPayload> =
            Result.failure(IllegalStateException("Not configured"))
        var clusterBootstrapCalls = 0
        var savedBootstrapCalls = 0
        var releaseCalls = 0
        var stopScanCalls = 0
        var onReleaseDirectLink: (() -> Unit)? = null

        override fun activeDirectNetwork(): Network? = null
        override fun startScanning() = Unit
        override fun stopScanning() { stopScanCalls++ }
        override suspend fun bootstrapAndJoin(cluster: DiscoveredBleCluster): Result<BleBootstrapPayload> {
            clusterBootstrapCalls++
            return nextBootstrapResult
        }
        override suspend fun bootstrapAndJoinSavedPeer(peer: TrustedPeer): Result<BleBootstrapPayload> {
            savedBootstrapCalls++
            return nextSavedBootstrapResult
        }
        override fun releaseDirectLink() {
            releaseCalls++
            onReleaseDirectLink?.invoke()
        }
        override fun clearError() = Unit
    }
}
