package com.ridelink.domain.navigation

import android.app.Activity
import com.google.android.libraries.navigation.NavigationFragment
import com.ridelink.core.model.NavigationUiState
import com.ridelink.core.model.PlacePredictionItem
import kotlinx.coroutines.flow.StateFlow

interface PlacesRepository {
    suspend fun search(query: String): Result<List<PlacePredictionItem>>
    fun resetSessionToken()
}

interface NavigationRepository {
    val uiState: StateFlow<NavigationUiState>
    var onNavigationEndedCallback: (() -> Unit)?

    fun initialize(activity: Activity)
    fun attachNavigationFragment(fragment: NavigationFragment)
    fun detachNavigationFragment()
    fun setDarkTheme(isDark: Boolean)
    fun recenterMap()
    fun onPermissionRequired()
    fun selectDestinationByPlaceId(placeId: String, label: String)
    fun startGuidance(): Boolean
    fun stopGuidance()
    fun clearError()
}
