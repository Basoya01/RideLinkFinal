package com.ridelink.data.navigation

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.location.Location
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.location.LocationCompat
import com.google.android.gms.maps.model.MapColorScheme
import com.google.android.libraries.navigation.ForceNightMode
import com.google.android.libraries.navigation.NavigationApi
import com.google.android.libraries.navigation.NavigationFragment
import com.google.android.libraries.navigation.Navigator
import com.google.android.libraries.navigation.RoadSnappedLocationProvider
import com.ridelink.BuildConfig
import com.ridelink.R
import com.ridelink.core.common.RideLinkLogger
import com.ridelink.core.error.RideLinkError
import com.ridelink.core.model.NavigationStatus
import com.ridelink.core.model.NavigationUiState
import com.ridelink.core.model.RouteMetrics
import com.ridelink.domain.navigation.NavigationRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GoogleNavigationManager internal constructor(
    private val application: Application?,
    initialDarkTheme: Boolean,
    private val apiKeyValidator: () -> Boolean,
    private val hasLocationPermissionProvider: () -> Boolean,
    private val runOnMainThread: (() -> Unit) -> Unit,
    private val stringProvider: (Int, Array<out Any>) -> String
) : NavigationRepository {

    @Inject
    constructor(application: Application) : this(
        application = application,
        initialDarkTheme = (application.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES,
        apiKeyValidator = {
            val key = BuildConfig.MAPS_API_KEY
            key.isNotBlank() && !key.startsWith("REPLACE_WITH")
        },
        hasLocationPermissionProvider = {
            ContextCompat.checkSelfPermission(
                application,
                Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(
                    application,
                    Manifest.permission.ACCESS_COARSE_LOCATION
                ) == PackageManager.PERMISSION_GRANTED
        },
        runOnMainThread = { block ->
            if (Looper.myLooper() == Looper.getMainLooper()) {
                block()
            } else {
                Handler(Looper.getMainLooper()).post(block)
            }
        },
        stringProvider = { resId, args ->
            if (args.isEmpty()) application.getString(resId) else application.getString(resId, *args)
        }
    )

    private val _uiState = MutableStateFlow(
        NavigationUiState(apiKeyConfigured = apiKeyValidator())
    )
    override val uiState: StateFlow<NavigationUiState> = _uiState.asStateFlow()

    private var navigatorHandle: NavigatorHandle? = null
    private var fragmentHost: NavigationFragmentHost? = null
    private var mapHandle: NavigationMapHandle? = null
    private var locationProvider: RoadSnappedLocationProvider? = null

    private var viewLifecycleUnsubscribe: (() -> Unit)? = null
    private var navUiChangedUnsubscribe: (() -> Unit)? = null

    private var listenersRegistered = false
    private var navigatorRequestInFlight = false
    private var mapCallbackInFlight = false
    private var isDarkTheme: Boolean = initialDarkTheme

    override var onNavigationEndedCallback: (() -> Unit)? = null

    private val locationListener = object : RoadSnappedLocationProvider.LocationListener {
        override fun onLocationChanged(location: Location) {
            updateMockLocationFlag(LocationCompat.isMock(location))
        }

        override fun onRawLocationUpdate(location: Location) {
            updateMockLocationFlag(LocationCompat.isMock(location))
        }
    }

    private fun updateMockLocationFlag(isMock: Boolean) {
        _uiState.update { state ->
            if (state.isMockLocationDetected != isMock) {
                state.copy(isMockLocationDetected = isMock)
            } else {
                state
            }
        }
    }

    fun hasValidApiKey(): Boolean = apiKeyValidator()

    override fun attachNavigationFragment(fragment: NavigationFragment) {
        attachFragmentHost(AndroidNavigationFragmentHost(fragment))
    }

    internal fun attachFragmentHost(host: NavigationFragmentHost) {
        runOnMainThread {
            RideLinkLogger.d(
                TAG,
                "attachNavigationFragment: isAdded=${host.isAdded}, hasView=${host.hasView}, " +
                    "viewState=${host.viewLifecycleState}, size=${host.containerWidth}x${host.containerHeight}, " +
                    "status=${_uiState.value.status}"
            )
            if (fragmentHost?.identityToken === host.identityToken) {
                val activeHost = fragmentHost ?: host
                ensureNavigationUiChangedListener(activeHost)
                requestMapIfNeeded(activeHost)
                syncNavigationUiState("fragment_reconfirmed")
                return@runOnMainThread
            }

            clearFragmentSubscriptions()
            fragmentHost = host
            mapHandle = null
            mapCallbackInFlight = false

            viewLifecycleUnsubscribe = host.observeViewLifecycle { event ->
                runOnMainThread {
                    if (fragmentHost !== host) return@runOnMainThread
                    RideLinkLogger.d(
                        TAG,
                        "Fragment view lifecycle=$event: isAdded=${host.isAdded}, hasView=${host.hasView}, " +
                            "size=${host.containerWidth}x${host.containerHeight}, status=${_uiState.value.status}"
                    )
                    when (event) {
                        FragmentViewEvent.VIEW_CREATED,
                        FragmentViewEvent.VIEW_STARTED,
                        FragmentViewEvent.VIEW_RESUMED -> {
                            ensureNavigationUiChangedListener(host)
                            requestMapIfNeeded(host)
                            syncNavigationUiState("fragment_${event.name.lowercase()}")
                        }

                        FragmentViewEvent.VIEW_DESTROYED -> {
                            navUiChangedUnsubscribe?.invoke()
                            navUiChangedUnsubscribe = null
                            mapHandle = null
                            mapCallbackInFlight = false
                        }
                    }
                }
            }

            if (host.isAdded && host.hasView) {
                ensureNavigationUiChangedListener(host)
                requestMapIfNeeded(host)
                syncNavigationUiState("fragment_attached")
            }
        }
    }

    override fun detachNavigationFragment() {
        runOnMainThread {
            RideLinkLogger.d(TAG, "detachNavigationFragment: wasAttached=${fragmentHost != null}")
            clearFragmentSubscriptions()
            fragmentHost = null
            mapHandle = null
            mapCallbackInFlight = false
        }
    }

    private fun clearFragmentSubscriptions() {
        navUiChangedUnsubscribe?.invoke()
        navUiChangedUnsubscribe = null
        viewLifecycleUnsubscribe?.invoke()
        viewLifecycleUnsubscribe = null
    }

    private fun ensureNavigationUiChangedListener(host: NavigationFragmentHost) {
        if (navUiChangedUnsubscribe != null || !host.isAdded || !host.hasView) return
        navUiChangedUnsubscribe = host.addNavigationUiChangedListener { enabled ->
            runOnMainThread {
                if (fragmentHost !== host) return@runOnMainThread
                RideLinkLogger.d(
                    TAG,
                    "onNavigationUiChanged: enabled=$enabled, status=${_uiState.value.status}, " +
                        "size=${host.containerWidth}x${host.containerHeight}"
                )
                if (enabled) {
                    host.requestLayoutWhenReady()
                }
            }
        }
    }

    override fun setDarkTheme(isDark: Boolean) {
        runOnMainThread {
            isDarkTheme = isDark
            applyMapTheme()
            if (_uiState.value.status == NavigationStatus.NAVIGATING) {
                syncNavigationUiState("theme_changed")
            }
        }
    }

    private fun applyMapTheme() {
        val nightMode = if (isDarkTheme) ForceNightMode.FORCE_NIGHT else ForceNightMode.FORCE_DAY
        val colorScheme = if (isDarkTheme) MapColorScheme.DARK else MapColorScheme.LIGHT
        fragmentHost?.takeIf { it.isAdded && it.hasView }?.let { host ->
            runCatching { host.setForceNightMode(nightMode) }
                .onFailure { err -> RideLinkLogger.w(TAG, "Deferred forceNightMode update", err) }
        }
        mapHandle?.let { map ->
            runCatching { map.setColorScheme(colorScheme) }
                .onFailure { err -> RideLinkLogger.w(TAG, "Deferred mapColorScheme update", err) }
        }
    }

    override fun recenterMap() {
        runOnMainThread {
            followMapIfReady()
        }
    }

    override fun onPermissionRequired() {
        val msg = str(R.string.error_location_permission)
        _uiState.update {
            it.copy(
                status = NavigationStatus.NEEDS_PERMISSION,
                statusMessage = msg,
                error = RideLinkError.PermissionDenied(msg)
            )
        }
    }

    override fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    override fun initialize(activity: Activity) {
        runOnMainThread {
            if (!hasValidApiKey()) {
                val msg = str(R.string.error_navigation_unavailable)
                RideLinkLogger.e(TAG, "initialize aborted: MAPS_API_KEY missing or placeholder")
                _uiState.update {
                    it.copy(
                        status = NavigationStatus.ERROR,
                        apiKeyConfigured = false,
                        statusMessage = msg,
                        error = RideLinkError.ApiAuthorizationFailed(400, msg)
                    )
                }
                return@runOnMainThread
            }

            val existingNav = navigatorHandle
            if (existingNav != null) {
                RideLinkLogger.d(
                    TAG,
                    "initialize: reusing existing Navigator (isGuidanceRunning=${existingNav.isGuidanceRunning}, " +
                        "status=${_uiState.value.status})"
                )
                if (existingNav.isGuidanceRunning && _uiState.value.status != NavigationStatus.NAVIGATING) {
                    _uiState.update {
                        it.copy(
                            status = NavigationStatus.NAVIGATING,
                            statusMessage = str(R.string.status_navigation_active),
                            error = null
                        )
                    }
                    refreshTimeAndDistance()
                } else if (_uiState.value.status == NavigationStatus.UNINITIALIZED ||
                    _uiState.value.status == NavigationStatus.NEEDS_PERMISSION ||
                    _uiState.value.status == NavigationStatus.NEEDS_TERMS ||
                    _uiState.value.status == NavigationStatus.ERROR ||
                    _uiState.value.status == NavigationStatus.READY
                ) {
                    _uiState.update {
                        it.copy(
                            status = NavigationStatus.READY,
                            statusMessage = str(R.string.status_search_destination),
                            error = null
                        )
                    }
                }
                fragmentHost?.let { host ->
                    ensureNavigationUiChangedListener(host)
                    requestMapIfNeeded(host)
                }
                syncNavigationUiState("initialize_reuse")
                return@runOnMainThread
            }

            if (navigatorRequestInFlight) {
                RideLinkLogger.d(TAG, "initialize: Navigator request already in flight")
                return@runOnMainThread
            }

            val app = application ?: return@runOnMainThread
            if (!NavigationApi.areTermsAccepted(app)) {
                navigatorRequestInFlight = true
                _uiState.update { it.copy(status = NavigationStatus.NEEDS_TERMS, error = null) }
                NavigationApi.showTermsAndConditionsDialog(
                    activity,
                    "RideLink",
                    null
                ) { accepted ->
                    navigatorRequestInFlight = false
                    if (accepted) {
                        requestNavigator(activity)
                    } else {
                        val msg = str(R.string.error_navigation_terms)
                        RideLinkLogger.w(TAG, "Navigation terms declined by user")
                        _uiState.update {
                            it.copy(
                                status = NavigationStatus.NEEDS_TERMS,
                                statusMessage = msg,
                                error = RideLinkError.NavigationFailure(msg)
                            )
                        }
                    }
                }
            } else {
                requestNavigator(activity)
            }
        }
    }

    private fun requestNavigator(activity: Activity) {
        navigatorRequestInFlight = true
        RideLinkLogger.d(TAG, "Requesting Google Navigator singleton")
        NavigationApi.getNavigator(
            activity,
            object : NavigationApi.NavigatorListener {
                override fun onNavigatorReady(nav: Navigator) {
                    navigatorRequestInFlight = false
                    RideLinkLogger.d(TAG, "Navigator ready: isGuidanceRunning=${nav.isGuidanceRunning}")
                    attachNavigatorHandle(AndroidNavigatorHandle(nav))
                    registerRoadSnappedLocationProvider()
                }

                override fun onError(@NavigationApi.ErrorCode errorCode: Int) {
                    navigatorRequestInFlight = false
                    RideLinkLogger.e(TAG, "NavigationApi.getNavigator failed: errorCode=$errorCode")
                    val (reason, typedError) = when (errorCode) {
                        NavigationApi.ErrorCode.NOT_AUTHORIZED -> {
                            val msg = str(R.string.error_navigation_not_authorized)
                            msg to RideLinkError.ApiAuthorizationFailed(403, msg)
                        }
                        NavigationApi.ErrorCode.TERMS_NOT_ACCEPTED -> {
                            val msg = str(R.string.error_navigation_terms)
                            msg to RideLinkError.NavigationFailure(msg)
                        }
                        NavigationApi.ErrorCode.LOCATION_PERMISSION_MISSING -> {
                            val msg = str(R.string.error_navigation_permission)
                            msg to RideLinkError.PermissionDenied(msg)
                        }
                        else -> {
                            val msg = str(R.string.error_navigation_start)
                            msg to RideLinkError.NavigationFailure(msg)
                        }
                    }
                    _uiState.update {
                        it.copy(
                            status = NavigationStatus.ERROR,
                            statusMessage = reason,
                            error = typedError
                        )
                    }
                }
            }
        )
    }

    internal fun attachNavigatorHandle(nav: NavigatorHandle) {
        runOnMainThread {
            navigatorHandle = nav
            runCatching { nav.setQuitServiceOnTaskRemoved() }
                .onFailure { err -> RideLinkLogger.w(TAG, "Unable to set QUIT_SERVICE task removed behavior", err) }
            registerNavigatorListeners(nav)

            if (nav.isGuidanceRunning) {
                _uiState.update {
                    it.copy(
                        status = NavigationStatus.NAVIGATING,
                        statusMessage = str(R.string.status_navigation_active),
                        error = null
                    )
                }
                refreshTimeAndDistance()
            } else {
                _uiState.update { state ->
                    if (state.status == NavigationStatus.UNINITIALIZED ||
                        state.status == NavigationStatus.NEEDS_PERMISSION ||
                        state.status == NavigationStatus.NEEDS_TERMS ||
                        state.status == NavigationStatus.ERROR
                    ) {
                        state.copy(
                            status = NavigationStatus.READY,
                            statusMessage = str(R.string.status_search_destination),
                            error = null
                        )
                    } else {
                        state.copy(error = null)
                    }
                }
            }

            fragmentHost?.let { host ->
                ensureNavigationUiChangedListener(host)
                requestMapIfNeeded(host)
            }
            syncNavigationUiState("navigator_ready")
            followMapIfReady()
        }
    }

    private fun registerRoadSnappedLocationProvider() {
        val app = application ?: return
        if (locationProvider != null) return
        locationProvider = runCatching {
            NavigationApi.getRoadSnappedLocationProvider(app)?.also { provider ->
                provider.addLocationListener(locationListener)
            }
        }.onFailure { err ->
            RideLinkLogger.w(TAG, "Unable to attach RoadSnappedLocationProvider", err)
        }.getOrNull()
    }

    private fun registerNavigatorListeners(nav: NavigatorHandle) {
        if (listenersRegistered) return
        listenersRegistered = true
        nav.registerListeners(
            onTimeOrDistanceChanged = { refreshTimeAndDistance() },
            onRouteChanged = {
                RideLinkLogger.d(TAG, "Navigator onRouteChanged")
                refreshTimeAndDistance()
            },
            onArrival = {
                RideLinkLogger.d(TAG, "Navigator onArrival")
                stopGuidanceInternal(arrived = true)
                onNavigationEndedCallback?.invoke()
            }
        )
    }

    private fun requestMapIfNeeded(host: NavigationFragmentHost) {
        if (fragmentHost !== host) return
        if (mapHandle != null || mapCallbackInFlight) return
        if (!host.isAdded || !host.hasView) {
            RideLinkLogger.d(
                TAG,
                "Deferring getMapAsync until Fragment view is ready: isAdded=${host.isAdded}, hasView=${host.hasView}"
            )
            return
        }

        mapCallbackInFlight = true
        RideLinkLogger.d(
            TAG,
            "Invoking getMapAsync: viewState=${host.viewLifecycleState}, size=${host.containerWidth}x${host.containerHeight}"
        )
        host.getMapAsync { map ->
            runOnMainThread {
                mapCallbackInFlight = false
                if (fragmentHost !== host) {
                    RideLinkLogger.d(TAG, "Ignoring stale getMapAsync callback from detached Fragment")
                    return@runOnMainThread
                }
                mapHandle = map
                RideLinkLogger.d(
                    TAG,
                    "GoogleMap ready: size=${host.containerWidth}x${host.containerHeight}, " +
                        "status=${_uiState.value.status}, isGuidanceRunning=${navigatorHandle?.isGuidanceRunning}"
                )
                runCatching {
                    map.disableDefaultMyLocationButton()
                    if (hasLocationPermissionProvider()) {
                        map.setMyLocationEnabled(true)
                    }
                }.onFailure { err ->
                    RideLinkLogger.w(TAG, "Unable to configure GoogleMap layer", err)
                }

                syncNavigationUiState("map_ready")
                followMapIfReady()
            }
        }
    }

    private fun syncNavigationUiState(reason: String) {
        val host = fragmentHost ?: return
        val status = _uiState.value.status
        val isGuidanceRunning = navigatorHandle?.isGuidanceRunning == true
        val shouldShowActiveUi = status == NavigationStatus.NAVIGATING || isGuidanceRunning

        RideLinkLogger.d(
            TAG,
            "syncNavigationUiState($reason): isAdded=${host.isAdded}, hasView=${host.hasView}, " +
                "viewState=${host.viewLifecycleState}, size=${host.containerWidth}x${host.containerHeight}, " +
                "mapReady=${mapHandle != null}, status=$status, isGuidanceRunning=$isGuidanceRunning, " +
                "sdkNavUiEnabled=${host.isNavigationUiEnabled}"
        )

        applyMapTheme()

        if (!host.isAdded || !host.hasView) {
            return
        }

        if (shouldShowActiveUi) {
            enableActiveNavigationUi(host, reason)
            followMapIfReady()
        } else {
            runCatching { host.setRecenterButtonEnabled(false) }
                .onFailure { err -> RideLinkLogger.w(TAG, "Deferred setRecenterButtonEnabled(false)", err) }
        }
    }

    private fun enableActiveNavigationUi(host: NavigationFragmentHost, reason: String) {
        runCatching {
            host.setNavigationUiEnabled(true)
            host.setHeaderEnabled(true)
            host.setEtaCardEnabled(true)
            host.setRecenterButtonEnabled(true)
            host.requestLayoutWhenReady()
            RideLinkLogger.d(
                TAG,
                "enableActiveNavigationUi($reason): header=true, eta=true, recenter=true, " +
                    "sdkNavUiEnabled=${host.isNavigationUiEnabled}, size=${host.containerWidth}x${host.containerHeight}"
            )
        }.onFailure { err ->
            RideLinkLogger.w(TAG, "Deferred enableActiveNavigationUi($reason)", err)
        }
    }

    private fun followMapIfReady() {
        val map = mapHandle ?: return
        if (navigatorHandle == null || !hasLocationPermissionProvider()) return
        runCatching { map.followMyLocationTilted() }
            .onFailure { err -> RideLinkLogger.w(TAG, "followMyLocation deferred", err) }
    }

    override fun selectDestinationByPlaceId(placeId: String, label: String) {
        runOnMainThread {
            if (placeId.isBlank()) {
                val msg = str(R.string.error_destination_invalid)
                _uiState.update { state ->
                    state.copy(
                        status = NavigationStatus.READY,
                        statusMessage = msg,
                        error = RideLinkError.NavigationFailure(msg)
                    )
                }
                return@runOnMainThread
            }
            calculateRoute(placeId, label)
        }
    }

    private fun calculateRoute(placeId: String, label: String) {
        val nav = navigatorHandle ?: run {
            val msg = str(R.string.status_navigation_starting)
            RideLinkLogger.w(TAG, "calculateRoute deferred: Navigator not initialized yet")
            _uiState.update { it.copy(statusMessage = msg) }
            return
        }

        _uiState.update {
            it.copy(
                status = NavigationStatus.CALCULATING_ROUTE,
                destinationName = label,
                routeMetrics = null,
                statusMessage = str(R.string.status_route_calculating, label),
                error = null
            )
        }

        val requestResult = runCatching {
            nav.setDestinationByPlaceId(placeId) { routeStatus ->
                runOnMainThread {
                    RideLinkLogger.d(TAG, "Route calculation finished: routeStatus=$routeStatus")
                    when (routeStatus) {
                        Navigator.RouteStatus.OK -> {
                            refreshTimeAndDistance()
                            fragmentHost?.takeIf { it.isAdded && it.hasView }?.let { host ->
                                runCatching { host.showRouteOverview() }
                                    .onFailure { err -> RideLinkLogger.w(TAG, "showRouteOverview skipped", err) }
                            }
                            _uiState.update {
                                it.copy(
                                    status = NavigationStatus.ROUTE_READY,
                                    destinationName = label,
                                    statusMessage = str(R.string.status_route_ready),
                                    error = null
                                )
                            }
                        }

                        Navigator.RouteStatus.NO_ROUTE_FOUND -> {
                            val msg = str(R.string.status_route_not_found, label)
                            _uiState.update {
                                it.copy(
                                    status = NavigationStatus.READY,
                                    statusMessage = msg,
                                    error = RideLinkError.NavigationFailure(msg)
                                )
                            }
                        }

                        Navigator.RouteStatus.NETWORK_ERROR -> {
                            val msg = str(R.string.error_route_unavailable)
                            _uiState.update {
                                it.copy(
                                    status = NavigationStatus.READY,
                                    statusMessage = msg,
                                    error = RideLinkError.NetworkUnavailable(msg)
                                )
                            }
                        }

                        else -> {
                            RideLinkLogger.w(TAG, "Route calculation returned $routeStatus")
                            val msg = str(R.string.error_route_calculation)
                            _uiState.update {
                                it.copy(
                                    status = NavigationStatus.READY,
                                    statusMessage = msg,
                                    error = RideLinkError.NavigationFailure(msg)
                                )
                            }
                        }
                    }
                }
            }
        }
        if (requestResult.isFailure) {
            RideLinkLogger.w(TAG, "Invalid waypoint placeId", requestResult.exceptionOrNull())
            val msg = str(R.string.error_destination_invalid)
            _uiState.update { state ->
                state.copy(
                    status = NavigationStatus.READY,
                    statusMessage = msg,
                    error = RideLinkError.NavigationFailure(msg)
                )
            }
        }
    }

    override fun startGuidance(): Boolean {
        val nav = navigatorHandle ?: run {
            val msg = str(R.string.error_navigation_start)
            RideLinkLogger.w(TAG, "startGuidance rejected: Navigator not initialized")
            _uiState.update {
                it.copy(
                    status = NavigationStatus.ERROR,
                    statusMessage = msg,
                    error = RideLinkError.NavigationFailure(msg)
                )
            }
            return false
        }

        if (_uiState.value.status != NavigationStatus.ROUTE_READY) {
            val msg = str(R.string.error_navigation_route_not_ready)
            RideLinkLogger.w(TAG, "startGuidance rejected: status=${_uiState.value.status}")
            _uiState.update {
                it.copy(
                    statusMessage = msg,
                    error = RideLinkError.NavigationFailure(msg)
                )
            }
            return false
        }

        runCatching { nav.setVoiceAudioGuidance() }
            .onFailure { err -> RideLinkLogger.w(TAG, "Audio guidance configuration skipped", err) }

        _uiState.update {
            it.copy(
                status = NavigationStatus.NAVIGATING,
                statusMessage = str(R.string.status_navigation_active),
                error = null
            )
        }

        val startResult = runCatching { nav.startGuidance() }
        if (startResult.isFailure) {
            val err = startResult.exceptionOrNull()
            RideLinkLogger.e(TAG, "startGuidance() threw exception", err)
            val msg = str(R.string.error_navigation_start)
            _uiState.update {
                it.copy(
                    status = NavigationStatus.ROUTE_READY,
                    statusMessage = msg,
                    error = RideLinkError.NavigationFailure(msg)
                )
            }
            return false
        }

        RideLinkLogger.d(
            TAG,
            "startGuidance() succeeded: isGuidanceRunning=${nav.isGuidanceRunning}, " +
                "fragmentAttached=${fragmentHost != null}"
        )

        runOnMainThread {
            fragmentHost?.let { host ->
                ensureNavigationUiChangedListener(host)
                requestMapIfNeeded(host)
            }
            syncNavigationUiState("start_guidance")
            refreshTimeAndDistance()
        }

        return _uiState.value.status == NavigationStatus.NAVIGATING
    }

    override fun stopGuidance() {
        runOnMainThread {
            stopGuidanceInternal(arrived = false)
        }
    }

    private fun stopGuidanceInternal(arrived: Boolean) {
        val nav = navigatorHandle
        if (nav != null) {
            runCatching { nav.stopGuidance() }
                .onFailure { err -> RideLinkLogger.w(TAG, "stopGuidance failed", err) }
            runCatching { nav.clearDestinations() }
                .onFailure { err -> RideLinkLogger.w(TAG, "clearDestinations failed", err) }
        }

        val previousDest = _uiState.value.destinationName
        val nextStatus = if (arrived) NavigationStatus.ARRIVED else NavigationStatus.READY
        RideLinkLogger.d(
            TAG,
            "stopGuidanceInternal(arrived=$arrived): status ${_uiState.value.status} -> $nextStatus"
        )
        _uiState.update {
            it.copy(
                status = nextStatus,
                destinationName = if (arrived) previousDest else null,
                routeMetrics = if (arrived) RouteMetrics(0, 0) else null,
                statusMessage = if (arrived) {
                    str(R.string.status_arrived, previousDest ?: str(R.string.destination_default))
                } else {
                    str(R.string.status_search_destination)
                },
                error = null
            )
        }
        syncNavigationUiState(if (arrived) "arrived" else "stop_guidance")
        followMapIfReady()
    }

    private fun refreshTimeAndDistance() {
        val metrics = runCatching { navigatorHandle?.currentTimeAndDistance }.getOrNull() ?: return
        _uiState.update { it.copy(routeMetrics = metrics) }
    }

    fun cleanup() {
        runOnMainThread {
            RideLinkLogger.d(TAG, "cleanup: tearing down Navigator listeners and Fragment host")
            clearFragmentSubscriptions()

            val nav = navigatorHandle
            if (nav != null) {
                if (listenersRegistered) {
                    listenersRegistered = false
                    runCatching { nav.unregisterListeners() }
                }
                runCatching { nav.cleanup() }
            }

            locationProvider?.removeLocationListener(locationListener)
            locationProvider = null
            navigatorHandle = null
            navigatorRequestInFlight = false
            fragmentHost = null
            mapHandle = null
            mapCallbackInFlight = false

            _uiState.update {
                it.copy(
                    status = NavigationStatus.UNINITIALIZED,
                    destinationName = null,
                    routeMetrics = null,
                    statusMessage = null,
                    error = null
                )
            }
        }
    }

    private fun str(resId: Int, vararg args: Any): String = stringProvider(resId, args)

    companion object {
        private const val TAG = "NavManager"
    }
}
