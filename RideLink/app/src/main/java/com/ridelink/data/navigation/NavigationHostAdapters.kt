package com.ridelink.data.navigation

import android.annotation.SuppressLint
import androidx.core.view.doOnLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.Observer
import com.google.android.gms.maps.GoogleMap
import com.google.android.libraries.navigation.AudioGuidanceSettings
import com.google.android.libraries.navigation.NavigationFragment
import com.google.android.libraries.navigation.Navigator
import com.google.android.libraries.navigation.OnNavigationUiChangedListener
import com.google.android.libraries.navigation.Waypoint
import com.ridelink.core.common.RideLinkLogger
import com.ridelink.core.model.RouteMetrics

internal enum class FragmentViewEvent {
    VIEW_CREATED,
    VIEW_STARTED,
    VIEW_RESUMED,
    VIEW_DESTROYED
}

internal interface NavigationMapHandle {
    fun setColorScheme(colorScheme: Int)
    fun disableDefaultMyLocationButton()
    fun setMyLocationEnabled(enabled: Boolean)
    fun followMyLocationTilted()
}

internal interface NavigationFragmentHost {
    val identityToken: Any
    val isAdded: Boolean
    val hasView: Boolean
    val viewLifecycleState: String
    val containerWidth: Int
    val containerHeight: Int
    val isNavigationUiEnabled: Boolean

    fun observeViewLifecycle(onEvent: (FragmentViewEvent) -> Unit): () -> Unit
    fun addNavigationUiChangedListener(onChanged: (Boolean) -> Unit): () -> Unit
    fun getMapAsync(onReady: (NavigationMapHandle) -> Unit)
    fun setForceNightMode(nightMode: Int)
    fun setNavigationUiEnabled(enabled: Boolean)
    fun setHeaderEnabled(enabled: Boolean)
    fun setEtaCardEnabled(enabled: Boolean)
    fun setRecenterButtonEnabled(enabled: Boolean)
    fun showRouteOverview()
    fun requestLayoutWhenReady()
}

internal interface NavigatorHandle {
    val isGuidanceRunning: Boolean
    val currentTimeAndDistance: RouteMetrics?

    fun setDestinationByPlaceId(placeId: String, onResult: (Navigator.RouteStatus) -> Unit)
    fun setVoiceAudioGuidance()
    fun setQuitServiceOnTaskRemoved()
    fun startGuidance()
    fun stopGuidance()
    fun clearDestinations()
    fun registerListeners(
        onTimeOrDistanceChanged: () -> Unit,
        onRouteChanged: () -> Unit,
        onArrival: () -> Unit
    )

    fun unregisterListeners()
    fun cleanup()
}

internal class AndroidNavigationMapHandle(
    private val map: GoogleMap
) : NavigationMapHandle {

    override fun setColorScheme(colorScheme: Int) {
        map.mapColorScheme = colorScheme
    }

    override fun disableDefaultMyLocationButton() {
        map.uiSettings.isMyLocationButtonEnabled = false
    }

    @SuppressLint("MissingPermission")
    override fun setMyLocationEnabled(enabled: Boolean) {
        map.isMyLocationEnabled = enabled
    }

    @SuppressLint("MissingPermission")
    override fun followMyLocationTilted() {
        map.followMyLocation(GoogleMap.CameraPerspective.TILTED)
    }
}

