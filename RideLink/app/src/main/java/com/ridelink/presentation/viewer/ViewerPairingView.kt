package com.ridelink.presentation.viewer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.BluetoothSearching
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ridelink.R
import com.ridelink.core.model.DirectLinkHostState
import com.ridelink.core.model.DirectLinkHostUiState
import com.ridelink.core.model.MirrorSessionState
import com.ridelink.core.model.MirrorSessionUiState
import com.ridelink.core.model.TrustedPeer
import com.ridelink.core.model.WirelessReadinessState
import com.ridelink.core.security.KeystoreIdentityManager
import com.ridelink.presentation.components.ActionableErrorBanner
import com.ridelink.presentation.components.InfoNoticeBanner
import com.ridelink.presentation.components.InstrumentDivider
import com.ridelink.presentation.components.SectionLabel
import com.ridelink.presentation.components.StatusIndicatorDot
import com.ridelink.presentation.components.mirrorStatusColor
import com.ridelink.presentation.theme.RideLinkColors
import com.ridelink.presentation.theme.RideLinkSpacing
import com.ridelink.presentation.theme.RideLinkTextStyles

@Composable
fun ViewerPairingView(
    sessionState: MirrorSessionUiState,
    identityInfo: KeystoreIdentityManager.IdentityInfo?,
    wirelessReadiness: WirelessReadinessState,
    directLinkState: DirectLinkHostUiState,
    hasDirectPermissions: Boolean,
    directPermissionDenied: Boolean,
    trustedPeers: List<TrustedPeer>,
    onBack: () -> Unit,
    onToggleDirectLink: () -> Unit,
    onDismissDirectLinkError: () -> Unit,
    onForgetPeer: (TrustedPeer) -> Unit,
    onOpenDiagnostics: () -> Unit,
    onDismissError: () -> Unit,
    onDismissNotice: () -> Unit
) {
    val fallbackPresenter = stringResource(R.string.presenter_fallback)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(RideLinkColors.Background)
            .safeDrawingPadding()
    ) {
        // Minimal Top Instrument Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = RideLinkSpacing.Md, vertical = RideLinkSpacing.Sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.cd_back),
                    tint = RideLinkColors.TextPrimary
                )
            }
            Text(
                text = stringResource(R.string.viewer_mode_header),
                style = RideLinkTextStyles.SectionHeader,
                color = RideLinkColors.TextSecondary
            )
            IconButton(onClick = onOpenDiagnostics) {
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = stringResource(R.string.cd_diagnostics),
                    tint = RideLinkColors.TextSecondary
                )
            }
        }

        InstrumentDivider()

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(RideLinkSpacing.Xl),
            contentAlignment = Alignment.TopCenter
        ) {
            val isWide = maxWidth >= 600.dp

            if (isWide) {
                Row(
                    modifier = Modifier
                        .widthIn(max = 880.dp)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(RideLinkSpacing.Xxl),
                    verticalAlignment = Alignment.Top
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        ViewerStatusSummary(
                            sessionState = sessionState,
                            identityInfo = identityInfo,
                            fallbackPresenter = fallbackPresenter,
                            onDismissError = onDismissError,
                            onDismissNotice = onDismissNotice
                        )
                        if (trustedPeers.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(RideLinkSpacing.Xl))
                            TrustedPresentersList(
                                trustedPeers = trustedPeers,
                                onForgetPeer = onForgetPeer
                            )
                        }
                    }

                    if (sessionState.state == MirrorSessionState.IDLE) {
                        DirectWirelessHostCard(
                            wirelessReadiness = wirelessReadiness,
                            directLinkState = directLinkState,
                            hasDirectPermissions = hasDirectPermissions,
                            permissionDenied = directPermissionDenied,
                            onToggleDirectLink = onToggleDirectLink,
                            onDismissError = onDismissDirectLinkError,
                            modifier = Modifier.width(340.dp)
                        )
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .widthIn(max = 460.dp)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(RideLinkSpacing.Xl)
                ) {
                    ViewerStatusSummary(
                        sessionState = sessionState,
                        identityInfo = identityInfo,
                        fallbackPresenter = fallbackPresenter,
                        onDismissError = onDismissError,
                        onDismissNotice = onDismissNotice
                    )

                    if (sessionState.state == MirrorSessionState.IDLE) {
                        DirectWirelessHostCard(
                            wirelessReadiness = wirelessReadiness,
                            directLinkState = directLinkState,
                            hasDirectPermissions = hasDirectPermissions,
                            permissionDenied = directPermissionDenied,
                            onToggleDirectLink = onToggleDirectLink,
                            onDismissError = onDismissDirectLinkError
                        )
                    }

                    if (trustedPeers.isNotEmpty()) {
                        TrustedPresentersList(
                            trustedPeers = trustedPeers,
                            onForgetPeer = onForgetPeer
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewerStatusSummary(
    sessionState: MirrorSessionUiState,
    identityInfo: KeystoreIdentityManager.IdentityInfo?,
    fallbackPresenter: String,
    onDismissError: () -> Unit,
    onDismissNotice: () -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RideLinkSpacing.Sm)
        ) {
            StatusIndicatorDot(color = mirrorStatusColor(sessionState.state))
            Text(
                text = when (sessionState.state) {
                    MirrorSessionState.CONNECTED_IDLE -> stringResource(
                        R.string.viewer_status_paired,
                        sessionState.peerLabel ?: fallbackPresenter
                    )
                    MirrorSessionState.STREAMING -> stringResource(R.string.viewer_status_starting)
                    else -> stringResource(R.string.viewer_status_ready)
                },
                style = MaterialTheme.typography.headlineSmall,
                color = RideLinkColors.TextPrimary
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        Text(
            text = when (sessionState.state) {
                MirrorSessionState.CONNECTED_IDLE -> stringResource(R.string.viewer_subtext_paired)
                MirrorSessionState.STREAMING -> stringResource(R.string.viewer_subtext_starting)
                else -> stringResource(R.string.viewer_subtext_idle)
            },
            style = MaterialTheme.typography.bodySmall,
            color = RideLinkColors.TextSecondary
        )

        if (identityInfo != null) {
            Spacer(modifier = Modifier.height(RideLinkSpacing.Sm))
            Text(
                text = "${identityInfo.securityLevelLabel}  ·  ${identityInfo.shortFingerprint}",
                style = RideLinkTextStyles.MonoTechnical,
                color = RideLinkColors.TextMuted
            )
        }

        val noticeMsg = sessionState.sessionNotice
        if (noticeMsg != null) {
            Spacer(modifier = Modifier.height(RideLinkSpacing.Md))
            InfoNoticeBanner(
                message = noticeMsg,
                onDismiss = onDismissNotice
            )
        }

        val errMsg = sessionState.error?.userMessage ?: sessionState.errorMessage
        if (errMsg != null) {
            Spacer(modifier = Modifier.height(RideLinkSpacing.Md))
            ActionableErrorBanner(
                message = errMsg,
                onDismiss = onDismissError
            )
        }
    }
}

@Composable
private fun DirectWirelessHostCard(
    wirelessReadiness: WirelessReadinessState,
    directLinkState: DirectLinkHostUiState,
    hasDirectPermissions: Boolean,
    permissionDenied: Boolean,
    onToggleDirectLink: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isActive = directLinkState.state == DirectLinkHostState.READY ||
        directLinkState.state == DirectLinkHostState.STARTING
    val statusDotColor = when (directLinkState.state) {
        DirectLinkHostState.READY -> RideLinkColors.StatusGreen
        DirectLinkHostState.STARTING -> RideLinkColors.AccentAmber
        DirectLinkHostState.ERROR -> RideLinkColors.StatusRed
        DirectLinkHostState.OFF -> RideLinkColors.TextMuted
    }
    val titleText = when (directLinkState.state) {
        DirectLinkHostState.READY -> stringResource(R.string.direct_link_host_ready_title)
        DirectLinkHostState.STARTING -> stringResource(R.string.direct_link_host_starting_title)
        else -> stringResource(R.string.direct_link_host_off_title)
    }

    Column(modifier = modifier.fillMaxWidth()) {
        SectionLabel(text = stringResource(R.string.direct_link_section_header))
        Spacer(modifier = Modifier.height(RideLinkSpacing.Sm))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = RideLinkColors.SurfaceInstrument,
            border = BorderStroke(1.dp, RideLinkColors.BorderHairline)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(RideLinkSpacing.Lg),
                verticalArrangement = Arrangement.spacedBy(RideLinkSpacing.Md)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(RideLinkSpacing.Sm)
                ) {
                    StatusIndicatorDot(color = statusDotColor, size = 8.dp)
                    Text(
                        text = titleText,
                        style = MaterialTheme.typography.titleSmall,
                        color = RideLinkColors.TextPrimary,
                        modifier = Modifier.weight(1f)
                    )
                }

                val detailText = directLinkState.statusDetail
                    ?: stringResource(R.string.direct_link_host_off_desc)
                Text(
                    text = detailText,
                    style = if (directLinkState.state == DirectLinkHostState.READY) {
                        RideLinkTextStyles.MonoTechnical
                    } else {
                        MaterialTheme.typography.bodySmall
                    },
                    color = RideLinkColors.TextSecondary
                )

                if (directLinkState.state == DirectLinkHostState.STARTING) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp),
                        color = RideLinkColors.AccentCobalt,
                        trackColor = RideLinkColors.BorderHairline
                    )
                }

                if (!wirelessReadiness.isReady && !isActive) {
                    val radioWarning = when {
                        !wirelessReadiness.bluetoothEnabled && !wirelessReadiness.wifiEnabled ->
                            stringResource(R.string.home_radios_both_off)
                        !wirelessReadiness.bluetoothEnabled -> stringResource(R.string.direct_link_bluetooth_off)
                        else -> stringResource(R.string.direct_link_wifi_off)
                    }
                    ActionableErrorBanner(
                        message = radioWarning,
                        isWarning = true
                    )
                }

                val errMsg = if (permissionDenied) {
                    stringResource(R.string.direct_link_permissions_required)
                } else {
                    directLinkState.errorMessage
                }
                if (errMsg != null) {
                    ActionableErrorBanner(
                        message = errMsg,
                        onDismiss = onDismissError
                    )
                }

                if (isActive) {
                    OutlinedButton(
                        onClick = onToggleDirectLink,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, RideLinkColors.BorderStrong)
                    ) {
                        Text(
                            text = stringResource(R.string.direct_link_stop_action),
                            color = RideLinkColors.TextPrimary
                        )
                    }
                } else {
                    Button(
                        onClick = onToggleDirectLink,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                        shape = RoundedCornerShape(8.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = RideLinkColors.AccentCobalt,
                            contentColor = RideLinkColors.OnAccent
                        )
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.BluetoothSearching,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(RideLinkSpacing.Sm))
                        Text(
                            text = if (hasDirectPermissions) {
                                stringResource(R.string.direct_link_enable_action)
                            } else {
                                stringResource(R.string.direct_link_allow_permissions_action)
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TrustedPresentersList(
    trustedPeers: List<TrustedPeer>,
    onForgetPeer: (TrustedPeer) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SectionLabel(text = stringResource(R.string.trusted_presenters_format, trustedPeers.size))
        Spacer(modifier = Modifier.height(RideLinkSpacing.Sm))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = RideLinkColors.SurfaceInstrument,
            border = BorderStroke(1.dp, RideLinkColors.BorderHairline)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                trustedPeers.forEachIndexed { index, peer ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = RideLinkSpacing.Lg, vertical = RideLinkSpacing.Md),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = peer.deviceName,
                                style = MaterialTheme.typography.titleSmall,
                                color = RideLinkColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = peer.shortFingerprint,
                                style = RideLinkTextStyles.MonoTechnical,
                                color = RideLinkColors.TextMuted
                            )
                        }
                        IconButton(
                            onClick = { onForgetPeer(peer) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = stringResource(R.string.cd_revoke_peer),
                                tint = RideLinkColors.StatusRed,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    if (index < trustedPeers.lastIndex) {
                        InstrumentDivider()
                    }
                }
            }
        }
    }
}
