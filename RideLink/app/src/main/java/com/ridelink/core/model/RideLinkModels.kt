package com.ridelink.core.model

import com.ridelink.core.error.RideLinkError
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Locale

enum class AppRole {
    NONE,
    PRESENTER,
    VIEWER
}

enum class NavigationStatus {
    UNINITIALIZED,
    NEEDS_PERMISSION,
    NEEDS_TERMS,
    READY,
    CALCULATING_ROUTE,
    ROUTE_READY,
    NAVIGATING,
    ARRIVED,
    ERROR
}

data class PlacePredictionItem(
    val placeId: String,
    val primaryText: String,
    val secondaryText: String
)

data class RouteMetrics(
    val remainingMeters: Int = 0,
    val remainingSeconds: Int = 0
) {
    val formattedDistance: String
        get() = if (remainingMeters >= 1000) {
            String.format(Locale.US, "%.1f km", remainingMeters / 1000f)
        } else {
            "$remainingMeters m"
        }

    val formattedEta: String
        get() {
            val totalMinutes = (remainingSeconds + 30) / 60
            return if (totalMinutes >= 60) {
                "${totalMinutes / 60}h ${totalMinutes % 60}m"
            } else {
                "${totalMinutes.coerceAtLeast(1)} min"
            }
        }
}

data class NavigationUiState(
    val status: NavigationStatus = NavigationStatus.UNINITIALIZED,
    val destinationName: String? = null,
    val routeMetrics: RouteMetrics? = null,
    val isMockLocationDetected: Boolean = false,
    val apiKeyConfigured: Boolean = true,
    val statusMessage: String? = null,
    val error: RideLinkError? = null
)

data class WirelessReadinessState(
    val bluetoothEnabled: Boolean = false,
    val wifiEnabled: Boolean = false
) {
    val isReady: Boolean
        get() = bluetoothEnabled && wifiEnabled
}

@Serializable
data class TrustedPeer(
    @SerialName("fp") val certFingerprintSha256: String,
    @SerialName("name") val deviceName: String,
    @SerialName("host") val lastKnownHost: String? = null,
    @SerialName("port") val lastKnownPort: Int = 0,
    @SerialName("paired_ms") val pairedAtEpochMs: Long = System.currentTimeMillis()
) {
    val shortFingerprint: String
        get() = certFingerprintSha256.take(12).uppercase().chunked(4).joinToString("-")
}

data class PendingPairRequest(
    val peerName: String,
    val peerCertFingerprintSha256: String,
    val remoteAddress: String
) {
    val shortFingerprint: String
        get() = peerCertFingerprintSha256.take(12).uppercase().chunked(4).joinToString("-")
}

enum class MirrorSessionState {
    IDLE,
    PAIRING,
    AWAITING_APPROVAL,
    CONNECTING,
    CONNECTED_IDLE,
    STREAMING,
    RECOVERING,
    ERROR
}

data class StreamMetrics(
    val fps: Float = 0f,
    val lastFrameBytes: Int = 0,
    val frameCount: Long = 0L,
    val rejectedFrameCount: Long = 0L,
    val corruptFrameCount: Long = 0L,
    val encodeTimeMs: Long = 0L,
    val rttMs: Long = 0L,
    val estimatedFreshnessMs: Long = 0L,
    val p95FreshnessMs: Long = 0L,
    val lastFrameAgeMs: Long = 0L,
    val isStale: Boolean = false
)

data class MirrorSessionUiState(
    val state: MirrorSessionState = MirrorSessionState.IDLE,
    val peerLabel: String? = null,
    val peerFingerprint: String? = null,
    val isProjectionArmed: Boolean = false,
    val sessionStartedElapsedMs: Long? = null,
    val reconnectAttempt: Int = 0,
    val metrics: StreamMetrics = StreamMetrics(),
    val sessionNotice: String? = null,
    val error: RideLinkError? = null,
    val errorMessage: String? = null
)
