package com.ridelink.presentation.presenter

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.BluetoothSearching
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ridelink.R
import com.ridelink.core.model.DirectLinkClientState
import com.ridelink.core.model.DirectLinkClientUiState
import com.ridelink.core.model.DiscoveredBleCluster
import com.ridelink.core.model.MirrorSessionState
import com.ridelink.core.model.MirrorSessionUiState
import com.ridelink.core.model.TrustedPeer
import com.ridelink.core.model.WirelessReadinessState
import com.ridelink.core.security.KeystoreIdentityManager
import com.ridelink.presentation.components.ActionableErrorBanner
import com.ridelink.presentation.components.InstrumentDivider
import com.ridelink.presentation.components.SectionLabel
import com.ridelink.presentation.components.StatusIndicatorDot
import com.ridelink.presentation.theme.RideLinkColors
import com.ridelink.presentation.theme.RideLinkSpacing
import com.ridelink.presentation.theme.RideLinkTextStyles

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectDisplaySheet(
    identityInfo: KeystoreIdentityManager.IdentityInfo?,
    trustedPeers: List<TrustedPeer>,
    wirelessReadiness: WirelessReadinessState,
    directLinkState: DirectLinkClientUiState,
    hasDirectPermissions: Boolean,
    mirrorState: MirrorSessionUiState,
    pairingErrorMessage: String?,
    onToggleDirectScan: () -> Unit,
    onConnectDirectCluster: (DiscoveredBleCluster) -> Unit,
    onConnectSavedPeer: (TrustedPeer) -> Unit,
    onForgetPeer: (TrustedPeer) -> Unit,
    onDisconnect: () -> Unit,
    onDismissError: () -> Unit,
    onDismiss: () -> Unit
) {
    val isLiveSession = mirrorState.state == MirrorSessionState.CONNECTED_IDLE ||
        mirrorState.state == MirrorSessionState.STREAMING
    val isConnectingSession = mirrorState.state == MirrorSessionState.PAIRING ||
        mirrorState.state == MirrorSessionState.AWAITING_APPROVAL ||
        mirrorState.state == MirrorSessionState.CONNECTING ||
        mirrorState.state == MirrorSessionState.RECOVERING
    val isDirectBusy = directLinkState.state == DirectLinkClientState.READING_BLE ||
        directLinkState.state == DirectLinkClientState.JOINING_WIFI_DIRECT
    val isBusyConnecting = isDirectBusy || isConnectingSession

    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = RideLinkColors.SurfaceInstrument,
        contentColor = RideLinkColors.TextPrimary,
        dragHandle = null
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))
                .padding(horizontal = RideLinkSpacing.Xl, vertical = RideLinkSpacing.Xl)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.connect_secondary_display),
                        style = MaterialTheme.typography.titleLarge,
                        color = RideLinkColors.TextPrimary
                    )
                    if (identityInfo != null) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "${identityInfo.securityLevelLabel}  ·  ${identityInfo.shortFingerprint}",
                            style = RideLinkTextStyles.MonoTechnical,
                            color = RideLinkColors.TextMuted
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.action_dismiss),
                        tint = RideLinkColors.TextSecondary
                    )
                }
            }

            if (!wirelessReadiness.isReady) {
                val radioWarning = when {
                    !wirelessReadiness.bluetoothEnabled && !wirelessReadiness.wifiEnabled ->
                        stringResource(R.string.home_radios_both_off)
                    !wirelessReadiness.bluetoothEnabled -> stringResource(R.string.direct_link_bluetooth_off)
                    else -> stringResource(R.string.direct_link_wifi_off)
                }
                Spacer(modifier = Modifier.height(RideLinkSpacing.Md))
                ActionableErrorBanner(
                    message = radioWarning,
                    isWarning = true
                )
            }

            val errorText = pairingErrorMessage
                ?: directLinkState.errorMessage
                ?: mirrorState.error?.userMessage
                ?: mirrorState.errorMessage
            if (errorText != null) {
                Spacer(modifier = Modifier.height(RideLinkSpacing.Md))
                ActionableErrorBanner(
                    message = errorText,
                    onDismiss = onDismissError
                )
            }

            Spacer(modifier = Modifier.height(RideLinkSpacing.Lg))
            SectionLabel(text = stringResource(R.string.direct_link_presenter_header))
            Spacer(modifier = Modifier.height(RideLinkSpacing.Sm))

            val isScanningBle = directLinkState.state == DirectLinkClientState.SCANNING

            if (isScanningBle) {
                OutlinedButton(
                    onClick = onToggleDirectScan,
                    enabled = !isBusyConnecting,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, RideLinkColors.BorderStrong)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.BluetoothSearching,
                        contentDescription = null,
                        tint = RideLinkColors.TextPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(RideLinkSpacing.Sm))
                    Text(
                        text = stringResource(R.string.direct_link_stop_scan_action),
                        color = RideLinkColors.TextPrimary
                    )
                }
            } else {
                Button(
                    onClick = onToggleDirectScan,
                    enabled = !isBusyConnecting,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = RideLinkColors.AccentCobalt,
                        contentColor = RideLinkColors.OnAccent
                    )
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.BluetoothSearching,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(RideLinkSpacing.Sm))
                    Text(
                        text = if (hasDirectPermissions) {
                            stringResource(R.string.direct_link_scan_action)
                        } else {
                            stringResource(R.string.direct_link_allow_permissions_action)
                        }
                    )
                }
            }

            if (isScanningBle || isBusyConnecting) {
                Spacer(modifier = Modifier.height(RideLinkSpacing.Sm))
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp),
                    color = RideLinkColors.AccentCobalt,
                    trackColor = RideLinkColors.BorderHairline
                )
            }

            val directDetail = directLinkState.statusDetail
            if (directDetail != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = directDetail,
                    style = RideLinkTextStyles.MonoTechnical,
                    color = RideLinkColors.TextSecondary
                )
            }

            if (directLinkState.discoveredClusters.isNotEmpty()) {
                Spacer(modifier = Modifier.height(RideLinkSpacing.Sm))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    color = RideLinkColors.SurfaceElevated,
                    border = BorderStroke(1.dp, RideLinkColors.BorderHairline)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        directLinkState.discoveredClusters.forEachIndexed { index, cluster ->
                            val matchesSaved = trustedPeers.any { cluster.matchesTrustedPeer(it) }
                            val isActivePeer = matchesActiveCluster(cluster, mirrorState, directLinkState)
                            val isClusterConnected = isLiveSession && isActivePeer
                            val isClusterConnecting = isBusyConnecting && isActivePeer

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = RideLinkSpacing.Md, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                StatusIndicatorDot(
                                    color = when {
                                        isClusterConnected -> RideLinkColors.StatusGreen
                                        isClusterConnecting -> RideLinkColors.AccentAmber
                                        matchesSaved -> RideLinkColors.StatusGreen
                                        else -> RideLinkColors.AccentCobalt
                                    },
                                    size = 7.dp
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = cluster.displayName,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = RideLinkColors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    val meta = when {
                                        isClusterConnected && mirrorState.state == MirrorSessionState.STREAMING ->
                                            stringResource(R.string.saved_display_mirroring)
                                        isClusterConnected ->
                                            stringResource(R.string.saved_display_connected)
                                        matchesSaved ->
                                            stringResource(R.string.direct_link_cluster_saved_meta, cluster.rssi)
                                        else ->
                                            stringResource(R.string.direct_link_cluster_meta, cluster.rssi)
                                    }
                                    Text(
                                        text = meta,
                                        style = RideLinkTextStyles.MonoTechnical,
                                        color = if (isClusterConnected) {
                                            RideLinkColors.StatusGreen
                                        } else {
                                            RideLinkColors.TextMuted
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                when {
                                    isClusterConnected -> {
                                        ConnectionStatusPill(
                                            text = if (mirrorState.state == MirrorSessionState.STREAMING) {
                                                stringResource(R.string.status_mirroring_badge)
                                            } else {
                                                stringResource(R.string.status_connected_badge)
                                            },
                                            accent = RideLinkColors.StatusGreen
                                        )
                                    }
                                    isClusterConnecting -> {
                                        ConnectionStatusPill(
                                            text = stringResource(R.string.status_connecting_badge),
                                            accent = RideLinkColors.AccentAmber
                                        )
                                    }
                                    else -> {
                                        OutlinedButton(
                                            onClick = { onConnectDirectCluster(cluster) },
                                            enabled = !isBusyConnecting,
                                            shape = RoundedCornerShape(6.dp),
                                            border = BorderStroke(1.dp, RideLinkColors.BorderStrong),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.connect_action),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = RideLinkColors.TextPrimary
                                            )
                                        }
                                    }
                                }
                            }
                            if (index < directLinkState.discoveredClusters.lastIndex) {
                                InstrumentDivider()
                            }
                        }
                    }
                }
            } else if (isScanningBle) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.direct_link_no_clusters_yet),
                    style = MaterialTheme.typography.bodySmall,
                    color = RideLinkColors.TextMuted
                )
            }

            Spacer(modifier = Modifier.height(RideLinkSpacing.Xl))
            SectionLabel(text = stringResource(R.string.trusted_paired_displays))
            Spacer(modifier = Modifier.height(RideLinkSpacing.Sm))

            if (trustedPeers.isEmpty()) {
                Text(
                    text = stringResource(R.string.no_paired_displays),
                    style = MaterialTheme.typography.bodySmall,
                    color = RideLinkColors.TextSecondary,
                    modifier = Modifier.padding(vertical = RideLinkSpacing.Sm)
                )
            } else {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    color = RideLinkColors.SurfaceElevated,
                    border = BorderStroke(1.dp, RideLinkColors.BorderHairline)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        trustedPeers.forEachIndexed { index, peer ->
                            val isActivePeer = mirrorState.peerFingerprint.equals(
                                peer.certFingerprintSha256,
                                ignoreCase = true
                            ) || directLinkState.activeClusterFingerprint.equals(
                                peer.certFingerprintSha256,
                                ignoreCase = true
                            )
                            val isPeerConnected = isLiveSession && isActivePeer
                            val isPeerConnecting = isBusyConnecting && (
                                isActivePeer ||
                                    directLinkState.activeClusterName.equals(peer.deviceName, ignoreCase = true)
                                )
                            val matchedCluster = directLinkState.discoveredClusters.firstOrNull { cluster ->
                                cluster.matchesTrustedPeer(peer)
                            }
                            val subtitle = when {
                                isPeerConnected && mirrorState.state == MirrorSessionState.STREAMING ->
                                    stringResource(R.string.saved_display_mirroring)
                                isPeerConnected ->
                                    stringResource(R.string.saved_display_connected)
                                matchedCluster != null ->
                                    stringResource(R.string.saved_display_nearby)
                                else ->
                                    stringResource(R.string.saved_display_standby)
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = RideLinkSpacing.Md, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                StatusIndicatorDot(
                                    color = when {
                                        isPeerConnected -> RideLinkColors.StatusGreen
                                        isPeerConnecting -> RideLinkColors.AccentAmber
                                        matchedCluster != null -> RideLinkColors.StatusGreen
                                        else -> RideLinkColors.TextMuted
                                    },
                                    size = 7.dp
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = peer.deviceName,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = RideLinkColors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${peer.shortFingerprint}  ·  $subtitle",
                                        style = RideLinkTextStyles.MonoTechnical,
                                        color = if (isPeerConnected) {
                                            RideLinkColors.StatusGreen
                                        } else {
                                            RideLinkColors.TextMuted
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                when {
                                    isPeerConnected -> {
                                        ConnectionStatusPill(
                                            text = if (mirrorState.state == MirrorSessionState.STREAMING) {
                                                stringResource(R.string.status_mirroring_badge)
                                            } else {
                                                stringResource(R.string.status_connected_badge)
                                            },
                                            accent = RideLinkColors.StatusGreen
                                        )
                                    }
                                    isPeerConnecting -> {
                                        ConnectionStatusPill(
                                            text = stringResource(R.string.status_connecting_badge),
                                            accent = RideLinkColors.AccentAmber
                                        )
                                    }
                                    else -> {
                                        OutlinedButton(
                                            onClick = { onConnectSavedPeer(peer) },
                                            enabled = !isBusyConnecting,
                                            shape = RoundedCornerShape(6.dp),
                                            border = BorderStroke(1.dp, RideLinkColors.BorderStrong),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                        ) {
                                            Text(
                                                text = stringResource(R.string.connect_action),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = RideLinkColors.TextPrimary
                                            )
                                        }
                                    }
                                }
                                IconButton(
                                    onClick = { onForgetPeer(peer) },
                                    modifier = Modifier.size(36.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = stringResource(R.string.cd_forget_device),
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

            if (mirrorState.state != MirrorSessionState.IDLE) {
                Spacer(modifier = Modifier.height(RideLinkSpacing.Lg))
                OutlinedButton(
                    onClick = onDisconnect,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, RideLinkColors.StatusRed.copy(alpha = 0.6f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = RideLinkColors.StatusRed)
                ) {
                    Text(text = stringResource(R.string.disconnect_active_display))
                }
            }

            Spacer(modifier = Modifier.height(RideLinkSpacing.Lg))
        }
    }
}

@Composable
private fun ConnectionStatusPill(
    text: String,
    accent: Color
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = accent.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.45f))
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = accent,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

private fun matchesActiveCluster(
    cluster: DiscoveredBleCluster,
    mirrorState: MirrorSessionUiState,
    directLinkState: DirectLinkClientUiState
): Boolean {
    val activeFp = mirrorState.peerFingerprint ?: directLinkState.activeClusterFingerprint
    val prefix = cluster.fingerprintPrefixHex
    if (!activeFp.isNullOrBlank() && !prefix.isNullOrBlank()) {
        return activeFp.startsWith(prefix, ignoreCase = true)
    }
    val activeName = mirrorState.peerLabel ?: directLinkState.activeClusterName
    return !activeName.isNullOrBlank() &&
        (activeName.equals(cluster.displayName, ignoreCase = true) ||
            activeName.startsWith(cluster.displayName, ignoreCase = true))
}
