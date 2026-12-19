package com.ridelink.core.common

import android.util.Log
import com.ridelink.BuildConfig

object RideLinkLogger {
    private const val PREFIX = "RideLink"

    fun d(tag: String, message: String) {
        if (BuildConfig.DEBUG) {
            Log.d("$PREFIX/$tag", message)
        }
    }

    fun w(tag: String, message: String, throwable: Throwable? = null) {
        if (throwable != null) {
            Log.w("$PREFIX/$tag", message, throwable)
        } else {
            Log.w("$PREFIX/$tag", message)
        }
    }

    fun e(tag: String, message: String, throwable: Throwable? = null) {
        if (throwable != null) {
            Log.e("$PREFIX/$tag", message, throwable)
        } else {
            Log.e("$PREFIX/$tag", message)
        }
    }
}
