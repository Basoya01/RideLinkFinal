package com.ridelink.di

import android.app.Application
import com.ridelink.BuildConfig
import com.ridelink.data.navigation.GoogleNavigationManager
import com.ridelink.data.navigation.PlacesSearchDataSource
import com.ridelink.data.network.PlacesApiService
import com.ridelink.data.network.RetrofitClient
import com.ridelink.data.network.interceptor.GoogleApiHeaderInterceptor
import com.ridelink.domain.navigation.NavigationRepository
import com.ridelink.domain.navigation.PlacesRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import kotlinx.serialization.json.Json
import javax.inject.Singleton

@Module
abstract class NetworkNavigationModule {

    @Binds
    @Singleton
    abstract fun bindPlacesRepository(impl: PlacesSearchDataSource): PlacesRepository

    @Binds
    @Singleton
    abstract fun bindNavigationRepository(impl: GoogleNavigationManager): NavigationRepository

    companion object {
        @Provides
        @Singleton
        fun providePlacesApiService(application: Application): PlacesApiService =
            RetrofitClient.createPlacesApiService(application)

        @Provides
        @Singleton
        fun provideJson(): Json = RetrofitClient.json

        @Provides
        @MapsApiKey
        fun provideMapsApiKey(): String = BuildConfig.MAPS_API_KEY

        @Provides
        @AppPackageName
        fun provideAppPackageName(application: Application): String = application.packageName

        @Provides
        @SigningSha1Provider
        fun provideSigningSha1Provider(application: Application): @JvmSuppressWildcards () -> String? =
            { GoogleApiHeaderInterceptor.getSigningCertSha1(application) }
    }
}
