package com.ridelink.core.error

sealed class RideLinkError(
    val userMessage: String,
    val isRecoverable: Boolean = true,
    cause: Throwable? = null
) : Exception(userMessage, cause) {

    class NetworkUnavailable(
        message: String = "Direct Wireless link unavailable. Ensure Bluetooth and Wi-Fi are turned on.",
        cause: Throwable? = null
    ) : RideLinkError(message, isRecoverable = true, cause = cause)

    class ConnectionTimeout(
        peerName: String,
        cause: Throwable? = null
    ) : RideLinkError(
        "Timed out connecting to $peerName. Keep both devices nearby with Bluetooth and Wi-Fi enabled.",
        isRecoverable = true,
        cause = cause
    )

    class DirectBootstrapFailed(
        details: String = "Could not complete Direct Wireless handshake. Retry from Connect Display.",
        cause: Throwable? = null
    ) : RideLinkError(details, isRecoverable = true, cause = cause)

    class AuthenticationFailed(
        details: String = "Peer identity could not be verified. Re-pair via Direct Wireless.",
        cause: Throwable? = null
    ) : RideLinkError(details, isRecoverable = false, cause = cause)

    class PairingDeclined(
        details: String = "Pairing request was declined on the secondary display."
    ) : RideLinkError(details, isRecoverable = true)

    class PeerDisconnected(
        details: String = "Secondary display disconnected. Navigation continues on this phone."
    ) : RideLinkError(details, isRecoverable = true)

    class SocketFailure(
        details: String = "Display link interrupted.",
        cause: Throwable? = null
    ) : RideLinkError(details, isRecoverable = true, cause = cause)

    class ProjectionRevoked(
        details: String = "Screen capture permission was revoked or denied."
    ) : RideLinkError(details, isRecoverable = true)

    class PermissionDenied(
        details: String
    ) : RideLinkError(details, isRecoverable = true)

    class ApiAuthorizationFailed(
        val httpCode: Int,
        details: String
    ) : RideLinkError(details, isRecoverable = false)

    class ApiQuotaExceeded(
        details: String = "Google Maps quota exceeded. Please try again later."
    ) : RideLinkError(details, isRecoverable = true)

    class NavigationFailure(
        details: String
    ) : RideLinkError(details, isRecoverable = true)

    class Unexpected(
        details: String = "An unexpected error occurred. Please try again.",
        cause: Throwable? = null
    ) : RideLinkError(details, isRecoverable = true, cause = cause)
}
