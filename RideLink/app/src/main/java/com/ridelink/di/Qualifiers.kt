package com.ridelink.di

import javax.inject.Qualifier

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class MapsApiKey

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class LocalDeviceName

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class IoDispatcher

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class AppPackageName

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class SigningSha1Provider
