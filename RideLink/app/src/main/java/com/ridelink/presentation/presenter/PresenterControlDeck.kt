package com.ridelink.presentation.presenter

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.ridelink.R
import com.ridelink.core.model.MirrorSessionState
import com.ridelink.core.model.MirrorSessionUiState
import com.ridelink.core.model.NavigationStatus
import com.ridelink.core.model.NavigationUiState
import com.ridelink.core.model.RouteMetrics
import com.ridelink.core.model.StreamMetrics
import com.ridelink.presentation.components.ActionableErrorBanner
import com.ridelink.presentation.components.InfoNoticeBanner
import com.ridelink.presentation.components.InstrumentDivider
import com.ridelink.presentation.components.SessionDurationText
import com.ridelink.presentation.components.StatusIndicatorDot
import com.ridelink.presentation.components.mirrorStatusColor
import com.ridelink.presentation.theme.RideLinkColors
import com.ridelink.presentation.theme.RideLinkSpacing
import com.ridelink.presentation.theme.RideLinkTextStyles
import com.ridelink.presentation.theme.RideLinkTheme

/**
 * Adaptive Presenter control deck:
 * - While planning a route: full route summary, Connect Display, and Start Navigation actions.
 * - During active turn-by-turn guidance: collapses into a single slim 52dp strip so Google
 *   Navigation SDK's map, vehicle chevron, turn banner, and ETA remain unobstructed on both displays.
 */
