package com.ridelink.presentation.viewer

import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ridelink.R
import com.ridelink.core.common.DirectLinkPermissions
import com.ridelink.core.model.DirectLinkHostState
import com.ridelink.core.model.MirrorSessionState
import com.ridelink.presentation.components.DiagnosticsSheet
import com.ridelink.presentation.theme.RideLinkColors
import com.ridelink.presentation.theme.RideLinkSpacing
import com.ridelink.presentation.theme.RideLinkTextStyles

@Composable
fun ViewerScreen(
    vm: ViewerViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity

    val sessionState by vm.sessionState.collectAsStateWithLifecycle()
    val latestFrame by vm.latestFrame.collectAsStateWithLifecycle()
    val pendingPair by vm.pendingPairRequest.collectAsStateWithLifecycle()
    val trustedPeers by vm.trustedPeers.collectAsStateWithLifecycle()
    val identityInfo by vm.identityInfo.collectAsStateWithLifecycle()
    val wirelessReadiness by vm.wirelessReadiness.collectAsStateWithLifecycle()
    val activeControlPort by vm.activeControlPort.collectAsStateWithLifecycle()
    val directLinkState by vm.directLinkState.collectAsStateWithLifecycle()

    var showDiagnosticsSheet by remember { mutableStateOf(false) }
    var directPermissionDenied by remember { mutableStateOf(false) }
    var hasDirectHostPermissions by remember {
        mutableStateOf(
            DirectLinkPermissions.hasAllPermissions(context, DirectLinkPermissions.requiredHostPermissions())
        )
    }

    val directHostPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allGranted = results.values.all { it }
        hasDirectHostPermissions = allGranted
        if (allGranted) {
            directPermissionDenied = false
            vm.startDirectLinkHost()
        } else {
            directPermissionDenied = true
        }
    }

    val onToggleDirectLink = {
        val state = directLinkState.state
        if (state == DirectLinkHostState.READY || state == DirectLinkHostState.STARTING) {
            directPermissionDenied = false
            vm.stopDirectLinkHost()
        } else {
            val perms = DirectLinkPermissions.requiredHostPermissions()
            if (DirectLinkPermissions.hasAllPermissions(context, perms)) {
                hasDirectHostPermissions = true
                directPermissionDenied = false
                vm.startDirectLinkHost()
            } else {
                directHostPermissionLauncher.launch(perms)
            }
        }
    }

    DisposableEffect(Unit) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val permsReady = DirectLinkPermissions.hasAllPermissions(
            context,
            DirectLinkPermissions.requiredHostPermissions()
        )
        hasDirectHostPermissions = permsReady
        vm.startViewer(canAutoStartDirectLink = permsReady)
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            vm.stopViewer()
        }
    }

    val exitViewer = {
        vm.stopViewer()
        onBack()
    }

    // Back precedence: Diagnostics -> Pending approval dialog -> Stop Viewer & return Home
    BackHandler {
        when {
            showDiagnosticsSheet -> showDiagnosticsSheet = false
            pendingPair != null -> vm.approvePendingPair(false)
            else -> exitViewer()
        }
    }

    val frame = latestFrame
    if (sessionState.state == MirrorSessionState.STREAMING && frame != null) {
        ViewerActiveMirrorView(
            frame = frame,
            sessionState = sessionState,
            onBack = exitViewer,
            onOpenDiagnostics = { showDiagnosticsSheet = true }
        )
    } else {
        ViewerPairingView(
            sessionState = sessionState,
            identityInfo = identityInfo,
            wirelessReadiness = wirelessReadiness,
            directLinkState = directLinkState,
            hasDirectPermissions = hasDirectHostPermissions,
            directPermissionDenied = directPermissionDenied,
            trustedPeers = trustedPeers,
            onBack = exitViewer,
            onToggleDirectLink = onToggleDirectLink,
            onDismissDirectLinkError = {
                directPermissionDenied = false
                vm.dismissDirectLinkError()
            },
            onForgetPeer = vm::forgetPeer,
            onOpenDiagnostics = { showDiagnosticsSheet = true },
            onDismissError = vm::dismissError,
            onDismissNotice = vm::dismissNotice
        )
    }

    if (showDiagnosticsSheet) {
        val localEndpoint = directLinkState.groupOwnerIp?.let { ip ->
            if (activeControlPort > 0) "$ip:$activeControlPort" else ip
        }
        DiagnosticsSheet(
            identityInfo = identityInfo,
            mirrorState = sessionState,
            isReceiver = true,
            localEndpoint = localEndpoint,
            onDismiss = { showDiagnosticsSheet = false }
        )
    }

    // Explicit First-Time Pairing Approval Dialog with Mutual Cert ID Verification
    val request = pendingPair
    if (request != null) {
        AlertDialog(
            onDismissRequest = { vm.approvePendingPair(false) },
            containerColor = RideLinkColors.SurfaceInstrument,
            titleContentColor = RideLinkColors.TextPrimary,
            textContentColor = RideLinkColors.TextSecondary,
            shape = RoundedCornerShape(12.dp),
            title = { Text(stringResource(R.string.approve_pairing_title)) },
            text = {
                Column {
                    Text(
                        text = stringResource(
                            R.string.approve_pairing_message,
                            request.peerName
                        )
                    )
                    Spacer(modifier = Modifier.height(RideLinkSpacing.Md))
                    Text(
                        text = stringResource(R.string.client_cert_id_format, request.shortFingerprint),
                        style = RideLinkTextStyles.MonoTechnical,
                        color = RideLinkColors.TextPrimary
                    )
                    val ownFp = identityInfo?.shortFingerprint
                    if (ownFp != null) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.cluster_cert_id_format, ownFp),
                            style = RideLinkTextStyles.MonoTechnical,
                            color = RideLinkColors.TextSecondary
                        )
                    }
                    Spacer(modifier = Modifier.height(RideLinkSpacing.Sm))
                    Text(
                        text = stringResource(R.string.verify_codes_match_hint),
                        color = RideLinkColors.TextMuted
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = { vm.approvePendingPair(true) },
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = RideLinkColors.AccentCobalt,
                        contentColor = RideLinkColors.OnAccent
                    )
                ) {
                    Text(stringResource(R.string.approve_and_trust))
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { vm.approvePendingPair(false) },
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, RideLinkColors.BorderStrong)
                ) {
                    Text(
                        text = stringResource(R.string.reject_button),
                        color = RideLinkColors.TextPrimary
                    )
                }
            }
        )
    }
}
