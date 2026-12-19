package com.ridelink.data.navigation

import com.google.android.gms.maps.model.MapColorScheme
import com.google.android.libraries.navigation.ForceNightMode
import com.google.android.libraries.navigation.Navigator
import com.ridelink.R
import com.ridelink.core.model.NavigationStatus
import com.ridelink.core.model.RouteMetrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleNavigationManagerTest {

    @Test
    fun `guidance initialized before fragment readiness applies built-in UI once fragment view and map become ready`() {
        val manager = createManager()
        val navigator = FakeNavigatorHandle()
        manager.attachNavigatorHandle(navigator)

        // Select destination and start guidance BEFORE any NavigationFragment exists.
        manager.selectDestinationByPlaceId("place_1", "Bajaj Auto")
        navigator.emitRouteResult(Navigator.RouteStatus.OK)
        assertTrue(manager.startGuidance())
        assertEquals(NavigationStatus.NAVIGATING, manager.uiState.value.status)

        // Attach Fragment initially without a view (simulating transaction before onCreateView).
        val host = FakeNavigationFragmentHost(added = true, viewCreated = false)
        manager.attachFragmentHost(host)
        assertFalse(host.headerState)
        assertFalse(host.etaCardState)
        assertEquals(0, host.getMapAsyncCalls)

        // View is created -> getMapAsync requested and built-in navigation UI enabled immediately.
        host.emitViewLifecycle(FragmentViewEvent.VIEW_CREATED)
        assertEquals(1, host.getMapAsyncCalls)
        assertTrue(host.navUiState)
        assertTrue(host.headerState)
        assertTrue(host.etaCardState)
        assertTrue(host.recenterButtonState)
        assertTrue(host.layoutRequests >= 1)

        // GoogleMap finishes async initialization -> camera follows and UI remains active without duplicate getMapAsync.
        val map = FakeNavigationMapHandle()
        host.completeMapAsync(map)
        assertEquals(1, host.getMapAsyncCalls)
        assertTrue(map.myLocationState)
        assertTrue(map.followMyLocationCalls >= 1)
        assertTrue(host.headerState)
        assertTrue(host.etaCardState)
        assertTrue(host.recenterButtonState)
    }

    @Test
    fun `guidance initialized after fragment readiness enables built-in UI immediately on startGuidance`() {
        val manager = createManager()
        val host = FakeNavigationFragmentHost(added = true, viewCreated = true)
        val map = FakeNavigationMapHandle()
        manager.attachFragmentHost(host)
        host.completeMapAsync(map)

        val navigator = FakeNavigatorHandle()
        manager.attachNavigatorHandle(navigator)

        assertFalse(host.recenterButtonState)

        manager.selectDestinationByPlaceId("place_2", "Airport")
        navigator.emitRouteResult(Navigator.RouteStatus.OK)
        assertEquals(1, host.showRouteOverviewCalls)

        val layoutBeforeStart = host.layoutRequests
        assertTrue(manager.startGuidance())

        assertTrue(host.navUiState)
        assertTrue(host.headerState)
        assertTrue(host.etaCardState)
        assertTrue(host.recenterButtonState)
        assertTrue(host.layoutRequests > layoutBeforeStart)
    }

    @Test
    fun `stopping navigation clears destination and disables recenter button cleanly`() {
        val manager = createManager()
        val host = FakeNavigationFragmentHost(added = true, viewCreated = true)
        val navigator = FakeNavigatorHandle()
        manager.attachFragmentHost(host)
        manager.attachNavigatorHandle(navigator)
        startActiveRoute(manager, navigator, "place_a", "Destination A")

        manager.stopGuidance()
        assertEquals(NavigationStatus.READY, manager.uiState.value.status)
        assertEquals("Search destination", manager.uiState.value.statusMessage)
        assertNull(manager.uiState.value.destinationName)
        assertNull(manager.uiState.value.routeMetrics)
        assertFalse(host.recenterButtonState)

        startActiveRoute(manager, navigator, "place_b", "Destination B")
        assertEquals(NavigationStatus.NAVIGATING, manager.uiState.value.status)
        assertEquals("Destination B", manager.uiState.value.destinationName)
        assertTrue(host.headerState)
        assertTrue(host.etaCardState)
        assertTrue(host.recenterButtonState)
    }

    @Test
    fun `fragment detachment and reattachment during active navigation restores built-in UI and theme`() {
        val manager = createManager(initialDarkTheme = true)
        val navigator = FakeNavigatorHandle()
        val firstHost = FakeNavigationFragmentHost(added = true, viewCreated = true)
        val firstMap = FakeNavigationMapHandle()

        manager.attachFragmentHost(firstHost)
        firstHost.completeMapAsync(firstMap)
        manager.attachNavigatorHandle(navigator)
        startActiveRoute(manager, navigator, "place_6", "Lonavala")

        // Detach old Fragment (e.g. configuration change / screen re-entry)
        manager.detachNavigationFragment()
        assertTrue(firstHost.viewLifecycleUnsubscribed)
        assertTrue(firstHost.navUiListenerUnsubscribed)

        // Attach fresh Fragment while guidance is still running
        val secondHost = FakeNavigationFragmentHost(added = true, viewCreated = false)
        manager.attachFragmentHost(secondHost)
        secondHost.emitViewLifecycle(FragmentViewEvent.VIEW_CREATED)

        assertTrue(secondHost.navUiState)
        assertTrue(secondHost.headerState)
        assertTrue(secondHost.etaCardState)
        assertTrue(secondHost.recenterButtonState)
        assertEquals(ForceNightMode.FORCE_NIGHT, secondHost.nightModeState)

        val secondMap = FakeNavigationMapHandle()
        secondHost.completeMapAsync(secondMap)
        assertEquals(MapColorScheme.DARK, secondMap.colorSchemeState)

        // SDK reporting onNavigationUiChanged(true) triggers a fresh layout pass.
        val layoutCountBefore = secondHost.layoutRequests
        secondHost.emitNavigationUiChanged(true)
        assertTrue(secondHost.layoutRequests > layoutCountBefore)
    }

    @Test
    fun `reattaching navigator while guidance is already running restores NAVIGATING state and built-in UI`() {
        val manager = createManager()
        val host = FakeNavigationFragmentHost(added = true, viewCreated = true)
        val navigator = FakeNavigatorHandle(initiallyRunning = true).apply {
            currentTimeAndDistance = RouteMetrics(remainingMeters = 3100, remainingSeconds = 420)
        }
        manager.attachFragmentHost(host)
        manager.attachNavigatorHandle(navigator)

        assertEquals(1, navigator.quitServiceOnTaskRemovedCalls)
        assertEquals(NavigationStatus.NAVIGATING, manager.uiState.value.status)
        assertEquals(RouteMetrics(3100, 420), manager.uiState.value.routeMetrics)
        assertTrue(host.headerState)
        assertTrue(host.etaCardState)
        assertTrue(host.recenterButtonState)
    }

    @Test
    fun `cleanup tears down listeners fragment subscriptions and resets state`() {
        val manager = createManager()
        val host = FakeNavigationFragmentHost(added = true, viewCreated = true)
        val navigator = FakeNavigatorHandle()
        manager.attachFragmentHost(host)
        manager.attachNavigatorHandle(navigator)
        startActiveRoute(manager, navigator, "place_7", "Stop")

        manager.cleanup()

        assertTrue(host.viewLifecycleUnsubscribed)
        assertTrue(host.navUiListenerUnsubscribed)
        assertEquals(1, navigator.unregisterListenersCalls)
        assertEquals(1, navigator.cleanupCalls)
        assertEquals(NavigationStatus.UNINITIALIZED, manager.uiState.value.status)
        assertNull(manager.uiState.value.destinationName)
    }

    private fun startActiveRoute(
        manager: GoogleNavigationManager,
        navigator: FakeNavigatorHandle,
        placeId: String,
        label: String
    ) {
        manager.selectDestinationByPlaceId(placeId, label)
        navigator.emitRouteResult(Navigator.RouteStatus.OK)
        assertTrue(manager.startGuidance())
    }

    private fun createManager(initialDarkTheme: Boolean = false): GoogleNavigationManager {
        return GoogleNavigationManager(
            application = null,
            initialDarkTheme = initialDarkTheme,
            apiKeyValidator = { true },
            hasLocationPermissionProvider = { true },
            runOnMainThread = { it() },
            stringProvider = { resId, args ->
                when (resId) {
                    R.string.status_navigation_active -> "Navigating"
                    R.string.status_route_ready -> "Route ready"
                    R.string.status_route_stopped -> "Navigation stopped"
                    R.string.status_search_destination -> "Search destination"
                    R.string.status_route_calculating -> "Calculating ${args.firstOrNull() ?: ""}"
                    else -> "str_$resId"
                }
            }
        )
    }

    private class FakeNavigationMapHandle : NavigationMapHandle {
        var colorSchemeState: Int? = null
        var defaultMyLocationButtonDisabled = false
        var myLocationState = false
        var followMyLocationCalls = 0

        override fun setColorScheme(colorScheme: Int) {
            colorSchemeState = colorScheme
        }

        override fun disableDefaultMyLocationButton() {
            defaultMyLocationButtonDisabled = true
        }

        override fun setMyLocationEnabled(enabled: Boolean) {
            myLocationState = enabled
        }

        override fun followMyLocationTilted() {
            followMyLocationCalls++
        }
    }

    private class FakeNavigationFragmentHost(
        var added: Boolean,
        var viewCreated: Boolean
    ) : NavigationFragmentHost {
        override val identityToken: Any = Any()
        override val isAdded: Boolean get() = added
        override val hasView: Boolean get() = viewCreated
        override val viewLifecycleState: String get() = if (viewCreated) "RESUMED" else "NO_VIEW"
        override val containerWidth: Int get() = if (viewCreated) 1080 else 0
        override val containerHeight: Int get() = if (viewCreated) 1920 else 0

        var navUiState = false
        var headerState = false
        var etaCardState = false
        var recenterButtonState = false
        var nightModeState: Int? = null
        var showRouteOverviewCalls = 0
        var layoutRequests = 0
        var getMapAsyncCalls = 0
        var viewLifecycleUnsubscribed = false
        var navUiListenerUnsubscribed = false

        private var viewLifecycleCallback: ((FragmentViewEvent) -> Unit)? = null
        private var navUiCallback: ((Boolean) -> Unit)? = null
        private var pendingMapCallback: ((NavigationMapHandle) -> Unit)? = null

        override val isNavigationUiEnabled: Boolean get() = navUiState

        override fun observeViewLifecycle(onEvent: (FragmentViewEvent) -> Unit): () -> Unit {
            viewLifecycleCallback = onEvent
            return {
                viewLifecycleUnsubscribed = true
                viewLifecycleCallback = null
            }
        }

        override fun addNavigationUiChangedListener(onChanged: (Boolean) -> Unit): () -> Unit {
            navUiCallback = onChanged
            return {
                navUiListenerUnsubscribed = true
                navUiCallback = null
            }
        }

        override fun getMapAsync(onReady: (NavigationMapHandle) -> Unit) {
            getMapAsyncCalls++
            pendingMapCallback = onReady
        }

        fun emitViewLifecycle(event: FragmentViewEvent) {
            viewCreated = event != FragmentViewEvent.VIEW_DESTROYED
            viewLifecycleCallback?.invoke(event)
        }

        fun completeMapAsync(map: NavigationMapHandle) {
            val cb = pendingMapCallback
            pendingMapCallback = null
            cb?.invoke(map)
        }

        fun emitNavigationUiChanged(enabled: Boolean) {
            navUiState = enabled
            navUiCallback?.invoke(enabled)
        }

        override fun setForceNightMode(nightMode: Int) {
            nightModeState = nightMode
        }

        override fun setNavigationUiEnabled(enabled: Boolean) {
            navUiState = enabled
        }

        override fun setHeaderEnabled(enabled: Boolean) {
            headerState = enabled
        }

        override fun setEtaCardEnabled(enabled: Boolean) {
            etaCardState = enabled
        }

        override fun setRecenterButtonEnabled(enabled: Boolean) {
            recenterButtonState = enabled
        }

        override fun showRouteOverview() {
            showRouteOverviewCalls++
        }

        override fun requestLayoutWhenReady() {
            layoutRequests++
        }
    }

    private class FakeNavigatorHandle(
        initiallyRunning: Boolean = false
    ) : NavigatorHandle {
        private var running = initiallyRunning
        override val isGuidanceRunning: Boolean get() = running
        override var currentTimeAndDistance: RouteMetrics? = RouteMetrics(4000, 600)

        var unregisterListenersCalls = 0
        var cleanupCalls = 0
        var quitServiceOnTaskRemovedCalls = 0

        private var pendingRouteCallback: ((Navigator.RouteStatus) -> Unit)? = null
        private var onTimeOrDistanceChanged: (() -> Unit)? = null
        private var onRouteChanged: (() -> Unit)? = null
        private var onArrival: (() -> Unit)? = null

        override fun setDestinationByPlaceId(
            placeId: String,
            onResult: (Navigator.RouteStatus) -> Unit
        ) {
            pendingRouteCallback = onResult
        }

        fun emitRouteResult(status: Navigator.RouteStatus) {
            val cb = pendingRouteCallback
            pendingRouteCallback = null
            cb?.invoke(status)
        }

        override fun setVoiceAudioGuidance() = Unit

        override fun setQuitServiceOnTaskRemoved() {
            quitServiceOnTaskRemovedCalls++
        }

        override fun startGuidance() {
            running = true
        }

        override fun stopGuidance() {
            running = false
        }

        override fun clearDestinations() = Unit

        override fun registerListeners(
            onTimeOrDistanceChanged: () -> Unit,
            onRouteChanged: () -> Unit,
            onArrival: () -> Unit
        ) {
            this.onTimeOrDistanceChanged = onTimeOrDistanceChanged
            this.onRouteChanged = onRouteChanged
            this.onArrival = onArrival
        }

        override fun unregisterListeners() {
            unregisterListenersCalls++
            onTimeOrDistanceChanged = null
            onRouteChanged = null
            onArrival = null
        }

        override fun cleanup() {
            cleanupCalls++
        }
    }
}
