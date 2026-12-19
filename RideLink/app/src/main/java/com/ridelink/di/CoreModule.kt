package com.ridelink.di

import android.app.Application
import android.content.Context
import android.os.Build
import com.ridelink.core.common.WirelessRadioMonitor
import com.ridelink.core.security.KeystoreIdentityManager
import com.ridelink.core.security.PairingNonceManager
import com.ridelink.core.security.TrustedPeerStore
import com.ridelink.domain.pairing.DeviceIdentityProvider
import com.ridelink.domain.pairing.TrustedPeerRepository
import com.ridelink.domain.pairing.WirelessReadinessMonitor
import com.ridelink.domain.session.ReconnectPolicy
import dagger.Binds
import dagger.Module
import dagger.Provides
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import javax.inject.Singleton

@Module
abstract class CoreModule {

    @Binds
    @Singleton
    abstract fun bindWirelessReadinessMonitor(impl: WirelessRadioMonitor): WirelessReadinessMonitor

    @Binds
    @Singleton
    abstract fun bindDeviceIdentityProvider(impl: KeystoreIdentityManager): DeviceIdentityProvider

    @Binds
    @Singleton
    abstract fun bindTrustedPeerRepository(impl: TrustedPeerStore): TrustedPeerRepository

    companion object {
        @Provides
        @Singleton
        fun provideContext(application: Application): Context = application

        @Provides
        @Singleton
        fun providePairingNonceManager(): PairingNonceManager = PairingNonceManager(ttlSeconds = 60L)

        @Provides
        @Singleton
        fun provideReconnectPolicy(): ReconnectPolicy = ReconnectPolicy()

        @Provides
        @IoDispatcher
        fun provideIoDispatcher(): CoroutineDispatcher = Dispatchers.IO

        @Provides
        @LocalDeviceName
        fun provideLocalDeviceName(): String =
            "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "RideLink Device" }
    }
}