@Composable
fun PresenterControlDeck(
    navState: NavigationUiState,
    mirrorState: MirrorSessionUiState,
    showNavigationStoppedNotice: Boolean,
    onOpenConnectSheet: () -> Unit,
    onRequestCaptureConsent: () -> Unit,
    onStartNavigation: () -> Unit,
    onStopNavigation: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onDismissNavError: () -> Unit,
    onDismissMirrorError: () -> Unit,
    onDismissMirrorNotice: () -> Unit,
    onDismissStoppedNotice: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isNavigating = navState.status == NavigationStatus.NAVIGATING
    val isDisplayLinked = mirrorState.state == MirrorSessionState.CONNECTED_IDLE ||
        mirrorState.state == MirrorSessionState.STREAMING ||
        mirrorState.state == MirrorSessionState.RECOVERING
    val needsCaptureConsent = mirrorState.state == MirrorSessionState.CONNECTED_IDLE && !mirrorState.isProjectionArmed

    if (isNavigating) {
        CompactActiveNavigationBar(
            navState = navState,
            mirrorState = mirrorState,
            needsCaptureConsent = needsCaptureConsent,
            onOpenConnectSheet = onOpenConnectSheet,
            onRequestCaptureConsent = onRequestCaptureConsent,
            onStopNavigation = onStopNavigation,
            onOpenDiagnostics = onOpenDiagnostics,
            onDismissMirrorError = onDismissMirrorError,
            onDismissMirrorNotice = onDismissMirrorNotice,
            modifier = modifier
        )
        return
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = RideLinkColors.SurfaceOverlay,
        border = BorderStroke(1.dp, RideLinkColors.BorderHairline)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(RideLinkSpacing.Lg)
        ) {
            if (isDisplayLinked || mirrorState.state != MirrorSessionState.IDLE) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(RideLinkSpacing.Sm)
                    ) {
                        StatusIndicatorDot(
                            color = mirrorStatusColor(mirrorState.state, mirrorState.metrics.isStale)
                        )
                        Text(
                            text = mirrorState.peerLabel ?: stringResource(R.string.status_no_display_linked),
                            style = MaterialTheme.typography.titleSmall,
                            color = RideLinkColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Text(
                            text = "·  ${mirrorStatusLabel(mirrorState)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = RideLinkColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onOpenDiagnostics,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = stringResource(R.string.cd_diagnostics),
                            tint = RideLinkColors.TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(RideLinkSpacing.Md))
                InstrumentDivider()
                Spacer(modifier = Modifier.height(RideLinkSpacing.Md))
            }

            if (showNavigationStoppedNotice) {
                InfoNoticeBanner(
                    message = stringResource(R.string.status_route_stopped),
                    onDismiss = onDismissStoppedNotice
                )
                Spacer(modifier = Modifier.height(RideLinkSpacing.Sm))
            }

            val mirrorNotice = mirrorState.sessionNotice
            if (mirrorNotice != null) {
                InfoNoticeBanner(
                    message = mirrorNotice,
                    onDismiss = onDismissMirrorNotice
                )
                Spacer(modifier = Modifier.height(RideLinkSpacing.Sm))
            }

            if (navState.isMockLocationDetected) {
                ActionableErrorBanner(
                    message = stringResource(R.string.status_mock_gps),
                    isWarning = true
                )
                Spacer(modifier = Modifier.height(RideLinkSpacing.Sm))
            }

            val navError = navState.error
            if (navError != null) {
                ActionableErrorBanner(
                    message = navError.userMessage,
                    onDismiss = onDismissNavError
                )
                Spacer(modifier = Modifier.height(RideLinkSpacing.Sm))
            } else if (!navState.apiKeyConfigured || navState.status == NavigationStatus.ERROR) {
                ActionableErrorBanner(
                    message = navState.statusMessage ?: stringResource(R.string.nav_error_default),
                    onDismiss = onDismissNavError
                )
                Spacer(modifier = Modifier.height(RideLinkSpacing.Sm))
            }

            val mirrorErrMsg = mirrorState.error?.userMessage ?: mirrorState.errorMessage
            if (mirrorErrMsg != null && mirrorState.state != MirrorSessionState.AWAITING_APPROVAL) {
                ActionableErrorBanner(
                    message = mirrorErrMsg,
                    isWarning = mirrorState.state == MirrorSessionState.RECOVERING,
                    onRetry = if (needsCaptureConsent) onRequestCaptureConsent else null,
                    onDismiss = onDismissMirrorError
                )
                Spacer(modifier = Modifier.height(RideLinkSpacing.Sm))
            }

            if (navState.routeMetrics != null) {
                Text(
                    text = navState.destinationName ?: stringResource(R.string.selected_route_fallback),
                    style = MaterialTheme.typography.titleMedium,
                    color = RideLinkColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = stringResource(
                        R.string.eta_distance_format,
                        navState.routeMetrics.formattedEta,
                        navState.routeMetrics.formattedDistance
                    ),
                    style = RideLinkTextStyles.MetricCompact,
                    color = RideLinkColors.AccentCobalt
                )
                Spacer(modifier = Modifier.height(RideLinkSpacing.Md))
            } else if (navState.statusMessage != null && navError == null && !showNavigationStoppedNotice) {
                Text(
                    text = navState.statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = RideLinkColors.TextSecondary
                )
                Spacer(modifier = Modifier.height(RideLinkSpacing.Md))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(RideLinkSpacing.Md)
            ) {
                if (needsCaptureConsent) {
                    OutlinedButton(
                        onClick = onRequestCaptureConsent,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, RideLinkColors.AccentAmber),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = RideLinkColors.AccentAmber),
                        contentPadding = PaddingValues(horizontal = RideLinkSpacing.Md)
                    ) {
                        Text(
                            text = stringResource(R.string.grant_permissions),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    OutlinedButton(
                        onClick = onOpenConnectSheet,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(
                            1.dp,
                            if (isDisplayLinked) RideLinkColors.StatusGreen.copy(alpha = 0.6f) else RideLinkColors.BorderStrong
                        ),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = RideLinkColors.TextPrimary),
                        contentPadding = PaddingValues(horizontal = RideLinkSpacing.Md)
                    ) {
                        Icon(
                            imageVector = if (isDisplayLinked) Icons.Default.CastConnected else Icons.Default.Cast,
                            contentDescription = null,
                            tint = if (isDisplayLinked) RideLinkColors.StatusGreen else RideLinkColors.TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(if (isDisplayLinked) R.string.display_linked else R.string.connect_display),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Button(
                    onClick = onStartNavigation,
                    enabled = navState.status == NavigationStatus.ROUTE_READY,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = RideLinkColors.AccentCobalt,
                        contentColor = RideLinkColors.OnAccent,
                        disabledContainerColor = RideLinkColors.SurfaceElevated,
                        disabledContentColor = RideLinkColors.TextMuted
                    ),
                    contentPadding = PaddingValues(horizontal = RideLinkSpacing.Md)
                ) {
                    Icon(
                        imageVector = Icons.Default.Navigation,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.start_navigation),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Slim single-row active guidance bar so Google Navigation SDK's built-in map,
 * turn-by-turn header banner, and ETA card remain unobstructed on both displays.
 */
@Composable
private fun CompactActiveNavigationBar(
    navState: NavigationUiState,
    mirrorState: MirrorSessionUiState,
    needsCaptureConsent: Boolean,
    onOpenConnectSheet: () -> Unit,
    onRequestCaptureConsent: () -> Unit,
    onStopNavigation: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    onDismissMirrorError: () -> Unit,
    onDismissMirrorNotice: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(RideLinkSpacing.Sm)
    ) {
        val mirrorNotice = mirrorState.sessionNotice
        if (mirrorNotice != null) {
            InfoNoticeBanner(
                message = mirrorNotice,
                onDismiss = onDismissMirrorNotice
            )
        }

        val mirrorErrMsg = mirrorState.error?.userMessage ?: mirrorState.errorMessage
        if (mirrorErrMsg != null && mirrorState.state != MirrorSessionState.AWAITING_APPROVAL) {
            ActionableErrorBanner(
                message = mirrorErrMsg,
                isWarning = mirrorState.state == MirrorSessionState.RECOVERING,
                onRetry = if (needsCaptureConsent) onRequestCaptureConsent else null,
                onDismiss = onDismissMirrorError
            )
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = RideLinkColors.SurfaceOverlay,
            border = BorderStroke(1.dp, RideLinkColors.BorderHairline)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = RideLinkSpacing.Md, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(RideLinkSpacing.Sm)
            ) {
                StatusIndicatorDot(
                    color = mirrorStatusColor(mirrorState.state, mirrorState.metrics.isStale)
                )

                if (mirrorState.state == MirrorSessionState.STREAMING) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(RideLinkSpacing.Sm)
                    ) {
                        Text(
                            text = mirrorState.peerLabel ?: stringResource(R.string.status_mirroring_live),
                            style = MaterialTheme.typography.labelMedium,
                            color = RideLinkColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Text(
                            text = "${mirrorState.metrics.rttMs} ms",
                            style = RideLinkTextStyles.MetricCompact,
                            color = RideLinkColors.TextSecondary,
                            maxLines = 1,
                            softWrap = false
                        )
                        SessionDurationText(
                            startedElapsedMs = mirrorState.sessionStartedElapsedMs,
                            style = RideLinkTextStyles.MetricCompact,
                            color = RideLinkColors.TextSecondary
                        )
                    }
                } else {
                    Text(
                        text = if (navState.isMockLocationDetected) {
                            stringResource(R.string.status_mock_gps)
                        } else {
                            mirrorStatusLabel(mirrorState)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = RideLinkColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }

                IconButton(
                    onClick = if (mirrorState.state == MirrorSessionState.IDLE) onOpenConnectSheet else onOpenDiagnostics,
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = if (mirrorState.state == MirrorSessionState.IDLE) Icons.Default.Cast else Icons.Outlined.Info,
                        contentDescription = stringResource(
                            if (mirrorState.state == MirrorSessionState.IDLE) R.string.connect_display else R.string.cd_diagnostics
                        ),
                        tint = RideLinkColors.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Button(
                    onClick = onStopNavigation,
                    modifier = Modifier.height(36.dp),
                    shape = RoundedCornerShape(6.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = RideLinkColors.StatusRed,
                        contentColor = RideLinkColors.OnAccent
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Stop,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.action_stop),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

@Composable
private fun mirrorStatusLabel(mirrorState: MirrorSessionUiState): String = when (mirrorState.state) {
    MirrorSessionState.STREAMING -> stringResource(R.string.status_mirroring_live)
    MirrorSessionState.CONNECTED_IDLE -> stringResource(
        if (mirrorState.isProjectionArmed) R.string.status_mirroring_armed
        else R.string.status_mirroring_awaiting_consent
    )
    MirrorSessionState.AWAITING_APPROVAL -> stringResource(R.string.status_mirroring_awaiting_approval)
    MirrorSessionState.PAIRING -> stringResource(R.string.status_mirroring_pairing)
    MirrorSessionState.CONNECTING -> stringResource(R.string.status_mirroring_connecting)
    MirrorSessionState.RECOVERING -> stringResource(R.string.status_mirroring_reconnecting, mirrorState.reconnectAttempt)
    MirrorSessionState.ERROR -> stringResource(R.string.status_mirroring_error)
    MirrorSessionState.IDLE -> stringResource(R.string.status_no_display_linked)
}

@Preview(showBackground = true, backgroundColor = 0xFF0A0C0F)
@Composable
private fun PresenterControlDeckActivePreview() {
    RideLinkTheme {
        PresenterControlDeck(
            navState = NavigationUiState(
                status = NavigationStatus.NAVIGATING,
                destinationName = "Bajaj Auto Akurdi",
                routeMetrics = RouteMetrics(remainingMeters = 8400, remainingSeconds = 1140)
            ),
            mirrorState = MirrorSessionUiState(
                state = MirrorSessionState.STREAMING,
                peerLabel = "Cluster",
                isProjectionArmed = true,
                sessionStartedElapsedMs = 0L,
                metrics = StreamMetrics(fps = 14.9f, rttMs = 14L)
            ),
            showNavigationStoppedNotice = false,
            onOpenConnectSheet = {},
            onRequestCaptureConsent = {},
            onStartNavigation = {},
            onStopNavigation = {},
            onOpenDiagnostics = {},
            onDismissNavError = {},
            onDismissMirrorError = {},
            onDismissMirrorNotice = {},
            onDismissStoppedNotice = {},
            modifier = Modifier.padding(12.dp)
        )
    }
}
