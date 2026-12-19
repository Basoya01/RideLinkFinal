package com.ridelink.data.mirroring

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.ridelink.core.common.RideLinkLogger
import com.ridelink.domain.session.CaptureServiceController
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AndroidCaptureServiceController @Inject constructor(
    private val context: Context
) : CaptureServiceController {

    override fun armOffscreenDisplay(isDarkTheme: Boolean) {
        ContextCompat.startForegroundService(
            context,
            ProjectionCaptureService.createArmOffscreenIntent(context, isDarkTheme)
        )
    }

    override fun updateDarkTheme(isDarkTheme: Boolean) {
        runCatching {
            context.startService(ProjectionCaptureService.createUpdateThemeIntent(context, isDarkTheme))
        }.onFailure { err ->
            RideLinkLogger.w(TAG, "Skipped theme update while capture service inactive", err)
        }
    }

    override fun startStreaming() {
        runCatching {
            context.startService(ProjectionCaptureService.createStartStreamingIntent(context))
        }.onFailure { err ->
            RideLinkLogger.w(TAG, "Unable to signal startStreaming", err)
        }
    }

    override fun pauseStreaming() {
        runCatching {
            context.startService(ProjectionCaptureService.createPauseStreamingIntent(context))
        }.onFailure { err ->
            RideLinkLogger.w(TAG, "Unable to signal pauseStreaming", err)
        }
    }

    override fun stopService() {
        runCatching {
            context.stopService(Intent(context, ProjectionCaptureService::class.java))
        }.onFailure { err ->
            RideLinkLogger.w(TAG, "Unable to stop ProjectionCaptureService", err)
        }
    }

    companion object {
        private const val TAG = "CaptureController"
    }
}
