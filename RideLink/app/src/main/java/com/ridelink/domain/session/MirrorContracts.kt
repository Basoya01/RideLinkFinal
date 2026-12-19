package com.ridelink.domain.session

import android.graphics.Bitmap
import com.ridelink.core.model.MirrorSessionUiState
import com.ridelink.core.model.PendingPairRequest
import com.ridelink.core.model.TrustedPeer
import com.ridelink.core.protocol.BleBootstrapPayload
import kotlinx.coroutines.flow.StateFlow

interface FrameEncoder {
    fun encode(bitmap: Bitmap): ByteArray
}

interface CaptureServiceController {
    fun armOffscreenDisplay(isDarkTheme: Boolean)
    fun updateDarkTheme(isDarkTheme: Boolean)
    fun startStreaming()
    fun pauseStreaming()
    fun stopService()
}

interface MirrorSenderTransport {
    val sessionState: StateFlow<MirrorSessionUiState>

    suspend fun pairWithBootstrap(bootstrap: BleBootstrapPayload, localDeviceName: String)
    suspend fun connectToTrustedPeer(peer: TrustedPeer, hostOverride: String?, portOverride: Int?, localDeviceName: String)
    suspend fun sendSessionStart()
    suspend fun sendSessionStop()
    suspend fun sendMediaFrame(encodedBytes: ByteArray, width: Int, height: Int, capturedAtElapsedMs: Long, encodeTimeMs: Long)
    suspend fun forgetCurrentPeer()
    suspend fun disconnect()

    fun disconnectForShutdown(reason: String = "Presenter went offline")
    fun clearError()
    fun clearNotice()
}

interface MirrorReceiverTransport {
    val sessionState: StateFlow<MirrorSessionUiState>
    val latestFrame: StateFlow<Bitmap?>
    val pendingPairRequest: StateFlow<PendingPairRequest?>
    val activeControlPort: StateFlow<Int>

    fun startServer(localDeviceName: String)
    fun approvePendingPair(approve: Boolean)
    fun revokePeer(fingerprintSha256: String)
    fun stopServer()
    fun clearError()
    fun clearNotice()
}
