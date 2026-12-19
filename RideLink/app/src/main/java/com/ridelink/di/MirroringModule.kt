package com.ridelink.di

import com.ridelink.data.mirroring.AndroidCaptureServiceController
import com.ridelink.data.mirroring.DualSocketMtlsReceiverTransport
import com.ridelink.data.mirroring.DualSocketMtlsSenderTransport
import com.ridelink.data.mirroring.WebpFrameEncoder
import com.ridelink.data.pairing.WifiDirectBleClientManager
import com.ridelink.data.pairing.WifiDirectBleHostManager
import com.ridelink.domain.pairing.DirectLinkClientRepository
import com.ridelink.domain.pairing.DirectLinkHostRepository
import com.ridelink.domain.pairing.DirectNetworkProvider
import com.ridelink.domain.session.CaptureServiceController
import com.ridelink.domain.session.FrameEncoder
import com.ridelink.domain.session.MirrorReceiverTransport
import com.ridelink.domain.session.MirrorSenderTransport
import dagger.Binds
import dagger.Module
import dagger.Provides
import javax.inject.Singleton

@Module
abstract class MirroringModule {

    @Binds
    @Singleton
    abstract fun bindDirectLinkHostRepository(impl: WifiDirectBleHostManager): DirectLinkHostRepository

    @Binds
    @Singleton
    abstract fun bindDirectLinkClientRepository(impl: WifiDirectBleClientManager): DirectLinkClientRepository

    @Binds
    @Singleton
    abstract fun bindDirectNetworkProvider(impl: WifiDirectBleClientManager): DirectNetworkProvider

    @Binds
    @Singleton
    abstract fun bindMirrorSenderTransport(impl: DualSocketMtlsSenderTransport): MirrorSenderTransport

    @Binds
    @Singleton
    abstract fun bindMirrorReceiverTransport(impl: DualSocketMtlsReceiverTransport): MirrorReceiverTransport

    @Binds
    @Singleton
    abstract fun bindCaptureServiceController(impl: AndroidCaptureServiceController): CaptureServiceController

    companion object {
        @Provides
        @Singleton
        fun provideFrameEncoder(): FrameEncoder = WebpFrameEncoder(quality = 68)
    }
}