internal class AndroidNavigationFragmentHost(
    private val fragment: NavigationFragment
) : NavigationFragmentHost {

    override val identityToken: Any get() = fragment
    override val isAdded: Boolean get() = fragment.isAdded
    override val hasView: Boolean get() = fragment.view != null
    override val viewLifecycleState: String
        get() = runCatching {
            fragment.viewLifecycleOwnerLiveData.value?.lifecycle?.currentState?.name ?: "NO_VIEW"
        }.getOrDefault("UNAVAILABLE")
    override val containerWidth: Int get() = fragment.view?.width ?: 0
    override val containerHeight: Int get() = fragment.view?.height ?: 0
    override val isNavigationUiEnabled: Boolean
        get() = runCatching { fragment.isNavigationUiEnabled }.getOrDefault(false)

    override fun observeViewLifecycle(onEvent: (FragmentViewEvent) -> Unit): () -> Unit {
        var currentOwner: LifecycleOwner? = null
        var currentObserver: LifecycleEventObserver? = null

        fun detachCurrentOwner() {
            val owner = currentOwner
            val observer = currentObserver
            if (owner != null && observer != null) {
                owner.lifecycle.removeObserver(observer)
            }
            currentOwner = null
            currentObserver = null
        }

        val liveDataObserver = Observer<LifecycleOwner?> { owner ->
            detachCurrentOwner()
            if (owner == null) {
                onEvent(FragmentViewEvent.VIEW_DESTROYED)
                return@Observer
            }
            currentOwner = owner
            val lifecycleObserver = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_CREATE -> onEvent(FragmentViewEvent.VIEW_CREATED)
                    Lifecycle.Event.ON_START -> onEvent(FragmentViewEvent.VIEW_STARTED)
                    Lifecycle.Event.ON_RESUME -> onEvent(FragmentViewEvent.VIEW_RESUMED)
                    Lifecycle.Event.ON_DESTROY -> onEvent(FragmentViewEvent.VIEW_DESTROYED)
                    else -> Unit
                }
            }
            currentObserver = lifecycleObserver
            owner.lifecycle.addObserver(lifecycleObserver)
        }

        fragment.viewLifecycleOwnerLiveData.observeForever(liveDataObserver)

        return {
            fragment.viewLifecycleOwnerLiveData.removeObserver(liveDataObserver)
            detachCurrentOwner()
        }
    }

    override fun addNavigationUiChangedListener(onChanged: (Boolean) -> Unit): () -> Unit {
        val listener = OnNavigationUiChangedListener { enabled ->
            onChanged(enabled)
        }
        return try {
            fragment.addOnNavigationUiChangedListener(listener)
            val unsubscribe: () -> Unit = {
                runCatching { fragment.removeOnNavigationUiChangedListener(listener) }
            }
            unsubscribe
        } catch (err: RuntimeException) {
            RideLinkLogger.w(TAG, "Unable to attach OnNavigationUiChangedListener", err)
            val noOp: () -> Unit = {}
            noOp
        }
    }

    override fun getMapAsync(onReady: (NavigationMapHandle) -> Unit) {
        fragment.getMapAsync { map ->
            onReady(AndroidNavigationMapHandle(map))
        }
    }

    override fun setForceNightMode(nightMode: Int) {
        fragment.setForceNightMode(nightMode)
    }

    override fun setNavigationUiEnabled(enabled: Boolean) {
        fragment.setNavigationUiEnabled(enabled)
    }

    override fun setHeaderEnabled(enabled: Boolean) {
        fragment.setHeaderEnabled(enabled)
    }

    override fun setEtaCardEnabled(enabled: Boolean) {
        fragment.setEtaCardEnabled(enabled)
    }

    override fun setRecenterButtonEnabled(enabled: Boolean) {
        fragment.setRecenterButtonEnabled(enabled)
    }

    override fun showRouteOverview() {
        fragment.showRouteOverview()
    }

    override fun requestLayoutWhenReady() {
        val view = fragment.view ?: return
        if (view.isLaidOut && view.width > 0 && view.height > 0) {
            view.post {
                if (fragment.isAdded && fragment.view === view) {
                    view.requestLayout()
                }
            }
        } else {
            view.doOnLayout { laidOutView ->
                if (fragment.isAdded && fragment.view === laidOutView) {
                    laidOutView.post { laidOutView.requestLayout() }
                }
            }
        }
    }

    companion object {
        private const val TAG = "NavHost"
    }
}

internal class AndroidNavigatorHandle(
    private val navigator: Navigator
) : NavigatorHandle {

    private var remainingListener: Navigator.RemainingTimeOrDistanceChangedListener? = null
    private var routeChangedListener: Navigator.RouteChangedListener? = null
    private var arrivalListener: Navigator.ArrivalListener? = null

    override val isGuidanceRunning: Boolean
        get() = navigator.isGuidanceRunning

    override val currentTimeAndDistance: RouteMetrics?
        get() = navigator.currentTimeAndDistance?.let { td ->
            RouteMetrics(
                remainingMeters = td.meters,
                remainingSeconds = td.seconds
            )
        }

    @Suppress("DEPRECATION")
    override fun setDestinationByPlaceId(placeId: String, onResult: (Navigator.RouteStatus) -> Unit) {
        val waypoint = Waypoint.builder().setPlaceIdString(placeId).build()
        navigator.setDestination(waypoint).setOnResultListener { status ->
            onResult(status)
        }
    }

    override fun setVoiceAudioGuidance() {
        navigator.setAudioGuidanceSettings(
            AudioGuidanceSettings.builder()
                .setGuidanceMode(AudioGuidanceSettings.GuidanceMode.VOICE_ALERTS_AND_GUIDANCE)
                .build()
        )
    }

    override fun setQuitServiceOnTaskRemoved() {
        navigator.setTaskRemovedBehavior(Navigator.TaskRemovedBehavior.QUIT_SERVICE)
    }

    override fun startGuidance() {
        navigator.startGuidance()
    }

    override fun stopGuidance() {
        navigator.stopGuidance()
    }

    override fun clearDestinations() {
        navigator.clearDestinations()
    }

    override fun registerListeners(
        onTimeOrDistanceChanged: () -> Unit,
        onRouteChanged: () -> Unit,
        onArrival: () -> Unit
    ) {
        unregisterListeners()
        val rem = Navigator.RemainingTimeOrDistanceChangedListener { onTimeOrDistanceChanged() }
        val route = Navigator.RouteChangedListener { onRouteChanged() }
        val arrival = Navigator.ArrivalListener { onArrival() }

        remainingListener = rem
        routeChangedListener = route
        arrivalListener = arrival

        navigator.addRemainingTimeOrDistanceChangedListener(10, 50, rem)
        navigator.addRouteChangedListener(route)
        navigator.addArrivalListener(arrival)
    }

    override fun unregisterListeners() {
        remainingListener?.let { navigator.removeRemainingTimeOrDistanceChangedListener(it) }
        routeChangedListener?.let { navigator.removeRouteChangedListener(it) }
        arrivalListener?.let { navigator.removeArrivalListener(it) }
        remainingListener = null
        routeChangedListener = null
        arrivalListener = null
    }

    override fun cleanup() {
        navigator.cleanup()
    }
}
