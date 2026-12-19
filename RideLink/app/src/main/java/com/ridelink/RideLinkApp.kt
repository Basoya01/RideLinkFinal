package com.ridelink

import android.app.Application
import com.ridelink.core.common.RideLinkLogger
import com.ridelink.data.network.interceptor.GoogleApiHeaderInterceptor
import com.ridelink.di.AppComponent
import com.ridelink.di.DaggerAppComponent

class RideLinkApp : Application() {

    val appComponent: AppComponent by lazy {
        DaggerAppComponent.factory().create(this)
    }

    override fun onCreate() {
        super.onCreate()
        if (BuildConfig.DEBUG) {
            val sha1 = GoogleApiHeaderInterceptor.getSigningCertSha1(this)
            RideLinkLogger.d(TAG, "RideLink debug startup (pkg=$packageName, sha1=$sha1)")
        }
    }

    companion object {
        private const val TAG = "RideLinkApp"
    }
}
